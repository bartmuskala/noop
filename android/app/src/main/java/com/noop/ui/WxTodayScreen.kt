package com.noop.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.R
import com.noop.analytics.RestScorer
import com.noop.data.DailyMetric
import com.noop.data.WorkoutRow
import com.noop.ingest.HealthConnectImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

// MARK: - Wx Today
//
// The score-first home screen: three dials (Recovery, Effort, Sleep) that open their own detail,
// tonight's bedtime + alarm, a two-line Effort-vs-Recovery week, today's activities, a stress glance,
// metric tiles with an N-day average that open Trends, and the seven-day journal strip. Reads only what
// the rest of the app already computes: the merged daily rows, workouts, the alarm stores and the
// journal table. Nothing here scores anything.

/** Where a Wx Today tap goes; the shell maps each to a route. */
internal sealed interface WxTodayTarget {
    data class Score(val tab: WxScoreTab, val dayOffset: Long = 0L) : WxTodayTarget
    data class Trend(val metric: WxTrendMetric) : WxTodayTarget
    data object Alarms : WxTodayTarget
    data object Journal : WxTodayTarget
    data object Workouts : WxTodayTarget
    data object Stress : WxTodayTarget
    data object DataSources : WxTodayTarget
    data object Settings : WxTodayTarget
    data object Live : WxTodayTarget
    data object Devices : WxTodayTarget
    data object FitnessAge : WxTodayTarget
    data object Moves : WxTodayTarget
}

/** The day window every Today average uses, persisted per install. */
internal object WxAveragePrefs {
    private const val KEY = "wx.today.averageDays"
    val choices = listOf(7, 14, 30, 90)
    fun read(ctx: android.content.Context): Int =
        NoopPrefs.of(ctx).getInt(KEY, 30).let { if (it in choices) it else 30 }
    fun write(ctx: android.content.Context, days: Int) {
        NoopPrefs.of(ctx).edit().putInt(KEY, days).apply()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WxTodayScreen(vm: AppViewModel, onOpen: (WxTodayTarget) -> Unit) {
    val context = LocalContext.current
    val days by vm.recentDays.collectAsStateWithLifecycle()
    // Fork: intervals.icu's activities when connected, NOOP's workouts otherwise (one list everywhere).
    val workouts = rememberWxSessions(vm)
    val nextWake = rememberWxNextWake(vm)
    val effortScale = remember { UnitPrefs.effortScale(context) }
    val avgDays = remember { WxAveragePrefs.read(context) }
    val is24h = remember { android.text.format.DateFormat.is24HourFormat(context) }
    LaunchedEffect(Unit) { vm.loadWorkouts(); vm.rescoreWorkoutsWithFittedCurve() }

    // Day navigation: 0 = today, 1 = yesterday, and so on. Every card reads the row for that day.
    var dayOffset by remember { mutableStateOf(0L) }
    var showDayPicker by remember { mutableStateOf(false) }
    // Same anchor as the old Today: the LOGICAL day (rolls at 04:00), and at offset 0 the row the
    // ViewModel resolves as today, which can be keyed differently from the calendar date.
    val todayResolved by vm.today.collectAsStateWithLifecycle()
    val selectedDate = logicalDayNow().minusDays(dayOffset)
    val selectedKey = if (dayOffset == 0L) todayResolved?.day ?: selectedDate.toString() else selectedDate.toString()
    // VO2max and Fitness Age as they stood on the selected day: the latest weekly value on or before it.
    var vo2max by remember { mutableStateOf<Double?>(null) }
    var fitnessAge by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(days, selectedDate) {
        val to = selectedDate.toString()
        suspend fun asOf(key: String) = runCatching {
            vm.repo.metricSeriesComputedUnion(vm.activeStrapId, key, "0000-01-01", to).maxByOrNull { it.day }?.value
        }.getOrNull()
        vo2max = asOf("vo2max_est")
        fitnessAge = asOf("fitness_age")
    }
    val row = if (dayOffset == 0L) todayResolved ?: days.lastOrNull { it.day == selectedKey }
              else days.lastOrNull { it.day == selectedKey }
    val history = days.filter { it.day <= selectedKey }
    // Safety net (fork): a past day whose stored row lacks an Effort, although the strap recorded it, is
    // scored here from the stored heart rate with the same scorer, HRmax, resting HR and method the
    // engine uses, so the dial and the chart never show a gap for a day that has its data.
    val effortFallback = rememberWxEffortFallback(vm, days, selectedDate)

    // Journal: which of the seven days ending on the selected day have at least one native answer.
    var loggedDays by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(selectedKey) {
        val from = selectedDate.minusDays(5).toString()
        // Through tomorrow: from 22:00 tomorrow's entry (about today) can already be logged.
        loggedDays = runCatching { vm.repo.journal(JOURNAL_DEVICE_ID, from, selectedDate.plusDays(1).toString()) }
            .getOrDefault(emptyList()).map { it.day }.toSet()
    }
    // Stress: the stored daily 0–3 value for the selected day.
    var stressToday by remember { mutableStateOf<Double?>(null) }
    var stressWeek by remember { mutableStateOf<List<Double?>>(emptyList()) }
    LaunchedEffect(selectedKey) {
        val from = selectedDate.minusDays(10).toString()
        val rows = runCatching { vm.repo.metricSeries("my-whoop", "stress", from, selectedKey) }.getOrDefault(emptyList())
        val byDay = rows.associate { it.day to it.value.coerceIn(0.0, 3.0) }
        stressToday = byDay[selectedKey]
        stressWeek = (10 downTo 0).map { byDay[selectedDate.minusDays(it.toLong()).toString()] }
    }

    // The night's scores (recovery, sleep, HRV, RHR, breathing, skin temp) can be keyed to the previous
    // day; on Today, carry that last-scored night exactly as the old Today does. Effort, steps and
    // calories always come from the selected day itself.
    val carried = if (dayOffset == 0L) lastScoredRecoveryDay(
        days = days, selectedDayKey = selectedKey, isToday = true,
        todayScored = row?.recovery != null, isCalibrating = false,
        today = maxOf(selectedDate.toString(), LocalDate.now().toString()),
    ) else null
    val night = if (row?.recovery == null && carried != null) carried else row
    val recovery = night?.recovery
    val effortStored = row?.strain ?: effortFallback[selectedDate.toString()]
    val sleepPerf = night?.let { RestScorer.restFromDaily(it) }

    // Strap link: battery, connection, live HR and history sync, from the one LiveState the BLE client
    // publishes. Pull down (or tap the sync badge) to ask for a sync; the same gate the old Today used.
    val live by vm.live.collectAsStateWithLifecycle()
    val canSync = todayPullToSyncEnabled(live.connected, live.bonded, live.backfilling, live.historyReady)
    val requestScan = rememberRequestScan { vm.connect() }
    val pullState = rememberPullToRefreshState(enabled = {
        todayPullToSyncEnabled(vm.live.value.connected, vm.live.value.bonded, vm.live.value.backfilling, vm.live.value.historyReady)
    })
    LaunchedEffect(pullState.isRefreshing) {
        if (pullState.isRefreshing) {
            if (canSync) vm.syncNow()
            pullState.endRefresh()
        }
    }
    val onSyncTap: () -> Unit = {
        when {
            !live.connected -> requestScan()
            canSync -> vm.syncNow()
            else -> Unit
        }
    }
    Box(Modifier.fillMaxSize().background(Wx.canvas).nestedScroll(pullState.nestedScrollConnection)) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Wx.canvas)
            .verticalScroll(rememberScrollState())
            .padding(bottom = BottomBarStyleStore.barHeightForContent() + 24.dp),
    ) {
        // Header: avatar → Settings on the left; live HR, sync and battery on the right.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).background(Wx.cardRaised)
                    .clickable { onOpen(WxTodayTarget.Settings) },
                contentAlignment = Alignment.Center,
            ) {
                ProfileAvatarOrInitials()
            }
            Spacer(Modifier.weight(1f))
            WxStrapStatus(
                live = live,
                is24h = is24h,
                onLive = { onOpen(WxTodayTarget.Live) },
                onSync = onSyncTap,
                onBattery = { onOpen(WxTodayTarget.Devices) },
            )
        }
        // Day navigation.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            IconButton(onClick = { dayOffset += 1 }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, uiString(R.string.wx_prev_day), tint = Wx.textMuted)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { showDayPicker = true }
                    .padding(horizontal = 12.dp, vertical = 2.dp)) {
                Text(
                    (if (dayOffset == 0L) uiString(R.string.nav_today) else wxWeekdayLong(selectedDate)).uppercase(),
                    style = WxType.title, color = Wx.text,
                )
                Text(wxShortDate(selectedDate), style = WxType.caption, color = Wx.textMuted)
            }
            IconButton(onClick = { if (dayOffset > 0) dayOffset -= 1 }, enabled = dayOffset > 0) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, uiString(R.string.wx_next_day),
                    tint = if (dayOffset > 0) Wx.textMuted else Wx.lineStrong)
            }
        }

        if (showDayPicker) {
            WxDayPickerDialog(
                days = days, today = logicalDayNow(), selected = selectedDate,
                onPick = { d ->
                    dayOffset = java.time.temporal.ChronoUnit.DAYS.between(d, logicalDayNow()).coerceAtLeast(0L)
                    showDayPicker = false
                },
                onDismiss = { showDayPicker = false },
            )
        }

        // The three dials.
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            WxDial(
                label = uiString(R.string.wx_recovery),
                fraction = recovery?.div(100.0),
                color = Wx.recoveryColor(recovery),
                value = recovery?.let { "${it.roundToInt()}" } ?: "–",
                unit = if (recovery != null) "%" else null,
                modifier = Modifier.weight(1f),
                onClick = { onOpen(WxTodayTarget.Score(WxScoreTab.Recovery, dayOffset)) },
            )
            WxDial(
                label = uiString(R.string.wx_effort),
                fraction = effortStored?.div(100.0),
                color = Wx.effort,
                value = effortStored?.let { UnitFormatter.effortDisplay(it, effortScale) } ?: "–",
                unit = null,
                modifier = Modifier.weight(1f),
                // The suggested range for the day's recovery, the same band as the Effort detail page.
                bandFrom = optimalStrainRange(recovery)?.let { it.low / 21.0 },
                bandTo = optimalStrainRange(recovery)?.let { it.high / 21.0 },
                onClick = { onOpen(WxTodayTarget.Score(WxScoreTab.Effort, dayOffset)) },
            )
            WxDial(
                label = uiString(R.string.wx_sleep),
                fraction = sleepPerf?.div(100.0),
                color = Wx.sleep,
                value = sleepPerf?.let { "${it.roundToInt()}" } ?: "–",
                unit = if (sleepPerf != null) "%" else null,
                modifier = Modifier.weight(1f),
                onClick = { onOpen(WxTodayTarget.Score(WxScoreTab.Sleep, dayOffset)) },
            )
        }

        // When the night shown is an earlier one (tonight's not scored yet), say so plainly.
        if (night != null && row?.recovery == null && night.day != selectedKey) {
            Text(
                uiString(R.string.wx_showing_earlier_night, wxShortDate(LocalDate.parse(night.day))),
                style = WxType.caption, color = Wx.recoveryMid,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
            )
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Wx.gutter, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(Wx.gap),
        ) {
            // Heart rate & stress for the selected day, with that day's workouts marked.
            WxDayHeartCard(
                vm = vm, date = selectedDate, workouts = workouts,
                liveBpm = live.heartRate?.takeIf { live.connected },
                onOpenStress = { onOpen(WxTodayTarget.Stress) },
            )

            // Activities: the night, then the day's workouts, then the Health Connect sync.
            val dayWorkouts = workouts.filter {
                Instant.ofEpochSecond(it.startTs).atZone(ZoneId.systemDefault()).toLocalDate() == selectedDate
            }.sortedBy { it.startTs }
            WxCard(padding = 16.dp) {
                WxLabel(uiString(R.string.wx_todays_activities), Modifier.padding(bottom = 6.dp))
                night?.totalSleepMin?.let { mins ->
                    WxActivityRow(
                        accent = Wx.sleep,
                        title = uiString(R.string.wx_sleep),
                        subtitle = uiString(R.string.wx_sleep_efficiency, wxEfficiencyPct(night.efficiency)?.roundToInt() ?: 0),
                        trailing = wxHoursMinutes(mins),
                        onClick = { onOpen(WxTodayTarget.Score(WxScoreTab.Sleep, dayOffset)) },
                    )
                }
                dayWorkouts.forEach { w ->
                    WxActivityRow(
                        accent = Wx.effort,
                        title = wxWorkoutTitle(w),
                        subtitle = wxWorkoutSubtitle(w, is24h),
                        trailing = w.strain?.let { UnitFormatter.effortDisplay(it, effortScale) } ?: "–",
                        onClick = { WxWorkoutNav.pending = WxWorkoutNav.key(w); onOpen(WxTodayTarget.Workouts) },
                    )
                }
                // Today's planned session from intervals.icu, until it has been ridden.
                if (selectedDate == java.time.LocalDate.now()) {
                    val ctxPlan = androidx.compose.ui.platform.LocalContext.current
                    val plans = remember(workouts) { icuOpenPlansToday(ctxPlan) }
                    plans.forEach { e ->
                        WxActivityRow(
                            accent = Wx.effort.copy(alpha = 0.45f),
                            title = uiString(R.string.wx_icu_planned_title, e.name ?: uiString(R.string.wx_workout)),
                            subtitle = listOf(uiString(R.string.wx_icu_not_ridden), icuPlanSubtitle(e)).filter { it.isNotBlank() }.joinToString(" · "),
                            trailing = e.load?.let { uiString(R.string.wx_icu_load_value, it.roundToInt()) } ?: "",
                            onClick = { WxWorkoutNav.pending = "plan:${e.id}"; onOpen(WxTodayTarget.Workouts) },
                        )
                    }
                }
            }

            // Journal week, as lived days ending on the selected day: a circle is green when that day's
            // entry (stored under the morning after) was answered. The selected day itself opens at
            // 22:00, to be logged before bed; tap an open day to log it.
            val evening = selectedDate == java.time.LocalDate.now() && wxJournalEveningOpen()
            val journalDates = (6 downTo 0).map { selectedDate.minusDays(it.toLong()) }
            val journalWeek = journalDates.map {
                WxJournalDay(wxWeekdayShort(it), it.dayOfMonth, it.plusDays(1).toString() in loggedDays, it == selectedDate,
                    open = it != selectedDate || evening || selectedDate != java.time.LocalDate.now())
            }
            val loggedCount = journalWeek.count { it.logged }
            WxCard(onClick = { onOpen(WxTodayTarget.Journal) }) {
                WxCardHeader(uiString(R.string.today_section_journal), uiString(R.string.wx_days_logged, loggedCount))
                Spacer(Modifier.height(14.dp))
                WxJournalWeek(journalWeek, uiString(R.string.wx_journal_week_a11y, loggedCount), onSelect = { i ->
                    if (!journalWeek[i].open) {
                        android.widget.Toast.makeText(context, uiString(R.string.wx_journal_opens_22), android.widget.Toast.LENGTH_SHORT).show()
                        return@WxJournalWeek
                    }
                    // The entry for a lived day is keyed on the morning after.
                    val back = java.time.temporal.ChronoUnit.DAYS.between(journalDates[i].plusDays(1), java.time.LocalDate.now())
                    vm.requestJournalDay(back)
                    onOpen(WxTodayTarget.Journal)
                })
                Spacer(Modifier.height(14.dp))
                Box(
                    Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp)).background(Wx.cardRaised)
                        .clickable { onOpen(WxTodayTarget.Moves) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(uiString(R.string.wx_what_moves_you), style = WxType.bodyStrong.copy(fontSize = 14.sp), color = Wx.text)
                }
            }
            // Metric tiles: today's value, change vs the N-day average, and the average itself.
            val window = history.takeLast(avgDays)
            val avgLabel = uiString(R.string.wx_n_day_avg, avgDays)
            val tiles = wxTiles(row, night, window, avgLabel)
            tiles.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(Wx.gap)) {
                    pair.forEach { t ->
                        WxMetricTile(
                            label = t.label, value = t.value, unit = t.unit,
                            delta = t.delta, deltaColor = t.deltaColor, averageLine = t.averageLine,
                            onClick = { onOpen(WxTodayTarget.Trend(t.metric)) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }

            // VO2max and Fitness Age: the latest weekly values the engine stores, opening their detail.
            if (vo2max != null || fitnessAge != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(Wx.gap)) {
                    WxMetricTile(
                        label = uiString(R.string.wx_vo2max), value = vo2max?.roundToInt()?.toString() ?: "–",
                        unit = "ml/kg/min", delta = null, deltaColor = Wx.textMuted,
                        averageLine = uiString(R.string.wx_latest_estimate),
                        onClick = { onOpen(WxTodayTarget.FitnessAge) }, modifier = Modifier.weight(1f),
                    )
                    WxMetricTile(
                        label = uiString(R.string.today_card_fitness_age),
                        value = fitnessAge?.let { String.format(Locale.US, "%.1f", it) } ?: "–",
                        unit = null, delta = null, deltaColor = Wx.textMuted,
                        averageLine = uiString(R.string.wx_latest_estimate),
                        onClick = { onOpen(WxTodayTarget.FitnessAge) }, modifier = Modifier.weight(1f),
                    )
                }
            }

            // Effort & recovery, last seven days ending on the selected day.
            val week = (6 downTo 0).map { selectedDate.minusDays(it.toLong()) }
            val byKey = history.associateBy { it.day }
            val recSeries = week.map { byKey[it.toString()]?.recovery }
            // A day without an Effort draws as 0, so the line runs through every day (by the owner's choice).
            val effSeries = week.map { d ->
                UnitFormatter.effortValue(byKey[d.toString()]?.strain ?: effortFallback[d.toString()] ?: 0.0, effortScale)
            }
            val effMax = UnitFormatter.effortValue(100.0, effortScale)
            WxCard {
                WxCardHeader(uiString(R.string.wx_effort_and_recovery), uiString(R.string.wx_last_7_days))
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    WxLegend(Wx.recoveryColor(recovery), uiString(R.string.wx_recovery), recovery?.let { "${it.roundToInt()}%" } ?: "–")
                    WxLegend(Wx.effort, uiString(R.string.wx_effort),
                        effortStored?.let { UnitFormatter.effortDisplay(it, effortScale) } ?: "–")
                }
                Spacer(Modifier.height(12.dp))
                WxTwoLineChart(
                    a = WxSeries(recSeries, Wx.recoveryHigh, 0.0, 100.0, format = { "${it.roundToInt()}" },
                        pointColor = { Wx.recoveryColor(it) }),
                    b = WxSeries(effSeries, Wx.effort, 0.0, effMax, format = { String.format(Locale.US, "%.1f", it) }),
                    dayLabels = week.map { wxWeekdayShort(it) },
                    description = uiString(R.string.wx_effort_and_recovery_a11y),
                    axes = true,
                    dayNumbers = week.map { it.dayOfMonth },
                )
            }

            // Tonight's sleep: recommended bedtime on the left, the alarm on the right.
            // The next alarm that will actually fire, from the one resolver the Alarms screen shares.
            val alarmMin: Int? = nextWake?.minuteOfDay
            // Tonight's plan from the adaptive target (same resolver as the Alarms screen); the fixed
            // need when it is switched off or still loading.
            val sleepPlan = rememberWxSleepPlan(vm, logicalDayNow(), alarmMin ?: WX_DEFAULT_WAKE_MIN)
            val needMin = sleepPlan?.plan?.needMin ?: sleepNeedForDay(row, history.takeLast(30), emptyMap())
            val bedMin = sleepPlan?.plan?.bedMinute ?: wxBedtimeMinutes(needMin, alarmMin ?: WX_DEFAULT_WAKE_MIN)
            WxTonightCard(
                bedtime = wxClock(bedMin, is24h),
                need = wxHoursMinutes(needMin),
                alarm = alarmMin?.let { wxClock(it, is24h) },
                onAlarm = { onOpen(WxTodayTarget.Alarms) },
                details = sleepPlan?.let { wxPlanLines(it, is24h) }.orEmpty(),
            )

        }
    }
        if (pullState.progress > 0f || pullState.isRefreshing) {
            PullToRefreshContainer(state = pullState, modifier = Modifier.align(Alignment.TopCenter))
        }
    }
}

/**
 * The strap at a glance: a live heart-rate pill (opens Live), the history-sync badge (spinner while
 * offloading, a check with the last sync time otherwise, a warning on an error, a crossed-out link when
 * disconnected; tap to sync or reconnect) and the battery (opens Devices).
 */
@Composable
private fun WxStrapStatus(
    live: com.noop.ble.LiveState,
    is24h: Boolean,
    onLive: () -> Unit,
    onSync: () -> Unit,
    onBattery: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        // Live HR.
        Row(
            Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(Wx.cardRaised).clickable(onClick = onLive)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Favorite, contentDescription = uiString(R.string.wx_live), tint = Wx.heart, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
            Text(live.heartRate?.takeIf { live.connected }?.toString() ?: uiString(R.string.wx_live),
                style = WxType.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = Wx.text)
        }
        // Sync.
        // Only the offload itself counts as "syncing", as on the old Today. analyzingHistory is re-armed
        // after every committed chunk while the strap streams, so it reads as permanently busy.
        val syncing = live.backfilling
        val calculating = false
        Row(
            Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(Wx.cardRaised).clickable(onClick = onSync)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                !live.connected -> {
                    Icon(Icons.Filled.BluetoothDisabled, contentDescription = null, tint = Wx.textMuted, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(uiString(R.string.wx_connect), style = WxType.caption, color = Wx.textSoft)
                }
                syncing -> {
                    CircularProgressIndicator(Modifier.size(12.dp), color = Wx.effort, strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(uiString(R.string.wx_syncing), style = WxType.caption, color = Wx.textSoft)
                }
                calculating -> {
                    // The download is done; only scoring is running. Show when the strap last synced.
                    CircularProgressIndicator(Modifier.size(12.dp), color = Wx.recoveryHigh, strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    val at = live.lastSyncAt?.let {
                        val t = Instant.ofEpochSecond(if (it > 10_000_000_000L) it / 1000 else it).atZone(ZoneId.systemDefault())
                        wxClock(t.hour * 60 + t.minute, is24h)
                    }
                    Text(at ?: uiString(R.string.wx_calculating), style = WxType.caption, color = Wx.textSoft)
                }
                live.lastSyncError != null -> {
                    Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = Wx.recoveryMid, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(uiString(R.string.wx_sync_retry), style = WxType.caption, color = Wx.textSoft)
                }
                else -> {
                    Icon(Icons.Filled.CloudDone, contentDescription = null, tint = Wx.recoveryHigh, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    val at = live.lastSyncAt?.let {
                        val t = Instant.ofEpochSecond(if (it > 10_000_000_000L) it / 1000 else it).atZone(ZoneId.systemDefault())
                        wxClock(t.hour * 60 + t.minute, is24h)
                    }
                    Text(at ?: uiString(R.string.wx_sync_now), style = WxType.caption, color = Wx.textSoft)
                }
            }
        }
        // Battery.
        Row(
            Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(Wx.cardRaised).clickable(onClick = onBattery)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val pct = live.batteryPct?.takeIf { live.connected }
            if (live.charging == true) {
                Icon(Icons.Filled.BatteryChargingFull, contentDescription = null, tint = Wx.recoveryHigh, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(3.dp))
            } else {
                WxBatteryGlyph(pct)
                Spacer(Modifier.width(5.dp))
            }
            Text(pct?.let { "${it.roundToInt()}%" } ?: "–", style = WxType.caption, color = Wx.textSoft)
        }
    }
}

@Composable
private fun WxBatteryGlyph(pct: Double?) {
    val fill = ((pct ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
    val color = when {
        pct == null -> Wx.textDim
        pct < 20 -> Wx.recoveryLow
        pct < 40 -> Wx.recoveryMid
        else -> Wx.recoveryHigh
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(18.dp, 10.dp).clip(RoundedCornerShape(2.dp)).background(Wx.lineStrong).padding(1.5.dp)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(fill).clip(RoundedCornerShape(1.dp)).background(color))
        }
        Box(Modifier.size(2.dp, 4.dp).background(Wx.lineStrong))
    }
}

@Composable
private fun WxDial(
    label: String,
    fraction: Double?,
    color: Color,
    value: String,
    unit: String?,
    modifier: Modifier = Modifier,
    bandFrom: Double? = null,
    bandTo: Double? = null,
    onClick: () -> Unit,
) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        WxRing(fraction = fraction, color = color, size = 104.dp, stroke = 8.dp, bandFrom = bandFrom, bandTo = bandTo) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, style = WxType.dial.copy(fontSize = 34.sp), color = Wx.text)
                if (unit != null) Text(unit, style = WxType.dial.copy(fontSize = 18.sp), color = Wx.text,
                    modifier = Modifier.padding(bottom = 5.dp))
            }
        }
        // Room for the Effort target band, drawn just outside the ring; the same gap on every dial.
        Spacer(Modifier.height(14.dp))
        WxLabel(label)
    }
}

@Composable
private fun WxTonightCard(bedtime: String, need: String, alarm: String?, onAlarm: () -> Unit, details: List<String> = emptyList()) {
    var expanded by remember { mutableStateOf(false) }
    WxCard(background = Wx.sleepCardTop) {
        WxCardHeader(uiString(R.string.wx_tonights_sleep), labelColor = Wx.sleepSoft)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth()) {
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                    .then(if (details.isNotEmpty()) Modifier.clickable { expanded = !expanded } else Modifier)
                    .padding(end = 14.dp),
            ) {
                // Label starts on the same edge as the time under it; the icon follows the text.
                Row(Modifier.height(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(uiString(R.string.wx_recommended_bedtime), style = WxType.caption, color = Wx.textSoft)
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Filled.Bedtime, null, tint = Wx.sleepSoft, modifier = Modifier.size(14.dp))
                    if (details.isNotEmpty()) {
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                            contentDescription = uiString(if (expanded) R.string.wx_hide_details else R.string.wx_show_details),
                            tint = Wx.textMuted, modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Text(bedtime, style = WxType.number.copy(fontSize = 36.sp), color = Wx.text)
                Text(uiString(R.string.wx_for_full_sleep, need), style = WxType.caption, color = Wx.textMuted)
            }
            Box(Modifier.width(1.dp).height(72.dp).background(Wx.sleepDivider))
            // Tap the alarm time to open the Alarms screen.
            Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable(onClick = onAlarm).padding(start = 14.dp)) {
                Row(Modifier.height(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(uiString(R.string.wx_alarm), style = WxType.caption, color = Wx.textSoft)
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Filled.Alarm, null, tint = Wx.recoveryMid, modifier = Modifier.size(14.dp))
                }
                Text(alarm ?: uiString(R.string.wx_off), style = WxType.number.copy(fontSize = 36.sp),
                    color = if (alarm != null) Wx.text else Wx.textDim)
                Text(
                    uiString(if (alarm != null) R.string.wx_alarm_set else R.string.wx_no_alarm),
                    style = WxType.caption, color = if (alarm != null) Wx.textMuted else Wx.recoveryMid,
                )
            }
        }
        if (expanded && details.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Wx.sleepDivider))
            Spacer(Modifier.height(10.dp))
            details.forEachIndexed { i, line ->
                Text(line, style = WxType.caption.copy(fontSize = if (i == 0) 13.sp else 12.sp),
                    color = if (i == 0) Wx.textSoft else Wx.textMuted)
            }
        }
    }
}

/** The profile photo set in Settings, filling the round slot; a person glyph when none is set. */
@Composable
private fun ProfileAvatarOrInitials() {
    if (ProfileAvatarStore.bitmap != null) {
        ProfileAvatar(size = 40.dp, contentDescription = uiString(R.string.nav_settings))
    } else {
        Icon(Icons.Filled.Person, contentDescription = uiString(R.string.nav_settings),
            tint = Wx.textSoft, modifier = Modifier.size(22.dp))
    }
}

// MARK: - Tiles

internal data class WxTile(
    val metric: WxTrendMetric,
    val label: String,
    val value: String,
    val unit: String?,
    val delta: String?,
    val deltaColor: Color,
    val averageLine: String,
)

/**
 * Builds the six tiles. [higherIsBetter] decides the delta colour: green when today moved the good
 * way, muted when it did not move, amber otherwise.
 */
@Composable
private fun wxTiles(row: DailyMetric?, night: DailyMetric?, window: List<DailyMetric>, avgLabel: String): List<WxTile> {
    fun avg(sel: (DailyMetric) -> Double?): Double? {
        val xs = window.mapNotNull(sel)
        return if (xs.isEmpty()) null else xs.sum() / xs.size
    }
    fun tile(metric: WxTrendMetric, label: String, unit: String?, today: Double?, mean: Double?,
             higherIsBetter: Boolean?, fmt: (Double) -> String): WxTile {
        val d = if (today != null && mean != null) today - mean else null
        val good = when {
            d == null || higherIsBetter == null -> null
            abs(d) < 0.005 * (abs(mean ?: 1.0) + 1.0) -> null
            else -> (d > 0) == higherIsBetter
        }
        val deltaText = d?.let { (if (it >= 0) "▲ " else "▼ ") + fmt(abs(it)) }
        return WxTile(
            metric = metric, label = label, value = today?.let(fmt) ?: "–", unit = unit,
            delta = deltaText,
            deltaColor = when (good) { true -> Wx.recoveryHigh; false -> Wx.recoveryMid; null -> Wx.textMuted },
            averageLine = "$avgLabel " + (mean?.let { fmt(it) + (unit?.let { u -> " $u" } ?: "") } ?: "–"),
        )
    }
    val int0: (Double) -> String = { "${it.roundToInt()}" }
    val one: (Double) -> String = { String.format(Locale.US, "%.1f", it) }
    val thousands: (Double) -> String = { String.format(Locale.US, "%,d", it.roundToInt()) }
    return listOf(
        tile(WxTrendMetric.Hrv, uiString(R.string.wx_hrv), "ms", night?.avgHrv, avg { it.avgHrv }, true, int0),
        tile(WxTrendMetric.RestingHr, uiString(R.string.wx_resting_hr), "bpm", night?.restingHr?.toDouble(),
            avg { it.restingHr?.toDouble() }, false, int0),
        tile(WxTrendMetric.Respiratory, uiString(R.string.wx_resp_rate), "rpm", night?.respRateBpm, avg { it.respRateBpm }, null, one),
        tile(WxTrendMetric.SkinTemp, uiString(R.string.wx_skin_temp), "°C", night?.skinTempDevC, avg { it.skinTempDevC }, null) {
            (if (it >= 0) "+" else "") + String.format(Locale.US, "%.1f", it)
        },
        tile(WxTrendMetric.Steps, uiString(R.string.wx_steps), null, row?.steps?.toDouble(), avg { it.steps?.toDouble() }, true, thousands),
        tile(WxTrendMetric.Calories, uiString(R.string.wx_calories), "kcal", row?.activeKcalEst, avg { it.activeKcalEst }, null, thousands),
    )
}

// MARK: - Health Connect


// MARK: - Formatting

internal const val WX_DEFAULT_WAKE_MIN = 7 * 60
internal const val WX_SLEEP_LATENCY_MIN = 15

/** Recommended bedtime: the wake time minus tonight's sleep need and the usual time to fall asleep. */
internal fun wxBedtimeMinutes(needMin: Double, wakeMin: Int): Int =
    ((wakeMin - needMin.roundToInt() - WX_SLEEP_LATENCY_MIN) % 1440 + 1440) % 1440

internal fun wxClock(minutesOfDay: Int, is24h: Boolean): String {
    val m = ((minutesOfDay % 1440) + 1440) % 1440
    val h = m / 60; val mm = m % 60
    return if (is24h) String.format(Locale.US, "%02d:%02d", h, mm)
    else String.format(Locale.US, "%d:%02d %s", if (h % 12 == 0) 12 else h % 12, mm, if (h < 12) "AM" else "PM")
}

internal fun wxHoursMinutes(minutes: Double): String {
    val total = minutes.roundToInt().coerceAtLeast(0)
    return String.format(Locale.US, "%d:%02d", total / 60, total % 60)
}

internal fun wxWeekdayShort(d: LocalDate): String =
    d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()).take(2).replaceFirstChar { it.titlecase(Locale.getDefault()) }

internal fun wxWeekdayLong(d: LocalDate): String =
    d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())

internal fun wxShortDate(d: LocalDate): String =
    d.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))

internal fun wxSportName(sport: String): String =
    // "VirtualRide" and "virtual_ride" both read "Virtual ride".
    sport.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").replace('_', ' ').lowercase(Locale.getDefault())
        .replaceFirstChar { it.titlecase(Locale.getDefault()) }

/** A workout's title: the session's own name for an intervals.icu ride, else its sport. */
internal fun wxWorkoutTitle(w: WorkoutRow): String =
    w.notes?.takeIf { w.source == ICU_SOURCE && it.isNotBlank() } ?: wxSportName(w.sport)

private fun wxWorkoutSubtitle(w: WorkoutRow, is24h: Boolean): String {
    val zone = ZoneId.systemDefault()
    fun clock(ts: Long): String {
        val t = Instant.ofEpochSecond(ts).atZone(zone)
        return wxClock(t.hour * 60 + t.minute, is24h)
    }
    val hr = w.avgHr?.let { " · $it bpm" } ?: ""
    return "${clock(w.startTs)} – ${clock(w.endTs)}$hr"
}

@Composable
internal fun wxStressBand(level: Double?): String = when {
    level == null -> uiString(R.string.wx_no_data)
    level < 1.0 -> uiString(R.string.wx_low)
    level < 2.0 -> uiString(R.string.wx_medium)
    else -> uiString(R.string.wx_high)
}

/**
 * Effort for the past days of the week ending on [selected] that have no stored Effort, scored from the
 * stored heart rate the same way the engine scores a day (its method, HRmax and that day's resting HR).
 * A day with too little heart rate stays absent rather than getting a made-up number.
 */
@Composable
private fun rememberWxEffortFallback(vm: AppViewModel, days: List<com.noop.data.DailyMetric>, selected: LocalDate): Map<String, Double> {
    val ctx = LocalContext.current
    var out by remember { mutableStateOf<Map<String, Double>>(emptyMap()) }
    LaunchedEffect(days, selected) {
        val today = LocalDate.now()
        val byDay = days.associateBy { it.day }
        val missing = (0L..6L).map { selected.minusDays(it) }
            .filter { it.isBefore(today) && byDay[it.toString()]?.strain == null && it.toString() !in out }
        if (missing.isEmpty()) return@LaunchedEffect
        val found = withContext(kotlinx.coroutines.Dispatchers.Default) {
            val profile = ProfileStore.from(ctx)
            val hrMax = com.noop.analytics.StrainScorer.effortHRmax(
                profile.hrMaxOverride.takeIf { it > 0 }?.toDouble(), profile.age.toDouble()).first
            val method = NoopPrefs.effortMethod(ctx)
            val zone = ZoneId.systemDefault()
            missing.mapNotNull { d ->
                runCatching {
                    val from = d.atStartOfDay(zone).toEpochSecond()
                    val to = d.plusDays(1).atStartOfDay(zone).toEpochSecond()
                    val hr = vm.repo.hrSamplesUnion(vm.activeStrapId, from, to, 200_000)
                    if (hr.size < com.noop.analytics.StrainScorer.minReadings) return@runCatching null
                    val rest = byDay[d.toString()]?.restingHr?.toDouble() ?: com.noop.analytics.StrainScorer.defaultRestingHR
                    com.noop.analytics.StrainScorer.strain(hr, maxHR = hrMax, restingHR = rest, method = method, sex = profile.sex)
                        ?.let { d.toString() to it }
                }.getOrNull()
            }.toMap()
        }
        if (found.isNotEmpty()) {
            // Rare-event evidence: a stored day without its Effort is the bug this net hides.
            runCatching {
                vm.ble.externalLog("wx effort fallback days=" + found.entries.joinToString(",") {
                    "${it.key}:${String.format(java.util.Locale.US, "%.1f", it.value)}" } + " (stored row had no strain)")
            }
            out = out + found
        }
    }
    return out
}
