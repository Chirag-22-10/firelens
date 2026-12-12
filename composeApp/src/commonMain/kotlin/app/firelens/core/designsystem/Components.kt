package app.firelens.core.designsystem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.firelens.core.auth.GoogleScopes
import app.firelens.core.data.DataResult
import app.firelens.core.data.Load
import app.firelens.core.data.ProblemKind
import app.firelens.core.data.UiProblem
import app.firelens.core.util.formatRelative
import app.firelens.core.util.percent
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Max width for content on tablets so cards do not stretch edge to edge. */
val ContentMaxWidth = 1100.dp

/** Flat surface with a hairline border: the base of every card. */
@Composable
fun FlatCard(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    shape: androidx.compose.ui.graphics.Shape = MaterialTheme.shapes.large,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val border = BorderStroke(1.dp, FireLens.colors.hairline)
    if (onClick != null) {
        Surface(onClick = onClick, modifier = modifier, shape = shape, color = color, border = border, content = content)
    } else {
        Surface(modifier = modifier, shape = shape, color = color, border = border, content = content)
    }
}

@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    FlatCard(modifier.fillMaxWidth()) {
        Column(Modifier.animateContentSize().padding(horizontal = 18.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    subtitle?.let {
                        Spacer(Modifier.height(2.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                action?.invoke()
            }
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
}

/** Uppercase group label shown between sections. */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text.uppercase(), style = EyebrowStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

/** Rounded pill showing a relative change, coloured by whether the change is good. */
@Composable
fun ChangeBadge(change: Double, invert: Boolean = false, onHero: Boolean = false, suffix: String? = null) {
    val up = change >= 0
    val good = if (invert) !up else up
    val color = when {
        onHero -> FireLens.colors.onHero
        abs(change) < 0.0005 -> MaterialTheme.colorScheme.onSurfaceVariant
        good -> FireLens.colors.success
        else -> FireLens.colors.critical
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = if (onHero) 0.2f else 0.12f)) {
            Row(Modifier.padding(start = 5.dp, end = 7.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (up) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward, null, tint = color, modifier = Modifier.size(12.dp))
                Spacer(Modifier.width(2.dp))
                Text((if (up) "+" else "") + change.percent(1), style = MaterialTheme.typography.labelSmall, color = color, fontWeight = FontWeight.SemiBold)
            }
        }
        suffix?.let {
            Spacer(Modifier.width(6.dp))
            Text(it, style = MaterialTheme.typography.labelSmall, color = if (onHero) FireLens.colors.onHero.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * A KPI tile. [value] null renders "Unavailable" with the reason: unavailable metrics are never shown as zero.
 */
@Composable
fun MetricCard(
    label: String,
    value: String?,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    caption: String? = null,
    change: Double? = null,
    invertChangeColors: Boolean = false,
    unavailableReason: String? = null,
    accent: Color = MaterialTheme.colorScheme.primary,
) {
    FlatCard(
        modifier = modifier.semantics(mergeDescendants = true) {},
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (icon != null) {
                    Spacer(Modifier.width(6.dp))
                    IconBadge(icon, accent, size = 26.dp)
                }
            }
            Spacer(Modifier.height(10.dp))
            if (value != null) {
                Text(value, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Text("Unavailable", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (change != null && value != null) {
                Spacer(Modifier.height(6.dp))
                ChangeBadge(change, invertChangeColors, suffix = "vs prev.")
            }
            val note = if (value == null) unavailableReason else caption
            note?.let {
                Spacer(Modifier.height(4.dp))
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * Equal-width grid for [MetricCard]s: as many columns of at least [minCellWidth] as fit (max 4),
 * and every tile in a row stretched to the tallest one.
 */
@Composable
fun MetricGrid(modifier: Modifier = Modifier, minCellWidth: Dp = 148.dp, spacing: Dp = 10.dp, content: @Composable () -> Unit) {
    Layout(content, modifier.fillMaxWidth()) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val width = constraints.maxWidth
        val cols = max(1, min(4, (width + gap) / (minCellWidth.roundToPx() + gap)))
        val cell = (width - gap * (cols - 1)) / cols
        val rows = measurables.chunked(cols)
        val placed = rows.map { row ->
            val h = row.maxOf { it.maxIntrinsicHeight(cell) }
            row.map { it.measure(Constraints.fixed(cell, h)) }
        }
        val height = placed.sumOf { r -> r.maxOfOrNull { it.height } ?: 0 } + gap * max(0, placed.size - 1)
        layout(width, height) {
            var y = 0
            placed.forEach { r ->
                r.forEachIndexed { i, p -> p.place(i * (cell + gap), y) }
                y += (r.maxOfOrNull { it.height } ?: 0) + gap
            }
        }
    }
}

/**
 * Hero KPI on the brand gradient: label, big number, change and an optional sparkline.
 * [value] null shows "Unavailable" with [unavailableReason]; never a zero.
 */
@Composable
fun HeroMetric(
    label: String,
    value: String?,
    modifier: Modifier = Modifier,
    change: Double? = null,
    changeSuffix: String? = "vs prev. period",
    trend: List<Double> = emptyList(),
    footnote: String? = null,
    unavailableReason: String? = null,
) {
    val on = FireLens.colors.onHero
    Box(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(FireLens.colors.hero)
            .semantics(mergeDescendants = true) {},
    ) {
        Column(Modifier.padding(20.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = on.copy(alpha = 0.85f))
            Spacer(Modifier.height(6.dp))
            Text(value ?: "Unavailable", style = if (value != null) MaterialTheme.typography.displaySmall else MaterialTheme.typography.titleLarge, color = on)
            if (value == null && unavailableReason != null) {
                Text(unavailableReason, style = MaterialTheme.typography.bodySmall, color = on.copy(alpha = 0.85f))
            }
            if (change != null && value != null) {
                Spacer(Modifier.height(8.dp))
                ChangeBadge(change, onHero = true, suffix = changeSuffix)
            }
            if (trend.size > 1) {
                Spacer(Modifier.height(14.dp))
                Sparkline(trend, on, Modifier.fillMaxWidth().height(56.dp), fill = true)
            }
            footnote?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, style = MaterialTheme.typography.labelSmall, color = on.copy(alpha = 0.8f))
            }
        }
    }
}

@Composable
fun Skeleton(modifier: Modifier = Modifier, height: Int = 16) {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val shift by transition.animateFloat(-1f, 2f, infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart), label = "shimmer")
    val base = FireLens.colors.skeleton
    val highlight = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.55f)
    Box(
        modifier
            .height(height.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(base)
            .background(
                Brush.linearGradient(
                    0f to Color.Transparent,
                    0.5f to highlight,
                    1f to Color.Transparent,
                    start = androidx.compose.ui.geometry.Offset(shift * 600f - 300f, 0f),
                    end = androidx.compose.ui.geometry.Offset(shift * 600f + 300f, 0f),
                ),
            ),
    )
}

@Composable
fun SkeletonCard(lines: Int = 3, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 4.dp).semantics { contentDescription = "Loading" },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Skeleton(Modifier.width(120.dp), 14)
        Skeleton(Modifier.width(180.dp), 28)
        repeat(lines) { Skeleton(Modifier.fillMaxWidth(if (it % 2 == 0) 1f else 0.72f), 12) }
    }
}

@Composable
fun EmptyState(title: String, message: String, modifier: Modifier = Modifier, icon: ImageVector = Icons.Default.Inbox, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp)) }
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        action?.let {
            Spacer(Modifier.height(16.dp))
            it()
        }
    }
}

/** Callbacks for acting on problems: grant scopes, retry, open documentation or settings. */
data class ProblemActions(
    val onGrant: (Set<String>) -> Unit = {},
    val onRetry: () -> Unit = {},
    val onOpenUrl: (String) -> Unit = {},
    val onOpenSettings: (() -> Unit)? = null,
    val onReconnect: (() -> Unit)? = null,
)

@Composable
fun ProblemCard(problem: UiProblem, actions: ProblemActions, modifier: Modifier = Modifier) {
    val (icon, tint) = when (problem.kind) {
        ProblemKind.CONSENT -> Icons.Default.Key to MaterialTheme.colorScheme.primary
        ProblemKind.SETUP -> Icons.Default.Settings to FireLens.colors.info
        ProblemKind.API_DISABLED -> Icons.Default.SyncProblem to FireLens.colors.warning
        ProblemKind.PERMISSION -> Icons.Default.Lock to FireLens.colors.warning
        ProblemKind.OFFLINE -> Icons.Default.CloudOff to MaterialTheme.colorScheme.onSurfaceVariant
        ProblemKind.CONFLICT -> Icons.Default.SyncProblem to FireLens.colors.critical
        ProblemKind.RECONNECT -> Icons.Default.Key to FireLens.colors.warning
        ProblemKind.NO_CONNECTION -> Icons.Default.Key to MaterialTheme.colorScheme.primary
        ProblemKind.ERROR -> Icons.Default.ErrorOutline to FireLens.colors.critical
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = tint.copy(alpha = 0.07f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.18f)),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            IconBadge(icon, tint, size = 34.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(problem.title, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(3.dp))
                Text(problem.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if ((problem.kind == ProblemKind.CONSENT || problem.kind == ProblemKind.RECONNECT) && problem.scopes.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    problem.scopes.forEach {
                        Text("• " + GoogleScopes.describe(it), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (problem.kind) {
                        ProblemKind.CONSENT -> Button(onClick = { actions.onGrant(problem.scopes) }) { Text("Grant access") }
                        ProblemKind.RECONNECT, ProblemKind.NO_CONNECTION ->
                            actions.onReconnect?.let { reconnect -> Button(onClick = reconnect) { Text(if (problem.kind == ProblemKind.NO_CONNECTION) "Connections" else "Reconnect") } }
                        ProblemKind.API_DISABLED -> problem.url?.let { url -> Button(onClick = { actions.onOpenUrl(url) }) { Text("Enable API") } }
                        ProblemKind.SETUP -> actions.onOpenSettings?.let { open -> Button(onClick = open) { Text("Configure") } }
                        else -> Unit
                    }
                    if (problem.kind !in setOf(ProblemKind.CONSENT, ProblemKind.NO_CONNECTION)) {
                        OutlinedButton(onClick = actions.onRetry) { Text("Retry") }
                    }
                }
            }
        }
    }
}

/** "Synced 5 min ago · cached" line with offline/stale indicators. */
@Composable
fun SyncStatus(result: DataResult<*>, refreshing: Boolean = false, modifier: Modifier = Modifier) {
    val color = if (result.isStale) FireLens.colors.warning else MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier) {
        if (refreshing) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp).clip(RoundedCornerShape(1.dp)))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp, top = 2.dp)) {
            if (result.refreshError != null) {
                Icon(Icons.Default.CloudOff, null, tint = color, modifier = Modifier.size(13.dp))
            } else {
                Box(Modifier.size(6.dp).clip(CircleShape).background(if (result.isStale) color else FireLens.colors.success))
            }
            Spacer(Modifier.width(6.dp))
            val parts = buildList {
                add("Synced ${formatRelative(result.fetchedAt)}")
                if (result.fromCache) add("cached")
                if (result.refreshError != null) add("offline – showing cached data")
                else if (result.isStale) add("stale")
            }
            Text(parts.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = color)
        }
    }
}

/** Renders a [Load] with skeleton, problem and content states. */
@Composable
fun <T> LoadSection(
    load: Load<T>,
    actions: ProblemActions,
    modifier: Modifier = Modifier,
    skeletonLines: Int = 3,
    showSync: Boolean = false,
    content: @Composable (T) -> Unit,
) {
    Column(modifier) {
        when (load) {
            Load.Idle, Load.Loading -> SkeletonCard(skeletonLines)
            is Load.Problem -> ProblemCard(load.problem, actions)
            is Load.Ready -> {
                if (showSync) SyncStatus(load.result, load.refreshing)
                content(load.result.data)
            }
        }
    }
}

@Composable
fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(50), color = color.copy(alpha = 0.13f)) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(5.dp))
            Text(text, style = MaterialTheme.typography.labelSmall, color = color, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** Segmented control: equal-width options in a rounded track, the selected one raised. */
@Composable
fun <T> ChoiceChips(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { o ->
            val isSelected = o == selected
            val bg by animateColorAsState(if (isSelected) MaterialTheme.colorScheme.surfaceContainerLowest else Color.Transparent, label = "seg-bg")
            val fg by animateColorAsState(if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant, label = "seg-fg")
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(50)).background(bg)
                    .clickable { onSelect(o) }
                    .semantics { role = Role.Tab; this.selected = isSelected }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label(o), style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1)
            }
        }
    }
}

@Composable
fun InfoNote(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(Icons.Outlined.Info, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp).padding(top = 1.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 6.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.let {
            it()
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            subtitle?.let {
                Spacer(Modifier.height(1.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        } else if (onClick != null) {
            Spacer(Modifier.width(4.dp))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
fun ConfirmTextButton(text: String, onClick: () -> Unit, enabled: Boolean = true) = TextButton(onClick = onClick, enabled = enabled) { Text(text) }

@Composable
fun SmallChip(text: String, onClick: () -> Unit) = AssistChip(onClick = onClick, label = { Text(text) })

val ScreenPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)

@Composable
fun Banner(text: String, color: Color, modifier: Modifier = Modifier, visible: Boolean = true) {
    AnimatedVisibility(visible) {
        Surface(modifier.fillMaxWidth(), color = color.copy(alpha = 0.1f), shape = MaterialTheme.shapes.small, border = BorderStroke(1.dp, color.copy(alpha = 0.2f))) {
            Text(text, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = color)
        }
    }
}

/** Pulsing "LIVE" badge for realtime sections. */
@Composable
fun LiveIndicator(modifier: Modifier = Modifier) {
    val color = FireLens.colors.success
    val transition = rememberInfiniteTransition(label = "live")
    val pulse by transition.animateFloat(0.25f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pulse")
    Surface(modifier, shape = RoundedCornerShape(50), color = color.copy(alpha = 0.12f)) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(color.copy(alpha = pulse)))
            Spacer(Modifier.width(5.dp))
            Text("LIVE", style = EyebrowStyle, color = color)
        }
    }
}
