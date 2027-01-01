package app.acraceengineer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LapMapScreen(app: AppModel, at: Screen.LapMap) {
    val l = load(at) { app.analysis(at.lapId, at.against, true) }
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        val a = l.reply?.value
        Header(a?.lap?.combo?.trackName ?: "Lap", a?.let { "${it.lap.combo.carName}, ${dayTime(it.lap.started)}" } ?: "", app::back) {
            if (a != null) IconBtn(Icon.chart, "Telemetry") { app.open(Screen.Telemetry(at.lapId, at.against)) }
            Box {
                IconBtn(Icon.more, "Compare with", fill = true) { menu = true }
                DropdownMenu(menu, { menu = false }, containerColor = C.raised) {
                    for ((against, name) in listOf(null to "Compare with ideal line", "best" to "Compare with my best lap", "" to "Compare with another lap")) {
                        val on = if (against == "") at.against != null && at.against != "best" else against == at.against
                        DropdownMenuItem(
                            { T(name, 16) },
                            { menu = false; if (against != "") app.replace(at.copy(against = against)) else a?.let { app.open(Screen.PickLap(it.lap)) } },
                            enabled = against != "" || a != null, trailingIcon = { if (on) Glyph(Icon.check, C.throttle, 20.dp) },
                        )
                    }
                }
            }
        }
        SavedNote(l)
        Loaded(l) { d ->
            Column(Modifier.verticalScroll(rememberScrollState())) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (maxWidth < 600.dp) Column {
                        CircuitMap(d, Modifier.fillMaxWidth().height(370.dp)) { app.open(Screen.Coach(at.lapId, it, at.against)) }
                        Legend(d)
                        Results(app, at, d)
                    } else Row {
                        Column(Modifier.weight(1f)) {
                            CircuitMap(d, Modifier.fillMaxWidth().height(370.dp)) { app.open(Screen.Coach(at.lapId, it, at.against)) }
                            Legend(d)
                        }
                        Box(Modifier.weight(1f)) { Results(app, at, d) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(a: Analysis) = FlowRow(
    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(16.dp), Arrangement.spacedBy(2.dp),
) {
    Key(C.throttle, "Throttle")
    Key(C.coast, "Coasting")
    Key(C.brake, "Braking")
    Key(C.text, when (a.against) { "best" -> "Best lap"; "lap" -> "Other lap"; else -> "Ideal line" }, 2.dp)
    T("Track width enlarged", 13, color = C.dim)
}

@Composable
fun CircuitMap(a: Analysis, modifier: Modifier, onCorner: (Int) -> Unit) = BoxWithConstraints(modifier) {
    val density = LocalDensity.current
    val size = with(density) { Size(maxWidth.toPx(), maxHeight.toPx()) }
    val dp = density.density
    val map = remember(a, size) { TrackMap(a, 0 until a.size, size, 34 * dp, 1.15f * dp, true) }
    Box(Modifier.fillMaxSize().semantics { contentDescription = "Your line around ${a.lap.combo.trackName} against the ${if (a.against == "ideal") "ideal line" else a.refLap}" }
        .drawBehind {
            drawTrack(map, a, Color(0xFF2B3037), null, 2.75.dp.toPx(), 1.3.dp.toPx())
            val d = map.line[1] - map.line[0]
            val n = Offset(-d.y, d.x) / hypot(d.x, d.y).coerceAtLeast(.01f) * 9.dp.toPx()
            drawLine(C.text, map.road[0] - n, map.road[0] + n, 3.dp.toPx())
        })
    val worst = remember(a) { a.ranked.map { a.corners[it] }.filter { it.lossS >= .03 }.take(4) }
    val measure = rememberTextMeasurer()
    val spots = remember(worst, map) {
        fun w(s: String, sp: Int, condensed: Boolean) = measure.measure(s, TextStyle(fontFamily = if (condensed) Condensed else Saira, fontSize = sp.sp, fontWeight = FontWeight.SemiBold)).size.width
        val sizes = worst.mapIndexed { i, c ->
            Size((if (i == 0) w(c.name, 14, false).coerceAtMost((130 * dp).toInt()) + 8 * dp + w(gap(c.lossS), 18, true) else w(gap(c.lossS), 16, true).toFloat()) + 20 * dp, 30 * dp)
        }
        placeLabels(worst.map { map.road[map.at(a.station(it.ref.apexM))] }, sizes, map.road, Rect(8 * dp, 4 * dp, size.width - 8 * dp, size.height - 4 * dp), 10 * dp)
    }
    worst.forEachIndexed { i, c ->
        val at = spots[i]
        // The badge is small on the map, so its touch area is larger than it looks.
        Box(
            Modifier.offset { IntOffset(at.left.roundToInt(), (at.center.y - 24 * dp).roundToInt()) }.heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = "Open ${c.name}") { onCorner(c.index) },
            Alignment.Center,
        ) {
            Row(
                Modifier.height(30.dp).clip(RoundedCornerShape(4.dp)).background(if (i == 0) C.red else C.badge).padding(horizontal = 9.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
            ) {
                if (i == 0) T(c.name, 14, 600, Color.White, Modifier.widthIn(max = 130.dp), lines = 1)
                N(gap(c.lossS), if (i == 0) 18 else 16, if (i == 0) Color.White else C.loss)
            }
        }
    }
}

@Composable
private fun Results(app: AppModel, at: Screen.LapMap, a: Analysis) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(C.surface).padding(top = 20.dp).navigationBarsPadding(),
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
        N(gap(a.gapS), 52, C.gap(a.gapS))
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(horizontalAlignment = Alignment.End) { T("You", 13, color = C.dim); N(lapTime(a.you.timeMs), 22) }
            Column(horizontalAlignment = Alignment.End) { T(a.refName, 13, color = C.dim); N(lapTime(a.ref.timeMs), 22, weight = 500) }
        }
    }
    T(
        if (a.against == "best") "Compared with your best recorded lap here."
        else if (a.against == "lap") "Compared with your lap from ${dayTime(a.againstStarted ?: a.lap.started)}."
        else "Ideal time estimated from your ${if (a.fromLaps == 1) "best lap" else "${a.fromLaps} best laps"} in this car.",
        13, color = C.dim, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
    )
    if (a.sectors.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp).clip(RoundedCornerShape(4.dp)), Arrangement.spacedBy(2.dp)) {
        a.sectors.forEachIndexed { i, s ->
            Row(Modifier.weight(1f).background(C.raised).heightIn(min = 36.dp).padding(horizontal = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                T("S${i + 1}", 13, color = C.soft)
                N(gap(s), 17, C.gap(s))
            }
        }
    }
    val top = a.ranked.firstOrNull()?.let { a.corners[it].lossS }?.coerceAtLeast(.05) ?: .05
    a.ranked.forEachIndexed { i, idx ->
        val c = a.corners[idx]
        Row(
            Modifier.fillMaxWidth().background(if (i == 0) C.raised else Color.Transparent)
                .clickable(role = Role.Button) { app.open(Screen.Coach(at.lapId, idx, at.against)) }
                .heightIn(min = 64.dp).padding(horizontal = 20.dp, vertical = 8.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                T(c.name, 17, 600, lines = 1)
                T(c.fix, 14, color = C.soft, lines = 2)
            }
            Bar((c.lossS / top).toFloat(), 80, 6)
            Box(Modifier.width(62.dp), Alignment.CenterEnd) { N(gap(c.lossS), 22, C.gap(c.lossS)) }
        }
    }
    a.lap.state?.let { CarOnLap(it) }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun CarOnLap(s: CarState) {
    val facts = listOfNotNull(
        s.fuelUsed?.let { "Fuel used" to String.format(Locale.US, "%.2f L", it) },
        s.airC?.let { "Air" to "$it °C" }, s.roadC?.let { "Road" to "$it °C" },
    )
    if (facts.isEmpty() && s.tyreC == null) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
        T("The car on this lap", 17, 600)
        s.tyreC?.let { Tyres(it, s.tyrePsi); T("Average over the lap, front tyres at the top", 13, color = C.dim) }
        if (facts.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(32.dp)) {
            for ((name, v) in facts) Column { N(v, 24); T(name, 13, color = C.soft) }
        }
    }
}

@Composable
fun Bar(share: Float, width: Int, height: Int) = Box(
    Modifier.size(width.dp, height.dp).drawBehind {
        drawRect(Color(0xFF3A4049))
        drawRect(C.brake, size = Size(size.width * share.coerceIn(0f, 1f), size.height))
    },
)
