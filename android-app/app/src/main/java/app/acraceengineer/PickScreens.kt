package app.acraceengineer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

/** Another lap in the same car on the same track, to compare with the one on the map. */
@Composable
fun PickLapScreen(app: AppModel, at: Screen.PickLap) {
    val combo = at.lap.combo
    val l = load(at) { app.get("laps?limit=500&${combo.query()}", ::parseLaps) }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        Header("Compare with", "${combo.trackName}, ${combo.carName}", app::back)
        SavedNote(l)
        Loaded(l) { all ->
            // An older helper sends every lap, whatever was asked.
            val laps = remember(all) { all.filter { it.combo.query() == combo.query() && it.id != at.lap.id } }
            if (laps.isEmpty()) Message("No other laps here yet", "Drive more laps in this car on this track with the helper running.")
            val best = laps.filter { it.cuts == 0 }.minOfOrNull { it.timeMs }
            LazyColumn {
                items(laps, { it.id }) { lap ->
                    val d = (lap.timeMs - at.lap.timeMs) / 1000.0
                    val notes = listOfNotNull(
                        if (d < 0) "${secs(d)} quicker" else if (d > 0) "${secs(d)} slower" else "same time",
                        "track limits".takeIf { lap.cuts > 0 },
                    )
                    ListRow(dayTime(lap.started), notes.joinToString(", "), lapTime(lap.timeMs), if (lap.cuts == 0 && lap.timeMs == best) C.throttle else C.text) {
                        app.back()
                        app.replace(Screen.LapMap(at.lap.id, "${lap.id}"))
                    }
                }
            }
        }
    }
}

/** Every car and track driven, for the habits and the stats. */
@Composable
fun PickComboScreen(app: AppModel) {
    val l = load("combos") {
        try { app.get("combos", ::parseCombos) } catch (e: PcError) { throw if (e.status == 404) PcError(OLD_HELPER, 404) else e }
    }
    fun choose(c: Combo?) { app.focus = c; app.back() }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        Header("Choose car and track", "For your laps, habits, progress and stats", app::back)
        SavedNote(l)
        Loaded(l) { all ->
            LazyColumn {
                item { ListRow("Latest session", "Changes when you drive something else", if (app.focus == null) "Selected" else "") { choose(null) } }
                items(all, { it.combo.query() }) { d ->
                    val on = app.focus?.query() == d.combo.query()
                    ListRow(
                        d.combo.trackName, "${d.combo.carName}, ${plural(d.laps, "lap")}" + if (d.recorded == 0) ", no driving line" else "",
                        d.bestMs?.let(::lapTime) ?: "–", if (on) C.throttle else C.text,
                        lead = { CarPhoto(app, d.combo, Modifier.size(84.dp, 50.dp).clip(RoundedCornerShape(4.dp)).background(C.surface)) },
                    ) { choose(d.combo) }
                }
            }
        }
    }
}
