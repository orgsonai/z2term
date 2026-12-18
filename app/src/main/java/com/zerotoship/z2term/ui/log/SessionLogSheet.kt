package com.zerotoship.z2term.ui.log

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import java.io.File
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zerotoship.z2term.R
import com.zerotoship.z2term.core.CastPlayback
import com.zerotoship.z2term.core.Cast
import com.zerotoship.z2term.core.CastVideoJobs
import com.zerotoship.z2term.core.CastWriter
import com.zerotoship.z2term.core.ExportFormat
import com.zerotoship.z2term.core.ExportOptions
import com.zerotoship.z2term.core.SessionManager
import com.zerotoship.z2term.core.TerminalSession
import com.zerotoship.z2term.core.TextLogView
import com.zerotoship.z2term.settings.AppSettings
import com.zerotoship.z2term.ui.components.Z2TermDragHandle
import com.zerotoship.z2term.ui.theme.ZtsBgCard
import com.zerotoship.z2term.ui.theme.ZtsBgPrimary
import com.zerotoship.z2term.ui.theme.ZtsBgSecondary
import com.zerotoship.z2term.ui.theme.ZtsBorder
import com.zerotoship.z2term.ui.theme.ZtsError
import com.zerotoship.z2term.ui.theme.ZtsGreen
import com.zerotoship.z2term.ui.theme.ZtsTextPrimary
import com.zerotoship.z2term.ui.theme.ZtsTextSecondary
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 端末ログの詳細設定シート (ツールバー ⚪ の**ダブルタップ**で開く)。
 *
 * 短押し = 記録の開始/停止という「ワンタップで済む」経路は必ず残し、細かい設定はここに寄せる
 * (ツールバーのボタンは長押しが並べ替えで埋まっているため、ダブルタップを入口にしている
 *  = 📋 のクリップボード履歴・⌨ のキーボード開閉と同じ作法)。
 *
 * 記録の ON/OFF は**このタブだけ**に効く。保存先・ファイル名・書式などの設定はアプリ全体で共通で、
 * **次に記録を始めるときから**反映される (記録中に変えても書き込み中のファイルは変わらない)。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionLogSheet(
    session: TerminalSession,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val settings by session.settingsFlow.collectAsState()
    val log by session.logState.collectAsState()
    var forceClose by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        // スクロール途中の下スワイプで誤って閉じないよう、最上部のときだけスワイプ閉じを許可。
        confirmValueChange = { target ->
            if (target == SheetValue.Hidden) forceClose || scrollState.value == 0 else true
        }
    )
    val closeSheet: () -> Unit = {
        forceClose = true
        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
    }
    // ログの一覧 (1.2.97) は同じシートの中の別の画面。戻る・「戻る」でこの画面へ。
    var showTextLogs by remember { mutableStateOf(false) }
    LaunchedEffect(showTextLogs) { scrollState.scrollTo(0) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ZtsBgPrimary,
        contentColor = ZtsTextPrimary,
        scrimColor = Color.Black.copy(alpha = 0.55f),
        contentWindowInsets = { WindowInsets.systemBars },
        dragHandle = { Z2TermDragHandle(onClose = closeSheet) }
    ) {
        BackHandler(onBack = { if (showTextLogs) showTextLogs = false else closeSheet() })
        if (showTextLogs) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                TextLogList(settings, onBack = { showTextLogs = false }, onOpen = closeSheet)
            }
        } else Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(R.string.log_sheet_title),
                color = ZtsGreen,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace
            )

            // --- 記録の ON/OFF (このタブ) ---
            LogToggle(
                title = stringResource(R.string.log_recording),
                description = stringResource(R.string.log_recording_desc),
                checked = log.recording,
                onChange = { if (it) session.startLogging() else session.stopLogging() }
            )

            // 自動開始はアプリ全体の設定 (次に開くタブから効く)。記録の ON/OFF のすぐ下に置くのは、
            // 「録り忘れた」と気付いた人がその場で二度と忘れない設定に手が届くようにするため。
            LogToggle(
                title = stringResource(R.string.log_auto_start),
                description = stringResource(R.string.log_auto_start_desc),
                checked = settings.sessionLogAutoStart,
                onChange = { session.setSessionLogAutoStart(it) }
            )

            // 書き込み中 (または直前に書いた) ファイル。ローテーションしないのでサイズを必ず出す。
            if (log.path.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = log.path,
                        color = ZtsTextPrimary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = formatSize(log.bytes),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    // ファイルは最初に書く中身が出たときに作る (1.0.154)。それまでは無いことを言う
                    // (less で開いても「ファイルが無い」になるので、理由をここで先に見せる)。
                    if (log.bytes == 0L && (log.recording || log.paused)) Text(
                        text = stringResource(R.string.log_not_created_yet),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                    )
                    // 端末から中身を見るためのコマンド。1 タップでコピーしてそのまま貼れる。
                    LogActionButton(
                        label = stringResource(R.string.log_copy_open_command),
                        onClick = { copyToClipboard(context, "less ${shellQuote(log.path)}") }
                    )
                }
            }

            LogDivider()

            // --- 保存先とファイル名 (次に開始するときから有効) ---
            LogTextField(
                title = stringResource(R.string.log_dir),
                description = stringResource(R.string.log_dir_desc),
                value = settings.sessionLogDir,
                placeholder = AppSettings.DEFAULT_SESSION_LOG_DIR,
                onChange = { session.setSessionLogDir(it) }
            )
            LogTextField(
                title = stringResource(R.string.log_name),
                description = stringResource(R.string.log_name_desc),
                value = settings.sessionLogNameTemplate,
                placeholder = AppSettings.DEFAULT_SESSION_LOG_NAME,
                onChange = { session.setSessionLogNameTemplate(it) }
            )
            LogTextField(
                title = stringResource(R.string.log_time_format),
                description = stringResource(R.string.log_time_format_desc),
                value = settings.sessionLogTimeFormat,
                placeholder = AppSettings.DEFAULT_SESSION_LOG_TIME,
                onChange = { session.setSessionLogTimeFormat(it) }
            )
            // 設定した書式で実際にどんな名前になるかを出す (書式の書き間違いにすぐ気付ける)。
            Text(
                text = stringResource(
                    R.string.log_name_preview,
                    "~/${settings.sessionLogDir.trim().trim('/').ifBlank { AppSettings.DEFAULT_SESSION_LOG_DIR }}/" +
                        previewName(settings, session.label.collectAsState().value)
                ),
                color = ZtsTextSecondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )

            LogDivider()

            // --- 記録の内容 ---
            LogToggle(
                title = stringResource(R.string.log_include_scrollback),
                description = stringResource(R.string.log_include_scrollback_desc),
                checked = settings.sessionLogIncludeScrollback,
                onChange = { session.setSessionLogIncludeScrollback(it) }
            )
            LogToggle(
                title = stringResource(R.string.log_append),
                description = stringResource(R.string.log_append_desc),
                checked = settings.sessionLogAppend,
                onChange = { session.setSessionLogAppend(it) }
            )
            LogToggle(
                title = stringResource(R.string.log_alt_screen),
                description = stringResource(R.string.log_alt_screen_desc),
                checked = settings.sessionLogAltScreen,
                onChange = { session.setSessionLogAltScreen(it) }
            )
            LogToggle(
                title = stringResource(R.string.log_raw),
                description = stringResource(R.string.log_raw_desc),
                checked = settings.sessionLogRaw,
                onChange = { session.setSessionLogRaw(it) }
            )
            // 再生用の記録 (1.2.72): ログのドライラン (z2-session log dryrun) の材料。
            LogToggle(
                title = stringResource(R.string.log_replay),
                description = stringResource(R.string.log_replay_desc),
                checked = settings.sessionLogReplay,
                onChange = { session.setSessionLogReplay(it) }
            )
            LogToggle(
                title = stringResource(R.string.log_mask),
                description = stringResource(R.string.log_mask_desc),
                checked = settings.sessionLogMaskSecrets,
                onChange = { session.setSessionLogMaskSecrets(it) }
            )
            LogToggle(
                title = stringResource(R.string.log_timestamp),
                description = stringResource(R.string.log_timestamp_desc),
                checked = settings.sessionLogTimestamp,
                // 生ログは 1 バイトも足さないのが存在意義なので、そちらが ON の間は選べない。
                enabled = !settings.sessionLogRaw,
                onChange = { session.setSessionLogTimestamp(it) }
            )

            LogDivider()

            // 読みやすい形のログの一覧 (1.2.97・利用者の要望)。数が多くなるので別の画面に分ける。
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.log_text_list_desc),
                    color = ZtsTextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                LogActionButton(label = stringResource(R.string.log_text_list_open)) { showTextLogs = true }
            }

            LogDivider()

            // 再生用の記録を MP4 に (1.2.77・利用者の要望)。保存先の .cast を新しい順に並べ、行ごとに変換・開く。
            CastVideoList(settings, onPlay = closeSheet)

            LogDivider()

            // 画面に出たものはそのまま入る、を隠さずに書く (記録中はボタンが点灯している、と対で守る約束)。
            // 伏せ字は「完全ではない」を必ず添える — ここを書かないと、伏せ字 ON を安全の保証と
            // 受け取られてしまう。
            Text(
                text = stringResource(R.string.log_secret_warning),
                color = ZtsTextSecondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

/** 設定どおりに組み立てたときのファイル名 (プレビュー用。実際の採番 `-2` 等は付けない)。 */
private fun previewName(settings: AppSettings.Snapshot, label: String): String {
    val stamp = runCatching {
        SimpleDateFormat(
            settings.sessionLogTimeFormat.ifBlank { AppSettings.DEFAULT_SESSION_LOG_TIME },
            Locale.US
        ).format(Date())
    }.getOrElse { "????" }
    val tab = label.ifBlank { "term" }.replace(Regex("""[^A-Za-z0-9._\-]"""), "_").take(32)
    return settings.sessionLogNameTemplate.ifBlank { AppSettings.DEFAULT_SESSION_LOG_NAME }
        .replace("{date}", stamp)
        .replace("{tab}", tab)
        .replace(Regex("""[/\\:*?"<>| ]"""), "_")
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
}

/** 端末に貼るときのためにパスをクォートする (スペース入りの保存先でも壊れないように)。 */
private fun shellQuote(path: String): String =
    if (path.none { it.isWhitespace() || it in "'\"\\$`" }) path
    else "'" + path.replace("'", "'\\''") + "'"

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("z2term", text))
}

@Composable
private fun LogDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .background(ZtsBorder)
            .padding(top = 1.dp)
    )
}

@Composable
private fun LogToggle(
    title: String,
    description: String,
    checked: Boolean,
    /** false なら押せない (前提となる別の設定が邪魔しているとき)。薄くして理由を察せるようにする。 */
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (enabled) ZtsTextPrimary else ZtsTextSecondary,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = description,
                color = ZtsTextSecondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.Black,
                checkedTrackColor = ZtsGreen,
                uncheckedThumbColor = ZtsTextSecondary,
                uncheckedTrackColor = ZtsBgCard,
                uncheckedBorderColor = ZtsBorder
            )
        )
    }
}

@Composable
private fun LogTextField(
    title: String,
    description: String,
    value: String,
    placeholder: String,
    onChange: (String) -> Unit
) {
    // 外から値が変わったときだけ差し替える (打っている最中にカーソルが飛ばないように)。
    var draft by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    remember(value) {
        if (value != draft.text) draft = TextFieldValue(value, TextRange(value.length))
        value
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            color = ZtsTextPrimary,
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = description,
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(ZtsBgCard)
                .border(1.dp, ZtsBorder, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            if (draft.text.isEmpty()) {
                Text(
                    text = placeholder,
                    color = ZtsTextSecondary.copy(alpha = 0.6f),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            BasicTextField(
                value = draft,
                onValueChange = { draft = it; onChange(it.text) },
                textStyle = TextStyle(
                    color = ZtsTextPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                ),
                cursorBrush = SolidColor(ZtsGreen),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun LogActionButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(ZtsBgSecondary)
            .border(1.dp, ZtsBorder, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = ZtsTextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace
        )
    }
}

/**
 * 保存先にある再生用の記録 (.cast) の一覧 (1.2.77、GIF と指定は 1.2.78)。新しい順に [CAST_LIST_MAX] 件まで。
 * 行ごとに「再生」(1.2.85。新しいタブで z2-session replay) と、「書き出す」で小窓を開き、形・横幅・1 秒のコマ数・始めと終わりを決めて書き出す (裏で 1 本ずつ。
 * 進み具合は通知とこの行)。できていれば「MP4 を開く」「GIF を開く」で他のアプリへ渡す。
 * 「削除」(1.2.87) は小窓で .cast・.mp4・.gif から消すものを選ぶ。記録中・書き出し中のファイルは選べない。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CastVideoList(settings: AppSettings.Snapshot, onPlay: () -> Unit) {
    val context = LocalContext.current
    val jobs by CastVideoJobs.jobs.collectAsState()
    val dir = remember(settings.sessionLogDir) { CastVideoJobs.logDir(context, settings) }
    // 書き出しが終わる (jobs が変わる) たび・消したたびに一覧と「開く」を読み直す。
    var refresh by remember { mutableIntStateOf(0) }
    val casts = remember(dir, jobs.keys, refresh) {
        dir.listFiles { f -> f.isFile && f.name.endsWith(".cast") }
            ?.sortedByDescending { it.lastModified() }?.take(CAST_LIST_MAX).orEmpty()
    }
    var exporting by remember { mutableStateOf<File?>(null) }
    var deleting by remember { mutableStateOf<File?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.log_mp4_title),
            color = ZtsTextPrimary,
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = stringResource(R.string.log_mp4_desc),
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
        if (casts.isEmpty()) Text(
            text = stringResource(R.string.log_mp4_none),
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
        casts.forEach { cast ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = cast.name + "  " + formatSize(cast.length()),
                    color = ZtsTextPrimary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                // ボタンが 5 つ並ぶと狭い画面では収まらないので、はみ出す分は次の段へ (1.2.87)。
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // 再生 (1.2.85・利用者の要望): 新しいタブで記録を直接読む。画面は閉じてそのタブを見せる
                    LogActionButton(label = stringResource(R.string.log_replay_play)) {
                        CastPlayback.play(context, cast)
                        onPlay()
                    }
                    LogActionButton(label = stringResource(R.string.log_mp4_make)) { exporting = cast }
                    ExportFormat.entries.forEach { format ->
                        val name = format.ext.uppercase()
                        val progress = jobs[CastVideoJobs.key(cast.name, format)]
                        val made = CastVideoJobs.outputFor(dir, cast.name, format)
                        when {
                            progress != null -> Text(
                                text = if (progress < 0) stringResource(R.string.log_mp4_waiting, name)
                                    else stringResource(R.string.log_mp4_progress, name, progress),
                                color = ZtsGreen,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            made.isFile -> LogActionButton(label = stringResource(R.string.log_mp4_open, name)) {
                                runCatching { context.startActivity(CastVideoJobs.viewIntent(context, made, format)) }
                            }
                        }
                    }
                    LogActionButton(label = stringResource(R.string.log_copy_path)) {
                        copyToClipboard(context, TextLogView.homePath(context, cast))
                    }
                    LogActionButton(label = stringResource(R.string.log_cast_delete)) { deleting = cast }
                }
            }
        }
    }
    deleting?.let { cast ->
        DeleteCastDialog(cast, dir, jobs, onDismiss = { deleting = null }) { files ->
            deleting = null
            files.forEach { runCatching { it.delete() } }
            refresh++
        }
    }
    exporting?.let { cast ->
        ExportDialog(onDismiss = { exporting = null }) { options ->
            exporting = null
            CastVideoJobs.start(context, cast.name, CastVideoJobs.outputFor(dir, cast.name, options.format), options) {
                cast.bufferedReader(Charsets.UTF_8).use { Cast.read(it) }
            }
        }
    }
}

/**
 * 読みやすい形のログの一覧 (1.2.97・利用者の要望)。保存先の .cast・.mp4・.gif 以外のファイルを新しい順に。
 * 行ごとに「端末で開く」(新しいタブで時刻を外して出す。[TextLogView])・「パスをコピー」・「削除」(確かめてから)。
 * 記録中・一時停止中のファイルは消せない (書き手が開いたまま名前だけ消えると、その後の記録が見えなくなる)。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TextLogList(settings: AppSettings.Snapshot, onBack: () -> Unit, onOpen: () -> Unit) {
    val context = LocalContext.current
    val dir = remember(settings.sessionLogDir) { CastVideoJobs.logDir(context, settings) }
    var refresh by remember { mutableIntStateOf(0) }
    val logs = remember(dir, refresh) {
        dir.listFiles { f ->
            f.isFile && !f.name.startsWith(".") && f.extension.lowercase() !in setOf("cast", "mp4", "gif")
        }?.sortedByDescending { it.lastModified() }?.take(TEXT_LOG_LIST_MAX).orEmpty()
    }
    val sessions by SessionManager.sessions.collectAsState()
    val writing = sessions.filterIsInstance<TerminalSession>()
        .map { it.logState.value }.filter { it.recording || it.paused }.map { it.realPath }.toSet()
    var deleting by remember { mutableStateOf<File?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LogActionButton(label = stringResource(R.string.log_text_list_back), onClick = onBack)
        Text(
            text = stringResource(R.string.log_text_list_title),
            color = ZtsGreen,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = stringResource(R.string.log_text_list_help),
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
        if (logs.isEmpty()) Text(
            text = stringResource(R.string.log_text_none),
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
        logs.forEach { file ->
            val busy = file.absolutePath in writing
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = file.name + "  " + formatSize(file.length()) +
                        if (busy) "  " + stringResource(R.string.log_cast_delete_busy) else "",
                    color = ZtsTextPrimary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LogActionButton(label = stringResource(R.string.log_text_open)) {
                        TextLogView.show(context, file)
                        onOpen()
                    }
                    LogActionButton(label = stringResource(R.string.log_copy_path)) {
                        copyToClipboard(context, TextLogView.homePath(context, file))
                    }
                    if (!busy) LogActionButton(label = stringResource(R.string.log_cast_delete)) { deleting = file }
                }
            }
        }
    }
    deleting?.let { file ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = ZtsBgCard,
            title = {
                Text(
                    text = stringResource(R.string.log_text_delete_title),
                    color = ZtsTextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            },
            text = {
                Text(
                    text = file.name + "  " + formatSize(file.length()),
                    color = ZtsTextPrimary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    runCatching { file.delete() }
                    refresh++
                }) {
                    Text(
                        text = stringResource(R.string.log_cast_delete),
                        color = ZtsError,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) {
                    Text(
                        text = stringResource(R.string.action_cancel),
                        color = ZtsTextSecondary,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        )
    }
}

/**
 * 書き出しの小窓 (1.2.78・利用者の要望)。形・横幅・1 秒のコマ数・始めと終わり (秒)・収める長さ (秒、1.2.82)。形・横幅・コマ数は次も覚えておく
 * (形ごと)。始めと終わりは記録ごとに違うので、毎回空 (最初から最後まで) で開く。読めない値は書き出しを押せない。
 */
@Composable
private fun ExportDialog(onDismiss: () -> Unit, onExport: (ExportOptions) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(EXPORT_PREFS, Context.MODE_PRIVATE) }
    var format by remember { mutableStateOf(runCatching { ExportFormat.parse(prefs.getString("format", "mp4")!!) }.getOrDefault(ExportFormat.MP4)) }
    fun saved(f: ExportFormat, key: String, fallback: Int) = prefs.getInt("${f.ext}_$key", fallback).toString()
    var width by remember(format) { mutableStateOf(saved(format, "width", ExportOptions.defaults(format).width)) }
    var fps by remember(format) { mutableStateOf(saved(format, "fps", ExportOptions.defaults(format).fps)) }
    var from by remember { mutableStateOf("") }
    var to by remember { mutableStateOf("") }
    var fit by remember { mutableStateOf("") }
    val options = runCatching {
        ExportOptions.parse(format.ext, width = width, fps = fps, from = from, to = to, speed = null, maxWait = null, fit = fit)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ZtsBgCard,
        title = {
            Text(
                text = stringResource(R.string.log_mp4_make),
                color = ZtsTextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.log_export_format),
                    color = ZtsTextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportFormat.entries.forEach { f ->
                        val selected = f == format
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (selected) ZtsGreen else ZtsBgSecondary)
                                .border(1.dp, ZtsBorder, RoundedCornerShape(6.dp))
                                .clickable { format = f }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = f.ext.uppercase(),
                                color = if (selected) Color.Black else ZtsTextPrimary,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
                ExportField(stringResource(R.string.log_export_width), width) { width = it }
                ExportField(stringResource(R.string.log_export_fps), fps) { fps = it }
                ExportField(stringResource(R.string.log_export_from), from) { from = it }
                ExportField(stringResource(R.string.log_export_to), to) { to = it }
                // 指定の長さに収める (1.2.82・利用者の要望)。全体を同じ割合で速める。毎回空 (縮めない) で開く。
                ExportField(stringResource(R.string.log_export_fit), fit) { fit = it }
                options.exceptionOrNull()?.let {
                    Text(
                        text = it.message.orEmpty(),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = options.isSuccess, onClick = {
                val o = options.getOrNull() ?: return@TextButton
                prefs.edit().putString("format", o.format.ext)
                    .putInt("${o.format.ext}_width", o.width).putInt("${o.format.ext}_fps", o.fps).apply()
                onExport(o)
            }) {
                Text(
                    text = stringResource(R.string.log_mp4_make),
                    color = if (options.isSuccess) ZtsGreen else ZtsTextSecondary,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    color = ZtsTextSecondary,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    )
}

/**
 * 記録を消す小窓 (1.2.87)。.cast とそこから書き出した .mp4・.gif のうち、あるものを並べ、消すものを選ぶ (はじめは全部選んだ状態)。
 * 記録中の .cast ([CastWriter.isWriting]) と書き出し中・待ちの .mp4・.gif ([CastVideoJobs.jobs]) は選べない。
 * 消すのは選んだファイルだけ (読みやすい形のログ .txt は残す)。
 */
@Composable
private fun DeleteCastDialog(cast: File, dir: File, jobs: Map<String, Int>, onDismiss: () -> Unit, onDelete: (List<File>) -> Unit) {
    class Item(val file: File, val busy: Boolean)
    val items = remember(cast, jobs) {
        listOf(Item(cast, CastWriter.isWriting(cast))) + ExportFormat.entries.mapNotNull { format ->
            CastVideoJobs.outputFor(dir, cast.name, format).takeIf { it.isFile }
                ?.let { Item(it, jobs.containsKey(CastVideoJobs.key(cast.name, format))) }
        }
    }
    var chosen by remember(items) { mutableStateOf(items.filterNot { it.busy }.map { it.file }.toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ZtsBgCard,
        title = {
            Text(
                text = stringResource(R.string.log_cast_delete_title),
                color = ZtsTextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.log_cast_delete_desc),
                    color = ZtsTextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                items.forEach { item ->
                    val checked = item.file in chosen
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !item.busy) { chosen = if (checked) chosen - item.file else chosen + item.file },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = null,
                            enabled = !item.busy,
                            colors = CheckboxDefaults.colors(checkedColor = ZtsGreen, uncheckedColor = ZtsTextSecondary,
                                checkmarkColor = Color.Black)
                        )
                        Text(
                            text = item.file.name + "  " + formatSize(item.file.length()) +
                                if (item.busy) "  " + stringResource(R.string.log_cast_delete_busy) else "",
                            color = if (item.busy) ZtsTextSecondary else ZtsTextPrimary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = chosen.isNotEmpty(), onClick = { onDelete(chosen.toList()) }) {
                Text(
                    text = stringResource(R.string.log_cast_delete),
                    color = if (chosen.isNotEmpty()) ZtsError else ZtsTextSecondary,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    color = ZtsTextSecondary,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    )
}

/** 小窓の数の欄 (数字のキーボード)。 */
@Composable
private fun ExportField(title: String, value: String, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            color = ZtsTextSecondary,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(ZtsBgSecondary)
                .border(1.dp, ZtsBorder, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            BasicTextField(
                value = value,
                onValueChange = { v -> onChange(v.filter { it.isDigit() || it == '.' }) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                textStyle = TextStyle(color = ZtsTextPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                cursorBrush = SolidColor(ZtsGreen),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** ログの一覧に並べる数 (新しい順)。 */
private const val TEXT_LOG_LIST_MAX = 200
/** ⚪ の画面に並べる再生用の記録の数。 */
private const val CAST_LIST_MAX = 10
/** 書き出しの小窓が覚えておく値 (形・形ごとの横幅とコマ数)。 */
private const val EXPORT_PREFS = "cast_export"
