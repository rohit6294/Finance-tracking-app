package com.guptafinance.app.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.guptafinance.app.domain.model.Money
import com.guptafinance.app.ui.theme.AmountStyles

/**
 * The app's charts, drawn on a Compose [Canvas].
 *
 * There is no charting library here, and that is a decision. This app needs exactly two
 * pictures — a ring showing where a month's spending went, and a row of bars showing which
 * days it went out on — and a library that draws thirty chart types would add a dependency,
 * its own theming layer, and its own animation model to supply two of them. Sixty lines of
 * `drawArc` and `drawRoundRect` are also the only version that can be told to use
 * [com.guptafinance.app.ui.theme.MoneyPalette] and nothing else.
 *
 * Neither chart draws text inside the canvas. Labels are composables around it, which keeps
 * font scaling, RTL and accessibility working the way the rest of the app does.
 */

data class ChartSlice(
    val label: String,
    val valuePaise: Long,
    val color: Color,
    val emoji: String = "",
)

/**
 * A ring chart of where money went.
 *
 * A ring rather than a filled pie because the middle is the most valuable space on the chart —
 * it holds the total, which is the number the user came to read. Slices below a half percent
 * are still drawn: dropping them would make the ring not add up, and a chart that silently
 * omits data is worse than a chart with a hairline in it.
 */
@Composable
fun DonutChart(
    slices: List<ChartSlice>,
    modifier: Modifier = Modifier,
    centerLabel: String = "",
    centerValuePaise: Long? = null,
    thicknessDp: Int = 26,
) {
    val total = slices.sumOf { it.valuePaise }
    val empty = MaterialTheme.colorScheme.surfaceVariant
    Box(contentAlignment = Alignment.Center, modifier = modifier) {
        Canvas(Modifier.fillMaxWidth().height(200.dp)) {
            val thickness = thicknessDp.dp.toPx()
            val diameter = minOf(size.width, size.height) - thickness
            if (diameter <= 0f) return@Canvas
            val topLeft = Offset(
                x = (size.width - diameter) / 2f,
                y = (size.height - diameter) / 2f,
            )
            val arcSize = Size(diameter, diameter)
            val stroke = Stroke(width = thickness, cap = StrokeCap.Butt)

            if (total <= 0L) {
                drawArc(
                    color = empty,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = stroke,
                )
                return@Canvas
            }

            // -90 so the first slice starts at twelve o'clock, where the eye starts.
            var startAngle = -90f
            slices.forEach { slice ->
                val sweep = 360f * (slice.valuePaise.toFloat() / total.toFloat())
                drawArc(
                    color = slice.color,
                    startAngle = startAngle,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = stroke,
                )
                startAngle += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (centerValuePaise != null) {
                Text(text = Money.format(centerValuePaise), style = AmountStyles.headline)
            }
            if (centerLabel.isNotBlank()) {
                Text(
                    text = centerLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** The key to a [DonutChart]: colour, name, amount and share, one row each. */
@Composable
fun ChartLegend(
    slices: List<ChartSlice>,
    modifier: Modifier = Modifier,
    onSliceClick: ((Int) -> Unit)? = null,
) {
    val total = slices.sumOf { it.valuePaise }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        slices.forEachIndexed { index, slice ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (onSliceClick == null) {
                            Modifier
                        } else {
                            Modifier.clickable { onSliceClick(index) }
                        },
                    )
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Box(Modifier.size(12.dp).background(slice.color, CircleShape))
                Spacer(Modifier.size(10.dp))
                Text(
                    text = if (slice.emoji.isBlank()) slice.label else "${slice.emoji}  ${slice.label}",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = Money.format(slice.valuePaise),
                    style = AmountStyles.caption,
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    // Integer percent: a spending breakdown does not need decimal places, and
                    // the column stays the same width for every row.
                    text = if (total <= 0L) "—" else "${(slice.valuePaise * 100 / total)}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * One bar per day of the month.
 *
 * Days with nothing spent are drawn as a faint baseline rather than skipped, so the gaps are
 * visible — the shape of a month is as much about the quiet days as the loud ones, and a chart
 * that only plots the days with data compresses a fortnight of nothing into a smooth line.
 */
@Composable
fun DailyBarChart(
    /** Paise per day, index 0 = the 1st. Length is the month's real day count. */
    dailyPaise: List<Long>,
    modifier: Modifier = Modifier,
    barColor: Color = MaterialTheme.colorScheme.primary,
    todayIndex: Int? = null,
) {
    val baseline = MaterialTheme.colorScheme.surfaceVariant
    val todayColor = MaterialTheme.colorScheme.tertiary
    val peak = dailyPaise.maxOrNull() ?: 0L
    Canvas(modifier.fillMaxWidth().height(120.dp)) {
        if (dailyPaise.isEmpty()) return@Canvas
        val slot = size.width / dailyPaise.size
        val barWidth = (slot * 0.62f).coerceAtLeast(1.5f)
        val radius = CornerRadius(barWidth / 2f, barWidth / 2f)
        val minimumVisible = 2.dp.toPx()
        dailyPaise.forEachIndexed { index, paise ->
            val fraction = if (peak <= 0L) 0f else paise.toFloat() / peak.toFloat()
            val barHeight = (size.height * fraction).coerceAtLeast(minimumVisible)
            val left = index * slot + (slot - barWidth) / 2f
            drawRoundRect(
                color = when {
                    paise <= 0L -> baseline
                    index == todayIndex -> todayColor
                    else -> barColor
                },
                topLeft = Offset(left, size.height - barHeight),
                size = Size(barWidth, barHeight),
                cornerRadius = radius,
            )
        }
    }
}

/**
 * Distinct colours for chart slices, used when a category has no colour of its own.
 *
 * Ordered so that adjacent slices never share a hue family — a ring whose neighbouring
 * wedges are two blues has no boundary the eye can find.
 */
internal val fallbackSliceColors: List<Color> = listOf(
    Color(0xFF00796B),
    Color(0xFFEF6C00),
    Color(0xFF3949AB),
    Color(0xFF7CB342),
    Color(0xFFAD1457),
    Color(0xFF00838F),
    Color(0xFF6D4C41),
    Color(0xFF5E35B1),
    Color(0xFFF9A825),
    Color(0xFF2E7D32),
)

/** The colour to draw a category in: its own if it has one, otherwise a stable fallback. */
internal fun sliceColor(colorArgb: Long?, index: Int): Color =
    colorArgb?.let { Color(it.toInt()) }
        ?: fallbackSliceColors[index % fallbackSliceColors.size]
