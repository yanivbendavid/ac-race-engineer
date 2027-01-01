package app.acraceengineer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale

private fun CornerProgress.color() = when (trend) { "quicker" -> C.throttle; "slower" -> C.loss; else -> C.text }
private fun CornerProgress.word() = when (trend) { "quicker" -> "Quicker"; "slower" -> "Slower"; else -> "No real change" }

/** Each point averaged with up to two laps on either side, so one odd lap doesn't bend the line. */
fun smooth(t: List<Double>): List<Double> = t.indices.map { i ->
    val r = minOf(2, i, t.lastIndex - i)
    t.subList(i - r, i + r + 1).average()
}

@Composable
fun ProgressScreen(app: AppModel) {
    val l = load("progress" to app.focus) {
        try { app.get("progress" + app.focus.query("?"), ::parseProgress) } catch (e: PcError) { throw if (e.status == 404) PcError(OLD_HELPER, 404) else e }
    }
    var chosen by rememberSaveable { mutableIntStateOf(-1) }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        val p = l.reply?.value
        Header("Corner progress", p?.combo?.let { "${it.trackName}, ${it.carName}" } ?: "", app::back)
        SavedNote(l)
        Loaded(l) { d ->
            if (d.combo == null) return@Loaded Message("Nothing recorded yet", "Keep the helper running on your PC while you drive.")
            if (d.note != null) return@Loaded Message("Not enough laps yet", d.note)
            Column(Modifier.verticalScroll(rememberScrollState())) {
                T(
                    "Your ${d.compared} newest clean laps against your ${d.compared} oldest, from ${d.laps} laps since ${day(d.from)}.",
                    14, color = C.soft, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp),
                )
                val c = d.corners.firstOrNull { it.index == chosen } ?: d.corners.first()
                Column(Modifier.fillMaxWidth().background(C.surface).padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            T(c.corner, 17, 600)
                            T(if (c == d.corners.first() && c.trend == "quicker") "Most improved" else c.word(), 14, color = C.soft)
                        }
                        N(gap(c.changeS), 36, c.color())
                    }
                    Times(c)
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        T(day(d.from), 13, color = C.dim)
                        T(day(d.to), 13, color = C.dim)
                    }
                    QuietButton("See this corner on your newest lap", Modifier.fillMaxWidth()) { app.open(Screen.Coach(c.lapId, c.index)) }
                }
                d.corners.forEachIndexed { i, x ->
                    if (i > 0) Box(Modifier.padding(horizontal = 20.dp)) { Rule() }
                    Row(
                        Modifier.fillMaxWidth().selectable(x == c, role = Role.RadioButton) { chosen = x.index }
                            .background(if (x == c) C.surface else Color.Transparent).heightIn(min = 64.dp).padding(horizontal = 20.dp, vertical = 8.dp),
                        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            T(x.corner, 16, 500, lines = 1)
                            T(x.word(), 14, color = C.dim)
                        }
                        Trend(smooth(x.times), x.color(), Modifier.size(84.dp, 32.dp), 2.dp)
                        Box(Modifier.width(68.dp), Alignment.CenterEnd) { N(gap(x.changeS), 24, x.color()) }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun Times(c: CornerProgress) = Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp), Arrangement.spacedBy(10.dp)) {
    fun s(v: Double) = String.format(Locale.US, "%.2f s", v)
    Column(Modifier.height(130.dp), Arrangement.SpaceBetween) {
        N(s(c.times.max()), 14, C.dim, 400)
        N(s(c.times.min()), 14, C.dim, 400)
    }
    Trend(
        smooth(c.times), c.color(),
        Modifier.weight(1f).height(130.dp).semantics { contentDescription = "Time in ${c.corner} on ${c.times.size} laps, from ${s(c.times.first())} to ${s(c.times.last())}" },
        2.5.dp, c.times,
    )
}

/** A line over the laps, with the laps themselves as dots when given. Lower is quicker. */
@Composable
private fun Trend(line: List<Double>, color: Color, modifier: Modifier, width: Dp, dots: List<Double>? = null) = Box(
    modifier.drawWithCache {
        val all = dots ?: line
        val low = all.min()
        val span = (all.max() - low).coerceAtLeast(.05)
        val pad = 8.dp.toPx().coerceAtMost(size.height / 6)
        fun at(i: Int, v: Double) = Offset(pad + i * (size.width - 2 * pad) / (all.size - 1), pad + ((low + span - v) / span).toFloat() * (size.height - 2 * pad))
        val p = path(line.mapIndexed(::at))
        val spots = dots?.mapIndexed(::at)
        onDrawBehind {
            if (spots != null) for (y in listOf(pad, size.height / 2, size.height - pad)) drawLine(Color(0xFF2C323A), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            spots?.forEach { drawCircle(C.dim, 3.dp.toPx(), it) }
            drawPath(p, color, style = Stroke(width.toPx(), join = StrokeJoin.Round))
        }
    },
)
