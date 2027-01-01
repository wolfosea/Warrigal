// SPDX-License-Identifier: MPL-2.0
package network.columba.app.tools

import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** A point to draw: how far along the time range (0 to 1) and the value there. */
data class ChartPoint(
    val x: Float,
    val value: Float,
)

/** The samples inside [range] that have a value, placed along it. */
fun chartPoints(samples: List<Sample>, range: HistoryRange, now: Long, value: (Sample) -> Double?): List<ChartPoint> {
    val start = now - range.millis
    return samples
        .filter { it.at in start..now }
        .mapNotNull { sample ->
            value(sample)?.let { ChartPoint((sample.at - start).toFloat() / range.millis, it.toFloat()) }
        }
}

/** One measure over time: its name, latest figure, spread, and a filled line. */
@Composable
fun HistoryChart(
    title: String,
    unit: String,
    points: List<ChartPoint>,
    range: HistoryRange,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    if (points.isEmpty()) return
    val low = points.minOf { it.value }
    val high = points.maxOf { it.value }
    val average = points.map { it.value }.average().toFloat()
    val grid = MaterialTheme.colorScheme.outlineVariant
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text("${figure(points.last().value)} $unit", style = MaterialTheme.typography.titleSmall, color = color)
        }
        Text(
            "low ${figure(low)}  ·  average ${figure(average)}  ·  high ${figure(high)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(96.dp)
                .semantics { contentDescription = "$title graph, ${points.size} tests" },
        ) {
            val inset = 6.dp.toPx()
            // A flat line sits in the middle rather than on the floor.
            val span = if (high - low < 1e-3f) 1f else high - low
            val floor = if (high - low < 1e-3f) low - span / 2 else low
            val spots =
                points.map {
                    Offset(
                        inset + it.x * (size.width - 2 * inset),
                        size.height - inset - (it.value - floor) / span * (size.height - 2 * inset),
                    )
                }
            listOf(inset, size.height / 2, size.height - inset).forEach { y ->
                drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            }
            if (spots.size > 1) {
                val line =
                    Path().apply {
                        moveTo(spots.first().x, spots.first().y)
                        spots.drop(1).forEach { lineTo(it.x, it.y) }
                    }
                val area =
                    Path().apply {
                        addPath(line)
                        lineTo(spots.last().x, size.height)
                        lineTo(spots.first().x, size.height)
                        close()
                    }
                drawPath(area, color.copy(alpha = 0.12f))
                drawPath(line, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
            }
            spots.forEach { drawCircle(color, radius = 3.dp.toPx(), center = it) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val now = System.currentTimeMillis()
            Text(DateUtils.getRelativeTimeSpanString(now - range.millis).toString(), style = MaterialTheme.typography.labelSmall)
            Text("now", style = MaterialTheme.typography.labelSmall)
        }
    }
}

private fun figure(value: Float): String {
    val tenths = (value * 10).roundToInt()
    return if (tenths % 10 == 0) (tenths / 10).toString() else (tenths / 10f).toString()
}
