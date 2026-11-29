package com.noop.intervals

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins the JOIN plan → intervals.icu mapping on synthetic pages shaped like plan.join.cc's. */
class JoinMappingTest {

    private val flightPayload = """0:{"x":1}
5:["${'$'}","div",null,{"weeks":[],"plannedWorkouts":{"1925":{"date":"2026-11-30","dayOfWeek":"MONDAY","workoutName":"5x 5 min endurance","sportType":"cycling","workoutDurationInSeconds":3600,"activityType":"workout","workoutId":1925,"trainingLoad":49,"workoutCategory":"Endurance","rpe":3},"6001":{"date":"2026-11-26","workoutName":"20 min FTP test","sportType":"cycling","workoutDurationInSeconds":3030,"workoutId":6001,"trainingLoad":71,"workoutCategory":"DIY tests","rpe":9}},"loadError":false}]
"""

    private fun page(): String {
        val pushed = org.json.JSONArray().put(1).put(flightPayload).toString()
        return "<html><body><script>self.__next_f.push([0])</script><script>self.__next_f.push($pushed)</script></body></html>"
    }

    private val detail = JSONObject("""{"workoutId":1925,"description":"Keep the cadence around 90 rpm.","blocks":[
        {"numRepeats":1,"intervals":[{"durationInSeconds":600,"power":{"relative":{"unit":"%","target":55,"low":50,"high":60}}}]},
        {"numRepeats":5,"intervals":[
            {"durationInSeconds":300,"power":{"relative":{"unit":"%","target":75,"low":70,"high":80}}},
            {"durationInSeconds":300,"heartRate":{"relative":{"unit":"%","target":70,"low":65,"high":75}}}]}]}""")

    @Test
    fun plannedWorkoutsAreReadFromTheFlightData() {
        val p = JoinMapping.planned(JoinMapping.flight(page()))
        assertEquals(listOf(6001L, 1925L), p.map { it.workoutId })
        val w = p.last()
        assertEquals("2026-11-30", w.date)
        assertEquals("5x 5 min endurance", w.name)
        assertEquals(3600, w.durationS)
        assertEquals(49.0, w.load!!, 0.0)
        assertEquals("Endurance", w.category)
    }

    @Test
    fun aPageWithoutAPlanGivesNothing() {
        assertTrue(JoinMapping.planned(JoinMapping.flight("<html></html>")).isEmpty())
    }

    @Test
    fun blocksBecomeStepsWithRepeatsAndFtpRanges() {
        val doc = JoinMapping.workoutDoc(detail)!!
        assertEquals(600L + 5 * 600L, doc.getLong("duration"))
        val steps = doc.getJSONArray("steps")
        val warm = steps.getJSONObject(0)
        assertEquals(600L, warm.getLong("duration"))
        assertEquals("%ftp", warm.getJSONObject("power").getString("units"))
        assertEquals(50L, warm.getJSONObject("power").getLong("value"))
        assertEquals(60L, warm.getJSONObject("power").getLong("max_value"))
        val rep = steps.getJSONObject(1)
        assertEquals(5, rep.getInt("reps"))
        assertEquals("%lthr", rep.getJSONArray("steps").getJSONObject(1).getJSONObject("hr").getString("units"))
        assertNull(JoinMapping.workoutDoc(JSONObject("{}")))
    }

    @Test
    fun payloadCarriesIdsHashAndWorkout() {
        val p = JoinMapping.planned(JoinMapping.flight(page())).last()
        val body = JoinMapping.payload(p, detail)
        assertEquals("WORKOUT", body.getString("category"))
        assertEquals("Ride", body.getString("type"))
        assertEquals("2026-11-30T00:00:00", body.getString("start_date_local"))
        assertEquals("join:1925:2026-11-30", body.getString("external_id"))
        assertEquals(3600, body.getInt("moving_time"))
        assertTrue(body.has("workout_doc"))
        assertTrue(body.getString("description").startsWith("Keep the cadence"))
        val h = JoinMapping.hashOf(body.getString("description"))
        assertEquals(12, h!!.length)
        assertNotEquals(h, JoinMapping.hashOf(JoinMapping.payload(p.copy(name = "Changed"), detail).getString("description")))
        assertTrue(JoinMapping.isOurs("join:1:2026-01-01"))
        assertTrue(!JoinMapping.isOurs("tp:1"))
    }

    @Test
    fun workoutLinkIsJoinsBase64Id() {
        assertEquals("https://app.join.cc/links/workouts/MTAwNw==", JoinMapping.workoutLink(1007))
        assertEquals(1007L, JoinMapping.workoutIdOf("join:1007:2026-11-29"))
        assertNull(JoinMapping.workoutIdOf("tp:5"))
    }
}
