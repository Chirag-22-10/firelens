package app.firelens.feature.connections

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.firelens.core.auth.AuthState
import app.firelens.core.auth.GoogleAccount
import app.firelens.core.auth.GoogleScopes
import app.firelens.core.auth.SessionManager
import app.firelens.core.connection.CapabilityReport
import app.firelens.core.connection.Connection
import app.firelens.core.connection.ConnectionManager
import app.firelens.core.connection.ConnectionTester
import app.firelens.core.data.Preferences
import app.firelens.feature.projects.FirebaseManagementApi
import app.firelens.feature.projects.FirebaseProject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Draft state for the add/edit connection flow: account → project → access check → save. */
data class EditorState(
    val id: String? = null,
    val name: String = "",
    val projectId: String = "",
    val resolvedName: String? = null,
    /** Account an existing connection was created with; signing in with another one is flagged. */
    val expectedEmail: String? = null,
    val signingIn: Boolean = false,
    val signInError: String? = null,
    val projects: List<FirebaseProject>? = null,
    val projectsLoading: Boolean = false,
    val projectsError: String? = null,
    val manualProjectId: Boolean = false,
    val testing: Boolean = false,
    val error: String? = null,
    val report: CapabilityReport? = null,
    val scopes: Set<String> = emptySet(),
    val saving: Boolean = false,
    val saved: Boolean = false,
) {
    val tested: Boolean get() = report != null
    val canTest: Boolean get() = projectId.isNotBlank() && !testing
}

class ConnectionsViewModel(
    private val manager: ConnectionManager,
    private val tester: ConnectionTester,
    private val session: SessionManager,
    private val management: FirebaseManagementApi,
    private val prefs: Preferences,
) : ViewModel() {
    val connections = manager.connections
    val activeId = manager.activeId

    /** The Google account signed in on this device, if any. */
    val account: StateFlow<GoogleAccount?> = session.state
        .map { (it as? AuthState.SignedIn)?.account }
        .stateIn(viewModelScope, SharingStarted.Eagerly, (session.state.value as? AuthState.SignedIn)?.account)

    private val _editor = MutableStateFlow(EditorState())
    val editor = _editor.asStateFlow()

    val googleConfigurationProblem: String? get() = session.configurationProblem

    private var testJob: Job? = null

    /** Loads an existing connection (or a blank draft) into the editor. Each editor screen owns its ViewModel. */
    fun startEditing(connectionId: String?) {
        if (_editor.value.id == connectionId && (connectionId != null || _editor.value.projects != null)) return
        val existing = connectionId?.let { id -> manager.connections.value.firstOrNull { it.id == id } }
        _editor.value = existing?.let {
            EditorState(
                id = it.id,
                name = it.name,
                projectId = it.projectId,
                resolvedName = it.projectDisplayName,
                expectedEmail = it.accountEmail,
                report = it.lastTest,
                scopes = it.grantedScopes,
            )
        } ?: EditorState()
        if (account.value != null) loadProjects()
    }

    /**
     * Signs in with Google, then runs [then] (e.g. open the editor, or load projects). Asking in one consent screen for everything the dashboard reads,
     * so no further permission prompts interrupt normal use.
     */
    fun signIn(switchAccount: Boolean = false, then: () -> Unit = {}) = viewModelScope.launch {
        _editor.update { it.copy(signingIn = true, signInError = null) }
        try {
            val scopes = GoogleScopes.DASHBOARD
            session.signIn(selectAccount = switchAccount || account.value == null, scopes = scopes)
            when (val state = session.state.value) {
                is AuthState.SignedIn -> {
                    _editor.update { it.copy(report = null, error = null, projects = null) }
                    then()
                }
                is AuthState.SignedOut -> _editor.update { it.copy(signInError = state.error) }
                else -> Unit
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _editor.update { it.copy(signInError = e.message ?: "Sign-in failed.") }
        } finally {
            _editor.update { it.copy(signingIn = false) }
        }
    }

    fun loadProjects() = viewModelScope.launch {
        _editor.update { it.copy(projectsLoading = true, projectsError = null) }
        try {
            val projects = management.listProjects().sortedBy { it.title.lowercase() }
            _editor.update { it.copy(projects = projects, manualProjectId = it.manualProjectId || projects.isEmpty()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _editor.update { it.copy(projectsError = e.message ?: "Could not list projects.", manualProjectId = true) }
        } finally {
            _editor.update { it.copy(projectsLoading = false) }
        }
    }

    /** Picking a project from the list immediately checks what the account can reach in it. */
    fun selectProject(project: FirebaseProject) {
        _editor.update {
            it.copy(
                projectId = project.projectId,
                resolvedName = project.displayName,
                name = if (it.name.isBlank() || it.name == it.resolvedName || it.name == it.projectId) project.title else it.name,
                report = null,
                error = null,
            )
        }
        test()
    }

    fun setManualProjectId(manual: Boolean) = _editor.update { it.copy(manualProjectId = manual) }
    fun setName(v: String) = _editor.update { it.copy(name = v) }
    fun setProjectId(v: String) = _editor.update { it.copy(projectId = v.trim().lowercase(), report = null, error = null, resolvedName = null) }

    fun test() {
        testJob?.cancel()
        testJob = viewModelScope.launch {
            val e = _editor.value
            _editor.update { it.copy(testing = true, error = null, report = null) }
            try {
                val granted = (session.state.value as? AuthState.SignedIn)?.grantedScopes.orEmpty()
                val token = session.accessToken(GoogleScopes.SIGN_IN)
                val outcome = tester.test(e.projectId, token, granted)
                _editor.update {
                    it.copy(
                        report = outcome.report,
                        resolvedName = outcome.projectDisplayName ?: it.resolvedName,
                        scopes = granted,
                        name = it.name.ifBlank { outcome.projectDisplayName ?: it.projectId },
                        error = null,
                    )
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Throwable) {
                _editor.update { it.copy(error = ex.message ?: "Could not reach this project.") }
            } finally {
                _editor.update { it.copy(testing = false) }
            }
        }
    }

    fun save() = viewModelScope.launch {
        val e = _editor.value
        val email = account.value?.email
        if (!e.tested || email == null) {
            _editor.update { it.copy(error = "Check access to the project before saving.") }
            return@launch
        }
        _editor.update { it.copy(saving = true) }
        val connection = Connection(
            id = e.id ?: manager.newId(),
            name = e.name.ifBlank { e.resolvedName ?: e.projectId },
            projectId = e.projectId,
            accountEmail = email,
            projectDisplayName = e.resolvedName,
            grantedScopes = e.scopes,
            lastTest = e.report,
        )
        manager.save(connection)
        manager.setActive(connection.id)
        _editor.update { it.copy(saving = false, saved = true, id = connection.id) }
    }

    fun activate(id: String) = viewModelScope.launch { manager.setActive(id) }
    fun remove(id: String) = viewModelScope.launch { manager.remove(id) }
}
