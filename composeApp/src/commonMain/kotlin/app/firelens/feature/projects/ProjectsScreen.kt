package app.firelens.feature.projects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.firelens.core.data.DataResult
import app.firelens.core.data.Load
import app.firelens.core.data.toProblem
import app.firelens.core.designsystem.EmptyState
import app.firelens.core.designsystem.ListRow
import app.firelens.core.designsystem.LoadSection
import app.firelens.core.designsystem.SectionCard
import app.firelens.core.designsystem.SyncStatus
import app.firelens.core.ui.ScreenScaffold
import app.firelens.core.ui.appIcon
import app.firelens.core.ui.rememberProblemActions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel

class ProjectsViewModel(private val repo: ProjectRepository) : ViewModel() {
    val context = repo.context
    private val _projects = MutableStateFlow<Load<List<FirebaseProject>>>(Load.Loading)
    val projects = _projects.asStateFlow()
    private val _query = MutableStateFlow("")
    val query = _query.asStateFlow()
    private val _expanded = MutableStateFlow<FirebaseProject?>(null)
    val expanded = _expanded.asStateFlow()
    private val _apps = MutableStateFlow<Load<List<FirebaseApp>>>(Load.Idle)
    val apps = _apps.asStateFlow()

    init {
        refresh(false)
    }

    fun refresh(force: Boolean = true) = viewModelScope.launch {
        _projects.value = load { repo.projects(force) }
        _expanded.value?.let { open(it, force) }
    }

    fun setQuery(q: String) {
        _query.value = q
    }

    fun open(project: FirebaseProject, force: Boolean = false) {
        _expanded.value = project
        viewModelScope.launch { _apps.value = load { repo.apps(project.projectId, force) } }
    }

    fun select(project: FirebaseProject, app: FirebaseApp?, done: () -> Unit) = viewModelScope.launch {
        repo.selectProject(project)
        repo.selectApp(project.projectId, app)
        done()
    }

    private suspend fun <T> load(block: suspend () -> DataResult<T>): Load<T> = try {
        Load.Ready(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Load.Problem(e.toProblem())
    }
}

/** Lists authorized Firebase projects (searchable) and their registered apps. */
@Composable
fun ProjectsScreen(onDone: () -> Unit, showBack: Boolean, vm: ProjectsViewModel = koinViewModel()) {
    val projects by vm.projects.collectAsState()
    val query by vm.query.collectAsState()
    val expanded by vm.expanded.collectAsState()
    val apps by vm.apps.collectAsState()
    val ctx by vm.context.collectAsState()
    val actions = rememberProblemActions { vm.refresh() }

    ScreenScaffold(
        title = if (expanded != null) "Choose an app" else "Firebase projects",
        context = null,
        showBack = showBack,
        refreshing = (projects as? Load.Ready)?.refreshing == true,
        onRefresh = { vm.refresh() },
    ) {
        item("search") {
            OutlinedTextField(
                value = query,
                onValueChange = vm::setQuery,
                leadingIcon = { Icon(Icons.Default.Search, null) },
                placeholder = { Text("Search projects by name or ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item("list") {
            LoadSection(projects, actions, skeletonLines = 6) { list ->
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    (projects as? Load.Ready)?.let { SyncStatus(it.result) }
                    val filtered = list.filter { query.isBlank() || it.title.contains(query, true) || it.projectId.contains(query, true) }
                    if (filtered.isEmpty()) {
                        EmptyState(
                            "No projects",
                            if (list.isEmpty()) "This Google account has no Firebase projects it can view. Ask a project owner to grant you access (e.g. Firebase Viewer)." else "No projects match \"$query\".",
                        )
                    }
                    filtered.forEach { project ->
                        val isOpen = expanded?.projectId == project.projectId
                        SectionCard(project.title, subtitle = project.projectId) {
                            if (!isOpen) {
                                ListRow(
                                    "Show apps",
                                    leading = { Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary) },
                                    trailing = { if (ctx?.projectId == project.projectId) Icon(Icons.Default.CheckCircle, "Selected", tint = MaterialTheme.colorScheme.primary) },
                                    onClick = { vm.open(project) },
                                )
                            } else {
                                LoadSection(apps, actions) { appList ->
                                    Column {
                                        ListRow(
                                            "All apps",
                                            subtitle = "Project-wide view (Analytics without stream filter)",
                                            leading = { Icon(appIcon(null), null) },
                                            onClick = { vm.select(project, null, onDone) },
                                        )
                                        appList.forEach { app ->
                                            HorizontalDivider()
                                            ListRow(
                                                app.title,
                                                subtitle = listOfNotNull(app.platform, app.namespace).joinToString(" · "),
                                                leading = { Icon(appIcon(app), null) },
                                                trailing = {
                                                    if (ctx?.projectId == project.projectId && ctx?.app?.appId == app.appId) {
                                                        Icon(Icons.Default.CheckCircle, "Selected", tint = MaterialTheme.colorScheme.primary)
                                                    }
                                                },
                                                onClick = { vm.select(project, app, onDone) },
                                            )
                                        }
                                        if (appList.isEmpty()) {
                                            Text("No apps registered in this project.", Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
