package app.acraceengineer

import android.content.pm.ActivityInfo
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun TelemetryScreen(app: AppModel, at: Screen.Telemetry) {
    val activity = LocalActivity.current
    DisposableEffect(Unit) {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    val l = load(at) { app.analysis(at.lapId, at.against, it) }
    val a = l.reply?.value
    if (a == null) return Column {
        Header("Telemetry", "", app::back)
        Loaded(l) {}
    }
    val worst = a.corners[a.ranked.first()]
    var marker by remember(a) { mutableIntStateOf(a.station(worst.ref.brakeM?.plus(40) ?: worst.ref.apexM)) }
    BoxWithConstraints(Modifier.fillMaxSize().background(C.bg)) {
        if (maxWidth > maxHeight) Row(Modifier.fillMaxSize()) {
            Column(Modifier.background(C.surface).windowInsetsPadding(WindowInsets.safeDrawing.only(start = true)).width(248.dp).fillMaxHeight().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp)) {
                Side(app, a, marker, Modifier.weight(1f))
            }
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(start = false)).padding(start = 16.dp, end = 20.dp, top = 10.dp, bottom = 8.dp),
            ) { Charts(a, marker) { marker = it } }
        } else Column(Modifier.verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp)) {
            Side(app, a, marker, Modifier.height(220.dp))
            Spacer(Modifier.height(16.dp))
            Charts(a, marker) { marker = it }
        }
    }
}

@Composable
private fun WindowInsets.only(start: Boolean): WindowInsets {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val dir = androidx.compose.ui.platform.LocalLayoutDirection.current
    return WindowInsets(
        left = if (start) getLeft(density, dir) else 0, right = if (start) 0 else getRight(density, dir),
        top = getTop(density), bottom = getBottom(density),
    )
}

@Composable
private fun Side(app: AppModel, a: Analysis, marker: Int, mapSize: Modifier) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Icon.back, "Back", onClick = app::back)
        Column {
            T(a.lap.combo.trackName, 17, 600, lines = 1)
            T("${lapTime(a.you.timeMs)}, ${a.lap.combo.carName}", 13, color = C.dim, lines = 1)
        }
    }
    Box(mapSize.fillMaxWidth().drawWithCache {
        val map = TrackMap(a, 0 until a.size, size, 12.dp.toPx(), .6.dp.toPx(), true)
        onDrawBehind {
            drawTrack(map, a, Color(0xFF343A43), null, 2.25.dp.toPx(), 0f)
            val p = map.you[marker]
            drawCircle(C.text, 6.dp.toPx(), p)
            drawCircle(C.surface, 7.dp.toPx(), p, style = Stroke(2.dp.toPx()))
        }
    })
    val m = (marker * a.stepM).roundToInt()
    val where = a.corners.firstOrNull { m in it.fromM until it.toM } ?: a.corners.last()
    T("${where.name}, ${count(m)} m", 14, color = C.soft, lines = 1)
    val d = a.delta[marker].toDouble()
    N(gap(d), 44, C.gap(d))
    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Column { T("You", 13, color = C.dim); N("${a.you.kmh[marker].roundToInt()} km/h", 22) }
        Column { T(a.refName, 13, color = C.dim); N("${a.ref.kmh[marker].roundToInt()} km/h", 22, weight = 500) }
    }
}

@Composable
private fun Charts(a: Analysis, marker: Int, move: (Int) -> Unit) {
    val all = 0 until a.size
    val low = remember(a) { (minOf(a.you.kmh.min(), a.ref.kmh.min()) / 10).toInt() * 10f }
    val high = remember(a) { ((maxOf(a.you.kmh.max(), a.ref.kmh.max()) / 10).toInt() + 1) * 10f }
    val r = a.refName.lowercase()
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        T("Speed, ${low.toInt()} to ${high.toInt()} km/h", 13, color = C.soft)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Key(C.throttle, "You")
            Key(C.text, a.refName, 2.dp)
        }
    }
    Trace("Speed over the lap", all, a.you.kmh, a.ref.kmh, low, high, marker, 132.dp, pedals = a.you, rules = listOf(low, (low + high) / 2, high), onMove = move)
    val most = remember(a) { a.delta.max().coerceAtLeast(.05f) }
    val least = remember(a) { a.delta.min().coerceAtMost(0f) }
    T("Time ${if (a.gapS >= 0) "lost" else "gained"}, ${secs(a.gapS)} by the finish", 13, color = C.soft)
    Trace("Time lost over the lap", all, a.delta, null, least, most, marker, 60.dp, C.loss, fill = true, rules = listOf(0f), onMove = move)
    ChartHead("Brake", "You ${pct(a.you.brake[marker])}, $r ${pct(a.ref.brake[marker])}")
    Trace("Brake over the lap", all, a.you.brake, a.ref.brake, 0f, 1f, marker, 44.dp, C.brake, onMove = move)
    ChartHead("Throttle", "You ${pct(a.you.gas[marker])}, $r ${pct(a.ref.gas[marker])}")
    Trace("Throttle over the lap", all, a.you.gas, a.ref.gas, 0f, 1f, marker, 44.dp, C.throttle, onMove = move)
}
