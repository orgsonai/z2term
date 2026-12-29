package com.zerotoship.z2term.ui.terminal

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.zIndex
import com.zerotoship.z2term.R
import com.zerotoship.z2term.clipboard.ClipboardFilePaste
import com.zerotoship.z2term.clipboard.ClipboardHistoryStore
import com.zerotoship.z2term.core.AppSession
import com.zerotoship.z2term.core.SessionManager
import com.zerotoship.z2term.core.TerminalSession
import com.zerotoship.z2term.distro.DistroSpec
import com.zerotoship.z2term.gui.GuiKeyMapper
import com.zerotoship.z2term.gui.GuiScreen
import com.zerotoship.z2term.gui.GuiSession
import com.zerotoship.z2term.gui.GuiSize
import com.zerotoship.z2term.gui.RemoteDesktopClient
import com.zerotoship.z2term.proot.Z2TERM_ALPINE_DESKTOP_SCHEMA
import com.zerotoship.z2term.settings.AppSettings
import com.zerotoship.z2term.ui.clipboard.ClipboardHistorySheet
import com.zerotoship.z2term.ui.components.rememberReorderState
import com.zerotoship.z2term.ui.components.reorderItem
import com.zerotoship.z2term.ui.components.reorderLongPressHandle
import com.zerotoship.z2term.ui.gui.GuiAppsSheet
import com.zerotoship.z2term.ui.log.SessionLogSheet
import com.zerotoship.z2term.ui.components.ConfirmDialog
import com.zerotoship.z2term.ui.components.DownloadConfirmDialog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.debounce
import com.zerotoship.z2term.service.ServerDaemonManager
import com.zerotoship.z2term.service.ServerDaemonService
import com.zerotoship.z2term.service.SystemEventService
import com.zerotoship.z2term.service.TerminalService
import com.zerotoship.z2term.ui.components.ResidentActionDialog
import com.zerotoship.z2term.channel.SshProfile
import com.zerotoship.z2term.channel.RemoteService
import com.zerotoship.z2term.channel.RemoteServiceConnector
import com.zerotoship.z2term.ui.settings.SettingsSheet
import com.zerotoship.z2term.ui.sftp.SftpSheet
import com.zerotoship.z2term.ui.snippets.SnippetsSheet
import com.zerotoship.z2term.ui.ssh.HostKeyVerificationDialog
import com.zerotoship.z2term.ui.terminal.components.SpecialKeyBar
import com.zerotoship.z2term.ui.terminal.input.TerminalInputView
import com.zerotoship.z2term.ui.terminal.input.AndroidKeyMapper
import com.zerotoship.z2term.ui.terminal.input.KeyModifiers
import com.zerotoship.z2term.ui.terminal.input.rememberPhysicalKeyboardConnected
import com.zerotoship.z2term.ui.terminal.keyboard.ComposingState
import com.zerotoship.z2term.settings.LocaleHelper
import com.zerotoship.z2term.settings.PhoneScale
import com.zerotoship.z2term.settings.UiScale
import com.zerotoship.z2term.ui.terminal.keyboard.ImeHistoryStore
import com.zerotoship.z2term.ui.terminal.keyboard.KanaKanjiConverter
import com.zerotoship.z2term.ui.terminal.keyboard.KkcConverter
import com.zerotoship.z2term.ui.terminal.keyboard.KeyboardFaceConfig
import com.zerotoship.z2term.ui.terminal.keyboard.SegmentConversion
import com.zerotoship.z2term.ui.terminal.keyboard.KeyboardFaceEntry
import com.zerotoship.z2term.ui.terminal.keyboard.KeyboardStyle
import com.zerotoship.z2term.ui.terminal.keyboard.NamedKey
import com.zerotoship.z2term.ui.terminal.keyboard.TerminalKeyboard
import com.zerotoship.z2term.ui.terminal.keyboard.UserDictStore
import com.zerotoship.z2term.emulator.ZtsTheme
import com.zerotoship.z2term.emulator.resolveTheme
import com.zerotoship.z2term.settings.CustomThemeStore
import com.zerotoship.z2term.ui.settings.CustomThemeSheet
import com.zerotoship.z2term.ui.theme.AppColors
import com.zerotoship.z2term.ui.theme.TerminalFontOptions
import com.zerotoship.z2term.ui.theme.ZtsBgCard
import com.zerotoship.z2term.ui.theme.ZtsBgPrimary
import com.zerotoship.z2term.ui.theme.ZtsBgSecondary
import com.zerotoship.z2term.ui.theme.ZtsBorder
import com.zerotoship.z2term.ui.theme.ZtsGreen
import com.zerotoship.z2term.ui.theme.ZtsGreenDim
import com.zerotoship.z2term.ui.theme.ZtsTextPrimary
import com.zerotoship.z2term.ui.theme.ZtsTextSecondary
import com.zerotoship.z2term.ui.theme.rememberTerminalFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import com.zerotoship.z2term.ime.KanaModeState

/** キーボードモード。CUSTOM=独自キーボード、SYSTEM=OS IME + 特殊キーバー */
enum class KeyboardMode { CUSTOM, SYSTEM }

/** Keyboard geometry belongs to the screen and survives a terminal/GUI focus change. */
private class SessionKeyboardUi(physicalKeyboard: Boolean) {
    val collapsed = mutableStateOf(physicalKeyboard)
    val sizeBarOpen = mutableStateOf(false)
}

/** ContextWrapper の連鎖を辿って Activity を取り出す (Compose の Context は wrapper のことがある)。 */
private fun Context.findActivity(): Activity? {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/**
 * 画面消灯ロックを適用する。View 単位の `keepScreenOn` は OEM の省電力で取りこぼすことがあるため、
 * 可能ならウィンドウ直付け (FLAG_KEEP_SCREEN_ON) にする。Activity が取れなければ View にフォールバック。
 */
private fun applyKeepScreenOn(context: Context, fallbackView: View, on: Boolean) {
    val window = context.findActivity()?.window
    if (window != null) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    } else {
        fallbackView.keepScreenOn = on
    }
}

/**
 * このアプリの**画面だけ**の明るさを当てる (0.8.234)。
 *
 * 暗い部屋で開くと、いちばん眩しいのが黒地に緑文字の自分のアプリ、という状況になる。
 * OS の明るさを下げに行くと戻すのを忘れるので、**この Window だけ**に効かせる
 * (`WindowManager.LayoutParams.screenBrightness`)。ホームに戻れば OS の明るさに戻る。
 *
 * [level] が null なら `BRIGHTNESS_OVERRIDE_NONE` = **OS に任せる** (既定)。触ったときだけ
 * 効くので**モードは増えない**。下限は [MIN_BRIGHTNESS] — 真っ暗にして「戻す」も押せなく
 * なるのが最悪の結末なので、そこには落ちないようにする。
 */
private fun applyScreenBrightness(context: Context, level: Float?) {
    val window = context.findActivity()?.window ?: return
    window.attributes = window.attributes.apply {
        screenBrightness = level?.coerceIn(MIN_BRIGHTNESS, 1f)
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    }
}

/** 明るさの下限。これ以上暗くすると画面が読めず、戻す操作もできなくなる。 */
private const val MIN_BRIGHTNESS = 0.10f

/**
 * アプリ全体のターミナル画面。
 *
 * 構造:
 *   TopBar           ← セッションラベル / 状態 / 貼付 (長押しで IME 切替)
 *   TabBar           ← 全セッション + 「+」
 *   コンテンツ領域    ← Renderer + InputView + Floating overlays
 *   キーボード領域    ← CUSTOM=独自 (style.naturalHeight 固定)、SYSTEM=SpecialKeyBar
 *   Toggle bar       ← 最下段。タップでキーボード表示/非表示 (高さ可変は廃止)
 */
@Composable
fun TerminalScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sessions by SessionManager.sessions.collectAsState()
    val activeId by SessionManager.activeId.collectAsState()
    val activeSession = sessions.firstOrNull { it.id == activeId }
    com.zerotoship.z2term.workspace.ExternalDisplayEffect()
    val physicalKeyboard = rememberPhysicalKeyboardConnected()
    val keyboardUi = remember { SessionKeyboardUi(physicalKeyboard) }
    LaunchedEffect(physicalKeyboard) { keyboardUi.collapsed.value = physicalKeyboard }
    val split = com.zerotoship.z2term.workspace.Workspace.isStacked(activeId)

    // Keep the inset subscription alive across the terminal/GUI composition boundary.
    val screenInsets = if (activeSession is GuiSession && !split) WindowInsets.systemBars else WindowInsets.safeDrawing

    // GUI タブがアクティブなら GUI 画面を描いて終わり (端末 UI は出さない)。
    // タブバーは GuiTabScreen 側にも置くので端末↔GUI の切替はできる。
    if (activeSession is GuiSession) {
        GuiTabScreen(sessions = sessions, activeId = activeId, modifier = modifier, split = split, keyboardUi = keyboardUi, screenInsets = screenInsets)
        // ⚠ **接続中の確認ダイアログはここにも要る。** この分岐は端末 UI ごと早期 return するので、
        // 下 (端末タブ側) に 1 つ置いてあるだけでは GUI タブの間だけ**誰も出さないダイアログ**になる。
        // RDP の証明書確認は GUI タブが前面に出た後 (GuiSession.start → connect) に走るため、
        // 無いと応答を待って固まる。
        HostKeyVerificationDialog()
        return
    }

    val active = activeSession as? TerminalSession
    if (active == null) {
        // セッション未生成時のプレースホルダ (通常 ensureFirst で 1 つ存在する)
        Box(modifier.fillMaxSize().background(ZtsBgPrimary))
        return
    }

    val settings by active.settingsFlow.collectAsState()
    val customTheme by CustomThemeStore.theme.collectAsState()

    // 選択テーマをアプリ全体のカラーパレットへ反映 (TopBar / タブ / 各シート /
    // キーボードまで)。AppColors は global な snapshot state なので、ここを更新すると
    // ルートの Z2TermTheme を含む Zts* 参照 Composable がすべて再コンポーズされ追従する。
    // 独自テーマ編集 (customTheme 変化) でも選択中なら即反映される。
    LaunchedEffect(settings.themeName, customTheme) {
        AppColors.applyFrom(resolveTheme(settings.themeName, customTheme))
    }

    val ctrlState = remember { mutableStateOf(false) }
    var ctrlSticky by ctrlState
    var keyboardMode by remember { mutableStateOf(if (settings.keyboardMode == "system") KeyboardMode.SYSTEM else KeyboardMode.CUSTOM) }
    var inputViewRef by remember { mutableStateOf<TerminalInputView?>(null) }
    // 複数行の貼り付けを確認する帯。null の間は出さない (= 1 行の貼り付けでは何も起きない)。
    var pastePreview by remember { mutableStateOf<String?>(null) }
    var keyboardCollapsed by keyboardUi.collapsed
    // ⌨ ツールバーボタンのトリプルタップで開く、その場でのサイズ調整。
    // トグルバーを非表示にしている利用者にも必ず入り口が残る。
    var keyboardSizeBarOpen by keyboardUi.sizeBarOpen
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    // 常駐サーバーが稼働中か (🔒 の薄くロック表示・タップ時ダイアログの出し分けに使う)。
    // supervisor の起動/停止は UI 外で起きるので周期ポーリングで追従する (ServersSheet と同方式)。
    var serversRunning by remember { mutableStateOf(ServerDaemonManager.isRunning) }
    var residentDialogOpen by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) { serversRunning = ServerDaemonManager.isRunning; delay(1000) }
    }
    // 自動起動前に DL 確認が要る spec (初回など)。非 null の間ダイアログを出す。
    var pendingInitialDownload by remember(active.id) { mutableStateOf<DistroSpec?>(null) }
    // OS未導入時の案内。Android標準シェルが動き始めてもLinux導入への入口を残す。
    var noOsNotice by remember(active.id) { mutableStateOf(false) }
    val terminalState by active.uiState.collectAsState()
    LaunchedEffect(active.id, terminalState.state, terminalState.mode) {
        val installed = active.hasAnyDistro()
        if (installed || terminalState.mode == "ssh" || terminalState.mode == "serial") noOsNotice = false
        else if (terminalState.mode == "android-sh") noOsNotice = true
    }
    // OS が 1 つでも入っているか (0.8.339)。**null = まだ判定していない**。
    // 判定が出るまではどちらも出さない (一瞬出て消えるのを避ける)。
    // ⚠ 端末の状態が変わるたびに見直す。⚙設定 から OS を入れると起動が始まるので、
    // そこで false → true に変わり、入れ終わった直後のこのタブではじめの案内が出る。
    var hasOs by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(active.id, terminalState.state) { hasOs = active.hasAnyDistro() }
    // 手順の案内 (⚙設定 → メンテナンス → 案内を表示 / はじめの案内から開く)。非 null の間出す。
    // GUI タブから選んだ案内もここへ流れてくるので、画面をまたぐ [GuideHost] に持たせる。
    val activeGuide = GuideHost.current
    var snippetsSheetOpen by rememberSaveable { mutableStateOf(false) }
    var clipHistoryOpen by remember { mutableStateOf(false) }
    // 端末ログ (⚪): 記録状態はセッションが持ち、詳細設定シートの開閉だけ画面側で持つ。
    var logSheetOpen by remember { mutableStateOf(false) }
    val logState by active.logState.collectAsState()
    // グループを表示しているときのツールバー ⚪ は**グループ全体の親スイッチ** (1.0.155)。
    // 点くのは、グループの端末タブのどれかが記録中か一時停止中のとき。
    val logGroup = com.zerotoship.z2term.workspace.Workspace.stackedFor(active.id)
    val logGroupTerminals = logGroup?.members.orEmpty().mapNotNull { id -> sessions.firstOrNull { it.id == id } as? TerminalSession }
    val groupLogOn by remember(logGroupTerminals.map { it.id }) {
        if (logGroupTerminals.isEmpty()) kotlinx.coroutines.flow.flowOf(false)
        else kotlinx.coroutines.flow.combine(logGroupTerminals.map { it.logState }) { states -> states.any { it.recording || it.paused } }
    }.collectAsState(initial = false)
    // SFTP / FTP / SMB / WebDAV ファイルブラウザ対象 (service=null は SFTP)。
    // profile と service を別々に更新すると、SMB 等を押した瞬間だけ service=null の
    // SFTP 接続が先に起動できてしまう。1 値として更新し、別プロトコルへの誤接続を防ぐ。
    var remoteFileTarget by remember { mutableStateOf<RemoteFileTarget?>(null) }
    RemoteFileRequestEffect { remoteFileTarget = it }
    var customThemeEditorOpen by remember { mutableStateOf(false) }
    // スクロールバック検索: 検索バーの開閉 / クエリ / ヒット一覧 / 現在ヒット位置。タブ毎にリセット。
    var searchOpen by remember(active.id) { mutableStateOf(false) }
    var searchQuery by remember(active.id) { mutableStateOf("") }
    var searchMatches by remember(active.id) { mutableStateOf<List<SearchMatch>>(emptyList()) }
    var currentMatchIndex by remember(active.id) { mutableStateOf(0) }
    // 検索語のキャレット位置 (文字インデックス)。内蔵キーボード入力・タップ・←→ で動かす。
    // これが無いと「末尾追記と末尾削除」しかできず、途中の打ち間違いを直せなかった (要望)。
    var searchCursor by remember(active.id) { mutableStateOf(0) }
    // キャレット位置に文字列を挿入する。
    fun searchInsert(text: String) {
        val cur = searchCursor.coerceIn(0, searchQuery.length)
        searchQuery = searchQuery.substring(0, cur) + text + searchQuery.substring(cur)
        searchCursor = cur + text.length
    }
    // キャレット直前の 1 文字を削除する (BS)。
    fun searchBackspace() {
        val cur = searchCursor.coerceIn(0, searchQuery.length)
        if (cur <= 0) return
        // サロゲートペア (絵文字など) は 2 code unit まとめて消す。
        val del = if (cur >= 2 && searchQuery[cur - 1].isLowSurrogate() &&
            searchQuery[cur - 2].isHighSurrogate()
        ) 2 else 1
        searchQuery = searchQuery.substring(0, cur - del) + searchQuery.substring(cur)
        searchCursor = cur - del
    }
    // クエリ確定 / 検索バー開閉でヒットを再計算し、先頭ヒットへジャンプする。
    // (実行中コマンドで scrollback が伸びると absRow がずれるが、追従は v2。再入力で再計算される)
    LaunchedEffect(searchOpen, searchQuery) {
        if (searchOpen && searchQuery.isNotEmpty()) {
            val ms = SearchEngine.search(active.emulator.buffer, searchQuery)
            searchMatches = ms
            currentMatchIndex = 0
            if (ms.isNotEmpty()) active.scrollToAbsRow(ms[0].absRow)
        } else {
            searchMatches = emptyList()
            currentMatchIndex = 0
        }
    }
    // 画面消灯ロック (ディスプレイが自動で消えないようにする)。権限不要・フォアグラウンド中のみ
    // 有効・CPU は握らないので WakeLock より安全。状態は設定 (keepScreenOn) に永続化し、端末/GUI
    // 共通の単一フローで画面跨ぎでも維持・次回起動時にも復元する。既定 OFF (放置でのバッテリ消費を避ける)。
    val keepScreenOn = settings.keepScreenOn
    val rootView = LocalView.current
    LaunchedEffect(keepScreenOn) {
        applyKeepScreenOn(context, rootView, keepScreenOn)
    }

    // この画面だけの明るさ。null = OS に任せる (既定)。**設定に保存する** (0.8.242) —
    // 暗い部屋で使う人は毎回同じ値へ合わせ直すことになっていたため。「戻す」で null に戻せる
    // ので、触らない人にとっては今までどおり OS 任せのままで、モードは増えない。
    //
    // 正本は設定だが、ドラッグ中まで DataStore の往復を待つとつまみが渋るので、いまの値は
    // ローカルに持ち、**指を離したところで 1 回だけ保存**する。保存値が外から変わったとき
    // (起動直後の復元・バックアップの戻し) は下の LaunchedEffect で引き取る。
    var brightness by remember { mutableStateOf(settings.screenBrightness) }
    var brightnessBarOpen by remember { mutableStateOf(false) }
    LaunchedEffect(settings.screenBrightness) { brightness = settings.screenBrightness }
    LaunchedEffect(brightness) { applyScreenBrightness(context, brightness) }

    // かな漢字変換: 入力中ひらがな(composing)と候補を保持。確定で PTY へ送出。
    // ただし検索バーを開いて独自キーボード使用中は、確定文字を PTY ではなく検索クエリへ流す
    // (システムキーボードとの二重入力を避ける。詳細は onKeyboardBytes 付近)。
    val composing = remember(active.id) {
        ComposingState(
            onCommit = { text ->
                if (searchOpen && keyboardMode == KeyboardMode.CUSTOM) {
                    searchInsert(text)
                } else {
                    com.zerotoship.z2term.workspace.Broadcast.write(active, text.toByteArray(Charsets.UTF_8))
                }
            },
            onPaste = { text ->
                if (searchOpen && keyboardMode == KeyboardMode.CUSTOM) {
                    searchInsert(text)
                } else {
                    com.zerotoship.z2term.workspace.Broadcast.paste(active, text)
                }
            },
        )
    }
    // システム(OS)キーボードの変換中(確定前)テキスト。OS IME は InputConnection.setComposingText で
    // 確定前の文字列を送ってくるので、それを内蔵キーボードの composing.text と同じ描画経路
    // (TerminalRenderer の composingText) に載せて、端末のカーソル位置へインライン表示する。
    var systemComposing by remember(active.id) { mutableStateOf<CharSequence>("") }
    // 辞書はアプリ起動後にバックグラウンドで 1 度だけ読み込む。
    LaunchedEffect(Unit) { KanaKanjiConverter.ensureLoaded(context) }
    LaunchedEffect(Unit) { KkcConverter.ensureLoaded(context) }
    // IME 学習履歴 (確定済み読み→単語) も同タイミングで読み込み、変換候補のランキングに使う。
    LaunchedEffect(Unit) { ImeHistoryStore.ensureLoaded(context) }
    // 取り込んだユーザー辞書 (SKK 形式) も同じタイミングで読む。無ければ何もしない。
    LaunchedEffect(Unit) { UserDictStore.ensureLoaded(context) }
    // キーボードモード変更時は変換中バッファを破棄 (OS IME と二重表示を防ぐ)。
    // 検索バーの開閉でも捨てる — 確定先が端末と検索語で入れ替わるので、跨いで持ち越すと
    // 「端末へ打っていたかな」が検索語に紛れ込む (0.8.275)。
    // ⚠ 外付けキーボードの抜き差しでも捨てる (0.8.546) — インライン表示の出所が
    // composing.text ⇄ systemComposing で入れ替わるので、跨ぐと打ちかけが片方に残る。
    LaunchedEffect(keyboardMode, keyboardCollapsed, searchOpen, physicalKeyboard) {
        composing.reset(); systemComposing = ""
    }
    // 次の言葉の予測 (1.0.139) の入り切り。タブを切り替えると composing が作り直されるので、それにも追従する。
    LaunchedEffect(composing, settings.imePrediction) {
        composing.updatePrediction(settings.imePrediction)
    }

    // 保存されたキーボードモードに常に追従する。keyboardMode を変えるのはトグル
    // (= setKeyboardMode で settings に永続化) だけなので、settings に追従しても競合しない。
    // 一度きりの復元だと settingsFlow の初期値 (既定=custom) を先に拾って固定され、
    // CUI/GUI の不一致 (GUI で内蔵+SYS 二重) や再起動時に SYS へ戻らない不具合になる。
    LaunchedEffect(settings.keyboardMode) {
        keyboardMode = if (settings.keyboardMode == "system")
            KeyboardMode.SYSTEM else KeyboardMode.CUSTOM
    }

    // 常駐サービスの起動/停止を設定に追従させる。
    // 設定変更で即反映され、ON 復帰時に再度フォアグラウンド化する。
    LaunchedEffect(settings.keepAliveService) {
        if (settings.keepAliveService) {
            TerminalService.start(context)
        } else {
            // セッションは殺さず常駐解除のみ (背景で OS に殺されてもよい挙動)
            TerminalService.detach(context)
        }
    }

    LaunchedEffect(active.id, terminalState.mode == "replay") {
        // IDLE 状態のセッションだけ自動的にローカル PTY を立ち上げる。
        // SSH などで外部から STARTING に進められたセッションは触らない。
        if (active.uiState.value.state == com.zerotoship.z2term.core.TerminalSession.TerminalState.IDLE) {
            // 何をするかは永続値を await して決める (0.8.314・[TerminalSession.startupPlan])。
            //  - Start           : そのまま起動
            //  - ConfirmDownload : 選んだ OS がまだ無い → ダウンロード確認ダイアログ
            //  - NeedOsInstall   : OS が 1 つも無い → 塞がない案内カード (催促しない)
            when (val plan = active.startupPlan()) {
                is com.zerotoship.z2term.core.TerminalSession.StartupPlan.Start ->
                    active.startTerminal()
                is com.zerotoship.z2term.core.TerminalSession.StartupPlan.ConfirmDownload ->
                    pendingInitialDownload = plan.spec
                is com.zerotoship.z2term.core.TerminalSession.StartupPlan.NeedOsInstall -> {
                    noOsNotice = true
                    active.startTerminal()
                }
            }
        }
    }
    // ⭐ **外付けキーボードが繋がっている間は、内蔵キーボードのままでも OS の入力方法を
    // 有効にする (0.8.527)。** ⛔ 無いと `onCreateInputConnection` が null を返すので物理キーは
    // `onKeyDown` から生のまま PTY へ行き、**日本語が打てない** — 内蔵の変換エンジンは画面の
    // キーを押したときしか通らず、OS 側は InputConnection が無いので出番が無い。
    // ⚠ **画面のキーボードは出さない** (`requestKeyboard` は外付けが無いときだけ)。外付けを
    // 繋いだのに画面がキーボードで埋まっては、畳んだ意味が無くなる。変換だけ OS に任せる。
    LaunchedEffect(keyboardMode, physicalKeyboard, keyboardCollapsed, settingsOpen, inputViewRef, active.id) {
        val v = inputViewRef ?: return@LaunchedEffect
        v.session = active
        v.imeEnabled = keyboardMode == KeyboardMode.SYSTEM || physicalKeyboard
        if (keyboardMode == KeyboardMode.SYSTEM && !physicalKeyboard && !keyboardCollapsed && !settingsOpen) {
            v.requestKeyboard()
        } else {
            v.hideKeyboard()
        }
    }
    // 設定シートを開いたら OS ソフトキーボードを隠す (キーボードを出したまま設定に
    // 入ると、シートとキーボードが重なって操作しづらいため)。
    LaunchedEffect(settingsOpen) {
        if (settingsOpen) inputViewRef?.hideKeyboard()
    }

    // 横画面 + 左/右配置 + 独自キーボード + 折りたたまれていない時のみ、サイド配置に切替。
    // (OS IME=SYSTEM モードは OS が下端に描くので無条件で下配置)
    // 向きは View.OnLayoutChangeListener で実寸を監視して State に流す
    // (configChanges を declare 済の Activity では LocalConfiguration が即座に
    //  再評価されない事例が報告されているため、Compose に確実に届く経路で更新する)。
    // ⚠ **ツールバー/タブの置き場 (縦レール) もこの値で決める**ので、画面を組み立てる前に要る。
    var isLandscape by remember { mutableStateOf(rootView.width > rootView.height) }
    DisposableEffect(rootView) {
        val listener = android.view.View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val landscape = v.width > v.height
            if (landscape != isLandscape) isLandscape = landscape
        }
        rootView.addOnLayoutChangeListener(listener)
        // 初期値の補正 (factory 直後で 0×0 だったケース)
        isLandscape = rootView.width > rootView.height
        onDispose { rootView.removeOnLayoutChangeListener(listener) }
    }
    val landscapePos = settings.landscapeKeyboardPosition
    val isSideKB = isLandscape
        && (landscapePos == AppSettings.LANDSCAPE_KB_LEFT || landscapePos == AppSettings.LANDSCAPE_KB_RIGHT)
        && !keyboardCollapsed
        && keyboardMode == KeyboardMode.CUSTOM

    TabScaffold(
        railVertical = isLandscape,
        // キーボードが左ならレールは右。両方が同じ側に来ると片側だけ重くなる。
        railOnLeft = settings.landscapeRailPosition != AppSettings.LANDSCAPE_RAIL_RIGHT,
        modifier = modifier
            .fillMaxSize()
            .background(ZtsBgPrimary)
            // safeDrawing = systemBars ∪ ime ∪ displayCutout を 1 つの inset で適用。
            // systemBarsPadding().imePadding() の連鎖は消費順序の都合で 3 ボタンナビ
            // (下部) の inset が効かずキーボード最下段が被ることがあったため統一。
            .windowInsetsPadding(screenInsets),
        toolbar = { railVertical ->
        TopBar(
            session = active,
            keyboardMode = keyboardMode,
            onPaste = {
                // 1 行なら今までどおり即挿入。**改行を含むときだけ**貼る前に見せる (0.8.232)。
                // ここを 1 行にも広げると、一番よく押すボタンが 2 タップになって台無しになる。
                // ⚠ 画像・ファイルのコピーは文字として読まない (`content://…` が入るだけになる)。
                // 履歴に写し取ってある行を、ホームに置いてパスで貼る。写し終わる前や、
                // 大きすぎて入らなかったものは何もしない。
                val text = if (ClipboardHistoryStore.clipboardHoldsFiles(context)) {
                    val target = active
                    ClipboardHistoryStore.currentFileEntry(context)?.let { entry ->
                        scope.launch {
                            ClipboardFilePaste.terminalText(context, entry)
                                ?.let { com.zerotoship.z2term.workspace.Broadcast.paste(target, it) }
                        }
                    }
                    null
                } else active.clipboardText()
                when {
                    text.isNullOrEmpty() -> Unit
                    text.contains('\n') -> pastePreview = text
                    else -> com.zerotoship.z2term.workspace.Broadcast.paste(active, text)
                }
            },
            onPasteHistory = { clipHistoryOpen = true },
            onToggleKeyboardMode = {
                keyboardSizeBarOpen = false
                val next = if (keyboardMode == KeyboardMode.CUSTOM)
                    KeyboardMode.SYSTEM else KeyboardMode.CUSTOM
                keyboardMode = next
                active.setKeyboardMode(if (next == KeyboardMode.SYSTEM) "system" else "custom")
            },
            onToggleKeyboardVisible = {
                keyboardSizeBarOpen = false
                keyboardCollapsed = !keyboardCollapsed
            },
            onOpenKeyboardSize = {
                keyboardCollapsed = false
                keyboardSizeBarOpen = true
            },
            onOpenSettings = { settingsOpen = true },
            keepScreenOn = keepScreenOn,
            onToggleKeepScreenOn = { active.setKeepScreenOn(!settings.keepScreenOn) },
            // ダブルタップ = この画面だけの明るさ (単タップは今までどおり画面消灯ロック)。
            // 📋 や ⌨ と同じ「単タップ=動作 / ダブルタップ=詳細」の作法に揃える。
            onOpenBrightness = { brightnessBarOpen = true },
            keepAlive = settings.keepAliveService,
            onToggleKeepAlive = { active.setKeepAliveService(!settings.keepAliveService) },
            residentLocked = serversRunning,
            onLockedKeepAliveTap = { residentDialogOpen = true },
            toolbarOrder = settings.toolbarOrder,
            toolbarHidden = settings.toolbarHidden,
            onReorderToolbar = { active.setToolbarOrder(it) },
            onOpenSnippets = { snippetsSheetOpen = true },
            logRecording = if (logGroup != null) groupLogOn else logState.recording,
            // グループでは、ON でグループの端末タブを全部記録し、OFF で全部終える (ファイルを閉じる)。
            // 枠ごとの一時停止 / 再開は、ON の間だけ出る見出しの ⚪ / 🔴 で行う。
            onToggleLog = {
                if (logGroup == null) active.toggleLogging()
                else if (logGroupTerminals.any { it.logState.value.recording || it.logState.value.paused }) {
                    logGroupTerminals.forEach { it.stopLogging() }
                } else logGroupTerminals.forEach { it.startLogging() }
            },
            onOpenLogSettings = { logSheetOpen = true },
            searchActive = searchOpen,
            onToggleSearch = { searchOpen = !searchOpen },
            vertical = railVertical,
            // 縦レールはツールバー列とタブ列が別なので、どちらも列いっぱいを使う。
            modifier = if (railVertical) Modifier.fillMaxHeight() else Modifier
        )
        },
        tabs = { railVertical ->
        TabBar(
            sessions = sessions,
            activeId = activeId,
            onSelect = { SessionManager.setActive(it) },
            onClose = { SessionManager.close(it) },
            onNew = { SessionManager.openNew(context) },
            onNewInOs = { id, gui -> if (gui) SessionManager.openNewGui(context, distroId = id) else SessionManager.openNew(context, distroId = id) },
            onNewGui = { SessionManager.openLinkedGui(context) },
            vertical = railVertical,
            modifier = if (railVertical) Modifier.fillMaxHeight() else Modifier
        )
        }
    ) { contentHeight ->
        // スタイルは面ごとに決まる。外枠の基準は4方向フリック面に固定する。
        val baseStyle = KeyboardStyle.SPACIOUS
        // キーボード高さは縦/横で別々の設定値を使う (向きが変わると自動で切り替わる)。
        // 画面に収まる高さを超えないようにする ([keyboardHeightCapDp]・1.0.81)。
        // キーボードはアプリの表示の大きさに連れて変えない (PhoneScale)。上限も端末そのものの dp へ直す (1.2.135)。
        val kbHeightCapDp = keyboardHeightCapDp(contentHeight) * UiScale.of(context)
        val kbStyle = scaledKeyboardStyle(
            baseStyle,
            minOf(
                if (isLandscape) settings.landscapeKeyboardHeightDp else settings.portraitKeyboardHeightDp,
                kbHeightCapDp
            ),
            settings.keyLabelScalePercent,
            rememberTerminalFontFamily(TerminalFontOptions.byId(settings.keyboardFontId)),
        )
        val legacyKanaAvailable = LocaleHelper.language(context) == LocaleHelper.LANG_JA
        val faceEntries = remember(
            settings.keyboardFaceOrder,
            settings.keyboardFaceEnabledIds,
            settings.keyboardLayoutsJson,
            settings.keyboardNumberFace,
            settings.keyboardLayoutActiveId,
            legacyKanaAvailable,
        ) {
            KeyboardFaceConfig.enabledEntriesFromJson(
                orderValue = settings.keyboardFaceOrder,
                enabledValue = settings.keyboardFaceEnabledIds,
                layoutsJson = settings.keyboardLayoutsJson,
                legacyNumberEnabled = settings.keyboardNumberFace,
                legacyActiveLayoutId = settings.keyboardLayoutActiveId,
                legacyKanaAvailable = legacyKanaAvailable,
            )
        }

        // 検索バー入力のルーティング:
        //   検索バーを開いて独自(内蔵)キーボード使用中は、キーボード出力を PTY ではなく検索クエリへ流す。
        //   システムキーボード時は OS IME が直接 BasicTextField に入力するので対象外。
        //   これで「検索バー(OS IME) と 画面下(内蔵キーボード) が二重に出る」状態を解消する (要望)。
        val searchTyping = searchOpen && keyboardMode == KeyboardMode.CUSTOM
        fun routeSearchBytes(bytes: ByteArray) {
            for (ch in String(bytes, Charsets.UTF_8)) {
                when (ch) {
                    '\u007F', '\b' -> searchBackspace()                  // キャレット直前を削除
                    '\r', '\n' -> if (searchMatches.isNotEmpty()) {
                        currentMatchIndex = (currentMatchIndex + 1) % searchMatches.size
                        active.scrollToAbsRow(searchMatches[currentMatchIndex].absRow)
                    }
                    '\u001B' -> searchOpen = false                       // ESC で検索を閉じる
                    else -> if (ch.code >= 0x20 && ch.code != 0x7F) searchInsert(ch.toString())
                }
            }
        }
        val onKeyboardBytes: (ByteArray) -> Unit = { bytes ->
            if (searchTyping) routeSearchBytes(bytes) else com.zerotoship.z2term.workspace.Broadcast.write(active, bytes)
        }
        val onKeyboardKey: (NamedKey, KeyModifiers) -> Unit = { key, mods ->
            // 検索欄には機能キーの VT バイト列を文字として挿入しない。
            if (searchTyping) {
                val len = searchQuery.length
                when (key) {
                    NamedKey.LEFT -> searchCursor = (searchCursor - 1).coerceIn(0, len)
                    NamedKey.RIGHT -> searchCursor = (searchCursor + 1).coerceIn(0, len)
                    NamedKey.UP, NamedKey.HOME -> searchCursor = 0
                    NamedKey.DOWN, NamedKey.END -> searchCursor = len
                    NamedKey.BACKSPACE -> searchBackspace()
                    NamedKey.DELETE -> {
                        val at = searchCursor.coerceIn(0, len)
                        if (at < len) {
                            val end = searchQuery.offsetByCodePoints(at, 1)
                            searchQuery = searchQuery.removeRange(at, end)
                        }
                    }
                    NamedKey.ENTER -> routeSearchBytes(byteArrayOf(0x0D))
                    NamedKey.ESC -> searchOpen = false
                    else -> Unit
                }
            } else {
                // 矢印は受け取る端末ごとに組む (DECCKM は端末ごとに違う)。
                com.zerotoship.z2term.workspace.Broadcast.writeKey(active) { t -> AndroidKeyMapper.namedKeyBytes(key, mods, t.emulator::cursorKeyBytes) }
            }
        }
        // 🎤 (1.0.61): 話した内容を打ち込むだけ。Enter / Ctrl+C は、発話全体が操作語のときだけ ([VoiceInput])。
        val onVoiceInput: () -> Unit = {
            VoiceInput.start(
                context,
                onText = { onKeyboardBytes(it.toByteArray(Charsets.UTF_8)) },
                onEnter = { onKeyboardKey(NamedKey.ENTER, KeyModifiers()) },
                onInterrupt = { onKeyboardBytes(byteArrayOf(0x03)) },
            )
        }

        // OS が 1 つも無いときの案内 (0.8.314)。ダウンロードの催促ダイアログの代わりで、
        // 画面を塞がない 1 枚。⚙設定 → Linux環境 で入れれば自然に出なくなる。
        // Androidシェルで使える機能と、Linuxを追加する入口を案内する。
        if (!split && noOsNotice && settings.loaded && !settings.noOsNoticeDismissed) {  // 読む前の既定値で一瞬出さない (1.0.338)
            NoOsNoticeCard(
                onOpenSettings = { settingsOpen = true },
                onClose = { active.setNoOsNoticeDismissed(true) }
            )
        }

        // 手順の案内 (0.8.314)。⚙設定 → メンテナンス → 案内を表示 から開く。
        // はじめの案内と同じ見た目・同じ送り方 (Ctrl-C → コマンド → ⏎)。
        activeGuide?.takeIf { !split }?.let { guide ->
            GuideCards(
                guide = guide,
                cleanup = GuideHost.cleanup,
                onRun = { cmd -> runGuideCommand(active, scope, cmd) },
                onFinish = { GuideHost.current = null }
            )
        }

        // 初回だけ「最初の 3 枚」を出す (0.8.231)。触ったら消え、3 枚とも消えるか ✕ で二度と出ない。
        // ⚠ **OS が 1 つ入ってから出す** (0.8.339)。まっさらな端末では押しても何も走らないのに
        // 押した枚から消えていき、一度も動かないまま「二度と出ない」状態になっていた。
        // 判定が出るまで (null) も出さない。保存された設定を読むまで (settings.loaded) も出さない (1.0.338。読む前は
        // introDone が既定の false なので、アプリを入れ替えた直後の起動・タブを足した直後に一瞬出ていた)。
        if (!split && settings.loaded && !settings.introDone && hasOs == true) {
            IntroCards(
                onRun = { cmd -> runGuideCommand(active, scope, cmd) },
                onOpenGuide = { GuideHost.current = it },
                onFinish = { active.setIntroDone(true) }
            )
        }

        // 下に置いた独自キーボードの幅を 100% 未満にすると、キーボードを浮かせて自由に動かせる
        // (0.9.1・利用者の選択)。そのとき端末は画面の下まで使い、キーボードはその上に重なる。
        val bottomKbWidthPercent = if (isLandscape) settings.landscapeBottomKeyboardWidthPercent
            else settings.portraitKeyboardWidthPercent
        val floatingKeyboard = !keyboardCollapsed && keyboardMode == KeyboardMode.CUSTOM && !isSideKB &&
            bottomKbWidthPercent < AppSettings.MAX_KB_WIDTH_PERCENT - 0.5f
        Box(modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
        ) {
        Row(modifier = Modifier.fillMaxSize()) {
            if (isSideKB && landscapePos == AppSettings.LANDSCAPE_KB_LEFT) {
                key(active.id) {
                    SideKeyboardColumn(
                        style = kbStyle,
                        composing = composing,
                        faceEntries = faceEntries,
                        widthDp = settings.landscapeKeyboardWidthDp,
                        onBytes = onKeyboardBytes,
                        onKey = onKeyboardKey,
                        onVoiceInput = onVoiceInput,
                    )
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
            // 予測変換が ON で日本語の面を開いている間は、候補バーの場所を端末の下に空けたままにする
            // (1.0.140)。バーは下の端に重ねて出すので、空けないと打っている行が隠れる。いつも空けて
            // おけば、バーが出たり消えたりしても端末の表示は上下しない。
            // ⚠ 面を切り替えると端末の行数が変わり、画面全体を描き直すアプリが出し直す。1.1.132〜1.2.5 で
            // 空ける範囲を広げる・空けずに表示をずらす形を試したが、OS のキーボードでは行数の変化を避けられない
            // ので、利用者の判断でこの形に戻した (1.2.6。出し直しはそのまま受け入れる)。
            val reserveBar = composing.reservesCandidateBar && !floatingKeyboard
            com.zerotoship.z2term.workspace.SessionPanes(
                active,
                Modifier.fillMaxSize().padding(bottom = if (reserveBar) CandidateBarHeight else 0.dp),
            ) {
            Box(Modifier.fillMaxSize()) {
                val poppedOut = com.zerotoship.z2term.workspace.TabPopups.isOut(active.id)
                if (!com.zerotoship.z2term.workspace.Workspace.projected(active.id) && !poppedOut) TerminalRenderer(
                    session = active,
                    // 内蔵キーボードは composing.text、OS の入力方法からは systemComposing。
                    // ⛔ **出所は `imeEnabled` と同じ条件で選ぶ** (0.8.546・利用者の指摘
                    // 「インライン入力ができていない」)。外付けキーボードを繋いでいる間は
                    // keyboardMode が CUSTOM のままでも打鍵は OS の入力方法から来る
                    // (`imeEnabled = SYSTEM || physicalKeyboard`) のに、ここだけ keyboardMode を
                    // 見ていたため、**届いた変換中テキストを捨てて空の composing.text を描いていた**。
                    composingText = if (keyboardMode == KeyboardMode.SYSTEM || physicalKeyboard) {
                        systemComposing
                    } else {
                        composing.text
                    },
                    searchMatches = if (searchOpen) searchMatches else emptyList(),
                    currentMatch = if (searchOpen) searchMatches.getOrNull(currentMatchIndex) else null,
                    modifier = Modifier.fillMaxSize()
                )
                if (com.zerotoship.z2term.workspace.Workspace.projected(active.id)) Text(stringResource(R.string.workspace_projected), Modifier.padding(16.dp))
                // ポップアップに出している間は、ここには何も映さず案内だけ (1.1.62)。入力の受け口も置かない。
                if (poppedOut) com.zerotoship.z2term.workspace.PoppedOutNotice(active.id)
                else AndroidView(
                    factory = { ctx ->
                        TerminalInputView(ctx).also { v ->
                            v.session = active
                            v.imeEnabled = keyboardMode == KeyboardMode.SYSTEM || physicalKeyboard
                            inputViewRef = v
                        }
                    },
                    update = { v ->
                        v.session = active
                        v.ctrlSticky = ctrlSticky
                        // システムキーボードで内蔵 CTRL を 1 文字に適用したら sticky を解除 (ワンショット)。
                        v.onCtrlConsumed = { ctrlSticky = false }
                        // OS IME の変換中テキストをインライン表示へ流す。
                        v.onComposingChanged = { systemComposing = it }
                    },
                    modifier = Modifier.fillMaxSize()
                )
                // ポップアップに出している間は、スクロールバーも窓の方に出す (1.1.67・利用者の指摘
                // 「スクロールバーが分離されている」)。ここに残すと、映っていない端末のバーだけが浮く。
                if (!poppedOut) {
                    TerminalScrollbar(
                        session = active,
                        // 検索中だけ地図になる。検索していないときは今までどおり何も足さない。
                        matchRows = if (searchOpen) searchMatches.map { it.absRow } else emptyList(),
                        onSeek = { absRow -> active.scrollToAbsRow(absRow) },
                        modifier = Modifier.fillMaxSize()
                    )
                    ScrollIndicators(session = active, modifier = Modifier.fillMaxSize())
                    // ピンチで文字サイズを変えている間だけ、真ん中に今の大きさを出す (1.2.6・利用者の要望。
                    // 設定の文字サイズと同じ見出しと「○ sp」。0.5 刻みなので端数があるときだけ小数で)
                    val fontHint by active.fontSizeHint.collectAsState()
                    fontHint?.let { sp ->
                        val label = if (sp % 1f == 0f) "${sp.toInt()} sp" else "$sp sp"
                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .clip(RoundedCornerShape(8.dp))
                                .background(ZtsBgCard.copy(alpha = 0.9f))
                                .border(1.dp, ZtsBorder, RoundedCornerShape(8.dp))
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.settings_section_font_size) + "  " + label,
                                color = ZtsTextPrimary,
                                fontSize = 16.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
                // 画面の明るさ (🔅 のダブルタップで開く)。同じ場所に出る帯の 3 つ目。
                if (brightnessBarOpen) {
                    BrightnessBar(
                        level = brightness,
                        onChange = { brightness = it },
                        onCommit = { active.setScreenBrightness(brightness) },
                        onReset = {
                            brightness = null
                            active.setScreenBrightness(null)
                        },
                        onClose = { brightnessBarOpen = false }
                    )
                }
                // 複数行の貼り付け確認 (端末領域の上端にオーバーレイ・検索バーと同じ置き方)。
                pastePreview?.let { text ->
                    val pasteTargets = com.zerotoship.z2term.workspace.Broadcast.targets(active)
                    PastePreviewBar(
                        text = text,
                        targets = pasteTargets.size,
                        runsEachLine = pasteTargets.any { !it.emulator.bracketedPasteMode },
                        onPaste = {
                            com.zerotoship.z2term.workspace.Broadcast.paste(active, text)
                            pastePreview = null
                        },
                        onDismiss = { pastePreview = null }
                    )
                }
                // スクロールバック検索バー (端末領域の上端にオーバーレイ)
                if (searchOpen) {
                    SearchBar(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it; searchCursor = it.length },
                        cursor = searchCursor.coerceIn(0, searchQuery.length),
                        onCursorChange = { searchCursor = it.coerceIn(0, searchQuery.length) },
                        // システムキーボード使用時だけ OS IME を出す。独自キーボード時は
                        // 内蔵キーボードで検索語を入力する (二重キーボード回避・要望)。
                        systemKeyboard = keyboardMode == KeyboardMode.SYSTEM,
                        // 変換中 (確定前) のかなをキャレット位置へ下線付きで見せる。端末側の
                        // プリエディット表示と同じ経路・同じ見た目にする (0.8.275)。
                        composingText = if (keyboardMode == KeyboardMode.SYSTEM) "" else composing.text,
                        matchCount = searchMatches.size,
                        currentIndex = currentMatchIndex,
                        onPrev = {
                            if (searchMatches.isNotEmpty()) {
                                currentMatchIndex =
                                    (currentMatchIndex - 1 + searchMatches.size) % searchMatches.size
                                active.scrollToAbsRow(searchMatches[currentMatchIndex].absRow)
                            }
                        },
                        onNext = {
                            if (searchMatches.isNotEmpty()) {
                                currentMatchIndex = (currentMatchIndex + 1) % searchMatches.size
                                active.scrollToAbsRow(searchMatches[currentMatchIndex].absRow)
                            }
                        },
                        onClose = { searchOpen = false },
                        modifier = Modifier.align(Alignment.TopStart)
                    )
                }
            }
            }
            // 変換候補バー: キーボードの上に浮かせて表示 (キーボード本体の高さは変えない)。
            // 浮かせたキーボードでは、キーボードに付いて動く側で出す。
            // ⚠ ペインの外 (全ペインの下端) に置く。操作中のペインの中だと、分割して上側の
            // ペインを触っているとき候補がそのペインの下端に入り込み、キーボードから離れる。
            if (!floatingKeyboard) CandidateBar(
                composing = composing,
                modifier = Modifier.align(Alignment.BottomStart)
            )
            }
            if (isSideKB && landscapePos == AppSettings.LANDSCAPE_KB_RIGHT) {
                key(active.id) {
                    SideKeyboardColumn(
                        style = kbStyle,
                        composing = composing,
                        faceEntries = faceEntries,
                        widthDp = settings.landscapeKeyboardWidthDp,
                        onBytes = onKeyboardBytes,
                        onKey = onKeyboardKey,
                        onVoiceInput = onVoiceInput,
                    )
                }
            }
        }

            if (floatingKeyboard) {
                FloatingKeyboard(
                    widthPercent = bottomKbWidthPercent,
                    x = if (isLandscape) settings.landscapeFloatingKeyboardX else settings.portraitFloatingKeyboardX,
                    y = if (isLandscape) settings.landscapeFloatingKeyboardY else settings.portraitFloatingKeyboardY,
                    onMoved = { x, y -> active.setFloatingKeyboardPosition(isLandscape, x, y) },
                    composing = composing,
                ) {
                    PhoneScale {
                    Box(modifier = Modifier.fillMaxWidth().height(kbStyle.naturalHeight)) {
                        key(active.id) {
                            TerminalKeyboard(
                                onBytes = onKeyboardBytes,
                                onKey = onKeyboardKey,
                                onVoiceInput = onVoiceInput,
                                composing = composing,
                                style = kbStyle,
                                faceEntries = faceEntries,
                            )
                        }
                    }
                    }
                }
            }
            if (keyboardSizeBarOpen) {
                // ⭐ 帯は**端末の上に重ねる** (0.9.1・利用者の指摘)。列に挟むと開いた瞬間に端末の
                // 行数が変わり、横画面では特に狭くなった。幅は画面いっぱいのまま (キーボード側に
                // 置くと幅を動かすたびに帯自身が伸び縮みして狙いが定まらない)。
                // ⭐ 置き場は**いつも上端** (1.2.51・利用者の指定)。1.2.50 までは浮かせたキーボードのときだけ
                // 上端に出していたので、幅を 100% 未満にして浮いた瞬間に帯が下端から上端へ飛び、指が外れた。
                Box(modifier = Modifier.align(Alignment.TopCenter)) {
                    KeyboardSizeBar(
                        axes = keyboardSizeAxes(
                            settings = settings,
                            isLandscape = isLandscape,
                            isSideKeyboard = isSideKB,
                            heightCapDp = kbHeightCapDp,
                            onHeightChange = { value ->
                                if (isLandscape) active.setLandscapeKeyboardHeightDp(value)
                                else active.setPortraitKeyboardHeightDp(value)
                            },
                            onWidthChange = { value ->
                                if (isSideKB) active.setLandscapeKeyboardWidthDp(value)
                                else if (isLandscape) active.setLandscapeBottomKeyboardWidthPercent(value)
                                else active.setPortraitKeyboardWidthPercent(value)
                            },
                        ),
                        onClose = { keyboardSizeBarOpen = false }
                    )
                }
            }
        }

        if (!keyboardCollapsed) {
            when (keyboardMode) {
                KeyboardMode.CUSTOM -> {
                    if (!isSideKB && !floatingKeyboard) {
                        // 高さはスタイルの naturalHeight 固定。これでキーサイズと領域高さが
                        // 常に一致する (旧: 高さ可変でキーサイズが追従せずズレていた)。
                        // 幅は設定の % で中央寄せ (0.8.431。100% なら従来どおり画面いっぱい)。
                        // 表示の大きさ (1.2.135) に連れて変えないので、入れ物ごと PhoneScale で包む。
                        PhoneScale {
                        Box(modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .bottomKeyboardWidth(
                                if (isLandscape) settings.landscapeBottomKeyboardWidthPercent
                                else settings.portraitKeyboardWidthPercent
                            )
                            .height(kbStyle.naturalHeight)
                        ) {
                            // タブ切替でキーボードのサブツリーを作り直す。pointerInput など
                            // 内部 remember 状態が前のタブの composing/session を掴んだまま残り、
                            // 入力がターミナルへ届かなくなる退行を防ぐ (あ⇄ABC 手動切替と同じ効果)。
                            key(active.id) {
                                TerminalKeyboard(
                                    onBytes = onKeyboardBytes,
                                    onKey = onKeyboardKey,
                                    onVoiceInput = onVoiceInput,
                                    composing = composing,
                                    style = kbStyle,
                                    faceEntries = faceEntries,
                                )
                            }
                        }
                        }
                    }
                }
                KeyboardMode.SYSTEM -> {
                    // OS IME はシステムが描画するため、こちらは SpecialKeyBar の高さだけ。
                    // 設定 (specialKeyBar) が OFF なら補助キーごと出さない。
                    if (settings.specialKeyBar) {
                        SpecialKeyBar(
                            layoutJson = settings.specialKeyLayoutJson,
                            fontFamily = kbStyle.fontFamily,
                            composing = composing,
                            ctrlState = ctrlState,
                            onBytes = onKeyboardBytes,
                            onKey = onKeyboardKey,
                            onVoiceInput = onVoiceInput,
                        )
                    }
                }
            }
        }
    }

    if (settingsOpen) {
        SettingsSheet(
            session = active,
            onDismiss = { settingsOpen = false },
            onEditCustomTheme = { customThemeEditorOpen = true },
            // 案内はシートを閉じてから端末の上に出す (シートに隠れると手順が読めない)。
            onShowGuide = { guide -> settingsOpen = false; GuideHost.current = guide }
        )
    }
    if (customThemeEditorOpen) {
        CustomThemeSheet(
            base = resolveTheme(settings.themeName, customTheme),
            existing = customTheme,
            onSave = { theme ->
                customThemeEditorOpen = false
                scope.launch {
                    CustomThemeStore.save(theme)
                    active.setThemeName(theme.name)
                }
            },
            onDelete = {
                customThemeEditorOpen = false
                scope.launch {
                    CustomThemeStore.save(null)
                    // 独自テーマを選択中だったら既定へ戻す
                    if (settings.themeName == customTheme?.name) {
                        active.setThemeName(ZtsTheme.name)
                    }
                }
            },
            onDismiss = { customThemeEditorOpen = false }
        )
    }
    if (snippetsSheetOpen) {
        SnippetsSheet(
            onDismiss = { snippetsSheetOpen = false },
            onRun = { command ->
                com.zerotoship.z2term.workspace.Broadcast.write(active, command.toByteArray(Charsets.UTF_8))
            },
            // 接続は必ず新しいタブで開く。今のタブで開くと、そこで動いているシェルが終了する。
            // openNew がアクティブにし、同期的に STARTING へ進むのでローカルシェルは起動しない。
            onConnect = { profile -> SessionManager.openNew(context).connectSsh(profile) },
            onSftp = { profile -> remoteFileTarget = RemoteFileTarget(profile, null) },
            onService = { profile, service ->
                // 画面を開くサービス (VNC / RDP) は GUI タブへ、それ以外はファイル画面へ。
                if (service.protocol.opensDesktopTab) {
                    scope.launch {
                        runCatching {
                            RemoteServiceConnector.desktopTarget(profile, service, context)
                        }.onSuccess { target ->
                            SessionManager.openRemoteDesktop(context, target)
                        }.onFailure { error ->
                            android.widget.Toast.makeText(
                                context,
                                error.message ?: error.javaClass.simpleName,
                                android.widget.Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                } else {
                    remoteFileTarget = RemoteFileTarget(profile, service)
                }
            },
            // 常駐サーバーの管理をここからも行えるようにする (設定シートを経由しなくてよい)。
            serverSession = active
        )
    }
    if (clipHistoryOpen) {
        ClipboardHistorySheet(
            onDismiss = { clipHistoryOpen = false },
            // 履歴から選んで貼るだけ。システムクリップボードへ書き戻すと「貼り付けたのに
            // コピーされた (履歴が積み替わる)」挙動になるため同期しない。
            // **改行を含むものは 📋 と同じく貼る前に見せる** (0.8.249)。危ないのは
            // 「入るとそのまま実行される」ことで、どの入口から来たかは関係ない。
            // シートは選択と同時に閉じるので、確認バーはその後ろに出る。
            onSelect = { text ->
                if (text.contains('\n')) pastePreview = text
                else com.zerotoship.z2term.workspace.Broadcast.paste(active, text)
            }
        )
    }
    if (logSheetOpen) {
        SessionLogSheet(
            session = active,
            onDismiss = { logSheetOpen = false }
        )
    }
    remoteFileTarget?.let { target ->
        SftpSheet(
            profile = target.profile,
            service = target.service,
            onDismiss = { remoteFileTarget = null }
        )
    }
    // ホスト鍵検証はワーカースレッドからブロッキングで呼ばれるため、
    // SSH UI の表示状態に関わらずルートに常駐させる。
    HostKeyVerificationDialog()

    // 自動起動前の DL 確認 (初回など)。OK で起動 (DL→展開)、やめる→IDLE のまま。
    pendingInitialDownload?.let { spec ->
        val sizeHint = spec.approxDownload?.let { " ($it)" } ?: ""
        DownloadConfirmDialog(
            title = stringResource(R.string.confirm_download_title, spec.displayName),
            message = stringResource(R.string.confirm_download_msg, spec.displayName, sizeHint),
            onConfirm = { pendingInitialDownload = null; active.startTerminal() },
            onCancel = { pendingInitialDownload = null }
        )
    }

    // 常駐サーバー稼働中に🔒をタップしたときの終了ダイアログ (常駐に閉じ込められないための出口)。
    if (residentDialogOpen) {
        ResidentActionDialog(
            onResetSession = { residentDialogOpen = false; SessionManager.resetToInitial(context) },
            onStopAll = { residentDialogOpen = false; stopEverythingAndQuit(context) },
            onCancel = { residentDialogOpen = false }
        )
    }
}

private data class RemoteFileTarget(
    val profile: SshProfile,
    val service: RemoteService?,
)

/**
 * 端末から頼まれたファイル画面 (`z2-conn open`・1.1.95) を受け取って開く。
 * ⚠ 端末タブと GUI タブの両方に置く。受け取れるのは片方だけ ([com.zerotoship.z2term.channel.RemoteFileRequests.take])。
 */
@Composable
private fun RemoteFileRequestEffect(open: (RemoteFileTarget) -> Unit) {
    val request by com.zerotoship.z2term.channel.RemoteFileRequests.pending.collectAsState()
    LaunchedEffect(request) {
        val r = request ?: return@LaunchedEffect
        if (com.zerotoship.z2term.channel.RemoteFileRequests.take(r)) open(RemoteFileTarget(r.profile, r.service))
    }
}

/**
 * 案内カードのコマンドを端末へ送る (0.8.314)。**Ctrl-C → コマンド → ⏎** の順。
 *
 * ⚠ **入力行に入れるだけ (⏎ は人が押す) をやめた**のは利用者の判断で、理由は
 * **打ちかけの文字と混ざること**。案内は「打ちかけ」の途中でも押せてしまうので、入れるだけだと
 * `ls -l` を打った後に案内を押して `ls -lz2-macro install remind` のような行ができ、⏎ で
 * 意図しない行が走る。先に `Ctrl-C` (0x03) で行を捨てれば、何が打たれていても同じ結果になる。
 *
 * ⚠ **Ctrl-C の直後に続けて書かない**。tty は INTR を受けた時点で**入力待ち行列を捨てる**
 * (`ISIG` かつ `NOFLSH` 無しの既定動作) ので、同じ塊で送るとコマンド側まで一緒に消えることが
 * ある。少しだけ間を空けてから送る。
 */
private fun runGuideCommand(
    session: com.zerotoship.z2term.core.TerminalSession,
    scope: kotlinx.coroutines.CoroutineScope,
    command: String,
) {
    scope.launch {
        sendGuideCommand(command, session::writeBytes) { session.pasteText(it, syncClipboard = false, submit = true) }
    }
}

/**
 * 常駐サーバー・セッション・常駐サービスをすべて止めてアプリを閉じる (タスクキル相当)。
 *
 * 常駐サーバーが動いていると最近履歴からのスワイプではプロセスが死なないため、明示的な出口として
 * ここで全部落とす。順に: 常駐サーバー停止 → **システムイベント検知停止** → 全セッション終了 →
 * セッション常駐 FG 停止 → タスク終了。
 *
 * ⚠ **フォアグラウンドサービスは 1 つでも残っているとプロセスが死なない。** システムイベント検知
 * ([SystemEventService]) を落とし忘れていたため、「全部停止して終了」を押してもアプリが閉じない
 * ままだった (実機フィードバック 2026-07-25)。FG サービスを増やしたら**必ずここへ足す**こと。
 * 設定 (`systemEventCaptureEnabled`) は触らないので、次にアプリを開けば検知は再開する。
 */
internal fun stopEverythingAndQuit(context: Context) {
    com.zerotoship.z2term.share.DirectShareManager.stop(context)
    com.zerotoship.z2term.automation.ActionRuntime.stop(reason = "App shutdown")
    ServerDaemonService.stop(context)
    SystemEventService.stop(context)
    com.zerotoship.z2term.edge.EdgeRuntime.destroy()
    context.stopService(Intent(context, com.zerotoship.z2term.edge.EdgeService::class.java))
    SessionManager.shutdown()
    TerminalService.stop(context)
    context.findActivity()?.finishAndRemoveTask()
}

/**
 * GUI タブの画面。端末画面と同じ TopBar + タブバー + キーボードを持つ。
 *
 *  - **TopBar は残す**。端末専用ボタン (📋貼付 / CMD) は keysym 橋渡しで GUI へタイプ。💡/⌨/⚙ 有効。
 *  - **キーボードは端末と同一仕様** (CUSTOM=独自 / SYSTEM=OS IME + 特殊キーバー)。GUI に**上乗せ**
 *    (オーバーレイ) なので解像度・領域は変わらず、▾ で折りたためば GUI を広く使える。
 *  - **GUI 領域に枠線**を付け、どこからどこが GUI か分かるようにする。枠の内側の実寸を測り、
 *    その px を **表示倍率**で割った解像度で Xvnc を起動する → 中央フィットで左右に黒帯が出ず
 *    **画面幅をフル活用**、かつ倍率で「細かすぎ」を緩和できる。
 *
 * 表示領域の実寸が確定してから Xvnc を起動 (解像度を倍率で決めるため寸法が要る)。タブ切替で離れても
 * [GuiSession] は SessionManager が保持し続けるので動き続ける (停止はタブ × のときのみ)。
 *
 * ⚠ **この画面自体はタブを離れるたびに捨てられる** ([TerminalScreen] が `activeSession is GuiSession`
 * で分岐して早期 return するため)。`remember(gui.id)` も `LaunchedEffect(gui.id)` も戻るたびに
 * 作り直される前提で書くこと。**セッションが持っている状態 ([GuiSession.state]) を見ずに
 * 起動判断をすると、走っている GUI をやり直させてしまう** (0.8.341 で踏んだ。下記 LaunchedEffect)。
 */
@Composable
private fun GuiTabScreen(
    sessions: List<AppSession>,
    activeId: String?,
    split: Boolean,
    keyboardUi: SessionKeyboardUi,
    screenInsets: WindowInsets,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gui = sessions.firstOrNull { it.id == activeId } as? GuiSession ?: return
    val clipboardFilePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        uris.forEach { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }
        if (!gui.offerClipboardUris(uris)) {
            Toast.makeText(context, R.string.clipboard_file_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    // GUI タブには TerminalSession が無いので、設定は AppSettings を直接購読する。
    // ⭐ **初期値は既定 Snapshot ではなく「最後に読めた設定」にする**（0.8.510）。DataStore の
    // Flow は最初の emit まで数フレームかかるので、既定値から始めると **GUI タブへ切り替えた
    // 直後だけツールバーが既定の並び・既定の見た目で描かれ、実値が届いた瞬間に入れ替わる**。
    // 「CLI から GUI にすると毎回アイコンが一瞬並び替わる」の正体はこれだった。
    val appSettings = remember { AppSettings(context.applicationContext) }
    val settings by appSettings.flow.collectAsState(initial = AppSettings.lastKnown)
    val customTheme by CustomThemeStore.theme.collectAsState()
    LaunchedEffect(settings.themeName, customTheme) {
        AppColors.applyFrom(resolveTheme(settings.themeName, customTheme))
    }
    LaunchedEffect(Unit) { KanaKanjiConverter.ensureLoaded(context) }
    LaunchedEffect(Unit) { KkcConverter.ensureLoaded(context) }
    LaunchedEffect(Unit) { ImeHistoryStore.ensureLoaded(context) }
    LaunchedEffect(Unit) { UserDictStore.ensureLoaded(context) }

    // 枠線の内側 (= 実際に GUI を描く領域) の実測 px。これを倍率で割って Xvnc 解像度を決める。
    var guiAreaPx by remember(gui.id) { mutableStateOf(IntSize.Zero) }
    // 起動確認待ち (GUI 基盤の初回ダウンロード)。
    var pendingGuiStart by remember(gui.id) { mutableStateOf<Pair<Int, Int>?>(null) }

    // キーボードは端末タブと同一仕様 (CUSTOM=独自 / SYSTEM=OS IME + 特殊キーバー)。
    // 分割中は端末と同じ領域を確保する。開閉状態も入力先をまたいで共有する。
    var keyboardMode by remember { mutableStateOf(if (settings.keyboardMode == "system") KeyboardMode.SYSTEM else KeyboardMode.CUSTOM) }
    var keyboardCollapsed by keyboardUi.collapsed
    var keyboardSizeBarOpen by keyboardUi.sizeBarOpen
    val ctrlState = remember { mutableStateOf(false) }
    var ctrlSticky by ctrlState
    // 画面消灯ロックは設定 (keepScreenOn) に永続化した端末タブ共通の状態 (画面跨ぎで維持・再起動で復元)。
    val keepScreenOn = settings.keepScreenOn
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var snippetsSheetOpen by rememberSaveable { mutableStateOf(false) }
    var clipHistoryOpen by remember { mutableStateOf(false) }
    // ☰ アプリ一覧シート (0.8.499)。GUI タブにしか無い。
    var appsSheetOpen by remember { mutableStateOf(false) }
    // GUI タブからコマンド一覧を開いたときも「接続先」を使えるよう、端末タブと同じ
    // リモートファイル画面の対象をここで持つ。
    var remoteFileTarget by remember { mutableStateOf<RemoteFileTarget?>(null) }
    RemoteFileRequestEffect { remoteFileTarget = it }
    // 🔅 のダブルタップは端末タブと同じ明るさ調整。
    var brightness by remember { mutableStateOf(settings.screenBrightness) }
    var brightnessBarOpen by remember { mutableStateOf(false) }
    LaunchedEffect(settings.screenBrightness) { brightness = settings.screenBrightness }
    // 端末タブと同じく常駐サーバー稼働中は🔒を薄くロックし、タップで終了ダイアログを出す。
    var serversRunning by remember { mutableStateOf(ServerDaemonManager.isRunning) }
    var residentDialogOpen by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) { serversRunning = ServerDaemonManager.isRunning; delay(1000) }
    }

    val rootView = LocalView.current
    LaunchedEffect(keepScreenOn) { applyKeepScreenOn(context, rootView, keepScreenOn) }

    // 明るさは Window に効く設定なので端末タブと共通。GUI タブを開いたまま起動した場合でも
    // 保存値が当たるようにここでも適用する (帯を出す口は端末タブの 🔅 ダブルタップのまま)。
    LaunchedEffect(settings.screenBrightness) {
        applyScreenBrightness(context, settings.screenBrightness)
    }

    // 保存済みキーボードモードに常に追従 (端末と同一仕様)。一度きりの復元だと
    // settingsFlow の初期値を先に拾って固定され「GUI で内蔵+SYS 二重表示」になるため。
    LaunchedEffect(settings.keyboardMode) {
        keyboardMode = if (settings.keyboardMode == "system")
            KeyboardMode.SYSTEM else KeyboardMode.CUSTOM
    }

    // かな漢字変換: 確定文字列は keysym で GUI へ送る (端末はバイト送出、GUI は keysym 経路)。
    val composing = remember(gui.id) {
        ComposingState(onCommit = { GuiKeyMapper.sendText(gui.desktopClient, it) })
    }
    LaunchedEffect(keyboardMode, keyboardCollapsed) { composing.reset() }

    // 表示領域の実寸が確定したら Xvnc を起動する (倍率で解像度を決めるため寸法が要る)。
    // key は gui.id だけ。サイズは snapshotFlow で待つ。
    // ※ guiAreaPx を key にすると、寸法が数フレームで確定する間に suspend 中の本コルーチンが
    //   毎回キャンセルされ、起動もダイアログも走らないまま IDLE で固まる。
    //   最初の非ゼロ寸法で 1 度だけ起動する。
    LaunchedEffect(gui.id) {
        // ⚠ **もう走っている GUI には手を出さない** (0.8.341・利用者の報告)。
        //
        // 端末タブへ移ると [TerminalScreen] は `activeSession is GuiSession` の分岐で早期 return し、
        // **GuiTabScreen は composition ごと消える** ([guiAreaPx] も [pendingGuiStart] も
        // `remember(gui.id)`)。戻ってくるとこの LaunchedEffect は必ず最初から走り直すので、
        // 状態を見ずに判断すると**導入の途中でも「入れますか」の確認ダイアログからやり直し**になる。
        // しかもそのダイアログの「やめる」は `SessionManager.close(gui.id)` = タブを閉じる
        // → `GuiSession.stop()` → `z2gui stop` なので、**走っていた導入が本当に殺される**。
        // 「GUI のインストール中に別のタブへ移ると導入が消える」の正体はこれ。
        //
        // 導入そのものは [GuiSession] の `SupervisorJob + Dispatchers.IO` で回っていて
        // タブの表示には依存していない (前面通知で常駐させる必要は無い)。**画面が消えるたびに
        // 起動判断をやり直していた**のが原因なので、判断する側を止める。
        // 対象は [GuiSession.start] が早期 return するのと同じ 3 状態。ERROR / STOPPED から
        // 戻ったときに入れ直せるのは今までどおり。
        when (gui.state.value) {
            GuiSession.State.STARTING, GuiSession.State.CONNECTING, GuiSession.State.CONNECTED ->
                return@LaunchedEffect
            else -> {}
        }
        // リモート VNC (A1) は Linux 側を起動しない = 解像度もパッケージ導入も要らない。
        // 表示領域の実寸を待たずにそのまま繋ぎに行く (待っても使い道が無い)。
        if (gui.remote != null) {
            gui.start(0, 0)
            return@LaunchedEffect
        }
        val size = snapshotFlow { guiAreaPx }.first { it.width > 0 && it.height > 0 }
        // 設定は最新を読む (初期 Snapshot の取りこぼし回避)。
        val snap = appSettings.flow.first()
        val mag = snap.guiMagnification.coerceIn(
            AppSettings.MIN_GUI_MAGNIFICATION, AppSettings.MAX_GUI_MAGNIFICATION
        )
        val (w, h) = GuiSize.startSize(snap.guiSize, gui.localDirect, size.width, size.height, mag, snap.guiSizeMagnification)
        val installed = guiPackagesInstalled(context, gui.distroId ?: snap.distroId, gui.localDirect)
        // 確認 ON かつ未導入 (通信が走る) のときだけダイアログ。
        // 導入済み、または確認 OFF ならそのまま起動する。
        if (snap.confirmBeforeDownload && !installed) {
            pendingGuiStart = w to h
        } else {
            gui.start(w, h)
        }
    }

    // 回転・分割で GUI 領域の実寸が変わったら、接続後に Xvnc へ解像度を再ネゴする (P-横画面)。
    // 横画面では幅広の解像度を要求し直すので「縦画面を横に引き伸ばした窮屈な表示」を避け、
    // 枠全体を使える。初回 (起動時サイズ) は接続先と同寸なのでクライアント側で無視される。
    // 連続するレイアウト確定を debounce で 1 回にまとめる。
    val guiState by gui.state.collectAsState()
    LaunchedEffect(guiState) {
        if (guiState == GuiSession.State.CONNECTED) {
            val manager = context.getSystemService(ClipboardManager::class.java)
            gui.syncAndroidClipboardToRemote(manager?.primaryClip)
        }
    }
    // GUI タブが見えている間は Android で新しくコピーされたものをリモートのクリップボードへ
    // 同期する (テキストとファイルの選り分けは GuiSession 側)。リモート→Android も同様。
    DisposableEffect(gui, context) {
        val manager = context.getSystemService(ClipboardManager::class.java)
        val listener = ClipboardManager.OnPrimaryClipChangedListener {
            gui.syncAndroidClipboardToRemote(manager?.primaryClip)
        }
        manager?.addPrimaryClipChangedListener(listener)
        onDispose { manager?.removePrimaryClipChangedListener(listener) }
    }
    LaunchedEffect(gui.id, com.zerotoship.z2term.workspace.Workspace.projection) {
        snapshotFlow {
            val px = guiAreaPx
            if (com.zerotoship.z2term.workspace.Workspace.projected(gui.id) || guiState != GuiSession.State.CONNECTED || px.width <= 0 || px.height <= 0) {
                null
            } else {
                val mag = settings.guiMagnification.coerceIn(
                    AppSettings.MIN_GUI_MAGNIFICATION, AppSettings.MAX_GUI_MAGNIFICATION
                )
                (px.width / mag).toInt().coerceIn(320, 4096) to
                    (px.height / mag).toInt().coerceIn(320, 4096)
            }
        }
            .filterNotNull()
            .distinctUntilChanged()
            .debounce(350)
            .collect { (w, h) -> if (!com.zerotoship.z2term.workspace.Workspace.projected(gui.id)) gui.requestResize(w, h) }
    }

    // 設定シートは TerminalSession を要求するので、開いている端末タブを 1 つ借りる。
    // GUI だけのときは ⚙ をグレーアウト (端末タブを開けば設定できる)。
    val terminalForSettings = sessions.firstOrNull { it is TerminalSession } as? TerminalSession

    // 🖱 の点灯用。GuiCursor は rev が上がるたびに中身が変わるので、そこから読み直す。
    val cursorRev by gui.cursor.rev.collectAsState()
    val pointerAbsolute = remember(cursorRev) {
        gui.cursor.snapshot().mode == com.zerotoship.z2term.gui.GuiCursor.Mode.ABSOLUTE
    }
    // 向き。端末タブと同じく実寸で監視する (§12-7 のレール向きにも使うので画面を組む前に要る)。
    val rootViewGui = LocalView.current
    var isLandscapeGui by remember { mutableStateOf(rootViewGui.width > rootViewGui.height) }
    DisposableEffect(rootViewGui) {
        val listener = android.view.View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val landscape = v.width > v.height
            if (landscape != isLandscapeGui) isLandscapeGui = landscape
        }
        rootViewGui.addOnLayoutChangeListener(listener)
        isLandscapeGui = rootViewGui.width > rootViewGui.height
        onDispose { rootViewGui.removeOnLayoutChangeListener(listener) }
    }
    val landscapePosGui = settings.landscapeKeyboardPosition

    TabScaffold(
        railVertical = isLandscapeGui,
        railOnLeft = settings.landscapeRailPosition != AppSettings.LANDSCAPE_RAIL_RIGHT,
        modifier = modifier
            .fillMaxSize()
            .background(ZtsBgPrimary)
            // 分割時は端末と同じ領域を確保し、入力先だけの変更でペインを伸縮させない。
            .windowInsetsPadding(screenInsets),
        toolbar = { railVertical ->
        GuiTopBar(
            session = gui,
            keyboardMode = keyboardMode,
            onPaste = {
                // Android クリップボードのテキストを keysym 橋渡しで GUI へタイプする。
                val cm = context.getSystemService(ClipboardManager::class.java)
                val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                if (!text.isNullOrEmpty()) GuiKeyMapper.sendText(gui.desktopClient, text)
            },
            onPasteHistory = { clipHistoryOpen = true },
            onOfferClipboardFiles = if (gui.desktopClient.supportsClipboardFiles) {
                { clipboardFilePicker.launch(arrayOf("*/*")) }
            } else null,
            onOpenSnippets = { snippetsSheetOpen = true },
            onOpenApps = { appsSheetOpen = true },
            pointerAbsolute = pointerAbsolute,
            onTogglePointerMode = { gui.cursor.toggleMode() },
            onToggleKeyboardMode = {
                keyboardSizeBarOpen = false
                val next = if (keyboardMode == KeyboardMode.CUSTOM)
                    KeyboardMode.SYSTEM else KeyboardMode.CUSTOM
                keyboardMode = next
                scope.launch {
                    appSettings.setKeyboardMode(if (next == KeyboardMode.SYSTEM) "system" else "custom")
                }
            },
            onToggleKeyboardVisible = {
                keyboardSizeBarOpen = false
                keyboardCollapsed = !keyboardCollapsed
            },
            onOpenKeyboardSize = {
                keyboardCollapsed = false
                keyboardSizeBarOpen = true
            },
            keepScreenOn = keepScreenOn,
            onToggleKeepScreenOn = { scope.launch { appSettings.setKeepScreenOn(!settings.keepScreenOn) } },
            onOpenBrightness = { brightnessBarOpen = true },
            keepAlive = settings.keepAliveService,
            onToggleKeepAlive = { scope.launch { appSettings.setKeepAliveService(!settings.keepAliveService) } },
            residentLocked = serversRunning,
            onLockedKeepAliveTap = { residentDialogOpen = true },
            toolbarOrder = settings.toolbarOrder,
            toolbarHidden = settings.toolbarHidden,
            onReorderToolbar = { scope.launch { appSettings.setToolbarOrder(it) } },
            settingsEnabled = terminalForSettings != null,
            onOpenSettings = { settingsOpen = true },
            vertical = railVertical,
            modifier = if (railVertical) Modifier.fillMaxHeight() else Modifier
        )
        },
        tabs = { railVertical ->
        TabBar(
            sessions = sessions,
            activeId = activeId,
            onSelect = { SessionManager.setActive(it) },
            onClose = { SessionManager.close(it) },
            onNew = { SessionManager.openNew(context) },
            onNewInOs = { id, gui -> if (gui) SessionManager.openNewGui(context, distroId = id) else SessionManager.openNew(context, distroId = id) },
            onNewGui = { SessionManager.openLinkedGui(context) },
            vertical = railVertical,
            modifier = if (railVertical) Modifier.fillMaxHeight() else Modifier
        )
        }
    ) { contentHeight ->

        // 横画面 + 左/右配置 + 独自キーボード + 折りたたまれていない時のみ、サイド配置に切替。
        // (GUI 領域は onSizeChanged で実寸を測って VNC 解像度を決めるので、サイド配置で
        //  Box が縮めば自動的に GUI もその領域に再ネゴしてフィットする)
        val isSideKBGui = isLandscapeGui
            && (landscapePosGui == AppSettings.LANDSCAPE_KB_LEFT || landscapePosGui == AppSettings.LANDSCAPE_KB_RIGHT)
            && !keyboardCollapsed
            && keyboardMode == KeyboardMode.CUSTOM
        val baseStyleGui = KeyboardStyle.SPACIOUS
        // 画面に収まる高さを超えないようにする ([keyboardHeightCapDp]・1.0.81)。
        val kbHeightCapDpGui = keyboardHeightCapDp(contentHeight) * UiScale.of(context)
        val kbStyleGui = scaledKeyboardStyle(
            baseStyleGui,
            minOf(
                if (isLandscapeGui) settings.landscapeKeyboardHeightDp else settings.portraitKeyboardHeightDp,
                kbHeightCapDpGui
            ),
            settings.keyLabelScalePercent,
            rememberTerminalFontFamily(TerminalFontOptions.byId(settings.keyboardFontId)),
        )
        val legacyKanaAvailableGui = LocaleHelper.language(context) == LocaleHelper.LANG_JA
        val faceEntries = remember(
            settings.keyboardFaceOrder,
            settings.keyboardFaceEnabledIds,
            settings.keyboardLayoutsJson,
            settings.keyboardNumberFace,
            settings.keyboardLayoutActiveId,
            legacyKanaAvailableGui,
        ) {
            KeyboardFaceConfig.enabledEntriesFromJson(
                orderValue = settings.keyboardFaceOrder,
                enabledValue = settings.keyboardFaceEnabledIds,
                layoutsJson = settings.keyboardLayoutsJson,
                legacyNumberEnabled = settings.keyboardNumberFace,
                legacyActiveLayoutId = settings.keyboardLayoutActiveId,
                legacyKanaAvailable = legacyKanaAvailableGui,
            )
        }
        val guiBottomKbWidthPercent = if (isLandscapeGui) settings.landscapeBottomKeyboardWidthPercent
            else settings.portraitKeyboardWidthPercent
        val keyboardOutsideGui = split || (!isLandscapeGui && keyboardMode == KeyboardMode.CUSTOM)

        Box(modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
        ) {
        Row(modifier = Modifier.fillMaxSize()) {
            if (isSideKBGui && landscapePosGui == AppSettings.LANDSCAPE_KB_LEFT) {
                SideKeyboardColumn(
                    style = kbStyleGui,
                    composing = composing,
                    faceEntries = faceEntries,
                    widthDp = settings.landscapeKeyboardWidthDp,
                    onBytes = { GuiKeyMapper.sendBytes(gui.desktopClient, it) },
                    onKey = { key, mods -> GuiKeyMapper.sendNamedKey(gui.desktopClient, key, mods) },
                    onNamedKey = { key -> gui.desktopClient.tapKey(GuiKeyMapper.keysymForNamed(key)) }
                )
            }
            // 縦画面の独自キーボードだけは GUI 枠の外へ出す。枠の内側に重ねると、
            // 枠高さよりキーボードが高いとき Compose の制約で下段が欠ける。
            // 単画面の横画面はオーバーレイ。分割中は CUI と同じ領域をキーボードに確保する。
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                Box(
                    modifier = (if (keyboardOutsideGui) Modifier.weight(1f) else Modifier.fillMaxHeight())
                        .fillMaxWidth()
                        // 緑の枠は GuiScreen が GUI を描いた範囲に合わせて描く (1.1.108)。ここは外側の余白だけ
                        // (GuiScreen の枠のぶん 2dp と合わせて、以前の padding(4).border(2).padding(2) と同じ 6dp)。
                        .then(if (split) Modifier else Modifier.padding(4.dp))

                ) {
                    com.zerotoship.z2term.workspace.SessionPanes(gui, Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize()) {
                            GuiScreen(
                                session = gui,
                                showFrame = !com.zerotoship.z2term.workspace.Workspace.projected(gui.id),
                                // 設定シートを開いている間は OS IME を隠す。
                                imeVisible = keyboardMode == KeyboardMode.SYSTEM && !keyboardCollapsed && !settingsOpen,
                                ctrlSticky = ctrlSticky,
                                onCtrlConsumed = { ctrlSticky = false },
                                modifier = Modifier.fillMaxSize(),
                                frameColor = if (split) null else ZtsGreen,
                                onAreaSize = { guiAreaPx = it },
                            )
                        }
                    }
                    // 分割中の候補バーはペインの外 (= 全ペインの下端・キーボードのすぐ上) に出す。
                    // 操作中のペインの中に置くと、上側のペインを触っているとき候補がそのペインの
                    // 下端に入り込み、キーボードから離れてしまう (利用者の指摘)。
                    // 縦画面の独自キーボード (枠の外) で場所を空けていない間も、候補バーは枠の下端に重ねる
                    // (1.1.103)。キーボードの上に挟むと、出たり消えたりするたびに枠の高さが変わり、
                    // GUI の解像度まで変え直していた。場所を空けている間はキーボードの上の空けた場所に出す。
                    if (split || (keyboardOutsideGui && !composing.reservesCandidateBar)) {
                        CandidateBar(composing = composing, modifier = Modifier.align(Alignment.BottomStart))
                    }
                    if (brightnessBarOpen) {
                        BrightnessBar(
                            level = brightness,
                            onChange = { value ->
                                brightness = value
                                applyScreenBrightness(context, value)
                            },
                            onCommit = { scope.launch { appSettings.setScreenBrightness(brightness) } },
                            onReset = {
                                brightness = null
                                applyScreenBrightness(context, null)
                                scope.launch { appSettings.setScreenBrightness(null) }
                            },
                            onClose = { brightnessBarOpen = false },
                            modifier = Modifier.align(Alignment.TopStart),
                        )
                    }

                    if (!keyboardOutsideGui) {
                        GuiKeyboardPanel(
                            keyboardMode = keyboardMode,
                            keyboardCollapsed = keyboardCollapsed,
                            specialKeyBar = settings.specialKeyBar,
                            specialKeyLayoutJson = settings.specialKeyLayoutJson,
                            isSideKeyboard = isSideKBGui,
                            style = kbStyleGui,
                            composing = composing,
                            faceEntries = faceEntries,
                            client = gui.desktopClient,
                            ctrlState = ctrlState,
                            bottomWidthPercent = guiBottomKbWidthPercent,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .imePadding()
                        )
                    }
                }
                if (keyboardOutsideGui && !split) {
                    GuiKeyboardPanel(
                        keyboardMode = keyboardMode,
                        keyboardCollapsed = keyboardCollapsed,
                        specialKeyBar = settings.specialKeyBar,
                        specialKeyLayoutJson = settings.specialKeyLayoutJson,
                        isSideKeyboard = false,
                        style = kbStyleGui,
                        composing = composing,
                        faceEntries = faceEntries,
                        client = gui.desktopClient,
                        ctrlState = ctrlState,
                        bottomWidthPercent = guiBottomKbWidthPercent,
                        showCandidates = composing.reservesCandidateBar,
                    )
                }
            }
            if (isSideKBGui && landscapePosGui == AppSettings.LANDSCAPE_KB_RIGHT) {
                SideKeyboardColumn(
                    style = kbStyleGui,
                    composing = composing,
                    faceEntries = faceEntries,
                    widthDp = settings.landscapeKeyboardWidthDp,
                    onBytes = { GuiKeyMapper.sendBytes(gui.desktopClient, it) },
                    onKey = { key, mods -> GuiKeyMapper.sendNamedKey(gui.desktopClient, key, mods) },
                    onNamedKey = { key -> gui.desktopClient.tapKey(GuiKeyMapper.keysymForNamed(key)) }
                )
            }
        }
        // ⭐ サイズ調整帯は**緑枠の外**、画面幅いっぱいで出す (0.8.431)。
        // 枠の中に置くと、キーボードの大きさを変えた瞬間に枠が伸び縮みし、
        // その中に居るスライダーの幅まで変わって掴み直しになる (利用者の指摘)。
        // 0.9.1 からは画面の上に**重ねる** — 列に挟むと GUI の領域が縮み、解像度が変わってしまう。
        // 置き場は端末と同じく**いつも上端** (1.2.51)。
        if (keyboardSizeBarOpen) Box(modifier = Modifier.align(Alignment.TopCenter)) {
            KeyboardSizeBar(
                axes = keyboardSizeAxes(
                    settings = settings,
                    isLandscape = isLandscapeGui,
                    isSideKeyboard = isSideKBGui,
                    heightCapDp = kbHeightCapDpGui,
                    onHeightChange = { value ->
                        scope.launch {
                            if (isLandscapeGui) appSettings.setLandscapeKeyboardHeightDp(value)
                            else appSettings.setPortraitKeyboardHeightDp(value)
                        }
                    },
                    onWidthChange = { value ->
                        scope.launch {
                            if (isSideKBGui) appSettings.setLandscapeKeyboardWidthDp(value)
                            else if (isLandscapeGui) appSettings.setLandscapeBottomKeyboardWidthPercent(value)
                            else appSettings.setPortraitKeyboardWidthPercent(value)
                        }
                    },
                ),
                onClose = { keyboardSizeBarOpen = false }
            )
        }
        }

        if (split) {
            GuiKeyboardPanel(
                keyboardMode = keyboardMode,
                keyboardCollapsed = keyboardCollapsed,
                specialKeyBar = settings.specialKeyBar,
                specialKeyLayoutJson = settings.specialKeyLayoutJson,
                isSideKeyboard = isSideKBGui,
                style = kbStyleGui,
                composing = composing,
                faceEntries = faceEntries,
                client = gui.desktopClient,
                ctrlState = ctrlState,
                bottomWidthPercent = guiBottomKbWidthPercent,
                showCandidates = false,
            )
        }

    }

    if (settingsOpen && terminalForSettings != null) {
        SettingsSheet(
            session = terminalForSettings,
            onDismiss = { settingsOpen = false },
            // GUI からは独自テーマ編集シートまでは開かない (端末タブで)。
            onEditCustomTheme = { },
            // 案内はコマンドの手順なので、GUI からでも**端末タブへ移ってから**出す
            // (GUI の上に出しても打つ場所が無く、結果も見えない)。
            onShowGuide = { guide ->
                settingsOpen = false
                GuideHost.current = guide
                SessionManager.setActive(terminalForSettings.id)
            }
        )
    }
    if (snippetsSheetOpen) {
        SnippetsSheet(
            onDismiss = { snippetsSheetOpen = false },
            // 端末は writeBytes だが GUI は keysym 橋渡しで送る (M8-6 T1)。
            onRun = { command -> GuiKeyMapper.sendText(gui.desktopClient, command) },
            onConnect = { profile ->
                // 端末タブ側と同じく、既存の端末タブを使い回さず新しいタブで開く。
                SessionManager.openNew(context).connectSsh(profile)
            },
            onSftp = { profile -> remoteFileTarget = RemoteFileTarget(profile, null) },
            onService = { profile, service ->
                if (service.protocol.opensDesktopTab) {
                    scope.launch {
                        runCatching {
                            RemoteServiceConnector.desktopTarget(profile, service, context)
                        }.onSuccess { target ->
                            SessionManager.openRemoteDesktop(context, target)
                        }.onFailure { error ->
                            android.widget.Toast.makeText(
                                context,
                                error.message ?: error.javaClass.simpleName,
                                android.widget.Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                } else {
                    remoteFileTarget = RemoteFileTarget(profile, service)
                }
            },
            showSshTab = true,
            // 常駐サーバーの管理は端末タブが 1 つでもあれば GUI からも行える。
            serverSession = terminalForSettings
        )
    }

    if (appsSheetOpen) {
        GuiAppsSheet(
            session = gui,
            onDismiss = { appsSheetOpen = false },
        )
    }

    if (clipHistoryOpen) {
        ClipboardHistorySheet(
            onDismiss = { clipHistoryOpen = false },
            // GUI では選んだ本文を keysym 橋渡しでタイプするだけ。システムクリップボードへは
            // 書き戻さない (書き戻すと「貼り付けたのにコピーされた」= 履歴が積み替わるため)。
            onSelect = { text ->
                GuiKeyMapper.sendText(gui.desktopClient, text)
            }
        )
    }
    remoteFileTarget?.let { target ->
        SftpSheet(
            profile = target.profile,
            service = target.service,
            onDismiss = { remoteFileTarget = null },
        )
    }
    // GUI 起動確認 (初回 DL)。OK で起動、やめる→タブを閉じる
    // (パッケージ無しでは表示できないため)。
    pendingGuiStart?.let { (w, h) ->
        DownloadConfirmDialog(
            title = stringResource(R.string.gui_confirm_download_title),
            message = stringResource(R.string.gui_confirm_download_msg),
            confirmLabel = stringResource(R.string.gui_confirm_download_action),
            onConfirm = { pendingGuiStart = null; gui.start(w, h) },
            onCancel = { pendingGuiStart = null; SessionManager.close(gui.id) }
        )
    }

    // 端末タブと同じ常駐終了ダイアログ (常駐サーバー稼働中に🔒をタップしたとき)。
    if (residentDialogOpen) {
        ResidentActionDialog(
            onResetSession = { residentDialogOpen = false; SessionManager.resetToInitial(context) },
            onStopAll = { residentDialogOpen = false; stopEverythingAndQuit(context) },
            onCancel = { residentDialogOpen = false }
        )
    }
}

/** GUI タブのキーボード帯。縦画面では枠の兄弟、横画面では枠内オーバーレイとして使う。 */
@Composable
private fun GuiKeyboardPanel(
    keyboardMode: KeyboardMode,
    keyboardCollapsed: Boolean,
    specialKeyBar: Boolean,
    specialKeyLayoutJson: String,
    isSideKeyboard: Boolean,
    style: KeyboardStyle,
    composing: ComposingState,
    faceEntries: List<KeyboardFaceEntry>,
    client: RemoteDesktopClient,
    ctrlState: MutableState<Boolean>,
    /** 下配置キーボードの幅 (画面幅に対する %)。サイド配置では使わない。 */
    bottomWidthPercent: Float,
    modifier: Modifier = Modifier,
    showCandidates: Boolean = true,
) {
    // ⚠ サイズ調整帯はここに置かない (0.8.431)。この帯は横画面だと**緑枠の内側**の
    // オーバーレイとして描かれるので、キーボードの大きさを変えると枠ごと寸法が変わり、
    // スライダー自身の幅まで動いて操作できなかった。呼び出し側の画面幅いっぱいの場所へ出す。
    Column(modifier = modifier.fillMaxWidth()) {
        // 予測変換が ON で日本語の面の間は、候補が無くてもバーの高さを空けておく (1.1.103)。
        // バーが出たり消えたりするたびにパネルの高さが変わると、枠の外に置いた縦画面では
        // GUI の枠が伸び縮みして解像度が変わる。空けた場所は透明で、触れても GUI へ通る。
        // 端末タブの [ComposingState.reservesCandidateBar] (1.0.140) と同じ考え方。
        if (showCandidates) {
            if (composing.reservesCandidateBar) {
                Box(Modifier.fillMaxWidth().height(CandidateBarHeight)) { CandidateBar(composing = composing) }
            } else {
                CandidateBar(composing = composing)
            }
        }
        if (!keyboardCollapsed) {
            when (keyboardMode) {
                KeyboardMode.CUSTOM -> if (!isSideKeyboard) PhoneScale {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .bottomKeyboardWidth(bottomWidthPercent)
                            .height(style.naturalHeight)
                    ) {
                        TerminalKeyboard(
                            onBytes = { GuiKeyMapper.sendBytes(client, it) },
                            onKey = { key, mods -> GuiKeyMapper.sendNamedKey(client, key, mods) },
                            onNamedKey = { key -> client.tapKey(GuiKeyMapper.keysymForNamed(key)) },
                            composing = composing,
                            style = style,
                            faceEntries = faceEntries,
                        )
                    }
                }
                KeyboardMode.SYSTEM -> if (specialKeyBar) {
                    SpecialKeyBar(
                        layoutJson = specialKeyLayoutJson,
                        fontFamily = style.fontFamily,
                        composing = composing,
                        ctrlState = ctrlState,
                        onBytes = { GuiKeyMapper.sendBytes(client, it) },
                        onKey = { key, mods -> GuiKeyMapper.sendNamedKey(client, key, mods) },
                        onNamedKey = { key -> client.tapKey(GuiKeyMapper.keysymForNamed(key)) },
                    )
                }
            }
        }
    }
}

/**
 * GUI 一式 (X サーバ + WM + D-Bus + distro 固有の必須データ) が選択中 distro に導入済みかを判定する
 * (M8-6 T7 のダウンロード確認ゲート用)。z2gui の `check` と同じ条件を Android 側から軽量に判定する。
 */
private fun guiPackagesInstalled(context: Context, distroId: String, direct: Boolean): Boolean {
    val base = java.io.File(context.filesDir, "distros/$distroId")
    fun hasBin(name: String) =
        java.io.File(base, "usr/bin/$name").exists() || java.io.File(base, "bin/$name").exists()
    val xserver = if (direct) hasBin("Xvfb") else hasBin("Xvnc") || hasBin("Xtigervnc")
    // Alpine の gThumb はこの schema を package dependency に持たないため、既存環境では
    // GUI 基盤のバイナリだけ揃っていても選択直後に GLib-GIO-ERROR で終了する。
    // z2gui が追加導入を始める前に、設定どおりダウンロード確認を出せるようここでも見る。
    val distroDataReady = distroId != "alpine" || java.io.File(
        base,
        Z2TERM_ALPINE_DESKTOP_SCHEMA,
    ).isFile
    return xserver && hasBin("openbox") && hasBin("dbus-daemon") && distroDataReady
}

/**
 * GUI タブ用 TopBar。端末の [TopBar] と同じ並び・見た目を保ちつつ、端末専用ボタン
 * (📋貼付 / CMD スニペット) はグレーアウトする。💡画面消灯ロック / ⌨キーボード切替 /
 * ⚙設定 は GUI でも使えるので有効。
 */
@Composable
private fun GuiTopBar(
    session: GuiSession,
    keyboardMode: KeyboardMode,
    onPaste: () -> Unit,
    onPasteHistory: () -> Unit,
    onOfferClipboardFiles: (() -> Unit)?,
    onOpenSnippets: () -> Unit,
    onOpenApps: () -> Unit,
    /** true = 絶対モード (🖱 を点灯させる)。 */
    pointerAbsolute: Boolean,
    onTogglePointerMode: () -> Unit,
    onToggleKeyboardMode: () -> Unit,
    onToggleKeyboardVisible: () -> Unit,
    onOpenKeyboardSize: () -> Unit,
    keepScreenOn: Boolean,
    onToggleKeepScreenOn: () -> Unit,
    onOpenBrightness: () -> Unit,
    keepAlive: Boolean,
    onToggleKeepAlive: () -> Unit,
    residentLocked: Boolean,
    onLockedKeepAliveTap: () -> Unit,
    toolbarOrder: String,
    toolbarHidden: String,
    onReorderToolbar: (String) -> Unit,
    settingsEnabled: Boolean,
    onOpenSettings: () -> Unit,
    /** true = 横画面の縦レール (0.8.431・§12-7)。 */
    vertical: Boolean = false,
    modifier: Modifier = Modifier
) {
    val label by session.label.collectAsState()
    val toolbarItems = guiToolbarItems(
        keyboardMode = keyboardMode,
        onPaste = onPaste,
        onPasteHistory = onPasteHistory,
        onOfferClipboardFiles = onOfferClipboardFiles,
        onOpenSnippets = onOpenSnippets,
        onOpenApps = onOpenApps,
        pointerAbsolute = pointerAbsolute,
        onTogglePointerMode = onTogglePointerMode,
        onToggleKeyboardMode = onToggleKeyboardMode,
        onToggleKeyboardVisible = onToggleKeyboardVisible,
        onOpenKeyboardSize = onOpenKeyboardSize,
        keepScreenOn = keepScreenOn,
        onToggleKeepScreenOn = onToggleKeepScreenOn,
        onOpenBrightness = onOpenBrightness,
        keepAlive = keepAlive,
        onToggleKeepAlive = onToggleKeepAlive,
        residentLocked = residentLocked,
        onLockedKeepAliveTap = onLockedKeepAliveTap,
    )
    if (vertical) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .background(ZtsBgSecondary)
                .padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = label.take(8),
                color = ZtsGreen,
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            ReorderableToolbar(
                items = toolbarItems,
                hidden = toolbarHidden,
                savedOrder = toolbarOrder,
                onReorder = onReorderToolbar,
                vertical = true,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            )
            ToolbarChip(icon = "⚙", active = false, enabled = settingsEnabled, onClick = onOpenSettings)
        }
        return
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)  // 端末 TopBar と同じく高さ固定 (折り返しで縦に伸びるのを防ぐ)
            .background(ZtsBgSecondary)
            .border(width = 1.dp, color = ZtsBorder)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            color = ZtsGreen,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 140.dp)
        )
        // 残り幅をすべて取る Box に収め、右寄せ。低解像度端末でボタン総幅が画面を超えると
        // 横スクロールで全ボタンに到達できる (はみ出して押せなくなるのを防ぐ・要望)。
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            // 端末 TopBar と同じ並べ替え可能ツールバー。GUI は検索が無く、📋/📜 は keysym 橋渡しで
            // GUI へタイプする (M8-6 T1)。⚙ は端末セッションが無いと押せない (settingsEnabled)。
            ReorderableToolbar(
                items = toolbarItems,
                hidden = toolbarHidden,
                savedOrder = toolbarOrder,
                onReorder = onReorderToolbar,
                modifier = Modifier.horizontalScroll(rememberScrollState())
            )
        }
        // ⚙ 設定は並べ替えにも非表示指定にも入れず、常に右端に固定する (要望)。
        ToolbarChip(
            icon = "⚙",
            active = false,
            enabled = settingsEnabled,
            onClick = onOpenSettings
        )
        // 状態名 (CONNECTED 等) は表示しない: 幅が狭いと崩れる & 実用上見ないため (要望で削除)。
    }
}

/**
 * GUI タブのツールバー項目 (横並び / 縦レールで共有する)。
 *
 * 端末との違いは、検索とログが無いことと **🖱 (カーソルの相対/絶対) が在ること**。
 * 📋/📜 は keysym 橋渡しで GUI へタイプする (M8-6 T1)。
 */
@Composable
private fun guiToolbarItems(
    keyboardMode: KeyboardMode,
    onPaste: () -> Unit,
    onPasteHistory: () -> Unit,
    onOfferClipboardFiles: (() -> Unit)?,
    onOpenSnippets: () -> Unit,
    onOpenApps: () -> Unit,
    pointerAbsolute: Boolean,
    onTogglePointerMode: () -> Unit,
    onToggleKeyboardMode: () -> Unit,
    onToggleKeyboardVisible: () -> Unit,
    onOpenKeyboardSize: () -> Unit,
    keepScreenOn: Boolean,
    onToggleKeepScreenOn: () -> Unit,
    onOpenBrightness: () -> Unit,
    keepAlive: Boolean,
    onToggleKeepAlive: () -> Unit,
    residentLocked: Boolean,
    onLockedKeepAliveTap: () -> Unit,
): List<ToolbarItem> = listOfNotNull(
    ToolbarItem(ToolbarButtons.PASTE, "📋", stringResource(R.string.tb_paste), onClick = onPaste, onDoubleClick = onPasteHistory),
    onOfferClipboardFiles?.let { offer ->
        ToolbarItem(
            ToolbarButtons.CLIPBOARD_FILE,
            "📎",
            stringResource(R.string.tb_clipboard_file),
            onClick = offer,
        )
    },
    ToolbarItem(ToolbarButtons.SNIPPETS, "📜", stringResource(R.string.tb_snippets), onClick = onOpenSnippets),
    // ☰ アプリ一覧 (0.8.499)。⭐ **GUI タブにしか出さない。**
    // GUI の中でアプリを起こす入口が「デスクトップの長押し (右クリック)」しか無く、
    // 指では出しにくいので常設のボタンにする。中身は z2menu が決める (GuiAppCatalog)。
    ToolbarItem(ToolbarButtons.APPS, "☰", stringResource(R.string.tb_apps), onClick = onOpenApps),
    // 🖱 カーソルの相対/絶対切替 (0.8.431)。⭐ **GUI タブにしか出さない。**
    // 0.8.430 まではこれが 📜 のダブルタップに隠れていて、⚠ **画面のどこにも出ていないうえ
    // 「コマンド一覧」と意味が繋がらない**ので誰も辿り着けなかった (利用者の指摘)。
    // GUI ではボタンが 5 個しか無く枠が空いているので、隠すのをやめて 1 個のボタンにする。
    // 点灯 = 絶対モード。
    ToolbarItem(
        ToolbarButtons.POINTER_MODE, "🖱", stringResource(R.string.tb_pointer_mode),
        active = pointerAbsolute,
        onClick = onTogglePointerMode
    ),
    ToolbarItem(ToolbarButtons.SCREEN_ON, if (keepScreenOn) "💡" else "🔅", stringResource(R.string.tb_screen_on), active = keepScreenOn, onClick = onToggleKeepScreenOn, onDoubleClick = onOpenBrightness),
    keepAliveToolbarItem(residentLocked, keepAlive, onToggleKeepAlive, onLockedKeepAliveTap),
    ToolbarItem(
        ToolbarButtons.KEYBOARD, "⌨", stringResource(R.string.tb_keyboard),
        active = keyboardMode == KeyboardMode.SYSTEM,
        onClick = onToggleKeyboardMode,
        onDoubleClick = onToggleKeyboardVisible,
        onTripleClick = onOpenKeyboardSize
    )
)

@Composable
private fun TopBar(
    session: TerminalSession,
    keyboardMode: KeyboardMode,
    onPaste: () -> Unit,
    onPasteHistory: () -> Unit,
    onToggleKeyboardMode: () -> Unit,
    onToggleKeyboardVisible: () -> Unit,
    onOpenKeyboardSize: () -> Unit,
    onOpenSettings: () -> Unit,
    keepScreenOn: Boolean,
    onToggleKeepScreenOn: () -> Unit,
    onOpenBrightness: () -> Unit,
    keepAlive: Boolean,
    onToggleKeepAlive: () -> Unit,
    residentLocked: Boolean,
    onLockedKeepAliveTap: () -> Unit,
    toolbarOrder: String,
    toolbarHidden: String,
    onReorderToolbar: (String) -> Unit,
    onOpenSnippets: () -> Unit,
    logRecording: Boolean,
    onToggleLog: () -> Unit,
    onOpenLogSettings: () -> Unit,
    searchActive: Boolean = false,
    onToggleSearch: () -> Unit = {},
    /** true = 横画面の縦レール (0.8.431・§12-7)。並びを縦にし、ラベルを短く出す。 */
    vertical: Boolean = false,
    modifier: Modifier = Modifier
) {
    val label by session.label.collectAsState()
    val ui by session.uiState.collectAsState()
    // タブ名 (シェルのタイトル等) は出さず、OS 識別子だけを固定字数で表示する (要望)。
    // これでラベルが伸びて右側のボタンを押し出す事故が無くなり、ボタンが必ず収まる。
    // 物理キーボードのかなモード。⚠ 入力メソッドと端末画面は同じプロセスなので、
    // [KanaModeState] を直接見れば足りる (呼び出し側に引数を増やさない)。
    val kanaMode by KanaModeState.enabled.collectAsState()
    val toolbarItems = terminalToolbarItems(
        keyboardMode = keyboardMode,
        onPaste = onPaste,
        onPasteHistory = onPasteHistory,
        onToggleKeyboardMode = onToggleKeyboardMode,
        onToggleKeyboardVisible = onToggleKeyboardVisible,
        onOpenKeyboardSize = onOpenKeyboardSize,
        keepScreenOn = keepScreenOn,
        onToggleKeepScreenOn = onToggleKeepScreenOn,
        onOpenBrightness = onOpenBrightness,
        keepAlive = keepAlive,
        onToggleKeepAlive = onToggleKeepAlive,
        residentLocked = residentLocked,
        onLockedKeepAliveTap = onLockedKeepAliveTap,
        onOpenSnippets = onOpenSnippets,
        logRecording = logRecording,
        onToggleLog = onToggleLog,
        onOpenLogSettings = onOpenLogSettings,
        searchActive = searchActive,
        onToggleSearch = onToggleSearch,
        kanaMode = kanaMode,
    )
    if (vertical) {
        // 縦レール: ラベル → ツールバー (縦スクロール) → ⚙ (下端固定)。
        // ⚠ ⚙ はレールでも「いちばん端に固定」を守る (横並びのときの右端と同じ約束)。
        Column(
            modifier = modifier
                .fillMaxWidth()
                .background(ZtsBgSecondary)
                .padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = ui.mode.ifBlank { label }.take(8),
                color = ZtsGreen,
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            ReorderableToolbar(
                items = toolbarItems,
                hidden = toolbarHidden,
                savedOrder = toolbarOrder,
                onReorder = onReorderToolbar,
                vertical = true,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            )
            ToolbarChip(icon = "⚙", active = false, enabled = true, onClick = onOpenSettings)
        }
        return
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            // 高さを固定。以前はラベル(タブ名)が長いと折り返して Row が縦に伸び、
            // 右端のステータスも押し出されて見えなくなっていた。固定高 + 各テキスト 1 行で防ぐ。
            .height(48.dp)
            .background(ZtsBgSecondary)
            .border(width = 1.dp, color = ZtsBorder)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val osLabel = ui.mode.ifBlank { label }.take(10)
        Text(
            text = osLabel,
            color = ZtsGreen,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 96.dp)
        )
        // 残り幅をすべて取る Box に収め、右寄せ。低解像度端末でボタン総幅が画面を超えると
        // 横スクロールで全ボタンに到達できる (はみ出して押せなくなるのを防ぐ・要望)。
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            ReorderableToolbar(
                items = toolbarItems,
                hidden = toolbarHidden,
                savedOrder = toolbarOrder,
                onReorder = onReorderToolbar,
                modifier = Modifier.horizontalScroll(rememberScrollState())
            )
        }
        // ⚙ 設定は並べ替えにも非表示指定にも入れず、常に右端に固定する (要望)。
        // 他のボタンをどう並べ替えても・どれだけ隠しても、設定の位置だけは動かない。
        ToolbarChip(
            icon = "⚙",
            active = false,
            enabled = true,
            onClick = onOpenSettings
        )
        // 状態名 (RUNNING 等) は表示しない: 幅が狭いと崩れる & 実用上見ないため (要望で削除)。
    }
}

/**
 * 縦書きタブ名の最大文字数。これを超えたら「…」を足して打ち切る。
 * ⚠ **高さの上限**として効く (1 文字 = 1 行なので、増やすとタブ 1 枚が縦に伸びて
 * 一度に見えるタブが減る)。
 */
private const val VERTICAL_TAB_CHARS = 8

/** 隠しのブロードキャストボタンを出しておく時間。 */
private const val BROADCAST_REVEAL_MS = 4000L

/** 横画面レールのツールバー列の幅。チップ (約 36dp) + 左右の余白。 */
private val RAIL_TOOLBAR_WIDTH = 48.dp

/**
 * ツールバーとタブの置き場 (§12-7・0.8.431 / 0.8.433 で 2 列化)。
 *
 * ⛔ **縦画面でも横画面でも上に 2 段積む**のが 0.8.430 までの形だった。横画面は画面高さが
 * 350〜400dp しか無いので、**48dp + 約 40dp = 高さの 1/4** をここで失っていた
 * (キーボードを出すと本体がほとんど残らない)。
 * ⇒ **横画面ではツールバーとタブを縦のレールにして左右どちらかへ寄せる。** 横は幅が余っていて
 * 高さが足りないので、余っている方から取る。
 *
 * ⛔ **2 つを 1 列に積まない (0.8.433・利用者の指摘)。** 0.8.432 は 1 列にツールバーとタブを
 * 縦に並べたが、**縦画面では 2 段なのに横画面だけ 1 段**になり、境目が分からず狭かった。
 * ⇒ **縦画面の 2 段をそのまま 90 度倒した「2 列」にする。** 列ごとに枠線を引いて境目を出す。
 *
 * ⛔ **タブは縦のレールに立てない (1.0.81・利用者の指摘)。** 0.8.433〜1.0.79 はタブも縦の列にして
 * いたが、**タブ名が 1 字ずつ縦に並んで読みにくかった**。⇒ **横画面でもタブは本体の上に横向きで置き、
 * 縦のレールはツールバーだけにする。** ツールバーの列は画面の高さいっぱいを取る (タブより優先)。 タブバー 1 段ぶん高さを使うが、ツールバーの段は横へ逃がした
 * ままなので、0.8.430 までの「2 段積み」よりは広い。
 *
 * @param railVertical true = 横画面 (ツールバーだけ縦レール)。false なら上に 2 段積む。
 * @param railOnLeft   ツールバーのレールを画面の左に出すか (設定 `landscapeRailPosition`)。
 * @param toolbar ツールバー列。引数の Boolean をそのまま `vertical` へ渡す。
 * @param tabs    タブ列。どちらの向きでも横向き (`vertical` は常に false)。
 * @param content 本体。引数は本体が使える高さ (キーボードの高さの上限を決めるのに使う。
 *   [keyboardHeightCapDp])。
 */
@Composable
private fun TabScaffold(
    railVertical: Boolean,
    railOnLeft: Boolean,
    modifier: Modifier = Modifier,
    toolbar: @Composable ColumnScope.(vertical: Boolean) -> Unit,
    tabs: @Composable ColumnScope.(vertical: Boolean) -> Unit,
    content: @Composable ColumnScope.(contentHeight: Dp) -> Unit,
) {
    // 本体の実際の高さを測って content に渡す。
    @Composable
    fun Body(bodyModifier: Modifier) {
        BoxWithConstraints(modifier = bodyModifier) {
            val contentHeight = maxHeight
            Column(modifier = Modifier.fillMaxSize()) { content(contentHeight) }
        }
    }
    if (!railVertical) {
        Column(modifier = modifier) {
            toolbar(false)
            tabs(false)
            Body(Modifier.weight(1f).fillMaxWidth())
        }
        return
    }
    // ⭐ ツールバーの列が画面の高さいっぱいを取り、タブバーは本体の上だけに置く (利用者の指摘:
    // ツールバーのほうが優先)。タブを画面幅いっぱいにするとツールバーの列が短くなっていた。
    Row(modifier = modifier) {
        @Composable
        fun ToolbarLane() {
            Column(
                modifier = Modifier
                    .width(RAIL_TOOLBAR_WIDTH)
                    .fillMaxHeight()
                    .background(ZtsBgSecondary)
                    .border(width = 1.dp, color = ZtsBorder),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { toolbar(true) }
        }
        if (railOnLeft) ToolbarLane()
        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            tabs(false)
            Body(Modifier.weight(1f).fillMaxWidth())
        }
        if (!railOnLeft) ToolbarLane()
    }
}

/**
 * 端末タブのツールバー項目 (横並び / 縦レールで共有する)。
 *
 * 既定の並び (左→右・上→下): 貼付 / コマンド一覧 / 画面消灯ロック / 常駐ロック / 検索 / キーボード切替 / ログ。
 * 常駐ロック (バックグラウンド常駐トグル) は画面消灯ロックの次に置く (要望)。
 * 各ボタンは長押しドラッグで並べ替え可・長押し中は簡易説明をポップアップ表示する。
 * 設定で隠したボタンは [ReorderableToolbar] の `hidden` で除かれる (設定 › ツールバー)。
 */
@Composable
private fun terminalToolbarItems(
    keyboardMode: KeyboardMode,
    onPaste: () -> Unit,
    onPasteHistory: () -> Unit,
    onToggleKeyboardMode: () -> Unit,
    onToggleKeyboardVisible: () -> Unit,
    onOpenKeyboardSize: () -> Unit,
    keepScreenOn: Boolean,
    onToggleKeepScreenOn: () -> Unit,
    onOpenBrightness: () -> Unit,
    keepAlive: Boolean,
    onToggleKeepAlive: () -> Unit,
    residentLocked: Boolean,
    onLockedKeepAliveTap: () -> Unit,
    onOpenSnippets: () -> Unit,
    logRecording: Boolean,
    onToggleLog: () -> Unit,
    onOpenLogSettings: () -> Unit,
    searchActive: Boolean,
    onToggleSearch: () -> Unit,
    kanaMode: Boolean,
): List<ToolbarItem> = listOf(
    ToolbarItem(ToolbarButtons.PASTE, "📋", stringResource(R.string.tb_paste), onClick = onPaste, onDoubleClick = onPasteHistory),
    ToolbarItem(ToolbarButtons.SNIPPETS, "📜", stringResource(R.string.tb_snippets), onClick = onOpenSnippets),
    ToolbarItem(ToolbarButtons.SCREEN_ON, if (keepScreenOn) "💡" else "🔅", stringResource(R.string.tb_screen_on), active = keepScreenOn, onClick = onToggleKeepScreenOn, onDoubleClick = onOpenBrightness),
    keepAliveToolbarItem(residentLocked, keepAlive, onToggleKeepAlive, onLockedKeepAliveTap),
    ToolbarItem(ToolbarButtons.SEARCH, "🔍", stringResource(R.string.tb_search), active = searchActive, onClick = onToggleSearch),
    // ⚠ **かなモード中は「あ」にする** (0.8.546・利用者の指摘)。物理キーボードでは画面に
    // キーの絵が出ないので、どこかに印が無いと「英数のつもりでかなが出る」を毎回踏む。
    // ⛔ 印を入力メソッドの窓 (端末の上に浮く) へ置くと端末の文字と重なるので、この席で示す。
    ToolbarItem(
        ToolbarButtons.KEYBOARD, if (kanaMode) "あ" else "⌨", stringResource(R.string.tb_keyboard),
        active = keyboardMode == KeyboardMode.SYSTEM,
        onClick = onToggleKeyboardMode,
        onDoubleClick = onToggleKeyboardVisible,
        onTripleClick = onOpenKeyboardSize
    ),
    // 端末ログ: 短押し=記録の開始/停止、ダブルタップ=詳細設定。記録中は 🔴、停止中は ⚪
    // (録画ボタンの慣習で状態が一目で分かる。active の緑ハイライトも併せて点く)。
    ToolbarItem(ToolbarButtons.LOG, if (logRecording) "🔴" else "⚪", stringResource(R.string.tb_log), active = logRecording, onClick = onToggleLog, onDoubleClick = onOpenLogSettings)
)

// ツールバーのアクション id (並び順・非表示指定の永続化キー) は [ToolbarButtons] に集約。
// 設定シートの「ツールバー」セクションと同じ定義を共有するため。

/** ツールバーの 1 ボタン。[id] は並び順の保存キー、[active] は緑ハイライト、[description] は長押し説明。 */
private class ToolbarItem(
    val id: String,
    val icon: String,
    val description: String,
    val active: Boolean = false,
    val enabled: Boolean = true,
    // 押せるが薄く見せる (例: 常駐サーバー稼働中の🔒 = 解除不可のロック表示)。enabled=false と違い
    // タップ自体は受け付ける (タップで代替アクションのダイアログを開くため)。
    val dimmed: Boolean = false,
    val onClick: () -> Unit,
    // 設定時のみ有効化されるダブル/トリプルタップ動作。
    val onDoubleClick: (() -> Unit)? = null,
    val onTripleClick: (() -> Unit)? = null
)

/**
 * 🔒 バックグラウンド常駐トグルのツールバー項目を作る (端末 / GUI 共通)。
 *
 * 常駐サーバー稼働中 ([residentLocked]=true) はプロセスが生き続けるため、🔒 を OFF にしても
 * セッションは消えない (最近履歴からのスワイプも効かない)。そこで ON 表示のまま薄くロックし、
 * タップではトグルせず終了ダイアログ ([onLockedTap]) を開く。非稼働時は通常のトグル。
 */
@Composable
private fun keepAliveToolbarItem(
    residentLocked: Boolean,
    keepAlive: Boolean,
    onToggle: () -> Unit,
    onLockedTap: () -> Unit,
): ToolbarItem = if (residentLocked) {
    ToolbarItem(
        ToolbarButtons.KEEP_ALIVE, "🔒",
        stringResource(R.string.tb_keep_alive_locked),
        active = true, dimmed = true, onClick = onLockedTap
    )
} else {
    ToolbarItem(
        ToolbarButtons.KEEP_ALIVE, if (keepAlive) "🔒" else "🔓",
        stringResource(R.string.tb_keep_alive),
        active = keepAlive, onClick = onToggle
    )
}

/**
 * 並べ替え可能なツールバー (要望)。
 *  - 通常タップ = そのボタンの動作。
 *  - 長押し = つかんで左右ドラッグで並べ替え + 簡易説明ポップアップを表示。
 * 並びは [savedOrder] (カンマ区切り id) から復元し、変更を [onReorder] で永続化する。
 * [hidden] (カンマ区切り id) に入っているボタンは描かない (設定 › ツールバーで指定)。
 * 隠したボタンの id は [savedOrder] に残したままにして、出し直したときに元の位置へ戻す。
 */
@Composable
private fun ReorderableToolbar(
    items: List<ToolbarItem>,
    savedOrder: String,
    onReorder: (String) -> Unit,
    modifier: Modifier = Modifier,
    hidden: String = "",
    /** true = 横画面の縦レール。並びも長押しドラッグの向きも縦になる (0.8.431)。 */
    vertical: Boolean = false
) {
    val hiddenIds = remember(hidden) { ToolbarButtons.parseHidden(hidden) }
    val shown = items.filter { it.id !in hiddenIds }
    val present = shown.map { it.id }
    val byId = shown.associateBy { it.id }

    // 保存する並びは「隠しているボタンも含めた全体」にする。表示中のボタンだけを保存すると
    // 隠した id が保存値から消え、出し直したときに末尾へ飛んでしまうため。
    // 全体の並びの「表示されている位置」だけを、今の表示順で埋め直す ([ToolbarButtons.normalizeOrder])。
    val allIds = items.map { it.id }
    // 掴む・入れ替える・保存が返るまで自分の並びを保つ、は縦の一覧 (常駐サーバー / 自動化) と
    // 同じ [ReorderState] に任せる。ツールバーはハンドルを置けないので長押しで掴む。
    val reorder = rememberReorderState(spacing = 8.dp, vertical = vertical) { shownOrder ->
        onReorder(ToolbarButtons.normalizeOrder(savedOrder, allIds, hiddenIds, shownOrder))
    }
    // ⭐ **並びはコンポジションのその場で決める。**
    // 以前は空のリストを LaunchedEffect で埋めていたので、タブを切り替えた最初の 1 フレームだけ
    // ボタンが 0 個 → 次のフレームで全部並ぶ、という動きになっていた。CLI ↔ GUI を行き来する
    // たびに「アイコンが一瞬並び替わる」と見えていたのはこれ (0.8.509 で修正)。
    val savedIds = ToolbarButtons.parseOrder(savedOrder)
    reorder.sync(ToolbarButtons.mergeOrder(savedIds, present))
    // 壊れた保存値 (同じ id が二重) を見つけたら、その場で正規化して書き戻す。
    // 表示は mergeOrder が畳むので直るが、保存値を直さないと壊れたまま残り、
    // 次に隠す/出すを切り替えたときにまた表面化する (0.8.212 で修正した不具合)。
    LaunchedEffect(savedOrder) {
        if (savedIds.size != savedIds.distinct().size) {
            onReorder(savedIds.distinct().joinToString(","))
        }
    }

    // 1 ボタンぶんの中身。並べる向きが変わっても中身は同じなので、ここで 1 回だけ書く。
    val chips: @Composable (String) -> Unit = { id ->
        val item = byId[id]
        if (item != null) {
            val isDrag = reorder.draggingId == id
            Box(
                modifier = Modifier
                    .reorderItem(reorder, id)
                    .reorderLongPressHandle(reorder, id)
            ) {
                ToolbarChip(
                    icon = item.icon,
                    active = item.active,
                    enabled = item.enabled,
                    dimmed = item.dimmed,
                    onClick = item.onClick,
                    onDoubleClick = item.onDoubleClick,
                    onTripleClick = item.onTripleClick
                )
                if (isDrag) ToolbarTooltip(item.description)
            }
        }
    }
    if (vertical) {
        Column(
            modifier = modifier,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            reorder.order.forEach { id -> key(id) { chips(id) } }
        }
    } else {
        Row(
            modifier = modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            reorder.order.forEach { id -> key(id) { chips(id) } }
        }
    }
}

/** ツールバー 1 ボタンの見た目 (active=緑ハイライト / enabled=false でグレーアウト)。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ToolbarChip(
    icon: String,
    active: Boolean,
    enabled: Boolean,
    dimmed: Boolean = false,
    onClick: () -> Unit,
    onDoubleClick: (() -> Unit)? = null,
    onTripleClick: (() -> Unit)? = null
) {
    // dimmed = 押せるが薄く (常駐ロック等)。enabled=false のグレーアウトとは別で、色は活かしたまま
    // 半透明にして「有効だが今は解除できない」を伝える。
    val dim = if (dimmed) 0.4f else 1f
    val bg = when {
        !enabled -> ZtsBgCard.copy(alpha = 0.35f)
        active -> ZtsGreen.copy(alpha = dim)
        else -> ZtsBgCard.copy(alpha = dim)
    }
    val fg = when {
        !enabled -> ZtsTextSecondary.copy(alpha = 0.4f)
        active -> Color.Black.copy(alpha = dim)
        else -> ZtsTextPrimary.copy(alpha = dim)
    }
    val border = when {
        !enabled -> ZtsBorder.copy(alpha = 0.35f)
        active -> ZtsGreen.copy(alpha = dim)
        else -> ZtsBorder.copy(alpha = dim)
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .then(
                when {
                    !enabled -> Modifier
                    onTripleClick != null -> Modifier.multiTapClickable(
                        onClick = onClick,
                        onDoubleClick = onDoubleClick ?: onClick,
                        onTripleClick = onTripleClick
                    )
                    onDoubleClick != null -> Modifier.combinedClickable(
                        onClick = onClick,
                        onDoubleClick = onDoubleClick
                    )
                    else -> Modifier.clickable(onClick = onClick)
                }
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = icon, color = fg, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
    }
}

/**
 * 1 / 2 / 3 回タップを同じボタンで共存させる。
 *
 * Compose の [combinedClickable] はダブルまでなので、3 回目を待てる項目だけ自前で
 * 確定する。単タップを 1 回目で即実行すると、トリプルタップの途中でキーボード方式が
 * 切り替わってしまう。ダブルも同様に、3 回目の待ち時間が終わったときだけ確定する。
 */
@Composable
private fun Modifier.multiTapClickable(
    onClick: () -> Unit,
    onDoubleClick: () -> Unit,
    onTripleClick: () -> Unit,
): Modifier {
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnDoubleClick by rememberUpdatedState(onDoubleClick)
    val currentOnTripleClick by rememberUpdatedState(onTripleClick)
    val timeoutMs = LocalViewConfiguration.current.doubleTapTimeoutMillis.toLong()
    val scope = rememberCoroutineScope()
    return pointerInput(timeoutMs) {
        var tapCount = 0
        var lastTapAt = 0L
        var resolveJob: Job? = null
        detectTapGestures(
            onTap = {
                val now = SystemClock.uptimeMillis()
                tapCount = if (lastTapAt != 0L && now - lastTapAt <= timeoutMs) {
                    tapCount + 1
                } else {
                    1
                }
                lastTapAt = now
                resolveJob?.cancel()

                if (tapCount >= 3) {
                    tapCount = 0
                    lastTapAt = 0L
                    currentOnTripleClick()
                } else {
                    resolveJob = scope.launch {
                        delay(timeoutMs)
                        val resolvedCount = tapCount
                        tapCount = 0
                        lastTapAt = 0L
                        if (resolvedCount == 2) currentOnDoubleClick() else currentOnClick()
                    }
                }
            }
        )
    }
}

/** 長押し中にボタンの真上へ出す簡易説明ポップアップ。 */
@Composable
private fun ToolbarTooltip(text: String) {
    val density = LocalDensity.current
    // チップの上に出しつつ、**必ず画面内に収める**。⚠ 縦レール (横画面) ではチップが
    // 画面の端から 40dp ほどの所に居るので、中央揃えのままだと説明が画面外へ出て読めない
    // (0.8.431)。タブの長押しポップアップと同じクランプの作法に揃える。
    val gapPx = with(density) { 8.dp.roundToPx() }
    val marginPx = with(density) { 4.dp.roundToPx() }
    val positionProvider = remember(gapPx, marginPx) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize
            ): IntOffset {
                val centerX = anchorBounds.left + anchorBounds.width / 2
                val maxX = (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx)
                val x = (centerX - popupContentSize.width / 2).coerceIn(marginPx, maxX)
                val maxY = (windowSize.height - popupContentSize.height - marginPx).coerceAtLeast(marginPx)
                val y = (anchorBounds.top - popupContentSize.height - gapPx).coerceIn(marginPx, maxY)
                return IntOffset(x, y)
            }
        }
    }
    Popup(
        popupPositionProvider = positionProvider,
        properties = PopupProperties(focusable = false, clippingEnabled = false)
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(ZtsGreen)
                .border(1.dp, ZtsBorder, RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Text(
                text = text,
                color = Color.Black,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TopBarIconButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    // 無効時はグレーアウト (GUI タブで端末専用ボタンを残しつつ押せなくする)。
    val bg = if (enabled) ZtsBgCard else ZtsBgCard.copy(alpha = 0.35f)
    val border = if (enabled) ZtsBorder else ZtsBorder.copy(alpha = 0.35f)
    val fg = if (enabled) ZtsTextPrimary else ZtsTextSecondary.copy(alpha = 0.4f)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

/**
 * 複数行の貼り付けを、貼る前に見せる帯 (0.8.232)。
 *
 * 📋 は押した瞬間に入るので、コピー元がコードのかたまりだと**何行入ったのか分からないまま**
 * ⏎ を押すことになる。**改行を含むときだけ**この帯を出す — 1 行の貼り付けは今までどおり
 * 即挿入で、そこを広げると一番よく押すボタンが 2 タップになって台無しになる。
 *
 * bracketed paste を使うシェルでは、貼っても**実行はしない** (入力行に入るだけ)。
 * ⚠ 使わないシェル (Alpine 標準の ash など) は改行のたびにその行を実行するので、
 * [runsEachLine] のときは中身の代わりにそのことを出す。
 * 寸法と置き方は [SearchBar] に揃えてある (同じ場所に出る帯が 2 種類あるので)。
 */
@Composable
private fun PastePreviewBar(
    text: String,
    /** 送り先のタブ数。ブロードキャストで 2 以上のときだけ「N タブへ」を出す (1.0.147)。 */
    targets: Int = 1,
    /** 送り先のどれかが bracketed paste を使っておらず、改行で行が実行される。 */
    runsEachLine: Boolean = false,
    onPaste: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lines = remember(text) { text.lines() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            // 見落とし対策 (0.8.255): 帯そのものをアクセント色で塗る。
            // 以前は背景も枠も周囲と同系の暗色で、**出ていることに気付けず貼らずに進んでしまう**
            // という報告があった。薄く敷くだけ (12%) では**端末の文字が透けて帯に見えない**と
            // 再度指摘されたので、ほぼ不透明まで上げた。0.8.259 で**透明度 20% (= 不透明度
            // 80%)** に落ち着かせた。⚠ ここを薄くしたぶん前景は濃くすること — 地が透ける
            // ほど下の端末文字と混ざって、薄い前景から先に読めなくなる。
            // 出る場所は変えない (SearchBar と同じ位置) — 動かすと「どこに出るか」の
            // 学習が無駄になるので、強めるのは色と押しやすさだけにする。
            .background(ZtsGreen.copy(alpha = 0.8f))
            .border(width = 2.dp, color = ZtsGreen)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 何の帯かを一目で分からせる。ツールバーの 📋 と同じ絵文字にして結び付ける。
        Text(text = "📋", fontSize = 14.sp, maxLines = 1)
        // 行数を先頭に置く。ここでいちばん効く情報は「何行入るか」。
        Text(
            text = pluralStringResource(R.plurals.paste_preview_lines, lines.size, lines.size),
            color = ZtsBgPrimary,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        if (targets > 1) Text(
            text = stringResource(R.string.broadcast_paste_targets, targets),
            color = ZtsBgPrimary,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        // 中身は最大 2 行だけ覗かせる (全文を見せる場所ではない)。
        Text(
            text = if (runsEachLine) "⚠ " + stringResource(R.string.paste_preview_runs_each_line)
            else lines.take(2).joinToString(" ⏎ ") { it.trim() },
            // 緑地なので二次情報も暗色。⚠ ここは**細字にも薄くもしない** (0.8.259) —
            // 11sp の等幅で細いままだと「何を貼るのか」が読めず、帯を出した意味が消える。
            // 主役 (行数と「貼る」) との差は**文字の大きさ**だけで付ける。
            color = ZtsBgPrimary,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        // 「貼る」は**塗りつぶし**にする。文字だけだとラベルに見えて押せると分からず、
        // 帯を出した意味が無くなる (実機報告)。ここは画面で唯一の主ボタンなので迷わせない。
        // ⚠ 帯が緑地なので、ボタンは**暗い地に緑文字**で抜く (緑地に緑ボタンでは溶ける)。
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(ZtsBgPrimary)
                .clickable(onClick = onPaste)
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(
                text = stringResource(R.string.paste_preview_do),
                color = ZtsGreen,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .clickable(onClick = onDismiss)
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            // 緑地なので暗色。ただし主役の「貼る」より弱く見せたいので薄める。
            Text(
                text = "✕",
                color = ZtsBgPrimary.copy(alpha = 0.7f),
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

/**
 * この画面だけの明るさを決める帯 (0.8.234)。🔅 のダブルタップで開く。
 *
 * 中身は**スライダー 1 本 +「戻す」+ ✕** だけ。設定画面へは行かせない — 眩しいのは
 * 「いま」なので、その場で終わる操作にする。既定は「OS に任せる」で、触ったときだけ
 * 効くから**モードが増えない**。決めた値は設定に残る (0.8.242)。
 *
 * [onChange] はドラッグ中に何度も呼ばれる**表示用**、[onCommit] は指を離したときの
 * **保存用**。分けないと、つまみを動かすたびに DataStore へ書きに行くことになる。
 */
@Composable
private fun BrightnessBar(
    level: Float?,
    onChange: (Float) -> Unit,
    onCommit: () -> Unit,
    onReset: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .background(ZtsBgSecondary)
            .border(width = 1.dp, color = ZtsBorder)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(text = "◐", color = ZtsGreen, fontSize = 14.sp, fontFamily = FontFamily.Monospace)
        Slider(
            value = level ?: 1f,
            onValueChange = onChange,
            onValueChangeFinished = onCommit,
            valueRange = MIN_BRIGHTNESS..1f,
            colors = SliderDefaults.colors(
                thumbColor = ZtsGreen,
                activeTrackColor = ZtsGreen,
                inactiveTrackColor = ZtsBorder
            ),
            modifier = Modifier.weight(1f)
        )
        // 「戻す」は常に出しておく。暗くしすぎたときの出口が無いと怖くて触れない。
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .clickable(onClick = onReset)
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Text(
                text = stringResource(R.string.brightness_reset),
                color = ZtsTextSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .clickable(onClick = onClose)
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Text(text = "✕", color = ZtsTextSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
    }
}

/**
 * スクロールバック検索バー。端末領域の上端にオーバーレイする。
 * 入力フィールド + 件数 (現在/総数) + ↑(前) + ↓(次) + ✕(閉じる)。
 *
 * 内蔵キーボード時は OS IME を出さない代わりに、キャレット (点滅する縦棒) を自前で描く。
 * タップした位置にキャレットが移動し、そこへ挿入 / そこから削除できる ([cursor]/[onCursorChange])。
 *
 * [composingText] は内蔵キーボードの**変換中 (確定前) のかな**。確定しないと検索語に入らないので、
 * これを出さないと**打っている最中は画面がまったく変わらない** — 端末では下線付きで見えるものが
 * 検索バーだけ見えず、「内蔵キーボードで日本語が打てない」ようにしか見えなかった (0.8.275)。
 */
@Composable
private fun SearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    cursor: Int,
    onCursorChange: (Int) -> Unit,
    systemKeyboard: Boolean,
    composingText: String,
    matchCount: Int,
    currentIndex: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusRequester = remember { FocusRequester() }
    // システムキーボード使用時のみ、開いた直後にフォーカスを当てて OS IME を出す。
    // 独自(内蔵)キーボード時は OS IME を出さず、内蔵キーボードからの入力を受ける
    // (検索バーの OS IME と画面下の内蔵キーボードが二重に出るのを防ぐ・要望)。
    LaunchedEffect(systemKeyboard) {
        if (systemKeyboard) runCatching { focusRequester.requestFocus() }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .background(ZtsBgSecondary)
            .border(width = 1.dp, color = ZtsBorder)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(6.dp))
                .background(ZtsBgCard)
                .border(1.dp, ZtsBorder, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (systemKeyboard) {
                if (query.isEmpty()) {
                    Text(
                        text = stringResource(R.string.search_hint),
                        color = ZtsTextSecondary,
                        fontSize = 14.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = ZtsTextPrimary,
                        fontSize = 14.sp,
                        fontFamily = FontFamily.Monospace
                    ),
                    cursorBrush = SolidColor(ZtsGreen),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onNext() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                )
            } else {
                // 独自キーボード時。BasicTextField(readOnly) だとキャレットが一切出ず、
                // 末尾の追記/削除しかできなかったため、表示とキャレットを自前で描く。
                SearchQueryField(
                    query = query,
                    cursor = cursor,
                    composingText = composingText,
                    onCursorChange = onCursorChange
                )
            }
        }
        Text(
            text = stringResource(
                R.string.search_count,
                if (matchCount == 0) 0 else currentIndex + 1,
                matchCount
            ),
            color = ZtsTextSecondary,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace
        )
        TopBarIconButton(label = stringResource(R.string.search_prev), onClick = onPrev)
        TopBarIconButton(label = stringResource(R.string.search_next), onClick = onNext)
        TopBarIconButton(label = stringResource(R.string.search_close), onClick = onClose)
    }
}

/**
 * 内蔵キーボード用の検索語表示。OS IME を出さずにキャレットを描く。
 *  - タップした文字位置へキャレットを移動 ([TextLayoutResult.getOffsetForPosition])
 *  - 点滅する縦棒でキャレット位置を示す
 *  - 語が幅を超えたら、キャレットが常に見えるよう横スクロールする
 *  - [composingText] (変換中のかな) はキャレット位置に**下線付き**で挟んで見せる
 */
@Composable
private fun SearchQueryField(
    query: String,
    cursor: Int,
    composingText: String,
    onCursorChange: (Int) -> Unit
) {
    val density = LocalDensity.current
    val scrollState = rememberScrollState()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    // 入力/移動の直後は必ず点灯させたいので、query と cursor をキーにして点滅を作り直す。
    // 変換中も打鍵のたびに点け直したいので composingText もキーに含める。
    val caretOn by produceState(true, query, cursor, composingText) {
        while (true) {
            value = true
            delay(600)
            value = false
            delay(400)
        }
    }
    val at = cursor.coerceIn(0, query.length)
    // 実際に描く文字列 = 確定済みのキャレット前 + 変換中 + 確定済みのキャレット後。
    // キャレットは変換中の**後ろ**に置く (次の打鍵が入る位置なので、端末側と同じ)。
    val shown = remember(query, at, composingText) {
        if (composingText.isEmpty()) AnnotatedString(query) else buildAnnotatedString {
            append(query.substring(0, at))
            withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) { append(composingText) }
            append(query.substring(at))
        }
    }
    val idx = at + composingText.length
    // 位置は必ず「そのレイアウトが実際に持つ文字列」の長さでクランプする。
    // query の更新 (状態) とレイアウト結果の更新 (次フレーム) には 1 フレームのずれがあり、
    // query.length で丸めると、空レイアウトに対して idx>0 を問い合わせて
    // IllegalArgumentException: offset(n) is out of bounds で落ちる (実機で確認)。
    val caretX = layout?.let { it.getHorizontalPosition(idx.coerceAtMost(it.layoutInput.text.length), true) } ?: 0f
    val caretH = layout?.let {
        if (it.lineCount > 0) it.getLineBottom(0) - it.getLineTop(0) else 0f
    } ?: 0f

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(query, composingText) {
                detectTapGestures { pos ->
                    // 変換中はキャレットを動かさない。描いている文字列に確定前のかなが
                    // 挟まっているので、タップ位置から検索語側の位置を出しても合わない。
                    if (composingText.isNotEmpty()) return@detectTapGestures
                    val l = layout ?: return@detectTapGestures
                    onCursorChange(l.getOffsetForPosition(Offset(pos.x + scrollState.value, pos.y)))
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val viewport = constraints.maxWidth.toFloat()
        // キャレットが画面外に出たら、見える位置まで寄せる。
        LaunchedEffect(caretX, viewport, query) {
            val cur = scrollState.value.toFloat()
            if (caretX < cur) {
                scrollState.scrollTo(caretX.roundToInt().coerceAtLeast(0))
            } else if (viewport > 0f && caretX > cur + viewport - 8f) {
                scrollState.scrollTo((caretX - viewport + 8f).roundToInt().coerceAtLeast(0))
            }
        }
        Box(modifier = Modifier.horizontalScroll(scrollState)) {
            Text(
                text = shown,
                color = ZtsTextPrimary,
                fontSize = 14.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                softWrap = false,
                onTextLayout = { layout = it },
                // 末尾のキャレット (x = テキスト幅) を置く余白。horizontalScroll は
                // 内容幅でクリップするので、この余白が無いと文字を打った瞬間に
                // キャレットがはみ出して消える。
                modifier = Modifier.padding(end = 3.dp)
            )
            Box(
                modifier = Modifier
                    .offset { IntOffset(caretX.roundToInt(), 0) }
                    .width(2.dp)
                    .height(with(density) { (if (caretH > 0f) caretH else 0f).toDp() }
                        .coerceAtLeast(18.dp))
                    .background(if (caretOn) ZtsGreen else Color.Transparent)
            )
        }
        if (query.isEmpty() && composingText.isEmpty()) {
            Text(
                text = stringResource(R.string.search_hint),
                color = ZtsTextSecondary,
                fontSize = 14.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
    }
}

@Composable
private fun TabBar(
    sessions: List<AppSession>,
    activeId: String?,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
    onNew: () -> Unit,
    /** 「+」長押しで選んだ OS で、そのタブだけ開く (設定の OS は変えない)。2 つ目は GUI タブか。 */
    onNewInOs: (String, Boolean) -> Unit,
    onNewGui: () -> Unit,
    /** true = 横画面の縦レール。並びもドラッグ並べ替えも縦になる (0.8.431)。 */
    vertical: Boolean = false,
    modifier: Modifier = Modifier
) {
    // ドラッグ並べ替え (要望): タブを長押ししてからドラッグすると並びを入れ替えられる。
    // 各タブの実測サイズ (id -> px。**主軸ぶんだけ**) を覚えておき、ドラッグ中のタブが
    // 隣のタブの中心を越えたら SessionManager.reorder で即スワップし、
    // その分だけ dragOffset を戻して連続移動を続ける。
    var workspaceOpen by remember { mutableStateOf(false) }
    if (workspaceOpen) com.zerotoship.z2term.workspace.WorkspaceDialog(onDismiss = { workspaceOpen = false })
    // タブのグループ: メニューから開くダイアログとグループの編集画面 (1.0.146)。
    com.zerotoship.z2term.workspace.GroupDialogsHost()
    val groups = com.zerotoship.z2term.workspace.Workspace.groups
    val units = groups.units(sessions.map { it.id })
    // タブを画面の枠へドラッグして並べる (1.0.177)。枠の端なら横・縦に並び、真ん中なら入れ替わる。
    val dockMax = com.zerotoship.z2term.workspace.rememberGroupMaxTabs()
    val dockName = com.zerotoship.z2term.workspace.groupNameFor()
    val dockContext = androidx.compose.ui.platform.LocalContext.current
    // タブの幅 (1.0.148): タブ欄を 2 本指でピンチすると、全項目の幅の上限をまとめて変える。
    // 指を動かしている間は手元の値だけを変え、離したときに 1 回だけ保存する。
    val tabBarContext = LocalContext.current
    val tabBarScope = rememberCoroutineScope()
    val tabBarSettings = remember { AppSettings(tabBarContext.applicationContext) }
    val tabBarSnapshot by tabBarSettings.flow.collectAsState(initial = AppSettings.lastKnown)
    var tabWidthDp by remember { mutableFloatStateOf(tabBarSnapshot.tabWidthDp) }
    LaunchedEffect(tabBarSnapshot.tabWidthDp) { tabWidthDp = tabBarSnapshot.tabWidthDp }
    var osPickerOpen by remember { mutableStateOf(false) }
    if (osPickerOpen) NewTabOsDialog(onPick = { id, gui -> osPickerOpen = false; onNewInOs(id, gui) }, onDismiss = { osPickerOpen = false }, allowGui = true)
    val osPickerLabel = stringResource(R.string.new_tab_os_title)
    val workspaceLabel = stringResource(R.string.workspace_title)
    val tabWidths = remember { mutableStateMapOf<String, Int>() }
    val draggingId = remember { mutableStateOf<String?>(null) }
    val dragOffset = remember { mutableStateOf(0f) }
    val gapPx = with(LocalDensity.current) { 4.dp.roundToPx() }

    // ドラッグ量に応じて隣とスワップ。並びの最新値は SessionManager から読む (クロージャの陳腐化回避)。
    // ⚠ 入れ替える単位は「タブ欄の 1 項目」(タブ 1 枚、または 2 枚以上のグループ)。グループは
    // 中のタブをまとめて動かす (グループのタブはいつも隣り合わせに並べている)。
    fun trySwap() {
        val key = draggingId.value ?: return
        val live = SessionManager.sessions.value.map { it.id }
        val liveGroups = com.zerotoship.z2term.workspace.Workspace.groups
        val liveUnits = liveGroups.units(live)
        val idx = liveUnits.indexOfFirst { it.key == key }
        if (idx < 0) return
        fun swapWith(other: Int) {
            val reordered = liveUnits.toMutableList().apply { add(other, removeAt(idx)) }
            SessionManager.reorder(liveGroups.flatten(reordered, live.toSet()))
        }
        if (idx < liveUnits.size - 1) {
            val nextW = (tabWidths[liveUnits[idx + 1].key] ?: 0) + gapPx
            if (nextW > gapPx && dragOffset.value > nextW / 2f) {
                swapWith(idx + 1)
                dragOffset.value -= nextW
                return
            }
        }
        if (idx > 0) {
            val prevW = (tabWidths[liveUnits[idx - 1].key] ?: 0) + gapPx
            if (prevW > gapPx && dragOffset.value < -prevW / 2f) {
                swapWith(idx - 1)
                dragOffset.value += prevW
            }
        }
    }

    // タップ直前にどのタブを見ていたか。単タップで**待たずに**切り替えるようにした結果
    // (下の TabChip 参照)、ダブルタップで閉じるときには既にそのタブへ移っている。
    // 閉じたタブがアクティブだと SessionManager は左端のタブを選ぶので、そのままだと
    // 「別のタブを消しただけなのに関係ない所へ飛ばされる」。元居たタブへ戻してから閉じる。
    var activeBeforeTap by remember { mutableStateOf<String?>(null) }

    // 動作中の判定は tcgetpgrp を伴うので、タブごとに回さず**ここで 1 回だけ**まとめて見る
    // (1 秒 × タブ数の syscall を避ける)。判定できないタブ (SSH 等) は最初から対象外
    // — hasForegroundChild は判定不能なとき true を返すので、素直に使うと嘘の印が点く。
    var busyIds by remember { mutableStateOf(emptySet<String>()) }
    // 「見ていない間に終わった」タブ。開いたら消えるので、アクティブなタブは常に外す。
    var endedIds by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(sessions, activeId) {
        while (true) {
            val now = sessions.filter { it.busyKnown && it.isBusy }.map { it.id }.toSet()
            endedIds = nextEndedIds(endedIds, busyIds, now, activeId)
            busyIds = now
            delay(1000)
        }
    }

    // タブ 1 枚ぶん。並べる向きが変わっても中身は同じなので、ここで 1 回だけ書く。
    // key(sess.id): 並べ替えで順序が変わっても各タブの合成 (とドラッグ中の pointerInput) を
    // 同一視して保持する。これが無いと位置ベースのキーになり、1 回スワップするたびに
    // ドラッグジェスチャが切れて連続移動できない (要望)。
    val chips: @Composable (AppSession) -> Unit = { sess ->
        val isDragging = draggingId.value == sess.id
        TabChip(
            session = sess,
            active = sess.id == activeId,
            // アクティブなタブには印を出さない (見ているものに状態表示は要らない)。
            mark = when {
                sess.id == activeId -> TabMark.NONE
                sess.id in busyIds -> TabMark.BUSY
                sess.id in endedIds -> TabMark.ENDED
                else -> TabMark.NONE
            },
            canClose = sessions.size > 1,
            dragging = isDragging,
            dragOffsetMain = if (isDragging) dragOffset.value else 0f,
            vertical = vertical,
            onMainSize = { tabWidths[sess.id] = it },
            onSelect = { activeBeforeTap = activeId; onSelect(sess.id) },
            onClose = {
                activeBeforeTap
                    ?.takeIf { prev -> prev != sess.id && sessions.any { it.id == prev } }
                    ?.let { prev -> onSelect(prev) }
                onClose(sess.id)
            },
            onDragStart = { draggingId.value = sess.id; dragOffset.value = 0f },
            onDrag = { d -> dragOffset.value += d; trySwap() },
            onDragEnd = {
                draggingId.value = null; dragOffset.value = 0f
                com.zerotoship.z2term.workspace.Workspace.dockHover = null
            },
            onDragAt = { p -> com.zerotoship.z2term.workspace.Workspace.hover(sess.id, p.x, p.y) },
            onDrop = {
                val r = com.zerotoship.z2term.workspace.Workspace.drop(sess.id, dockMax, dockName)
                if (r == com.zerotoship.z2term.workspace.Workspace.Drop.FULL) Toast.makeText(dockContext,
                    dockContext.getString(R.string.group_full, dockMax), Toast.LENGTH_SHORT).show()
            },
            menu = { done -> com.zerotoship.z2term.workspace.TabMenu(sess, done) },
            widthDp = tabWidthDp
        )
    }
    // 2 枚以上のグループ 1 つぶん。押すとグループの枠の並びを出す。
    val groupChip: @Composable (com.zerotoship.z2term.workspace.TabGroup) -> Unit = { group ->
        val key = com.zerotoship.z2term.workspace.GROUP_KEY_PREFIX + group.id
        val isDragging = draggingId.value == key
        val active = activeId != null && activeId in group.members
        GroupChip(
            group = group,
            active = active,
            mark = when {
                active -> TabMark.NONE
                group.members.any { it in busyIds } -> TabMark.BUSY
                group.members.any { it in endedIds } -> TabMark.ENDED
                else -> TabMark.NONE
            },
            dragging = isDragging,
            dragOffsetMain = if (isDragging) dragOffset.value else 0f,
            vertical = vertical,
            onMainSize = { tabWidths[key] = it },
            // ⭐ ダブルタップでグループごと閉じる (1.0.163)。タブ欄が空にならないよう、
            // グループの外にタブが 1 枚も無いときは閉じない (最後の 1 枚を閉じないのと同じ)。
            canClose = sessions.any { it.id !in group.members },
            // 押したときだけ見る (判定は tcgetpgrp を伴うので、描画のたびに回さない)。
            isBusy = { sessions.any { it.id in group.members && it.isBusy } },
            onSelect = { activeBeforeTap = activeId; group.entry()?.let(onSelect) },
            onClose = {
                activeBeforeTap
                    ?.takeIf { prev -> prev !in group.members && sessions.any { it.id == prev } }
                    ?.let { prev -> onSelect(prev) }
                com.zerotoship.z2term.workspace.Workspace.closeGroup(group.id)
            },
            onDragStart = { draggingId.value = key; dragOffset.value = 0f },
            onDrag = { d -> dragOffset.value += d; trySwap() },
            onDragEnd = { draggingId.value = null; dragOffset.value = 0f },
            widthDp = tabWidthDp,
        )
    }
    val entries: @Composable () -> Unit = {
        units.forEach { unit ->
            key(unit.key) {
                when (unit) {
                    is com.zerotoship.z2term.workspace.TabUnit.Solo ->
                        sessions.firstOrNull { it.id == unit.id }?.let { chips(it) }
                    is com.zerotoship.z2term.workspace.TabUnit.Group -> groupChip(unit.group)
                }
            }
        }
    }

    if (vertical) {
        // 縦レール: タブは縦スクロール領域 (残り高さ) に収め、+ / 🖥 は下端に固定する。
        Column(
            modifier = modifier
                .fillMaxWidth()
                .background(ZtsBgPrimary)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                entries()
            }
            // ⚠ **縦に積む** (0.8.434)。タブ列は 44dp しか無いので、横に 2 個並べると
            // 2 個目 (🖥 = GUI タブ) が列からはみ出して見えなくなる。
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                NewTabButton(label = "+", onClick = onNew, onLongClick = { osPickerOpen = true }, onLongClickLabel = osPickerLabel, modifier = Modifier.fillMaxWidth())
                NewTabButton(label = "🖥", onClick = onNewGui, onLongClick = { workspaceOpen = true }, onLongClickLabel = workspaceLabel, modifier = Modifier.fillMaxWidth())
            }
        }
        return
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(ZtsBgPrimary)
            .border(width = 1.dp, color = ZtsBorder)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // タブ一覧は横スクロール領域 (残り幅) に収め、新規タブボタン (+ / 🖥) は右端に固定する。
        // これでタブが多くても/タブ名が長くてもボタンが押し出されず必ず表示される (要望)。
        Row(
            modifier = Modifier
                .weight(1f)
                // ⚠ 横スクロールより外側で、子より先 (Initial) に見る。2 本目の指が触れた時点から
                // 動きを食べるので、1 本指のスクロール・タップ・長押しはそのまま効く。
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var pinched = false
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.count { it.pressed } >= 2) {
                                val zoom = event.calculateZoom()
                                if (zoom.isFinite() && zoom != 1f) {
                                    // まだ一度もピンチしていない (名前に合わせる) ときは、これまでの上限の幅から始める。
                                    val base = if (tabWidthDp <= 0f) AppSettings.AUTO_TAB_MAX_WIDTH_DP else tabWidthDp
                                    tabWidthDp = (base * zoom)
                                        .coerceIn(AppSettings.MIN_TAB_WIDTH_DP, AppSettings.MAX_TAB_WIDTH_DP)
                                    pinched = true
                                }
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                        if (pinched) {
                            val width = tabWidthDp
                            tabBarScope.launch { tabBarSettings.setTabWidthDp(width) }
                        }
                    }
                }
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            entries()
        }
        // ブロードキャスト (1.0.147)。モード中は ON/OFF をいつも出す (隠すのは「始める」入口だけ)。
        val activeTerminal = sessions.firstOrNull { it.id == activeId } as? TerminalSession
        if (com.zerotoship.z2term.workspace.Broadcast.mode) {
            com.zerotoship.z2term.workspace.BroadcastSwitch(
                targets = activeTerminal?.let { com.zerotoship.z2term.workspace.Broadcast.targets(it).size } ?: 1
            )
        }
        // 隠しボタン (1.0.151): 📡 は + / 🖥 の**右に隠れて**並んでいて、+ / 🖥 の上で左へ滑らせると
        // 指に付いて右端から出てくる (+ / 🖥 はその分だけ左へ寄る)。半分より出ていれば離したとき
        // 開ききり、それ未満なら戻る。開いたら押すか 4 秒で引っ込む。右へ滑らせても閉じる。
        // ⚠ 判定するのは + / 🖥 の上から始めた横の滑りだけ。タブ一覧の横スクロールとはぶつからない。
        val revealScope = rememberCoroutineScope()
        val reveal = remember { androidx.compose.animation.core.Animatable(0f) }
        var entryWidthPx by remember { mutableIntStateOf(0) }
        val entryGapPx = with(LocalDensity.current) { 4.dp.roundToPx() }
        // 指で動かしている間の位置は別に持つ (1.0.282)。動かすたびに snapTo を起こすと、離した後に遅れて
        // 走った snapTo が開く・閉じるの animateTo を止めてしまい、途中の位置で止まって 4 秒でも閉じなかった
        var dragging by remember { mutableStateOf(false) }
        var dragValue by remember { mutableFloatStateOf(0f) }
        val shown = if (dragging) dragValue else reveal.value
        val revealOpen = entryWidthPx > 0 && !dragging && reveal.value >= entryWidthPx
        // ⚠ 動き (animateTo) は revealScope で走らせる (1.0.286)。LaunchedEffect の中で動かすと、閉じ始めた
        // 途端に revealOpen・isRunning が変わって LaunchedEffect がやり直しになり、動きが 1 コマで止められる。
        // 止まった位置は半分より開いているので下の「寄せる」が開く側へ戻し、4 秒ごとに閉じかけては戻っていた
        LaunchedEffect(revealOpen) {
            if (revealOpen) { delay(BROADCAST_REVEAL_MS); revealScope.launch { reveal.animateTo(0f) } }
        }
        // 途中で止まっていたら (幅が変わった・動きが止められた)、近い方へ寄せる
        LaunchedEffect(dragging, reveal.isRunning, entryWidthPx) {
            if (dragging || reveal.isRunning || entryWidthPx <= 0) return@LaunchedEffect
            val v = reveal.value
            if (v > 0f && v < entryWidthPx) {
                val target = if (v > entryWidthPx / 2f) entryWidthPx.toFloat() else 0f
                revealScope.launch { reveal.animateTo(target) }
            } else if (v > entryWidthPx) revealScope.launch { reveal.snapTo(entryWidthPx.toFloat()) }
        }
        val closeReveal: () -> Unit = { revealScope.launch { reveal.animateTo(0f) } }
        androidx.compose.ui.layout.Layout(
            content = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // 新規端末タブ
                    // 長押しで OS を選んで、そのタブだけその OS で開く。
                    NewTabButton(label = "+", onClick = onNew, onLongClick = { osPickerOpen = true }, onLongClickLabel = osPickerLabel)
                    // 新規 GUI タブ (Xvnc + RFB)。端末用「+」の隣に並べる。
                    NewTabButton(label = "🖥", onClick = onNewGui, onLongClick = { workspaceOpen = true }, onLongClickLabel = workspaceLabel)
                    // 隠れている 📡 (ブロードキャスト中は「📡 解除」)。左の余白 4dp も隠す幅に含める。
                    Box(Modifier.onSizeChanged { entryWidthPx = it.width + entryGapPx }) {
                        com.zerotoship.z2term.workspace.BroadcastEntryButton(onDone = closeReveal)
                    }
                }
            },
            modifier = Modifier
                .clipToBounds()
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            dragValue = reveal.value.coerceIn(0f, entryWidthPx.toFloat().coerceAtLeast(0f))
                            dragging = true
                        },
                        onHorizontalDrag = { change, amount ->
                            if (entryWidthPx <= 0) return@detectHorizontalDragGestures
                            change.consume()
                            dragValue = (dragValue - amount).coerceIn(0f, entryWidthPx.toFloat())
                        },
                        onDragEnd = {
                            val from = dragValue
                            val target = if (from > entryWidthPx / 2f) entryWidthPx.toFloat() else 0f
                            // 1 つの処理で「離した位置に合わせる → 寄せる」(順番が入れ替わらない)
                            revealScope.launch { reveal.snapTo(from); dragging = false; reveal.animateTo(target) }
                        },
                        onDragCancel = {
                            val from = dragValue
                            revealScope.launch { reveal.snapTo(from); dragging = false; reveal.animateTo(0f) }
                        },
                    )
                },
        ) { measurables, constraints ->
            // 中身は 📡 まで含めた幅で測り、見せる幅は「+ / 🖥 の幅 + 出ている分」。右側ははみ出させて切る。
            val row = measurables.first().measure(constraints.copy(minWidth = 0, maxWidth = androidx.compose.ui.unit.Constraints.Infinity))
            val hidden = (entryWidthPx - shown.toInt()).coerceIn(0, row.width)
            val width = (row.width - hidden).coerceIn(constraints.minWidth, constraints.maxWidth)
            layout(width, row.height) { row.placeRelative(0, 0) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NewTabButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(ZtsBgCard)
            .border(1.dp, ZtsBorder, RoundedCornerShape(6.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick,
                onLongClickLabel = if (onLongClick != null) onLongClickLabel else null)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = ZtsTextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
    }
}

/**
 * 「+」長押しで出す OS の選択。選んだ OS で**そのタブだけ**開く。
 *
 * 並べるのは**入っている OS だけ**。ここからはダウンロードを始めない (入れるのは設定の
 * 「ディストロ」で、確認もそちらにある)。設定で選んでいる OS は書き換えない。
 *
 * [allowGui] のときは上に CLI / GUI の切り替えを出し、GUI なら選んだ OS の GUI タブを開く
 * (1.1.110。🖥 は今の端末タブの OS か設定の OS でしか開けず、ほかの OS の GUI を開く手段が
 * 無かった)。[onPick] の 2 つ目は GUI を選んだか。
 */
@Composable
internal fun NewTabOsDialog(onPick: (String, Boolean) -> Unit, onDismiss: () -> Unit, allowGui: Boolean = false) {
    val context = LocalContext.current
    var gui by remember { mutableStateOf(false) }
    // 設定の OS 一覧と同じ判定 (展開済みか)。
    val installed = remember {
        DistroSpec.ALL.filter { java.io.File(context.filesDir, "distros/${it.id}/bin").exists() }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.new_tab_os_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (allowGui && installed.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(false to R.string.new_tab_kind_cli, true to R.string.new_tab_kind_gui).forEach { (isGui, label) ->
                        val selected = gui == isGui
                        androidx.compose.material3.OutlinedButton(
                            onClick = { gui = isGui },
                            border = androidx.compose.foundation.BorderStroke(if (selected) 2.dp else 1.dp, if (selected) ZtsGreen else ZtsBorder),
                            modifier = Modifier.weight(1f).semantics { this.selected = selected },
                        ) { Text(stringResource(label), color = if (selected) ZtsGreen else ZtsTextSecondary) }
                    }
                }
                Text(stringResource(if (installed.isEmpty()) R.string.new_tab_os_none else R.string.new_tab_os_hint))
                installed.forEach { spec ->
                    androidx.compose.material3.OutlinedButton(
                        onClick = { onPick(spec.id, allowGui && gui) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(spec.displayName) }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        }
    )
}

/**
 * 「見ていない間に終わった」タブ ([TabMark.ENDED]) の次の集合を決める。
 *
 * 画面では確かめにくいわりに間違えやすいので純関数にしてある ([TabMarkTest])。規則は 3 つ:
 *  - `prevBusy` にあって `nowBusy` に無い = **終わった**ので足す
 *  - いま見ているタブ ([activeId]) は外す (開いた時点で印の役目は終わり)
 *  - また動き出したタブは外す (`✓` のまま動作中になると嘘になる)
 */
internal fun nextEndedIds(
    prevEnded: Set<String>,
    prevBusy: Set<String>,
    nowBusy: Set<String>,
    activeId: String?,
): Set<String> = (prevEnded + (prevBusy - nowBusy)).filterNot { it == activeId || it in nowBusy }.toSet()

/**
 * タブに出す状態の印 (0.8.229)。
 *
 * 判定 ([AppSession.isBusy]) は閉じる確認のために**もう計算されていた**のに、タブからは
 * 何も見えず「切り替えて確かめる」往復が要っていた。持っている情報を出すだけの追加。
 */
private enum class TabMark {
    /** 何も出さない (アクティブなタブ / 判定できないタブ / 静かなタブ)。 */
    NONE,

    /** いま子プロセスが動いている。 */
    BUSY,

    /** 見ていない間に終わった (そのタブを開くと消える)。 */
    ENDED,
}

@Composable
private fun TabChip(
    session: AppSession,
    active: Boolean,
    mark: TabMark,
    canClose: Boolean,
    dragging: Boolean,
    /** 主軸方向のドラッグ量 (横並びなら X・縦レールなら Y)。 */
    dragOffsetMain: Float,
    /** true = 横画面の縦レール。名前を短く切り、レール幅いっぱいに置く (0.8.431)。 */
    vertical: Boolean,
    /** 主軸方向の実測サイズ (px)。並べ替えの入れ替え判定に使う。 */
    onMainSize: (Int) -> Unit,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    /** ドラッグ中の指の位置 (画面全体の座標)。画面の枠へ落とすため (1.0.177)。 */
    onDragAt: (Offset) -> Unit = {},
    /** 動かしてから離したとき ([onDragEnd] の前)。枠の上なら、そこへ並べる (1.0.177)。 */
    onDrop: () -> Unit = {},
    /** 長押しして動かさずに離したときのメニュー (名前の変更・グループ、1.0.146)。引数はメニューを閉じる関数。 */
    menu: @Composable (() -> Unit) -> Unit = {},
    /**
     * 名前の欄の幅 (dp)。タブ欄のピンチで変わり、全項目が同じ幅になる (1.0.153)。
     * [AppSettings.TAB_WIDTH_AUTO] のときは名前の長さに合わせる (1.0.147 までと同じ)。
     */
    widthDp: Float = AppSettings.TAB_WIDTH_AUTO
) {
    val label by session.label.collectAsState()
    var menuOpen by remember { mutableStateOf(false) }
    val chipCoords = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    val bg = if (dragging) ZtsBgSecondary else if (active) ZtsBgCard else ZtsBgPrimary
    // ドラッグ中は緑枠で「掴んでいる」ことを示す。
    val border = if (dragging || active) ZtsGreen else ZtsBorder
    val fg = if (active) ZtsGreen else ZtsTextSecondary

    // 長押し中だけ「タブ名 + 実行エンジン」をチップ上に出す (要望)。設定を開かなくても
    // どのタブがどのエンジンで動いているか確認できる。長押し→ドラッグの並べ替えと併用で、
    // 押した瞬間 (onDragStart) に表示し、離した/キャンセルで消す。
    var showInfo by remember { mutableStateOf(false) }
    // 動作中タブをダブルタップで閉じようとしたときに出す削除確認ダイアログの表示フラグ (要望)。
    var showCloseConfirm by remember { mutableStateOf(false) }
    // 実行エンジン名。端末タブは実際に起動したエンジン、GUI タブは GUI 表記。
    val engineText: String = if (session is TerminalSession) {
        val actual by session.actualEngine.collectAsState()
        when (actual) {
            AppSettings.ENGINE_Z2ROOT -> stringResource(R.string.settings_engine_z2root)
            AppSettings.ENGINE_Z2K -> stringResource(R.string.settings_engine_z2k)
            AppSettings.ENGINE_CHROOT -> stringResource(R.string.settings_engine_chroot)
            AppSettings.ENGINE_ANDROID_SH -> stringResource(R.string.settings_engine_android_sh)
            else -> stringResource(R.string.settings_engine_current_starting)
        }
    } else if (session is com.zerotoship.z2term.gui.GuiSession && session.remote == null) {
        // ローカル GUI はどの OS の GUI かを出す (1.1.113)。「+」長押しで好きな OS の GUI を開けるように
        // なり (1.1.111)、タブ名 (GUI:N) だけでは見分けられない。起動前でまだ決まっていなければ、
        // 起動に使う設定の OS。
        val id = session.distroId ?: AppSettings.lastKnown.distroId
        val os = com.zerotoship.z2term.distro.DistroSpec.byId(id)?.displayName ?: id
        stringResource(R.string.tab_popup_engine_gui_os, os)
    } else {
        stringResource(R.string.tab_popup_engine_gui)
    }

    // 単タップ=アクティブ化 / ダブルタップ=閉じる。× ボタンは廃止 (誤タップ防止 M8-6 T8)。
    // 最後の 1 枚 (canClose=false) はダブルタップでも閉じない。
    // 動作中 (前景に子プロセスが居る) のタブは即削除せず確認ダイアログを挟む (作業中の誤タップ防止・要望)。
    //
    // ⚠ **`combinedClickable` に `onDoubleClick` を渡さない** (0.8.245)。渡すと Compose は
    // 「2 回目が来ないこと」を確かめるまで `onClick` を出さないので、ダブルタップの猶予
    // (`doubleTapTimeoutMillis` = 端末の設定。多くは 300ms) が**そのままタブ切替の待ち時間**に
    // なる。描画が重いわけではなく、押しても何も起きない時間が毎回挟まっていた (実機で指摘)。
    // 2 回目の判定は自前で持ち、**1 回目は待たずに切り替える**。
    val doubleTapWindowMs = LocalViewConfiguration.current.doubleTapTimeoutMillis
    var lastTapAt by remember { mutableLongStateOf(0L) }
    val onTap: () -> Unit = {
        // 時計は単調増加のものを使う (壁時計だと時刻合わせで飛んで誤判定する)。
        val now = SystemClock.uptimeMillis()
        val isSecondTap = canClose && lastTapAt != 0L && now - lastTapAt <= doubleTapWindowMs
        // 2 回目として使ったらリセット。3 回目が続けてまた「2 回目」になるのを防ぐ。
        lastTapAt = if (isSecondTap) 0L else now
        when {
            !isSecondTap -> onSelect()
            session.isBusy -> showCloseConfirm = true
            else -> onClose()
        }
    }
    // 長押し→左右ドラッグ=並べ替え (要望)。ドラッグ中のタブは前面 (zIndex) + 平行移動で追従。
    Box(
        modifier = Modifier
            .onSizeChanged { onMainSize(if (vertical) it.height else it.width) }
            .zIndex(if (dragging) 1f else 0f)
            .graphicsLayer { if (vertical) translationY = dragOffsetMain else translationX = dragOffsetMain }
            .then(if (vertical) Modifier.fillMaxWidth() else Modifier)
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .clickable(onClick = onTap)
            // 指の位置を画面全体の座標にするための自分の位置 (1.0.177)。平行移動の後ろに置くので、
            // ドラッグで動いた分も localToRoot に入る。
            .onGloballyPositioned { chipCoords[0] = it }
            .pointerInput(session.id, vertical) {
                // 長押しのあと動かさずに離したらメニュー、動かしたら並べ替え (画面の枠の上なら、そこへ並べる)。
                var moved = 0f
                detectDragGesturesAfterLongPress(
                    onDragStart = { moved = 0f; showInfo = true; onDragStart() },
                    onDrag = { change, amount ->
                        change.consume()
                        val d = if (vertical) amount.y else amount.x
                        moved += kotlin.math.abs(amount.x) + kotlin.math.abs(amount.y)
                        onDrag(d)
                        chipCoords[0]?.takeIf { it.isAttached }?.localToRoot(change.position)?.let(onDragAt)
                    },
                    onDragEnd = {
                        showInfo = false
                        if (moved >= viewConfiguration.touchSlop) onDrop()
                        onDragEnd()
                        if (moved < viewConfiguration.touchSlop) menuOpen = true
                    },
                    onDragCancel = { showInfo = false; onDragEnd() }
                )
            }
            .padding(horizontal = if (vertical) 4.dp else 10.dp, vertical = 5.dp)
    ) {
        // 状態の印。⚠ 横並びと縦書きで**同じものを同じ意味で**出す (置き場所だけ変える)。
        val mark: @Composable () -> Unit = {
            when (mark) {
                // 動作中。4dp の塗り四角だけで、**点滅させない** (暗所で目障りになるうえ、
                // ターミナルの静かな見た目を壊す)。
                TabMark.BUSY -> Box(
                    modifier = Modifier
                        .size(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(ZtsGreen)
                )
                // 見ていない間に終わった。そのタブを開けば消える (= 見たら役目が終わる印)。
                TabMark.ENDED -> Text(
                    text = "✓",
                    color = ZtsTextSecondary,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                )
                TabMark.NONE -> Unit
            }
        }
        if (vertical) {
            // ⭐ **縦レールのタブ名は縦書き** (0.8.433・利用者の要望)。1 文字ずつ改行して積む。
            // 横倒し (回転) にはしない — 首を傾けないと読めないうえ、日本語のタブ名が
            // 寝てしまう。等幅フォントなので 1 字ずつ折ると字送りが揃う。
            // ⚠ 切り詰めたことが分かるよう、溢れた時だけ最後に「…」を積む
            // (全名と実行エンジンは長押しのポップアップで読める)。
            val shown = if (label.length > VERTICAL_TAB_CHARS) {
                label.take(VERTICAL_TAB_CHARS) + "…"
            } else {
                label
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = shown.toCharArray().joinToString("\n"),
                    color = fg,
                    fontSize = 10.sp,
                    lineHeight = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    textAlign = TextAlign.Center,
                )
                mark()
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    // タブ名は最大固定字数で切り詰める (要望)。チップが伸びて新規タブボタンを
                    // 押し出さないよう、字数制限 + 上限幅 + 省略を併用する。
                    // ⚠ 1.0.148〜1.0.152 は幅の「上限」だけを変えていたので、短い名前はピンチしても
                    // 何も変わらなかった。ピンチ後は幅そのものを決める (短い名前は余白が付く)。
                    text = if (widthDp > 0f) label else label.take(12),
                    color = fg,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (widthDp > 0f) Modifier.width(widthDp.dp)
                        else Modifier.widthIn(max = AppSettings.AUTO_TAB_MAX_WIDTH_DP.dp)
                )
                Box(modifier = Modifier.padding(start = 5.dp)) { mark() }
            }
        }

        if (showInfo) {
            // id は z2-session の <先> にそのまま使える値。ローカル GUI は X の画面番号 (DISPLAY) も出す (1.2.10)。
            val guiDisplay = (session as? com.zerotoship.z2term.gui.GuiSession)
                ?.takeIf { it.remote == null }?.display
            // list の番号は `z2-session list` と同じ数え方 (全タブの並び順で 1 から)。attach 等の <先> に使える (1.2.11)。
            val allSessions by SessionManager.sessions.collectAsState()
            val listNumber = allSessions.indexOfFirst { it.id == session.id }.takeIf { it >= 0 }?.plus(1)
            TabInfoPopup(name = label, engine = engineText, id = session.id, display = guiDisplay, number = listNumber)
        }
        androidx.compose.material3.DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            menu { menuOpen = false }
        }
    }

    if (showCloseConfirm) {
        ConfirmDialog(
            title = stringResource(R.string.confirm_close_busy_title),
            message = stringResource(R.string.confirm_close_busy_msg),
            confirmLabel = stringResource(R.string.confirm_close_busy_action),
            onConfirm = { showCloseConfirm = false; onClose() },
            onCancel = { showCloseConfirm = false }
        )
    }
}

/**
 * タブ欄の「2 枚以上のグループ」1 つぶん (1.0.146)。押すとグループの枠の並びを出す。
 * 長押し→ドラッグで並べ替え (中のタブはまとめて動く)、長押しして離すとグループのメニュー。
 * ダブルタップで**グループごと** (中のタブを全部) 閉じる (1.0.163。それまでは閉じられなかった)。
 * どれかのタブが動作中なら、1 枚のタブと同じく確認を挟む。
 */
@Composable
private fun GroupChip(
    group: com.zerotoship.z2term.workspace.TabGroup,
    active: Boolean,
    mark: TabMark,
    dragging: Boolean,
    dragOffsetMain: Float,
    vertical: Boolean,
    onMainSize: (Int) -> Unit,
    /** false = ダブルタップしても閉じない (グループの外にタブが無い)。 */
    canClose: Boolean,
    /** 中のどれかのタブが動作中か。true なら閉じる前に確認する。 */
    isBusy: () -> Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    /** 名前の欄の幅 (dp)。[TabChip] と同じ約束 (AUTO は名前の長さに合わせる)。 */
    widthDp: Float = AppSettings.TAB_WIDTH_AUTO,
) {
    val bg = if (dragging) ZtsBgSecondary else if (active) ZtsBgCard else ZtsBgPrimary
    val border = if (dragging || active) ZtsGreen else ZtsBorder
    val fg = if (active) ZtsGreen else ZtsTextSecondary
    var showInfo by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var showCloseConfirm by remember { mutableStateOf(false) }
    val count = group.members.size
    // ダブルタップの判定は [TabChip] と同じ自前のもの (1 回目は待たずに切り替える)。
    val doubleTapWindowMs = LocalViewConfiguration.current.doubleTapTimeoutMillis
    var lastTapAt by remember { mutableLongStateOf(0L) }
    val onTap: () -> Unit = {
        val now = SystemClock.uptimeMillis()
        val isSecondTap = canClose && lastTapAt != 0L && now - lastTapAt <= doubleTapWindowMs
        lastTapAt = if (isSecondTap) 0L else now
        when {
            !isSecondTap -> onSelect()
            isBusy() -> showCloseConfirm = true
            else -> onClose()
        }
    }
    Box(
        modifier = Modifier
            .onSizeChanged { onMainSize(if (vertical) it.height else it.width) }
            .zIndex(if (dragging) 1f else 0f)
            .graphicsLayer { if (vertical) translationY = dragOffsetMain else translationX = dragOffsetMain }
            .then(if (vertical) Modifier.fillMaxWidth() else Modifier)
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            // 枠を太くして、1 枚のタブと見分ける。
            .border(2.dp, border, RoundedCornerShape(6.dp))
            .clickable(onClick = onTap)
            .pointerInput(group.id, vertical) {
                var moved = 0f
                detectDragGesturesAfterLongPress(
                    onDragStart = { moved = 0f; showInfo = true; onDragStart() },
                    onDrag = { change, amount ->
                        change.consume()
                        val d = if (vertical) amount.y else amount.x
                        moved += kotlin.math.abs(d)
                        onDrag(d)
                    },
                    onDragEnd = {
                        showInfo = false; onDragEnd()
                        if (moved < viewConfiguration.touchSlop) menuOpen = true
                    },
                    onDragCancel = { showInfo = false; onDragEnd() }
                )
            }
            .padding(horizontal = if (vertical) 4.dp else 10.dp, vertical = 5.dp)
    ) {
        val markView: @Composable () -> Unit = {
            when (mark) {
                TabMark.BUSY -> Box(Modifier.size(4.dp).clip(RoundedCornerShape(2.dp)).background(ZtsGreen))
                TabMark.ENDED -> Text("✓", color = ZtsTextSecondary, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                TabMark.NONE -> Unit
            }
        }
        if (vertical) {
            val name = if (group.name.length > VERTICAL_TAB_CHARS) group.name.take(VERTICAL_TAB_CHARS) + "…" else group.name
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(text = name.toCharArray().joinToString("\n"), color = fg, fontSize = 10.sp, lineHeight = 11.sp,
                    fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center)
                Text(text = "$count", color = fg, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                markView()
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 長い名前は途中を「…」で省く (頭と末尾の両方が読める)。全体は長押しで出る。
                // ⚠ 1.0.148〜1.0.152 はここに幅の指定が無く、ピンチしても変わらなかった。
                // 名前の欄だけを決まった幅にし、枚数 (·4) は欄の外に出して常に見せる。
                val fixed = widthDp > 0f
                Text(
                    text = com.zerotoship.z2term.workspace.middleEllipsis(group.name,
                        if (fixed) com.zerotoship.z2term.workspace.tabNameChars(widthDp) else 12),
                    color = fg,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (fixed) Modifier.width(widthDp.dp) else Modifier,
                )
                Text(text = " ·$count", color = fg, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
                Box(modifier = Modifier.padding(start = 5.dp)) { markView() }
            }
        }
        if (showInfo) TabInfoPopup(name = group.name, engine = stringResource(R.string.group_count, count))
        androidx.compose.material3.DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            com.zerotoship.z2term.workspace.GroupMenu(group) { menuOpen = false }
        }
    }

    if (showCloseConfirm) {
        ConfirmDialog(
            title = stringResource(R.string.confirm_close_group_title),
            message = stringResource(R.string.confirm_close_group_msg, count),
            confirmLabel = stringResource(R.string.confirm_close_busy_action),
            onConfirm = { showCloseConfirm = false; onClose() },
            onCancel = { showCloseConfirm = false }
        )
    }
}

/** タブ長押し中にチップ直下へ出す「タブ名 + 実行エンジン」ポップアップ (要望)。 */
@Composable
private fun TabInfoPopup(
    name: String, engine: String, id: String? = null, display: Int? = null, number: Int? = null
) {
    val density = LocalDensity.current
    // チップの下端に少し被せて出す量と、画面端からの最小マージン。
    val overlapPx = with(density) { 2.dp.roundToPx() }
    val marginPx = with(density) { 4.dp.roundToPx() }
    // チップ中央真下に出しつつ、ポップアップ全体が必ず画面内に収まるようクランプする (要望)。
    // BottomCenter は端のタブで横にはみ出すため、自前 PositionProvider で coerce する。
    val positionProvider = remember(overlapPx, marginPx) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize
            ): IntOffset {
                val anchorCenterX = anchorBounds.left + anchorBounds.width / 2
                val maxX = (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx)
                val x = (anchorCenterX - popupContentSize.width / 2).coerceIn(marginPx, maxX)
                val maxY = (windowSize.height - popupContentSize.height - marginPx).coerceAtLeast(marginPx)
                val y = (anchorBounds.bottom - overlapPx).coerceIn(marginPx, maxY)
                return IntOffset(x, y)
            }
        }
    }
    Popup(
        popupPositionProvider = positionProvider,
        properties = PopupProperties(focusable = false, clippingEnabled = false)
    ) {
        // ⚠ 各行に lineHeight を明示する。Material の Text は既定の文字スタイル (bodyLarge・行の高さ 22sp) を継ぐので、
        // 10〜12sp の字でも 1 行が 22sp になり、行の間が大きく空いていた (1.2.12)。
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(ZtsBgCard)
                .border(1.dp, ZtsGreen, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Text(
                text = name,
                color = ZtsTextPrimary,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 220.dp)
            )
            Text(
                text = "${stringResource(R.string.tab_popup_engine_label)}: $engine",
                color = ZtsGreen,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1
            )
            // list の番号と GUI の画面番号は短いので 1 行にまとめる (1.2.12。行が多く縦に間延びしていた)。
            val refs = listOfNotNull(number?.let { "list: $it" }, display?.let { "DISPLAY: :$it" })
            if (refs.isNotEmpty()) Text(
                text = refs.joinToString("  "),
                color = ZtsTextSecondary,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1
            )
            if (id != null) Text(
                text = "id: $id",
                color = ZtsTextSecondary,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1
            )
        }
    }
}

/**
 * サイズ調整帯の 1 軸。高さと幅で中身が違うだけなので、同じ形にして並べる。
 *
 * @param unit 値の後ろに出す単位 ("dp" / "%")。幅を % で持つ配置があるため可変にしてある。
 */
private class SizeAxis(
    val title: String,
    val value: Float,
    val range: ClosedFloatingPointRange<Float>,
    val steps: Int,
    val unit: String,
    val onChange: (Float) -> Unit,
)

/**
 * ツールバーの ⌨ をトリプルタップしたときだけ出すキーボードサイズ調整帯。
 *
 * ⭐ **高さと幅を必ず両方出す (0.8.431)。** 0.8.430 までは配置によって片方しか出せず、
 * 横画面のサイド配置では**幅しか変えられなかった**（高さの設定自体は前からあったのに、
 * この帯からは届かなかった）。下配置には幅の設定が無かったので新設した。
 * ⚠ **この帯を、サイズ変更で寸法が変わる入れ物の中に置かないこと。** 中に置くと、
 * スライダーを動かすたびに帯自身の幅が変わって狙いが定まらない（GUI タブの緑枠の中に
 * 置いていて実際にそうなっていた）。呼び出し側は必ず画面幅いっぱいの場所に置く。
 *
 * 常設ボタンは増やさず、トグルバーを非表示にしていても使える。
 */
@Composable
private fun KeyboardSizeBar(
    axes: List<SizeAxis>,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ZtsBgSecondary)
            .border(width = SIZE_BAR_BORDER, color = ZtsBorder)
            .padding(horizontal = 8.dp, vertical = SIZE_BAR_V_PADDING)
    ) {
        axes.forEachIndexed { index, axis ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(SIZE_BAR_ROW_HEIGHT),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = axis.title,
                    color = ZtsTextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 104.dp)
                )
                Slider(
                    value = axis.value.coerceIn(axis.range.start, axis.range.endInclusive),
                    onValueChange = axis.onChange,
                    valueRange = axis.range,
                    steps = axis.steps,
                    colors = SliderDefaults.colors(
                        thumbColor = ZtsGreen,
                        activeTrackColor = ZtsGreen,
                        inactiveTrackColor = ZtsBorder
                    ),
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "%.0f%s".format(axis.value, axis.unit),
                    color = ZtsGreen,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    modifier = Modifier.widthIn(min = 44.dp)
                )
                // ✕ は 1 行目にだけ置く (軸ごとに閉じるボタンが並ぶと押し間違える)。
                if (index == 0) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(onClick = onClose)
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Text(text = "✕", color = ZtsTextSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                } else {
                    Spacer(modifier = Modifier.width(28.dp))
                }
            }
        }
    }
}

// サイズ調整帯の寸法。帯の高さ ([KEYBOARD_SIZE_BAR_HEIGHT]) をキーボードの高さの上限に使うので、
// 帯の見た目を変えるときはここを変える。軸は [keyboardSizeAxes] が返す高さ・幅の 2 本。
private val SIZE_BAR_ROW_HEIGHT = 40.dp
private val SIZE_BAR_V_PADDING = 2.dp
private val SIZE_BAR_BORDER = 1.dp
private const val SIZE_BAR_AXES = 2
private val KEYBOARD_SIZE_BAR_HEIGHT =
    SIZE_BAR_ROW_HEIGHT * SIZE_BAR_AXES + SIZE_BAR_V_PADDING * 2 + SIZE_BAR_BORDER * 2

/**
 * 独自キーボードの高さの上限 (dp)。本体の高さ [contentHeight] から、サイズ調整帯 1 枚ぶんを残す (1.0.81)。
 *
 * ⛔ **設定の上限 (`MAX_*_KB_HEIGHT_DP`) だけで抑えない (利用者の指摘)。** 横画面の本体は 300dp 前後
 * しか無いのに、高さは 500dp まで上げられた。キーボードが本体を埋めると端末の領域が 0 になり、
 * その上に重ねて出すサイズ調整帯がキーボードの後ろに隠れて**押せなくなり、戻す手段が無くなった**。
 * ⇒ 実際に使える高さで抑え、端末の領域には少なくとも帯が収まる高さを必ず残す。設定値そのものは
 * 書き換えない (画面の大きい向き・端末では、設定どおりの高さで出る)。
 */
internal fun keyboardHeightCapDp(contentHeight: Dp): Float =
    (contentHeight - KEYBOARD_SIZE_BAR_HEIGHT).value

/**
 * いまの向き・配置に応じたサイズ調整帯の軸を組み立てる (端末タブ / GUI タブ共通)。
 *
 * - サイド配置 (横画面 左/右): 幅 = `landscapeKeyboardWidthDp` (実寸) / 高さ = `landscapeKeyboardHeightDp`
 * - 下配置 (縦画面・横画面下): 高さ = 向きごとの dp / 幅 = 向きごとの **%** (0.8.431 で新設)
 *
 * ⚠ **高さを先に置く。** よく触るのは高さで、幅は「はみ出す/届かない」を直すときだけ触る。
 * 高さの右端は [heightCapDp] (画面に収まる高さ) で止め、表示する値も実際に出ている高さにする (1.0.81)。
 */
@Composable
private fun keyboardSizeAxes(
    settings: AppSettings.Snapshot,
    isLandscape: Boolean,
    isSideKeyboard: Boolean,
    heightCapDp: Float,
    onHeightChange: (Float) -> Unit,
    onWidthChange: (Float) -> Unit,
): List<SizeAxis> {
    val heightMin = if (isLandscape) AppSettings.MIN_LANDSCAPE_KB_HEIGHT_DP else AppSettings.MIN_PORTRAIT_KB_HEIGHT_DP
    val heightMax = minOf(
        if (isLandscape) AppSettings.MAX_LANDSCAPE_KB_HEIGHT_DP else AppSettings.MAX_PORTRAIT_KB_HEIGHT_DP,
        heightCapDp
    ).coerceAtLeast(heightMin)
    val height = SizeAxis(
        title = stringResource(
            if (isLandscape) R.string.settings_kb_height_landscape
            else R.string.settings_kb_height_portrait
        ),
        value = (if (isLandscape) settings.landscapeKeyboardHeightDp else settings.portraitKeyboardHeightDp)
            .coerceIn(heightMin, heightMax),
        range = heightMin..heightMax,
        // 20dp 刻み (以前の 200..500dp / 14 段、200..460dp / 12 段と同じ間隔)。右端が画面で変わっても刻みは保つ。
        steps = (((heightMax - heightMin) / 20f).roundToInt() - 1).coerceAtLeast(0),
        unit = "dp",
        onChange = onHeightChange,
    )
    val width = if (isSideKeyboard) {
        SizeAxis(
            title = stringResource(R.string.settings_landscape_kb_width),
            value = settings.landscapeKeyboardWidthDp,
            range = AppSettings.MIN_LANDSCAPE_KB_WIDTH_DP..AppSettings.MAX_LANDSCAPE_KB_WIDTH_DP,
            steps = 13,
            unit = "dp",
            onChange = onWidthChange,
        )
    } else {
        SizeAxis(
            title = stringResource(R.string.settings_kb_width_bottom),
            value = if (isLandscape) settings.landscapeBottomKeyboardWidthPercent
                else settings.portraitKeyboardWidthPercent,
            range = AppSettings.MIN_KB_WIDTH_PERCENT..AppSettings.MAX_KB_WIDTH_PERCENT,
            steps = 11,
            unit = "%",
            onChange = onWidthChange,
        )
    }
    return listOf(height, width)
}

/**
 * 幅を 100% 未満にした独自キーボードを、端末の上に浮かせて自由に動かす (0.9.1)。
 *
 * 上端のつまみを掴んで動かす (キーの長押しに割り当てた操作とぶつけないため・利用者の選択)。
 * 位置は空いている範囲に対する割合 ([x], [y]) で持つので、大きさや向きが変わっても画面から
 * はみ出さない。離したときだけ [onMoved] で保存する。変換候補はキーボードに付いて動く。
 */
@Composable
private fun BoxScope.FloatingKeyboard(
    widthPercent: Float,
    x: Float,
    y: Float,
    onMoved: (Float, Float) -> Unit,
    composing: ComposingState,
    keyboard: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.matchParentSize()) {
        val areaWidth = constraints.maxWidth
        val areaHeight = constraints.maxHeight
        var own by remember { mutableStateOf(IntSize.Zero) }
        var position by remember(x, y) { mutableStateOf(Offset(x, y)) }
        val save by rememberUpdatedState(onMoved)
        val free by rememberUpdatedState(
            IntSize((areaWidth - own.width).coerceAtLeast(0), (areaHeight - own.height).coerceAtLeast(0))
        )
        val fraction = (widthPercent / 100f).coerceIn(
            AppSettings.MIN_KB_WIDTH_PERCENT / 100f,
            AppSettings.MAX_KB_WIDTH_PERCENT / 100f,
        )
        Column(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (position.x.coerceIn(0f, 1f) * free.width).roundToInt(),
                        (position.y.coerceIn(0f, 1f) * free.height).roundToInt(),
                    )
                }
                .width(maxWidth * fraction)
                .onSizeChanged { own = it }
        ) {
            CandidateBar(composing = composing, modifier = Modifier.fillMaxWidth())
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp)
                    .background(ZtsBgSecondary)
                    .border(width = 1.dp, color = ZtsBorder)
                    // 保存した位置が戻ってくると position は作り直されるので、それを鍵に掴み直す。
                    .pointerInput(x, y) {
                        detectDragGestures(
                            onDragEnd = { save(position.x, position.y) },
                        ) { change, amount ->
                            change.consume()
                            val space = free
                            position = Offset(
                                if (space.width > 0) (position.x + amount.x / space.width).coerceIn(0f, 1f) else position.x,
                                if (space.height > 0) (position.y + amount.y / space.height).coerceIn(0f, 1f) else position.y,
                            )
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(ZtsTextSecondary)
                )
            }
            keyboard()
        }
    }
}

/**
 * 下配置キーボードの幅 (%) を横並びの中央寄せに変換する Modifier (0.8.431)。
 * 100% では従来どおり [Modifier.fillMaxWidth] と同じ。
 */
private fun Modifier.bottomKeyboardWidth(percent: Float): Modifier =
    this.fillMaxWidth(
        (percent / 100f).coerceIn(
            AppSettings.MIN_KB_WIDTH_PERCENT / 100f,
            AppSettings.MAX_KB_WIDTH_PERCENT / 100f,
        )
    )

/**
 * [KeyboardStyle] を縦方向だけ拡縮して総高さを [targetHeightDp] にそろえる (縦画面・横画面共通)。
 * 5 行 × 1 行 = 5*keyHeight + α なので、naturalHeight を [targetHeightDp] にそろえて
 * keyHeight も比例拡縮する。フォントサイズはやや控えめに同方向にスケール (0.85〜1.4 倍に丸め)。
 *
 * ⚠ **入力メソッド ([com.zerotoship.z2term.ime.Z2ImeService]) からも使う**ので internal。
 * 高さの設定は端末とアプリ内の入力欄で同じものが効かないと、切り替えるたびに背丈が変わる。
 */
internal fun scaledKeyboardStyle(
    base: KeyboardStyle,
    targetHeightDp: Float,
    labelScalePercent: Float = AppSettings.DEFAULT_KEY_LABEL_SCALE_PERCENT,
    fontFamily: FontFamily = FontFamily.Monospace,
): KeyboardStyle {
    // 全キーの字の大きさ (1.2.52) もここで掛ける。端末・GUI・OS のキーボードで同じ大きさになる。
    return base.scaledToHeight(targetHeightDp.dp).withLabelScale(labelScalePercent / 100f)
        .copy(fontFamily = fontFamily)
}

/**
 * 横画面時に左右どちらかに出すサイドキーボード列。
 *
 * 幅は [widthDp] (設定 `landscapeKeyboardWidthDp`、既定 420dp、可動 280-700dp) で可変。
 * 1 キー = widthDp/10dp 相当 (例: 420dp → 42dp/key)。Spacious スタイルでさらに高さも増える。
 * 高さは Row 内で fillMaxHeight、キーボード本体は上端に揃え、下に余白が出る分は背景色で塗る。
 */
@Composable
private fun SideKeyboardColumn(
    style: KeyboardStyle,
    composing: ComposingState,
    faceEntries: List<KeyboardFaceEntry>,
    widthDp: Float,
    onBytes: (ByteArray) -> Unit,
    onKey: (NamedKey, KeyModifiers) -> Unit,
    onNamedKey: ((NamedKey) -> Unit)? = null,
    onVoiceInput: (() -> Unit)? = null,
) = PhoneScale {  // 幅も高さもキーボードの設定どおり。表示の大きさ (1.2.135) では変えない。
    Column(
        modifier = Modifier
            .width(widthDp.dp)
            .fillMaxHeight()
            .background(ZtsBgPrimary)
            .border(width = 1.dp, color = ZtsBorder)
    ) {
        Box(modifier = Modifier
            .fillMaxWidth()
            .height(style.naturalHeight)
        ) {
            TerminalKeyboard(
                onBytes = onBytes,
                onKey = onKey,
                onNamedKey = onNamedKey,
                onVoiceInput = onVoiceInput,
                composing = composing,
                style = style,
                faceEntries = faceEntries,
            )
        }
    }
}

/**
 * かな漢字変換の候補バー。キーボードの上に重ねて浮かせる (端末画面の下端にかぶせる)。
 * これによりキーボード本体の高さ・キーサイズは一切変わらない。
 *
 * 通常モード (スプリット未起動):
 *   左端: 入力中ひらがな全体 (タップで生のまま確定)。続いて変換/予測候補 (タップで確定)。
 * スプリット変換モード (`変換` キー押下後):
 *   左端: フォーカス中のセグメント (緑塗りで強調) + 残りのひらがな (薄色)。
 *   続いて当該セグメントに対する候補 (タップで確定 → 自動で次のセグメントへ)。
 *   ◀ / ▶ キーでフォーカス範囲を縮小 / 拡大できる。
 * composing が空のときは何も描かない。
 *
 * ⚠ **入力メソッド ([com.zerotoship.z2term.ime.Z2ImeService]) からも使う**ので internal。
 * 端末とアプリ内の入力欄で候補の見た目・操作が違うと、同じキーボードに見えなくなる。
 */
/**
 * 候補バーの固定高さ (上下 2 段ぶん)。
 *
 * ⚠ 入力メソッド ([com.zerotoship.z2term.ime.Z2ImeService]) はこの高さの**席を常に確保**して
 * 入力ビューの高さを動かさない。高さが変わると入力メソッドの窓がリサイズされ、新しい窓枠が
 * タップを配る側へ伝わるまでの数フレームだけ古い窓枠で座標が決まる = この高さぶん上のキーが
 * 反応するため。席は透明で、使っていない間は insets からも外れる (`onComputeInsets`) ので
 * 画面には出ない。実際の高さと確保する高さがズレないよう、定数は 1 か所に置いて共有する。
 */
internal val CandidateBarHeight = 76.dp

@Composable
internal fun CandidateBar(
    composing: ComposingState,
    modifier: Modifier = Modifier
) {
    // 外付けキーボードの文節ごとの変換 (1.2.210)。変換した形は打っている場所に出るので、ここは候補の一覧。
    composing.segments?.let { SegmentBar(it, modifier); return }
    if (!composing.isActive) {
        // 確定した直後: 次の言葉の予測 (1.0.139)。何も打たなくても、直前の語に続く語を出す。
        val next = composing.nextWords
        if (next.isNotEmpty()) NextWordBar(words = next, onPick = composing::commitNextWord, modifier = modifier)
        return
    }
    val candidates = composing.candidates
    val isSplit = composing.isSplitMode
    // 候補サイクル選択 index: -1 なら「生かな (head)」が選択中、0+ なら候補配列の index。
    // 変換キー連打でこの index が循環し、選択中のピルが緑塗りでハイライトされる。
    val selIdx = composing.selectedCandidateIndex
    val rawSelected = selIdx == -1
    // 長文の一括予測 (各ブロック第1候補を連結した「文まるごと」候補)。tail があるときのみ出す。
    val full = composing.fullPrediction
    val hasFull = full != null
    //   通し index: 0=head, [full], base+i=候補 i
    //   先頭ピルは「打った生かな全体」を連続表示し、その中で先頭ブロックの境目を示す
    //   (別の tail ラベルは廃止)。◀▶ は先頭ブロック範囲を伸縮し候補が追従する。
    val base = 1 + (if (hasFull) 1 else 0)
    // 上下 2 段の候補バー。各行は独立に左詰め (開始位置は揃わなくてよい) しつつ、両行を含む
    // 内側 Column を **1 つの horizontalScroll** で動かす。これで上下は必ず同じ量だけスクロールし、
    // ズレ (ドリフト) が起きない。列を揃えないので短い候補に無駄な隙間も出ない。
    //   even index = 上段 / odd index = 下段。
    val scrollState = rememberScrollState()
    val itemWidths = remember { mutableStateMapOf<Int, Int>() }
    val gapPx = with(LocalDensity.current) { 4.dp.roundToPx() }
    // 候補サイクルで選択が変わったら、その候補が属する段で手前ピル幅を積んで x を求め、見える位置へ。
    LaunchedEffect(selIdx, candidates.size, itemWidths.size) {
        val target = if (selIdx < 0) 0 else base + selIdx
        if (target in 0 until (base + candidates.size)) {
            var x = 0
            var i = target % 2
            while (i < target) { x += (itemWidths[i] ?: 0) + gapPx; i += 2 }
            scrollState.animateScrollTo((x - gapPx).coerceAtLeast(0))
        }
    }

    // 描画順に通し index を採番してピルを作る (even=上段, odd=下段)。
    val pills = ArrayList<Pair<Int, @Composable () -> Unit>>()
    var nextIdx = 0
    // head ピル。打った生かな**全体**を連続表示する。スプリット中は先頭ブロック (splitHead) を
    // 濃色、残り (splitTail) を薄色にし、境目に caret (地色反転の細バー) を挟んで「今の先頭ブロック
    // の範囲」を示す。◀▶ でこの境目が動き、候補が追従する。タップで生確定 (commitRaw)。
    run {
        val myIdx = nextIdx++
        pills.add(myIdx to {
            Box(
                modifier = Modifier
                    .onSizeChanged { itemWidths[myIdx] = it.width }
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (rawSelected) ZtsGreen else ZtsBgCard)
                    .border(1.dp, ZtsGreen, RoundedCornerShape(6.dp))
                    .clickable { composing.commitRaw() }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                val blockColor = if (rawSelected) Color.Black else ZtsGreen
                val tailColor = if (rawSelected) Color.Black.copy(alpha = 0.45f) else ZtsTextSecondary
                Text(
                    text = buildAnnotatedString {
                        if (isSplit) {
                            withStyle(SpanStyle(color = blockColor, fontWeight = FontWeight.Bold)) {
                                append(composing.splitHead)
                            }
                            // 先頭ブロックと残りかなの境目 (◀▶ で動く)。
                            withStyle(SpanStyle(background = blockColor)) { append(" ") }
                            withStyle(SpanStyle(color = tailColor)) { append(composing.splitTail) }
                        } else {
                            withStyle(SpanStyle(color = blockColor, fontWeight = FontWeight.Bold)) {
                                append(composing.text)
                            }
                        }
                    },
                    fontSize = 15.sp, fontFamily = FontFamily.Monospace
                )
            }
        })
    }
    // 長文の一括予測ピル。各ブロック第1候補を連結した「文まるごと」候補。タップで全文確定。
    if (full != null) {
        val myIdx = nextIdx++
        pills.add(myIdx to {
            Box(
                modifier = Modifier
                    .onSizeChanged { itemWidths[myIdx] = it.width }
                    .clip(RoundedCornerShape(6.dp))
                    .background(ZtsGreenDim)
                    .border(1.dp, ZtsGreen, RoundedCornerShape(6.dp))
                    .clickable { composing.commitFull() }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(text = full, color = Color.Black, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            }
        })
    }
    // 変換 / 予測候補。選択中は緑塗りでハイライト → ⏎ で確定。
    candidates.forEachIndexed { i, cand ->
        val myIdx = base + i
        val selected = (i == selIdx)
        pills.add(myIdx to {
            Box(
                modifier = Modifier
                    .onSizeChanged { itemWidths[myIdx] = it.width }
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (selected) ZtsGreen else ZtsBgCard)
                    .border(1.dp, if (selected) ZtsGreen else ZtsBorder, RoundedCornerShape(6.dp))
                    .clickable { composing.commit(cand) }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = cand,
                    color = if (selected) Color.Black else ZtsTextPrimary,
                    fontSize = 15.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    fontFamily = FontFamily.Monospace
                )
            }
        })
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(CandidateBarHeight)
            .background(ZtsBgSecondary)
            .border(width = 1.dp, color = ZtsBorder)
            .padding(horizontal = 4.dp, vertical = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .horizontalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                pills.forEach { (i, content) -> if (i % 2 == 0) content() }
            }
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                pills.forEach { (i, content) -> if (i % 2 == 1) content() }
            }
        }
    }
}

/**
 * 次の言葉の予測の候補バー (1.0.139)。[CandidateBar] と同じ大きさ・同じ 2 段の並び
 * (1 番目が上段の先頭、そこから上下を交互) で、押すとその語をそのまま確定する。
 * 打ちかけのかなが無いので、先頭の「生かな」ピルは無い。
 */
@Composable
private fun NextWordBar(
    words: List<String>,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(CandidateBarHeight)
            .background(ZtsBgSecondary)
            .border(width = 1.dp, color = ZtsBorder)
            .padding(horizontal = 4.dp, vertical = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .horizontalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            for (row in 0..1) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    words.forEachIndexed { i, w -> if (i % 2 == row) NextWordPill(word = w, onPick = onPick) }
                }
            }
        }
    }
}

/**
 * 文節ごとの変換の候補バー (1.2.210)。上段は文全体の今の形 (注目している文節に色)、下段はその文節の候補。
 * ⚠ 上段は打っている場所に出るものと同じだが、GUI のタブは打ちかけを表示できないので、ここにも要る。
 */
@Composable
private fun SegmentBar(conversion: SegmentConversion, modifier: Modifier = Modifier) {
    val candidates = conversion.candidates
    val selected = conversion.selected
    val scrollState = rememberScrollState()
    val widths = remember(candidates) { mutableStateMapOf<Int, Int>() }
    val gapPx = with(LocalDensity.current) { 4.dp.roundToPx() }
    LaunchedEffect(selected, candidates, widths.size) {
        // 1 つ前の候補も見えるところまで (選んだものを左端に寄せると、戻れることが分からない)。
        scrollState.animateScrollTo((0 until selected - 1).sumOf { (widths[it] ?: 0) + gapPx })
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(CandidateBarHeight)
            .background(ZtsBgSecondary)
            .border(width = 1.dp, color = ZtsBorder)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = buildAnnotatedString {
                    conversion.segments.forEachIndexed { i, s ->
                        withStyle(
                            if (i == conversion.focus) SpanStyle(color = ZtsGreen, fontWeight = FontWeight.Bold)
                            else SpanStyle(color = ZtsTextSecondary)
                        ) { append(s.surface) }
                    }
                },
                fontSize = 15.sp, fontFamily = FontFamily.Monospace, maxLines = 1,
            )
        }
        Row(
            Modifier.weight(1f).horizontalScroll(scrollState),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            candidates.forEachIndexed { i, c ->
                Box(
                    Modifier
                        .onSizeChanged { widths[i] = it.width }
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (i == selected) ZtsGreen else ZtsBgCard)
                        .border(1.dp, if (i == selected) ZtsGreen else ZtsBorder, RoundedCornerShape(6.dp))
                        .clickable { conversion.pick(i) }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(c, color = if (i == selected) Color.Black else ZtsTextPrimary, fontSize = 15.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

/** [NextWordBar] の 1 語。見た目は [CandidateBar] の候補と同じ。 */
@Composable
private fun NextWordPill(word: String, onPick: (String) -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(ZtsBgCard)
            .border(1.dp, ZtsBorder, RoundedCornerShape(6.dp))
            .clickable { onPick(word) }
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(text = word, color = ZtsTextPrimary, fontSize = 15.sp, fontFamily = FontFamily.Monospace)
    }
}

/**
 * 端末右端の掴めるスクロールバー (要望)。scrollback がある時だけ出す。
 *
 * スクロール位置は [TerminalSession.scrollOffset] が真実 (0=最新/最下端、scrollbackSize=最古/最上端)。
 * つまみの縦位置 thumbTop は「画面より上にある履歴の割合」に比例させる:
 *   frac = (scrollbackSize - scrollOffset) / scrollbackSize   (0=最下端, 1=最上端)
 * つまみを掴んでドラッグしたら、その縦位置を frac に戻して scrollOffset を逆算する。
 * バッファは StateFlow でないため [TerminalSession.redrawTick] と scrollOffset の変化で再評価する。
 */
@Composable
internal fun TerminalScrollbar(
    session: TerminalSession,
    matchRows: List<Int>,
    onSeek: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val scrollOffset by session.scrollOffset.collectAsState()
    val redraw by session.redrawTick.collectAsState()
    val selection by session.selection.collectAsState()
    // buffer 値はバッファ更新 (redraw) / スクロールのたびに読み直す。
    // ⚠ 鍵に session を入れる。タブを切り替えても同じ部品が使い回されるので、入れないと前のタブの値が残る
    val scrollbackSize = remember(session, redraw, scrollOffset) { session.emulator.buffer.scrollbackSize }
    val rows = remember(session, redraw) { session.emulator.buffer.rows.coerceAtLeast(1) }
    // つまみの処理 (pointerInput(Unit)) は張り替えないので、今のタブはここから読む (1.2.6・利用者の報告)。
    // 直接 session を使うと、最初に出たときのタブを持ったままになり、タブを切り替えた後は前のタブが
    // スクロールされて、今のタブはつまみだけが動いた (なぞって選ぶとバーが作り直されて直っていた)
    val currentSession by rememberUpdatedState(session)
    // 履歴が無い / 選択中 (ハンドル操作と干渉させない) は出さない。
    if (scrollbackSize <= 0 || selection != null) return

    val density = LocalDensity.current
    val barWidth = 8.dp
    val hitWidth = 32.dp          // 見た目より広いタッチ領域 (細いつまみを掴みやすくする)
    val hitPadY = 10.dp           // 上下にも当たり判定を広げる
    val minThumbPx = with(density) { 44.dp.toPx() }

    BoxWithConstraints(modifier = modifier) {
        val trackH = constraints.maxHeight.toFloat()
        if (trackH <= 0f) return@BoxWithConstraints
        val totalRows = (scrollbackSize + rows).toFloat()
        val thumbH = (trackH * rows / totalRows).coerceIn(minThumbPx.coerceAtMost(trackH), trackH)
        val maxThumbTop = (trackH - thumbH).coerceAtLeast(0f)
        val frac = (scrollbackSize - scrollOffset).toFloat() / scrollbackSize
        val stateTop = (maxThumbTop * frac).coerceIn(0f, maxThumbTop)

        // ドラッグ中はここに指の位置を直接入れ、つまみの描画に使う。
        // scrollOffset(StateFlow) → recomposition の往復を待たずに追従するので、
        // 指とつまみがずれない (「掴んだ後もたつく」対策)。
        var dragTop by remember { mutableStateOf<Float?>(null) }
        val thumbTop = dragTop ?: stateTop

        // pointerInput は張り替えると進行中のジェスチャが捨てられる。以前は
        // scrollbackSize を key にしていたため、端末に出力があるたび (= scrollback が
        // 伸びるたび) 検出器が作り直され、掴んだ指が外れていた。
        // key は Unit にし、変化する値は rememberUpdatedState 経由で読む。
        val metrics = rememberUpdatedState(Triple(scrollbackSize, maxThumbTop, thumbH))

        // 検索ヒットの目盛り (0.8.233)。件数は「3 / 17」と出ていても、**17 件が上に固まって
        // いるのか散っているのか**が分からず ∨ を連打することになっていた。位置を出すだけで
        // 「あと何回押すか」が読める。検索していないときは matchRows が空なので何も描かない。
        if (matchRows.isNotEmpty()) {
            val tickH = with(density) { 2.dp.toPx() }
            // 同じ画素行に何本も描いても情報は増えないので間引く。grep 的な検索で
            // 数百件ヒットしても、帯にならず「濃さ」で分かる程度に留める。
            val ticks = remember(matchRows, trackH, totalRows) {
                matchRows.asSequence()
                    .map { abs -> (trackH * abs / totalRows).coerceIn(0f, trackH - tickH) }
                    .map { y -> (y / tickH).toInt() to y }
                    .distinctBy { it.first }
                    .map { it.second }
                    .toList()
            }
            ticks.forEach { y ->
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset { IntOffset(0, (y - with(density) { 5.dp.toPx() }).roundToInt()) }
                        // 当たり判定はつまみと同じ幅・高さ 12dp。細い線を狙わせない。
                        .width(hitWidth)
                        .height(12.dp)
                        .clickable {
                            val abs = (y / trackH * totalRows).roundToInt()
                            onSeek(abs)
                        },
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Box(
                        modifier = Modifier
                            .padding(end = 2.dp)
                            .width(barWidth)
                            .height(with(density) { tickH.toDp() })
                            .background(ZtsGreen.copy(alpha = 0.75f))
                    )
                }
            }
        }

        // つまみ。掴んで上下ドラッグで scrollback を移動できる。
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(0, (thumbTop - with(density) { hitPadY.toPx() }).roundToInt()) }
                .width(hitWidth)
                .height(with(density) { thumbH.toDp() } + hitPadY * 2)
                .pointerInput(Unit) {
                    // Initial パスで受けて即 consume する自前ループ。
                    //  - タッチスロープを待たないので down の瞬間から掴める
                    //    (detectDragGestures は数十 px 動かすまで反応しない)
                    //  - Initial で consume するため、下に重なっている端末 View
                    //    (AndroidView = TerminalInputView) にイベントが渡らない。
                    //    Main パスで渡ると View 側が「自分が処理した」として change を
                    //    consume し、drag ループが「他に取られた」と判断して即中断する
                    //    (= つまみを掴んでも動かない)。
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitPointerEvent(PointerEventPass.Initial)
                                .changes.firstOrNull { it.changedToDownIgnoreConsumed() }
                                ?: continue
                            down.consume()
                            val (sbSize, maxTop, _) = metrics.value
                            if (sbSize <= 0 || maxTop <= 0f) continue
                            var top = (maxTop *
                                ((sbSize - currentSession.scrollOffset.value).toFloat() / sbSize))
                                .coerceIn(0f, maxTop)
                            dragTop = top
                            while (true) {
                                val change = awaitPointerEvent(PointerEventPass.Initial)
                                    .changes.firstOrNull { it.id == down.id } ?: break
                                // ⚠ 移動量は consume する前に読むこと。
                                // positionChange() は consume 済みの change に対して
                                // Offset.Zero を返すため、先に consume すると移動量が
                                // 常に 0 になりつまみが 1px も動かない。
                                val dy = change.positionChange().y
                                change.consume()
                                if (!change.pressed) break          // 指を離した
                                val (size, mt, _) = metrics.value
                                if (size <= 0 || mt <= 0f) continue
                                top = (top + dy).coerceIn(0f, mt)
                                dragTop = top
                                // frac=0 → offset=scrollbackSize(最上端)、frac=1 → offset=0(最下端)。
                                val f = (top / mt).coerceIn(0f, 1f)
                                currentSession.setScrollOffset(
                                    (size * (1f - f)).roundToInt().coerceIn(0, size)
                                )
                            }
                            dragTop = null
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 2.dp)
                    .width(barWidth)
                    .height(with(density) { thumbH.toDp() })
                    .clip(RoundedCornerShape(4.dp))
                    .background(ZtsGreen.copy(alpha = if (dragTop != null) 0.9f else 0.55f))
            )
        }
    }
}

/**
 * 選択コピー / 最新位置へ戻るボタンなどのフローティング表示。
 */
@Composable
internal fun ScrollIndicators(
    session: TerminalSession,
    modifier: Modifier = Modifier
) {
    val scrollOffset by session.scrollOffset.collectAsState()
    val selection by session.selection.collectAsState()
    val selectionDragging by session.selectionDragging.collectAsState()

    Box(modifier = modifier) {
        if (selection != null) {
            // 「コピー」フローティングボタン (中央下)
            // ⚠ 拡大鏡は画面に描かれたものをそのまま写す。指で動かしている間は出さない。
            if (!selectionDragging) Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(ZtsGreen)
                    .clickable {
                        session.copySelectionToClipboard()
                        session.clearSelection()
                    }
                    .padding(horizontal = 18.dp, vertical = 8.dp)
            ) {
                Text(
                    text = stringResource(R.string.terminal_action_copy),
                    color = Color.Black,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        } else if (scrollOffset > 0) {
            // スクロール位置インジケータ (右上、小、半透明)。今どれだけ遡っているか。
            // 表示だけで押せない。1.1.118 で「押すと履歴の一番上へ」を足したが、1.1.130 で外した
            // (利用者の報告: 1000 行ほどで止まる・ほかにもおかしな動きがある)。
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 8.dp, top = 4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(ZtsBgCard.copy(alpha = 0.75f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = pluralStringResource(R.plurals.scroll_offset_indicator, scrollOffset, scrollOffset),
                    color = ZtsTextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            // 「最新へ↓」薄ボタン (右下)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 16.dp)
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(ZtsBgCard.copy(alpha = 0.82f))
                    .border(1.dp, ZtsGreen.copy(alpha = 0.6f), CircleShape)
                    .clickable { session.jumpToBottom() },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "↓",
                    color = ZtsGreen,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}
