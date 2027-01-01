package app.acraceengineer

import org.json.JSONArray
import org.json.JSONObject

/** What the PC helper sends, as plain classes. */

data class Combo(val car: String, val track: String, val layout: String, val carName: String, val trackName: String, val outline: List<Float>? = null)

data class SessionRow(val id: String, val date: Long, val combo: Combo, val laps: Int, val bestMs: Int?)

data class Goal(val combo: Combo, val corner: String, val fix: String, val lossS: Double, val lapId: Int?, val cornerIndex: Int?)

data class Home(
    val last: SessionRow?, val previousBestMs: Int?, val reviewLapId: Int?, val goal: Goal?, val earlier: List<SessionRow>,
    val cleanLaps: Int? = null, val typicalMs: Int? = null, val fuelPerLap: Double? = null, val oldHelper: Boolean = false,
)

data class CornerProgress(val corner: String, val index: Int, val changeS: Double, val trend: String, val times: List<Double>, val lapId: Int)

/** How each corner changed from the oldest good laps to the newest, the most improved first. */
data class Progress(
    val combo: Combo?, val laps: Int = 0, val note: String? = null, val compared: Int = 0, val from: Long = 0, val to: Long = 0,
    val corners: List<CornerProgress> = emptyList(),
)

/** Averages over a lap. Tyres are front left, front right, rear left, rear right. */
data class CarState(val fuelUsed: Double?, val tyreC: List<Double>?, val tyrePsi: List<Double>?, val airC: Int?, val roadC: Int?)

data class Habit(val corner: String, val cornerIndex: Int, val laps: Int, val of: Int, val lossS: Double, val fix: String, val lapId: Int)

/** What several laps have in common, and how the goal corner went since the goal was set. */
data class Coaching(
    val trackName: String?, val carName: String?, val habits: List<Habit>, val lapsUsed: Int, val bestMs: Int?, val bestCornersMs: Int?, val note: String?,
    val goalLaps: Int?, val goalGainS: Double?,
)

data class Live(
    val driving: Boolean, val trackName: String = "", val carName: String = "", val lap: Int = 0, val timeMs: Int = 0, val lastMs: Int? = null,
    val bestMs: Int? = null, val gapS: Double? = null, val inPit: Boolean = false, val goalCorner: String? = null, val goalFix: String? = null,
    val fuelLaps: Double? = null, val fuel: Double? = null, val tyreC: List<Double>? = null, val tyrePsi: List<Double>? = null,
)

data class SessionLap(val part: String, val n: Int, val timeMs: Int, val cuts: Int, val recordedId: Int?)

data class SessionDetail(val row: SessionRow, val laps: List<SessionLap>)

data class RecordedLap(val id: Int, val combo: Combo, val timeMs: Int, val cuts: Int, val started: Long, val session: String, val state: CarState? = null)

data class Driven(val combo: Combo, val laps: Int, val recorded: Int, val last: Long, val bestMs: Int?)

data class Status(
    val sessions: Int, val tracksWithLine: Int, val recordedLaps: Int, val driving: Boolean,
    val gameFound: Boolean, val managerFound: Boolean, val version: String,
)

data class Trend(val date: Long, val bestMs: Int)

data class Focus(
    val combo: Combo, val trend: List<Trend>, val bestMs: Int?, val idealMs: Int?,
    val lossByKind: List<Pair<String, Double>>, val note: String?,
)

data class Stats(val laps: Int, val km: Int, val hours: Double, val focus: Focus?, val cars: List<Pair<String, Int>>)

class Side(
    val timeMs: Int, val x: FloatArray, val y: FloatArray, val kmh: FloatArray, val gas: FloatArray, val brake: FloatArray,
)

data class CornerSide(
    val brakeM: Int?, val peakBrake: Double, val minKmh: Int, val fullThrottleM: Int?, val apexM: Int, val coastS: Double,
)

data class Corner(
    val index: Int, val name: String, val fromM: Int, val toM: Int, val lossS: Double, val entryLossS: Double,
    val exitLossS: Double, val fix: String, val you: CornerSide, val ref: CornerSide,
)

class Analysis(
    val lap: RecordedLap, val lengthM: Int, val stepM: Float, val gapS: Double, val delta: FloatArray,
    val you: Side, val ref: Side, val left: FloatArray?, val right: FloatArray?, val sectors: List<Double>,
    val corners: List<Corner>, val ranked: List<Int>, val against: String, val againstStarted: Long?, val fromLaps: Int,
) {
    val size get() = ref.x.size
    val refName get() = when (against) { "best" -> "Best"; "lap" -> "Other"; else -> "Ideal" }
    val refLap get() = when (against) { "best" -> "best lap"; "lap" -> "other lap"; else -> "ideal lap" }
    fun station(m: Int) = (m / stepM).toInt().coerceIn(0, size - 1)
}

private fun JSONObject.int(k: String): Int? = if (isNull(k)) null else getInt(k)
private fun JSONObject.num(k: String): Double? = if (isNull(k)) null else getDouble(k)
private fun JSONObject.nums(k: String): List<Double>? = optJSONArray(k)?.let { a -> List(a.length(), a::getDouble) }
private fun JSONObject.obj(k: String): JSONObject? = if (isNull(k)) null else getJSONObject(k)
private fun JSONObject.date(k: String) = (getDouble(k) * 1000).toLong()
private fun <T> JSONArray.map(f: (JSONObject) -> T): List<T> = (0 until length()).map { f(getJSONObject(it)) }
private fun JSONArray.floats() = FloatArray(length()) { getDouble(it).toFloat() }

private fun JSONObject.combo() = Combo(
    getString("car"), getString("track"), getString("layout"), getString("car_name"), getString("track_name"),
    optJSONArray("outline")?.floats()?.toList(),
)

private fun JSONObject.sessionRow() = SessionRow(getString("id"), date("date"), combo(), getInt("laps"), int("best_ms"))

private fun JSONObject.recordedLap() = RecordedLap(
    getInt("id"), combo(), getInt("time_ms"), getInt("cuts"), date("started"), getString("session_name"),
    obj("state")?.let { CarState(it.num("fuel_used"), it.nums("tyre_c"), it.nums("tyre_psi"), it.int("air_c"), it.int("road_c")) },
)

fun parseHome(o: JSONObject): Home {
    val last = o.obj("last")
    return Home(
        last?.sessionRow(), last?.int("previous_best_ms"), last?.int("review_lap_id"),
        o.obj("goal")?.let {
            Goal(it.combo(), it.getString("corner"), it.getString("fix"), it.getDouble("loss_s"), it.int("lap_id"), it.int("corner_index"))
        },
        o.getJSONArray("earlier").map { it.sessionRow() },
        last?.int("clean_laps"), last?.int("typical_ms"), last?.num("fuel_per_lap"), last != null && !last.has("clean_laps"),
    )
}

fun parseCoaching(o: JSONObject): Coaching {
    val f = o.obj("focus")
    val g = o.obj("goal_result")
    return Coaching(
        f?.getString("track_name"), f?.getString("car_name"),
        f?.getJSONArray("habits")?.map {
            Habit(
                it.getString("corner"), it.getInt("corner_index"), it.getInt("laps"), it.getInt("of"), it.getDouble("typical_loss_s"),
                it.getString("fix"), it.getInt("lap_id"),
            )
        } ?: emptyList(),
        f?.getInt("laps_used") ?: 0, f?.int("best_ms"), f?.int("best_corners_ms"),
        if (f == null || f.isNull("note")) null else f.getString("note"),
        g?.getInt("laps"), if (g == null || g.isNull("gain_s")) null else g.getDouble("gain_s"),
    )
}

fun parseLive(o: JSONObject): Live {
    if (!o.getBoolean("driving")) return Live(false)
    val goal = o.obj("goal")
    return Live(
        true, o.getString("track_name"), o.getString("car_name"), o.getInt("lap"), o.getInt("time_ms"), o.int("last_ms"), o.int("best_ms"),
        if (o.isNull("gap_s")) null else o.getDouble("gap_s"), o.getBoolean("in_pit"), goal?.getString("corner"), goal?.getString("fix"),
        o.num("fuel_laps"), o.num("fuel"), o.nums("tyre_c"), o.nums("tyre_psi"),
    )
}

fun parseSession(o: JSONObject) = SessionDetail(
    o.sessionRow().copy(laps = o.getInt("laps")),
    o.getJSONArray("parts").map { p ->
        p.getJSONArray("laps").map {
            SessionLap(p.getString("name"), it.getInt("n"), it.getInt("time_ms"), it.getInt("cuts"), it.int("recorded_id"))
        }
    }.flatten(),
)

fun parseCombos(o: JSONObject) =
    o.getJSONArray("combos").map { Driven(it.combo(), it.getInt("laps"), it.getInt("recorded"), it.date("last"), it.int("best_ms")) }

fun parseProgress(o: JSONObject): Progress {
    val f = o.obj("focus") ?: return Progress(null)
    val corners = f.getJSONArray("corners").map {
        CornerProgress(it.getString("corner"), it.getInt("corner_index"), it.getDouble("change_s"), it.getString("trend"), it.nums("times_s")!!, it.getInt("lap_id"))
    }
    if (!f.isNull("note") || corners.isEmpty()) return Progress(f.combo(), f.getInt("laps"), f.optString("note"))
    return Progress(f.combo(), f.getInt("laps"), null, f.getInt("compared"), f.date("from"), f.date("to"), corners)
}

fun parseLaps(o: JSONObject) = o.getJSONArray("laps").map { it.recordedLap() }

fun parseStatus(o: JSONObject) = Status(
    o.getInt("sessions"), o.getInt("tracks_with_ideal_line"), o.getInt("recorded_laps"), o.getBoolean("driving"),
    o.getBoolean("game_found"), o.getBoolean("content_manager_found"), o.getString("version"),
)

fun parseStats(o: JSONObject) = Stats(
    o.getInt("laps"), o.getInt("km"), o.getDouble("hours"),
    o.obj("focus")?.let { f ->
        Focus(
            f.combo(), f.getJSONArray("trend").map { Trend(it.date("date"), it.getInt("best_ms")) },
            f.int("best_ms"), f.int("ideal_ms"),
            f.obj("loss_by_kind")?.let { l -> l.keys().asSequence().map { it to l.getDouble(it) }.sortedByDescending { it.second }.toList() }
                ?: emptyList(),
            if (f.isNull("analysis_note")) null else f.getString("analysis_note"),
        )
    },
    o.getJSONArray("cars").map { it.getString("car_name") to it.getInt("km") },
)

private fun JSONObject.side() = Side(
    getInt("time_ms"), getJSONArray("x").floats(), getJSONArray("y").floats(), getJSONArray("kmh").floats(),
    getJSONArray("gas").floats(), getJSONArray("brake").floats(),
)

private fun JSONObject.cornerSide() =
    CornerSide(int("brake_m"), getDouble("peak_brake"), getInt("min_kmh"), int("full_throttle_m"), getInt("apex_m"), optDouble("coast_s", 0.0))

fun parseAnalysis(o: JSONObject): Analysis {
    val width = o.obj("width")
    val against = o.getJSONObject("compared_with")
    return Analysis(
        o.getJSONObject("lap").recordedLap(), o.getInt("length_m"), o.getDouble("step_m").toFloat(), o.getDouble("gap_s"),
        o.getJSONArray("delta_s").floats(), o.getJSONObject("you").side(), o.getJSONObject("reference").side(),
        width?.getJSONArray("left")?.floats(), width?.getJSONArray("right")?.floats(),
        o.optJSONArray("sectors")?.floats()?.map { it.toDouble() } ?: emptyList(),
        o.getJSONArray("corners").map {
            Corner(
                it.getInt("index"), it.getString("name"), it.getInt("from_m"), it.getInt("to_m"), it.getDouble("loss_s"),
                it.getDouble("entry_loss_s"), it.getDouble("exit_loss_s"), it.getString("fix"),
                it.getJSONObject("you").cornerSide(), it.getJSONObject("reference").cornerSide(),
            )
        },
        o.getJSONArray("ranked").let { r -> (0 until r.length()).map(r::getInt) },
        against.getString("kind"), if (against.has("started")) against.date("started") else null, against.optInt("from_laps"),
    )
}
