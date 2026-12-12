package app.firelens

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.text.font.FontWeight
import app.firelens.core.designsystem.BrandMark
import app.firelens.core.designsystem.FireLens
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.firelens.core.connection.ConnectionManager
import app.firelens.core.data.Preferences
import app.firelens.core.data.ThemeMode
import app.firelens.core.designsystem.FireLensTheme
import app.firelens.core.navigation.Routes
import app.firelens.core.ui.LocalNavigator
import app.firelens.core.ui.LocalSnackbar
import app.firelens.core.ui.Navigator
import app.firelens.feature.alerts.AlertsScreen
import app.firelens.feature.analytics.AnalyticsScreen
import app.firelens.feature.connections.ConnectionEditorScreen
import app.firelens.feature.connections.ConnectionsScreen
import app.firelens.feature.crashlytics.CrashesScreen
import app.firelens.feature.crashlytics.IssueDetailScreen
import app.firelens.feature.dashboard.DashboardScreen
import app.firelens.feature.more.MoreScreen
import app.firelens.feature.projects.ProjectRepository
import app.firelens.feature.projects.ProjectsScreen
import app.firelens.feature.releases.ReleasesScreen
import app.firelens.feature.remoteconfig.BackupsScreen
import app.firelens.feature.remoteconfig.CompareVersionsScreen
import app.firelens.feature.remoteconfig.ImportExportScreen
import app.firelens.feature.remoteconfig.ParameterEditorScreen
import app.firelens.feature.remoteconfig.RemoteConfigScreen
import app.firelens.feature.remoteconfig.ReviewPublishScreen
import app.firelens.feature.remoteconfig.VersionHistoryScreen
import app.firelens.feature.settings.AccountScreen
import app.firelens.feature.settings.SettingsScreen
import app.firelens.feature.usage.UsageScreen
import org.koin.compose.koinInject

private data class Tab(val route: Any, val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

private val tabs = listOf(
    Tab(Routes.Overview, "Overview", Icons.Outlined.Dashboard, Icons.Default.Dashboard),
    Tab(Routes.Crashes, "Crashes", Icons.Outlined.BugReport, Icons.Default.BugReport),
    Tab(Routes.Releases, "Releases", Icons.Outlined.NewReleases, Icons.Default.NewReleases),
    Tab(Routes.RemoteConfig, "Config", Icons.Outlined.Tune, Icons.Default.Tune),
    Tab(Routes.More, "More", Icons.Outlined.MoreHoriz, Icons.Default.MoreHoriz),
)

@Composable
fun App() {
    val prefs = koinInject<Preferences>()
    val connections = koinInject<ConnectionManager>()
    val projects = koinInject<ProjectRepository>()
    val theme by prefs.themeMode().collectAsState(ThemeMode.SYSTEM)
    val restored by connections.restored.collectAsState()
    val ctx by projects.context.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    FireLensTheme(theme) {
        CompositionLocalProvider(LocalSnackbar provides snackbar) {
            AnimatedContent(
                // A saved connection opens the dashboard directly; no sign-in screen stands in the way.
                targetState = when {
                    !restored -> 0
                    ctx == null -> 1
                    else -> 2
                },
                label = "root",
            ) { stage ->
                when (stage) {
                    0 -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) { BrandMark(64.dp) }
                    1 -> OnboardingShell(snackbar)
                    else -> MainShell(snackbar)
                }
            }
        }
    }
}

/** Shown until a connection is active: the connection list and its editor, with no bottom navigation. */
@Composable
private fun OnboardingShell(snackbar: SnackbarHostState) {
    val nav = rememberNavController()
    val navigator = remember(nav) {
        Navigator(
            back = { nav.popBackStack() },
            openProjectSwitcher = {},
            openSettings = {},
            navigate = { route -> nav.navigate(route) },
        )
    }
    CompositionLocalProvider(LocalNavigator provides navigator) {
        Scaffold(snackbarHost = { SnackbarHost(snackbar) }, contentWindowInsets = WindowInsets.safeDrawing) { padding ->
            NavHost(nav, startDestination = Routes.Connections, modifier = Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
                composable<Routes.Connections> { ConnectionsScreen(showBack = false) }
                composable<Routes.ConnectionEditor> { ConnectionEditorScreen(it.toRoute<Routes.ConnectionEditor>().connectionId) }
            }
        }
    }
}

@Composable
private fun MainShell(snackbar: SnackbarHostState) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val dest = entry?.destination
    val navigator = remember(nav) {
        Navigator(
            back = { nav.popBackStack() },
            openProjectSwitcher = { nav.navigate(Routes.Projects) },
            openSettings = { nav.navigate(Routes.Settings) },
            navigate = { route -> nav.navigate(route) },
        )
    }
    fun selectTab(route: Any) = nav.navigate(route) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
    fun isSelected(t: Tab) = dest?.hierarchy?.any { d -> d.hasRoute(t.route::class) } == true
    val showBar = tabs.any { isSelected(it) }

    CompositionLocalProvider(LocalNavigator provides navigator) {
        BoxWithConstraints {
            val wide = maxWidth >= 600.dp
            Scaffold(
                snackbarHost = { SnackbarHost(snackbar) },
                bottomBar = {
                    if (!wide && showBar) {
                        Column {
                            HorizontalDivider(color = FireLens.colors.hairline)
                            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
                                tabs.forEach { t ->
                                    val selected = isSelected(t)
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { selectTab(t.route) },
                                        icon = { Icon(if (selected) t.selectedIcon else t.icon, null) },
                                        label = { Text(t.label, maxLines = 1, style = MaterialTheme.typography.labelSmall, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = MaterialTheme.colorScheme.primary,
                                            selectedTextColor = MaterialTheme.colorScheme.primary,
                                            indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                },
                contentWindowInsets = WindowInsets.safeDrawing,
            ) { padding ->
                Row(Modifier.padding(bottom = padding.calculateBottomPadding())) {
                    if (wide && showBar) {
                        NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                            tabs.forEach { t ->
                                val selected = isSelected(t)
                                NavigationRailItem(selected = selected, onClick = { selectTab(t.route) }, icon = { Icon(if (selected) t.selectedIcon else t.icon, null) }, label = { Text(t.label) })
                            }
                        }
                    }
                    NavHost(nav, startDestination = Routes.Overview, modifier = Modifier.fillMaxSize()) {
                        composable<Routes.Overview> { DashboardScreen() }
                        composable<Routes.Crashes> { CrashesScreen() }
                        composable<Routes.Releases> { ReleasesScreen() }
                        composable<Routes.RemoteConfig> { RemoteConfigScreen() }
                        composable<Routes.More> { MoreScreen() }
                        composable<Routes.CrashIssue> { IssueDetailScreen(it.toRoute<Routes.CrashIssue>().issueJson) }
                        composable<Routes.RcParameter> { ParameterEditorScreen(it.toRoute<Routes.RcParameter>().key) }
                        composable<Routes.RcReview> { ReviewPublishScreen() }
                        composable<Routes.RcHistory> { VersionHistoryScreen() }
                        composable<Routes.RcCompare> { val r = it.toRoute<Routes.RcCompare>(); CompareVersionsScreen(r.versionA, r.versionB) }
                        composable<Routes.RcBackups> { BackupsScreen() }
                        composable<Routes.RcImportExport> { ImportExportScreen() }
                        composable<Routes.Analytics> { AnalyticsScreen() }
                        composable<Routes.Usage> { UsageScreen() }
                        composable<Routes.Alerts> { AlertsScreen() }
                        composable<Routes.Projects> { ProjectsScreen(onDone = { nav.popBackStack() }, showBack = true) }
                        composable<Routes.Connections> { ConnectionsScreen(showBack = true) }
                        composable<Routes.ConnectionEditor> { ConnectionEditorScreen(it.toRoute<Routes.ConnectionEditor>().connectionId) }
                        composable<Routes.Settings> { SettingsScreen() }
                        composable<Routes.Account> { AccountScreen() }
                    }
                }
            }
        }
    }
}

private val androidx.navigation.NavDestination.hierarchy get() = generateSequence(this) { it.parent }
