package app.firelens.feature.more

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.firelens.core.designsystem.FireLens
import app.firelens.core.designsystem.IconBadge

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Text
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.firelens.core.connection.ConnectionManager
import app.firelens.core.designsystem.InfoNote
import app.firelens.core.designsystem.ListRow
import app.firelens.core.designsystem.SectionCard
import app.firelens.core.navigation.Routes
import app.firelens.core.ui.LocalNavigator
import app.firelens.core.ui.ScreenScaffold
import app.firelens.feature.alerts.AlertEngine
import app.firelens.feature.projects.ProjectRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

@OptIn(ExperimentalCoroutinesApi::class)
class MoreViewModel(connections: ConnectionManager, alerts: AlertEngine, projects: ProjectRepository) : ViewModel() {
    val context = projects.context
    val connection = connections.activeConnection
    val unread = connections.activeConnection.flatMapLatest { c -> if (c != null) alerts.unread(c.id) else flowOf(0) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
}

@Composable
fun MoreScreen(vm: MoreViewModel = org.koin.compose.viewmodel.koinViewModel()) {
    val nav = LocalNavigator.current
    val ctx by vm.context.collectAsState()
    val unread by vm.unread.collectAsState()
    val connection by vm.connection.collectAsState()

    ScreenScaffold("More", ctx) {
        item("insights") {
            SectionCard("Insights") {
                Entry("Analytics", "Users, sessions, engagement, events, devices, geography", Icons.Default.Insights, FireLens.colors.chart[1]) { nav.navigate(Routes.Analytics) }
                Entry("Usage & quotas", "API requests, quota limits and utilization", Icons.Default.DataUsage, FireLens.colors.chart[2]) { nav.navigate(Routes.Usage) }
                Entry("Alerts", "Crash spikes, stability, quotas, config changes", Icons.Default.Notifications, FireLens.colors.chart[3], badge = unread) { nav.navigate(Routes.Alerts) }
            }
        }
        item("manage") {
            SectionCard("Manage") {
                Entry("Project & apps", ctx?.let { "${it.project.title} · ${it.app?.title ?: "All apps"}" } ?: "Choose a Firebase project", Icons.Default.Folder, FireLens.colors.chart[0]) { nav.navigate(Routes.Projects) }
                Entry("Settings", "Theme, Remote Config write mode, BigQuery, Analytics, alerts", Icons.Default.Settings, MaterialTheme.colorScheme.onSurfaceVariant) { nav.navigate(Routes.Settings) }
                Entry(
                    "Connections",
                    connection?.let { listOfNotNull(it.title, it.accountEmail).joinToString(" · ") } ?: "Manage Firebase projects",
                    Icons.Default.AccountCircle,
                    FireLens.colors.chart[5],
                ) { nav.navigate(Routes.Connections) }
            }
        }
        item("about") {
            InfoNote("FireLens is an independent developer tool. It is not an official Google or Firebase product.")
        }
    }
}

@Composable
private fun Entry(title: String, subtitle: String, icon: ImageVector, tint: Color, badge: Int = 0, onClick: () -> Unit) {
    ListRow(
        title,
        subtitle = subtitle,
        leading = {
            if (badge > 0) {
                BadgedBox(badge = { Badge { Text(badge.toString()) } }) { IconBadge(icon, tint, size = 38.dp) }
            } else {
                IconBadge(icon, tint, size = 38.dp)
            }
        },
        onClick = onClick,
    )
}
