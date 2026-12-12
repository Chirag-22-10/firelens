package app.firelens.core.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.firelens.core.util.compact
import app.firelens.core.util.percent

data class ChartSeries(val name: String, val values: List<Double>, val color: Color, val dashed: Boolean = false)

/**
 * Interactive multi-series line chart drawn with Canvas. Tap or drag to inspect a point.
 */
@Composable
fun LineChart(
    series: List<ChartSeries>,
    labels: List<String>,
    modifier: Modifier = Modifier,
    height: Int = 180,
    filled: Boolean = true,
    valueFormatter: (Double) -> String = { it.compact() },
) {
    if (labels.isEmpty() || series.all { it.values.isEmpty() }) {
        Text("No data for this period", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val measurer = rememberTextMeasurer()
    val axisColor = FireLens.colors.hairline
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val tooltipBg = MaterialTheme.colorScheme.inverseSurface
    val tooltipFg = MaterialTheme.colorScheme.inverseOnSurface
    var selected by remember(labels) { mutableStateOf<Int?>(null) }
    val progress = remember(series) { Animatable(0f) }
    LaunchedEffect(series) { progress.animateTo(1f, tween(700)) }

    val maxV = (series.flatMap { it.values }.maxOrNull() ?: 0.0).let { if (it <= 0.0) 1.0 else it * 1.1 }
    val description = series.joinToString("; ") { s -> "${s.name}: latest ${s.values.lastOrNull()?.let(valueFormatter) ?: "n/a"}" }

    Column(modifier.semantics { contentDescription = "Line chart. $description" }) {
        Canvas(
            Modifier.fillMaxWidth().height(height.dp)
                .pointerInput(labels) {
                    detectTapGestures { o -> selected = indexAt(o.x, size.width.toFloat(), labels.size, 44.dp.toPx()) }
                }
                .pointerInput(labels) {
                    detectDragGestures(onDragEnd = { }) { change, _ -> selected = indexAt(change.position.x, size.width.toFloat(), labels.size, 44.dp.toPx()) }
                },
        ) {
            val left = 44.dp.toPx()
            val bottom = 20.dp.toPx()
            val w = size.width - left
            val h = size.height - bottom
            val n = labels.size
            fun x(i: Int) = left + if (n <= 1) w / 2 else w * i / (n - 1)
            fun y(v: Double) = (h - (v / maxV * h * progress.value)).toFloat()

            // Grid and y-axis labels
            for (k in 0..3) {
                val gy = h * k / 3
                drawLine(axisColor, Offset(left, gy), Offset(size.width, gy), strokeWidth = 1f, pathEffect = if (k == 3) null else androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
                val value = maxV * (3 - k) / 3
                drawText(measurer, valueFormatter(value), Offset(0f, gy - 7.dp.toPx()), TextStyle(fontSize = 10.sp, color = labelColor))
            }
            // x labels: first, middle, last
            listOf(0, n / 2, n - 1).distinct().forEach { i ->
                val text = labels[i].takeLast(5)
                val layout = measurer.measure(text, TextStyle(fontSize = 10.sp, color = labelColor))
                drawText(layout, topLeft = Offset((x(i) - layout.size.width / 2).coerceIn(left, size.width - layout.size.width), h + 4.dp.toPx()))
            }

            series.forEachIndexed { si, s ->
                if (s.values.isEmpty()) return@forEachIndexed
                val pts = s.values.mapIndexed { i, v -> Offset(x(i), y(v)) }
                val path = smoothPath(pts)
                if (filled && series.size == 1) {
                    val fill = Path().apply {
                        addPath(path)
                        lineTo(pts.last().x, h)
                        lineTo(pts.first().x, h)
                        close()
                    }
                    drawPath(fill, Brush.verticalGradient(listOf(s.color.copy(alpha = 0.32f), s.color.copy(alpha = 0f)), endY = h))
                }
                drawPath(
                    path,
                    s.color,
                    style = Stroke(
                        width = 2.5.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = androidx.compose.ui.graphics.StrokeJoin.Round,
                        pathEffect = if (s.dashed) androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 8f)) else null,
                    ),
                )
                if (!s.dashed && selected == null && progress.value >= 1f) {
                    drawCircle(s.color.copy(alpha = 0.22f), 7.dp.toPx(), pts.last())
                    drawCircle(s.color, 3.5.dp.toPx(), pts.last())
                }
            }

            selected?.let { i ->
                drawLine(labelColor.copy(alpha = 0.4f), Offset(x(i), 0f), Offset(x(i), h), strokeWidth = 1.5f)
                series.forEach { s ->
                    s.values.getOrNull(i)?.let {
                        drawCircle(tooltipFg, 6.dp.toPx(), Offset(x(i), y(it)))
                        drawCircle(s.color, 4.dp.toPx(), Offset(x(i), y(it)))
                    }
                }
                val text = labels[i] + "\n" + series.joinToString("\n") { s -> "${s.name}: ${s.values.getOrNull(i)?.let(valueFormatter) ?: "–"}" }
                val layout = measurer.measure(text, TextStyle(fontSize = 11.sp, color = tooltipFg))
                val pad = 6.dp.toPx()
                val tx = (x(i) + 8.dp.toPx()).let { if (it + layout.size.width + 2 * pad > size.width) x(i) - layout.size.width - 2 * pad - 8.dp.toPx() else it }
                drawRoundRect(tooltipBg, Offset(tx, 4f), Size(layout.size.width + 2 * pad, layout.size.height + 2 * pad), androidx.compose.ui.geometry.CornerRadius(10.dp.toPx(), 10.dp.toPx()))
                drawText(layout, topLeft = Offset(tx + pad, 4f + pad))
            }
        }
        if (series.size > 1) Legend(series.map { it.name to it.color })
    }
}

private fun indexAt(x: Float, width: Float, n: Int, left: Float): Int? {
    if (n == 0) return null
    val usable = (width - left).coerceAtLeast(1f)
    return (((x - left) / usable) * (n - 1)).let { kotlin.math.round(it).toInt() }.coerceIn(0, n - 1)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Legend(items: List<Pair<String, Color>>, modifier: Modifier = Modifier) {
    FlowRow(modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items.forEach { (name, color) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                Spacer(Modifier.width(4.dp))
                Text(name, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

data class BarItem(val label: String, val value: Double, val caption: String? = null, val color: Color? = null)

/** Horizontal bar list: readable on phones, accessible as text. */
@Composable
fun BarList(items: List<BarItem>, modifier: Modifier = Modifier, valueFormatter: (Double) -> String = { it.compact() }) {
    val max = items.maxOfOrNull { it.value }?.takeIf { it > 0 } ?: 1.0
    val default = MaterialTheme.colorScheme.primary
    val progress = remember(items) { Animatable(0f) }
    LaunchedEffect(items) { progress.animateTo(1f, tween(650)) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items.forEach { item ->
            val color = item.color ?: default
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(item.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1)
                    Text(valueFormatter(item.value), style = MaterialTheme.typography.labelLarge)
                    item.caption?.let {
                        Spacer(Modifier.width(6.dp))
                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(5.dp))
                Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    Box(
                        Modifier.fillMaxWidth(((item.value / max).toFloat() * progress.value).coerceIn(0f, 1f)).height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.75f), color))),
                    )
                }
            }
        }
    }
}

/** Minimal trend line without axes, for hero cards and list rows. */
@Composable
fun Sparkline(values: List<Double>, color: Color, modifier: Modifier = Modifier, fill: Boolean = false) {
    if (values.size < 2) return
    val maxV = values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
    val minV = values.minOrNull()?.coerceAtMost(0.0) ?: 0.0
    Canvas(modifier) {
        val range = (maxV - minV).takeIf { it > 0 } ?: 1.0
        val inset = 4.dp.toPx()
        val pts = values.mapIndexed { i, v ->
            Offset(inset + (size.width - 2 * inset) * i / (values.size - 1), (inset + (size.height - 2 * inset) * (1 - (v - minV) / range)).toFloat())
        }
        val path = smoothPath(pts)
        if (fill) {
            val area = Path().apply {
                addPath(path)
                lineTo(pts.last().x, size.height)
                lineTo(pts.first().x, size.height)
                close()
            }
            drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.3f), color.copy(alpha = 0f))))
        }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(color, 3.dp.toPx(), pts.last())
    }
}

/** Smooth curve through [pts] (horizontal-tangent cubic segments; never overshoots between points). */
internal fun smoothPath(pts: List<Offset>): Path = Path().apply {
    if (pts.isEmpty()) return@apply
    moveTo(pts[0].x, pts[0].y)
    for (i in 1 until pts.size) {
        val a = pts[i - 1]
        val b = pts[i]
        val mx = (a.x + b.x) / 2
        cubicTo(mx, a.y, mx, b.y, b.x, b.y)
    }
}

/** Donut chart with centered label; slices are value shares. */
@Composable
fun DonutChart(slices: List<Pair<String, Double>>, colors: List<Color>, centerLabel: String, modifier: Modifier = Modifier, sizeDp: Int = 150) {
    val total = slices.sumOf { it.second }.takeIf { it > 0 } ?: return
    val measurer = rememberTextMeasurer()
    val textColor = MaterialTheme.colorScheme.onSurface
    val progress = remember(slices) { Animatable(0f) }
    LaunchedEffect(slices) { progress.animateTo(1f, tween(700)) }
    Row(modifier.semantics { contentDescription = slices.joinToString { "${it.first} ${(it.second / total).percent(1)}" } }, verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(sizeDp.dp)) {
            val stroke = size.minDimension * 0.13f
            var start = -90f
            slices.forEachIndexed { i, (_, v) ->
                val sweep = (v / total * 360f).toFloat() * progress.value
                drawArc(colors[i % colors.size], start + 1f, (sweep - 2.5f).coerceAtLeast(0.5f), false, topLeft = Offset(stroke / 2, stroke / 2), size = Size(size.width - stroke, size.height - stroke), style = Stroke(stroke, cap = StrokeCap.Butt))
                start += sweep
            }
            val layout = measurer.measure(centerLabel, TextStyle(fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = textColor))
            drawText(layout, topLeft = Offset((size.width - layout.size.width) / 2, (size.height - layout.size.height) / 2))
        }
        Spacer(Modifier.width(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            slices.forEachIndexed { i, (label, v) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(colors[i % colors.size]))
                    Spacer(Modifier.width(6.dp))
                    Text("$label  ${(v / total).percent(1)}", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }
        }
    }
}

/** Utilization bar with threshold coloring (70/85/95/100). */
@Composable
fun UtilizationBar(utilization: Double, modifier: Modifier = Modifier) {
    val c = FireLens.colors
    val color = when {
        utilization >= 0.95 -> c.critical
        utilization >= 0.85 -> c.warning
        utilization >= 0.70 -> Brand.Orange
        else -> c.success
    }
    Box(modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Box(Modifier.fillMaxWidth(utilization.toFloat().coerceIn(0f, 1f)).height(10.dp).clip(RoundedCornerShape(5.dp)).background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.75f), color))))
    }
}
