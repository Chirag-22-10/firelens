package app.firelens.feature.remoteconfig

import app.firelens.core.data.Load
import app.firelens.core.data.Preferences
import app.firelens.core.data.toProblem
import app.firelens.feature.projects.ProjectContext
import app.firelens.feature.projects.ProjectRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RcUiState(
    val context: ProjectContext? = null,
    val base: Load<TemplateWithEtag> = Load.Idle,
    /** Local, unpublished edits. Null when there are none. */
    val draft: RcTemplate? = null,
) {
    val baseTemplate: TemplateWithEtag? get() = base.dataOrNull
    val current: RcTemplate? get() = draft ?: baseTemplate?.template
    val diff: TemplateDiff? get() {
        val b = baseTemplate?.template ?: return null
        val d = draft ?: return null
        return TemplateDiffer.diff(b, d)
    }
    val hasChanges: Boolean get() = diff?.isEmpty == false
}

/**
 * Remote Config state shared by the list, editor, review, history and import screens.
 * Edits only touch the local draft. Nothing reaches Firebase until the user explicitly publishes.
 */
class RemoteConfigStore(
    private val repo: RemoteConfigRepository,
    projects: ProjectRepository,
    prefs: Preferences,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(RcUiState())
    val state: StateFlow<RcUiState> = _state.asStateFlow()
    private var loadJob: Job? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    val writeEnabled: StateFlow<Boolean> = projects.context
        .flatMapLatest { ctx -> ctx?.let { prefs.observeRemoteConfigWriteEnabled(it.accountId) } ?: flowOf(false) }
        .stateIn(scope, SharingStarted.Eagerly, false)

    init {
        scope.launch {
            projects.context.map { it }.distinctUntilChanged { a, b -> a?.accountId == b?.accountId && a?.projectId == b?.projectId }
                .collect { ctx ->
                    _state.value = RcUiState(context = ctx)
                }
        }
    }

    /** Loads the live template unless it is already loaded (or [force]). */
    fun ensureLoaded(force: Boolean = false) {
        val ctx = _state.value.context ?: return
        if (!force && (_state.value.base is Load.Ready || _state.value.base is Load.Loading)) return
        loadJob?.cancel()
        loadJob = scope.launch {
            _state.update { s -> s.copy(base = (s.base as? Load.Ready)?.copy(refreshing = true) ?: Load.Loading) }
            val result = try {
                Load.Ready(repo.loadTemplate(ctx, force))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Load.Problem(e.toProblem())
            }
            _state.update { it.copy(base = result) }
        }
    }

    fun applyEdit(edit: RcParameterEdit, originalKey: String?): List<ValidationIssue> {
        val current = _state.value.current ?: return listOf(ValidationIssue(null, "Template not loaded"))
        val issues = TemplateValidator.validateEdit(edit, current, originalKey)
        if (issues.any { it.blocking }) return issues
        setDraft(current.withParameter(edit, originalKey))
        return issues
    }

    fun deleteParameter(key: String) {
        val current = _state.value.current ?: return
        setDraft(current.withoutParameter(key))
    }

    /** Replaces the draft wholesale (import, restore from backup). The diff shows exactly what will change. */
    fun replaceDraft(template: RcTemplate) = setDraft(RcTemplate(template.content()))

    fun discardDraft() = _state.update { it.copy(draft = null) }

    private fun setDraft(template: RcTemplate) {
        _state.update { s ->
            val base = s.baseTemplate?.template
            s.copy(draft = if (base != null && base.content() == template.content()) null else template)
        }
    }

    suspend fun validateOnServer() {
        val s = _state.value
        val ctx = s.context ?: return
        val base = s.baseTemplate ?: return
        repo.validateOnServer(ctx, s.current ?: return, base.etag)
    }

    /** True when the server template still has the ETag we loaded. */
    suspend fun isBaseCurrent(): Boolean {
        val s = _state.value
        val ctx = s.context ?: return false
        return repo.remoteEtag(ctx) == s.baseTemplate?.etag
    }

    suspend fun publish(description: String?): TemplateWithEtag {
        val s = _state.value
        val ctx = s.context ?: error("No project selected")
        val base = s.baseTemplate ?: error("Template not loaded")
        val draft = s.draft ?: error("No changes to publish")
        val result = repo.publish(ctx, base, draft, description)
        _state.update { it.copy(base = Load.Ready(app.firelens.core.data.DataResult(result, app.firelens.core.util.nowMillis(), false)), draft = null) }
        return result
    }

    suspend fun rollback(versionNumber: String): TemplateWithEtag {
        val ctx = _state.value.context ?: error("No project selected")
        val result = repo.rollback(ctx, versionNumber)
        _state.update { it.copy(base = Load.Ready(app.firelens.core.data.DataResult(result, app.firelens.core.util.nowMillis(), false)), draft = null) }
        return result
    }

    suspend fun versions(pageToken: String?): VersionsPage {
        val ctx = _state.value.context ?: error("No project selected")
        return repo.versions(ctx, pageToken)
    }

    suspend fun templateAt(version: String): RcTemplate {
        val ctx = _state.value.context ?: error("No project selected")
        return repo.templateAtVersion(ctx, version)
    }

    fun backups() = _state.value.context?.let { repo.backups(it) }

    suspend fun createManualBackup() {
        val s = _state.value
        val ctx = s.context ?: return
        repo.createManualBackup(ctx, s.baseTemplate ?: return)
    }

    suspend fun backup(id: Long) = repo.backup(id)
    suspend fun deleteBackup(id: Long) = repo.deleteBackup(id)
    fun parseImport(text: String) = repo.parseImport(text)
}
