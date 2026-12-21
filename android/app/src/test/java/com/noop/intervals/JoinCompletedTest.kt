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

    /** The real calendar shape: string ids ("f_…") and the date on the day around the items. */
    @Test
    fun calendarDayShapeIsRead() {
        val flight = """{"weeks":[{"days":[{"date":"2026-12-19","isPast":true,"items":[]},""" +
            """{"date":"2026-12-20","dayOfMonth":20,"isPast":true,"items":[{"id":"f_15555719","sportType":"cycling",""" +
            """"title":"Tempo","workoutType":null,"activityType":"completedPlanned","durationInSeconds":3600,""" +
            """"plannedRpe":null,"actualRpe":6,"load":55,"detailId":"f_15555719","workoutScore":"${'$'}undefined"}]},""" +
            """{"date":"2026-12-21","items":[{"id":"p_1","activityType":"workout","title":"Next"}]}]}]}"""
        val done = JoinCompleted.completed(flight)
        org.junit.Assert.assertEquals(1, done.size)
        val d = done[0]
        org.junit.Assert.assertEquals(15555719L, d.id)
        org.junit.Assert.assertEquals("2026-12-20", d.date)
        org.junit.Assert.assertEquals(3600, d.durationS)
        org.junit.Assert.assertEquals(55.0, d.load!!, 0.0)
        org.junit.Assert.assertEquals(6, d.rpe)
        org.junit.Assert.assertTrue(d.planned)
    }

    /** The saved page itself, when present locally (never committed). */
    @Test
    fun savedCalendarFlightIfPresent() {
        val f = java.io.File(System.getProperty("joinFlight") ?: return)
        val done = JoinCompleted.completed(f.readText())
        println("saved flight: " + done.joinToString { "${it.date} ${it.id} ${it.durationS}s load=${it.load} rpe=${it.rpe}" } + " · " + JoinCompleted.lastDiag)
    }

    @Test
    fun startTimeIsReadFromTheActivityPage() {
        val html = """<div><span>16:29</span><span>Sunday, December 20</span></div>"""
        org.junit.Assert.assertEquals("2026-12-20T16:29:00" to "page", JoinCompleted.startFromActivityPage(html, "2026-12-20"))
        val data = """{"activity":{"startDateLocal":"2026-12-20T16:29:05","durationInSeconds":3600}}"""
        org.junit.Assert.assertEquals("2026-12-20T16:29:05" to "data", JoinCompleted.startFromActivityPage(data, "2026-12-20"))
        org.junit.Assert.assertNull(JoinCompleted.startFromActivityPage("<div>nothing</div>", "2026-12-20"))
    }

    @Test
    fun savedActivityPageIfPresent() {
        val f = java.io.File(System.getProperty("joinActivity") ?: return)
        println("saved activity page start: " + JoinCompleted.startFromActivityPage(f.readText(), "2026-12-20"))
    }
}
