package app.acraceengineer

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The game's picture of the car, or the track's shape when there is none, or [instead] without either. */
@Composable
fun CarPhoto(app: AppModel, combo: Combo, modifier: Modifier, top: Dp = 8.dp, bottom: Dp = 8.dp, instead: @Composable () -> Unit = {}) {
    var photo by remember(combo.car) { mutableStateOf(app.photos[combo.car]) }
    var looked by remember(combo.car) { mutableStateOf(combo.car in app.photos) }
    LaunchedEffect(combo.car) {
        photo = app.photo(combo.car)
        looked = true
    }
    val p = photo
    Box(modifier) {
        if (p != null) Image(p, null, Modifier.fillMaxSize(), Alignment.Center, ContentScale.Crop)
        else if (looked && combo.outline == null) instead()
        else if (looked) Outline(combo.outline, Modifier.fillMaxSize().padding(8.dp, top, 8.dp, bottom))
    }
}

/** The track's shape from above. */
@Composable
fun Outline(shape: List<Float>?, modifier: Modifier, color: Color = C.soft, width: Dp = 2.dp) = Box(
    modifier.drawWithCache {
        if (shape == null || shape.size < 6) return@drawWithCache onDrawBehind {}
        val w = shape.filterIndexed { i, _ -> i % 2 == 0 }.max()
        val h = shape.filterIndexed { i, _ -> i % 2 == 1 }.max()
        val pad = width.toPx()
        val k = minOf((size.width - 2 * pad) / w.coerceAtLeast(1f), (size.height - 2 * pad) / h.coerceAtLeast(1f))
        val at = Offset((size.width - k * w) / 2, (size.height - k * h) / 2)
        val line = path(shape.chunked(2) { at + Offset(it[0], it[1]) * k }).apply { close() }
        onDrawBehind { drawPath(line, color, style = Stroke(width.toPx(), join = StrokeJoin.Round)) }
    },
)

/** The four tyres as they sit on the car, seen from above. */
@Composable
fun Tyres(degrees: List<Double>, psi: List<Double>?, modifier: Modifier = Modifier) {
    val names = listOf("Front left", "Front right", "Rear left", "Rear right")
    Column(modifier, Arrangement.spacedBy(4.dp)) {
        for (axle in 0..1) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (i in listOf(axle * 2, axle * 2 + 1)) Column(
                Modifier.weight(1f).clip(RoundedCornerShape(4.dp)).background(C.raised).heightIn(min = 44.dp).widthIn(min = 64.dp).padding(vertical = 4.dp)
                    .semantics(true) { contentDescription = names[i] },
                Arrangement.Center, Alignment.CenterHorizontally,
            ) {
                N("${Math.round(degrees[i])} °C", 22)
                psi?.let { N("${it[i]} psi", 15, C.soft, 500) }
            }
        }
    }
}
