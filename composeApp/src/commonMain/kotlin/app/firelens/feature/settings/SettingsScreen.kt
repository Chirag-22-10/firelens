package app.firelens.feature.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.firelens.core.connection.ConnectionManager
import app.firelens.core.auth.GoogleScopes
import app.firelens.core.auth.SessionManager
import app.firelens.core.data.AlertSettings
import app.firelens.core.data.BigQueryConfig
import app.firelens.core.data.CacheStore
import app.firelens.core.data.Load
import app.firelens.core.data.Preferences
import app.firelens.core.data.ThemeMode
import app.firelens.core.data.toProblem
import app.firelens.core.designsystem.Banner
import app.firelens.core.designsystem.ChoiceChips
import app.firelens.core.designsystem.FireLens
import app.firelens.core.designsystem.InfoNote
import app.firelens.core.designsystem.ListRow
import app.firelens.core.designsystem.LoadSection
import app.firelens.core.designsystem.SectionCard
import app.firelens.core.platform.PlatformActions
import app.firelens.core.navigation.Routes
import app.firelens.core.ui.LocalNavigator
import app.firelens.core.ui.LocalSnackbar
import app.firelens.core.ui.ScreenScaffold
import app.firelens.core.ui.rememberProblemActions
import app.firelens.core.util.bytesLabel
import app.firelens.feature.analytics.AccountSummary
import app.firelens.feature.analytics.AnalyticsRepository
import app.firelens.feature.crashlytics.CrashlyticsRepository
import app.firelens.feature.projects.ProjectRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModel(
    private val prefs: Preferences,
    private val projects: ProjectRepository,
    private val crashlytics: CrashlyticsRepository,
    private val analytics: AnalyticsRepository,
    private val cache: CacheStore,
    private val platform: PlatformActions,
) : ViewModel() {
    val context = projects.context
    val theme = prefs.themeMode().stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.SYSTEM)
    val rcWrite = projects.context.flatMapLatest { c -> c?.let { prefs.observeRemoteConfigWriteEnabled(it.accountId) } ?: flowOf(false) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val alertSettings = prefs.observeAlertSettings().stateIn(viewModelScope, SharingStarted.Eagerly, AlertSettings())
    val bq = MutableStateFlow(BigQueryConfig())
    val gaOverride = MutableStateFlow("")
    val properties = MutableStateFlow<Load<List<AccountSummary>>>(Load.Idle)

    init {
        viewModelScope.launch {
            projects.context.collect { c ->
                if (c != null) {
                    bq.value = crashlytics.config(c)
                    gaOverride.value = prefs.analyticsPropertyOverride(c.accountId, c.projectId).orEmpty()
                }
            }
        }
    }

    fun setTheme(m: ThemeMode) = viewModelScope.launch { prefs.setThemeMode(m) }
    fun setRcWrite(enabled: Boolean) = viewModelScope.launch { context.value?.let { prefs.setRemoteConfigWriteEnabled(it.accountId, enabled) } }
    fun saveBq(c: BigQueryConfig) = viewModelScope.launch {
        bq.value = c
        context.value?.let { crashlytics.saveConfig(it, c) }
    }
    fun saveGaOverride(id: String) = viewModelScope.launch {
        gaOverride.value = id
        context.value?.let { prefs.setAnalyticsPropertyOverride(it.accountId, it.projectId, id.ifBlank { null }) }
    }
    fun discoverProperties() = viewModelScope.launch {
        val c = context.value ?: return@launch
        properties.value = Load.Loading
        properties.value = try {
            Load.Ready(analytics.properties(c, force = true))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Load.Problem(e.toProblem())
        }
    }
    fun saveAlerts(s: AlertSettings) = viewModelScope.launch { prefs.setAlertSettings(s) }
    fun enableNotifications(enabled: Boolean) = viewModelScope.launch {
        val granted = if (enabled) platform.requestNotificationPermission() else false
        prefs.setAlertSettings(alertSettings.value.copy(notificationsEnabled = enabled && granted))
    }
    fun clearCache(done: () -> Unit) = viewModelScope.launch {
        context.value?.let { cache.clearAccount(it.accountId) }
        done()
    }
}

@Composable
fun SettingsScreen(vm: SettingsViewModel = koinViewModel()) {
    val ctx by vm.context.collectAsState()
    val theme by vm.theme.collectAsState()
    val rcWrite by vm.rcWrite.collectAsState()
    val alerts by vm.alertSettings.collectAsState()
    val bq by vm.bq.collectAsState()
    val gaOverride by vm.gaOverride.collectAsState()
    val properties by vm.properties.collectAsState()
    val snackbar = LocalSnackbar.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var confirmWrite by remember { mutableStateOf(false) }
    val actions = rememberProblemActions { vm.discoverProperties() }

    ScreenScaffold("Settings", null, showBack = true) {
        item("appearance") {
            SectionCard("Appearance") { ChoiceChips(ThemeMode.entries, theme, { it.name.lowercase().replaceFirstChar(Char::uppercase) }, vm::setTheme) }
        }
        item("rc") {
            SectionCard("Remote Config safety") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Write mode", style = MaterialTheme.typography.titleSmall)
                        Text(if (rcWrite) "Editing, publishing and rollback are enabled for this account." else "Read-only (default).", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(rcWrite, { if (it) confirmWrite = true else vm.setRcWrite(false) })
                }
                InfoNote(
                    "Google's Remote Config API only accepts the broad cloud-platform permission, which technically allows changes. " +
                        "FireLens asks for it the first time you open Remote Config and stays read-only until write mode is turned on here.",
                )
            }
        }
        item("ga") {
            SectionCard("Google Analytics property", subtitle = ctx?.project?.title) {
                InfoNote("By default FireLens uses the GA4 property linked to the Firebase project. Override it here if needed.")
                var text by remember(gaOverride) { mutableStateOf(gaOverride) }
                OutlinedTextField(text, { text = it.filter(Char::isDigit) }, Modifier.fillMaxWidth(), label = { Text("Property ID override (numeric)") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.saveGaOverride(text) }) { Text("Save") }
                    OutlinedButton(onClick = vm::discoverProperties) { Text("Discover properties") }
                }
                if (properties != Load.Idle) {
                    LoadSection(properties, actions) { accounts ->
                        accounts.forEach { a ->
                            Text(a.displayName ?: a.account.orEmpty(), style = MaterialTheme.typography.labelLarge)
                            a.propertySummaries.forEach { p ->
                                ListRow(p.displayName ?: p.id, subtitle = p.id, onClick = { text = p.id; vm.saveGaOverride(p.id) })
                            }
                        }
                    }
                }
            }
        }
        item("bq") {
            SectionCard("Crashlytics BigQuery export", subtitle = ctx?.project?.title) {
                var dataset by remember(bq) { mutableStateOf(bq.datasetId) }
                var billing by remember(bq) { mutableStateOf(bq.billingProjectId.orEmpty()) }
                var table by remember(bq) { mutableStateOf(bq.tableOverride.orEmpty()) }
                var location by remember(bq) { mutableStateOf(bq.location.orEmpty()) }
                OutlinedTextField(dataset, { dataset = it }, Modifier.fillMaxWidth(), label = { Text("Dataset") }, singleLine = true)
                OutlinedTextField(billing, { billing = it }, Modifier.fillMaxWidth(), label = { Text("Query (billing) project, default: Firebase project") }, singleLine = true)
                OutlinedTextField(table, { table = it }, Modifier.fillMaxWidth(), label = { Text("Table override (default derived from app)") }, singleLine = true)
                OutlinedTextField(location, { location = it }, Modifier.fillMaxWidth(), label = { Text("Dataset location (optional, e.g. US)") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Use _REALTIME streaming table", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(bq.useRealtimeTable, { vm.saveBq(bq.copy(useRealtimeTable = it)) })
                }
                Text("Maximum bytes billed per query", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(100L shl 20, 500L shl 20, 1L shl 30, 5L shl 30).forEach { cap ->
                        FilterChip(bq.maxBytesBilled == cap, { vm.saveBq(bq.copy(maxBytesBilled = cap)) }, { Text(cap.bytesLabel()) })
                    }
                }
                Button(onClick = {
                    vm.saveBq(bq.copy(datasetId = dataset.trim().ifBlank { "firebase_crashlytics" }, billingProjectId = billing.trim().ifBlank { null }, tableOverride = table.trim().ifBlank { null }, location = location.trim().ifBlank { null }))
                    scope.launch { snackbar.showSnackbar("BigQuery settings saved") }
                }) { Text("Save") }
                InfoNote("Queries always filter by date and carry maximumBytesBilled, so they fail instead of exceeding the cap. BigQuery's free tier includes 1 TiB of query processing per month. Streaming export (_REALTIME) requires the Blaze plan; FireLens never changes your billing plan.")
            }
        }
        item("alerts") {
            SectionCard("Alerts") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Local notifications", style = MaterialTheme.typography.titleSmall)
                        Text("Posted when a sync in the app finds new warnings. FireLens does not monitor while it is closed.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(alerts.notificationsEnabled, vm::enableNotifications)
                }
                Text("Quota warning thresholds", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(70, 85, 95, 100).forEach { t ->
                        FilterChip(t in alerts.quotaThresholds, {
                            val next = if (t in alerts.quotaThresholds) alerts.quotaThresholds - t else (alerts.quotaThresholds + t).sorted()
                            vm.saveAlerts(alerts.copy(quotaThresholds = next))
                        }, { Text("$t%") })
                    }
                }
                Text("Crash increase alert threshold", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(25, 50, 100).forEach { p ->
                        FilterChip(alerts.crashIncreasePercent == p, { vm.saveAlerts(alerts.copy(crashIncreasePercent = p)) }, { Text("+$p%") })
                    }
                }
            }
        }
        item("data") {
            SectionCard("Data") {
                InfoNote("Cached reports are stored per account and project on this device, and are removed on sign-out. Credentials are kept separately in the ${if (koinPlatformName() == "iOS") "Keychain" else "Android Keystore-encrypted store"}.")
                OutlinedButton(onClick = { vm.clearCache { scope.launch { snackbar.showSnackbar("Cache cleared") } } }) { Text("Clear cached data") }
            }
        }
    }

    if (confirmWrite) {
        AlertDialog(
            onDismissRequest = { confirmWrite = false },
            title = { Text("Enable Remote Config write mode?") },
            text = {
                Text(
                    "Write mode lets you edit drafts, publish templates and roll back versions in production projects. Every publish and rollback still " +
                        "requires reviewing the diff and typing the project ID. A local backup is saved before each write.",
                )
            },
            confirmButton = { TextButton(onClick = { vm.setRcWrite(true); confirmWrite = false }) { Text("Enable", color = FireLens.colors.critical) } },
            dismissButton = { TextButton(onClick = { confirmWrite = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun koinPlatformName(): String = koinInject<PlatformActions>().platformName

private fun Modifier.fillMaxWidthPadding() = this.fillMaxWidth()

class AccountViewModel(private val connections: ConnectionManager, private val session: SessionManager) : ViewModel() {
    val connection = connections.activeConnection
    val authState = session.state
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    /** Leaves the dashboard and returns to the connection list without deleting anything. */
    fun switchConnection() = viewModelScope.launch { connections.deselect() }

    fun signOutGoogle() = viewModelScope.launch {
        busy.value = true
        try {
            connections.signOut()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error.value = e.message
        } finally {
            busy.value = false
        }
    }
}

@Composable
fun AccountScreen(vm: AccountViewModel = koinViewModel()) {
    val connection by vm.connection.collectAsState()
    val busy by vm.busy.collectAsState()
    val error by vm.error.collectAsState()
    val nav = LocalNavigator.current
    var confirmSignOut by remember { mutableStateOf(false) }

    ScreenScaffold("Connection", null, showBack = true) {
        item("connection") {
            SectionCard("Active connection") {
                ListRow(
                    connection?.title ?: "None",
                    subtitle = listOfNotNull(connection?.projectId, connection?.accountEmail).joinToString(" · "),
                    leading = { Icon(Icons.Default.AccountCircle, null, tint = MaterialTheme.colorScheme.primary) },
                )
                error?.let { Banner(it, FireLens.colors.critical) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { nav.navigate(Routes.Connections) }) { Text("All connections") }
                    OutlinedButton(onClick = { vm.switchConnection() }) { Text("Switch") }
                    OutlinedButton(onClick = { nav.navigate(Routes.ConnectionEditor(connection?.id)) }) { Text("Check access") }
                }
            }
        }
        item("scopes") {
            SectionCard("Granted permissions", subtitle = "What this connection's credentials allow") {
                connection?.grantedScopes?.sorted()?.takeIf { it.isNotEmpty() }?.forEach { s ->
                    ListRow(GoogleScopes.describe(s), subtitle = s)
                } ?: InfoNote("No scope information recorded. Open Check access to refresh it.")
                connection?.lastTest?.let { report ->
                    InfoNote("Last test: ${report.availableCount} of ${report.capabilities.size} services available.")
                }
            }
        }
        run {
            item("google") {
                SectionCard("Google sign-in") {
                    InfoNote("Signing out revokes FireLens's Google access and removes all saved projects and cached data from this device.")
                    Button(onClick = { confirmSignOut = true }, enabled = !busy) { Text("Sign out of Google") }
                }
            }
        }
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out of Google?") },
            text = { Text("FireLens revokes its Google access and removes every saved project and its cached data from this device. Your Firebase projects are not affected.") },
            confirmButton = { TextButton(onClick = { confirmSignOut = false; vm.signOutGoogle() }) { Text("Sign out") } },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
        )
    }
}
