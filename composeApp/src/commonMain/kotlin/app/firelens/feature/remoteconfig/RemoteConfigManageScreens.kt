package app.firelens.feature.remoteconfig

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.firelens.core.data.UiProblem
import app.firelens.core.data.toProblem
import app.firelens.core.database.RcBackupEntity
import app.firelens.core.designsystem.Banner
import app.firelens.core.designsystem.EmptyState
import app.firelens.core.designsystem.FireLens
import app.firelens.core.designsystem.InfoNote
import app.firelens.core.designsystem.ListRow
import app.firelens.core.designsystem.MonoStyle
import app.firelens.core.designsystem.ProblemCard
import app.firelens.core.designsystem.SectionCard
import app.firelens.core.designsystem.SkeletonCard
import app.firelens.core.designsystem.StatusPill
import app.firelens.core.navigation.Routes
import app.firelens.core.platform.PlatformActions
import app.firelens.core.ui.LocalNavigator
import app.firelens.core.ui.LocalSnackbar
import app.firelens.core.ui.ScreenScaffold
import app.firelens.core.ui.rememberProblemActions
import app.firelens.core.util.formatDateTime
import app.firelens.core.util.formatRelative
import app.firelens.core.util.parseRfc3339
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

// ---------------------------------------------------------------- Diff rendering

@Composable
fun DiffView(diff: TemplateDiff, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (diff.isEmpty) {
            EmptyState("No differences", "The two templates have identical parameters, conditions and groups.")
            return
        }
        diff.parameters.forEach { ChangeCard("Parameter", it.key, it.type, it.fields) }
        diff.conditions.forEach { ChangeCard("Condition", it.name, it.type, it.fields) }
        diff.groups.forEach { ChangeCard("Group", it.name, it.type, it.fields) }
    }
}

@Composable
private fun ChangeCard(kind: String, name: String, type: ChangeType, fields: List<FieldChange>) {
    val c = FireLens.colors
    val (color, icon) = when (type) {
        ChangeType.ADDED -> c.success to Icons.Default.Add
        ChangeType.REMOVED -> c.critical to Icons.Default.Remove
        ChangeType.MODIFIED -> c.warning to Icons.Default.SwapHoriz
    }
    app.firelens.core.designsystem.FlatCard(color = color.copy(alpha = 0.07f), shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = color)
                Spacer(Modifier.padding(4.dp))
                Text(name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                StatusPill("$kind ${type.name.lowercase()}", color)
            }
            fields.forEach { f ->
                Spacer(Modifier.height(6.dp))
                Text(f.field, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                f.before?.let { Text("− " + it.take(2000), style = MonoStyle.copy(color = c.critical, textDecoration = if (f.after != null) TextDecoration.None else TextDecoration.LineThrough)) }
                f.after?.let { Text("+ " + it.take(2000), style = MonoStyle.copy(color = c.success)) }
            }
        }
    }
}

// ---------------------------------------------------------------- Review & publish

@Composable
fun ReviewPublishScreen(store: RemoteConfigStore = koinInject()) {
    val state by store.state.collectAsState()
    val writeEnabled by store.writeEnabled.collectAsState()
    val nav = LocalNavigator.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    var description by remember { mutableStateOf("") }
    var serverCheck by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<UiProblem?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val diff = state.diff
    val draft = state.draft
    val localIssues = remember(draft) { draft?.let { TemplateValidator.validateTemplate(it) }.orEmpty() }
    val ctx = state.context

    fun run(label: String, block: suspend () -> Unit) {
        scope.launch {
            busy = label
            problem = null
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                problem = e.toProblem()
            } finally {
                busy = null
            }
        }
    }

    ScreenScaffold("Review & publish", null, showBack = true) {
        if (diff == null || diff.isEmpty || draft == null) {
            item { EmptyState("Nothing to publish", "Your draft has no changes compared to the live template.") }
            return@ScreenScaffold
        }
        item("summary") {
            SectionCard("Before → after", subtitle = "${diff.totalChanges} change(s) against version ${state.baseTemplate?.template?.version?.versionNumber ?: "?"}") {
                DiffView(diff)
            }
        }
        item("validation") {
            SectionCard("Validation") {
                if (localIssues.isEmpty()) {
                    Text("Local checks passed (keys, value types, JSON syntax, condition references).", style = MaterialTheme.typography.bodySmall, color = FireLens.colors.success)
                } else {
                    localIssues.forEach { Banner("${it.parameterKey ?: ""}: ${it.message}", if (it.blocking) FireLens.colors.critical else FireLens.colors.warning) }
                }
                serverCheck?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = FireLens.colors.success) }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    enabled = busy == null && localIssues.none { it.blocking },
                    onClick = {
                        run("validate") {
                            store.validateOnServer()
                            serverCheck = "Firebase server validation passed (validateOnly=true; nothing was published)."
                        }
                    },
                ) { Text(if (busy == "validate") "Validating…" else "Validate on server") }
            }
        }
        problem?.let { p -> item("problem") { ProblemCard(p, rememberProblemActions { problem = null }) } }
        item("publish") {
            SectionCard("Publish") {
                OutlinedTextField(description, { description = it }, Modifier.fillMaxWidth(), label = { Text("Version description (optional)") })
                Spacer(Modifier.height(8.dp))
                InfoNote("Before publishing, FireLens re-checks the live ETag, saves a local backup of the live template and sends a single If-Match request. If anyone else published in the meantime, the publish is rejected instead of overwriting their changes.")
                if (!writeEnabled) Banner("Write mode is off. Enable it in Settings to publish.", FireLens.colors.warning)
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { confirm = true },
                    enabled = writeEnabled && busy == null && localIssues.none { it.blocking },
                    colors = ButtonDefaults.buttonColors(containerColor = FireLens.colors.critical),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (busy == "publish") CircularProgressIndicator(Modifier.height(18.dp), strokeWidth = 2.dp) else Text("Publish to production…")
                }
            }
        }
    }

    if (confirm && ctx != null) {
        ProductionConfirmDialog(
            title = "Publish Remote Config?",
            body = "This immediately changes configuration served to all users of \"${ctx.project.title}\" (${diff?.totalChanges ?: 0} change(s)).",
            projectId = ctx.projectId,
            confirmLabel = "Publish",
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                run("publish") {
                    val result = store.publish(description.ifBlank { null })
                    snackbar.showSnackbar("Published version ${result.template.version?.versionNumber ?: ""}")
                    nav.back()
                }
            },
        )
    }
}

/** Confirmation for production writes: the user must type the project ID and tick an acknowledgement. */
@Composable
fun ProductionConfirmDialog(title: String, body: String, projectId: String, confirmLabel: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    var typed by remember { mutableStateOf("") }
    var ack by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(body)
                Text("Type the project ID to confirm:", style = MaterialTheme.typography.labelLarge)
                Text(projectId, style = MonoStyle)
                OutlinedTextField(typed, { typed = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(ack, { ack = it })
                    Text("I understand this changes production configuration.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = ack && typed.trim() == projectId) { Text(confirmLabel, color = FireLens.colors.critical) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------- History & rollback

@Composable
fun VersionHistoryScreen(store: RemoteConfigStore = koinInject()) {
    val state by store.state.collectAsState()
    val writeEnabled by store.writeEnabled.collectAsState()
    val nav = LocalNavigator.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val versions = remember { mutableStateListOf<RcVersionInfo>() }
    var nextToken by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<UiProblem?>(null) }
    var rollbackTarget by remember { mutableStateOf<RcVersionInfo?>(null) }
    var compareFrom by remember { mutableStateOf<String?>(null) }

    fun loadMore(reset: Boolean) {
        scope.launch {
            loading = true
            problem = null
            try {
                val page = store.versions(if (reset) null else nextToken)
                if (reset) versions.clear()
                versions += page.versions
                nextToken = page.nextPageToken
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                problem = e.toProblem()
            } finally {
                loading = false
            }
        }
    }
    LaunchedEffect(state.context?.projectId) { loadMore(reset = true) }
    val actions = rememberProblemActions { loadMore(true) }
    val current = state.baseTemplate?.template?.version?.versionNumber

    ScreenScaffold("Version history", null, showBack = true, refreshing = loading && versions.isNotEmpty(), onRefresh = { loadMore(true) }) {
        item("hint") {
            InfoNote(
                if (compareFrom == null) "Tap Compare on two versions to see their differences. Rollback publishes a copy of an older version as a new version."
                else "Comparing from v$compareFrom: choose the second version.",
            )
        }
        problem?.let { p -> item("problem") { ProblemCard(p, actions) } }
        if (versions.isEmpty() && loading) items(4) { SkeletonCard(2) }
        items(versions, key = { it.versionNumber }) { v ->
            SectionCard(
                "Version ${v.versionNumber}",
                subtitle = listOfNotNull(v.updateTime?.let { parseRfc3339(it) }?.let(::formatDateTime), v.updateUserEmail).joinToString(" · "),
                action = { if (v.versionNumber == current) StatusPill("Live", FireLens.colors.success) },
            ) {
                val meta = listOfNotNull(
                    v.updateOrigin?.lowercase()?.replace('_', ' '),
                    v.updateType?.lowercase()?.replace('_', ' '),
                    v.rollbackSource?.let { "rolled back from v$it" },
                ).joinToString(" · ")
                if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                v.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { nav.navigate(Routes.RcCompare(v.versionNumber, null)) }) { Text("vs live") }
                    TextButton(onClick = {
                        val from = compareFrom
                        if (from == null) {
                            compareFrom = v.versionNumber
                        } else {
                            compareFrom = null
                            nav.navigate(Routes.RcCompare(from, v.versionNumber))
                        }
                    }) { Text(if (compareFrom == v.versionNumber) "Selected" else "Compare") }
                    if (writeEnabled && v.versionNumber != current) {
                        TextButton(onClick = { rollbackTarget = v }) { Text("Roll back", color = FireLens.colors.critical) }
                    }
                }
            }
        }
        if (nextToken != null) {
            item("more") { OutlinedButton(onClick = { loadMore(false) }, enabled = !loading, modifier = Modifier.fillMaxWidth()) { Text("Load older versions") } }
        }
    }

    val ctx = state.context
    rollbackTarget?.let { target ->
        if (ctx != null) {
            ProductionConfirmDialog(
                title = "Roll back to version ${target.versionNumber}?",
                body = "This publishes the template of version ${target.versionNumber} as a new live version for all users. A local backup of the current template is saved first.",
                projectId = ctx.projectId,
                confirmLabel = "Roll back",
                onDismiss = { rollbackTarget = null },
                onConfirm = {
                    rollbackTarget = null
                    scope.launch {
                        try {
                            val result = store.rollback(target.versionNumber)
                            snackbar.showSnackbar("Rolled back. New live version ${result.template.version?.versionNumber ?: ""}")
                            loadMore(true)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            problem = e.toProblem()
                        }
                    }
                },
            )
        }
    }
}

@Composable
fun CompareVersionsScreen(versionA: String, versionB: String?, store: RemoteConfigStore = koinInject()) {
    var diff by remember { mutableStateOf<TemplateDiff?>(null) }
    var problem by remember { mutableStateOf<UiProblem?>(null) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(versionA, versionB, attempt) {
        try {
            val a = store.templateAt(versionA)
            val b = versionB?.let { store.templateAt(it) } ?: store.state.value.baseTemplate?.template ?: store.templateAt(versionA)
            diff = TemplateDiffer.diff(a, b)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            problem = e.toProblem()
        }
    }
    val actions = rememberProblemActions { problem = null; attempt++ }
    ScreenScaffold("v$versionA → ${versionB?.let { "v$it" } ?: "live"}", null, showBack = true) {
        item {
            when {
                problem != null -> ProblemCard(problem!!, actions)
                diff == null -> SkeletonCard(5)
                else -> DiffView(diff!!)
            }
        }
    }
}

// ---------------------------------------------------------------- Backups

@Composable
fun BackupsScreen(store: RemoteConfigStore = koinInject(), platform: PlatformActions = koinInject()) {
    val state by store.state.collectAsState()
    val backups by remember(state.context?.projectId) { store.backups() ?: flowOf(emptyList()) }.collectAsState(emptyList())
    val nav = LocalNavigator.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<RcBackupEntity?>(null) }

    ScreenScaffold("Local backups", null, showBack = true) {
        item("info") {
            InfoNote("Backups are created automatically before every publish and rollback, and are stored only on this device. Restoring loads a backup into your draft so you can review the diff before publishing.")
            if (state.baseTemplate != null) {
                OutlinedButton(onClick = { scope.launch { store.createManualBackup(); snackbar.showSnackbar("Backup saved") } }) { Text("Back up live template now") }
            }
        }
        if (backups.isEmpty()) item { EmptyState("No backups yet", "A backup is created before each publish or rollback.") }
        items(backups, key = { it.id }) { b ->
            SectionCard(
                b.reason,
                subtitle = listOfNotNull(b.versionNumber?.let { "v$it" }, formatRelative(b.createdAt)).joinToString(" · "),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { preview = b }) { Text("View") }
                    TextButton(
                        enabled = state.baseTemplate != null,
                        onClick = {
                            runCatching { store.replaceDraft(store.parseImport(b.templateJson)) }
                                .onSuccess { nav.navigate(Routes.RcReview) }
                                .onFailure { e -> scope.launch { snackbar.showSnackbar(e.message ?: "Could not restore") } }
                        },
                    ) { Text("Restore as draft") }
                    IconButton(onClick = { platform.share("Remote Config backup", b.templateJson) }) { Icon(Icons.Default.Share, "Share") }
                    IconButton(onClick = { scope.launch { store.deleteBackup(b.id) } }) { Icon(Icons.Default.Delete, "Delete backup") }
                }
            }
        }
    }
    preview?.let { b ->
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text(b.reason) },
            text = { JsonEditor(remember(b.id) { JsonEditorState(b.templateJson) }, readOnly = true, maxHeight = 360) },
            confirmButton = { TextButton(onClick = { preview = null }) { Text("Close") } },
        )
    }
}

// ---------------------------------------------------------------- Import / export

@Composable
fun ImportExportScreen(store: RemoteConfigStore = koinInject(), platform: PlatformActions = koinInject()) {
    val state by store.state.collectAsState()
    val writeEnabled by store.writeEnabled.collectAsState()
    val nav = LocalNavigator.current
    val importState = remember { JsonEditorState("") }
    var importDiff by remember { mutableStateOf<Pair<RcTemplate, TemplateDiff>?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }
    val current = state.current

    ScreenScaffold("Import / export", null, showBack = true) {
        item("export") {
            SectionCard("Export", subtitle = "Current ${if (state.draft != null) "draft" else "live template"} as JSON") {
                if (current == null) {
                    Text("Load the template first.")
                } else {
                    val full = remember(current) { JsonTools.prettyPrint(current.content()) }
                    val defaults = remember(current) {
                        JsonTools.prettyPrint(
                            kotlinx.serialization.json.JsonObject(
                                current.parameters.mapNotNull { p -> (p.defaultValue as? RcValue.Explicit)?.let { p.key to kotlinx.serialization.json.JsonPrimitive(it.value) } }.toMap(),
                            ),
                        )
                    }
                    ListRow("Full template", subtitle = "Parameters, conditions and groups (${full.length} chars)", trailing = {
                        Row {
                            IconButton(onClick = { platform.copyToClipboard("Remote Config", full) }) { Icon(Icons.Default.ContentCopy, "Copy") }
                            IconButton(onClick = { platform.share("Remote Config template", full) }) { Icon(Icons.Default.Share, "Share") }
                        }
                    })
                    HorizontalDivider()
                    ListRow("Default values only", subtitle = "key → default value map, e.g. for in-app defaults", trailing = {
                        Row {
                            IconButton(onClick = { platform.copyToClipboard("Remote Config defaults", defaults) }) { Icon(Icons.Default.ContentCopy, "Copy") }
                            IconButton(onClick = { platform.share("Remote Config defaults", defaults) }) { Icon(Icons.Default.Share, "Share") }
                        }
                    })
                }
            }
        }
        item("import") {
            SectionCard("Import", subtitle = "Paste a full template JSON (as exported above or from the Firebase console)") {
                if (!writeEnabled) Banner("Import creates a draft, which requires write mode (Settings).", FireLens.colors.info)
                JsonEditor(importState, readOnly = !writeEnabled, minHeight = 180)
                importError?.let { Banner(it, FireLens.colors.critical) }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    enabled = writeEnabled && importState.text.isNotBlank() && state.baseTemplate != null,
                    onClick = {
                        importError = null
                        importDiff = runCatching {
                            val t = store.parseImport(importState.text)
                            t to TemplateDiffer.diff(state.baseTemplate!!.template, t)
                        }.onFailure { importError = it.message }.getOrNull()
                    },
                ) { Text("Preview changes") }
            }
        }
        importDiff?.let { (template, diff) ->
            item("preview") {
                SectionCard("Import preview", subtitle = "${diff.totalChanges} change(s) vs live template") {
                    DiffView(diff)
                    Spacer(Modifier.height(8.dp))
                    Button(enabled = !diff.isEmpty, onClick = { store.replaceDraft(template); nav.navigate(Routes.RcReview) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Use as draft and review")
                    }
                }
            }
        }
    }
}

@Suppress("unused")
private val keepColor = Color.Unspecified
