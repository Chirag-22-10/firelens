package app.firelens.feature.alerts

import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.firelens.core.connection.ConnectionManager
import app.firelens.core.database.AlertEntity
import app.firelens.core.designsystem.EmptyState
import app.firelens.core.designsystem.FireLens
import app.firelens.core.designsystem.InfoNote
import app.firelens.core.designsystem.ListRow
import app.firelens.core.designsystem.StatusPill
import app.firelens.core.ui.ScreenScaffold
import app.firelens.core.util.formatRelative
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel

@OptIn(ExperimentalCoroutinesApi::class)
class AlertsViewModel(private val engine: AlertEngine, private val connections: ConnectionManager) : ViewModel() {
    val alerts = connections.activeConnection.flatMapLatest { c ->
        if (c != null) engine.observe(c.id) else flowOf(emptyList())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun markAllRead() = viewModelScope.launch { connections.active?.let { engine.markAllRead(it.id) } }
    fun clear() = viewModelScope.launch { connections.active?.let { engine.clear(it.id) } }
}

@Composable
fun AlertsScreen(vm: AlertsViewModel = koinViewModel()) {
    val alerts by vm.alerts.collectAsState()
    ScreenScaffold(
        "Alerts",
        null,
        showBack = true,
        actions = {
            IconButton(onClick = { vm.markAllRead() }) { Icon(Icons.Default.DoneAll, "Mark all read") }
            IconButton(onClick = { vm.clear() }) { Icon(Icons.Default.DeleteSweep, "Clear alerts") }
        },
    ) {
        item("info") {
            InfoNote("Alerts are evaluated when FireLens syncs data while it is open (Overview refresh). There is no backend, so FireLens cannot watch your projects while the app is closed.")
        }
        if (alerts.isEmpty()) {
            item { EmptyState("No alerts", "Crash spikes, critical issues, release stability, quota thresholds and Remote Config changes will appear here.", icon = Icons.Default.NotificationsActive) }
        }
        items(alerts, key = { it.id }) { AlertRow(it) }
    }
}

@Composable
private fun AlertRow(a: AlertEntity) {
    val color = when (a.severity) {
        AlertSeverity.CRITICAL.name -> FireLens.colors.critical
        AlertSeverity.WARNING.name -> FireLens.colors.warning
        else -> FireLens.colors.info
    }
    ListRow(
        title = (if (!a.read) "● " else "") + a.title,
        subtitle = a.message + "\n" + formatRelative(a.createdAt),
        leading = { StatusPill(a.severity.lowercase(), color) },
    )
}
