package com.noop.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.R
import com.noop.intervals.IntervalsKeyStore
import com.noop.intervals.IntervalsSync
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/**
 * Connect the opt-in intervals.icu link (fork): athlete ID and personal API key (from intervals.icu,
 * Settings → Developer settings), a test-and-sync button that reports the real outcome, and a
 * disconnect that deletes the key and everything synced.
 */
@Composable
internal fun WxIntervalsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by IntervalsSync.status.collectAsStateWithLifecycle()
    var connected by remember { mutableStateOf(IntervalsKeyStore.enabled(ctx) && IntervalsKeyStore.hasKey(ctx)) }
    var athlete by remember { mutableStateOf(IntervalsKeyStore.athleteId(ctx).takeIf { it != "0" }.orEmpty()) }
    var key by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { IntervalsSync.refreshCounts(ctx) }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Wx.text, unfocusedTextColor = Wx.text,
        focusedBorderColor = Wx.effort, unfocusedBorderColor = Wx.lineStrong,
        focusedLabelColor = Wx.effort, unfocusedLabelColor = Wx.textMuted, cursorColor = Wx.effort,
    )
    WxPage(title = uiString(R.string.wx_intervals_icu), onBack = onBack) {
        WxCard {
            Text(uiString(R.string.wx_icu_intro), style = WxType.body, color = Wx.textSoft)
            Spacer(Modifier.height(8.dp))
            Text(uiString(R.string.wx_icu_privacy), style = WxType.caption, color = Wx.textMuted)
        }
        WxCard {
            if (!connected) {
                OutlinedTextField(athlete, { athlete = it }, label = { Text(uiString(R.string.wx_icu_athlete)) },
                    singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(key, { key = it }, label = { Text(uiString(R.string.wx_icu_key)) },
                    singleLine = true, colors = fieldColors, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Text(uiString(R.string.wx_icu_where), style = WxType.caption, color = Wx.textMuted)
                Spacer(Modifier.height(12.dp))
                WxButton(uiString(R.string.wx_icu_connect), onClick = {
                    if (key.isBlank()) return@WxButton
                    IntervalsKeyStore.save(ctx, athlete.ifBlank { "0" }, key)
                    scope.launch {
                        if (IntervalsSync.sync(ctx)) { connected = true; key = "" }
                        else IntervalsKeyStore.disconnect(ctx) // a refused key is not kept
                    }
                })
            } else {
                WxCardHeader(uiString(R.string.wx_icu_connected), IntervalsKeyStore.athleteId(ctx))
                Spacer(Modifier.height(10.dp))
                val last = status.lastSync.takeIf { it > 0 }?.let {
                    val t = Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())
                    "${wxShortDate(t.toLocalDate())} %02d:%02d".format(t.hour, t.minute)
                } ?: "–"
                Text(uiString(R.string.wx_icu_status, last, status.activities, status.planned), style = WxType.caption, color = Wx.textSoft)
                Spacer(Modifier.height(12.dp))
                WxButton(uiString(if (status.running) R.string.wx_icu_syncing else R.string.wx_icu_sync_now),
                    onClick = { scope.launch { IntervalsSync.sync(ctx) } })
                Spacer(Modifier.height(4.dp))
                WxLinkRow(uiString(R.string.wx_icu_disconnect)) {
                    IntervalsKeyStore.disconnect(ctx); connected = false; IntervalsSync.refreshCounts(ctx)
                }
            }
            status.error?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, style = WxType.caption, color = Wx.recoveryLow)
            }
        }
        if (connected) WxTrainingPeaksCard()
        if (connected) WxJoinCard()
    }
}

/**
 * The TrainingPeaks → intervals.icu plan bridge: paste the browser cookie, sync now, see the last
 * result, or remove the cookie. Runs by itself when the app opens, at most every three hours.
 */
@Composable
private fun WxTrainingPeaksCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tp by com.noop.intervals.TpSync.status.collectAsStateWithLifecycle()
    var has by remember { mutableStateOf(com.noop.intervals.TpKeyStore.cookie(ctx) != null) }
    var cookie by remember { mutableStateOf("") }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Wx.text, unfocusedTextColor = Wx.text,
        focusedBorderColor = Wx.effort, unfocusedBorderColor = Wx.lineStrong,
        focusedLabelColor = Wx.effort, unfocusedLabelColor = Wx.textMuted, cursorColor = Wx.effort,
    )
    WxCard {
        WxCardHeader(uiString(R.string.wx_tp_title))
        Spacer(Modifier.height(8.dp))
        Text(uiString(R.string.wx_tp_intro), style = WxType.caption, color = Wx.textSoft)
        Spacer(Modifier.height(10.dp))
        if (!has) {
            OutlinedTextField(cookie, { cookie = it }, label = { Text(uiString(R.string.wx_tp_cookie)) },
                singleLine = true, colors = fieldColors, visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            Text(uiString(R.string.wx_tp_where), style = WxType.caption, color = Wx.textMuted)
            Spacer(Modifier.height(12.dp))
            WxButton(uiString(R.string.wx_tp_connect), onClick = {
                if (cookie.isBlank()) return@WxButton
                com.noop.intervals.TpKeyStore.save(ctx, cookie)
                scope.launch {
                    if (com.noop.intervals.TpSync.run(ctx)) { has = true; cookie = "" }
                    else if (com.noop.intervals.TpSync.status.value.line?.contains("cookie", ignoreCase = true) == true) {
                        com.noop.intervals.TpKeyStore.clear(ctx)
                    } else has = true
                }
            })
        } else {
            val last = com.noop.intervals.TpKeyStore.lastRun(ctx).takeIf { it > 0 }?.let {
                val t = Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())
                "${wxShortDate(t.toLocalDate())} %02d:%02d".format(t.hour, t.minute)
            } ?: "–"
            Text(uiString(R.string.wx_tp_last, last), style = WxType.caption, color = Wx.textSoft)
            WxButton(uiString(if (tp.running) R.string.wx_icu_syncing else R.string.wx_icu_sync_now),
                onClick = { scope.launch { com.noop.intervals.TpSync.run(ctx) } })
            Spacer(Modifier.height(4.dp))
            WxLinkRow(uiString(R.string.wx_tp_remove)) { com.noop.intervals.TpKeyStore.clear(ctx); has = false }
        }
        (tp.line ?: com.noop.intervals.TpKeyStore.lastLine(ctx))?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = WxType.caption, color = if (tp.error) Wx.recoveryLow else Wx.textMuted)
        }
    }
}

/**
 * The JOIN → intervals.icu plan bridge: connect once by approving a sign-in link in the JOIN account
 * (the planner's own device sign-in), then the next 14 days of the JOIN plan mirror on every open.
 */
@Composable
private fun WxJoinCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by com.noop.intervals.JoinSync.status.collectAsStateWithLifecycle()
    var has by remember { mutableStateOf(com.noop.intervals.JoinKeyStore.sid(ctx) != null) }
    var waiting by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    WxCard {
        WxCardHeader(uiString(R.string.wx_join_title))
        Spacer(Modifier.height(8.dp))
        Text(uiString(R.string.wx_join_intro), style = WxType.caption, color = Wx.textSoft)
        Spacer(Modifier.height(10.dp))
        if (!has) {
            WxButton(uiString(if (waiting) R.string.wx_join_waiting else R.string.wx_join_connect), onClick = {
                if (waiting) return@WxButton
                waiting = true; message = null
                scope.launch {
                    val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching {
                            val client = com.noop.intervals.JoinClient()
                            val code = client.initialize()
                            // Approve in the JOIN account: the link opens the JOIN sign-in page.
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                runCatching {
                                    ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse(code.verifyUrl)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                                }
                            }
                            var sid: String? = null
                            val until = System.currentTimeMillis() + 10 * 60_000L
                            while (sid == null && System.currentTimeMillis() < until) {
                                kotlinx.coroutines.delay(4_000)
                                sid = client.poll(code.deviceCode)
                            }
                            sid ?: throw com.noop.intervals.JoinException("No approval within 10 minutes. Start again.")
                        }
                    }
                    waiting = false
                    res.onSuccess { sid ->
                        com.noop.intervals.JoinKeyStore.save(ctx, sid); has = true
                        com.noop.intervals.JoinSync.run(ctx)
                    }.onFailure { message = it.message }
                }
            })
        } else {
            val last = com.noop.intervals.JoinKeyStore.lastRun(ctx).takeIf { it > 0 }?.let {
                val t = Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())
                "${wxShortDate(t.toLocalDate())} %02d:%02d".format(t.hour, t.minute)
            } ?: "–"
            Text(uiString(R.string.wx_tp_last, last), style = WxType.caption, color = Wx.textSoft)
            WxButton(uiString(if (st.running) R.string.wx_icu_syncing else R.string.wx_icu_sync_now),
                onClick = { scope.launch { com.noop.intervals.JoinSync.run(ctx) } })
            Spacer(Modifier.height(4.dp))
            WxLinkRow(uiString(R.string.wx_join_remove)) { com.noop.intervals.JoinKeyStore.clear(ctx); has = false }
        }
        (message ?: st.line ?: com.noop.intervals.JoinKeyStore.lastLine(ctx))?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = WxType.caption, color = if (message != null || st.error) Wx.recoveryLow else Wx.textMuted)
        }
    }
}
