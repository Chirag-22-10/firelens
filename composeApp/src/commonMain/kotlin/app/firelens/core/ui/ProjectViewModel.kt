package app.firelens.core.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.firelens.core.data.DataResult
import app.firelens.core.data.Load
import app.firelens.core.data.toProblem
import app.firelens.feature.projects.ProjectContext
import app.firelens.feature.projects.ProjectRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * Base for screens bound to the selected project/app. Reloads automatically when the selection
 * changes and cancels in-flight requests when a new load starts or the screen goes away.
 */
abstract class ProjectViewModel(protected val projects: ProjectRepository) : ViewModel() {
    val context: StateFlow<ProjectContext?> = projects.context
    private var loadJob: Job? = null

    init {
        // Dispatchers.Main (not viewModelScope's Main.immediate) defers the first load until the
        // subclass constructor has finished. Running it immediately would call the subclass's load()
        // before its own fields exist, which crashes on iOS (null StateFlow in DashboardViewModel).
        viewModelScope.launch(Dispatchers.Main) {
            projects.context.filterNotNull()
                .distinctUntilChanged { a, b -> a.accountId == b.accountId && a.projectId == b.projectId && a.appKey == b.appKey }
                .collect { onContextChanged(it) }
        }
    }

    protected open fun onContextChanged(ctx: ProjectContext) = refresh(force = false)

    fun refresh(force: Boolean = true) {
        val ctx = projects.context.value ?: return
        loadJob?.cancel()
        loadJob = viewModelScope.launch { load(ctx, force) }
    }

    protected abstract suspend fun load(ctx: ProjectContext, force: Boolean)

    /** Runs [block] and publishes Loading / Ready / Problem into [target], keeping old data while refreshing. */
    protected suspend fun <T> into(target: MutableStateFlow<Load<T>>, block: suspend () -> DataResult<T>) {
        val previous = target.value
        target.value = if (previous is Load.Ready) previous.copy(refreshing = true) else Load.Loading
        target.value = try {
            Load.Ready(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Load.Problem(e.toProblem())
        }
    }
}
