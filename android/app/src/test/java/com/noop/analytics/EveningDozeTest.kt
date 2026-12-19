package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fork: the couch doze before bed is left out of the night unless confirmed. */
class EveningDozeTest {
    private val tz = 3600L
    private val day = 20_000L * 86_400L

    /** Unix seconds for local [h]:[m] on the test day (h ≥ 24 runs into the next day). */
    private fun at(h: Int, m: Int = 0): Long = day + h * 3600L + m * 60L - tz

    private fun seg(a: Long, b: Long, stage: String) = StageSegment(a, b, stage)

    private fun session(vararg segs: StageSegment) = DetectedSleep(
        start = segs.first().start, end = segs.last().end, efficiency = 0.9,
        stages = segs.toList(), restingHR = 50, avgHRV = 40.0,
    )

    /** 22:30 couch, 23:40–23:55 up to bed, then the night to 07:00. */
    private val couchNight = session(
        seg(at(22, 30), at(23, 40), "light"),
        seg(at(23, 40), at(23, 55), "wake"),
        seg(at(23, 55), at(27, 0), "light"),
        seg(at(27, 0), at(31, 0), "deep"),
    )

    @Test
    fun couchPartInsideOneSessionIsTrimmed() {
        val (kept, dozes) = EveningDoze.apply(listOf(couchNight), tz, at(31, 0), confirmed = emptySet())
        assertEquals(1, kept.size)
        assertEquals(at(23, 55), kept[0].start)
        assertEquals(at(31, 0), kept[0].end)
        assertTrue(kept[0].stages.all { it.start >= at(23, 55) })
        assertEquals(listOf(EveningDoze.Doze(at(22, 30), at(23, 55), at(23, 55))), dozes)
    }

    @Test
    fun confirmedDozeIsKept() {
        val (kept, dozes) = EveningDoze.apply(
            listOf(couchNight), tz, at(31, 0), confirmed = setOf(EveningDoze.key(at(22, 30))),
        )
        assertEquals(at(22, 30), kept.single().start)
        assertTrue(dozes.isEmpty())
    }

    @Test
    fun separateEveningSessionBeforeTheNightIsDropped() {
        val doze = session(seg(at(22, 0), at(23, 10), "light"))
        val night = session(seg(at(23, 50), at(31, 0), "light"))
        val (kept, dozes) = EveningDoze.apply(listOf(doze, night), tz, at(31, 0), confirmed = emptySet())
        assertEquals(listOf(night), kept)
        assertEquals(at(23, 50), dozes.single().nightStart)
    }

    @Test
    fun eveningSessionAtTheEndOfTheWindowIsDropped() {
        val doze = session(seg(at(22, 30), at(23, 20), "light"))
        val (kept, _) = EveningDoze.apply(listOf(doze), tz, at(23, 59), confirmed = emptySet())
        assertTrue(kept.isEmpty())
    }

    @Test
    fun earlyEveningNapWithTheEveningStillAheadIsKept() {
        val nap = session(seg(at(19, 30), at(20, 30), "light"))
        val (kept, _) = EveningDoze.apply(listOf(nap), tz, at(23, 59), confirmed = emptySet())
        assertEquals(listOf(nap), kept)
    }

    @Test
    fun aWakeAtTwoInTheMorningIsNeverTrimmed() {
        val night = session(
            seg(at(23, 30), at(25, 50), "light"),
            seg(at(25, 50), at(26, 40), "wake"),
            seg(at(26, 40), at(31, 0), "light"),
        )
        assertNull(EveningDoze.trimInside(night, tz))
    }

    @Test
    fun aShortWakeSoonAfterBedIsNotACouchDoze() {
        val night = session(
            seg(at(23, 0), at(23, 40), "light"),
            seg(at(23, 40), at(23, 44), "wake"),
            seg(at(23, 44), at(31, 0), "light"),
        )
        assertNull(EveningDoze.trimInside(night, tz))
    }

    @Test
    fun aNightThatStartsAfterHalfPastMidnightIsLeftAlone() {
        val night = session(
            seg(at(24, 40), at(25, 10), "light"),
            seg(at(25, 10), at(25, 25), "wake"),
            seg(at(25, 25), at(31, 0), "light"),
        )
        val (kept, dozes) = EveningDoze.apply(listOf(night), tz, at(31, 0), confirmed = emptySet())
        assertEquals(listOf(night), kept)
        assertTrue(dozes.isEmpty())
    }

    /** A sick day (asleep most of the day): the evening sleep before the night is real and stays. */
    @Test
    fun aSickDayKeepsItsEveningSleep() {
        val day = session(seg(at(10, 0), at(17, 0), "light"))
        val evening = session(seg(at(20, 0), at(21, 30), "light"))
        val night = session(seg(at(22, 30), at(31, 0), "light"))
        val (kept, dozes) = EveningDoze.apply(listOf(day, evening, night), tz, at(31, 0), confirmed = emptySet())
        assertEquals(listOf(day, evening, night), kept)
        assertTrue(dozes.isEmpty())
    }

    /** A night that runs on far past a normal one (ill in bed until noon) is not trimmed either. */
    @Test
    fun aVeryLongNightIsNotTrimmed() {
        val night = session(
            seg(at(21, 30), at(23, 0), "light"),
            seg(at(23, 0), at(23, 12), "wake"),
            seg(at(23, 12), at(36, 0), "light"),
        )
        assertNull(EveningDoze.trimInside(night, tz))
    }

    @Test
    fun holeInHypnogramCountsAsTheWalkUpstairs() {
        // The stager left 23:40–23:55 uncovered instead of staging it wake.
        val holed = session(
            seg(at(22, 30), at(23, 40), "light"),
            seg(at(23, 55), at(27, 0), "light"),
            seg(at(27, 0), at(31, 0), "deep"),
        )
        val lines = ArrayList<String>()
        val (kept, _) = EveningDoze.apply(listOf(holed), tz, at(31, 0), confirmed = emptySet(), trace = { lines += it })
        assertEquals(at(23, 55), kept.single().start)
        assertEquals(listOf("doze check 22:30-07:00 510m wake=[23:40+15m] -> trimmed to 23:55"), lines)
    }

    /** 11/12: last night until 08:47, then two couch dozes, then the night. Both dozes go. */
    @Test
    fun twoCouchDozesAfterANormalDayAreBothDropped() {
        val lastNight = session(seg(at(-1, 45), at(8, 47), "light"))
        val doze1 = session(seg(at(20, 35), at(21, 35), "light"))
        val doze2 = session(seg(at(22, 3), at(23, 15), "light"))
        val night = session(seg(at(23, 42), at(33, 33), "light"))
        val (kept, dozes) = EveningDoze.apply(listOf(lastNight, doze1, doze2, night), tz, at(34, 0), confirmed = emptySet())
        assertEquals(listOf(lastNight, night), kept)
        assertEquals(listOf(at(20, 35), at(22, 3)), dozes.map { it.start })
    }

    /** A past day's window ends at midnight: the night from 23:42 is cut to 18 min there, yet still counts. */
    @Test
    fun dozeBeforeANightCutByMidnightIsDropped() {
        val doze = session(seg(at(22, 3), at(23, 15), "light"))
        val cutNight = session(seg(at(23, 42), at(24, 0), "light"))
        val (kept, dozes) = EveningDoze.apply(listOf(doze, cutNight), tz, at(23, 59), confirmed = emptySet())
        assertEquals(listOf(cutNight), kept)
        assertEquals(listOf(at(22, 3)), dozes.map { it.start })
    }

    /** 11/12: a doze 20:35–21:35 with the night only at 23:37, just over two hours later. */
    @Test
    fun dozeTwoHoursBeforeTheNightIsDropped() {
        val doze = session(seg(at(20, 35), at(21, 35), "light"))
        val night = session(seg(at(23, 37), at(32, 20), "light"))
        val (kept, dozes) = EveningDoze.apply(listOf(doze, night), tz, at(33, 0), confirmed = emptySet())
        assertEquals(listOf(night), kept)
        assertEquals(1, dozes.size)
    }

    @Test
    fun staleStoredDozeRowIsRecognised() {
        val nights = listOf(at(23, 33) to at(31, 14))
        assertTrue(EveningDoze.isStaleDozeRow(at(20, 0), at(21, 0), tz, nights))
        assertTrue(!EveningDoze.isStaleDozeRow(at(14, 0), at(15, 0), tz, nights)) // afternoon nap
        assertTrue(!EveningDoze.isStaleDozeRow(at(20, 0), at(21, 0), tz, emptyList()))
    }

    /** The journal logged a migraine that day: the evening nap is real and stays. */
    @Test
    fun journalSickOrMigraineDayKeepsTheEveningNap() {
        val doze = session(seg(at(20, 35), at(21, 35), "light"))
        val night = session(seg(at(23, 37), at(32, 20), "light"))
        val evening = AnalyticsEngine.dayString(at(20, 35), tz)
        val (kept, dozes) = EveningDoze.apply(listOf(doze, night), tz, at(33, 0), confirmed = emptySet(), sick = setOf(evening))
        assertEquals(listOf(doze, night), kept)
        assertTrue(dozes.isEmpty())
        assertTrue(EveningDoze.isSickQuestion("Did you feel sick or ill?"))
        assertTrue(EveningDoze.isSickQuestion("Migraine"))
        assertTrue(!EveningDoze.isSickQuestion("Did you drink any alcohol?"))
    }
}
