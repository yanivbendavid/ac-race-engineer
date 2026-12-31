package app.acraceengineer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt

private val periods = listOf(0 to "All time", 30 to "Last 30 days", 7 to "Last 7 days")
private val kinds = mapOf("apex" to "Corner speed", "brake" to "Braking", "throttle" to "Exit throttle", "line" to "Line", "coast" to "Coasting")

@Composable
fun StatsScreen(app: AppModel) {
    var days by rememberSaveable { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    val l = load(days to app.focus) { app.get("stats?days=$days" + app.focus.query().let { if (it.isEmpty()) "" else "&$it" }, ::parseStats) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 20.dp, end = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            T("Stats", 26, 600)
            Box {
                Row(
                    Modifier.clickable(role = Role.Button) { menu = true }.heightIn(min = 48.dp).padding(horizontal = 12.dp),
                    Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
                ) { T(periods.first { it.first == days }.second, 15, 500); Glyph(Icon.down, size = 20.dp) }
                DropdownMenu(menu, { menu = false }, containerColor = C.raised) {
                    for ((d, name) in periods) DropdownMenuItem({ T(name, 16) }, { menu = false; days = d })
                }
            }
        }
        SavedNote(l)
        Loaded(l) { s ->
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 16.dp), Arrangement.SpaceBetween) {
                    Total(count(s.laps), if (s.laps == 1) "lap" else "laps")
                    Total(count(s.km), "km")
                    Total(if (s.hours < 10) String.format(Locale.US, "%.1f", s.hours) else count(s.hours.roundToInt()), "hours driven")
                }
                val f = s.focus
                if (f == null) Message("No sessions in this period", "Sessions you finish in Content Manager are counted here.")
                else {
                    Column(Modifier.background(C.surface).padding(top = 8.dp)) { FocusRow(app, f.combo.trackName, f.combo.carName) }
                    BestLaps(f)
                    Losses(f)
                }
                if (s.cars.isNotEmpty()) {
                    T("Most driven cars", 17, 600, modifier = Modifier.padding(start = 20.dp, top = 16.dp))
                    s.cars.take(5).forEachIndexed { i, (name, km) ->
                        Column(Modifier.padding(horizontal = 20.dp)) {
                            if (i > 0) Rule()
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                                T(name, 15, modifier = Modifier.weight(1f), lines = 1)
                                N("${count(km)} km", 18)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun Total(n: String, unit: String) = Column {
    N(n, 38)
    T(unit, 14, color = C.soft)
}

@Composable
private fun BestLaps(f: Focus) = Column(Modifier.fillMaxWidth().background(C.surface).padding(horizontal = 20.dp, vertical = 16.dp)) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            T("Best lap", 17, 600)
            if (f.trend.size > 1) T("Last ${f.trend.size} sessions", 14, color = C.soft)
        }
        N(f.bestMs?.let(::lapTime) ?: "–", 28)
    }
    if (f.trend.isEmpty()) return@Column
    val all = f.trend.map { it.bestMs } + listOfNotNull(f.idealMs)
    val step = listOf(100, 200, 500, 1000, 2000, 5000, 10000, 20000, 60000).firstOrNull { (all.max() - all.min()) / it < 4 } ?: 60000
    val low = all.min() / step * step
    val high = maxOf((all.max() + step - 1) / step * step, low + step)
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
        Column(Modifier.height(132.dp), Arrangement.SpaceBetween) {
            for (v in listOf(high, (high + low) / 2, low)) N(lapTime(v).dropLast(2), 14, C.dim, 400)
        }
        Box(Modifier.weight(1f).height(132.dp).semantics {
            contentDescription = "Best lap per session, from ${lapTime(f.trend.first().bestMs)} to ${lapTime(f.trend.last().bestMs)}"
        }.drawBehind {
            val pad = 8.dp.toPx()
            fun y(ms: Int) = pad + (high - ms).toFloat() / (high - low) * (size.height - 2 * pad)
            for (v in listOf(high, (high + low) / 2, low)) drawLine(Color(0xFF2C323A), Offset(0f, y(v)), Offset(size.width, y(v)), 1.dp.toPx())
            f.idealMs?.let { drawLine(C.text, Offset(0f, y(it)), Offset(size.width, y(it)), 1.5.dp.toPx()) }
            val inset = 6.dp.toPx()
            val pts = f.trend.mapIndexed { i, t ->
                Offset(if (f.trend.size == 1) size.width - inset else inset + i * (size.width - 2 * inset) / (f.trend.size - 1), y(t.bestMs))
            }
            if (pts.size > 1) drawPath(path(pts), C.throttle, style = Stroke(2.5.dp.toPx(), join = StrokeJoin.Round))
            drawCircle(C.surface, 7.dp.toPx(), pts.last())
            drawCircle(C.throttle, 5.dp.toPx(), pts.last())
        })
    }
    Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(20.dp)) {
        Key(C.throttle, "Your best")
        f.idealMs?.let { Key(C.text, "Ideal, ${lapTime(it)}", 2.dp) }
    }
}

@Composable
private fun Losses(f: Focus) = Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp)) {
    T("Where you lose time", 17, 600)
    Spacer(Modifier.height(4.dp))
    if (f.lossByKind.isEmpty()) return@Column T(f.note ?: "Your best lap here matches the ideal.", 15, color = C.soft)
    val top = f.lossByKind.maxOf { it.second }
    for ((k, v) in f.lossByKind) Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        T(kinds[k] ?: k, 14, modifier = Modifier.width(100.dp), lines = 1)
        Box(Modifier.weight(1f).height(8.dp).drawBehind {
            drawRect(Color(0xFF272C33))
            drawRect(C.brake, size = size.copy(width = size.width * (v / top).toFloat()))
        })
        Box(Modifier.width(64.dp), Alignment.CenterEnd) { N(secs(v), 18) }
    }
}
