package app.acraceengineer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Uses Android's own JSON reader, so it needs Robolectric but no server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CoachingTest {
    @Test fun coachingAnswers() {
        val none = parseCoaching(JSONObject("""{"focus":null,"goal_result":null}"""))
        assertEquals(null, none.trackName)
        assertEquals(null, none.goalLaps)
        val some = parseCoaching(JSONObject("""{"focus":{"track_name":"Monza","car_name":"Ferrari 488 GT3","laps_used":5,"best_ms":109000,"best_corners_ms":108500,
            "note":null,"habits":[{"corner":"Ascari","corner_index":5,"laps":4,"of":5,"typical_loss_s":0.35,"fix_kind":"brake","fix":"Brake 42 m later","lap_id":4}]},
            "goal_result":{"laps":3,"gain_s":0.21}}"""))
        assertEquals(4, some.habits.single().laps)
        assertEquals(.21, some.goalGainS!!, 1e-9)
        assertEquals(null, some.note)
        assertFalse(parseLive(JSONObject("""{"driving":false}""")).driving)
        assertEquals(listOf("+0.30", "−0.30", "0.00"), listOf(.3, -.3, -.004).map(::shortGap))
    }
}
