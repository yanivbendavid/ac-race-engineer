package app.acraceengineer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.InetAddress
import kotlinx.coroutines.runBlocking

/**
 * Drives the whole app against the helper's demo server:
 *   python3 ../pc-helper/tests/demo_server.py --code 123456
 *   ./gradlew test -Dacre.server=127.0.0.1:9680 -Dacre.shots=/tmp/shots
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
class AppTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val server: String? = System.getProperty("acre.server")

    @Before fun needsServer() = assumeTrue("start the demo server first", server != null)

    private fun wait(text: String) = ui.waitUntil(20000) { ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun tap(text: String) = ui.onNode(hasText(text) and hasClickAction()).performClick()
    private fun shot(name: String) {
        ui.waitForIdle()
        val dir = File(System.getProperty("acre.shots") ?: return).apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { out ->
            val view = ui.activity.window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    /** Waits until the picture, or the lack of one, is known. */
    private fun photo(car: String) = ui.waitUntil(20000) { car in ui.activity.app.photos }

    private fun staysOn(v: android.view.View = ui.activity.window.decorView): Boolean =
        v.keepScreenOn || v is android.view.ViewGroup && (0 until v.childCount).any { staysOn(v.getChildAt(it)) }

    private fun pair(server: String? = this.server) {
        tap("Enter PC address instead")
        ui.onNodeWithContentDescription("PC address").performTextInput(server!!)
        tap("Next")
        wait("Enter the pairing code")
        ui.onNodeWithContentDescription("Pairing code").performTextInput("123456")
        shot("1-code")
        tap("Pair")
        wait("Review best lap")
    }

    @Test fun everyScreen() {
        shot("1-connect")
        pair()
        wait("Your habits at")
        wait("Fuel a lap")
        photo("test_car")
        shot("2-home")
        ui.onNodeWithText("Your best corners added up").performScrollTo()
        shot("2-home-habits")
        tap("Review best lap")
        wait("Ideal time estimated")
        shot("3-map")
        ui.onNodeWithText("The car on this lap").assertExists()
        ui.onNodeWithText("Fuel used").performScrollTo()
        shot("3-map-car")
        val worst = ui.activity.app.let { a -> runBlocking { a.analysis((a.stack.last() as Screen.LapMap).lapId, null, false) }.value }
        val corner = worst.corners[worst.ranked[0]]
        ui.onAllNodes(hasText(corner.fix) and hasClickAction()).onFirst().performScrollTo().performClick()
        wait("Speed, km/h")
        shot("4-coach")
        ui.onNodeWithText("Set as next session goal").performScrollTo().performClick()
        wait("Goal set")
        ui.onNodeWithContentDescription("Smaller loss").performClick()
        wait("2nd biggest loss")
        ui.onNodeWithContentDescription("Back").performClick()
        wait("Ideal time estimated")

        ui.onNodeWithContentDescription("Telemetry").performClick()
        wait("Brake")
        RuntimeEnvironment.setQualifiers("w915dp-h412dp-land-xhdpi")
        ui.activityRule.scenario.onActivity { it.onConfigurationChanged(it.resources.configuration) }
        shot("6-telemetry")
        ui.onNodeWithContentDescription("Speed over the lap").performTouchInput { swipeRight(startX = width * .2f, endX = width * .999f) }
        shot("6-telemetry-end")
        RuntimeEnvironment.setQualifiers("w412dp-h915dp-port-xhdpi")
        ui.activityRule.scenario.onActivity { it.onConfigurationChanged(it.resources.configuration) }
        shot("6-telemetry-portrait")
        ui.onNodeWithContentDescription("Back").performClick()

        ui.onNodeWithContentDescription("Compare with").performClick()
        tap("Compare with my best lap")
        wait("Compared with your best recorded lap")
        ui.onNodeWithContentDescription("Compare with").performClick()
        tap("Compare with another lap")
        wait("slower")
        shot("10-pick-lap")
        ui.onAllNodes(hasText("slower", substring = true) and hasClickAction()).onFirst().performClick()
        wait("Compared with your lap from")
        shot("10-other-lap")
        ui.activityRule.scenario.onActivity { it.app.back() }
        wait("Next goal: ${corner.name}")
        wait("Drive a clean lap to see your progress")
        shot("2-home-goal")
        ui.onNode(hasText("Live screen") and hasClickAction()).performScrollTo().performClick()
        wait("Seconds to your best lap")
        wait("Goal: ${corner.name}")
        assertEquals(true, staysOn())
        shot("9-live")
        RuntimeEnvironment.setQualifiers("w915dp-h412dp-land-xhdpi")
        ui.activityRule.scenario.onActivity { it.onConfigurationChanged(it.resources.configuration) }
        shot("9-live-wide")
        RuntimeEnvironment.setQualifiers("w412dp-h915dp-port-xhdpi")
        ui.activityRule.scenario.onActivity { it.onConfigurationChanged(it.resources.configuration) }
        ui.onNodeWithContentDescription("Back").performClick()
        wait("Next goal")
        assertEquals(false, staysOn())

        ui.onNode(hasText("Corner progress") and hasClickAction()).performScrollTo().performClick()
        wait("Most improved")
        shot("12-progress")
        ui.onAllNodes(hasText("No real change") and hasClickAction()).onFirst().performScrollTo().performClick()
        shot("12-progress-other")
        tap("See this corner on your newest lap")
        wait("Speed, km/h")
        ui.activityRule.scenario.onActivity { it.app.back(); it.app.back() }

        tap("Laps")
        wait("All within")
        wait("Ferrari 488 GT3")
        wait("doesn't count")
        shot("7-laps")
        tap("Stats")
        wait("Most driven cars")
        shot("5-stats")
        ui.onNode(hasText("Ferrari 488 GT3") and hasText("Monza") and hasClickAction()).performClick()
        wait("Latest session")
        photo("porsche")
        shot("11-pick-combo")
        ui.onNode(hasText("Porsche", substring = true) and hasClickAction()).performClick()
        wait("Porsche")
        shot("11-stats-other")
        tap("Laps")
        wait("Porsche 911 GT3 Cup")
        shot("11-laps-other")
        tap("Home")
        wait("Porsche")
        ui.onNodeWithText("Your habits at Monza").performScrollTo()
        shot("11-home-other")
        tap("PC")
        wait("Helper version")
        shot("8-pc")
        tap("Disconnect this PC")
        tap("Disconnect")
        wait("Connect your gaming PC")
        assertNull(ui.activity.app.pc)
    }

    /** With -Dacre.old=127.0.0.1:port, where the demo server of helper 0.4.0 runs. */
    @Test fun olderHelperStillWorks() {
        val old = System.getProperty("acre.old")
        assumeTrue("start the older demo server first", old != null)
        pair(old)
        wait("Update the helper on your PC")
        photo("test_car")
        shot("13-old-home")
        ui.onNode(hasText("Corner progress") and hasClickAction()).performScrollTo().performClick()
        wait("version $HELPER or newer")
        ui.onNodeWithContentDescription("Back").performClick()
        wait("Live screen")
        ui.onNode(hasText("Live screen") and hasClickAction()).performScrollTo().performClick()
        wait("Seconds to your best lap")
        ui.onNodeWithContentDescription("Back").performClick()
        wait("Review best lap")
        tap("Review best lap")
        wait("Ideal time estimated")
        ui.onNodeWithContentDescription("Back").performClick()
        tap("Laps")
        wait("All within")
        shot("13-old-laps")
        tap("PC")
        wait("It is version 0.4.0")
        shot("13-old-pc")
        ui.activityRule.scenario.onActivity { it.app.disconnect() }
    }

    @Test fun wrongCodeIsExplained() {
        tap("Enter PC address instead")
        ui.onNodeWithContentDescription("PC address").performTextInput("8.8.8.8")
        tap("Next")
        wait("isn't on your home network")
        tap("Back")
        tap("Enter PC address instead")
        ui.onNodeWithContentDescription("PC address").performTextInput(server!!)
        ui.waitForIdle()
    }

    @Test fun savedCopyWhenThePcIsOff() {
        pair()
        val app = ui.activity.app
        val pc = app.pc!!
        val gone = PcClient(File(ui.activity.filesDir, "saved"))
        runBlocking {
            val r = gone.get(pc.copy(port = 1), "x", "home", ::parseHome)
            assertEquals(true, r.savedAt != null)
            assertEquals(4, r.value.last!!.laps)
        }
        app.disconnect()
        assertEquals(false, File(ui.activity.filesDir, "saved").exists())
    }

    @Test fun findsThePc() {
        val found = ArrayList<Pc>()
        val client = ui.activity.app.client
        // Broadcast doesn't reach the demo server everywhere, so ask it directly as well.
        val job = java.util.concurrent.CompletableFuture<Unit>()
        Thread {
            try {
                runBlocking { findPcs(extra = listOf(InetAddress.getByName("127.0.0.1"))) { found += it } }
                val scanned = ArrayList<Pc>()
                val hosts = listOf("127.0.0.2", "127.0.0.1").map(InetAddress::getByName)
                runBlocking { client.scanForPcs(server!!.substringAfter(":").toInt(), hosts) { scanned += it } }
                assertEquals(true, scanned.any { it.host == "127.0.0.1" })
                job.complete(Unit)
            } catch (e: Throwable) { job.completeExceptionally(e) }
        }.start()
        val until = System.nanoTime() + 10_000_000_000
        while (!job.isDone && System.nanoTime() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        job.getNow(null)
        assertEquals(true, found.any { it.port == server!!.substringAfter(":").toInt() })
    }
}
