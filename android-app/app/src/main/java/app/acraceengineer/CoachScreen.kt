package app.acraceengineer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.math.roundToInt

private fun ordinal(n: Int) = when (n) { 1 -> "Biggest loss"; 2 -> "2nd biggest loss"; 3 -> "3rd biggest loss"; else -> "${n}th biggest loss" }

@Composable
fun CoachScreen(app: AppModel, at: Screen.Coach) {
    val l = load(at.lapId to at.best) { app.analysis(at.lapId, at.best, it) }
    val a = l.reply?.value
    val c = a?.corners?.getOrNull(at.corner)
    val rank = a?.ranked?.indexOf(at.corner) ?: -1
    Column(Modifier.fillMaxSize()) {
        Header(
            c?.name ?: "Corner",
            if (a == null || c == null) "" else if (c.lossS < .03) "No real loss here" else "${ordinal(rank + 1)} of ${plural(a.corners.size, "corner")}",
            app::back,
        ) {
            if (a != null) {
                IconBtn(Icon.prev, "Bigger loss", rank > 0) { app.replace(at.copy(corner = a.ranked[rank - 1])) }
                IconBtn(Icon.next, "Smaller loss", rank in 0 until a.ranked.lastIndex) { app.replace(at.copy(corner = a.ranked[rank + 1])) }
            }
        }
        SavedNote(l)
        Loaded(l) { d ->
            val corner = d.corners.getOrNull(at.corner)
            if (corner == null) Message("This corner isn't in the lap any more", "Go back and open the lap again.")
            else {
                val range = remember(d, corner) { cornerRange(d, corner) }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val tall = maxHeight
                    if (maxWidth < 600.dp) Column(Modifier.verticalScroll(rememberScrollState())) {
                        CornerMap(d, corner, range, Modifier.fillMaxWidth().height(330.dp))
                        Advice(app, at, d, corner, range)
                    } else Row {
                        CornerMap(d, corner, range, Modifier.weight(1f).height(tall))
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Advice(app, at, d, corner, range) }
                    }
                }
            }
        }
    }
}

private class Tag(val station: Int, val onLine: Boolean, val dot: Color, val label: String, val value: String, val color: Color)

@Composable
private fun CornerMap(a: Analysis, c: Corner, range: IntRange, modifier: Modifier) = BoxWithConstraints(modifier.clipToBounds()) {
    val dp = LocalDensity.current.density
    val size = with(LocalDensity.current) { Size(maxWidth.toPx(), maxHeight.toPx()) }
    val map = remember(a, range, size) { TrackMap(a, range, size, 56 * dp, 3.6f * dp, false) }
    val ref = if (a.againstBest) "Best" else "Ideal"
    val tags = remember(a, c) {
        buildList {
            c.you.brakeM?.let { add(Tag(a.station(it), false, C.brake, "You brake", "${count(it)} m", C.loss)) }
            c.ref.brakeM?.let { add(Tag(a.station(it), true, C.text, "$ref brake", "${count(it)} m", C.text)) }
            add(Tag(a.station(c.you.apexM), false, C.throttle, "Slowest", "${c.you.minKmh} / ${c.ref.minKmh} km/h", C.text))
        }.filter { it.station in range }
    }
    val measure = rememberTextMeasurer()
    val texts = remember(tags) {
        tags.map {
            measure.measure(it.label, TextStyle(C.soft, 14.sp, fontFamily = Saira)) to
                measure.measure(it.value, TextStyle(it.color, 18.sp, FontWeight.SemiBold, fontFamily = Condensed))
        }
    }
    val dots = tags.map { (if (it.onLine) map.line else map.you)[map.at(it.station)] }
    val spots = remember(texts, map) {
        placeLabels(
            dots, texts.map { (l, v) -> Size(maxOf(l.size.width, v.size.width).toFloat(), (l.size.height + v.size.height).toFloat()) },
            map.road, Rect(16 * dp, 4 * dp, size.width - 16 * dp, size.height - 8 * dp), maxOf(map.roadWidth / 2, 16 * dp),
        )
    }
    val spoken = tags.joinToString(", ") { "${it.label} ${it.value}" }
    Box(Modifier.fillMaxSize().semantics { contentDescription = "${c.name}. $spoken" }.drawBehind {
        drawTrack(map, a, Color(0xFF23272D), Color(0xFF4A515B), 4.dp.toPx(), 2.dp.toPx())
        for (i in tags.indices) {
            val box = spots[i]
            val near = Offset(dots[i].x.coerceIn(box.left, box.right), dots[i].y.coerceIn(box.top, box.bottom))
            drawLine(Color(0xFF8A929D), dots[i], near, 1.dp.toPx())
        }
        for (i in tags.indices) {
            drawCircle(tags[i].dot, 6.dp.toPx(), dots[i])
            drawCircle(C.bg, 7.dp.toPx(), dots[i], style = Stroke(2.dp.toPx()))
            drawText(texts[i].first, topLeft = spots[i].topLeft)
            drawText(texts[i].second, topLeft = spots[i].topLeft + Offset(0f, texts[i].first.size.height.toFloat()))
        }
    })
}

private fun split(c: Corner) = when {
    c.lossS < .03 -> "You match the reference here."
    c.entryLossS <= .005 -> "All of it is lost on the way out."
    c.exitLossS <= .005 -> "All of it is lost on the way in."
    else -> "${secs(c.entryLossS)} lost on the way in, ${secs(c.exitLossS)} on the way out"
}

@Composable
private fun Advice(app: AppModel, at: Screen.Coach, a: Analysis, c: Corner, range: IntRange) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(C.surface)
        .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp).navigationBarsPadding(),
) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            T(c.fix, 22, 600)
            T(split(c), 14, color = C.soft)
        }
        N(gap(c.lossS), 36, C.gap(c.lossS))
    }
    Spacer(Modifier.height(12.dp))
    var marker by remember(c) { mutableIntStateOf(a.station((c.ref.brakeM?.plus(40) ?: c.ref.apexM)).coerceIn(range)) }
    val low = range.minOf { minOf(a.you.kmh[it], a.ref.kmh[it]) } - 8
    val high = range.maxOf { maxOf(a.you.kmh[it], a.ref.kmh[it]) } + 8
    val r = a.refName.lowercase()
    ChartHead("Speed, km/h", "You ${a.you.kmh[marker].roundToInt()}, $r ${a.ref.kmh[marker].roundToInt()}")
    Trace("Speed through ${c.name}", range, a.you.kmh, a.ref.kmh, low, high, marker, 124.dp, pedals = a.you) { marker = it }
    Spacer(Modifier.height(8.dp))
    ChartHead("Brake", "You ${pct(a.you.brake[marker])}, $r ${pct(a.ref.brake[marker])}")
    Trace("Brake through ${c.name}", range, a.you.brake, a.ref.brake, 0f, 1f, marker, 40.dp, C.brake) { marker = it }
    Spacer(Modifier.height(8.dp))
    ChartHead("Throttle", "You ${pct(a.you.gas[marker])}, $r ${pct(a.ref.gas[marker])}")
    Trace("Throttle through ${c.name}", range, a.you.gas, a.ref.gas, 0f, 1f, marker, 40.dp, C.throttle) { marker = it }
    T("Slide along a chart to compare any point. White is the ${if (a.againstBest) "best lap" else "ideal lap"}.", 13, color = C.dim, modifier = Modifier.padding(vertical = 8.dp))

    if (c.you.coastS >= .1) T(
        String.format(java.util.Locale.US, "You're on neither pedal for %.1f s here, %s %.1f s.", c.you.coastS, if (a.againstBest) "on your best lap" else "the ideal lap", c.ref.coastS),
        14, color = C.soft, modifier = Modifier.padding(bottom = 8.dp),
    )

    // Goals are always measured against the ideal line.
    if (!at.best && c.lossS >= .03) {
        val scope = rememberCoroutineScope()
        var state by remember(c) { mutableStateOf("Set as next session goal") }
        var error by remember(c) { mutableStateOf<String?>(null) }
        error?.let { T(it, 14, color = C.loss, modifier = Modifier.padding(bottom = 8.dp)) }
        RedButton(state, enabled = state.startsWith("Set")) {
            state = "Saving…"
            error = null
            scope.launch {
                state = try { app.setGoal(at.lapId, c.index); "Goal set" } catch (e: IOException) {
                    error = if (e is PcError) e.message else "Can't reach your PC, so the goal wasn't saved."
                    "Set as next session goal"
                }
            }
        }
    }
}

@Composable
fun ChartHead(name: String, values: String) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    T(name, 13, color = C.soft)
    N(values, 15)
}
