package com.expensetracker.app.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.expensetracker.app.ui.theme.Caution
import com.expensetracker.app.ui.theme.Credit
import com.expensetracker.app.ui.theme.Terracotta

/**
 * The colours the debt charts use for telling one plan, or one person, from another.
 *
 * Validated rather than chosen by eye: all four clear the lightness band, the chroma floor, 3:1
 * against both cream surfaces, and — on **every** pair, not just neighbouring ones — the CVD
 * separation and normal-vision floors. Lines in these charts cross each other, so adjacent-pair
 * checking would not have been enough. Two earlier candidates (a violet and a magenta) failed
 * the all-pairs check against the blue and the orange and were dropped rather than nudged.
 *
 * Nothing here is ever generated or cycled. A fifth series folds into "Other".
 */
object DebtChartColors {
    val Blue = Color(0xFF2A6FD6)
    val Orange = Color(0xFFD9541F)
    val Aqua = Color(0xFF0E8F62)
    val Brown = Color(0xFF8A4A22)

    /** In fixed order. The nth series always gets the nth colour, whatever is filtered out. */
    val series: List<Color> = listOf(Blue, Orange, Aqua, Brown)

    fun forIndex(index: Int): Color = series[index % series.size]
}

/** A wrapper so every chart carries its own title and the sentence that says how to read it. */
@Composable
fun ChartCard(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            content()
        }
    }
}

// ---- lines ---------------------------------------------------------------------------------

/** One line: a label, its fixed colour, and a value per month. */
data class LineSeries(val label: String, val color: Color, val points: List<Float>)

/** A labelled vertical rule — used to show exactly where an income phase changes. */
data class VerticalMarker(val atIndex: Int, val label: String)

/**
 * Several lines against one shared y-axis.
 *
 * One axis, always. Two measures of different scale get two charts rather than a second y-scale,
 * which is the single easiest way to make a chart lie.
 */
@Composable
fun MultiLineChart(
    series: List<LineSeries>,
    yMaxLabel: String,
    xStartLabel: String,
    xEndLabel: String,
    markers: List<VerticalMarker> = emptyList(),
    modifier: Modifier = Modifier,
) {
    if (series.isEmpty() || series.all { it.points.size < 2 }) {
        EmptyChartNote()
        return
    }
    val longest = series.maxOf { it.points.size }
    val all = series.flatMap { it.points }
    // The floor is zero unless a value goes below it. A month where the surplus is negative is
    // exactly the month worth seeing, so clamping it to the baseline would hide the problem the
    // chart exists to show.
    val yMin = minOf(0f, all.minOrNull() ?: 0f)
    val yMax = (all.maxOrNull() ?: 1f).coerceAtLeast(yMin + 1f)
    val span = (yMax - yMin).coerceAtLeast(1f)
    val grid = MaterialTheme.colorScheme.surfaceVariant
    val markerColor = MaterialTheme.colorScheme.onSurfaceVariant
    val zeroColor = MaterialTheme.colorScheme.onSurface

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            yMaxLabel,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (yMin < 0f) {
            Text(
                "The solid rule is zero — anything below it is a shortfall.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Canvas(Modifier.fillMaxWidth().height(160.dp)) {
            // Recessive grid: four lines, no box, nothing that competes with the data.
            repeat(4) { step ->
                val y = size.height * step / 3f
                drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            }
            // Zero sits inside the plot whenever something went negative; it needs its own line,
            // or a line below it reads as merely small rather than as a shortfall.
            if (yMin < 0f) {
                val zeroY = size.height * (1f - (-yMin / span))
                drawLine(
                    color = zeroColor,
                    start = Offset(0f, zeroY),
                    end = Offset(size.width, zeroY),
                    strokeWidth = 1.5f.dp.toPx(),
                )
            }

            markers.forEach { marker ->
                if (longest > 1 && marker.atIndex in 0 until longest) {
                    val x = size.width * marker.atIndex / (longest - 1).toFloat()
                    drawLine(
                        color = markerColor,
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(
                            floatArrayOf(6.dp.toPx(), 4.dp.toPx()),
                        ),
                    )
                }
            }

            series.forEach { line ->
                if (line.points.size < 2) return@forEach
                val path = Path()
                line.points.forEachIndexed { index, value ->
                    val x = size.width * index / (longest - 1).toFloat()
                    val y = size.height * (1f - ((value - yMin) / span).coerceIn(0f, 1f))
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, color = line.color, style = Stroke(width = 2.dp.toPx()))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                xStartLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            markers.firstOrNull()?.let {
                Text(
                    it.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                xEndLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ChartLegend(series.map { it.label to it.color })
    }
}

// ---- bars ----------------------------------------------------------------------------------

/** One bar: what it is, how big, what to print, and whether it is one of the picks. */
data class BarRow(
    val label: String,
    val value: Double,
    val valueLabel: String,
    val color: Color,
    val tag: String? = null,
)

/**
 * Horizontal bars anchored to a common baseline.
 *
 * Every bar carries its figure as text, so the chart never asks anyone to read a length against
 * an axis to get the number.
 */
@Composable
fun LabeledBarChart(rows: List<BarRow>, modifier: Modifier = Modifier) {
    if (rows.isEmpty()) {
        EmptyChartNote()
        return
    }
    val maxValue = rows.maxOf { it.value }.coerceAtLeast(0.0001)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        rows.forEach { row ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        row.label,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    row.tag?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        row.valueLabel,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth((row.value / maxValue).toFloat().coerceIn(0.02f, 1f))
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(4.dp))
                            .background(row.color),
                    )
                }
            }
        }
    }
}

/** One debt's two interest ratios, against the amber and red lines from Settings. */
data class RatioRow(
    val label: String,
    val accrued: Double,
    val projected: Double,
    val color: Color,
)

/**
 * Accrued and projected interest ratios per debt, with the thresholds drawn across them.
 *
 * The thresholds are the point of the chart, so they are rules on the plot rather than a note
 * underneath it: a bar that crosses the red line should look like a bar that crossed a line.
 */
@Composable
fun RatioBarChart(
    rows: List<RatioRow>,
    amber: Double,
    red: Double,
    modifier: Modifier = Modifier,
) {
    if (rows.isEmpty()) {
        EmptyChartNote()
        return
    }
    val ceiling = maxOf(
        rows.maxOf { maxOf(it.accrued, it.projected) },
        red * 1.25,
    ).coerceAtLeast(0.01)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        rows.forEach { row ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(row.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                RatioBar("Already cost", row.accrued, ceiling, Terracotta, amber, red)
                RatioBar("Still to come", row.projected, ceiling, DebtChartColors.Blue, amber, red)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            LegendDot("Amber ${(amber * 100).toInt()}%", Caution)
            LegendDot("Red ${(red * 100).toInt()}%", MaterialTheme.colorScheme.error)
        }
        ChartLegend(
            listOf(
                "Already cost" to Terracotta,
                "Still to come" to DebtChartColors.Blue,
            ),
        )
    }
}

@Composable
private fun RatioBar(
    label: String,
    value: Double,
    ceiling: Double,
    color: Color,
    amber: Double,
    red: Double,
) {
    val amberColor = Caution
    val redColor = MaterialTheme.colorScheme.error
    val track = MaterialTheme.colorScheme.surfaceVariant
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(88.dp),
        )
        Box(Modifier.weight(1f).height(12.dp)) {
            Canvas(Modifier.fillMaxWidth().fillMaxHeight()) {
                val radius = 2.dp.toPx()
                drawRoundRect(
                    color = track,
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
                )
                val width = size.width * (value / ceiling).toFloat().coerceIn(0f, 1f)
                if (width > 0f) {
                    drawRoundRect(
                        color = color,
                        size = androidx.compose.ui.geometry.Size(width, size.height),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
                    )
                }
                listOf(amber to amberColor, red to redColor).forEach { (threshold, lineColor) ->
                    val x = size.width * (threshold / ceiling).toFloat()
                    if (x in 0f..size.width) {
                        drawLine(
                            color = lineColor,
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = 2.dp.toPx(),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            "${(value * 100).toInt()}%",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = when {
                value >= red -> redColor
                value >= amber -> amberColor
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.width(40.dp),
        )
    }
}

// ---- timeline ------------------------------------------------------------------------------

/** One debt's lane: how far along the plan it survives, and when it goes. */
data class TimelineLane(
    val label: String,
    val clearedAtFraction: Float,
    val clearedLabel: String,
    val color: Color,
)

/**
 * When each debt goes, under the chosen plan.
 *
 * A lane per debt rather than a stacked bar: the question is "when is this one gone", and a
 * stack would make that a subtraction.
 */
@Composable
fun PayoffTimeline(lanes: List<TimelineLane>, modifier: Modifier = Modifier) {
    if (lanes.isEmpty()) {
        EmptyChartNote()
        return
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        lanes.forEach { lane ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        lane.label,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        lane.clearedLabel,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = if (lane.clearedAtFraction > 0f) Credit else MaterialTheme.colorScheme.error,
                    )
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(lane.clearedAtFraction.coerceIn(0.02f, 1f))
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(5.dp))
                            .background(lane.color),
                    )
                }
            }
        }
    }
}

// ---- grid ----------------------------------------------------------------------------------

/** One row of the plans-against-factors grid: a plan and its 0..1 score on each factor. */
data class GridRow(val label: String, val scores: List<Double>)

/**
 * Plans down the side, factors across the top, one shade per cell.
 *
 * Sequential, one hue, light to dark — never a rainbow, because the cells are a magnitude and a
 * rainbow would imply categories. Every cell also carries its number, which is what makes it
 * readable for anyone who cannot separate the shades.
 */
@Composable
fun FactorGrid(
    columns: List<String>,
    rows: List<GridRow>,
    modifier: Modifier = Modifier,
) {
    if (rows.isEmpty()) {
        EmptyChartNote()
        return
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Spacer(Modifier.weight(1.6f))
            columns.forEach { column ->
                Text(
                    column,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        rows.forEach { row ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    row.label,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.weight(1.6f),
                )
                row.scores.forEach { score ->
                    Box(
                        Modifier
                            .weight(1f)
                            .height(28.dp)
                            .clip(RoundedCornerShape(4.dp))
                            // One hue, stepped by alpha: light is worse, dark is better.
                            .background(Terracotta.copy(alpha = (0.12f + score.toFloat() * 0.78f).coerceIn(0.12f, 0.9f))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${(score * 100).toInt()}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            // Text keeps a text ink, never the series colour. Flipped to the
                            // light ink only where the cell behind it has gone dark.
                            color = if (score > 0.55) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                }
            }
        }
        Text(
            "100 is the best of these plans on that factor, 0 the worst.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---- shared bits ---------------------------------------------------------------------------

@Composable
fun ChartLegend(entries: List<Pair<String, Color>>) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        entries.forEach { (label, color) -> LegendDot(label, color) }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(7.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EmptyChartNote() {
    Text(
        "Nothing to draw yet.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** One lender's bar: what was borrowed and what the interest has added on top. */
data class DebtStack(
    val lenderName: String,
    val owner: String,
    val principal: Double,
    val interest: Double,
    val annualRatePercent: Double,
    val settled: Boolean = false,
) {
    val total: Double get() = principal + interest
}

/**
 * Every debt as one bar, principal and interest side by side in different colours.
 *
 * Sorted largest first, so the bars run from the biggest down and the shape of the problem is
 * visible before any number is read. The interest segment is what grows on its own: watching it
 * lengthen month after month on a loan whose principal never moves is the clearest possible
 * picture of an interest-only arrangement.
 *
 * Drawn from today's valuations, so it changes as interest accrues and the moment a payment or
 * a settlement is recorded.
 */
@Composable
fun DebtStackChart(
    stacks: List<DebtStack>,
    valueLabel: (Double) -> String,
    modifier: Modifier = Modifier,
) {
    val live = stacks.filterNot { it.settled }.sortedByDescending { it.total }
    if (live.isEmpty()) {
        EmptyChartNote()
        return
    }
    val widest = live.maxOf { it.total }.coerceAtLeast(0.01)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        live.forEach { stack ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stack.lenderName,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        valueLabel(stack.total),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    "${stack.owner} · ${rateLabel(stack.annualRatePercent)} a year",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // One track, two segments, with a surface-coloured gap between them so the join
                // is visible to someone who cannot tell the two hues apart.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(12.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    val principalShare = (stack.principal / widest).toFloat().coerceIn(0f, 1f)
                    val interestShare = (stack.interest / widest).toFloat().coerceIn(0f, 1f)
                    if (principalShare > 0f) {
                        Box(
                            Modifier
                                .fillMaxWidth(principalShare)
                                .fillMaxHeight()
                                .background(DebtChartColors.Blue),
                        )
                    }
                    if (interestShare > 0f) {
                        Box(Modifier.width(2.dp).fillMaxHeight())
                        Box(
                            Modifier
                                .fillMaxWidth(
                                    // Of the space left after the principal segment.
                                    (interestShare / (1f - principalShare).coerceAtLeast(0.001f))
                                        .coerceIn(0f, 1f),
                                )
                                .fillMaxHeight()
                                .background(DebtChartColors.Orange),
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "Borrowed ${valueLabel(stack.principal)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "Interest ${valueLabel(stack.interest)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        ChartLegend(
            listOf(
                "What was borrowed" to DebtChartColors.Blue,
                "Interest added on top" to DebtChartColors.Orange,
            ),
        )
    }
}

private fun rateLabel(annualPercent: Double): String =
    if (annualPercent % 1.0 == 0.0) {
        "${annualPercent.toInt()}%"
    } else {
        String.format(java.util.Locale.US, "%.2f%%", annualPercent)
    }
