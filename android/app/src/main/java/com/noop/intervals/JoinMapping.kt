package com.noop.intervals

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

// MARK: - JOIN plan → intervals.icu, the pure half (fork)
//
// JOIN's web planner (plan.join.cc) renders the wearer's calendar on the server and embeds it in the
// page as Next.js flight data; its `plannedWorkouts` map holds the plan ({date, workoutName,
// workoutDurationInSeconds, trainingLoad, workoutId, …}). `/api/workouts/<workoutId>` returns one
// workout's blocks of intervals, each with power as a % of FTP. This file turns those into
// intervals.icu event bodies; JoinBridge does the network side. Kept free of Android types so the
// mapping is unit-tested on the JVM.

object JoinMapping {
    const val EXTERNAL_ID_PREFIX = "join:"
    private val HASH_TAG = Regex("""\[join-sync hash=([0-9a-f]+)]""")
    private val PUSH = Regex("""self\.__next_f\.push\((\[.*?])\)</script>""", RegexOption.DOT_MATCHES_ALL)

    data class Planned(
        val workoutId: Long,
        val date: String,
        val name: String,
        val sportType: String?,
        val durationS: Int?,
        val load: Double?,
        val category: String?,
        val rpe: Int?,
    )

    /** The concatenated flight text of a plan.join.cc page (the `self.__next_f.push([1, "…"])` strings). */
    fun flight(html: String): String = buildString {
        for (m in PUSH.findAll(html)) {
            val arr = runCatching { JSONArray(m.groupValues[1]) }.getOrNull() ?: continue
            if (arr.length() > 1 && arr.optInt(0) == 1) append(arr.optString(1))
        }
    }

    /** The planned workouts in a calendar page's flight text, by date then id. */
    fun planned(flight: String): List<Planned> {
        val key = "\"plannedWorkouts\":"
        val at = flight.indexOf(key).takeIf { it >= 0 } ?: return emptyList()
        val obj = runCatching { JSONTokener(flight.substring(at + key.length)).nextValue() as? JSONObject }.getOrNull()
            ?: return emptyList()
        val out = ArrayList<Planned>()
        for (k in obj.keys()) {
            val w = obj.optJSONObject(k) ?: continue
            val id = w.optLong("workoutId", k.toLongOrNull() ?: 0L).takeIf { it > 0 } ?: continue
            val date = w.optString("date").take(10).takeIf { it.length == 10 } ?: continue
            out += Planned(
                workoutId = id, date = date,
                name = w.optString("workoutName").ifBlank { "JOIN workout" },
                sportType = w.str("sportType"),
                durationS = w.num("workoutDurationInSeconds")?.toInt()?.takeIf { it > 0 },
                load = w.num("trainingLoad")?.takeIf { it > 0 },
                category = w.str("workoutCategory"),
                rpe = w.num("rpe")?.toInt(),
            )
        }
        return out.sortedWith(compareBy({ it.date }, { it.workoutId }))
    }

    /** intervals.icu activity type for a JOIN sport. */
    fun icuType(sportType: String?): String = when (sportType?.lowercase()) {
        "running" -> "Run"
        "swimming" -> "Swim"
        "rowing" -> "Rowing"
        "strength" -> "WeightTraining"
        else -> "Ride"
    }

    /**
     * The intervals.icu `workout_doc` for a JOIN workout detail: every block becomes its steps (a repeat
     * group when numRepeats > 1), each step its duration and power as a %FTP range; heart rate as a
     * %LTHR range where a step has no power. Null when the detail has no timed steps.
     */
    fun workoutDoc(detail: JSONObject?): JSONObject? {
        val blocks = detail?.optJSONArray("blocks") ?: return null
        val steps = JSONArray(); var total = 0L
        for (i in 0 until blocks.length()) {
            val b = blocks.optJSONObject(i) ?: continue
            val reps = b.optInt("numRepeats", 1).coerceAtLeast(1)
            val src = b.optJSONArray("intervals") ?: continue
            val rendered = ArrayList<JSONObject>()
            for (k in 0 until src.length()) {
                val iv = src.optJSONObject(k) ?: continue
                val secs = iv.num("durationInSeconds")?.toLong()?.takeIf { it > 0 } ?: continue
                val step = JSONObject().put("duration", secs)
                val pw = iv.optJSONObject("power")?.optJSONObject("relative")
                val hr = iv.optJSONObject("heartRate")?.optJSONObject("relative")
                when {
                    pw != null && range(pw) != null -> step.put("power", range(pw)!!.put("units", "%ftp"))
                    hr != null && range(hr) != null -> step.put("hr", range(hr)!!.put("units", "%lthr"))
                }
                rendered += step
            }
            if (rendered.isEmpty()) continue
            total += reps * rendered.sumOf { it.optLong("duration") }
            if (reps > 1) steps.put(JSONObject().put("reps", reps).put("steps", JSONArray(rendered)))
            else rendered.forEach { steps.put(it) }
        }
        if (steps.length() == 0) return null
        return JSONObject().put("steps", steps).put("duration", total)
    }

    /** {value, max_value} from a {low, high, target} target, the band when it has one. */
    private fun range(t: JSONObject): JSONObject? {
        val lo = t.num("low"); val hi = t.num("high"); val target = t.num("target")
        return when {
            lo != null && hi != null && hi > lo -> JSONObject().put("value", whole(lo)).put("max_value", whole(hi))
            target != null -> JSONObject().put("value", whole(target))
            lo != null -> JSONObject().put("value", whole(lo))
            else -> null
        }
    }

    private fun whole(v: Double): Any = if (v % 1.0 == 0.0) v.toLong() else Math.round(v * 10) / 10.0

    /** The external id of one planned workout on one day (the same workout can be planned twice). */
    fun externalId(p: Planned): String = "$EXTERNAL_ID_PREFIX${p.workoutId}:${p.date}"

    /** The JOIN workout id behind one of our events' external ids, or null when it is not ours. */
    fun workoutIdOf(externalId: String?): Long? =
        externalId?.takeIf { isOurs(it) }?.removePrefix(EXTERNAL_ID_PREFIX)?.substringBefore(':')?.toLongOrNull()

    /** JOIN's own link to one workout (`app.join.cc/links/workouts/<base64 id>`), which the JOIN app opens. */
    fun workoutLink(workoutId: Long): String =
        "https://app.join.cc/links/workouts/" +
            java.util.Base64.getEncoder().encodeToString(workoutId.toString().toByteArray(Charsets.UTF_8))

    fun isOurs(externalId: String?): Boolean = externalId?.startsWith(EXTERNAL_ID_PREFIX) == true

    /** The event body for POST/PUT, with a content hash in the description footer. */
    fun payload(p: Planned, detail: JSONObject?): JSONObject {
        val doc = workoutDoc(detail)
        val description = listOfNotNull(
            detail?.str("description")?.trim(),
            listOfNotNull(p.category, p.rpe?.let { "RPE $it" }).joinToString(" · ").ifBlank { null },
        ).joinToString("\n\n")
        val type = icuType(p.sportType)
        val hash = hash(listOf(p.workoutId.toString(), p.date, p.name, type, p.durationS?.toString() ?: "",
            p.load?.toString() ?: "", description, doc?.toString() ?: ""))
        val o = JSONObject()
            .put("category", "WORKOUT")
            .put("start_date_local", "${p.date}T00:00:00")
            .put("name", p.name)
            .put("type", type)
            .put("description", "$description\n\n[join-sync hash=$hash]".trimStart())
            .put("external_id", externalId(p))
        p.durationS?.let { o.put("moving_time", it) }
        p.load?.let { o.put("icu_training_load", whole(it)) }
        if (doc != null) o.put("workout_doc", doc)
        return o
    }

    fun hashOf(description: String?): String? = description?.let { HASH_TAG.find(it)?.groupValues?.get(1) }

    private fun hash(fields: List<String>): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        return md.digest(fields.joinToString("\u001F").toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }.take(12)
    }

    private fun JSONObject.str(k: String): String? = if (has(k) && !isNull(k)) optString(k).takeIf { it.isNotBlank() } else null
    private fun JSONObject.num(k: String): Double? = if (has(k) && !isNull(k)) optDouble(k).takeIf { !it.isNaN() } else null
}
