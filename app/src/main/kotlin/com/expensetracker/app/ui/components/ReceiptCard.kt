package com.expensetracker.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.expensetracker.app.ui.theme.Paper
import kotlin.math.floor
import kotlin.math.max

/**
 * A till-receipt outline: straight sides, torn zig-zag top and bottom.
 *
 * Zig-zag rather than scallops because it survives being drawn small. A row in a list is a few
 * hundred pixels wide and the teeth are a few device pixels tall; semicircles at that size
 * anti-alias into a fuzzy grey line, while straight segments stay crisp.
 *
 * The tooth count is derived from the available width so the teeth stay the same size on every
 * screen and always divide the edge exactly — a fixed count would stretch them on a tablet, and
 * a fixed size with no rounding would leave a half tooth at one end.
 */
class ReceiptShape(private val toothWidth: Dp = 9.dp, private val toothHeight: Dp = 4.dp) : Shape {

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val tooth = with(density) { toothWidth.toPx() }
        val depth = with(density) { toothHeight.toPx() }

        // At least two teeth, and never taller than a third of the card.
        val count = max(2, floor(size.width / tooth).toInt())
        val step = size.width / count
        val cut = depth.coerceAtMost(size.height / 3f)

        val path = Path().apply {
            // Top edge, left to right: down-up-down-up...
            moveTo(0f, cut)
            for (i in 0 until count) {
                val left = i * step
                lineTo(left + step / 2f, 0f)
                lineTo(left + step, cut)
            }
            // Right side.
            lineTo(size.width, size.height - cut)
            // Bottom edge, right back to left.
            for (i in count - 1 downTo 0) {
                val left = i * step
                lineTo(left + step / 2f, size.height)
                lineTo(left, size.height - cut)
            }
            // Left side closes it.
            lineTo(0f, cut)
            close()
        }
        return Outline.Generic(path)
    }
}

/**
 * One transaction drawn as a paper receipt.
 *
 * The paper surface is a shade lighter than the cards around it ([Paper] against CreamCard), so a
 * receipt reads as a separate object sitting *on* the page rather than as another panel of it —
 * which is the whole effect, and it comes from the two creams rather than from a shadow.
 *
 * Content padding is generous at top and bottom on purpose: the torn edge eats into the card, and
 * text set tight against it would be clipped by the teeth.
 */
@Composable
fun ReceiptCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = ReceiptShape()
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .border(width = 1.dp, color = MaterialTheme.colorScheme.outline, shape = shape),
        shape = shape,
        color = Paper,
        // Flat. A receipt is paper on a table, and an elevation shadow under a torn edge reads as
        // a rendering mistake rather than as depth.
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 14.dp),
            content = content,
        )
    }
}

/**
 * The dashed tear-line across a receipt, separating the header from the totals the way a till
 * receipt separates items from the amount due.
 */
@Composable
fun ReceiptPerforation(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.outline
    // Height is the gap around the line, not the line itself: the stroke is drawn 1dp thick down
    // the middle, so the dashes sit in clear space rather than hard against the text above.
    Canvas(modifier = modifier.fillMaxWidth().height(9.dp)) {
        val thickness = 1.dp.toPx()
        drawLine(
            color = color,
            start = Offset(0f, size.height / 2f),
            end = Offset(size.width, size.height / 2f),
            strokeWidth = thickness,
            pathEffect = PathEffect.dashPathEffect(
                floatArrayOf(4.dp.toPx(), 4.dp.toPx()),
                0f,
            ),
        )
    }
}
