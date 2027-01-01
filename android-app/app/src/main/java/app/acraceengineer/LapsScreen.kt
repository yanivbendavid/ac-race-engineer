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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Laps driven on one day, the newest first, and how far apart its clean, properly driven laps were. */
data class LapDay(val day: Long, val laps: List<RecordedLap>, val spreadS: Double?)

private const val SLOW = 1.10   // as in the helper: slower laps were not pushed

fun lapDays(laps: List<RecordedLap>): List<LapDay> {
    val key = SimpleDateFormat("yyyyMMdd", Locale.US)
    val best = laps.filter { it.cuts == 0 }.minOfOrNull { it.timeMs } ?: 0
    return laps.sortedByDescending { it.id }.groupBy { key.format(Date(it.started)) }.values.map { d ->
        val good = d.filter { it.cuts == 0 && it.timeMs <= best * SLOW }.map { it.timeMs }
        LapDay(d.first().started, d, if (good.size > 1) (good.max() - good.min()) / 1000.0 else null)
    }.sortedByDescending { it.day }
}

/** The recorded laps of one car on one track, day by day. */
@Composable
fun LapsScreen(app: AppModel) {
    val l = load("laps" to app.focus) { app.get("laps?limit=500" + app.focus.query("&"), ::parseLaps) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Box(Modifier.heightIn(min = 64.dp).padding(horizontal = 20.dp), Alignment.CenterStart) { T("Laps", 26, 600) }
        SavedNote(l)
        Loaded(l) { all ->
            val combo = app.focus ?: all.maxByOrNull { it.started }?.combo
            if (combo == null) return@Loaded Message("Nothing recorded yet", "Keep the helper running on your PC while you drive. Every full lap appears here with its driving line.")
            // Without a choice the helper sends every car and track, and an older one always does.
            val laps = remember(all, combo) { all.filter { it.combo.query() == combo.query() } }
            val days = remember(laps) { lapDays(laps) }
            val best = laps.filter { it.cuts == 0 }.minOfOrNull { it.timeMs }
            val most = laps.filter { it.cuts == 0 && best != null && it.timeMs <= best * SLOW }.maxOfOrNull { it.timeMs - best!! }?.coerceAtLeast(500) ?: 500
            LazyColumn {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp).clip(RoundedCornerShape(6.dp)).background(C.surface)
                            .clickable(role = Role.Button, onClickLabel = "Choose car and track") { app.open(Screen.PickCombo) }.padding(8.dp),
                        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                    ) {
                        CarPhoto(app, combo, Modifier.size(96.dp, 56.dp).clip(RoundedCornerShape(4.dp)).background(C.raised))
                        Column(Modifier.weight(1f)) {
                            T(combo.trackName, 16, 600, lines = 1)
                            T(combo.carName, 14, color = C.soft, lines = 1)
                            T(plural(laps.size, "lap"), 14, color = C.dim, lines = 1)
                        }
                        Glyph(Icon.down, C.soft)
                        Spacer(Modifier.width(4.dp))
                    }
                }
                if (laps.isEmpty()) item { Message("No recorded laps here", "Drive a full lap with the helper running on your PC.") }
                for (d in days) {
                    item(d.day) {
                        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
                            T(day(d.day), 17, 600)
                            d.spreadS?.let { T(String.format(Locale.US, "All within %.1f s", it), 14, color = C.soft) }
                        }
                    }
                    items(d.laps, { it.id }) { lap -> LapRow(lap, best, most) { app.open(Screen.LapMap(lap.id)) } }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}

@Composable
private fun LapRow(lap: RecordedLap, best: Int?, most: Int, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp),
) {
    Rule()
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        val clean = lap.cuts == 0
        val off = lap.timeMs - (best ?: lap.timeMs)
        val color = if (!clean) C.dim else if (off == 0) C.throttle else C.text
        Box(Modifier.width(92.dp)) { N(lapTime(lap.timeMs), 26, color) }
        if (!clean) T("${plural(lap.cuts, "cut")}, doesn't count", 14, color = C.coast, modifier = Modifier.weight(1f))
        else {
            Box(Modifier.weight(1f).height(8.dp).drawBehind {
                drawRect(C.badge)
                drawRect(if (off == 0) C.throttle else C.dim, size = size.copy(width = maxOf(4.dp.toPx(), size.width * (off.toFloat() / most).coerceAtMost(1f))))
            })
            Box(Modifier.width(64.dp), Alignment.CenterEnd) { T(if (off == 0) "Best" else gap(off / 1000.0), 14, 500, if (off == 0) C.throttle else C.soft) }
        }
    }
}
