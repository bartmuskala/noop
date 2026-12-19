package com.noop.analytics

import java.util.concurrent.ConcurrentHashMap

// MARK: - Evening doze on the couch (fork)
//
// Dozing off in front of the TV, then getting up to go to bed, reads to the stager as an early sleep
// onset: either one session that starts at the couch with a wake bout where the wearer walked upstairs
// (gaps under the merge threshold are folded in), or a short evening session of its own followed by the
// real night. For this wearer that is almost never real sleep they want counted, so by default the couch
// part is left out: the session starts after the wake bout, or the short evening session is dropped.
// The Sleep tab offers the trimmed part back ("I was asleep"), which is kept in [confirmed] and makes the
// next pass keep it. Night wakes after 01:30 (picking someone up at 2am) are never touched.

object EveningDoze {
    /** A couch doze left out of the night: [start, end) is the part not counted, [nightStart] where the night now starts. */
    data class Doze(val start: Long, val end: Long, val nightStart: Long?)

    private const val EVENING_FROM_SEC = 19 * 3600L      // a doze starts from 19:00 local …
    private const val EVENING_TO_SEC = 30 * 60L          // … up to 00:30 local
    private const val BOUT_END_LATEST_SEC = 90 * 60L     // the walk to bed ends by 01:30 local
    private const val MIN_WAKE_BOUT_S = 8 * 60L          // going upstairs: at least 8 min awake
    private const val MIN_DOZE_S = 15 * 60L              // the part before it held at least 15 min
    private const val MAX_DOZE_S = 150 * 60L             // … and at most 2.5 h
    private const val MIN_REST_S = 3 * 3600L             // the night after it is at least 3 h
    private const val MAX_GAP_TO_NIGHT_S = 4 * 3600L     // a separate doze ends within 4 h of the night
    private const val TAIL_S = 120 * 60L                 // … or within 2 h of the end of the data
    // A sick day is left alone: sleep already that day, or a night that runs on far past a normal one.
    private const val CUT_SLACK_S = 10 * 60L             // a session ending this close to the window end was cut
    private const val DAYTIME_FROM_SEC = 10 * 3600L      // daytime sleep from 10:00 that day …
    private const val SLEPT_BEFORE_MIN_S = 60 * 60L      // … adding up to an hour or more (a sick day)
    private const val LONG_NIGHT_S = 10 * 3600L          // a night of 10 h or more after the doze

    /** Doze start keys (unix minutes) the wearer confirmed as real sleep. Set from prefs at start. */
    @Volatile var confirmed: Set<Long> = emptySet()

    /** Dozes left out by the last passes, by their start minute, for the Sleep tab. */
    val recent: MutableMap<Long, Doze> = ConcurrentHashMap()

    fun key(start: Long): Long = start / 60

    /**
     * Whether a STORED row is a couch doze an earlier pass banked and this pass no longer produces: an
     * evening onset, 15 min to 2.5 h long, and a stored night of at least 3 h starting within 4 h after it.
     */
    fun isStaleDozeRow(start: Long, end: Long, tz: Long, nights: List<Pair<Long, Long>>): Boolean {
        if (key(start) in confirmed || end - start !in MIN_DOZE_S..MAX_DOZE_S) return false
        if (unwell(start, tz, sickDays)) return false
        if (!inEvening(SleepStageTotals.localSecOfDay(start, tz))) return false
        return nights.any { (a, b) -> b - a >= MIN_REST_S && a - end in 0..MAX_GAP_TO_NIGHT_S }
    }

    /** Part of the day-cache signature, so confirming a doze rescores the days it touches. */
    fun signature(): String = (confirmed.sorted().joinToString(",") + "|" + sickDays.sorted().joinToString(","))
        .hashCode().toString()

    /** Days (yyyy-MM-dd) the journal logged sick, ill or a migraine: an evening nap is real on those. */
    @Volatile var sickDays: Set<String> = emptySet()

    /** Whether a journal question, answered yes, means the wearer was unwell that day. */
    fun isSickQuestion(q: String): Boolean {
        val k = q.lowercase()
        return listOf("sick", " ill", "ill?", "migrain", "headache", "ziek", "hoofdpijn", "griep", "flu", "fever", "koorts")
            .any { k.contains(it) }
    }

    /** The evening an onset at [start] belongs to (after midnight → the day before), and the day after. */
    private fun unwell(start: Long, tz: Long, sick: Set<String>): Boolean {
        if (sick.isEmpty()) return false
        val sec = SleepStageTotals.localSecOfDay(start, tz)
        val eveningOf = start - (if (sec < 12 * 3600L) 86_400L else 0L)
        return AnalyticsEngine.dayString(eveningOf, tz) in sick || AnalyticsEngine.dayString(eveningOf + 86_400L, tz) in sick
    }

    private fun inEvening(secOfDay: Long) = secOfDay >= EVENING_FROM_SEC || secOfDay < EVENING_TO_SEC
    private fun beforeBoutDeadline(secOfDay: Long) = secOfDay >= EVENING_FROM_SEC || secOfDay <= BOUT_END_LATEST_SEC

    /**
     * The sessions with couch dozes left out, plus what was left out. [dataEnd] is the last timestamp the
     * window holds (a short evening session right before it may be followed by a night it cannot see).
     * [restage] recomputes a trimmed session's resting HR / HRV over its new bounds.
     */
    fun apply(
        sessions: List<DetectedSleep>,
        tzOffsetSeconds: Long,
        dataEnd: Long?,
        confirmed: Set<Long> = this.confirmed,
        sick: Set<String> = this.sickDays,
        restage: (DetectedSleep) -> DetectedSleep = { it },
        trace: ((String) -> Unit)? = null,
    ): Pair<List<DetectedSleep>, List<Doze>> {
        val sorted = sessions.sortedBy { it.start }
        val out = ArrayList<DetectedSleep>(); val dozes = ArrayList<Doze>()
        fun hm(ts: Long) = SleepStageTotals.localSecOfDay(ts, tzOffsetSeconds).let { "%02d:%02d".format(it / 3600, it / 60 % 60) }
        fun note(s: DetectedSleep, verdict: String) = trace?.invoke(
            "doze check ${hm(s.start)}-${hm(s.end)} ${(s.end - s.start) / 60}m wake=[" +
                wakeBouts(s).filter { it.second - it.first >= 120 }
                    .joinToString(" ") { "${hm(it.first)}+${(it.second - it.first) / 60}m" } + "] -> $verdict",
        )
        for ((i, s) in sorted.withIndex()) {
            val startSec = SleepStageTotals.localSecOfDay(s.start, tzOffsetSeconds)
            if (!inEvening(startSec)) {
                if (startSec in 16 * 3600L until EVENING_FROM_SEC) note(s, "kept (onset before 19:00)")
                out += s; continue
            }
            when {
                key(s.start) in confirmed -> { note(s, "kept (confirmed)"); out += s; continue }
                s.hrOnly -> { note(s, "kept (hr-only)"); out += s; continue }
                unwell(s.start, tzOffsetSeconds, sick) -> { note(s, "kept (journal: sick or migraine)"); out += s; continue }
                sleptBefore(s, sorted, tzOffsetSeconds) -> { note(s, "kept (slept earlier that day)"); out += s; continue }
            }
            val len = s.end - s.start
            // A short evening session of its own, followed by the night (or by the end of what we can see).
            if (len in MIN_DOZE_S..MAX_DOZE_S) {
                val night = nightAfter(i, sorted, tzOffsetSeconds, dataEnd)
                val atTail = i == sorted.lastIndex && dataEnd != null && dataEnd - s.end in 0..TAIL_S
                if (night != null || atTail) { note(s, "dropped (doze before the night)"); dozes += Doze(s.start, s.end, night?.start); continue }
            }
            val trimmed = trimInside(s, tzOffsetSeconds)
            if (trimmed == null) { note(s, "kept (no couch wake bout)"); out += s; continue }
            note(s, "trimmed to ${hm(trimmed.start)}")
            dozes += Doze(s.start, trimmed.start, trimmed.start)
            out += restage(trimmed)
        }
        return out to dozes
    }

    /**
     * Contiguous wake in [s], in order: wake segments, and holes in the hypnogram (time inside the
     * session no segment covers, as when the stager bridges the walk upstairs), joined when they touch.
     */
    internal fun wakeBouts(s: DetectedSleep): List<Pair<Long, Long>> {
        val spans = ArrayList<Pair<Long, Long>>()
        var cursor = s.start
        for (seg in s.stages.sortedBy { it.start }) {
            if (seg.start - cursor >= 60) spans += cursor to seg.start            // a hole
            if (SleepStageVocabulary.isWake(seg.stage)) spans += seg.start to seg.end
            cursor = maxOf(cursor, seg.end)
        }
        if (s.stages.isNotEmpty() && s.end - cursor >= 60) spans += cursor to s.end
        val bouts = ArrayList<Pair<Long, Long>>()
        for ((a, b) in spans.sortedBy { it.first }) {
            val last = bouts.lastOrNull()
            if (last != null && a - last.second <= 60) bouts[bouts.size - 1] = last.first to maxOf(last.second, b)
            else bouts += a to b
        }
        return bouts
    }

    /** Whether other sleep adding up to an hour or more ended in the 12 h before [s] (a sick or nap day). */
    private fun sleptBefore(s: DetectedSleep, all: List<DetectedSleep>, tz: Long): Boolean {
        // Only sleep inside that day's daytime counts: the previous night ending at 08:00, or another
        // couch doze earlier in the evening, does not make the evening a sick day.
        val startSec = SleepStageTotals.localSecOfDay(s.start, tz)
        val midnight = s.start - startSec - (if (startSec < 12 * 3600L) 86_400L else 0L)
        val from = midnight + DAYTIME_FROM_SEC
        val to = midnight + EVENING_FROM_SEC
        return all.filter { it !== s }.sumOf { maxOf(0L, minOf(it.end, to, s.start) - maxOf(it.start, from)) } >=
            SLEPT_BEFORE_MIN_S
    }

    /** The first session after index [i] that is a real night, reached through evening dozes only. */
    private fun nightAfter(i: Int, sorted: List<DetectedSleep>, tz: Long, dataEnd: Long?): DetectedSleep? {
        var prevEnd = sorted[i].end
        for (j in i + 1 until sorted.size) {
            val n = sorted[j]
            if (n.start - prevEnd > MAX_GAP_TO_NIGHT_S) return null
            if (n.end - n.start in MIN_REST_S until LONG_NIGHT_S) return n
            // A past day's window stops at midnight, cutting the night that starts before it short.
            val cutByWindow = dataEnd != null && n.end >= dataEnd - CUT_SLACK_S
            if (cutByWindow && inEvening(SleepStageTotals.localSecOfDay(n.start, tz))) return n
            if (n.end - n.start > MAX_DOZE_S || !inEvening(SleepStageTotals.localSecOfDay(n.start, tz))) return null
            prevEnd = maxOf(prevEnd, n.end)
        }
        return null
    }

    /** The session from the end of its couch wake bout on, or null when it has none. */
    internal fun trimInside(s: DetectedSleep, tz: Long): DetectedSleep? {
        val bouts = wakeBouts(s)
        val bout = bouts.lastOrNull { (a, b) ->
            b - a >= MIN_WAKE_BOUT_S &&
                a - s.start in MIN_DOZE_S..MAX_DOZE_S &&
                s.end - b in MIN_REST_S until LONG_NIGHT_S &&
                beforeBoutDeadline(SleepStageTotals.localSecOfDay(b, tz))
        } ?: return null
        val cut = bout.second
        val stages = s.stages.filter { it.end > cut }.map { it.copy(start = maxOf(it.start, cut)) }
        // The part before the bout must have held real sleep, not just a long sleep-onset latency.
        val asleepBefore = s.stages.filter { it.start < bout.first && !SleepStageVocabulary.isWake(it.stage) }
            .sumOf { minOf(it.end, bout.first) - it.start }
        if (asleepBefore < MIN_DOZE_S) return null
        return s.copy(start = cut, stages = stages, efficiency = SleepStager.efficiency(cut, s.end, stages))
    }

    /** Records the dozes one pass left out, so the Sleep tab can offer them back. */
    fun record(dozes: List<Doze>) { for (d in dozes) recent[key(d.start)] = d }

    /** Where the per-session verdicts go (the strap log); each distinct line is written once per launch. */
    @Volatile var traceSink: ((String) -> Unit)? = null
    private val traced: MutableSet<String> = ConcurrentHashMap.newKeySet()

    internal fun traceOnce(line: String) {
        val sink = traceSink ?: return
        if (traced.size < 2000 && traced.add(line)) sink("Evening doze: $line")
    }
}
