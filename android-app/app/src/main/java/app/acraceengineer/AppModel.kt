package app.acraceengineer

import android.app.Application
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** The helper this app was made with. Older ones work, but lack the newest parts. */
const val HELPER = "0.5.0"
const val OLD_HELPER = "Update the helper on your PC to version $HELPER or newer."

fun older(version: String, than: String): Boolean {
    val (a, b) = listOf(version, than).map { v -> v.split(".").map { it.toIntOrNull() ?: 0 } }
    return (0..2).map { a.getOrElse(it) { 0 }.compareTo(b.getOrElse(it) { 0 }) }.firstOrNull { it != 0 } == -1
}

enum class Tab { Home, Laps, Stats, Pc }

/** against: null for the ideal line, "best", or the number of another lap. */
sealed interface Screen {
    data object Live : Screen
    data class Session(val id: String) : Screen
    data class LapMap(val lapId: Int, val against: String? = null) : Screen
    data class Coach(val lapId: Int, val corner: Int, val against: String? = null) : Screen
    data class Telemetry(val lapId: Int, val against: String? = null) : Screen
    data class PickLap(val lap: RecordedLap) : Screen
    data object PickCombo : Screen
    data object Progress : Screen
}

class AppModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("pc", Context.MODE_PRIVATE)
    val client = PcClient(File(app.filesDir, "saved"))

    var pc by mutableStateOf(prefs.getString("host", null)?.let { Pc(prefs.getString("name", "")!!, it, prefs.getInt("port", HTTP_PORT)) })
        private set
    private var token: String? = prefs.getString("token", null)

    /** Why the connect screen is showing again, if there is a reason. */
    var notice by mutableStateOf<String?>(null)
        private set

    var tab by mutableStateOf(Tab.Home)
    val stack = mutableStateListOf<Screen>()

    /** The car and track that habits and stats are about; null follows the latest session. */
    var focus by mutableStateOf<Combo?>(null)

    fun open(s: Screen) { stack.add(s) }
    fun replace(s: Screen) { stack[stack.lastIndex] = s }
    fun back() { stack.removeAt(stack.lastIndex) }

    suspend fun pair(found: Pc, code: String) {
        val t = client.pair(found, code, "${Build.MANUFACTURER} ${Build.MODEL}")
        client.forget()
        analyses.clear()
        photos.clear()
        prefs.edit { putString("name", found.name).putString("host", found.host).putInt("port", found.port).putString("token", t) }
        token = t
        notice = null
        stack.clear()
        tab = Tab.Home
        pc = found
    }

    fun disconnect(why: String? = null) {
        prefs.edit { clear() }
        client.forget()
        analyses.clear()
        photos.clear()
        stack.clear()
        focus = null
        token = null
        notice = why
        pc = null
    }

    suspend fun <T> get(path: String, parse: (JSONObject) -> T): Reply<T> = guarded { p, t -> client.get(p, t, path, parse) }

    /** Pictures of the cars shown so far; null for a car without one. */
    val photos = HashMap<String, ImageBitmap?>()

    suspend fun photo(car: String): ImageBitmap? {
        if (car in photos) return photos[car]
        val raw = try { guarded { p, t -> client.photo(p, t, car) } } catch (_: IOException) { return null }
        return withContext(Dispatchers.Default) { raw?.let(::decode) }.also { photos[car] = it }
    }

    private fun decode(raw: ByteArray): ImageBitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, o)
        o.inSampleSize = generateSequence(1) { it * 2 }.first { maxOf(o.outWidth, o.outHeight) / it <= 1600 }
        o.inJustDecodeBounds = false
        return BitmapFactory.decodeByteArray(raw, 0, raw.size, o)?.asImageBitmap()
    }

    private val analyses = LinkedHashMap<String, Reply<Analysis>>()

    /** The coach and telemetry screens reuse what the lap map just loaded. */
    suspend fun analysis(lapId: Int, against: String?, fresh: Boolean): Reply<Analysis> {
        val path = "laps/$lapId/analysis" + if (against != null) "?against=$against" else ""
        if (!fresh) analyses[path]?.let { return it }
        val reply = try { get(path, ::parseAnalysis) } catch (e: PcError) {
            throw if (e.status == 400 && against != null) PcError(OLD_HELPER, 400) else e
        }
        return reply.also {
            analyses[path] = it
            if (analyses.size > 4) analyses.remove(analyses.keys.first())
        }
    }

    suspend fun live(): Live = guarded { p, t -> client.live(p, t) }

    suspend fun setGoal(lapId: Int, corner: Int) = guarded { p, t -> client.setGoal(p, t, lapId, corner) }

    private suspend fun <T> guarded(call: suspend (Pc, String) -> T): T {
        val p = pc
        val t = token
        if (p == null || t == null) throw PcError("Pair this phone with your PC first.", 401)
        try {
            return call(p, t)
        } catch (e: PcError) {
            if (e.status == 401) disconnect("Your PC no longer recognises this phone. Pair it again.")
            throw e
        }
    }
}
