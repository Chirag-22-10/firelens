package app.firelens.feature.connections

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.firelens.core.auth.GoogleAccount
import app.firelens.core.connection.Connection
import app.firelens.core.designsystem.AccountAvatar
import app.firelens.core.designsystem.Banner
import app.firelens.core.designsystem.Brand
import app.firelens.core.designsystem.BrandHeader
import app.firelens.core.designsystem.FireLens
import app.firelens.core.designsystem.IconBadge
import app.firelens.core.designsystem.InitialsAvatar
import app.firelens.core.designsystem.PrimaryButton
import app.firelens.core.designsystem.StatusPill
import app.firelens.core.navigation.Routes
import app.firelens.core.ui.LocalNavigator
import app.firelens.core.ui.ScreenScaffold
import app.firelens.core.util.formatRelative
import org.koin.compose.viewmodel.koinViewModel

/**
 * Entry point of the app. With no saved connection it is a welcome page leading to Google sign-in;
 * otherwise it lists saved Firebase projects to open, re-check or remove.
 */
@Composable
fun ConnectionsScreen(showBack: Boolean, vm: ConnectionsViewModel = koinViewModel()) {
    val connections by vm.connections.collectAsState()
    if (connections.isEmpty()) WelcomeScreen(vm) else ConnectionList(vm, connections, showBack)
}

@Composable
private fun WelcomeScreen(vm: ConnectionsViewModel) {
    val account by vm.account.collectAsState()
    val state by vm.editor.collectAsState()
    val nav = LocalNavigator.current
    val openEditor = { nav.navigate(Routes.ConnectionEditor(null)) }
    val configProblem = vm.googleConfigurationProblem

    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(
                0f to Brand.Orange.copy(alpha = 0.16f),
                0.45f to MaterialTheme.colorScheme.background,
            ),
        ),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            Modifier.fillMaxSize().widthIn(max = 560.dp).safeDrawingPadding(),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item("brand") {
                BrandHeader(
                    "FireLens",
                    "Crashes, releases, Remote Config and analytics for your Firebase projects, in your pocket.",
                    Modifier.padding(top = 12.dp),
                )
            }
            item("features") { Highlights() }
            item("cta") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    configProblem?.let { Banner(it, FireLens.colors.warning) }
                    state.signInError?.let { Banner(it, FireLens.colors.critical) }
                    val signedIn = account
                    if (signedIn != null) {
                        PrimaryButton(
                            "Continue as ${signedIn.name ?: signedIn.email}",
                            onClick = openEditor,
                            icon = Icons.Default.AccountCircle,
                        )
                        TextButton(
                            onClick = { vm.signIn(switchAccount = true, then = openEditor) },
                            enabled = !state.signingIn && configProblem == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Use a different Google account") }
                    } else {
                        PrimaryButton(
                            "Continue with Google",
                            onClick = { vm.signIn(then = openEditor) },
                            enabled = configProblem == null,
                            loading = state.signingIn,
                            icon = Icons.Default.AccountCircle,
                        )
                    }
                    Text(
                        "Read-only by default. Sign in once and FireLens stays connected; access is renewed automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            item("why") { WhyGoogleSignIn() }
            item("independent") { IndependentNote() }
        }
    }
}

@Composable
private fun Highlights() {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(vertical = 8.dp)) {
            val chart = FireLens.colors.chart
            Highlight(Icons.Default.BugReport, chart[4], "Crashes", "Crash-free users and top issues from your BigQuery export")
            Highlight(Icons.Default.Tune, chart[0], "Remote Config", "Browse, compare and safely publish parameters")
            Highlight(Icons.Default.Insights, chart[1], "Analytics", "Active users, engagement and version adoption")
            Highlight(Icons.Default.RocketLaunch, chart[3], "Releases", "See how each new version is doing")
        }
    }
}

@Composable
private fun Highlight(icon: ImageVector, tint: Color, title: String, text: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBadge(icon, tint)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Why an OAuth sign-in is needed, and why API keys and service account keys are not used. */
@Composable
private fun WhyGoogleSignIn() {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        TextButton(onClick = { open = !open }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Icon(Icons.Default.Shield, null, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Why Google sign-in?")
            Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, Modifier.size(18.dp))
        }
        AnimatedVisibility(open) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                shape = MaterialTheme.shapes.medium,
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "A standard Firebase API key (AIza…) or google-services.json can't be used. Those identify an app, not a person, " +
                            "and Google rejects them for administrative data: Analytics reports, Crashlytics exports and Remote Config " +
                            "templates all require an OAuth 2.0 sign-in from someone with access to the project.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "FireLens never asks for, embeds or stores service account private keys. Your sign-in stays on this device, " +
                            "in the Android Keystore or iOS Keychain, and all data comes from Google's official APIs.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun IndependentNote() {
    Text(
        "FireLens is an independent developer tool. It is not an official Google or Firebase product.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ConnectionList(vm: ConnectionsViewModel, connections: List<Connection>, showBack: Boolean) {
    val activeId by vm.activeId.collectAsState()
    val account by vm.account.collectAsState()
    val state by vm.editor.collectAsState()
    val nav = LocalNavigator.current
    var confirmRemove by remember { mutableStateOf<Connection?>(null) }

    ScreenScaffold(
        title = "Firebase projects",
        context = null,
        showBack = showBack,
        floating = {
            ExtendedFloatingActionButton(
                onClick = { nav.navigate(Routes.ConnectionEditor(null)) },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text("Add project") },
            )
        },
    ) {
        item("account") {
            AccountCard(
                account = account,
                busy = state.signingIn,
                error = state.signInError ?: vm.googleConfigurationProblem,
                onSignIn = { vm.signIn() },
                onSwitch = { vm.signIn(switchAccount = true) },
            )
        }
        item("label") {
            Text(
                "${connections.size} saved ${if (connections.size == 1) "project" else "projects"}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
            )
        }
        items(connections.sortedByDescending { it.lastUsedAt }, key = { it.id }) { connection ->
            ConnectionCard(
                connection = connection,
                active = connection.id == activeId,
                otherAccount = account != null && connection.accountEmail != null &&
                    !connection.accountEmail.equals(account?.email, ignoreCase = true),
                onOpen = { vm.activate(connection.id) },
                onCheck = { nav.navigate(Routes.ConnectionEditor(connection.id)) },
                onRemove = { confirmRemove = connection },
            )
        }
        item("why") { WhyGoogleSignIn() }
        item("independent") { IndependentNote() }
    }

    confirmRemove?.let { c ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Remove \"${c.title}\"?") },
            text = { Text("It is removed from this device along with its cached data. Your Firebase project is not affected.") },
            confirmButton = { TextButton(onClick = { vm.remove(c.id); confirmRemove = null }) { Text("Remove", color = FireLens.colors.critical) } },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AccountCard(account: GoogleAccount?, busy: Boolean, error: String?, onSignIn: () -> Unit, onSwitch: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(16.dp)) {
            if (account != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AccountAvatar(account.name ?: account.email)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(account.name ?: "Google account", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(account.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = onSwitch, enabled = !busy) { Text("Switch") }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Default.VerifiedUser, FireLens.colors.warning)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Signed out", style = MaterialTheme.typography.titleSmall)
                        Text("Sign in with Google to open your projects.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(12.dp))
                PrimaryButton("Sign in with Google", onClick = onSignIn, loading = busy, icon = Icons.Default.AccountCircle)
            }
            error?.let {
                Spacer(Modifier.height(8.dp))
                Banner(it, FireLens.colors.critical)
            }
        }
    }
}

@Composable
private fun ConnectionCard(
    connection: Connection,
    active: Boolean,
    otherAccount: Boolean,
    onOpen: () -> Unit,
    onCheck: () -> Unit,
    onRemove: () -> Unit,
) {
    Card(
        onClick = onOpen,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(
            if (active) 2.dp else 1.dp,
            if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
        ),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                InitialsAvatar(connection.initials, connection.projectId)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(connection.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(connection.projectId, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (active) {
                    StatusPill("Open", MaterialTheme.colorScheme.primary)
                } else {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Open", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                connection.lastTest?.let {
                    val all = it.availableCount == it.capabilities.size
                    StatusPill("${it.availableCount}/${it.capabilities.size} services", if (all) FireLens.colors.success else FireLens.colors.warning)
                }
                if (otherAccount) StatusPill("Other account", FireLens.colors.warning)
            }
            HorizontalDivider(Modifier.padding(top = 10.dp, end = 8.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOfNotNull(connection.accountEmail, connection.lastTest?.let { "checked ${formatRelative(it.checkedAt)}" }).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onCheck) { Text("Check access") }
                IconButton(onClick = onRemove) { Icon(Icons.Default.DeleteOutline, "Remove ${connection.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}
