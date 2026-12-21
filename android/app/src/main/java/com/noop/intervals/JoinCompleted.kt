package com.noop.intervals

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

// MARK: - Completed JOIN workouts → intervals.icu, the pure half (fork)
//
// The planner's calendar page carries, beside the plan, the workouts already done: items whose
// `activityType` is `completedPlanned` or `completedUnplanned`, with their duration, load and RPE. A
// workout ridden in the JOIN app itself never reaches intervals.icu (JOIN exports it to Strava, whose
// data intervals.icu may not pass on). For every such workout of the last days that intervals.icu does
// not hold yet (no activity that day of about the same length, whatever its source, so rides already
// synced from the bike computer are left alone) NOOP adds a manual activity with its duration, load
// and RPE, so the training load and the calendar are complete. Activities it adds carry
// `external_id = "join-done:<id>"`.

object JoinCompleted {
    const val EXTERNAL_ID_PREFIX = "join-done:"
    private val COMPLETED = Regex(""""activityType"\s*:\s*"(completedPlanned|completedUnplanned)"""")
    private val ISO_DAY = Regex("""^\$?D?(\d{4}-\d\d-\d\d)""")

    /** What the last [completed] call saw, field names and counts only, for the JOIN log line. */
    @Volatile var lastDiag: String = ""
    private val DATE_KEYS = listOf("startTime", "startDate", "startedAt", "start", "date", "day")

    data class Done(
        val id: Long,
        val date: String,
        /** Local start "yyyy-MM-ddTHH:mm:ss" when the item has a time, else null. */
        val startLocal: String?,
        val name: String,
        val sportType: String?,
        val durationS: Int?,
        val load: Double?,
        val rpe: Int?,
        val planned: Boolean,
        /** The item's field names, for the diagnostic line (never its values). */
        val keys: List<String>,
        /** The planner's own id for the item ("f_15555719"), the path of its activity page. */
        val ref: String = "",
    )

    /** The completed workouts in a calendar page's flight text, by date, one per id. */
    fun completed(flight: String): List<Done> {
        val out = LinkedHashMap<Long, Done>()
        var matches = 0; var noObject = 0; var unparsed = 0; var unparsedKeys = ""
        for (m in COMPLETED.findAll(flight)) {
            matches++
            val obj = enclosingObject(flight, m.range.first) ?: run { noObject++; null } ?: continue
            // The calendar puts the date on the day around its items, not on the item.
            val dayAt = flight.lastIndexOf("{\"date\":\"", m.range.first)
            val dayDate = if (dayAt >= 0) flight.substring(dayAt + 9, minOf(flight.length, dayAt + 19)).takeIf { ISO_DAY.matches(it) } else null
            val d = parse(obj, dayDate) ?: run {
                unparsed++
                if (unparsedKeys.isEmpty()) unparsedKeys = obj.keys().asSequence().toList().sorted().joinToString(",")
                null
            } ?: continue
            out.putIfAbsent(d.id, d)
        }
        lastDiag = "matches=$matches noObject=$noObject unparsed=$unparsed" +
            (if (unparsedKeys.isNotEmpty()) " unparsedKeys=$unparsedKeys" else "")
        return out.values.sortedWith(compareBy({ it.date }, { it.id }))
    }

    /** The nearest JSON object around [at] that holds an `activityType` (searching back up to 20 kB). */
    private fun enclosingObject(text: String, at: Int): JSONObject? {
        var i = at
        val floor = maxOf(0, at - 20000)
        while (i > floor) {
            i = text.lastIndexOf('{', i - 1)
            if (i < floor || i < 0) return null
            // Only the object the match sits directly in (depth 1 from its brace) is worth parsing.
            if (depthBetween(text, i, at) != 1) continue
            val o = runCatching { JSONTokener(text.substring(i)).nextValue() as? JSONObject }.getOrNull() ?: continue
            if (o.optString("activityType").startsWith("completed")) return o
        }
        return null
    }

    /** Object/array nesting at [to] counted from [from], skipping strings; -1 when it closes before. */
    private fun depthBetween(text: String, from: Int, to: Int): Int {
        var depth = 0; var inStr = false; var esc = false
        for (k in from until to) {
            val c = text[k]
            if (inStr) {
                if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false
                continue
            }
            when (c) {
                '"' -> inStr = true
                '{', '[' -> depth++
                '}', ']' -> { depth--; if (depth <= 0) return -1 }
            }
        }
        return depth
    }

    internal fun parse(top: JSONObject, dayDate: String? = null): Done? {
        // The fields may sit on the item itself or one level down (an `activity` / `workout` object).
        val layers = listOf(top) + top.keys().asSequence().mapNotNull { top.optJSONObject(it) }.toList()
        fun firstNum(vararg keys: String): Double? = keys.firstNotNullOfOrNull { k -> layers.firstNotNullOfOrNull { it.num(k) } }
        fun firstStr(vararg keys: String): String? = keys.firstNotNullOfOrNull { k -> layers.firstNotNullOfOrNull { it.str(k) } }
        // Ids come as numbers or as strings like "f_15555719".
        fun idOf(k: String): Double? = firstNum(k) ?: firstStr(k)?.let { v -> Regex("""\d{3,}""").find(v)?.value?.toDoubleOrNull() }
        val id = (listOf("detailId", "activityId", "id", "workoutId", "completedWorkoutId").firstNotNullOfOrNull { idOf(it) }
            ?: layers.firstNotNullOfOrNull { l -> l.keys().asSequence().filter { it.endsWith("Id") }.firstNotNullOfOrNull { l.num(it) } })
            ?.toLong()?.takeIf { it > 0 } ?: return null
        var date: String? = null; var start: String? = null
        val dateKeys = DATE_KEYS + layers.flatMap { l ->
            l.keys().asSequence().filter { k -> listOf("date", "time", "start", "day").any { k.lowercase().contains(it) } }.toList()
        }
        for (k in dateKeys.distinct()) {
            val raw = firstStr(k)?.removePrefix("\$D") ?: continue
            if (ISO_DAY.find(raw) == null || raw.length < 10 || raw[4] != '-') continue
            date = raw.take(10)
            if (raw.length >= 19 && raw[10] == 'T' && k != "date" && k != "day") start = localStart(raw)
            break
        }
        date = date ?: dayDate ?: return null
        val o = top
        val name = firstStr("title", "eventName", "workoutName", "name") ?: "JOIN workout"
        return Done(
            id = id, date = date, startLocal = start, name = name,
            sportType = firstStr("sportType", "sport"),
            durationS = firstNum("durationInSeconds", "duration", "movingTime", "elapsedTime")?.toInt()?.takeIf { it > 0 },
            load = firstNum("load", "trainingLoad", "tss")?.takeIf { it > 0 },
            rpe = firstNum("actualRpe", "rpe")?.toInt()?.takeIf { it in 1..10 },
            planned = o.optString("activityType") == "completedPlanned",
            keys = o.keys().asSequence().toList().sorted(),
            ref = firstStr("detailId", "id")?.takeIf { Regex("""^[A-Za-z0-9_-]+$""").matches(it) } ?: id.toString(),
        )
    }

    /**
     * The local start ("yyyy-MM-ddTHH:mm:ss") an activity page gives for a workout done on [date]: an ISO
     * time of that day in its data first, else the time printed beside the date ("16:29" · "Sunday,
     * December 20"), which the page shows in the wearer's own time. Null when it shows neither.
     */
    fun startFromActivityPage(html: String, date: String): Pair<String, String>? {
        val flight = JoinMapping.flight(html).ifEmpty { html }
        val iso = Regex(""""[A-Za-z]*(?:[Ss]tart|[Bb]egin|[Dd]ate|[Tt]ime)[A-Za-z]*"\s*:\s*"\${'$'}?D?(${Regex.escape(date)}T\d\d:\d\d(?::\d\d)?[^"]*)"""")
            .find(flight)?.groupValues?.get(1)
        iso?.let { raw -> localStart(if (raw.length == 16) "$raw:00" else raw)?.let { return it to "data" } }
        val shown = Regex("""<span>(\d{1,2}):(\d\d)</span>\s*<span>[A-Z][a-z]+day, """).find(html)
            ?: return null
        val (h, m) = shown.destructured
        return "${date}T${h.padStart(2, '0')}:$m:00" to "page"
    }

    /** "yyyy-MM-ddTHH:mm:ss" in the phone's zone from an ISO instant (with zone) or a local ISO time. */
    private fun localStart(raw: String): String? = runCatching {
        val hasZone = raw.endsWith("Z") || Regex("""[+-]\d\d:?\d\d$""").containsMatchIn(raw.substring(19))
        if (hasZone) java.time.OffsetDateTime.parse(raw).atZoneSameInstant(java.time.ZoneId.systemDefault())
            .toLocalDateTime().withNano(0).toString().let { if (it.length == 16) "$it:00" else it }
        else raw.take(19)
    }.getOrNull()

    fun externalId(d: Done) = "$EXTERNAL_ID_PREFIX${d.id}"

    /**
     * Whether intervals.icu already holds [d]: one of our own activities for it, or any activity on its
     * day whose length is within 20 % (at least 10 min) of it, or (when JOIN gives no length) of its type.
     */
    fun alreadyThere(d: Done, activities: JSONArray): Boolean {
        val type = JoinMapping.icuType(d.sportType)
        for (i in 0 until activities.length()) {
            val a = activities.optJSONObject(i) ?: continue
            if (a.optString("external_id") == externalId(d)) return true
            if (!a.optString("start_date_local").startsWith(d.date)) continue
            val secs = a.num("moving_time") ?: a.num("elapsed_time")
            val dur = d.durationS
            if (dur == null) { if (a.optString("type") == type) return true; continue }
            if (secs != null && kotlin.math.abs(secs - dur) <= maxOf(600.0, dur * 0.2)) return true
        }
        return false
    }

    /** The intervals.icu id and local start of the activity NOOP added for [d] earlier, if any. */
    fun ownActivity(d: Done, activities: JSONArray): Pair<String, String>? {
        for (i in 0 until activities.length()) {
            val a = activities.optJSONObject(i) ?: continue
            if (a.optString("external_id") == externalId(d)) return a.optString("id") to a.optString("start_date_local")
        }
        return null
    }

    /** The manual-activity body for intervals.icu. */
    fun payload(d: Done): JSONObject {
        val o = JSONObject()
            .put("start_date_local", d.startLocal ?: "${d.date}T12:00:00")
            .put("type", JoinMapping.icuType(d.sportType))
            .put("name", d.name)
            .put("description", "Completed in JOIN" + (d.rpe?.let { " · RPE $it" } ?: ""))
            .put("external_id", externalId(d))
        d.durationS?.let { o.put("moving_time", it); o.put("elapsed_time", it) }
        d.load?.let { o.put("icu_training_load", Math.round(it)) }
        d.rpe?.let { o.put("icu_rpe", it) }
        return o
    }

    private fun JSONObject.str(k: String): String? = if (has(k) && !isNull(k)) optString(k).takeIf { it.isNotBlank() && it != "\$undefined" } else null
    private fun JSONObject.num(k: String): Double? = if (has(k) && !isNull(k)) optDouble(k).takeIf { !it.isNaN() } else null
}
