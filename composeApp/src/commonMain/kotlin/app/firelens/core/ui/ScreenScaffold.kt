package app.firelens.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.height
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.alpha
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.firelens.core.designsystem.FireLens
import app.firelens.core.designsystem.InitialsAvatar
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PhoneIphone
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.firelens.core.connection.ConnectionManager
import app.firelens.core.connection.GrantResult
import app.firelens.core.designsystem.ContentMaxWidth
import app.firelens.core.designsystem.ProblemActions
import app.firelens.core.navigation.Routes
import app.firelens.core.platform.PlatformActions
import app.firelens.feature.projects.AppPlatform
import app.firelens.feature.projects.FirebaseApp
import app.firelens.feature.projects.ProjectContext
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

val LocalSnackbar = compositionLocalOf { SnackbarHostState() }

/** Navigation callbacks shared by screens, provided by the app shell. */
data class Navigator(
    val back: () -> Unit,
    val openProjectSwitcher: () -> Unit,
    val openSettings: () -> Unit,
    val navigate: (Any) -> Unit,
)

val LocalNavigator = compositionLocalOf { Navigator({}, {}, {}, {}) }

fun appIcon(app: FirebaseApp?): ImageVector = when (app?.appPlatform) {
    AppPlatform.ANDROID -> Icons.Default.Android
    AppPlatform.IOS -> Icons.Default.PhoneIphone
    AppPlatform.WEB -> Icons.Default.Language
    else -> Icons.Default.Apps
}

/**
 * Standard screen: large collapsing title (compact bar with back button on detail screens),
 * project switcher, pull-to-refresh and centered max-width content.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenScaffold(
    title: String,
    context: ProjectContext?,
    modifier: Modifier = Modifier,
    showBack: Boolean = false,
    refreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {},
    floating: @Composable () -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val nav = LocalNavigator.current
    val listState = rememberLazyListState()
    // Root screens show a large title as the first list item; the bar's compact title fades in once it scrolls away.
    val collapsed by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 60 } }
    val titleAlpha by animateFloatAsState(if (showBack || collapsed) 1f else 0f, label = "title-alpha")
    val barColor by animateColorAsState(
        if (collapsed) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.background,
        label = "bar-color",
    )
    Scaffold(
        modifier = modifier,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.alpha(titleAlpha),
                        )
                    },
                    navigationIcon = {
                        if (showBack) IconButton(onClick = nav.back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    },
                    actions = { actions() },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = barColor),
                    expandedHeight = 52.dp,
                )
                if (collapsed) HorizontalDivider(color = FireLens.colors.hairline)
            }
        },
        floatingActionButton = floating,
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        val body: @Composable () -> Unit = {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().widthIn(max = ContentMaxWidth),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (!showBack) {
                        item(key = "large-title") {
                            Column(Modifier.padding(start = 4.dp, top = 4.dp)) {
                                Text(title, style = MaterialTheme.typography.headlineLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (context != null) {
                                    Spacer(Modifier.height(10.dp))
                                    ContextChip(context, nav.openProjectSwitcher)
                                }
                            }
                        }
                    }
                    content()
                }
            }
        }
        Box(Modifier.padding(padding)) {
            if (onRefresh != null) {
                PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) { body() }
            } else body()
        }
    }
}

/** Project and app switcher: avatar, names and a chevron in a pill. */
@Composable
fun ContextChip(context: ProjectContext, onClick: () -> Unit) {
    val title = context.project.title
    val initials = title.split(' ', '-', '_').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, FireLens.colors.hairline),
        modifier = Modifier.semantics { contentDescription = "Project $title, ${context.app?.title ?: "all apps"}. Switch project or app" },
    ) {
        Row(Modifier.padding(start = 5.dp, end = 10.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            InitialsAvatar(initials, context.project.projectId, size = 26.dp)
            Spacer(Modifier.width(8.dp))
            Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp))
            Spacer(Modifier.width(6.dp))
            Icon(appIcon(context.app), null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(3.dp))
            Text(
                context.app?.title ?: "All apps",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 120.dp),
            )
            Spacer(Modifier.width(2.dp))
            Icon(Icons.Default.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}

/** Builds [ProblemActions] wired to incremental consent, URL opening and settings. */
@Composable
fun rememberProblemActions(onRetry: () -> Unit): ProblemActions {
    val connections = koinInject<ConnectionManager>()
    val platform = koinInject<PlatformActions>()
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val nav = LocalNavigator.current
    return ProblemActions(
        onGrant = { scopes ->
            scope.launch {
                when (val result = connections.grant(scopes)) {
                    GrantResult.Granted -> onRetry()
                    GrantResult.Cancelled -> Unit
                    is GrantResult.Failed -> snackbar.showSnackbar(result.message)
                }
            }
        },
        onRetry = onRetry,
        onOpenUrl = { platform.openUrl(it) },
        onOpenSettings = nav.openSettings,
        onReconnect = { nav.navigate(Routes.ConnectionEditor(connections.active?.id)) },
    )
}

fun LazyListScope.section(key: String, content: @Composable () -> Unit) = item(key = key) { content() }

@Composable
fun FullWidth(content: @Composable () -> Unit) = Box(Modifier.fillMaxWidth()) { content() }
