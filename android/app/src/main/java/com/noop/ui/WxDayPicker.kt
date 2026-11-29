package com.noop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.noop.R
import com.noop.data.DailyMetric
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle as JTextStyle
import java.util.Locale

// MARK: - Day picker for Today (fork)
//
// Tapping the day label on Today opens a month calendar so an earlier day is one tap away instead of
// one arrow press per day. Each day is filled with its recovery colour; a day without a recovery shows
// a small dot. Days after [today] and months before the first stored day are not reachable.

@Composable
fun WxDayPickerDialog(
    days: List<DailyMetric>,
    today: LocalDate,
    selected: LocalDate,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val recoveryByDay = remember(days) { days.mapNotNull { d -> d.recovery?.let { d.day to it } }.toMap() }
    val firstMonth = remember(days) {
        days.minOfOrNull { it.day }?.let { runCatching { YearMonth.from(LocalDate.parse(it)) }.getOrNull() }
            ?: YearMonth.from(today)
    }
    val lastMonth = YearMonth.from(today)
    var month by remember { mutableStateOf(YearMonth.from(selected)) }
    val canBack = month.isAfter(firstMonth)
    val canFwd = month.isBefore(lastMonth)

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(Wx.cardRadius)).background(Wx.card)
                .padding(horizontal = 12.dp, vertical = 14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (canBack) month = month.minusMonths(1) }, enabled = canBack) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, uiString(R.string.wx_prev_month),
                        tint = if (canBack) Wx.text else Wx.lineStrong)
                }
                Text(
                    month.month.getDisplayName(JTextStyle.FULL_STANDALONE, Locale.getDefault())
                        .replaceFirstChar { it.titlecase(Locale.getDefault()) } + " " + month.year,
                    style = WxType.title, color = Wx.text, textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { if (canFwd) month = month.plusMonths(1) }, enabled = canFwd) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, uiString(R.string.wx_next_month),
                        tint = if (canFwd) Wx.text else Wx.lineStrong)
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth()) {
                for (i in 0 until 7) {
                    Text(DayOfWeek.of(i + 1).getDisplayName(JTextStyle.NARROW, Locale.getDefault()),
                        style = WxType.caption.copy(fontSize = 11.sp), color = Wx.textDim,
                        textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(4.dp))
            val swipe = with(LocalDensity.current) { 56.dp.toPx() }
            Column(Modifier.fillMaxWidth().pointerInput(month, canBack, canFwd) {
                var dx = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dx = 0f },
                    onDragEnd = {
                        if (dx > swipe && canBack) month = month.minusMonths(1)
                        else if (dx < -swipe && canFwd) month = month.plusMonths(1)
                    },
                    onHorizontalDrag = { change, amount -> dx += amount; change.consume() },
                )
            }) {
                val first = month.atDay(1)
                val lead = first.dayOfWeek.value - 1 // Monday-first grid
                val cells = lead + month.lengthOfMonth()
                val weeks = (cells + 6) / 7
                for (w in 0 until weeks) {
                    Row(Modifier.fillMaxWidth()) {
                        for (i in 0 until 7) {
                            val index = w * 7 + i - lead
                            if (index < 0 || index >= month.lengthOfMonth()) {
                                Box(Modifier.weight(1f).aspectRatio(1f)); continue
                            }
                            val d = first.plusDays(index.toLong())
                            val future = d.isAfter(today)
                            val rec = recoveryByDay[d.toString()]
                            Box(
                                Modifier.weight(1f).aspectRatio(1f).padding(3.dp).clip(CircleShape)
                                    .then(if (future) Modifier else Modifier.clickable { onPick(d) }),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (rec != null && !future) {
                                    Box(Modifier.matchParentSize().background(Wx.recoveryColor(rec).copy(alpha = 0.85f), CircleShape))
                                }
                                if (d == selected) Box(Modifier.matchParentSize().border(2.dp, Wx.text, CircleShape))
                                else if (d == today) Box(Modifier.matchParentSize().border(1.dp, Wx.textMuted, CircleShape))
                                Text(
                                    "${d.dayOfMonth}",
                                    style = WxType.caption.copy(fontSize = 13.sp),
                                    color = when {
                                        future -> Wx.lineStrong
                                        rec != null -> Wx.canvas
                                        else -> Wx.textMuted
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
