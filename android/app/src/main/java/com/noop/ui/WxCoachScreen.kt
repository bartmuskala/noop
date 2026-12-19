package com.noop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.noop.R
import com.noop.ai.ChatMsg

// MARK: - Wx Coach (fork)
//
// The coach conversation in the Wx look: a plain header (back · COACH · settings), the transcript as a
// list that keeps the latest reply in view, and the composer docked at the bottom above the keyboard.
// Same CoachViewModel and the same once-per-open work as the classic screen (handoff, restore, brief).

@Composable
internal fun WxCoachScreen(
    vm: CoachViewModel = viewModel(),
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val keyVersion by vm.keyVersion.collectAsStateWithLifecycle()
    val provider by vm.provider.collectAsStateWithLifecycle()
    val customConnected by vm.customConnected.collectAsStateWithLifecycle()
    val model by vm.model.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val configured = remember(keyVersion, provider, customConnected) { vm.isConfigured(context) }
    var showClearConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(configured) {
        val handed = CoachHandoff.consume()
        if (handed != null && configured) vm.send(context, handed)
    }

    Column(Modifier.fillMaxSize().background(Wx.canvas).imePadding()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, uiString(R.string.wx_back), tint = Wx.text)
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(uiString(R.string.wx_coach_title).uppercase(), style = WxType.title, color = Wx.text, textAlign = TextAlign.Center)
                if (configured) {
                    Text("${provider.displayName} · $model", style = WxType.caption, color = Wx.textMuted,
                        textAlign = TextAlign.Center, maxLines = 1)
                }
            }
            if (configured && messages.isNotEmpty()) {
                IconButton(onClick = { showClearConfirm = true }) {
                    Icon(Icons.Filled.DeleteOutline, stringResource(R.string.coach_clear_action), tint = Wx.textMuted)
                }
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Filled.Tune, uiString(R.string.coach_settings), tint = Wx.textMuted)
            }
        }
        if (showClearConfirm) {
            AlertDialog(
                onDismissRequest = { showClearConfirm = false },
                containerColor = Wx.cardRaised,
                title = { Text(stringResource(R.string.coach_clear_conversation_confirm), color = Wx.text) },
                text = { Text(stringResource(R.string.coach_clear_conversation_message), color = Wx.textSoft) },
                confirmButton = {
                    TextButton(onClick = { vm.clearConversation(); showClearConfirm = false }) {
                        Text(stringResource(R.string.coach_clear_action), color = Wx.recoveryLow)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showClearConfirm = false }) {
                        Text(stringResource(R.string.l10n_coach_screen_cancel_77dfd213), color = Wx.textMuted)
                    }
                },
            )
        }
        if (!configured) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = Wx.gutter)
                    .padding(bottom = BottomBarStyleStore.barHeightForContent() + 24.dp),
                verticalArrangement = Arrangement.spacedBy(Wx.gap),
            ) {
                Text(uiString(R.string.wx_coach_intro), style = WxType.body, color = Wx.textSoft)
                CoachSetup(vm = vm)
            }
        } else {
            WxCoachChat(vm)
        }
    }
}

@Composable
private fun WxCoachChat(vm: CoachViewModel) {
    val context = LocalContext.current
    val messages by vm.messages.collectAsStateWithLifecycle()
    val sending by vm.sending.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val keyRejected by vm.keyRejected.collectAsStateWithLifecycle()
    val provider by vm.provider.collectAsStateWithLifecycle()
    val suggestions by vm.suggestions.collectAsStateWithLifecycle()
    val draftPrefs = remember { context.getSharedPreferences("noop_coach_draft", android.content.Context.MODE_PRIVATE) }
    var input by remember { mutableStateOf(draftPrefs.getString("draft", "") ?: "") }
    val list = rememberLazyListState()

    LaunchedEffect(messages.isEmpty()) { if (messages.isEmpty()) vm.refreshSuggestions() }
    LaunchedEffect(Unit) {
        vm.loadPersistedMessagesIfNeeded()
        vm.retireStaleConversationIfNeeded()
        vm.consumeScheduledBriefIfAny(context)
    }
    // Keep the newest message (or the thinking line) in view.
    val rows = messages.size + (if (sending) 1 else 0)
    LaunchedEffect(rows) { if (rows > 0) list.animateScrollToItem(rows - 1) }

    fun pick(p: String) { input = p; draftPrefs.edit().putString("draft", p).apply() }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = Wx.gutter, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (messages.isEmpty()) {
                item { WxCoachEmpty(suggestions, ::pick) }
            } else {
                items(messages) { msg -> WxCoachBubble(msg, vm) }
                if (sending) item { WxCoachThinking() }
                if (!sending && messages.last().role == "assistant") {
                    item { WxCoachChips(vm.followUpSuggestions, ::pick) }
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().background(Wx.canvas)
                .padding(horizontal = Wx.gutter)
                .padding(top = 6.dp, bottom = BottomBarStyleStore.barHeightForContent() + 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val errorMsg = error
            if (errorMsg != null) Text(errorMsg, style = WxType.caption, color = Wx.recoveryLow)
            if (keyRejected) Text(uiString(R.string.coach_key_rejected_hint), style = WxType.caption, color = Wx.textMuted)
            MicComposerRow(
                input = input,
                onInputChange = {
                    input = it
                    draftPrefs.edit().putString("draft", it).apply()
                    if (error != null) vm.clearError()
                },
                sending = sending,
                onSend = {
                    vm.send(context, input)
                    input = ""
                    draftPrefs.edit().remove("draft").apply()
                },
            )
            Text(
                uiString(if (provider == com.noop.ai.AiProvider.CUSTOM) R.string.wx_coach_privacy_local else R.string.wx_coach_privacy),
                style = WxType.caption, color = Wx.textDim,
            )
        }
    }
}

@Composable
private fun WxCoachEmpty(suggestions: List<String>, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(56.dp).clip(CircleShape).background(Wx.effort.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.AutoAwesome, null, tint = Wx.effort, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text(uiString(R.string.wx_coach_empty_title), style = WxType.bodyStrong, color = Wx.text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(uiString(R.string.wx_coach_intro), style = WxType.caption, color = Wx.textMuted, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        WxCoachChips(suggestions, onPick)
    }
}

@Composable
private fun WxCoachChips(prompts: List<String>, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        prompts.forEach { p ->
            Text(
                p, style = WxType.body, color = Wx.textSoft,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Wx.card)
                    .border(1.dp, Wx.line, RoundedCornerShape(14.dp))
                    .clickable { onPick(p) }.padding(horizontal = 14.dp, vertical = 11.dp),
            )
        }
    }
}

@Composable
private fun WxCoachThinking() {
    Row(
        Modifier.clip(RoundedCornerShape(16.dp)).background(Wx.card).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(14.dp), color = Wx.effort, strokeWidth = 2.dp)
        Spacer(Modifier.size(8.dp))
        Text(uiString(R.string.l10n_coach_screen_thinking_a60d9c9c), style = WxType.caption, color = Wx.textMuted)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WxCoachBubble(msg: ChatMsg, vm: CoachViewModel) {
    val isUser = msg.role == "user"
    val context = LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var menu by remember { mutableStateOf(false) }
    val shape = if (isUser) RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp) else RoundedCornerShape(18.dp, 18.dp, 18.dp, 4.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
        Box(
            Modifier.widthIn(max = 320.dp).clip(shape)
                .background(if (isUser) Wx.effort.copy(alpha = 0.22f) else Wx.card)
                .then(if (isUser) Modifier else Modifier.combinedClickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null,
                    onClick = {}, onLongClick = { menu = true },
                ))
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            if (isUser) Text(msg.text, style = WxType.body, color = Wx.text)
            else CoachMarkdown(msg.text, color = Wx.text)
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.coach_copy_action)) }, onClick = {
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(msg.text)); menu = false
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.coach_share_action)) }, onClick = {
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, msg.text)
                    }
                    context.startActivity(android.content.Intent.createChooser(send, null)); menu = false
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.coach_save_to_journal)) }, onClick = {
                    vm.saveAdviceToJournal(msg.text); menu = false
                })
            }
        }
    }
}

/** The round chat button every page carries, bottom right above the bar. */
@Composable
internal fun WxCoachFab(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.size(52.dp).clip(CircleShape).background(Wx.effort)
            .clickable(onClickLabel = uiString(R.string.wx_coach_open)) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.AutoMirrored.Filled.Chat,
            contentDescription = uiString(R.string.wx_coach_open), tint = Wx.canvas, modifier = Modifier.size(24.dp),
        )
    }
}
