package com.noop.intervals

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class JoinTcxTest {
    private val brussels = ZoneId.of("Europe/Brussels")
    private fun point(t: String, hr: Int, w: Int) =
        "<Trackpoint><Time>$t</Time><Cadence>80</Cadence><HeartRateBpm><Value>$hr</Value></HeartRateBpm>" +
            "<Extensions><ns3:TPX><ns3:Watts>$w</ns3:Watts></ns3:TPX></Extensions></Trackpoint>"
    private val tcx = """<?xml version='1.0'?><TrainingCenterDatabase><Activities><Activity Sport="Biking">""" +
        "<Id>2026-12-20T15:29:41Z</Id><Lap><TotalTimeSeconds>900</TotalTimeSeconds><Track>" +
        "<Trackpoint><Time>2026-12-20T15:29:41Z</Time></Trackpoint>" + point("2026-12-20T15:29:42Z", 97, 69) +
        "</Track></Lap><Lap><TotalTimeSeconds>1200</TotalTimeSeconds><Track>" + point("2026-12-20T15:44:42Z", 150, 230) +
        "</Track></Lap></Activity></Activities></TrainingCenterDatabase>"

    @Test
    fun linkIsFoundInSharedText() {
        assertEquals("https://app.join.cc/files/tcx/join-workout-player-GGPWWMHSHRRHQZPXTNNN.tcx",
            JoinTcx.link("Download File https://app.join.cc/files/tcx/join-workout-player-GGPWWMHSHRRHQZPXTNNN.tcx (7 days)"))
        assertNull(JoinTcx.link("https://plan.join.cc/calendar"))
        assertNull(JoinTcx.link(null))
    }

    @Test
    fun infoReadsStartLengthAndChannels() {
        val i = JoinTcx.info(tcx)!!
        assertEquals("2026-12-20T15:29:41Z", i.startUtc.toString())
        assertEquals(2100, i.seconds)
        assertEquals(3, i.points); assertEquals(2, i.hr); assertEquals(2, i.watts)
        assertEquals("Biking", i.sport)
        assertEquals("2026-12-20T16:29:41", JoinTcx.localStart(i, brussels).toString())
        assertEquals("join-tcx:${i.startUtc.epochSecond}", JoinTcx.externalId(i))
        assertNull(JoinTcx.info("<html>not a workout</html>"))
    }

    @Test
    fun summariesAreReplacedButRealRidesAreLeftAlone() {
        val i = JoinTcx.info(tcx)!!
        val summary = JSONObject().put("id", "i1").put("name", "Hills").put("external_id", "join-done:15555719").put("start_date_local", "2026-12-20T16:29:00")
        val withSummary = JSONArray().put(summary)
        assertFalse(JoinTcx.alreadyThere(withSummary, i, brussels))
        assertEquals(listOf("i1"), JoinTcx.summariesOn(withSummary, "2026-12-20").map { it.getString("id") })
        assertEquals("Hills", JoinTcx.name("2026-12-20", null, JoinTcx.summariesOn(withSummary, "2026-12-20")))
        val synced = JSONArray().put(JSONObject().put("id", "i2").put("start_date_local", "2026-12-20T16:30:30"))
        assertTrue(JoinTcx.alreadyThere(synced, i, brussels))
        val later = JSONArray().put(JSONObject().put("id", "i3").put("start_date_local", "2026-12-20T18:30:00"))
        assertFalse(JoinTcx.alreadyThere(later, i, brussels))
        val ours = JSONArray().put(JSONObject().put("external_id", JoinTcx.externalId(i)).put("start_date_local", "2026-12-20T16:29:41"))
        assertTrue(JoinTcx.alreadyThere(ours, i, brussels))
        assertEquals("JOIN workout", JoinTcx.name("2026-12-20", null, emptyList()))
    }

    /** The real export, when present locally (never committed). */
    @Test
    fun savedExportIfPresent() {
        val f = java.io.File(System.getProperty("joinTcx") ?: return)
        val i = JoinTcx.info(f.readText())!!
        println("saved TCX: start ${JoinTcx.localStart(i, brussels)} ${i.seconds}s points=${i.points} hr=${i.hr} watts=${i.watts} sport=${i.sport}")
    }
}
