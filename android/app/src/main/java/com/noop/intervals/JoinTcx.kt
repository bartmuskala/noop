package com.noop.intervals

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

// MARK: - JOIN's TCX export → intervals.icu (fork)
//
// A workout ridden in the JOIN app reaches its rider as an email ("Your workout export is now
// available!") whose button links to a TCX file on app.join.cc, kept for seven days. That file holds
// the whole ride second by second (heart rate, power, cadence, speed), which the planner's calendar
// does not. Sharing the link, or the downloaded file, with NOOP uploads it to intervals.icu as a real
// activity with `external_id = "join-tcx:<start epoch second>"`; the summary-only activity an earlier
// version added for that day ("join-done:") is removed once the upload has landed.

object JoinTcx {
    const val EXTERNAL_ID_PREFIX = "join-tcx:"
    private val LINK = Regex("""https://app\.join\.cc/files/tcx/[A-Za-z0-9._-]+\.tcx""")
    private const val MAX_BYTES = 30 * 1024 * 1024

    /** The last calendar page the JOIN sync read, to name an import without another fetch. */
    @Volatile var calendar: String? = null

    /** The JOIN export link in a shared text, if any. */
    fun link(text: String?): String? = text?.let { LINK.find(it)?.value }

    data class Info(val startUtc: Instant, val seconds: Int, val points: Int, val hr: Int, val watts: Int, val sport: String?)

    /** What a TCX file holds, or null when it is not one (no activity id). */
    fun info(tcx: String): Info? {
        val id = Regex("""<Id>\s*([^<\s]+)\s*</Id>""").find(tcx)?.groupValues?.get(1) ?: return null
        val start = runCatching { Instant.parse(id) }.getOrNull() ?: return null
        val secs = Regex("""<TotalTimeSeconds>\s*([\d.]+)""").findAll(tcx).sumOf { it.groupValues[1].toDoubleOrNull() ?: 0.0 }
        fun count(p: String) = Regex(p).findAll(tcx).count()
        return Info(
            startUtc = start, seconds = Math.round(secs).toInt(),
            points = count("<Trackpoint>"), hr = count("<HeartRateBpm>"), watts = count("""<(?:\w+:)?Watts>"""),
            sport = Regex("""<Activity Sport="([^"]+)"""").find(tcx)?.groupValues?.get(1),
        )
    }

    fun externalId(i: Info) = "$EXTERNAL_ID_PREFIX${i.startUtc.epochSecond}"

    fun localStart(i: Info, zone: ZoneId): LocalDateTime = LocalDateTime.ofInstant(i.startUtc, zone).truncatedTo(ChronoUnit.SECONDS)

    /** The summary-only activities an earlier NOOP added on [date] (to remove once the file is in). */
    fun summariesOn(acts: JSONArray, date: String): List<JSONObject> = (0 until acts.length()).mapNotNull { acts.optJSONObject(it) }
        .filter { it.optString("external_id").startsWith(JoinCompleted.EXTERNAL_ID_PREFIX) && it.optString("start_date_local").startsWith(date) }

    /**
     * Whether intervals.icu already holds this ride as a file: our own upload, or any other activity
     * (not one of the summaries) starting within two minutes of it, as one synced from a bike computer.
     */
    fun alreadyThere(acts: JSONArray, i: Info, zone: ZoneId): Boolean {
        val start = localStart(i, zone)
        for (k in 0 until acts.length()) {
            val a = acts.optJSONObject(k) ?: continue
            val ext = a.optString("external_id")
            if (ext == externalId(i)) return true
            if (ext.startsWith(JoinCompleted.EXTERNAL_ID_PREFIX)) continue
            val at = runCatching { LocalDateTime.parse(a.optString("start_date_local").take(19)) }.getOrNull() ?: continue
            if (kotlin.math.abs(ChronoUnit.SECONDS.between(start, at)) <= 120) return true
        }
        return false
    }

    /** The workout's name: the completed JOIN item of that day, else an earlier summary's, else a plain one. */
    fun name(date: String, calendar: String?, summaries: List<JSONObject>): String =
        calendar?.let { c -> JoinCompleted.completed(c).filter { it.date == date }.maxByOrNull { it.durationS ?: 0 }?.name }
            ?: summaries.firstNotNullOfOrNull { it.optString("name").takeIf { n -> n.isNotBlank() } }
            ?: "JOIN workout"

    private val http by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }

    /** Downloads the export behind a JOIN link. */
    fun download(url: String): ByteArray {
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (r.code == 404 || r.code == 410) throw JoinException("the export link has expired (JOIN keeps it 7 days)")
            if (!r.isSuccessful) throw JoinException("download failed: HTTP ${r.code}")
            val body = r.body ?: throw JoinException("download failed: empty")
            if (body.contentLength() > MAX_BYTES) throw JoinException("file too large")
            return body.bytes()
        }
    }

    /**
     * Uploads one TCX to intervals.icu and removes that day's summary-only activity. Returns the line to
     * show; throws with a readable message when it cannot.
     */
    suspend fun import(ctx: Context, bytes: ByteArray): String = withContext(Dispatchers.IO) {
        val key = IntervalsKeyStore.apiKey(ctx) ?: throw JoinException("connect intervals.icu in Settings first")
        if (bytes.size > MAX_BYTES) throw JoinException("file too large")
        val info = info(String(bytes, Charsets.UTF_8)) ?: throw JoinException("not a TCX workout file")
        val zone = ZoneId.systemDefault()
        val start = localStart(info, zone)
        val date = start.toLocalDate()
        val icu = IntervalsClient(IntervalsKeyStore.athleteId(ctx), key)
        val acts = JSONArray(icu.activities(date, date))
        val summaries = summariesOn(acts, date.toString())
        val what = "${date} ${start.toLocalTime().toString().take(5)}, ${info.seconds / 60} min, " +
            "heart rate ${pct(info.hr, info.points)}, power ${pct(info.watts, info.points)}"
        if (alreadyThere(acts, info, zone)) {
            log("TCX of $what is already on intervals.icu")
            return@withContext "Already on intervals.icu ($date)"
        }
        val cal = calendar ?: JoinKeyStore.sid(ctx)?.let { sid -> runCatching { JoinClient(sid).calendarFlight() }.getOrNull() }
        val name = name(date.toString(), cal, summaries)
        icu.upload("join-${info.startUtc.epochSecond}.tcx", bytes, name, externalId(info))
        log("uploaded TCX of $what as \"$name\"")
        for (s in summaries) runCatching { icu.send("DELETE", "/activity/${s.optString("id")}", null) }
            .onSuccess { log("removed summary-only ${s.optString("name")} of $date") }
            .onFailure { log("could not remove summary ${s.optString("id")}: ${it.message}") }
        runCatching { IntervalsSync.sync(ctx) }
        "\"$name\" ($date) is on intervals.icu"
    }

    private fun pct(n: Int, of: Int) = if (of <= 0 || n == 0) "none" else "${Math.round(100.0 * n / of)}%"

    private fun log(line: String) { runCatching { JoinSync.logSink?.invoke("JOIN: $line") } }
}
