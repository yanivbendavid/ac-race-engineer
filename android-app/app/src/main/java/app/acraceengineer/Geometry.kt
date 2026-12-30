package app.acraceengineer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class Pedal { Throttle, Coast, Brake }

fun Side.pedal(i: Int) = if (brake[i] > .05f) Pedal.Brake else if (gas[i] > .05f) Pedal.Throttle else Pedal.Coast

/** Runs of one pedal state. Neighbours share a point, so the line has no gaps. */
fun Side.pedalRuns(range: IntRange): List<Pair<Pedal, IntRange>> {
    val out = ArrayList<Pair<Pedal, IntRange>>()
    var from = range.first
    for (i in range.first + 1..range.last) if (pedal(i) != pedal(from)) {
        out += pedal(from) to from..i
        from = i
    }
    out += pedal(from) to from..range.last
    return out
}

/**
 * Part of a lap laid out in a box of [size] pixels. Sideways distances are drawn at
 * [lateral] pixels per metre when that is larger than the map's own scale, because
 * a metre of line is too small to see on a whole circuit.
 */
class TrackMap(a: Analysis, val range: IntRange, size: Size, pad: Float, lateral: Float, turn: Boolean) {
    val line: List<Offset>
    val you: List<Offset>
    val road: List<Offset>
    val roadWidth: Float

    init {
        val x = a.ref.x
        val y = a.ref.y
        val n = a.size
        fun spin(px: Float, py: Float, r: Boolean) = if (r) Offset(-py, px) else Offset(px, py)
        fun box(r: Boolean): Rect {
            var b = Rect(spin(x[range.first], y[range.first], r), 0f)
            for (i in range) spin(x[i], y[i], r).let { b = Rect(min(b.left, it.x), min(b.top, it.y), max(b.right, it.x), max(b.bottom, it.y)) }
            return b
        }
        fun fit(b: Rect) = min((size.width - 2 * pad) / max(b.width, 1f), (size.height - 2 * pad) / max(b.height, 1f))
        val r = turn && fit(box(true)) > fit(box(false)) * 1.1f
        val b = box(r)
        val k = fit(b)
        val side = max(k, lateral)
        val mid = Offset(size.width / 2, size.height / 2)
        val whole = range.first == 0 && range.last == n - 1
        val l = ArrayList<Offset>()
        val u = ArrayList<Offset>()
        val c = ArrayList<Offset>()
        var width = 0f
        for (i in range) {
            val p = if (i == 0) (if (whole) n - 1 else 0) else i - 1
            val q = if (i == n - 1) (if (whole) 0 else i) else i + 1
            val tx = x[q] - x[p]
            val ty = y[q] - y[p]
            val m = max(hypot(tx, ty), 1e-3f)
            val nx = -ty / m
            val ny = tx / m
            val at = (spin(x[i], y[i], r) - b.center) * k + mid
            val out = spin(nx, ny, r) * side
            val off = (a.you.x[i] - x[i]) * nx + (a.you.y[i] - y[i]) * ny
            l += at
            u += at + out * off
            if (a.left != null && a.right != null) {
                c += at + out * ((a.right[i] - a.left[i]) / 2)
                width += a.left[i] + a.right[i]
            } else c += at
        }
        if (whole) for (e in listOf(l, u, c)) e += e[0]
        line = l
        you = u
        road = c
        roadWidth = if (width > 0) width / range.count() * side else 11 * side
    }

    fun at(station: Int) = station.coerceIn(range.first, range.last) - range.first
}

/** Finds a spot for each label near its anchor, clear of the track and of the others. */
fun placeLabels(anchors: List<Offset>, sizes: List<Size>, track: List<Offset>, bounds: Rect, clear: Float): List<Rect> {
    val placed = ArrayList<Rect>()
    for ((a, s) in anchors.zip(sizes)) {
        var best = Rect(a, s)
        var cost = Float.MAX_VALUE
        for (step in 0..8) for (d in 0 until 16) {
            val t = d * PI / 8
            val far = clear * (1.2f + step * .8f)
            val c = a + Offset(cos(t).toFloat() * (far + s.width / 2), sin(t).toFloat() * (far + s.height / 2))
            val box = Rect(
                Offset(
                    (c.x - s.width / 2).coerceIn(bounds.left, max(bounds.left, bounds.right - s.width)),
                    (c.y - s.height / 2).coerceIn(bounds.top, max(bounds.top, bounds.bottom - s.height)),
                ), s,
            )
            val grown = box.inflate(clear)
            val hits = track.count { grown.contains(it) }
            val overlap = placed.count { it.inflate(clear * .3f).overlaps(box) }
            val gap = hypot(max(0f, abs(box.center.x - a.x) - s.width / 2), max(0f, abs(box.center.y - a.y) - s.height / 2))
            val v = overlap * 10000f + hits * 60f + gap
            if (v < cost) { cost = v; best = box }
        }
        placed += best
    }
    return placed
}
