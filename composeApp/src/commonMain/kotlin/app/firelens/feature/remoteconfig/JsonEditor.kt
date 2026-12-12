package app.firelens.feature.remoteconfig

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FormatAlignLeft
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.firelens.core.designsystem.FireLens
import app.firelens.core.designsystem.MonoStyle
import app.firelens.core.platform.PlatformActions
import org.koin.compose.koinInject

/** Editor state with bounded undo/redo history. */
@Stable
class JsonEditorState(initial: String) {
    var value by mutableStateOf(TextFieldValue(initial))
        private set
    private val undoStack = ArrayDeque<TextFieldValue>()
    private val redoStack = ArrayDeque<TextFieldValue>()
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set

    val text: String get() = value.text

    fun onChange(new: TextFieldValue) {
        if (new.text != value.text) {
            push(undoStack, value)
            redoStack.clear()
        }
        value = new
        sync()
    }

    fun setText(text: String) = onChange(TextFieldValue(text, TextRange(0)))

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        push(redoStack, value)
        value = prev
        sync()
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        push(undoStack, value)
        value = next
        sync()
    }

    /** Selects the next occurrence of [query] after the cursor (wrapping). Returns false if absent. */
    fun findNext(query: String): Boolean {
        if (query.isEmpty()) return false
        val from = value.selection.max
        val idx = value.text.indexOf(query, from, ignoreCase = true).takeIf { it >= 0 }
            ?: value.text.indexOf(query, 0, ignoreCase = true).takeIf { it >= 0 } ?: return false
        value = value.copy(selection = TextRange(idx, idx + query.length))
        return true
    }

    private fun push(stack: ArrayDeque<TextFieldValue>, v: TextFieldValue) {
        stack.addLast(v)
        if (stack.size > MAX_HISTORY) stack.removeFirst()
    }

    private fun sync() {
        canUndo = undoStack.isNotEmpty()
        canRedo = redoStack.isNotEmpty()
    }

    companion object {
        const val MAX_HISTORY = 200
    }
}

/** Syntax highlighting is skipped above this size to keep typing smooth on large values. */
private const val HIGHLIGHT_LIMIT = 60_000

private class JsonHighlighter(private val colors: Map<JsonTokenType, Color>) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (text.length > HIGHLIGHT_LIMIT) return TransformedText(text, OffsetMapping.Identity)
        val styled = buildAnnotatedString {
            append(text.text)
            JsonTools.tokenize(text.text).forEach { t ->
                colors[t.type]?.let { addStyle(SpanStyle(color = it), t.start, t.end) }
            }
        }
        return TransformedText(styled, OffsetMapping.Identity)
    }

    override fun equals(other: Any?) = other is JsonHighlighter && other.colors == colors
    override fun hashCode() = colors.hashCode()
}

/**
 * Mobile-friendly JSON editor: line numbers, syntax highlighting, live validation with line/column errors,
 * format and minify, search, copy/paste, and undo/redo. Lines do not wrap, so line numbers stay aligned.
 */
@Composable
fun JsonEditor(
    state: JsonEditorState,
    modifier: Modifier = Modifier,
    readOnly: Boolean = false,
    minHeight: Int = 160,
    maxHeight: Int = 420,
    requireJson: Boolean = true,
) {
    val platform = koinInject<PlatformActions>()
    val c = FireLens.colors
    val highlighter = remember(c) {
        JsonHighlighter(
            mapOf(
                JsonTokenType.KEY to c.info,
                JsonTokenType.STRING to c.success,
                JsonTokenType.NUMBER to c.warning,
                JsonTokenType.LITERAL to c.critical,
            ),
        )
    }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    val check = remember(state.text) { if (requireJson && state.text.length < 2_000_000) JsonTools.validate(state.text) else JsonCheck.Valid }

    Column(modifier) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            if (!readOnly) {
                IconButton(onClick = state::undo, enabled = state.canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
                IconButton(onClick = state::redo, enabled = state.canRedo) { Icon(Icons.AutoMirrored.Filled.Redo, "Redo") }
                if (requireJson) {
                    IconButton(onClick = {
                        message = runCatching { state.setText(JsonTools.format(state.text)); "Formatted" }.getOrElse { it.message }
                    }) { Icon(Icons.Default.FormatAlignLeft, "Format JSON") }
                    IconButton(onClick = {
                        message = runCatching { state.setText(JsonTools.minify(state.text)); "Minified" }.getOrElse { it.message }
                    }) { Icon(Icons.Default.Compress, "Minify JSON") }
                }
            }
            IconButton(onClick = { searchOpen = !searchOpen }) { Icon(Icons.Default.Search, "Search") }
            IconButton(onClick = { platform.copyToClipboard("JSON", state.text); message = "Copied to clipboard" }) { Icon(Icons.Default.ContentCopy, "Copy") }
            if (!readOnly) {
                IconButton(onClick = {
                    platform.readClipboard()?.let { state.setText(it); message = "Pasted from clipboard" } ?: run { message = "Clipboard is empty" }
                }) { Icon(Icons.Default.ContentPaste, "Paste (replace)") }
            }
        }
        if (searchOpen) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Find") })
                TextButton(onClick = { if (!state.findNext(query)) message = "\"$query\" not found" }) { Text("Next") }
            }
        }
        Surface(
            shape = MaterialTheme.shapes.small,
            border = BorderStroke(1.dp, if (check is JsonCheck.Invalid) c.critical else MaterialTheme.colorScheme.outlineVariant),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            modifier = Modifier.fillMaxWidth().heightIn(min = minHeight.dp, max = maxHeight.dp),
        ) {
            Row(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                val lines = state.text.count { it == '\n' } + 1
                Text(
                    (1..lines).joinToString("\n"),
                    style = MonoStyle.copy(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), textAlign = TextAlign.End),
                    modifier = Modifier.widthIn(min = 28.dp).padding(start = 6.dp, end = 8.dp),
                )
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    BasicTextField(
                        value = state.value,
                        onValueChange = { if (!readOnly) state.onChange(it) },
                        readOnly = readOnly,
                        textStyle = MonoStyle.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        visualTransformation = if (requireJson) highlighter else VisualTransformation.None,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None),
                        modifier = Modifier.widthIn(min = 600.dp).padding(end = 12.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (requireJson) {
                when (check) {
                    JsonCheck.Valid -> {
                        Icon(Icons.Default.CheckCircle, null, tint = c.success, modifier = Modifier.padding(end = 4.dp).width(14.dp))
                        Text("Valid JSON · ${state.text.length} chars", style = MaterialTheme.typography.labelSmall, color = c.success)
                    }
                    is JsonCheck.Invalid -> {
                        Icon(Icons.Default.ErrorOutline, null, tint = c.critical, modifier = Modifier.padding(end = 4.dp).width(14.dp))
                        Text(check.display, style = MaterialTheme.typography.labelSmall, color = c.critical)
                    }
                }
            } else {
                Text("${state.text.length} chars", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        message?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Suppress("unused")
private val keepArrangement = Arrangement.Start
