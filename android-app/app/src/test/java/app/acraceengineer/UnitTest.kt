package app.acraceengineer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** A circle driven clockwise on screen (y down), so the outside is on the driver's left. */
fun circle(offset: Float, n: Int = 200, radius: Float = 100f): Analysis {
    fun ring(r: Float) = FloatArray(n) { r * cos(it * 2 * PI / n).toFloat() } to FloatArray(n) { r * sin(it * 2 * PI / n).toFloat() }
    fun side(r: Float) = ring(r).let { (x, y) -> Side(60000, x, y, FloatArray(n) { 100f }, FloatArray(n) { if (it < 100) 1f else 0f }, FloatArray(n) { if (it in 100..149) .5f else 0f }) }
    val combo = Combo("c", "t", "", "Car", "Track")
    return Analysis(
        RecordedLap(1, combo, 60000, 0, 0, "Hotlap"), 628, 3.14f, .5, FloatArray(n + 1), side(radius - offset), side(radius),
        FloatArray(n) { 4f }, FloatArray(n) { 6f }, emptyList(), emptyList(), emptyList(), "ideal", null, 1,
    )
}

class UnitTest {
    @Test fun addresses() {
        assertEquals("192.168.1.24" to 9680, parseAddress(" 192.168.1.24 "))
        assertEquals("192.168.1.24" to 80, parseAddress("http://192.168.1.24:80/"))
        assertEquals("gaming-pc.local" to 9680, parseAddress("gaming-pc.local"))
        for (bad in listOf("", "1.2.3.4:99999", "https://x", "a b", "x/../y")) assertNull(bad, parseAddress(bad))
        for (home in listOf("192.168.1.2", "10.0.2.2", "172.16.0.9", "127.0.0.1", "fd00::1")) assertTrue(home, InetAddress.getByName(home).isHome())
        for (away in listOf("8.8.8.8", "172.32.0.1", "2001:4860:4860::8888")) assertFalse(away, InetAddress.getByName(away).isHome())
    }

    @Test fun neighboursStayOnTheLocalNetwork() {
        fun of(ip: String, prefix: Int) = neighbours(InetAddress.getByName(ip) as java.net.Inet4Address, prefix).map { it.hostAddress }
        val home = of("192.168.1.200", 24)
        assertEquals(253, home.size)
        assertEquals("192.168.1.1", home.first())
        assertEquals("192.168.1.254", home.last())
        assertFalse("192.168.1.200" in home)
        assertEquals(253, of("10.0.5.7", 16).size)
        assertTrue(of("10.0.5.7", 16).all { it!!.startsWith("10.0.5.") })
        assertEquals(listOf("192.168.1.1"), of("192.168.1.2", 30))
    }

    @Test fun formats() {
        assertEquals("1:49.812", lapTime(109812))
        assertEquals("+0.412", gap(.412))
        assertEquals("−0.030", gap(-.03))
        assertEquals("1 lap", plural(1, "lap"))
        assertEquals("2,316 laps", plural(2316, "lap"))
    }

    @Test fun helperVersions() {
        for (v in listOf("0.4.0", "0.4.9", "0.3.12")) assertTrue(v, older(v, "0.5.0"))
        for (v in listOf("0.5.0", "0.5.1", "0.10.0", "1.0")) assertFalse(v, older(v, "0.5.0"))
    }

    @Test fun lapsAreGroupedByDay() {
        val combo = Combo("c", "t", "", "Car", "Track")
        fun lap(id: Int, ms: Int, day: Int, cuts: Int = 0) = RecordedLap(id, combo, ms, cuts, day * 86_400_000L + 43_200_000, "Hotlap")
        val d = lapDays(listOf(lap(5, 60500, 9), lap(4, 90000, 9), lap(3, 59000, 9, 1), lap(2, 60000, 9), lap(1, 61000, 3)))
        assertEquals(listOf(listOf(5, 4, 3, 2), listOf(1)), d.map { x -> x.laps.map { it.id } })
        assertEquals(.5, d[0].spreadS!!, 1e-9)   // without the cut lap and the slow one
        assertNull(d[1].spreadS)
        assertEquals(emptyList<LapDay>(), lapDays(emptyList()))
    }

    @Test fun smoothingKeepsEndsAndLength() {
        assertEquals(listOf(1.0, 2.0, 3.0, 4.0, 5.0), smooth(listOf(1.0, 2.0, 3.0, 4.0, 5.0)))
        assertEquals(listOf(0.0, 1.0, .6, 1.0, 0.0).size, smooth(listOf(0.0, 0.0, 3.0, 0.0, 0.0)).size)
        assertEquals(.6, smooth(listOf(0.0, 0.0, 3.0, 0.0, 0.0))[2], 1e-9)
    }

    @Test fun pedalRunsCoverTheLapWithoutGaps() {
        val runs = circle(0f).you.pedalRuns(0..199)
        assertEquals(listOf(Pedal.Throttle, Pedal.Brake, Pedal.Coast), runs.map { it.first })
        assertEquals(0, runs.first().second.first)
        assertEquals(199, runs.last().second.last)
        runs.zipWithNext { a, b -> assertEquals(a.second.last, b.second.first) }
    }

    @Test fun mapKeepsSidesAndEnlargesWidth() {
        val a = circle(offset = 3f) // 3 m to the inside, which is the driver's right
        val size = Size(400f, 300f)
        val m = TrackMap(a, 0 until a.size, size, 20f, 4f, true)
        val mid = Offset(200f, 150f)
        fun r(p: Offset) = hypot(p.x - mid.x, p.y - mid.y)
        for (i in 0 until a.size) {
            assertEquals(130f, r(m.line[i]), .5f)
            assertEquals(130f - 3 * 4, r(m.you[i]), .5f)
            assertEquals(130f - 1 * 4, r(m.road[i]), .5f) // 6 m of road to the right, 4 to the left
        }
        assertEquals(40f, m.roadWidth, .01f)
        assertEquals(a.size + 1, m.line.size)
    }

    @Test fun labelsStayInsideAndApart() {
        val m = TrackMap(circle(0f), 0..199, Size(400f, 400f), 40f, 1f, false)
        val box = Rect(0f, 0f, 400f, 400f)
        val at = listOf(0, 5, 10, 100, 150).map { m.line[it] }
        val spots = placeLabels(at, at.map { Size(80f, 30f) }, m.line, box, 10f)
        for (s in spots) assertTrue(s.left >= 0 && s.top >= 0 && s.right <= 400 && s.bottom <= 400)
        for (i in spots.indices) for (j in 0 until i) assertFalse(spots[i].overlaps(spots[j]))
        for (s in spots) assertTrue(m.line.none { s.contains(it) })
    }
}
