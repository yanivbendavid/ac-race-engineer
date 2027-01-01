package app.acraceengineer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

object C {
    val bg = Color(0xFF0C0D0F)
    val surface = Color(0xFF1A1D22)
    val raised = Color(0xFF282D34)
    val badge = Color(0xFF22262C)
    val rule = Color(0xFF30363E)
    val text = Color(0xFFF4F5F7)
    val soft = Color(0xFFC3C9D1)
    val dim = Color(0xFFA7AEB8)
    val red = Color(0xFFE0122D)
    val throttle = Color(0xFF3DDC6B)
    val coast = Color(0xFFFFC400)
    val brake = Color(0xFFFF4B3E)
    val loss = Color(0xFFFF7A6F)
    fun of(p: Pedal) = when (p) { Pedal.Throttle -> throttle; Pedal.Coast -> coast; Pedal.Brake -> brake }
    fun gap(s: Double) = if (s > .0005) loss else if (s < -.0005) throttle else text
}

@OptIn(ExperimentalTextApi::class)
private fun saira(w: Int) = Font(
    R.font.saira, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w), FontVariation.width(100f)),
)
val Saira = FontFamily(saira(400), saira(500), saira(600))
val Condensed = FontFamily(
    Font(R.font.saira_condensed_regular, FontWeight.Normal), Font(R.font.saira_condensed_medium, FontWeight.Medium),
    Font(R.font.saira_condensed_semibold, FontWeight.SemiBold),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = C.red, onPrimary = Color.White, background = C.bg, surface = C.surface, onSurface = C.text,
        surfaceContainer = C.raised, surfaceContainerHigh = C.raised, onSurfaceVariant = C.soft,
    ),
    content = content,
)

/** Body text. */
@Composable
fun T(
    s: String, size: Int = 15, weight: Int = 400, color: Color = C.text, modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE,
) = Text(
    s, modifier, color, style = TextStyle(fontFamily = Saira, fontSize = size.sp, lineHeight = (size * 1.33f).roundToInt().sp, fontWeight = FontWeight(weight)),
    maxLines = lines, overflow = TextOverflow.Ellipsis,
)

/** Times and figures. */
@Composable
fun N(s: String, size: Int, color: Color = C.text, weight: Int = 600, modifier: Modifier = Modifier) = Text(
    s, modifier, color, style = TextStyle(fontFamily = Condensed, fontSize = size.sp, lineHeight = (size * 1.12f).sp, fontWeight = FontWeight(weight)),
    maxLines = 1, softWrap = false,
)

fun lapTime(ms: Int): String = String.format(Locale.US, "%d:%02d.%03d", ms / 60000, ms / 1000 % 60, ms % 1000)
fun gap(s: Double): String = String.format(Locale.US, "%s%.3f", if (s < -.0005) "−" else "+", abs(s))
fun secs(s: Double): String = String.format(Locale.US, "%.3f s", abs(s))
fun count(n: Int): String = String.format(Locale.US, "%,d", n)
fun plural(n: Int, one: String, many: String = one + "s") = "${count(n)} ${if (n == 1) one else many}"
fun day(ms: Long): String {
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = ms }
    val year = if (now[Calendar.YEAR] == then[Calendar.YEAR]) "" else "y"
    return SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "d MMMM$year"), Locale.getDefault()).format(Date(ms))
}
fun dayTime(ms: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

/** Moves after Z are absolute: older Android draws relative ones in the wrong place. */
object Icon {
    const val back = "M20 12H5m6-6.5L4.5 12l6.5 6.5"
    const val next = "m9 5 7 7-7 7"
    const val prev = "m15 5-7 7 7 7"
    const val down = "m6 9 6 6 6-6"
    const val pc = "M3 4.5h18v12H3ZM8.5 20.5h7M12 16.5v4"
    const val check = "M4.5 12.5 10 18 20 6.5"
    const val home = "m4 11 8-7 8 7v9h-5.5v-6h-5v6H4Z"
    const val laps = "M12 6a7.5 7.5 0 1 0 .01 0ZM12 9.5v4h3M9.5 2.5h5"
    const val stats = "M5 20v-8m7 8V4m7 16V9"
    const val chart = "M3 4v16h18M6 14l4-6 3.5 5L17 6.5l3.5 3.5"
    const val dial = "M4 17a8.5 8.5 0 1 1 16 0M12 14l4-5"
    const val falling = "M3 4v16h18M6 8l4 5 4-1 6 5"
    const val more = "M12 4a1.8 1.8 0 1 0 .01 0ZM12 10.2a1.8 1.8 0 1 0 .01 0ZM12 16.4a1.8 1.8 0 1 0 .01 0Z"
}

@Composable
fun Glyph(path: String, color: Color = C.text, size: Dp = 24.dp, stroke: Float = 2f, fill: Boolean = false) {
    val p = remember(path) { PathParser().parsePathString(path).toPath() }
    Box(Modifier.size(size).drawBehind {
        scale(this.size.width / 24f, Offset.Zero) { if (fill) drawPath(p, color) else drawPath(p, color, style = Stroke(stroke)) }
    })
}

@Composable
fun IconBtn(path: String, label: String, enabled: Boolean = true, fill: Boolean = false, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).clip(RoundedCornerShape(24.dp)).clickable(enabled, label, Role.Button, onClick = onClick)
        .semantics { contentDescription = label },
    Alignment.Center,
) { Glyph(path, if (enabled) C.text else Color(0xFF59616C), fill = fill) }

@Composable
fun RedButton(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = Box(
    modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(6.dp)).background(if (enabled) C.red else C.raised)
        .clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    Alignment.Center,
) { T(label, 17, 600, if (enabled) Color.White else C.dim) }

@Composable
fun QuietButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
    modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
    Alignment.Center,
) { T(label, 15, 600) }

@Composable
fun Rule(color: Color = Color(0xFF272C33)) = Box(Modifier.fillMaxWidth().height(1.dp).background(color))

/** Name and detail on the left, a figure on the right. */
@Composable
fun ListRow(title: String, detail: String, figure: String, figureColor: Color = C.text, lead: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(role = Role.Button, onClick = onClick) else it }
        .heightIn(min = 64.dp).padding(horizontal = 20.dp, vertical = 8.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    lead?.invoke()
    Column(Modifier.weight(1f)) {
        T(title, 16, 500, lines = 1)
        T(detail, 14, color = C.dim, lines = 1)
    }
    N(figure, 24, figureColor)
}

@Composable
fun Key(color: Color, label: String, thick: Dp = 3.dp) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.width(20.dp).height(thick).background(color))
    Spacer(Modifier.width(8.dp))
    T(label, 13, color = C.soft)
}

// ---- loading ---------------------------------------------------------------

class Load<T>(val reply: Reply<T>?, val error: String?, val busy: Boolean, val retry: () -> Unit)

/** Loads again whenever [key] changes or retry is called, keeping what's on screen meanwhile. */
@Composable
fun <T> load(key: Any, block: suspend (fresh: Boolean) -> Reply<T>): Load<T> {
    var n by remember(key) { mutableIntStateOf(0) }
    var reply by remember(key) { mutableStateOf<Reply<T>?>(null) }
    var error by remember(key) { mutableStateOf<String?>(null) }
    var busy by remember(key) { mutableStateOf(true) }
    LaunchedEffect(key, n) {
        busy = true
        try {
            reply = block(n > 0)
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            error = e.message
        } catch (e: Exception) {
            error = "Your PC sent something this app can't read. Check that both are up to date."
        }
        busy = false
    }
    return Load(reply, error, busy) { n++ }
}

@Composable
fun <T> Loaded(l: Load<T>, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    val r = l.reply
    if (r != null) return content(r.value)
    Box(modifier.fillMaxSize().padding(32.dp), Alignment.Center) {
        if (l.busy) CircularProgressIndicator(color = C.red)
        else Column(horizontalAlignment = Alignment.CenterHorizontally) {
            T(l.error ?: "", 16, color = C.soft)
            Spacer(Modifier.height(16.dp))
            RedButton("Try again", Modifier.width(200.dp), onClick = l.retry)
        }
    }
}

/** Shown when the figures are a saved copy because the PC is off or away. */
@Composable
fun SavedNote(l: Load<*>) {
    val at = l.reply?.savedAt ?: return
    Row(
        Modifier.fillMaxWidth().background(C.raised).padding(start = 20.dp, end = 4.dp),
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        T("PC not reachable. Saved ${dayTime(at)}", 13, color = C.soft, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
        QuietButton("Try again", onClick = l.retry)
    }
}

@Composable
fun Message(title: String, text: String, modifier: Modifier = Modifier) = Column(modifier.fillMaxWidth().padding(20.dp)) {
    T(title, 17, 600)
    Spacer(Modifier.height(4.dp))
    T(text, 15, color = C.soft)
}
