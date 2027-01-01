package app.acraceengineer

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import org.json.JSONException
import java.io.IOException
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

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
    val window = (view.context as? Activity)?.window
    DisposableEffect(window) {
        // The clock and system bars would only distract while driving; a swipe from the edge shows them.
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { bars?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    val l = live?.takeIf { it.driving }
    // Old figures would mislead, so an error replaces them.
    val stop = error
    if (stop != null || l == null) Column(Modifier.fillMaxSize()) {
        Header("Live screen", "", app::back)
        if (stop != null) Message("No live figures", stop)
        else if (live == null) Message("Connecting", "Asking your PC for live figures.")
        else Message("Waiting for the game", "Start driving and your lap appears here. The screen stays on.")
    } else Column(Modifier.fillMaxSize().displayCutoutPadding()) {
        GapBar(l.gapS, app::back)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (maxWidth < 600.dp) Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp), Arrangement.spacedBy(24.dp),
            ) {
                GapNow(l, 140)
                Times(l)
                NextGoal(l)
                CarNow(l)
            } else Row(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 12.dp), Arrangement.spacedBy(32.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.SpaceBetween) { GapNow(l, 150); Times(l) }
                Column(Modifier.width(264.dp).fillMaxHeight().verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) { NextGoal(l); CarNow(l) }
            }
        }
    }
}

/** Two decimals: thousandths can't be read while driving. */
fun shortGap(s: Double): String = String.format(Locale.US, "%s%.2f", if (s < -.005) "−" else if (s >= .005) "+" else "", abs(s))

/** Grows from the middle: green to the left when ahead, red to the right when behind. Full at one second. */
@Composable
private fun GapBar(gap: Double?, onBack: () -> Unit) = Box(
    Modifier.fillMaxWidth().height(56.dp).background(C.surface).drawBehind {
        val mid = size.width / 2
        val w = ((gap ?: 0.0).coerceIn(-1.0, 1.0) * mid).toFloat()
        drawRect(if (w < 0) C.throttle else C.brake, Offset(minOf(mid, mid + w), 0f), Size(abs(w), size.height))
        drawRect(C.text, Offset(mid - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
    }, Alignment.CenterStart,
) { Box(Modifier.padding(start = 4.dp).clip(RoundedCornerShape(24.dp)).background(C.surface)) { IconBtn(Icon.back, "Back", onClick = onBack) } }

@Composable
private fun GapNow(l: Live, size: Int) = Column {
    val g = l.gapS
    // The font leaves much room above and below its digits, which shows at this size.
    Box(Modifier.height(with(LocalDensity.current) { (size * .8f).sp.toDp() }), Alignment.Center) { N(if (g == null) "–" else shortGap(g), size, if (g == null) C.dim else if (g >= .005) C.loss else if (g < -.005) C.throttle else C.text, modifier = Modifier.wrapContentHeight(unbounded = true)) }
    Spacer(Modifier.height(8.dp))
    T(if (l.inPit) "In the pits" else if (l.bestMs == null) "No recorded lap here to compare with yet" else "Seconds to your best lap", 17, color = C.soft)
}

@Composable
private fun Times(l: Live) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(28.dp)) {
    val target = if (l.bestMs != null && l.gapS != null) l.bestMs + (l.gapS * 1000).roundToInt() + 5 else null
    for ((name, text) in listOfNotNull(
        if (target != null) "On course for" to lapTime(target).dropLast(1) else "Lap ${l.lap}" to lapTime(l.timeMs).dropLast(2),
        l.lastMs?.let { "Last lap" to lapTime(it) }, l.bestMs?.let { "Best lap" to lapTime(it) },
    )) Column { T(name, 14, color = C.dim); N(text, 32) }
}

@Composable
private fun NextGoal(l: Live) {
    if (l.goalCorner == null) return
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(C.surface).padding(horizontal = 16.dp, vertical = 12.dp)) {
        T("Goal: ${l.goalCorner}", 17, 600)
        T(l.goalFix ?: "", 15, color = C.soft)
    }
}

@Composable
private fun CarNow(l: Live) {
    l.tyreC?.let { Tyres(it, l.tyrePsi) }
    if (l.fuel != null) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        T(if (l.fuelLaps != null) "Fuel for" else "Fuel", 15, color = C.soft)
        N(if (l.fuelLaps != null) String.format(Locale.US, "%.1f laps", l.fuelLaps) else String.format(Locale.US, "%.1f L", l.fuel), 32)
    }
}
