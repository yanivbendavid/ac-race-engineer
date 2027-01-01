package app.acraceengineer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.io.IOException

private enum class Step { Find, Address, Code }

/** The garage photo with a panel over its lower part. */
@Composable
private fun Garage(panel: @Composable ColumnScope.() -> Unit) = Box(Modifier.fillMaxSize().background(C.bg)) {
    Image(painterResource(R.drawable.garage), null, Modifier.fillMaxWidth().height(448.dp), contentScale = ContentScale.Crop)
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState(), reverseScrolling = true), Arrangement.Bottom) {
        Spacer(Modifier.height(220.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(C.surface)
                .heightIn(min = 460.dp).padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 12.dp),
            content = panel,
        )
    }
}

@Composable
fun ConnectScreen(app: AppModel) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(Step.Find) }
    val found = remember { mutableStateListOf<Pc>() }
    var chosen by remember { mutableStateOf<Pc?>(null) }
    var searches by remember { mutableIntStateOf(0) }
    var searching by remember { mutableStateOf(true) }
    var address by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(searches) {
        searching = true
        found.clear()
        val add = { pc: Pc -> if (found.none { it.host == pc.host && it.port == pc.port }) { found += pc; if (chosen == null) chosen = pc } }
        try {
            findPcs { add(it) }
        } catch (_: IOException) {
        }
        if (found.isEmpty()) try { app.client.scanForPcs { add(it) } } catch (_: IOException) {}
        searching = false
    }
    fun attempt(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { block() } catch (e: PcError) { error = e.message } catch (e: AddressError) { error = e.message } catch (_: IOException) {
                error = "No answer from that address. Check that the helper is running, then run allow-phone.bat in its folder on your PC."
            } finally { busy = false }
        }
    }
    val tryAddress = {
        val a = parseAddress(address)
        if (a == null) error = "Enter an address like 192.168.1.24."
        else attempt { chosen = app.client.hello(Pc("Gaming PC", a.first, a.second)); step = Step.Code }
    }
    val tryCode = { attempt { try { app.pair(chosen!!, code) } catch (e: PcError) { code = ""; throw e } } }
    BackHandler(step != Step.Find) { step = Step.Find; error = null; code = "" }

    Garage {
        when (step) {
            Step.Find -> {
                T("Connect your gaming PC", 26, 600)
                T(
                    app.notice ?: if (found.isNotEmpty()) "Found on your Wi-Fi with the PC helper running."
                    else if (searching) "Looking on your Wi-Fi…"
                    else "No PC found. Check these, then search again.",
                    15, color = C.soft, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
                )
                for (pc in found) PcCard(pc, pc == chosen) { chosen = pc }
                if (found.isEmpty() && searching) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(24.dp), C.red)
                if (found.isEmpty() && !searching) for (tip in listOf(
                    "The helper is running on your PC. Look for its red icon by the clock.",
                    "This phone is on your home Wi-Fi, not a guest network, with any VPN turned off.",
                    "Windows lets the phone in. Run allow-phone.bat in the helper's folder on your PC.",
                )) Row(Modifier.padding(bottom = 10.dp), Arrangement.spacedBy(10.dp)) {
                    T("•", 15, color = C.soft)
                    T(tip, 15)
                }
                Spacer(Modifier.weight(1f).heightIn(min = 24.dp))
                if (found.isNotEmpty()) RedButton("Connect", enabled = chosen in found) { step = Step.Code }
                else RedButton("Search again", enabled = !searching) { searches++ }
                QuietButton("Enter PC address instead", Modifier.fillMaxWidth()) { step = Step.Address }
            }
            Step.Address -> {
                T("Enter your PC's address", 26, 600)
                T(
                    "Click the helper's red icon by the clock on your PC to see it.",
                    15, color = C.soft, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
                )
                Field(address, { address = it; error = null }, "PC address", "192.168.1.24", KeyboardType.Uri, tryAddress)
                Problem(error)
                Spacer(Modifier.weight(1f).heightIn(min = 24.dp))
                RedButton(if (busy) "Checking…" else "Next", enabled = !busy && address.isNotBlank(), onClick = tryAddress)
                QuietButton("Back", Modifier.fillMaxWidth()) { step = Step.Find; error = null }
            }
            Step.Code -> {
                T("Enter the pairing code", 26, 600)
                T(
                    "On ${chosen?.name}, click the helper's red icon by the clock.", 15, color = C.soft,
                    modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
                )
                Field(code, { code = it.filter(Char::isDigit).take(6); error = null }, "Pairing code", "000000", KeyboardType.NumberPassword) {
                    if (code.length == 6) tryCode()
                }
                Problem(error)
                Spacer(Modifier.weight(1f).heightIn(min = 24.dp))
                RedButton(if (busy) "Pairing…" else "Pair", enabled = !busy && code.length == 6, onClick = tryCode)
                QuietButton("Back", Modifier.fillMaxWidth()) { step = Step.Find; error = null; code = "" }
            }
        }
        Spacer(Modifier.navigationBarsPadding())
    }
}

@Composable
private fun Problem(text: String?) {
    if (text != null) T(text, 14, color = C.loss, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun PcCard(pc: Pc, chosen: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(6.dp)).background(C.raised)
        .clickable(role = Role.RadioButton, onClick = onClick).heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    Glyph(Icon.pc, size = 28.dp, stroke = 1.8f)
    Column(Modifier.weight(1f)) {
        T(pc.name, 17, 600, lines = 1)
        T(pc.address, 14, color = C.soft)
    }
    if (chosen) Glyph(Icon.check, C.throttle, stroke = 2.5f)
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: String, hint: String, type: KeyboardType, onDone: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        value, onChange, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label },
        textStyle = TextStyle(C.text, 28.sp, FontWeight.SemiBold, fontFamily = Condensed, letterSpacing = 1.sp),
        singleLine = true, cursorBrush = SolidColor(C.red),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = type, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
    ) { inner ->
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(C.raised).border(1.dp, Color8A, RoundedCornerShape(6.dp))
                .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            Alignment.CenterStart,
        ) {
            if (value.isEmpty()) N(hint, 28, Color8A)
            inner()
        }
    }
}

private val Color8A = androidx.compose.ui.graphics.Color(0xFF8A929D)

@Composable
fun PcScreen(app: AppModel) {
    val pc = app.pc ?: return
    val status = load("status") { app.get("status", ::parseStatus) }
    var asking by remember { mutableStateOf(false) }
    val s = status.reply?.value
    val offline = status.error != null || status.reply?.savedAt != null
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(horizontal = 20.dp)) {
        Box(Modifier.heightIn(min = 64.dp), Alignment.CenterStart) { T("PC", 26, 600) }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(C.surface).padding(16.dp),
            Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
        ) {
            Glyph(Icon.pc, size = 32.dp, stroke = 1.8f)
            Column(Modifier.weight(1f)) {
                T(pc.name, 17, 600, lines = 1)
                T(
                    if (offline) "Not reachable at ${pc.address}" else if (s == null) "Checking ${pc.address}…" else "Connected at ${pc.address}",
                    14, color = if (offline) C.loss else C.soft,
                )
            }
            if (s != null && !offline) Glyph(Icon.check, C.throttle, stroke = 2.5f)
        }
        if (s != null) {
            if (older(s.version, HELPER)) Column(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(6.dp)).background(C.raised).padding(16.dp)) {
                T("Update the helper on your PC", 17, 600)
                T("It is version ${s.version}. Version $HELPER adds car photos, fuel, tyres and corner progress. Quit it, then unzip the new one over its folder.", 14, color = C.soft)
            }
            Spacer(Modifier.height(12.dp))
            Fact("Game", if (offline) "PC not reachable" else if (s.driving) "Driving now" else "Starts when you drive")
            Rule()
            Fact("Recorded laps", count(s.recordedLaps))
            Rule()
            Fact("Content Manager sessions", if (s.managerFound) count(s.sessions) else "Not found")
            Rule()
            Fact("Tracks with an ideal line", if (s.gameFound) count(s.tracksWithLine) else "Game not found")
            Rule()
            Fact("Helper version", s.version)
            if (!s.managerFound || !s.gameFound)
                T("README.txt in the helper's folder shows how to set the missing folder.", 14, color = C.soft, modifier = Modifier.padding(top = 8.dp))
        }
        Spacer(Modifier.height(24.dp))
        RedButton(if (status.busy) "Checking…" else "Check again", enabled = !status.busy, onClick = status.retry)
        QuietButton("Disconnect this PC", Modifier.fillMaxWidth()) { asking = true }
        Spacer(Modifier.height(16.dp))
    }
    if (asking) AlertDialog(
        { asking = false },
        confirmButton = { QuietButton("Disconnect") { app.disconnect() } },
        dismissButton = { QuietButton("Cancel") { asking = false } },
        title = { T("Disconnect ${pc.name}?", 20, 600) },
        text = { T("You'll need a new code to pair again. Your laps stay on the PC.", 15, color = C.soft) },
        containerColor = C.raised, shape = RoundedCornerShape(12.dp),
    )
}

@Composable
private fun Fact(name: String, value: String) = Row(
    Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    T(name, 15, modifier = Modifier.weight(1f))
    if (value.first().isDigit()) N(value, 18) else T(value, 15, color = C.soft)
}
