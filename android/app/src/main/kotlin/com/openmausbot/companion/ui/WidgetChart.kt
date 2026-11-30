package com.openmausbot.companion.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.math.min

private data class ChartSeries(val key: String, val label: String, val mark: String, val group: String)
private data class ChartBar(val group: Int, val series: Int, val from: Double, val to: Double)

@Composable
internal fun WidgetChart(node: ChatWidgetNode) {
    val data = remember(node) {
        (node.props["data"] as? JsonArray).orEmpty().take(100).mapNotNull { it as? JsonObject }
    }
    val series = remember(node) {
        (node.props["series"] as? JsonArray).orEmpty().take(4).mapIndexedNotNull { index, value ->
            val spec = value as? JsonObject ?: return@mapIndexedNotNull null
            val key = spec.string("dataKey") ?: return@mapIndexedNotNull null
            ChartSeries(
                key,
                spec.string("label") ?: key,
                spec.string("type")?.takeIf { it == "line" || it == "area" } ?: "bar",
                spec.string("stack")?.let { "stack:$it" } ?: "series:$index",
            )
        }
    }
    if (data.isEmpty() || series.isEmpty()) return

    val axis = (node.props["xAxis"] as? JsonObject)?.string("dataKey")
    val labels = data.mapIndexed { index, row ->
        (axis?.let(row::get) as? JsonPrimitive)?.content ?: "${index + 1}"
    }
    val values = remember(data, series) {
        data.map { row ->
            series.map { (row[it.key] as? JsonPrimitive)?.doubleOrNull?.takeIf(Double::isFinite) }
        }
    }
    val scale = values.flatten().filterNotNull().maxOfOrNull { abs(it) }?.takeIf { it > 0 } ?: 1.0
    val groups = series.filter { it.mark == "bar" }.map { it.group }.distinct()
    val bars = values.map { row ->
        val positives = DoubleArray(groups.size)
        val negatives = DoubleArray(groups.size)
        series.mapIndexedNotNull { index, spec ->
            val value = row[index]?.div(scale) ?: return@mapIndexedNotNull null
            if (spec.mark != "bar") return@mapIndexedNotNull null
            val group = groups.indexOf(spec.group)
            val totals = if (value >= 0) positives else negatives
            val from = totals[group]
            totals[group] += value
            ChartBar(group, index, from, totals[group])
        }
    }
    val points = values.flatten().filterNotNull().map { it / scale } + bars.flatten().map { it.to }
    val low = minOf(0.0, points.minOrNull() ?: 0.0)
    val high = maxOf(0.0, points.maxOrNull() ?: 0.0)
    val range = (high - low).takeIf { it > 0 } ?: 1.0
    val colors = MaterialTheme.colorScheme
    val palette = listOf(colors.primary, colors.tertiary, colors.secondary, colors.error)
    var showValues by rememberSaveable { mutableStateOf(false) }

    Canvas(
        Modifier.fillMaxWidth().height(152.dp).semantics {
            contentDescription = "Chart. ${series.joinToString { it.label }}. Use View chart data for the values."
        },
    ) {
        val band = size.width / data.size
        fun y(value: Double) = ((high - value) / range).toFloat() * size.height
        fun x(index: Int) = (index + 0.5f) * band
        val zero = y(0.0)
        drawLine(colors.outlineVariant, Offset(0f, zero), Offset(size.width, zero), 1.dp.toPx())
        bars.forEachIndexed { row, entries ->
            val width = band * 0.8f / groups.size.coerceAtLeast(1)
            entries.forEach { bar ->
                val from = y(bar.from)
                val to = y(bar.to)
                drawRect(
                    color = palette[bar.series],
                    topLeft = Offset(row * band + band * 0.1f + width * bar.group, min(from, to)),
                    size = Size(width * 0.9f, abs(to - from)),
                )
            }
        }
        series.forEachIndexed { index, spec ->
            if (spec.mark == "bar") return@forEachIndexed
            val color = palette[index]
            var previous: Offset? = null
            values.forEachIndexed { row, point ->
                val value = point[index]
                val next = value?.let { Offset(x(row), y(it / scale)) }
                val start = previous
                if (next != null && start != null) {
                    if (spec.mark == "area") {
                        val area = Path().apply {
                            moveTo(start.x, zero)
                            lineTo(start.x, start.y)
                            lineTo(next.x, next.y)
                            lineTo(next.x, zero)
                            close()
                        }
                        drawPath(area, color.copy(alpha = 0.2f))
                    }
                    drawLine(color, start, next, 2.dp.toPx())
                }
                if (next != null) drawCircle(color, radius = 2.dp.toPx(), center = next)
                previous = next
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(labels.first().take(24), style = MaterialTheme.typography.labelSmall)
        if (labels.size > 1) Text(labels.last().take(24), style = MaterialTheme.typography.labelSmall)
    }
    if ((node.props["showLegend"] as? JsonPrimitive)?.content != "false") {
        Column {
            series.forEachIndexed { index, value ->
                Text(value.label.take(80), color = palette[index], style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    TextButton(onClick = { showValues = !showValues }) {
        Text(if (showValues) "Hide chart data" else "View chart data")
    }
    if (showValues) {
        values.forEachIndexed { index, row ->
            Text(
                labels[index].take(80) + ": " + series.zip(row).joinToString { (item, value) ->
                    "${item.label.take(80)} ${value ?: "—"}"
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
