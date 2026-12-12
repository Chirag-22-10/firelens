package app.firelens.feature.remoteconfig

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.firelens.core.designsystem.Banner
import app.firelens.core.designsystem.FireLens
import app.firelens.core.designsystem.InfoNote
import app.firelens.core.designsystem.MonoStyle
import app.firelens.core.designsystem.SectionCard
import app.firelens.core.platform.PlatformActions
import app.firelens.core.ui.LocalNavigator
import app.firelens.core.ui.ScreenScaffold
import org.koin.compose.koinInject

/** One editable value slot (default or conditional). */
private class ValueSlot(val condition: String?, initial: RcValue?) {
    val special: RcValue.Special? = initial as? RcValue.Special
    var useInAppDefault by mutableStateOf(initial is RcValue.InAppDefault)
    val editor = JsonEditorState((initial as? RcValue.Explicit)?.value.orEmpty())

    fun toValue(): RcValue = special ?: if (useInAppDefault) RcValue.InAppDefault else RcValue.Explicit(editor.text)
}

@Composable
fun ParameterEditorScreen(originalKey: String?, store: RemoteConfigStore = koinInject(), platform: PlatformActions = koinInject()) {
    val state by store.state.collectAsState()
    val writeEnabled by store.writeEnabled.collectAsState()
    val nav = LocalNavigator.current
    val template = state.current ?: run {
        ScreenScaffold("Parameter", null, showBack = true) { item { Text("Template not loaded.") } }
        return
    }
    val existing = originalKey?.let { template.parameter(it) }
    val readOnly = !writeEnabled

    var key by remember { mutableStateOf(existing?.key.orEmpty()) }
    var group by remember { mutableStateOf(existing?.group.orEmpty()) }
    var type by remember { mutableStateOf(existing?.valueType ?: RcValueType.STRING) }
    var description by remember { mutableStateOf(existing?.description.orEmpty()) }
    val defaultSlot = remember { ValueSlot(null, existing?.defaultValue ?: RcValue.Explicit("")) }
    val conditional = remember { mutableStateListOf<ValueSlot>().apply { existing?.conditionalValues?.forEach { (c, v) -> add(ValueSlot(c, v)) } } }
    var issues by remember { mutableStateOf<List<ValidationIssue>>(emptyList()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var conditionMenu by remember { mutableStateOf(false) }
    var groupMenu by remember { mutableStateOf(false) }

    fun save() {
        val edit = RcParameterEdit(
            key = key.trim(),
            group = group.trim().ifBlank { null },
            valueType = type,
            description = description.trim().ifBlank { null },
            defaultValue = defaultSlot.toValue(),
            conditionalValues = conditional.map { it.condition!! to it.toValue() },
        )
        issues = store.applyEdit(edit, originalKey)
        if (issues.none { it.blocking }) nav.back()
    }

    ScreenScaffold(
        title = when {
            existing == null -> "New parameter"
            readOnly -> existing.key
            else -> "Edit ${existing.key}"
        },
        context = null,
        showBack = true,
        actions = {
            if (existing != null && !readOnly) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Delete parameter") }
        },
    ) {
        item("banner") {
            if (readOnly) Banner("Read-only mode: values can be viewed and copied. Enable write mode in Settings to edit.", FireLens.colors.info)
            issues.forEach { Banner(it.message, if (it.blocking) FireLens.colors.critical else FireLens.colors.warning) }
        }
        item("meta") {
            SectionCard("Parameter") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        key, { key = it }, Modifier.fillMaxWidth(), label = { Text("Key") }, singleLine = true, readOnly = readOnly,
                        isError = key.isNotBlank() && TemplateValidator.validateKey(key.trim()) != null,
                        supportingText = { TemplateValidator.validateKey(key.trim())?.takeIf { key.isNotBlank() }?.let { Text(it) } },
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(group, { group = it }, Modifier.weight(1f), label = { Text("Parameter group (optional)") }, singleLine = true, readOnly = readOnly)
                        if (!readOnly && template.groups.isNotEmpty()) {
                            TextButton(onClick = { groupMenu = true }) { Text("Pick") }
                            DropdownMenu(groupMenu, { groupMenu = false }) {
                                DropdownMenuItem(text = { Text("(none)") }, onClick = { group = ""; groupMenu = false })
                                template.groups.forEach { g -> DropdownMenuItem(text = { Text(g.name) }, onClick = { group = g.name; groupMenu = false }) }
                            }
                        }
                    }
                    Text("Data type", style = MaterialTheme.typography.labelLarge)
                    val types = listOf(RcValueType.STRING, RcValueType.NUMBER, RcValueType.BOOLEAN, RcValueType.JSON)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        types.forEachIndexed { i, t ->
                            SegmentedButton(
                                selected = type == t,
                                onClick = { if (!readOnly) type = t },
                                shape = SegmentedButtonDefaults.itemShape(i, types.size),
                            ) { Text(t.label) }
                        }
                    }
                    OutlinedTextField(description, { description = it }, Modifier.fillMaxWidth(), label = { Text("Description") }, readOnly = readOnly, minLines = 2)
                }
            }
        }
        item("default") {
            SectionCard("Default value") { ValueEditor(defaultSlot, type, readOnly, platform) }
        }
        item("conditional") {
            SectionCard(
                "Conditional values",
                subtitle = if (template.conditions.isEmpty()) "No conditions in this template" else "Overrides applied when a condition matches",
            ) {
                conditional.forEachIndexed { index, slot ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(slot.condition.orEmpty(), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        if (!readOnly) IconButton(onClick = { conditional.removeAt(index) }) { Icon(Icons.Default.Close, "Remove conditional value") }
                    }
                    template.conditions.firstOrNull { it.name == slot.condition }?.let { Text(it.expression, style = MonoStyle, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    ValueEditor(slot, type, readOnly, platform)
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                }
                val unused = template.conditions.filter { c -> conditional.none { it.condition == c.name } }
                if (!readOnly && unused.isNotEmpty()) {
                    OutlinedButton(onClick = { conditionMenu = true }) { Text("Add conditional value") }
                    DropdownMenu(conditionMenu, { conditionMenu = false }) {
                        unused.forEach { c ->
                            DropdownMenuItem(text = { Text(c.name) }, onClick = { conditional.add(ValueSlot(c.name, RcValue.Explicit(""))); conditionMenu = false })
                        }
                    }
                    InfoNote("Creating or editing conditions themselves is done in the Firebase console; FireLens preserves them as-is.")
                }
            }
        }
        if (!readOnly) {
            item("save") {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = nav.back, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    Button(onClick = ::save, modifier = Modifier.weight(1f)) { Text("Save to draft") }
                }
                InfoNote("Saving updates the local draft only. Review and publish from the Remote Config tab.")
            }
        }
    }

    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${existing.key}?") },
            text = { Text("The parameter is removed from your local draft. It stays live until you publish the draft.") },
            confirmButton = { TextButton(onClick = { store.deleteParameter(existing.key); confirmDelete = false; nav.back() }) { Text("Delete from draft") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ValueEditor(slot: ValueSlot, type: RcValueType, readOnly: Boolean, platform: PlatformActions) {
    if (slot.special != null) {
        InfoNote("This is a ${slot.special.kind} value managed by Firebase (rollouts, personalization or A/B Testing). It is preserved unchanged and cannot be edited here.")
        Text(JsonTools.prettyPrint(slot.special.raw), style = MonoStyle)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Use in-app default", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(slot.useInAppDefault, { if (!readOnly) slot.useInAppDefault = it }, enabled = !readOnly)
    }
    if (slot.useInAppDefault) return
    when (type) {
        RcValueType.JSON -> JsonEditor(slot.editor, readOnly = readOnly)
        RcValueType.BOOLEAN -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("true", "false").forEach { b ->
                FilterChip(slot.editor.text.trim() == b, { if (!readOnly) slot.editor.setText(b) }, { Text(b) })
            }
        }
        else -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = slot.editor.text,
                    onValueChange = { if (!readOnly) slot.editor.setText(it) },
                    modifier = Modifier.weight(1f),
                    readOnly = readOnly,
                    textStyle = MonoStyle,
                    isError = TemplateValidator.validateValue(type, slot.editor.text) != null,
                    supportingText = { TemplateValidator.validateValue(type, slot.editor.text)?.let { Text(it) } },
                )
                IconButton(onClick = { platform.copyToClipboard("value", slot.editor.text) }) { Icon(Icons.Default.ContentCopy, "Copy value") }
            }
        }
    }
}
