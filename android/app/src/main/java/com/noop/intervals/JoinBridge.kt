package com.noop.intervals

import android.content.Context
import com.noop.data.SecurePrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.concurrent.TimeUnit

// MARK: - JOIN plan → intervals.icu (fork, opt-in)
//
// JOIN has no public API. Its web planner, plan.join.cc, signs in with a device code the wearer
// approves in their JOIN account (the same QR / link flow the site itself shows), which leaves a `sid`
// session cookie. NOOP does exactly that once, keeps the cookie encrypted on the phone, and on every
// app open (at most every few minutes) reads the planner's calendar page for the planned workouts,
// fetches each one's intervals and mirrors the next 14 days into the intervals.icu calendar. Events it
// creates carry `external_id = "join:<workoutId>:<date>"`; only those are ever updated or deleted.
// Read-only on the JOIN side.

object JoinKeyStore {
    private const val FILE = "noop_join_secure_prefs"
    private fun prefs(ctx: Context) = SecurePrefs.of(ctx, FILE)
    fun sid(ctx: Context): String? = runCatching { prefs(ctx).getString("sid", null) }.getOrNull()?.takeIf { it.isNotBlank() }
    fun save(ctx: Context, sid: String) { prefs(ctx).edit().putString("sid", sid.trim()).apply() }
    fun clear(ctx: Context) { prefs(ctx).edit().clear().apply() }
    fun lastRun(ctx: Context): Long = runCatching { prefs(ctx).getLong("lastRun", 0L) }.getOrDefault(0L)
    fun lastLine(ctx: Context): String? = runCatching { prefs(ctx).getString("lastLine", null) }.getOrNull()
    /** The FTP JOIN scores its workouts against (`usingThresholdPower`), kept from the last sync. */
    fun ftp(ctx: Context): Double? = runCatching { prefs(ctx).getFloat("ftp", 0f) }.getOrDefault(0f).toDouble().takeIf { it > 0 }
    fun saveFtp(ctx: Context, ftp: Double) { prefs(ctx).edit().putFloat("ftp", ftp.toFloat()).apply() }
    fun record(ctx: Context, line: String) { prefs(ctx).edit().putLong("lastRun", System.currentTimeMillis()).putString("lastLine", line).apply() }
}

class JoinException(message: String) : Exception(message)

/** The plan.join.cc calls the bridge needs: device sign-in, the calendar page, one workout's detail. */
class JoinClient(private val sid: String? = null) {
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false).build()
    private val base = "https://plan.join.cc"
    private val ua = "Mozilla/5.0 (Linux; Android) NOOP-fork"

    data class DeviceCode(val deviceCode: String, val userCode: String, val verifyUrl: String)

    /** Starts a device sign-in: the wearer approves [DeviceCode.verifyUrl] in their JOIN account. */
    fun initialize(): DeviceCode {
        val req = Request.Builder().url("$base/api/auth/initialize").header("User-Agent", ua)
            .post("".toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw JoinException("JOIN sign-in could not start (HTTP ${r.code}).")
            val o = JSONObject(r.body?.string().orEmpty())
            return DeviceCode(o.optString("device_code"), o.optString("user_code"),
                o.optString("verification_uri_complete").ifBlank { "https://account.join.cc/auth/verify?code=${o.optString("user_code")}" })
        }
    }

    /** One poll: the `sid` session cookie once approved, null while pending; throws when the code expired. */
    fun poll(deviceCode: String): String? {
        val body = JSONObject().put("deviceCode", deviceCode).toString()
        val req = Request.Builder().url("$base/api/auth/poll").header("User-Agent", ua)
            .post(body.toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw JoinException("JOIN sign-in failed (HTTP ${r.code}).")
            val status = runCatching { JSONObject(r.body?.string().orEmpty()).optString("status") }.getOrDefault("")
            return when (status) {
                "authenticated" -> r.headers("Set-Cookie").firstNotNullOfOrNull { c ->
                    c.substringBefore(';').takeIf { it.startsWith("sid=") }?.removePrefix("sid=")
                } ?: throw JoinException("JOIN approved the sign-in but sent no session.")
                "token_expired" -> throw JoinException("The JOIN sign-in code expired. Start again.")
                else -> null
            }
        }
    }

    private fun get(path: String): String {
        val s = sid ?: throw JoinException("Not connected to JOIN.")
        val req = Request.Builder().url(base + path).header("User-Agent", ua).header("Cookie", "sid=$s").build()
        http.newCall(req).execute().use { r ->
            if (r.isRedirect || r.code == 401) throw JoinException("The JOIN session has ended. Connect JOIN again.")
            if (!r.isSuccessful) throw JoinException("JOIN HTTP ${r.code} on $path")
            return r.body?.string().orEmpty()
        }
    }

    /** The flight text of the planner's calendar page (plan and completed workouts). */
    fun calendarFlight(): String = JoinMapping.flight(get("/calendar"))

    /** The planned workouts the planner's calendar page carries. */
    fun planned(): List<JoinMapping.Planned> = JoinMapping.planned(calendarFlight())

    /** The page of one completed activity ([ref] like "f_15555719"), for its start time. */
    fun activityPage(ref: String): String = get("/activities/$ref")

    fun detail(workoutId: Long): JSONObject? = runCatching { JSONObject(get("/api/workouts/$workoutId")) }.getOrNull()
}

object JoinSync {
    data class Status(val running: Boolean = false, val line: String? = null, val error: Boolean = false)
    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status
    private val lock = kotlinx.coroutines.sync.Mutex()
    /** Where the bridge writes its log lines (the strap log); set by the app at start. */
    @Volatile var logSink: ((String) -> Unit)? = null
    private fun log(line: String) { runCatching { logSink?.invoke("JOIN: $line") } }

    fun enabled(ctx: Context) = JoinKeyStore.sid(ctx) != null && IntervalsKeyStore.enabled(ctx) && IntervalsKeyStore.hasKey(ctx)

    /** A run when connected and the last one is older than [maxAgeMs]. */
    suspend fun runIfStale(ctx: Context, maxAgeMs: Long) {
        if (!enabled(ctx)) return
        if (System.currentTimeMillis() - JoinKeyStore.lastRun(ctx) < maxAgeMs) {
            _status.value = Status(line = JoinKeyStore.lastLine(ctx)); return
        }
        run(ctx)
    }

    /** One mirror of the next [days] days. Returns true when it finished without errors. */
    suspend fun run(ctx: Context, days: Long = 14): Boolean = withContext(Dispatchers.IO) {
        val sid = JoinKeyStore.sid(ctx) ?: return@withContext false
        val key = IntervalsKeyStore.apiKey(ctx) ?: return@withContext false
        if (!lock.tryLock()) return@withContext false
        try { runLocked(ctx, sid, key, days) } finally {
            if (_status.value.running) _status.value = _status.value.copy(running = false)
            lock.unlock()
        }
    }

    private suspend fun runLocked(ctx: Context, sid: String, key: String, days: Long): Boolean {
        _status.value = Status(running = true)
        var created = 0; var updated = 0; var deleted = 0; var unchanged = 0; val errors = ArrayList<String>()
        var calendar: String? = null; var doneAdded = 0
        val result = runCatching {
            val join = JoinClient(sid)
            val today = LocalDate.now(); val end = today.plusDays(days)
            val flight = join.calendarFlight()
            calendar = flight
            val planned = JoinMapping.planned(flight).filter { it.date >= today.toString() && it.date <= end.toString() }
                .associateBy { JoinMapping.externalId(it) }
            val icu = IntervalsClient(IntervalsKeyStore.athleteId(ctx), key)
            val events = JSONArray(icu.events(today, end))
            val ours = HashMap<String, JSONObject>()
            for (i in 0 until events.length()) {
                val e = events.optJSONObject(i) ?: continue
                val ext = e.optString("external_id")
                if (JoinMapping.isOurs(ext)) ours[ext] = e
            }
            val path = "/athlete/${icu.athleteId()}/events"
            for ((ext, p) in planned) {
                runCatching {
                    val detail = join.detail(p.workoutId)
                    detail?.optDouble("usingThresholdPower")?.takeIf { !it.isNaN() && it > 0 }?.let { JoinKeyStore.saveFtp(ctx, it) }
                    val body = JoinMapping.payload(p, detail)
                    val existing = ours[ext]
                    if (existing == null) { icu.send("POST", path, body.toString()); created++ }
                    else if (JoinMapping.hashOf(existing.optString("description")) == JoinMapping.hashOf(body.optString("description"))) unchanged++
                    else { icu.send("PUT", "$path/${existing.optLong("id")}", body.toString()); updated++ }
                }.onFailure { errors += "${p.date} ${p.name}: ${it.message}" }
            }
            // Ours, still in the window, no longer in the JOIN plan: moved or removed there, so here too.
            for ((ext, e) in ours) if (ext !in planned) {
                runCatching { icu.send("DELETE", "$path/${e.optLong("id")}", null); deleted++ }
                    .onFailure { errors += "delete ${e.optString("name")}: ${it.message}" }
            }
        }
        // Completed JOIN workouts intervals.icu does not hold yet (see JoinCompleted).
        calendar?.let { flight ->
            runCatching { doneAdded = uploadCompleted(ctx, flight, key) }
                .onFailure { errors += "completed: ${it.message}"; log("completed upload failed: ${it.message}") }
        }
        val line = result.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
            ?: "$created new, $updated updated, $deleted removed, $unchanged unchanged" +
                (if (doneAdded > 0) ", $doneAdded done workout(s) added" else "") +
                if (errors.isNotEmpty()) " · ${errors.size} failed: ${errors.first()}" else ""
        val ok = result.isSuccess && errors.isEmpty()
        JoinKeyStore.record(ctx, line)
        _status.value = Status(running = false, line = line, error = !ok)
        // Pull the updated calendar into the phone's cache.
        if (result.isSuccess && (created + updated + deleted + doneAdded) > 0) IntervalsSync.sync(ctx)
        return ok
    }

    /** Adds the completed JOIN workouts of the last [days] days that intervals.icu lacks; returns how many. */
    private fun uploadCompleted(ctx: Context, flight: String, key: String, days: Long = 10): Int {
        val today = LocalDate.now(); val since = today.minusDays(days)
        val all = JoinCompleted.completed(flight)
        val done = all.filter { it.date >= since.toString() && it.date <= today.toString() }
        log("completed in calendar: ${all.size}, last $days days: ${done.size} · ${JoinCompleted.lastDiag}" +
            (done.firstOrNull()?.let { " · fields ${it.keys.joinToString(",")}" } ?: ""))
        if (all.isEmpty()) {
            // What the calendar does carry, so the next log shows where completed workouts live.
            val types = Regex("\\\\?\"activityType\\\\?\":\\\\?\"([A-Za-z]+)").findAll(flight)
                .groupingBy { it.groupValues[1] }.eachCount()
            val statusKeys = Regex("\\\\?\"(status|completed|isCompleted|completedAt|state)\\\\?\":").findAll(flight)
                .groupingBy { it.groupValues[1] }.eachCount()
            log("calendar flight ${flight.length} chars · activityType $types · status keys $statusKeys")
        }
        if (done.isEmpty()) return 0
        val icu = IntervalsClient(IntervalsKeyStore.athleteId(ctx), key)
        val acts = JSONArray(icu.activities(since, today))
        var added = 0
        val join = JoinClient(JoinKeyStore.sid(ctx))
        for (found in done) {
            val own = JoinCompleted.ownActivity(found, acts)
            val ownAtNoon = own != null && own.second.endsWith("T12:00:00")
            if (own != null && !ownAtNoon) continue
            if (own == null && JoinCompleted.alreadyThere(found, acts)) continue
            // The calendar carries no start time; the activity page does.
            val start = if (found.startLocal != null) null else runCatching { join.activityPage(found.ref) }
                .onFailure { log("activity page ${found.ref} not read: ${it.message}") }.getOrNull()
                ?.let { JoinCompleted.startFromActivityPage(it, found.date) }
            if (found.startLocal == null) log("start of ${found.date} ${found.name}: ${start?.let { "${it.first.drop(11)} (${it.second})" } ?: "not found, noon"}")
            val d = start?.let { found.copy(startLocal = it.first) } ?: found
            if (own != null) {
                if (d.startLocal == null) continue
                // Ours, added at noon before the start time was known: replace it at the real time.
                val removed = runCatching { icu.send("DELETE", "/activity/${own.first}", null) }
                removed.exceptionOrNull()?.let { log("could not move ${d.date} ${d.name}: ${it.message}") }
                if (removed.isFailure) continue
            }
            val sent = runCatching {
                icu.send("POST", "/athlete/${icu.athleteId()}/activities/manual", JoinCompleted.payload(d).toString())
            }
            sent.exceptionOrNull()?.let { log("could not add ${d.date} ${d.name} to intervals.icu: ${it.message}") }
            if (sent.isFailure) continue
            added++
            log("${if (own != null) "moved" else "added"} ${d.date} ${d.name} (${d.startLocal?.drop(11) ?: "noon"}, ${d.durationS?.div(60) ?: "?"} min, load ${d.load?.let { Math.round(it) } ?: "?"}) on intervals.icu")
        }
        return added
    }
}
