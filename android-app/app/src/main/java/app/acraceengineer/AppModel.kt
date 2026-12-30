package app.acraceengineer

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import org.json.JSONObject
import java.io.File

enum class Tab { Home, Laps, Stats, Pc }

sealed interface Screen {
    data object Live : Screen
    data class Session(val id: String) : Screen
    data class LapMap(val lapId: Int, val best: Boolean = false) : Screen
    data class Coach(val lapId: Int, val corner: Int, val best: Boolean = false) : Screen
    data class Telemetry(val lapId: Int, val best: Boolean = false) : Screen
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

    fun open(s: Screen) { stack.add(s) }
    fun replace(s: Screen) { stack[stack.lastIndex] = s }
    fun back() { stack.removeAt(stack.lastIndex) }

    suspend fun pair(found: Pc, code: String) {
        val t = client.pair(found, code, "${Build.MANUFACTURER} ${Build.MODEL}")
        client.forget()
        analyses.clear()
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
        stack.clear()
        token = null
        notice = why
        pc = null
    }

    suspend fun <T> get(path: String, parse: (JSONObject) -> T): Reply<T> = guarded { p, t -> client.get(p, t, path, parse) }

    private val analyses = LinkedHashMap<String, Reply<Analysis>>()

    /** The coach and telemetry screens reuse what the lap map just loaded. */
    suspend fun analysis(lapId: Int, best: Boolean, fresh: Boolean): Reply<Analysis> {
        val path = "laps/$lapId/analysis" + if (best) "?against=best" else ""
        if (!fresh) analyses[path]?.let { return it }
        return get(path, ::parseAnalysis).also {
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
