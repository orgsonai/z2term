package com.zerotoship.z2term.ui.settings

import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zerotoship.z2term.R
import com.zerotoship.z2term.automation.UiBridge
import com.zerotoship.z2term.automation.UiBridgePolicy
import com.zerotoship.z2term.automation.UiBridgePolicy.Level
import com.zerotoship.z2term.automation.FoldedQuestion
import com.zerotoship.z2term.automation.MacroUnverifiable
import com.zerotoship.z2term.automation.SerialAccess
import com.zerotoship.z2term.automation.UiBridgeSettings
import com.zerotoship.z2term.edge.AndroidActions
import com.zerotoship.z2term.edge.AppPickerActivity
import com.zerotoship.z2term.ui.components.ConfirmDialog
import com.zerotoship.z2term.ui.theme.ZtsBgCard
import com.zerotoship.z2term.ui.theme.ZtsBgPrimary
import com.zerotoship.z2term.ui.theme.ZtsBorder
import com.zerotoship.z2term.ui.theme.ZtsError
import com.zerotoship.z2term.ui.theme.ZtsGreen
import com.zerotoship.z2term.ui.theme.ZtsTextPrimary
import com.zerotoship.z2term.ui.theme.ZtsTextSecondary
import com.zerotoship.z2term.ui.theme.ZtsWarning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * コマンド一覧 → 自動化 → AI 操作。`z2-ui` の許可を決める画面 (設計は docs/ja/AI-BRIDGE.md)。
 *
 * ⚠ ここで変えた許可は**承認なしで**反映する (人が自分で操作しているため)。AI が `z2-ui allow` で
 * 広げるときだけ通知で承認を取る ([UiBridge])。
 */
@Composable
fun UiBridgeBody() {
    val context = LocalContext.current
    val app = context.applicationContext
    val settings = remember { UiBridgeSettings(app) }
    val scope = rememberCoroutineScope()
    // 一覧から外す確認を出しているアプリ。null なら出していない。
    var pendingRemove by remember { mutableStateOf<String?>(null) }
    // CLI からの変更 (承認後の allow・通知の停止) も開いたまま反映する。
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(settings) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> tick++ }
        settings.prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { settings.prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val enabled = remember(tick) { settings.enabled }
    val stopped = remember(tick) { settings.stopped }
    val levels = remember(tick) { settings.levels() }
    val minutes = remember(tick) { settings.grantMinutes }
    val strictSettle = remember(tick) { settings.strictSettle }
    val showTrail = remember(tick) { settings.showTrail }
    val showBar = remember(tick) { settings.showBar }
    var confirmIrreversible by remember(tick) { mutableStateOf(settings.confirmIrreversible) }
    var macroUnverifiable by remember(tick) { mutableStateOf(settings.macroUnverifiable) }
    var foldedQuestion by remember(tick) { mutableStateOf(settings.foldedQuestion) }
    val lastConnect = remember(tick) { settings.mcpLastConnect }
    val serialAccess = remember(tick) { settings.serialAccess }
    var editingGrant by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(UiBridge.isPaused) }

    McpRegisterBlock(lastConnect)

    Text(stringResource(R.string.ui_bridge_title), color = ZtsGreen, fontSize = 18.sp,
        fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
    ToggleRow(
        title = stringResource(R.string.ui_bridge_enable),
        desc = stringResource(R.string.ui_bridge_desc),
        checked = enabled,
        onChange = { on ->
            settings.enabled = on
            if (!on) UiBridge.disabled(app)
        }
    )
    if (stopped) HintBox(stringResource(R.string.ui_bridge_stopped_note))
    if (enabled && paused) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.ui_bridge_paused_note), color = ZtsWarning, fontSize = 11.sp,
                fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
            PillButton(label = stringResource(R.string.ui_bridge_resume), accent = true) {
                UiBridge.resume(app); paused = false
            }
        }
    }
    if (!AndroidActions.connected()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.ui_bridge_accessibility_needed), color = ZtsWarning, fontSize = 11.sp,
                fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
            PillButton(label = stringResource(R.string.ui_bridge_open_accessibility)) {
                runCatching { AndroidActions.command(context, listOf("permission")) }
            }
        }
    }

    SectionTitle(stringResource(R.string.ui_bridge_default_apps))
    LevelChoice(levels[UiBridgePolicy.DEFAULT_PATTERN] ?: UiBridgePolicy.DEFAULT_LEVEL) {
        settings.setLevel(UiBridgePolicy.DEFAULT_PATTERN, it)
    }

    SectionTitle(stringResource(R.string.ui_bridge_apps_title))
    pendingRemove?.let { pkg ->
        ConfirmDialog(
            title = stringResource(R.string.ui_bridge_remove_app_title),
            message = stringResource(R.string.ui_bridge_remove_app_msg, UiBridge.label(app, pkg)),
            confirmLabel = stringResource(R.string.ui_bridge_remove_app),
            confirmColor = ZtsError,
            onConfirm = {
                pendingRemove = null
                settings.setLevel(pkg, null)
            },
            onCancel = { pendingRemove = null },
        )
    }
    levels.filterKeys { it != UiBridgePolicy.DEFAULT_PATTERN }.toSortedMap().forEach { (pkg, level) ->
        key(pkg) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ZtsBgCard)
                    .border(1.dp, ZtsBorder, RoundedCornerShape(8.dp)).padding(start = 10.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(UiBridge.label(app, pkg), color = ZtsTextPrimary, fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(pkg, color = ZtsTextSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    // ✕ は確認してから外す (1.1.118・利用者の要望「✕ で消すものは全部確認」)。
                    IconCell(label = "✕", danger = true) { pendingRemove = pkg }
                }
                LevelChoice(level) { settings.setLevel(pkg, it) }
            }
        }
    }
    PillButton(label = stringResource(R.string.ui_bridge_add_app)) {
        scope.launch {
            val pkg = withContext(Dispatchers.IO) { runCatching { AppPickerActivity.pick(app) }.getOrNull() }
                ?: return@launch
            // 常に断る画面は一覧に足しても意味が無いので足さない (段階を変えても効かず、誤解を生む)。
            if (pkg !in UiBridge.protectedPackages(app) && pkg !in settings.levels())
                settings.setLevel(pkg, Level.ASK)
        }
    }

    // 「動きが止まったか」の判定 (1.0.44)。一部がずっと動いている画面で待たされるときに切る。
    ToggleRow(
        title = stringResource(R.string.ui_bridge_strict_settle),
        desc = stringResource(R.string.ui_bridge_strict_settle_desc),
        checked = strictSettle,
        onChange = { settings.strictSettle = it }
    )

    // 送信・投稿・購入・削除などの名前のボタンは、「確認なし」でも毎回聞く (1.2.67・既定 ON)。
    ToggleRow(
        title = stringResource(R.string.ui_bridge_confirm_irreversible),
        desc = stringResource(R.string.ui_bridge_confirm_irreversible_desc),
        checked = confirmIrreversible,
        onChange = { settings.confirmIrreversible = it; confirmIrreversible = it }
    )

    // z2-ui run で AI が動かすマクロに、名前で確かめられない押し方 (座標など) があるとき (1.2.69・利用者の要望)。
    Text(stringResource(R.string.ui_bridge_macro_unverifiable_title), color = ZtsTextPrimary, fontSize = 13.sp,
        fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 6.dp))
    Text(stringResource(R.string.ui_bridge_macro_unverifiable_desc), color = ZtsTextSecondary, fontSize = 11.sp,
        fontFamily = FontFamily.Monospace)
    Choice(
        options = listOf(
            MacroUnverifiable.ASK to stringResource(R.string.ui_bridge_macro_unverifiable_ask),
            MacroUnverifiable.RUN to stringResource(R.string.ui_bridge_macro_unverifiable_run),
            MacroUnverifiable.REFUSE to stringResource(R.string.ui_bridge_macro_unverifiable_refuse),
        ),
        selected = macroUnverifiable,
        onSelect = { settings.macroUnverifiable = it; macroUnverifiable = it },
    )

    // AI の操作中、操作先の上に ‖ と ■ の帯を出す (1.0.102)。通知欄まで指が届かないときの非常停止。
    ToggleRow(
        title = stringResource(R.string.ui_bridge_show_bar),
        desc = stringResource(R.string.ui_bridge_show_bar_desc),
        checked = showBar,
        onChange = { settings.showBar = it; UiBridge.barChanged(context) }
    )

    // 帯を畳んでいる間に問い・確認が来たとき (1.2.71・利用者の要望)。帯を出すときだけ意味がある。
    if (showBar) {
        Text(stringResource(R.string.ui_bridge_folded_question_title), color = ZtsTextPrimary, fontSize = 13.sp,
            fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 6.dp))
        Text(stringResource(R.string.ui_bridge_folded_question_desc), color = ZtsTextSecondary, fontSize = 11.sp,
            fontFamily = FontFamily.Monospace)
        Choice(
            options = listOf(
                FoldedQuestion.OPEN to stringResource(R.string.ui_bridge_folded_question_open),
                FoldedQuestion.MARK to stringResource(R.string.ui_bridge_folded_question_mark),
                FoldedQuestion.HIDE to stringResource(R.string.ui_bridge_folded_question_hide),
            ),
            selected = foldedQuestion,
            onSelect = { settings.foldedQuestion = it; foldedQuestion = it; UiBridge.barChanged(context) },
        )
    }

    // AI の指の軌跡を画面に描く (1.0.46)。AI が撮る画像には写さない。
    ToggleRow(
        title = stringResource(R.string.ui_bridge_show_trail),
        desc = stringResource(R.string.ui_bridge_show_trail_desc),
        checked = showTrail,
        onChange = { settings.showTrail = it }
    )

    // まとめて許可する時間。見出しの長押しで 61 分以上を入れられる (裏設定: UiBridgePolicy.GRANT_MAX_MINUTES)。
    Text(
        stringResource(R.string.ui_bridge_grant_title), color = ZtsTextSecondary, fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier.padding(top = 6.dp).pointerInput(Unit) { detectTapGestures(onLongPress = { editingGrant = true }) }
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Slider(
            value = minutes.coerceAtMost(UiBridgePolicy.GRANT_SLIDER_MAX).toFloat(),
            onValueChange = { settings.grantMinutes = it.toInt() },
            valueRange = 1f..UiBridgePolicy.GRANT_SLIDER_MAX.toFloat(),
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = ZtsGreen, activeTrackColor = ZtsGreen, inactiveTrackColor = ZtsBorder)
        )
        // 61 分以上でも実際の値を出す (60 に丸めると、確認なしで進む時間を取り違える)。
        Text(stringResource(R.string.ui_bridge_grant_value, minutes), color = ZtsTextPrimary, fontSize = 12.sp,
            fontFamily = FontFamily.Monospace)
    }
    HintBox(stringResource(R.string.ui_bridge_grant_desc, minutes))
    HintBox(stringResource(R.string.ui_bridge_protected_note) + "\n" + stringResource(R.string.ui_bridge_log_note))

    // AI とシリアル (1.0.208)。アプリ操作の ON/OFF とは別に決める。変わったら AI が繋ぎ直すと道具の一覧も変わる。
    Text(stringResource(R.string.ui_bridge_serial_title), color = ZtsGreen, fontSize = 18.sp,
        fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 14.dp))
    Text(stringResource(R.string.ui_bridge_serial_desc), color = ZtsTextSecondary, fontSize = 11.sp,
        fontFamily = FontFamily.Monospace)
    Choice(
        options = listOf(
            SerialAccess.OFF to stringResource(R.string.ui_bridge_serial_off),
            SerialAccess.READ to stringResource(R.string.ui_bridge_serial_read),
            SerialAccess.SEND to stringResource(R.string.ui_bridge_serial_send),
        ),
        selected = serialAccess,
        onSelect = { settings.serialAccess = it },
    )

    if (editingGrant) {
        var text by remember { mutableStateOf(minutes.toString()) }
        val value = text.toIntOrNull()?.takeIf { it in 1..UiBridgePolicy.GRANT_MAX_MINUTES }
        AlertDialog(
            onDismissRequest = { editingGrant = false },
            containerColor = ZtsBgPrimary,
            title = { Text(stringResource(R.string.ui_bridge_grant_input_title), fontFamily = FontFamily.Monospace, fontSize = 14.sp) },
            text = {
                Field(label = stringResource(R.string.ui_bridge_grant_title), value = text, onChange = { text = it.take(4) },
                    placeholder = stringResource(R.string.ui_bridge_grant_input_hint), keyboardType = KeyboardType.Number)
            },
            confirmButton = {
                PillButton(label = stringResource(R.string.ui_bridge_set), accent = true, enabled = value != null) {
                    value?.let { settings.grantMinutes = it }
                    editingGrant = false
                }
            },
            dismissButton = { PillButton(label = stringResource(R.string.action_cancel)) { editingGrant = false } }
        )
    }
}

/**
 * 「AI に z2term を教える」(1.0.176)。MCP の登録コマンドを並べて、押せばコピーする。
 * アプリは AI 側の設定ファイルに書き込まない (登録は利用者が自分の AI で行う)。
 * [lastConnect] は AI が最後に繋いだ時刻。登録できたかを、画面を見比べずに確かめるためのもの。
 */
@Composable
private fun McpRegisterBlock(lastConnect: Long) {
    val context = LocalContext.current
    var pcCommand by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        pcCommand = withContext(Dispatchers.IO) {
            runCatching {
                val snap = com.zerotoship.z2term.settings.AppSettings(context).flow.first()
                com.zerotoship.z2term.service.SshEndpoint.sshCommand(context, snap.distroId,
                    com.zerotoship.z2term.service.SshEndpoint.sshdServerCommand(snap.serverEntries))
            }.getOrNull()
        }
    }
    Text(stringResource(R.string.ui_bridge_mcp_title), color = ZtsGreen, fontSize = 18.sp,
        fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
    Text(stringResource(R.string.ui_bridge_mcp_desc), color = ZtsTextSecondary, fontSize = 11.sp,
        fontFamily = FontFamily.Monospace)
    SectionTitle(stringResource(R.string.ui_bridge_mcp_here))
    // -s user: 何も付けないと「今いるフォルダ専用」の登録になり、別のフォルダで起動した AI からは見えない。
    CopyCommand("claude mcp add -s user z2term -- z2-ui mcp")
    CopyCommand("codex mcp add z2term -- z2-ui mcp")
    CopyCommand("agy mcp add z2term z2-ui mcp")
    // ほかの AI (1.1.62): 設定ファイルの mcpServers に書く形。多くの MCP 対応の AI がこの形を読む。
    GenericMcpJson("z2-ui", listOf("mcp"))
    SectionTitle(stringResource(R.string.ui_bridge_mcp_pc))
    val pc = pcCommand
    // ⚠ ssh でコマンドだけを打つと PATH に /usr/local/bin が入らないので、z2-ui はフルパスで書く。
    if (pc != null) {
        CopyCommand("claude mcp add -s user z2term -- $pc /usr/local/bin/z2-ui mcp")
        CopyCommand("codex mcp add z2term -- $pc /usr/local/bin/z2-ui mcp")
        // ⚠ agy は名前より後ろの「-」で始まる語 (-p) を自分の旗と読むので、-- で区切る。
        CopyCommand("agy mcp add z2term -- $pc /usr/local/bin/z2-ui mcp")
        val words = pc.split(' ').filter { it.isNotEmpty() }
        GenericMcpJson(words.first(), words.drop(1) + listOf("/usr/local/bin/z2-ui", "mcp"))
    } else Text(stringResource(R.string.ui_bridge_mcp_no_ip), color = ZtsTextSecondary, fontSize = 11.sp,
        fontFamily = FontFamily.Monospace)
    Text(
        if (lastConnect > 0L) stringResource(R.string.ui_bridge_mcp_last,
            android.text.format.DateUtils.getRelativeTimeSpanString(lastConnect).toString())
        else stringResource(R.string.ui_bridge_mcp_never),
        color = if (lastConnect > 0L) ZtsGreen else ZtsTextSecondary, fontSize = 11.sp,
        fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp)
    )
}

/** ほかの AI 向け: 設定ファイルの `mcpServers` に書く JSON (1.1.62)。押すとコピー。 */
@Composable
private fun GenericMcpJson(command: String, args: List<String>) {
    Text(stringResource(R.string.ui_bridge_mcp_other), color = ZtsTextSecondary, fontSize = 11.sp,
        fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 2.dp))
    val json = org.json.JSONObject().put("mcpServers", org.json.JSONObject().put("z2term",
        org.json.JSONObject().put("command", command).put("args", org.json.JSONArray(args)))).toString()
    CopyCommand(json.replace("\\/", "/"))
}

/** 押すとコピーするコマンド 1 行。Android は前面のアプリしかクリップボードを触れないので、ここ (押した時) で写す。 */
@Composable
private fun CopyCommand(command: String) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(ZtsBgCard)
            .border(1.dp, ZtsBorder, RoundedCornerShape(6.dp))
            .clickable(onClickLabel = stringResource(R.string.terminal_action_copy)) {
                val copied = runCatching {
                    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("z2term mcp", command))
                    true
                }.getOrDefault(false)
                android.widget.Toast.makeText(context, if (copied) R.string.clip_copied else R.string.clip_copy_failed,
                    android.widget.Toast.LENGTH_SHORT).show()
            }.padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(command, color = ZtsTextPrimary, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(1f))
        Text(stringResource(R.string.terminal_action_copy), color = ZtsGreen, fontSize = 11.sp,
            fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = ZtsTextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
        modifier = Modifier.padding(top = 6.dp))
}

/** 4 段階から 1 つ選ぶ。選んでいるものだけ緑の枠。 */
@Composable
private fun LevelChoice(selected: Level, onSelect: (Level) -> Unit) {
    val context = LocalContext.current
    Choice(Level.entries.map { it to UiBridge.levelName(context, it) }, selected, onSelect)
}

/** 並んだ選択肢から 1 つ選ぶ。選んでいるものだけ緑の枠。 */
@Composable
private fun <T> Choice(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(end = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (level, name) ->
            val on = level == selected
            Text(
                name,
                color = if (on) ZtsGreen else ZtsTextPrimary, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(6.dp))
                    .background(if (on) ZtsGreen.copy(alpha = 0.18f) else ZtsBgCard)
                    .border(1.dp, if (on) ZtsGreen else ZtsBorder, RoundedCornerShape(6.dp))
                    .clickable { onSelect(level) }.padding(vertical = 8.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
}
