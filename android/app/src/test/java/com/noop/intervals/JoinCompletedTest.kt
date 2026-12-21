package com.noop.intervals

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JoinCompletedTest {
    private val flight = """1:["${'$'}","div",null,{"items":[""" +
        """{"id":11,"date":"2026-12-18","activityType":"planned","title":"Sweet spot","durationInSeconds":3600},""" +
        """{"id":12,"detailId":512,"date":"2026-12-17","activityType":"completedPlanned","title":"VO2 builder",""" +
        """"sportType":"cycling","durationInSeconds":3720,"load":71.6,"actualRpe":7,"meta":{"x":[1,2,{"y":"}"}]}},""" +
        """{"id":13,"startTime":"${'$'}D2026-12-15T17:30:00.000Z","activityType":"completedUnplanned","title":"","sportType":"running","durationInSeconds":1800}""" +
        """]}]"""

    @Test
    fun findsCompletedItemsOnly() {
        val done = JoinCompleted.completed(flight)
        assertEquals(listOf(13L, 512L), done.map { it.id })
        val vo2 = done.single { it.id == 512L }
        assertEquals("2026-12-17", vo2.date)
        assertNull(vo2.startLocal)
        assertEquals("VO2 builder", vo2.name)
        assertEquals(3720, vo2.durationS)
        assertEquals(71.6, vo2.load!!, 1e-9)
        assertEquals(7, vo2.rpe)
        assertTrue(vo2.planned)
        val run = done.single { it.id == 13L }
        assertEquals("2026-12-15", run.date)
        assertTrue(run.startLocal!!.startsWith("2026-12-15T"))
        assertFalse(run.planned)
    }

    @Test
    fun payloadCarriesLoadAndExternalId() {
        val vo2 = JoinCompleted.completed(flight).single { it.id == 512L }
        val p = JoinCompleted.payload(vo2)
        assertEquals("2026-12-17T12:00:00", p.getString("start_date_local"))
        assertEquals("Ride", p.getString("type"))
        assertEquals(3720, p.getInt("moving_time"))
        assertEquals(72, p.getInt("icu_training_load"))
        assertEquals("join-done:512", p.getString("external_id"))
    }

    @Test
    fun aRideAlreadyInIntervalsThatDayIsLeftAlone() {
        val vo2 = JoinCompleted.completed(flight).single { it.id == 512L }
        val sameRide = JSONArray().put(JSONObject().put("start_date_local", "2026-12-17T18:02:00").put("moving_time", 3650))
        val otherDay = JSONArray().put(JSONObject().put("start_date_local", "2026-12-16T18:02:00").put("moving_time", 3650))
        val shortWalk = JSONArray().put(JSONObject().put("start_date_local", "2026-12-17T08:00:00").put("moving_time", 900))
        val ours = JSONArray().put(JSONObject().put("start_date_local", "2026-12-17T12:00:00").put("external_id", "join-done:512"))
        assertTrue(JoinCompleted.alreadyThere(vo2, sameRide))
        assertFalse(JoinCompleted.alreadyThere(vo2, otherDay))
        assertFalse(JoinCompleted.alreadyThere(vo2, shortWalk))
        assertTrue(JoinCompleted.alreadyThere(vo2, ours))
    }

    /** Fields one level down and under other names (activityId, activity.startDateTime) are still read. */
    @Test
    fun nestedAndRenamedFieldsAreRead() {
        val flight = """{"items":[{"activityType":"completedUnplanned","activity":{"activityId":991,""" +
            """"startDateTime":"${'$'}D2026-12-18T17:30:00.000Z","name":"Endurance","durationInSeconds":3600}}]}"""
        val done = JoinCompleted.completed(flight)
        org.junit.Assert.assertEquals(1, done.size)
        org.junit.Assert.assertEquals(991L, done[0].id)
        org.junit.Assert.assertEquals("2026-12-18", done[0].date)
        org.junit.Assert.assertEquals(3600, done[0].durationS)
        org.junit.Assert.assertTrue(JoinCompleted.lastDiag.startsWith("matches=1 noObject=0 unparsed=0"))
    }
}
