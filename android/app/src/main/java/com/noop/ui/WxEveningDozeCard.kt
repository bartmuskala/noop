package com.noop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.noop.R
import com.noop.analytics.EveningDoze
import java.time.Instant
import java.time.ZoneId

/**
 * Fork: the couch doze [EveningDoze] left out right before this night, if any, with the choice to count
 * it after all ("I was asleep") or to agree and stop asking.
 */
@Composable
internal fun WxEveningDozeCard(vm: AppViewModel, nightStart: Long, nightEnd: Long, is24h: Boolean) {
    val context = LocalContext.current
    var handled by remember(nightStart) { mutableStateOf(false) }
    val doze = remember(nightStart, nightEnd) {
        val dismissed = EveningDozePrefs.dismissed(context)
        EveningDoze.recent.values
            .filter { EveningDoze.key(it.start) !in dismissed && EveningDoze.key(it.start) !in EveningDoze.confirmed }
            .filter { it.start < nightStart && it.end <= nightStart + 60 && nightStart - it.end <= 3 * 3600 }
            .maxByOrNull { it.end }
    } ?: return
    if (handled) return
    val z = ZoneId.systemDefault()
    fun c(ts: Long) = Instant.ofEpochSecond(ts).atZone(z).let { wxClock(it.hour * 60 + it.minute, is24h) }
    WxCard(padding = 16.dp) {
        WxLabel(uiString(R.string.wx_doze_title))
        Spacer(Modifier.height(6.dp))
        Text(uiString(R.string.wx_doze_body, c(doze.start), c(doze.end)), style = WxType.body, color = Wx.textSoft)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { handled = true; vm.confirmEveningDoze(doze.start) }) {
                Text(uiString(R.string.wx_doze_confirm), style = WxType.bodyStrong, color = Wx.sleep)
            }
            TextButton(onClick = { handled = true; vm.dismissEveningDoze(doze.start) }) {
                Text(uiString(R.string.wx_doze_dismiss), style = WxType.bodyStrong, color = Wx.textMuted)
            }
        }
    }
}
