package app.acraceengineer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import org.json.JSONException
import java.io.IOException
import java.util.Locale
import kotlin.math.abs

/** Read at a glance from the rig, so the gap is the biggest thing on it. */
@Composable
fun LiveScreen(app: AppModel) {
    var live by remember { mutableStateOf<Live?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                try {
                    live = app.live()
                    error = null
                } catch (e: PcError) {
                    error = if (e.status == 404) "Update the helper on your PC." else e.message
                } catch (_: IOException) {
                    error = "Can't reach your PC. Trying again."
                } catch (_: JSONException) {
                    error = "Update the helper on your PC to version 0.3.0 or newer."
                }
                delay(if (error == null && live?.driving == true) 200 else 1500)
            }
        }
    }
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    Column(Modifier.fillMaxSize()) {
        val l = live?.takeIf { it.driving }
        Header(l?.trackName ?: "Live screen", l?.carName ?: "", app::back)
        // Old figures would mislead, so an error replaces them.
        val stop = error
        if (stop != null) Message("No live figures", stop)
        else if (live == null) Message("Connecting", "Asking your PC for live figures.")
        else if (l == null) Message("Waiting for the game", "Start driving and your lap appears here. The screen stays on.")
        else BoxWithConstraints(Modifier.fillMaxSize().navigationBarsPadding()) {
            if (maxWidth < 600.dp) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(24.dp)) {
                GapNow(l, 120)
                Times(l)
                NextGoal(l)
            } else Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), Arrangement.spacedBy(32.dp), Alignment.CenterVertically) {
                Box(Modifier.weight(1.2f)) { GapNow(l, 150) }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) { Times(l); NextGoal(l) }
            }
        }
    }
}

fun shortGap(s: Double): String = String.format(Locale.US, "%s%.1f", if (s < -.05) "−" else if (s >= .05) "+" else "", abs(s))

@Composable
private fun GapNow(l: Live, size: Int) = Column {
    val g = l.gapS
    N(if (g == null) "–" else shortGap(g), size, if (g == null) C.dim else if (g >= .05) C.loss else if (g < -.05) C.throttle else C.text)
    T(if (l.inPit) "In the pits" else if (l.bestMs == null) "No recorded lap here to compare with yet" else "Seconds to your best lap", 16, color = C.soft)
}

@Composable
private fun Times(l: Live) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
    for ((name, ms) in listOf("Lap ${l.lap}" to l.timeMs, "Last lap" to l.lastMs, "Best lap" to l.bestMs))
        if (ms != null) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            T(name, 16, color = C.soft)
            N(if (ms == l.timeMs) lapTime(ms).dropLast(2) else lapTime(ms), 34)
        }
}

@Composable
private fun NextGoal(l: Live) {
    if (l.goalCorner == null) return
    Column(Modifier.fillMaxWidth().background(C.surface).padding(16.dp)) {
        T("Goal: ${l.goalCorner}", 20, 600)
        T(l.goalFix ?: "", 18, color = C.soft)
    }
}
