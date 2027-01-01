package app.acraceengineer

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.util.Locale

@Composable
fun HomeScreen(app: AppModel) {
    val l = load("home") { app.get("home", ::parseHome) }
    val coaching = load("coach" to app.focus) { app.get("coach" + app.focus.query().let { if (it.isEmpty()) "" else "?$it" }, ::parseCoaching) }
    val scroll = rememberScrollState()
    Loaded(l) { h ->
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Box(Modifier.fillMaxWidth().height(if (h.last == null) 120.dp else 316.dp).background(C.surface).clipToBounds()) {
                // The game's photos are wide, so they sit at the top and fade out under the lap time.
                h.last?.let { CarPhoto(app, it.combo, Modifier.fillMaxWidth().height(272.dp), top = 48.dp, bottom = 56.dp) {
                    Image(painterResource(R.drawable.garage), null, Modifier.fillMaxSize(), Alignment.Center, ContentScale.Crop)
                } }
                Box(Modifier.fillMaxWidth().height(80.dp).background(Brush.verticalGradient(listOf(C.bg.copy(alpha = .7f), Color.Transparent))))
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(190.dp).background(Brush.verticalGradient(0f to Color.Transparent, .62f to C.bg, 1f to C.bg)))
                h.last?.let { s ->
                    Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), Arrangement.spacedBy(12.dp), Alignment.Bottom) {
                        Column(Modifier.weight(1f)) {
                            T(s.combo.trackName, 28, 600, lines = 2)
                            T("${s.combo.carName}, ${plural(s.laps, "lap")}", 14, color = Color(0xFFD5DAE0), lines = 1)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            N(s.bestMs?.let(::lapTime) ?: "No clean lap", if (s.bestMs != null) 42 else 24)
                            val old = h.previousBestMs
                            if (s.bestMs != null && old != null) {
                                val d = (s.bestMs - old) / 1000.0
                                T(
                                    if (d < 0) "${secs(d)} under your old best" else if (d == 0.0) "Equals your best" else "${secs(d)} off your best",
                                    14, color = if (d < 0) C.throttle else C.soft,
                                )
                            }
                        }
                    }
                }
            }
            SavedNote(l)
            val last = h.last
            if (last == null) {
                Message("No sessions yet", "Finish a session in Content Manager and it appears here.")
            } else {
                Figures(h)
                val id = h.reviewLapId
                if (id != null) RedButton("Review best lap", Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) { app.open(Screen.LapMap(id)) }
                else Message("No driving line for this track yet", "Run the helper while you drive a full lap here to see your line.")
            }
            val c = coaching.reply?.value
            h.goal?.let { GoalRow(app, it, c) }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                Tile(Icon.dial, "Live screen", "While you drive", Modifier.weight(1f)) { app.open(Screen.Live) }
                Tile(Icon.falling, "Corner progress", "Lap after lap", Modifier.weight(1f)) { app.open(Screen.Progress) }
            }
            if (h.oldHelper) ListRow("Update the helper on your PC", "Version $HELPER adds car photos, fuel and tyres", "") { app.tab = Tab.Pc }
            if (c != null) Habits(app, c)
            else coaching.error?.let {
                val old = it == "Nothing here."
                Message("Habits aren't available", if (old) "Update the helper on your PC to version 0.3.0 or newer." else it)
            }
            if (h.earlier.isNotEmpty()) {
                T("Earlier sessions", 17, 600, modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp))
                h.earlier.forEachIndexed { i, s ->
                    if (i > 0) Box(Modifier.padding(horizontal = 20.dp)) { Rule() }
                    SessionRowView(app, s)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
        // Keeps the clock readable once the photo has scrolled away.
        if (scroll.value > 0) Box(Modifier.fillMaxWidth().background(C.bg.copy(alpha = .9f)).statusBarsPadding())
    }
}

@Composable
private fun SessionRowView(app: AppModel, s: SessionRow) =
    ListRow(s.combo.trackName, "${s.combo.carName}, ${plural(s.laps, "lap")}", s.bestMs?.let(::lapTime) ?: "–",
        lead = s.combo.outline?.let { { Outline(it, Modifier.size(44.dp)) } }) { app.open(Screen.Session(s.id)) }

/** The latest session in three figures, leaving out what isn't known. */
@Composable
private fun Figures(h: Home) {
    val s = h.last ?: return
    val all = listOfNotNull(
        if (h.typicalMs != null && s.bestMs != null) String.format(Locale.US, "+%.2f s", (h.typicalMs - s.bestMs) / 1000.0) to "Typical lap" else null,
        h.cleanLaps?.let { "$it of ${s.laps}" to "Clean laps" },
        h.fuelPerLap?.let { String.format(Locale.US, "%.1f L", it) to "Fuel a lap" },
    )
    if (all.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), Arrangement.SpaceBetween) {
        for ((n, name) in all) Column { N(n, 26); T(name, 13, color = C.soft) }
    }
}

@Composable
private fun Tile(icon: String, title: String, detail: String, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.clip(RoundedCornerShape(6.dp)).background(C.surface).clickable(role = Role.Button, onClick = onClick).padding(12.dp),
) {
    Glyph(icon)
    Spacer(Modifier.height(8.dp))
    T(title, 15, 600, lines = 1)
    T(detail, 13, color = C.dim, lines = 1)
}

@Composable
private fun GoalRow(app: AppModel, g: Goal, result: Coaching?) {
    val open = if (g.lapId != null && g.cornerIndex != null) ({ app.open(Screen.Coach(g.lapId, g.cornerIndex)) }) else null
    Row(
        Modifier.fillMaxWidth().let { if (open != null) it.clickable(role = Role.Button, onClick = open) else it }
            .heightIn(min = 88.dp).padding(horizontal = 20.dp, vertical = 8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        if (g.lapId != null && g.cornerIndex != null) {
            val a = load(g) { app.analysis(g.lapId, null, false) }.reply?.value
            val c = a?.corners?.getOrNull(g.cornerIndex)
            if (a == null) Outline(g.combo.outline, Modifier.size(72.dp).padding(8.dp), C.rule)
            else Box(Modifier.size(72.dp).clipToBounds().let { m ->
                if (c == null) m else m.drawWithCache {
                    val map = TrackMap(a, cornerRange(a, c), size, 8.dp.toPx(), 1.2.dp.toPx(), false)
                    onDrawBehind { drawTrack(map, a, C.rule, null, 2.5.dp.toPx(), 0f) }
                }
            })
        }
        Column(Modifier.weight(1f)) {
            T("Next goal: ${g.corner}", 17, 600)
            T("${g.fix}, worth ${secs(g.lossS)}", 14, color = C.soft)
            T(g.combo.trackName, 14, color = C.dim, lines = 1)
            val gain = result?.goalGainS
            if (result?.goalLaps == 0) T("Drive a clean lap to see your progress", 14, color = C.dim)
            else if (gain != null) T(
                (if (gain >= .02) "${secs(gain)} quicker here" else if (gain <= -.02) "${secs(gain)} slower here" else "No change here") +
                    " over ${plural(result.goalLaps ?: 0, "lap")}",
                14, 600, if (gain >= .02) C.throttle else if (gain <= -.02) C.loss else C.soft,
            )
        }
        if (open != null) Glyph(Icon.next, C.soft)
    }
}

@Composable
private fun Habits(app: AppModel, c: Coaching) {
    if (c.trackName == null) return
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).background(C.surface).padding(top = 16.dp, bottom = 8.dp)) {
        FocusRow(app, "Your habits at ${c.trackName}", c.carName ?: "")
        if (c.note != null) T(c.note, 14, color = C.soft, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        else {
            T(
                if (c.habits.isEmpty()) "No corner costs you time lap after lap." else "Time lost on a typical lap, from your last ${c.lapsUsed} clean laps",
                14, color = C.dim, modifier = Modifier.padding(horizontal = 20.dp),
            )
            for (h in c.habits) Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { app.open(Screen.Coach(h.lapId, h.cornerIndex)) }
                    .heightIn(min = 72.dp).padding(horizontal = 20.dp, vertical = 8.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    T(h.corner, 17, 600, lines = 1)
                    T(h.fix, 14, color = C.soft)
                    T("On ${h.laps} of ${h.of} laps", 13, color = C.dim)
                }
                N(gap(h.lossS), 24, C.loss)
            }
        }
        val sum = c.bestCornersMs
        if (sum != null && c.bestMs != null) {
            Box(Modifier.padding(horizontal = 20.dp)) { Rule() }
            Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    T("Your best corners added up", 16, 500)
                    T(
                        if (c.bestMs - sum < 5) "Your best lap already has them all." else "${secs((c.bestMs - sum) / 1000.0)} under your best lap. A guide, as they come from different laps.",
                        14, color = C.dim,
                    )
                }
                N(lapTime(sum), 24)
            }
        }
    }
}

/** A heading that says which car and track it is about, and lets you choose another. */
@Composable
fun FocusRow(app: AppModel, title: String, car: String) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Choose car and track") { app.open(Screen.PickCombo) }
        .heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 4.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        T(title, 17, 600, lines = 2)
        T(car, 14, color = C.soft, lines = 1)
    }
    Glyph(Icon.down, C.soft, 24.dp)
}

@Composable
fun Header(title: String, detail: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically,
) {
    IconBtn(Icon.back, "Back", onClick = onBack)
    Column(Modifier.weight(1f).padding(start = 4.dp)) {
        T(title, 20, 600, lines = 1)
        T(detail, 13, color = C.dim, lines = 1)
    }
    actions()
}

@Composable
fun SessionScreen(app: AppModel, at: Screen.Session) {
    val l = load(at) { app.get("sessions/${at.id}", ::parseSession) }
    Column(Modifier.fillMaxSize()) {
        val s = l.reply?.value
        Header(s?.row?.combo?.trackName ?: "Session", s?.let { "${it.row.combo.carName}, ${dayTime(it.row.date)}" } ?: "", app::back)
        SavedNote(l)
        Loaded(l) { d ->
            LazyColumn {
                items(d.laps) { lap ->
                    val best = lap.timeMs == d.row.bestMs && lap.cuts == 0
                    val notes = listOfNotNull(
                        lap.part.ifEmpty { null }, "track limits".takeIf { lap.cuts > 0 }, "best".takeIf { best },
                        "no driving line".takeIf { lap.recordedId == null },
                    )
                    ListRow("Lap ${lap.n}", notes.joinToString(", "), lapTime(lap.timeMs), if (best) C.throttle else C.text,
                        lap.recordedId?.let { id -> { app.open(Screen.LapMap(id)) } })
                }
            }
        }
    }
}
