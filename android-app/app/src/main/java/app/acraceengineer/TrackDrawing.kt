package app.acraceengineer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

fun path(p: List<Offset>, from: Int = 0, to: Int = p.lastIndex) = Path().apply {
    moveTo(p[from].x, p[from].y)
    for (i in from + 1..to) lineTo(p[i].x, p[i].y)
}

/** The stretch of track worth showing for one corner. */
fun cornerRange(a: Analysis, c: Corner): IntRange {
    val brake = listOfNotNull(c.you.brakeM, c.ref.brakeM).minOrNull() ?: c.fromM
    val apex = maxOf(c.you.apexM, c.ref.apexM)
    val gas = listOfNotNull(c.you.fullThrottleM, c.ref.fullThrottleM).maxOrNull() ?: apex
    return a.station(maxOf(c.fromM, brake) - 50)..a.station(maxOf(minOf(c.toM, gas + 60), apex + 80))
}

/** Road, reference line, then your line coloured by pedal. */
fun DrawScope.drawTrack(m: TrackMap, a: Analysis, road: Color, edge: Color?, you: Float, ref: Float) {
    val r = path(m.road)
    if (edge != null) drawPath(r, edge, style = Stroke(m.roadWidth + 4, join = StrokeJoin.Round))
    drawPath(r, road, style = Stroke(m.roadWidth, join = StrokeJoin.Round))
    if (ref > 0) drawPath(path(m.line), C.text, style = Stroke(ref, join = StrokeJoin.Round))
    for ((pedal, run) in a.you.pedalRuns(m.range)) {
        // A closed lap has one extra point, which joins the last station to the first.
        val to = run.last - m.range.first + if (run.last == m.range.last && m.you.size > m.range.count()) 1 else 0
        drawPath(path(m.you, run.first - m.range.first, to), C.of(pedal), style = Stroke(you, cap = StrokeCap.Butt, join = StrokeJoin.Round))
    }
}
