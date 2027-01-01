package app.acraceengineer

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    val app: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(AndroidColor.TRANSPARENT), SystemBarStyle.dark(AndroidColor.TRANSPARENT))
        setContent { AppTheme { Box(Modifier.fillMaxSize().background(C.bg)) { Root(app) } } }
    }
}

@Composable
fun Root(app: AppModel) {
    if (app.pc == null) return ConnectScreen(app)
    val holder = rememberSaveableStateHolder()
    val top = app.stack.lastOrNull()
    BackHandler(app.stack.isNotEmpty() || app.tab != Tab.Home) { if (app.stack.isNotEmpty()) app.back() else app.tab = Tab.Home }
    val id = if (top != null) "${app.stack.size} $top" else app.tab.name
    holder.SaveableStateProvider(id) {
        key(id) {
            when (top) {
                null -> Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) {
                        when (app.tab) {
                            Tab.Home -> HomeScreen(app)
                            Tab.Laps -> LapsScreen(app)
                            Tab.Stats -> StatsScreen(app)
                            Tab.Pc -> PcScreen(app)
                        }
                    }
                    TabBar(app)
                }
                Screen.Live -> LiveScreen(app)
                is Screen.Session -> SessionScreen(app, top)
                is Screen.LapMap -> LapMapScreen(app, top)
                is Screen.Coach -> CoachScreen(app, top)
                is Screen.PickLap -> PickLapScreen(app, top)
                Screen.Progress -> ProgressScreen(app)
                Screen.PickCombo -> PickComboScreen(app)
                is Screen.Telemetry -> TelemetryScreen(app, top)
            }
        }
    }
}

@Composable
private fun TabBar(app: AppModel) = Row(
    Modifier.fillMaxWidth().background(C.surface).navigationBarsPadding().padding(start = 8.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
) {
    for ((tab, name, icon) in listOf(
        Triple(Tab.Home, "Home", Icon.home), Triple(Tab.Laps, "Laps", Icon.laps),
        Triple(Tab.Stats, "Stats", Icon.stats), Triple(Tab.Pc, "PC", Icon.pc),
    )) {
        val on = app.tab == tab
        Column(
            Modifier.weight(1f).selectable(on, remember { MutableInteractionSource() }, null, role = Role.Tab) { app.tab = tab },
            Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.width(64.dp).height(32.dp).clip(RoundedCornerShape(16.dp)).background(if (on) C.red else Color.Transparent),
                Alignment.Center,
            ) { Glyph(icon, if (on) Color.White else C.soft, stroke = if (tab == Tab.Stats) 2.5f else 1.8f, fill = on && tab == Tab.Home) }
            T(name, 13, if (on) 600 else 500, if (on) C.text else C.soft)
        }
    }
}
