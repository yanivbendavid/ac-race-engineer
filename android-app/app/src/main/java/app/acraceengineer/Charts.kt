package app.acraceengineer

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Drag or tap sideways to move the marker. Vertical drags still scroll the page. */
fun Modifier.scrub(range: IntRange, onMove: (Int) -> Unit): Modifier = pointerInput(range) {
    fun at(x: Float) = (range.first + x / size.width * (range.last - range.first)).roundToInt().coerceIn(range.first, range.last)
    awaitEachGesture {
        val down = awaitFirstDown()
        val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { c, _ -> c.consume(); onMove(at(c.position.x)) }
        if (drag != null) horizontalDrag(drag.id) { it.consume(); onMove(at(it.position.x)) }
        else if (currentEvent.changes.all { !it.pressed && !it.isConsumed }) onMove(at(down.position.x))
    }
}

/**
 * Your trace over the reference. With [pedals] it changes colour by pedal;
 * otherwise it is [color], filled down to [low] when [fill] is set.
 */
@Composable
fun Trace(
    label: String, range: IntRange, you: FloatArray, ref: FloatArray?, low: Float, high: Float, marker: Int, height: Dp,
    color: Color = C.throttle, pedals: Side? = null, fill: Boolean = false, rules: List<Float> = emptyList(), onMove: (Int) -> Unit,
) {
    val move by rememberUpdatedState(onMove)
    androidx.compose.foundation.layout.Box(
        Modifier.fillMaxWidth().height(height).semantics { contentDescription = label }.clipToBounds().scrub(range) { move(it) }
            .drawWithCache {
                val inset = 2.dp.toPx()
                val span = (high - low).takeIf { it > 0 } ?: 1f
                fun p(a: FloatArray, i: Int) = Offset(
                    (i - range.first).toFloat() / (range.last - range.first) * size.width,
                    size.height - inset - (a[i] - low) / span * (size.height - 2 * inset),
                )
                fun line(a: FloatArray, r: IntRange) = Path().apply {
                    p(a, r.first).let { moveTo(it.x, it.y) }
                    for (i in r.first + 1..r.last) p(a, i).let { lineTo(it.x, it.y) }
                }
                val back = ref?.let { line(it, range) }
                val front = pedals?.pedalRuns(range)?.map { (k, r) -> C.of(k) to line(you, r) } ?: listOf(color to line(you, range))
                val zero = p(floatArrayOf(0f), 0).y
                val under = if (fill) line(you, range).apply { lineTo(size.width, zero); lineTo(0f, zero); close() } else null
                onDrawBehind {
                    for (y in rules) {
                        val h = size.height - inset - (y - low) / span * (size.height - 2 * inset)
                        drawLine(Color(0xFF2F353D), Offset(0f, h), Offset(size.width, h), 1.dp.toPx())
                    }
                    under?.let { drawPath(it, C.red.copy(alpha = .3f)) }
                    back?.let { drawPath(it, C.text, style = Stroke(1.5.dp.toPx(), join = StrokeJoin.Round)) }
                    for ((c, l) in front) drawPath(l, c, style = Stroke(2.5.dp.toPx(), join = StrokeJoin.Round))
                    val x = (marker - range.first).toFloat() / (range.last - range.first) * size.width
                    drawLine(C.soft, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                }
            },
    )
}

fun pct(v: Float) = "${(v * 100).roundToInt()}%"
