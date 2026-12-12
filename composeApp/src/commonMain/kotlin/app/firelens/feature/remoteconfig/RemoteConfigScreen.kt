package app.firelens.feature.remoteconfig

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import app.firelens.core.designsystem.FlatCard
import app.firelens.core.designsystem.IconBadge

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.ImportExport
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import app.firelens.core.data.Load
import app.firelens.core.designsystem.EmptyState
import app.firelens.core.designsystem.FireLens
import app.firelens.core.designsystem.InfoNote
import app.firelens.core.designsystem.MonoStyle
import app.firelens.core.designsystem.ProblemCard
import app.firelens.core.designsystem.SectionCard
import app.firelens.core.designsystem.SkeletonCard
import app.firelens.core.designsystem.StatusPill
import app.firelens.core.designsystem.SyncStatus
import app.firelens.core.navigation.Routes
import app.firelens.core.ui.LocalNavigator
import app.firelens.core.ui.ScreenScaffold
import app.firelens.core.ui.rememberProblemActions
import app.firelens.core.util.formatDateTime
import app.firelens.core.util.parseRfc3339
import org.koin.compose.koinInject

private const val ALL = "__all__"
private const val UNGROUPED = "__none__"

@Composable
fun RemoteConfigScreen(store: RemoteConfigStore = koinInject()) {
    val state by store.state.collectAsState()
    val writeEnabled by store.writeEnabled.collectAsState()
    val nav = LocalNavigator.current
    var query by remember { mutableStateOf("") }
    var group by remember { mutableStateOf(ALL) }
    var menu by remember { mutableStateOf(false) }
    val actions = rememberProblemActions { store.ensureLoaded(force = true) }

    LaunchedEffect(state.context?.projectId) { store.ensureLoaded() }

    ScreenScaffold(
        title = "Remote Config",
        context = state.context,
        refreshing = (state.base as? Load.Ready)?.refreshing == true,
        onRefresh = { store.ensureLoaded(force = true) },
        actions = {
            IconButton(onClick = { nav.navigate(Routes.RcHistory) }) { Icon(Icons.Default.History, "Version history") }
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More actions") }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text("Import / export JSON") }, leadingIcon = { Icon(Icons.Default.ImportExport, null) }, onClick = { menu = false; nav.navigate(Routes.RcImportExport) })
                DropdownMenuItem(text = { Text("Local backups") }, leadingIcon = { Icon(Icons.Default.Backup, null) }, onClick = { menu = false; nav.navigate(Routes.RcBackups) })
            }
        },
        floating = {
            if (writeEnabled && state.baseTemplate != null) {
                ExtendedFloatingActionButton(onClick = { nav.navigate(Routes.RcParameter(null)) }, icon = { Icon(Icons.Default.Add, null) }, text = { Text("Parameter") })
            }
        },
    ) {
        when (val base = state.base) {
            Load.Idle, Load.Loading -> items(3) { SkeletonCard(3) }
            is Load.Problem -> item { ProblemCard(base.problem, actions) }
            is Load.Ready -> {
                val template = state.current ?: return@ScreenScaffold
                item("status") {
                    SyncStatus(base.result, base.refreshing)
                    StatusCard(base.result.data, writeEnabled)
                }
                if (state.hasChanges) {
                    item("pending") {
                        FlatCard(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.medium) {
                            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                IconBadge(Icons.Default.EditNote, MaterialTheme.colorScheme.primary, size = 36.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("${state.diff?.totalChanges ?: 0} unpublished change(s)", style = MaterialTheme.typography.titleSmall)
                                    Text("Local draft only. Nothing is live until you publish.", style = MaterialTheme.typography.bodySmall)
                                }
                                OutlinedButton(onClick = store::discardDraft) { Text("Discard") }
                                Spacer(Modifier.width(8.dp))
                                Button(onClick = { nav.navigate(Routes.RcReview) }) { Text("Review") }
                            }
                        }
                    }
                }
                item("search") {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        placeholder = { Text("Search keys, values, descriptions") },
                        singleLine = true,
                        shape = RoundedCornerShape(50),
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            unfocusedBorderColor = FireLens.colors.hairline,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item("groups") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(group == ALL, { group = ALL }, { Text("All (${template.parameters.size})") })
                        if (template.parameters.any { it.group == null }) {
                            FilterChip(group == UNGROUPED, { group = UNGROUPED }, { Text("Ungrouped") })
                        }
                        template.groups.forEach { g ->
                            FilterChip(group == g.name, { group = g.name }, { Text("${g.name} (${g.parameterKeys.size})") })
                        }
                    }
                }
                if (group != ALL && group != UNGROUPED) {
                    template.groups.firstOrNull { it.name == group }?.description?.let { d -> item("groupdesc") { InfoNote(d) } }
                }
                val filtered = template.parameters.filter { p ->
                    (group == ALL || (group == UNGROUPED && p.group == null) || p.group == group) &&
                        (query.isBlank() || p.key.contains(query, true) || p.description?.contains(query, true) == true ||
                            p.defaultValue?.display?.contains(query, true) == true)
                }
                if (filtered.isEmpty()) {
                    item("empty") {
                        EmptyState(
                            if (template.parameters.isEmpty()) "No parameters" else "No matches",
                            if (template.parameters.isEmpty()) "This project's Remote Config template has no parameters yet." else "Try a different search or group.",
                        )
                    }
                }
                items(filtered, key = { "p:" + it.key }) { p -> ParameterRow(p, template.conditions.size) { nav.navigate(Routes.RcParameter(p.key)) } }
                if (template.conditions.isNotEmpty()) {
                    item("conditions") {
                        SectionCard("Conditions", subtitle = "Evaluated in this order; conditions are kept unchanged on publish") {
                            template.conditions.forEach { c ->
                                Text(c.name, style = MaterialTheme.typography.titleSmall)
                                Text(c.expression, style = MonoStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.padding(4.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusCard(t: TemplateWithEtag, writeEnabled: Boolean) {
    val v = t.template.version
    SectionCard(
        title = v?.let { "Version ${it.versionNumber}" } ?: "Template",
        subtitle = listOfNotNull(
            v?.updateTime?.let { parseRfc3339(it)?.let(::formatDateTime) },
            v?.updateUserEmail,
            v?.updateOrigin?.lowercase()?.replace('_', ' '),
        ).joinToString(" · ").ifBlank { null },
        action = {
            if (writeEnabled) {
                StatusPill("Write mode", FireLens.colors.warning)
            } else {
                StatusPill("Read-only", FireLens.colors.success)
            }
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile("Parameters", t.template.parameters.size, FireLens.colors.chart[0], Modifier.weight(1f))
            StatTile("Conditions", t.template.conditions.size, FireLens.colors.chart[1], Modifier.weight(1f))
            StatTile("Groups", t.template.groups.size, FireLens.colors.chart[2], Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        v?.description?.takeIf { it.isNotBlank() }?.let { InfoNote(it) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (writeEnabled) Icons.Default.LockOpen else Icons.Default.Lock, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 6.dp))
            Text(
                if (writeEnabled) "Edits create a local draft. Publishing requires review, server validation and confirmation."
                else "Read-only. Turn on write mode in Settings to edit, publish or roll back.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatTile(label: String, value: Int, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(MaterialTheme.shapes.medium).background(color.copy(alpha = 0.09f)).padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(value.toString(), style = MaterialTheme.typography.headlineSmall, color = color)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun typeColor(type: RcValueType): Color = when (type) {
    RcValueType.BOOLEAN -> FireLens.colors.chart[2]
    RcValueType.NUMBER -> FireLens.colors.chart[1]
    RcValueType.JSON -> FireLens.colors.chart[6]
    RcValueType.STRING -> FireLens.colors.chart[0]
    RcValueType.PARAMETER_VALUE_TYPE_UNSPECIFIED -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun ParameterRow(p: RcParameter, @Suppress("UNUSED_PARAMETER") conditionCount: Int, onClick: () -> Unit) {
    FlatCard(onClick = onClick, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.key, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                StatusPill(p.valueType.label, typeColor(p.valueType))
            }
            p.description?.let {
                Spacer(Modifier.height(2.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                p.defaultValue?.display ?: "(no default value)",
                style = MonoStyle,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 10.dp, vertical = 8.dp),
            )
            val meta = listOfNotNull(
                p.group?.let { "Group: $it" },
                p.conditionalValues.takeIf { it.isNotEmpty() }?.let { "${it.size} conditional value(s)" },
            )
            if (meta.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(meta.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
