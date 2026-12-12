package app.firelens.feature.connections

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.firelens.core.auth.GoogleAccount
import app.firelens.core.auth.GoogleScopes
import app.firelens.core.connection.Capability
import app.firelens.core.connection.CapabilityStatus
import app.firelens.core.designsystem.AccountAvatar
import app.firelens.core.designsystem.Banner
import app.firelens.core.designsystem.FireLens
import app.firelens.core.designsystem.InitialsAvatar
import app.firelens.core.designsystem.PrimaryButton
import app.firelens.core.designsystem.Skeleton
import app.firelens.core.designsystem.StatusPill
import app.firelens.core.designsystem.StepCard
import app.firelens.core.platform.PlatformActions
import app.firelens.core.ui.LocalNavigator
import app.firelens.core.ui.ScreenScaffold
import app.firelens.core.util.formatRelative
import app.firelens.feature.projects.FirebaseProject
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/** Guided flow: Google account → Firebase project → access check → name and save. */
@Composable
fun ConnectionEditorScreen(connectionId: String?, vm: ConnectionsViewModel = koinViewModel(), platform: PlatformActions = koinInject()) {
    val state by vm.editor.collectAsState()
    val account by vm.account.collectAsState()
    val nav = LocalNavigator.current

    LaunchedEffect(connectionId) { vm.startEditing(connectionId) }
    LaunchedEffect(state.saved) { if (state.saved) nav.back() }

    val signedIn = account
    val hasProject = state.projectId.isNotBlank()

    ScreenScaffold(if (connectionId == null) "Add a project" else "Check access", null, showBack = true) {
        item("account") {
            StepCard(1, "Google account", done = signedIn != null, subtitle = if (signedIn == null) "Sign in once; access renews automatically" else null) {
                vm.googleConfigurationProblem?.let { Banner(it, FireLens.colors.warning) }
                if (signedIn != null) {
                    AccountRow(signedIn, enabled = !state.signingIn) { vm.signIn(switchAccount = true, then = { vm.loadProjects() }) }
                    state.expectedEmail?.takeIf { !it.equals(signedIn.email, ignoreCase = true) }?.let {
                        Banner("This project was added with $it. Switch to that account, or save to use ${signedIn.email} from now on.", FireLens.colors.warning)
                    }
                } else {
                    PrimaryButton(
                        "Continue with Google",
                        onClick = { vm.signIn(then = { vm.loadProjects() }) },
                        enabled = vm.googleConfigurationProblem == null,
                        loading = state.signingIn,
                        icon = Icons.Default.AccountCircle,
                    )
                }
                state.signInError?.let { Banner(it, FireLens.colors.critical) }
            }
        }

        item("project") {
            StepCard(
                2,
                "Firebase project",
                done = state.tested,
                enabled = signedIn != null,
                subtitle = if (hasProject) listOfNotNull(state.resolvedName, state.projectId).distinct().joinToString(" · ") else "Pick the project to monitor",
            ) {
                ProjectPicker(
                    state = state,
                    onSelect = vm::selectProject,
                    onRetry = { vm.loadProjects() },
                    onManual = vm::setManualProjectId,
                    onProjectId = vm::setProjectId,
                    onCheck = vm::test,
                )
            }
        }

        item("access") {
            StepCard(
                3,
                "Access check",
                done = state.tested,
                enabled = signedIn != null && hasProject && (state.testing || state.tested || state.error != null),
                subtitle = state.report?.let { "${it.availableCount} of ${it.capabilities.size} services available · ${formatRelative(it.checkedAt)}" }
                    ?: "One read-only request per service",
            ) {
                when {
                    state.testing -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Checking Firebase, Remote Config, Analytics, Crashlytics and usage…", style = MaterialTheme.typography.bodySmall)
                    }
                    state.error != null -> {
                        Banner(state.error!!, FireLens.colors.critical)
                        OutlinedButton(onClick = vm::test) { Text("Try again") }
                    }
                    else -> state.report?.let { report ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { report.capabilities.forEach { CapabilityRow(it) } }
                        if (state.scopes.isNotEmpty()) Permissions(state.scopes)
                    }
                }
            }
        }

        item("save") {
            StepCard(4, "Name and save", enabled = state.tested && !state.testing) {
                OutlinedTextField(
                    value = state.name,
                    onValueChange = vm::setName,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Name") },
                    placeholder = { Text("Production, Staging, …") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                )
                PrimaryButton(
                    if (connectionId == null) "Save and open dashboard" else "Save",
                    onClick = { vm.save() },
                    loading = state.saving,
                )
                Text(
                    "Saved in the ${if (platform.platformName == "iOS") "iOS Keychain" else "Android Keystore"} on this device. " +
                        "Nothing is written to the project.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AccountRow(account: GoogleAccount, enabled: Boolean, onSwitch: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        AccountAvatar(account.name ?: account.email)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(account.name ?: "Google account", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(account.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onClick = onSwitch, enabled = enabled) { Text("Switch") }
    }
}

@Composable
private fun ProjectPicker(
    state: EditorState,
    onSelect: (FirebaseProject) -> Unit,
    onRetry: () -> Unit,
    onManual: (Boolean) -> Unit,
    onProjectId: (String) -> Unit,
    onCheck: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val projects = state.projects

    when {
        state.projectsLoading && projects == null -> repeat(3) { Skeleton(Modifier.fillMaxWidth(), 52) }
        projects != null && projects.isNotEmpty() -> {
            if (projects.size > 6) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Search ${projects.size} projects") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                )
            }
            val q = query.trim().lowercase()
            projects.filter { q.isEmpty() || q in it.title.lowercase() || q in it.projectId }.take(50).forEach { p ->
                ProjectOption(p, selected = p.projectId == state.projectId, checking = state.testing && p.projectId == state.projectId) { onSelect(p) }
            }
        }
        projects != null -> Text(
            "No Firebase projects are visible to this account. Enter a Project ID you have access to.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    state.projectsError?.let {
        Banner(it, FireLens.colors.critical)
        OutlinedButton(onClick = onRetry) { Text("Try again") }
    }

    if (projects?.isNotEmpty() == true) {
        TextButton(onClick = { onManual(!state.manualProjectId) }) {
            Text(if (state.manualProjectId) "Hide Project ID entry" else "Enter a Project ID instead")
        }
    }
    AnimatedVisibility(state.manualProjectId) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = state.projectId,
                onValueChange = onProjectId,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Project ID") },
                placeholder = { Text("my-app-prod") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
            )
            OutlinedButton(onClick = onCheck, enabled = state.canTest, modifier = Modifier.fillMaxWidth()) { Text("Check access") }
        }
    }
}

@Composable
private fun ProjectOption(project: FirebaseProject, selected: Boolean, checking: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surfaceContainer,
        border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            val initials = project.title.split(' ', '-', '_').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }
            InitialsAvatar(initials.ifBlank { "?" }, project.projectId, size = 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(project.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(project.projectId, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            when {
                checking -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                selected -> Icon(Icons.Default.CheckCircle, "Selected", tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun Permissions(scopes: Set<String>) {
    var open by remember { mutableStateOf(false) }
    val described = scopes.map { GoogleScopes.describe(it) }.distinct().sorted()
    TextButton(onClick = { open = !open }) {
        Text("Permissions granted (${described.size})")
        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, Modifier.size(18.dp))
    }
    AnimatedVisibility(open) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(start = 8.dp)) {
            described.forEach {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Lock, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(8.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun CapabilityRow(capability: Capability) {
    val (color, icon, label) = when (capability.status) {
        CapabilityStatus.AVAILABLE -> Triple(FireLens.colors.success, Icons.Default.CheckCircle, "Available")
        CapabilityStatus.NO_PERMISSION -> Triple(FireLens.colors.warning, Icons.Default.Lock, "No permission")
        CapabilityStatus.NOT_CONFIGURED -> Triple(FireLens.colors.info, Icons.AutoMirrored.Filled.HelpOutline, "Not set up")
        CapabilityStatus.UNKNOWN -> Triple(FireLens.colors.critical, Icons.Default.ErrorOutline, "Error")
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, null, tint = color, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(capability.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                StatusPill(label, color)
            }
            Text(capability.feature.api, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            capability.detail?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
