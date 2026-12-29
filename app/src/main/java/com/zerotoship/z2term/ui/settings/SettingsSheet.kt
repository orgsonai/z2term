package com.zerotoship.z2term.ui.settings

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.RequiresApi
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.zerotoship.z2term.BuildConfig
import com.zerotoship.z2term.R
import com.zerotoship.z2term.core.SessionManager
import com.zerotoship.z2term.core.DistroDeletion
import com.zerotoship.z2term.distro.DistroDataDeletion
import com.zerotoship.z2term.distro.DistroOperations
import com.zerotoship.z2term.core.TerminalSession
import com.zerotoship.z2term.distro.DistroBundle
import com.zerotoship.z2term.distro.DistroSpec
import com.zerotoship.z2term.emulator.AvailableThemes
import com.zerotoship.z2term.emulator.TerminalTheme
import com.zerotoship.z2term.gui.GuiSize
import com.zerotoship.z2term.legal.LicensesDialog
import com.zerotoship.z2term.proot.ProotLauncher
import com.zerotoship.z2term.proot.RootProbe
import com.zerotoship.z2term.service.NotificationLogService
import com.zerotoship.z2term.service.ServerDaemonManager
import com.zerotoship.z2term.service.SmsLogReceiver
import com.zerotoship.z2term.service.SystemEventService
import com.zerotoship.z2term.service.TerminalService
import com.zerotoship.z2term.backup.AutoBackup
import com.zerotoship.z2term.service.NetGuard
import com.zerotoship.z2term.security.AppLock
import com.zerotoship.z2term.settings.AppLanguages
import com.zerotoship.z2term.settings.AppSettings
import com.zerotoship.z2term.settings.BatteryGuard
import com.zerotoship.z2term.settings.CustomThemeStore
import com.zerotoship.z2term.settings.LocaleHelper
import com.zerotoship.z2term.settings.UiScale
import com.zerotoship.z2term.settings.RootfsCacheCleaner
import com.zerotoship.z2term.settings.SettingsGroup
import com.zerotoship.z2term.settings.SettingsGroupStore
import com.zerotoship.z2term.ui.components.DownloadConfirmDialog
import com.zerotoship.z2term.ui.components.ResidentActionDialog
import com.zerotoship.z2term.ui.components.rememberReorderState
import com.zerotoship.z2term.ui.components.reorderItem
import com.zerotoship.z2term.ui.components.reorderLongPressHandle
import com.zerotoship.z2term.ui.terminal.Guide
import com.zerotoship.z2term.ui.terminal.GuideHost
import com.zerotoship.z2term.ui.terminal.NoOsSettingsNotice
import com.zerotoship.z2term.ui.terminal.ToolbarButtonSpec
import com.zerotoship.z2term.ui.terminal.ToolbarButtons
import com.zerotoship.z2term.ui.terminal.guideDesc
import com.zerotoship.z2term.ui.terminal.keyboard.KeyLayoutJson
import com.zerotoship.z2term.ui.terminal.keyboard.KeyLayout
import com.zerotoship.z2term.ui.terminal.keyboard.SPECIAL_KEY_LAYOUT_ID
import com.zerotoship.z2term.ui.terminal.keyboard.specialKeyLayoutFromJson
import com.zerotoship.z2term.ui.terminal.keyboard.KeyboardFace
import com.zerotoship.z2term.ui.terminal.keyboard.KeyboardFaceConfig
import com.zerotoship.z2term.ui.terminal.keyboard.KeyboardFaceEntry
import com.zerotoship.z2term.ui.terminal.keyboard.KeyboardStyle
import com.zerotoship.z2term.ui.terminal.keyboard.CustomKaomojiStore
import com.zerotoship.z2term.ui.terminal.keyboard.UserDictStore
import com.zerotoship.z2term.ui.terminal.keyboard.asTemplate
import com.zerotoship.z2term.ui.terminal.keyboard.builtinFaceTemplate
import com.zerotoship.z2term.ui.terminal.keyboard.matchesDefaults
import com.zerotoship.z2term.ui.terminal.keyboard.withBuiltinDefaults
import com.zerotoship.z2term.ui.terminal.keyboard.asciiKeyLayout
import com.zerotoship.z2term.ui.terminal.keyboard.newKeyLayoutId
import com.zerotoship.z2term.ui.terminal.keyboard.nextActiveAfterRemove
import com.zerotoship.z2term.ui.terminal.keyboard.japaneseKeyLayout
import com.zerotoship.z2term.ui.terminal.keyboard.numberKeyLayout
import com.zerotoship.z2term.ui.terminal.keyboard.romajiKeyLayout
import com.zerotoship.z2term.ui.terminal.keyboard.removeLayout
import com.zerotoship.z2term.ui.terminal.keyboard.uniqueKeyLayoutName
import com.zerotoship.z2term.ui.terminal.keyboard.upsertLayout
import com.zerotoship.z2term.ui.terminal.stopEverythingAndQuit
import com.zerotoship.z2term.ui.theme.TerminalFontOption
import com.zerotoship.z2term.ui.theme.TerminalFontOptions
import com.zerotoship.z2term.ui.theme.UserFonts
import com.zerotoship.z2term.ui.theme.ZtsBgCard
import com.zerotoship.z2term.ui.theme.ZtsBgPrimary
import com.zerotoship.z2term.ui.theme.ZtsBgSecondary
import com.zerotoship.z2term.ui.theme.ZtsBorder
import com.zerotoship.z2term.ui.theme.ZtsError
import com.zerotoship.z2term.ui.theme.ZtsGreen
import com.zerotoship.z2term.ui.theme.ZtsTextPrimary
import com.zerotoship.z2term.ui.theme.ZtsTextTertiary
import com.zerotoship.z2term.ui.theme.ZtsTextSecondary
import com.zerotoship.z2term.ui.theme.ZtsWarning
import com.zerotoship.z2term.ui.theme.rememberTerminalFontFamily
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 設定ページ (全画面)。従来は下から重なる ModalBottomSheet だったが、「別ページ」として
 * 全画面に表示する (要望)。戻る矢印 / システムバックで前の画面へ戻る。
 *
 * 公開する設定項目:
 *  - ターミナルテーマ (AvailableThemes)
 *  - フォントファミリー (TerminalFontOptions)
 *  - フォントサイズ (sp、8〜32)
 *  - スクロールバック行数 (500〜50000)
 *  - ディストロ (DistroSpec.ALL)
 *  - 全角曖昧文字を 2 セル扱い (EAW Ambiguous)
 *  - 起動時に流す init コマンド
 *
 * アクションボタン:
 *  - 端末リセット (画面クリア + 再起動)。画面クリア単体は CTRL+L で行える。
 *
 * OS のクリーンインストールは distro の「切替」セクションへ統合した
 * (チェック ON → 対象を選ぶ/GUI を開く で入れ直す。起動・再起動でチェックは外れる)。
 *
 * 値は変更と同時に `session.set*` を呼び DataStore に書き込まれる。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsSheet(
    session: TerminalSession,
    onDismiss: () -> Unit,
    onEditCustomTheme: () -> Unit = {},
    /** メンテナンス →「案内を表示」で選ばれた案内。呼び出し側が端末の上に出す。 */
    onShowGuide: (Guide) -> Unit = {}
) {
    val settings by session.settingsFlow.collectAsState()
    // このタブが実際に起動したエンジン (設定値ではなく実起動結果。信頼できるエンジン表示用)。
    val actualEngine by session.actualEngine.collectAsState()
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val permissionRefresh = rememberPermissionRefresh()
    val scope = rememberCoroutineScope()
    // distro 切替でダウンロードが要るとき、確認ダイアログの対象 spec を保持 (M8-6 T7)。
    var pendingDistroSwitch by remember { mutableStateOf<DistroSpec?>(null) }
    // Konsole × Alpine は成立しない組み合わせ (0.8.353)。どちら側から踏んだかで文面と
    // 出せる逃げ道が変わるので、踏んだ側を覚えておく ("distro" = Alpine を選ぼうとした /
    // "terminal" = Alpine のまま Konsole を選ぼうとした)。
    // 確認ダイアログがクリーンインストール (rootfs + DLキャッシュ削除) かどうか。
    var pendingCleanInstall by remember { mutableStateOf(false) }
    // 「クリーンインストール」チェック。ON のまま OS を選ぶとその OS を入れ直す (シート内ローカル)。
    var distroCleanArmed by remember { mutableStateOf(false) }
    // OS が 1 つも入っていないか (0.8.342)。true の間だけ上部に案内を固定する。
    // ⚠ **端末の状態が変わるたびに見直す**。ここから OS を入れると端末が起動するので、
    // それが「入れ終わった合図」になり、シートを開いたままでも案内が消える。
    val terminalUiState by session.uiState.collectAsState()
    var noOs by remember { mutableStateOf(false) }
    LaunchedEffect(terminalUiState.state, settings.distroId) { noOs = !session.hasAnyDistro() }
    // 上の案内から飛ぶ先 = Linux環境グループの先頭位置 (スクロール領域の先頭からの距離)。
    // スクロール中に測っても一定の値になるよう、そのときのスクロール量を足して持つ。
    var linuxGroupY by remember { mutableStateOf(0) }
    // IME 学習履歴の管理シート。非 null の間 [ImeHistorySheet] を表示する (キーボードパッチ)。
    var imeHistoryOpen by remember { mutableStateOf(false) }
    // 自分で足した顔文字・AA の一覧。true の間 [CustomKaomojiSheet] を表示する。
    var customKaomojiOpen by remember { mutableStateOf(false) }
    var usageOpen by remember { mutableStateOf(false) }
    // 語の一覧を開いているユーザー辞書の名前 (1.2.63)。非 null の間 [UserDictWordsSheet] を出す。
    var userDictWordsOpen by remember { mutableStateOf<String?>(null) }
    // カスタム配列エディタは別 Dialog ではなく、設定画面の同じ Surface 内で固定ページに切り替える。
    var keyLayoutEditingId by remember { mutableStateOf<String?>(null) }
    // 持ち出し / 引き継ぎ (0.8.239)。秘密を含めるときだけ合言葉を要る形にする。
    var backupExportOpen by remember { mutableStateOf(false) }
    var backupImportUri by remember { mutableStateOf<android.net.Uri?>(null) }
    // 常駐サーバーが動いている間は🔒トグルをロックする (ツールバーの keepAliveToolbarItem と同じ扱い)。
    // ボタンを隠している人はここが唯一の🔒操作口なので、出口の終了ダイアログもここに出す (0.8.211)。
    var serversRunning by remember { mutableStateOf(ServerDaemonManager.isRunning) }
    var residentDialogOpen by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) { serversRunning = ServerDaemonManager.isRunning; delay(1000) }
    }
    // 画面の向き。キーボード高さスライダーを縦/横で自動切替するために監視する
    // (configChanges 宣言済みの Activity でも確実に届くよう View の実寸で判定)。
    val rootView = LocalView.current
    var isLandscape by remember { mutableStateOf(rootView.width > rootView.height) }
    DisposableEffect(rootView) {
        val listener = android.view.View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val landscape = v.width > v.height
            if (landscape != isLandscape) isLandscape = landscape
        }
        rootView.addOnLayoutChangeListener(listener)
        isLandscape = rootView.width > rootView.height
        onDispose { rootView.removeOnLayoutChangeListener(listener) }
    }
    // OS データ削除: 再スキャン用カウンタ + 削除確認ダイアログ対象 distro id。
    var osDataRefresh by remember { mutableStateOf(0) }
    var pendingOsDelete by remember { mutableStateOf<String?>(null) }
    val deletingOs by DistroDeletion.deleting.collectAsState()
    var osDeleteError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(deletingOs) {
        if (deletingOs == null) { osDataRefresh++; noOs = !session.hasAnyDistro() }
    }
    // キャッシュ削除: 再集計用カウンタ + 削除確認ダイアログの表示フラグ。
    var cacheRefresh by remember { mutableStateOf(0) }
    var pendingCacheClear by remember { mutableStateOf(false) }
    // 設定の初期化 (デフォルトに戻す) 確認ダイアログの表示フラグ。
    var pendingReset by remember { mutableStateOf(false) }
    // 端末リセットの確認。タブが動作中かどうか・タブが何枚あるかに関係なく**常に**確認を挟む
    // (「リセットボタンとしての確認」なので、状態によって出たり出なかったりさせない)。
    var pendingTerminalReset by remember { mutableStateOf(false) }
    // タスクキル相当の完全停止。常駐サーバーの有無に関係なくメンテナンスから使える出口。
    var pendingTaskKill by remember { mutableStateOf(false) }
    // グループ (アコーディオン) の開閉状態を DataStore から読み込む (初回のみ実行)。
    SettingsGroupStore.ensureLoaded(context)
    // 掃除できる rootfs 内キャッシュ + アプリ一時をバックグラウンドで走査 (サイズ降順)。
    // null = 走査前 (…表示)。削除後は cacheRefresh をインクリメントして再走査する。
    val cacheItems by produceState<List<RootfsCacheCleaner.Item>?>(null, cacheRefresh) {
        value = withContext(Dispatchers.IO) {
            RootfsCacheCleaner.scan(java.io.File(context.filesDir, "distros"), context.cacheDir)
        }
    }
    val cacheTotal = cacheItems?.sumOf { it.bytes }
    // root セルフテスト実行中フラグ (連打防止 + ボタン表記切替)。
    var rootProbing by remember { mutableStateOf(false) }
    // root セルフテストを (再)実行する共通処理。成功で chroot を解放する。
    // 元の挙動では 7タップ解放の瞬間に 1 度だけ走り、su 許可を拒否すると二度と
    // chroot を選べなくなっていた。明示ボタンからも呼べるようにして、拒否後でも
    // 何度でも再試行できるようにする (explicit=true のときだけ失敗をトーストで通知)。
    val runRootProbe: (Boolean) -> Unit = run@{ explicit ->
        if (rootProbing) return@run
        rootProbing = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { ProotLauncher(context).probeRootChroot() }
            rootProbing = false
            when {
                result is RootProbe.Ok -> {
                    session.setRootChrootUnlocked(true)
                    Toast.makeText(
                        context,
                        context.getString(R.string.settings_root_unlock_ok),
                        Toast.LENGTH_LONG
                    ).show()
                }
                explicit -> {
                    // 失敗理由を切り分けて伝える。NoRoot = su 未許可/未検出 (許可ダイアログを許可)。
                    // ChrootBlocked = root は取れたが chroot 実行が SELinux/rootfs 等で失敗 (detail を表示)。
                    val msg = when (result) {
                        is RootProbe.ChrootBlocked ->
                            context.getString(R.string.settings_root_chroot_blocked, result.detail)
                        else ->
                            context.getString(R.string.settings_root_unlock_failed)
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    // 全画面の「別ページ」として表示する。背景はバー裏まで塗りつつ、中身はシステムバー
    // (上=ステータス / 下=ナビゲーション) の内側に収める。戻る矢印 / システムバックで前へ戻る。
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.systemBars),
        color = ZtsBgPrimary,
        contentColor = ZtsTextPrimary
    ) {
        val specialKeyLabel = stringResource(R.string.settings_special_key_bar)
        val editingSpecialKeys = keyLayoutEditingId == SPECIAL_KEY_LAYOUT_ID
        // 内蔵面はそのまま編集する (1.2.62)。編集してあればその配列、無ければ内蔵の配列から始める。
        // 「デフォルト」はいつも今の版の内蔵の配列 (アプリの更新で変わっても戻せば新しい形になる)。
        val editingBuiltin = keyLayoutEditingId in KeyboardFaceEntry.BUILTIN_IDS
        val editingLayout = remember(settings.keyboardLayoutsJson, settings.specialKeyLayoutJson, keyLayoutEditingId, specialKeyLabel) {
            if (editingSpecialKeys) specialKeyLayoutFromJson(settings.specialKeyLayoutJson, specialKeyLabel)
            else KeyLayoutJson.listFromJsonString(settings.keyboardLayoutsJson)
                .firstOrNull { it.id == keyLayoutEditingId }?.withBuiltinDefaults()
                ?: keyLayoutEditingId?.let(::builtinFaceTemplate)
        }
        if (editingLayout != null) {
            KeyLayoutEditorSheet(
                initial = editingLayout,
                requireEscapeHatch = !editingSpecialKeys,
                allowDelete = !editingSpecialKeys && !editingBuiltin,
                restoresBuiltin = editingBuiltin,
                onSave = { saved ->
                    if (editingSpecialKeys) {
                        session.setSpecialKeyLayoutJson(KeyLayoutJson.toPrettyJsonString(saved))
                    } else if (editingBuiltin) {
                        // 内蔵と同じに戻したなら編集を持たない (内蔵の面そのものに戻る)。
                        val latest = KeyLayoutJson.listFromJsonString(settings.keyboardLayoutsJson)
                        val next = if (saved.matchesDefaults()) latest.removeLayout(saved.id) else latest.upsertLayout(saved)
                        session.setKeyboardLayoutsJson(KeyLayoutJson.toJsonString(next))
                    } else {
                        val latest = KeyLayoutJson.listFromJsonString(settings.keyboardLayoutsJson)
                        session.setKeyboardLayoutsJson(KeyLayoutJson.toJsonString(latest.upsertLayout(saved)))
                    }
                    keyLayoutEditingId = null
                },
                onDelete = { deleted ->
                    deleteCustomKeyLayout(settings, session, context, deleted.id)
                    keyLayoutEditingId = null
                },
                onDismiss = { keyLayoutEditingId = null },
            )
            return@Surface
        }
        BackHandler(onBack = onDismiss)
        Column(modifier = Modifier.fillMaxSize()) {
        SettingsTopBar(onBack = onDismiss)
        // OS が 1 つも入っていない間は、上部に案内を固定する (0.8.342・利用者の判断)。
        // ⚠ **スクロール領域の外**に置くこと。中に入れると下へスクロールした時点で見えなくなり、
        // 「設定画面まで来たのにどの項目か分からない」という元の詰まりに戻る。
        // 押すと Linux環境 のセクションまで運ぶ (項目が多いので、開くだけでは辿り着けない)。
        if (noOs) {
            NoOsSettingsNotice(
                onGoToDistro = {
                    scope.launch {
                        // ⚠ Linux環境グループは既定で**閉じている** ([SettingsGroup.LINUX])。
                        // 開かずに運ぶと見出しだけ見えて中身が無く、詰まりが解けない。
                        SettingsGroupStore.setOpen(SettingsGroup.LINUX, true)
                        // 開いた分の高さがレイアウトに反映されるまで待つ。反映前に動かすと
                        // スクロール可能量が足りず途中で止まる。待てないときは諦めて動かす。
                        withTimeoutOrNull(300) {
                            snapshotFlow { scrollState.maxValue }.first { it >= linuxGroupY }
                        }
                        scrollState.animateScrollTo(linuxGroupY)
                    }
                }
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // 上部バーの下を縦スクロール可能に (項目が画面高を超えても一番下まで到達できる)
                .weight(1f)
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            SettingsGroupSection(SettingsGroup.DISPLAY) {
                // 言語スイッチ。アプリ内で「端末に合わせる/日本語/English」を切替える
                // (OS Locale ではなく独自管理)。1.2.64 からキーボードの群の最後ではなく表示の群の一番上 (アプリ全体の設定なので。利用者の判断)。
                // 変更時は Activity を recreate() する。
                // ⚠ 選択状態は **languageSetting** (保存値) で持つ。`language` は解決後の ja/en を
                //   返すので、そちらを使うと「端末に合わせる」を選んでも ja か en の側が点いて見える。
                Section(title = stringResource(R.string.settings_section_language)) {
                    val currentLang = remember { mutableStateOf(LocaleHelper.languageSetting(context)) }
                    // ⭐ 並びも名前も名簿 (AppLanguages) から作る。言語を増やしてもここは触らない。
                    // ⚠ 言語名は**その言語で**書く (AppLanguages.Entry.nativeName)。翻訳対象ではないので
                    //   strings.xml には置かない — 「日本語」を英語話者向けに訳しても誰も得をしない。
                    val systemLabel = stringResource(R.string.settings_language_system)
                    ChipRow(
                        options = LocaleHelper.SETTING_OPTIONS,
                        labels = buildMap {
                            put(LocaleHelper.LANG_SYSTEM, systemLabel)
                            AppLanguages.ALL.forEach { put(it.code, it.nativeName) }
                        },
                        selected = currentLang.value,
                        onSelect = { lang ->
                            if (lang != currentLang.value) {
                                LocaleHelper.setLanguage(context, lang)
                                currentLang.value = lang
                                // 反映には Activity の再生成が必要。
                                val activity = context as? android.app.Activity
                                activity?.recreate()
                            }
                        }
                    )
                    Text(
                        text = stringResource(R.string.settings_section_language_desc),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                // 表示の大きさ (1.2.135)。言語のすぐ下 (アプリ全体の設定なので。利用者の指定)。
                // 中が 1.2.134 までの見た目。端末の文字とキーボードは変えない ([UiScale])。
                // 言語と同じく、反映には Activity の再生成が要る。
                Section(title = stringResource(R.string.settings_section_ui_scale)) {
                    val currentScale = remember { mutableStateOf(UiScale.setting(context)) }
                    ChipRow(
                        options = UiScale.OPTIONS,
                        labels = mapOf(
                            UiScale.SMALL to stringResource(R.string.settings_ui_scale_small),
                            UiScale.MEDIUM to stringResource(R.string.settings_ui_scale_medium),
                            UiScale.LARGE to stringResource(R.string.settings_ui_scale_large),
                        ),
                        selected = currentScale.value,
                        onSelect = { scale ->
                            if (scale != currentScale.value) {
                                UiScale.set(context, scale)
                                currentScale.value = scale
                                (context as? android.app.Activity)?.recreate()
                            }
                        }
                    )
                    Text(
                        text = stringResource(R.string.settings_section_ui_scale_desc),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Section(title = stringResource(R.string.settings_section_theme)) {
                    val customTheme by CustomThemeStore.theme.collectAsState()
                    ThemeChipRow(
                        themes = AvailableThemes + listOfNotNull(customTheme),
                        selectedName = settings.themeName,
                        onSelect = { session.setThemeName(it) }
                    )
                    ActionButton(
                        label = if (customTheme == null) stringResource(R.string.settings_create_custom_theme)
                                else stringResource(R.string.settings_edit_custom_theme),
                        onClick = onEditCustomTheme
                    )
                    Text(
                        text = stringResource(R.string.settings_custom_theme_note),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Section(title = stringResource(R.string.settings_section_font_family)) {
                    // 取り込んだフォントは同梱の後ろに並ぶ (filesDir/fonts。UserFonts)。
                    val userFonts by UserFonts.options.collectAsState()
                    LaunchedEffect(Unit) { UserFonts.reload(context) }
                    FontChipRow(
                        options = TerminalFontOptions.ALL + userFonts,
                        selectedId = settings.fontId,
                        isAvailable = { TerminalFontOptions.isAvailable(context, it) },
                        onSelect = { session.setFontId(it) }
                    )
                    FontImportButton(onImported = { session.setFontId(it) })
                    Text(
                        text = stringResource(R.string.settings_font_import_desc),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    userFonts.forEach { f ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = f.userFile ?: f.displayName,
                                color = ZtsTextPrimary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f)
                            )
                            ActionButton(
                                label = stringResource(R.string.settings_user_dict_remove),
                                danger = true,
                                onClick = {
                                    scope.launch {
                                        // 使っているフォントを消したら、端末・キーボードを標準へ戻す
                                        // (消えた書体を覚えたままにしない)。
                                        if (settings.fontId == f.id) {
                                            session.setFontId(TerminalFontOptions.MONOSPACE.id)
                                        }
                                        if (settings.keyboardFontId == f.id) {
                                            session.setKeyboardFontId(TerminalFontOptions.MONOSPACE.id)
                                        }
                                        UserFonts.remove(context, f)
                                    }
                                }
                            )
                        }
                    }
                }

                SliderField(
                    title = stringResource(R.string.settings_section_font_size),
                    value = settings.fontSizeSp,
                    range = AppSettings.MIN_FONT_SIZE_SP..AppSettings.MAX_FONT_SIZE_SP,
                    steps = 28,  // 4..32 を 1sp 刻み = 29 値 = 28 steps
                    valueLabel = { "${it.toInt()} sp" },
                    onChange = { session.setFontSize(it) }
                )

                // ここから下は端末の振る舞いとタブ。見出しだけを付ける (1.2.64。並びは変えない)。
                Section(title = stringResource(R.string.settings_section_terminal_tabs)) {}

                ToggleField(
                    title = stringResource(R.string.settings_no_wrap_default),
                    description = stringResource(R.string.settings_no_wrap_default_desc),
                    checked = settings.noWrap,
                    onChange = { session.setNoWrapDefault(it) }
                )

                // 折り返しなしの桁数 (1.2.16)。タブの長押しメニューでもオンにできるので、
                // 標準がオフでも常に出す。
                SliderField(
                    title = stringResource(R.string.settings_no_wrap_cols),
                    value = settings.noWrapCols.toFloat(),
                    range = AppSettings.MIN_NO_WRAP_COLS.toFloat()..AppSettings.MAX_NO_WRAP_COLS.toFloat(),
                    // 100..500 を 50 刻み = 9 値 = 7 steps
                    steps = (AppSettings.MAX_NO_WRAP_COLS - AppSettings.MIN_NO_WRAP_COLS) / AppSettings.NO_WRAP_COLS_STEP - 1,
                    valueLabel = { context.getString(R.string.settings_no_wrap_cols_value, it.toInt()) },
                    onChange = { session.setNoWrapCols(it.toInt()) }
                )
                Text(stringResource(R.string.settings_no_wrap_cols_desc),
                    color = ZtsTextTertiary, fontSize = 11.sp, lineHeight = 16.sp)

                ToggleField(
                    title = stringResource(R.string.settings_copy_join_fitted),
                    description = stringResource(R.string.settings_copy_join_fitted_desc),
                    checked = settings.copyJoinFitted,
                    onChange = { session.setCopyJoinFitted(it) }
                )

                SliderField(
                    title = stringResource(R.string.settings_section_scrollback),
                    value = settings.scrollbackLines.toFloat(),
                    range = AppSettings.MIN_SCROLLBACK_LINES.toFloat()..AppSettings.MAX_SCROLLBACK_LINES.toFloat(),
                    steps = 49,  // 500..50000 を 1000 刻みで 50 値
                    valueLabel = { "${it.toInt()} 行" },
                    onChange = { session.setScrollbackLines(it.toInt()) }
                )

                // タブのグループに入れられるタブの数 (1.0.146)。選べる上限は画面の大きさで決まる
                // (キーボードを開いた状態で各枠に 4 行以上入る数・最大 8)。
                val groupLimit = com.zerotoship.z2term.workspace.groupDeviceLimit(settings)
                val groupSettings = remember { AppSettings(context.applicationContext) }
                if (groupLimit > AppSettings.MIN_GROUP_MAX_TABS) {
                    SliderField(
                        title = stringResource(R.string.settings_group_max_tabs),
                        value = settings.groupMaxTabs.coerceAtMost(groupLimit).toFloat(),
                        range = AppSettings.MIN_GROUP_MAX_TABS.toFloat()..groupLimit.toFloat(),
                        steps = groupLimit - AppSettings.MIN_GROUP_MAX_TABS - 1,
                        valueLabel = { "${it.toInt()}" },
                        onChange = { v -> scope.launch { groupSettings.setGroupMaxTabs(v.toInt()) } }
                    )
                } else {
                    Text(stringResource(R.string.settings_group_max_tabs) + ": ${AppSettings.MIN_GROUP_MAX_TABS}",
                        color = ZtsTextSecondary, fontSize = 12.sp)
                }
                Text(stringResource(R.string.settings_group_max_tabs_desc, groupLimit),
                    color = ZtsTextTertiary, fontSize = 11.sp, lineHeight = 16.sp)

                ToggleField(
                    title = stringResource(R.string.settings_ambiguous_width),
                    description = stringResource(R.string.settings_ambiguous_width_desc),
                    checked = settings.ambiguousAsWide,
                    onChange = { session.setAmbiguousAsWide(it) }
                )

                // 見ていないタブが呼んでいるのを通知で知らせる (1.0.41)。
                ToggleField(
                    title = stringResource(R.string.settings_attention_signal),
                    description = stringResource(R.string.settings_attention_signal_desc),
                    checked = settings.attentionSignal,
                    onChange = { session.setAttentionSignal(it) }
                )
                ToggleField(
                    title = stringResource(R.string.settings_attention_silence),
                    description = stringResource(R.string.settings_attention_silence_desc),
                    checked = settings.attentionSilence,
                    onChange = { session.setAttentionSilence(it) }
                )
                if (settings.attentionSilence) {
                    val secondsUnit = stringResource(R.string.settings_attention_silence_sec_unit)
                    SliderField(
                        title = stringResource(R.string.settings_attention_silence_sec),
                        value = settings.attentionSilenceSec.toFloat(),
                        range = AppSettings.MIN_ATTENTION_SILENCE_SEC.toFloat()..AppSettings.MAX_ATTENTION_SILENCE_SEC.toFloat(),
                        steps = (AppSettings.MAX_ATTENTION_SILENCE_SEC - AppSettings.MIN_ATTENTION_SILENCE_SEC) / 10 - 1,  // 10 秒刻み
                        valueLabel = { "${it.toInt()} $secondsUnit" },
                        onChange = { session.setAttentionSilenceSec((it / 10f).toInt() * 10) }
                    )
                }

                // ツールバー (端末上部バー) に出すボタンを選ぶ。使わないボタンを消せるので、
                // 機能追加でボタンが増えても各自の画面は増えない (要望)。
                // 並べ替えもここでできる (チップを長押し→左右ドラッグ・0.8.509)。端末画面で
                // ボタンを直接掴む今までの作法もそのまま残っている。
                Section(title = stringResource(R.string.settings_section_toolbar)) {
                    Text(
                        text = stringResource(R.string.settings_toolbar_desc),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    ToolbarVisibilityRow(
                        hidden = settings.toolbarHidden,
                        savedOrder = settings.toolbarOrder,
                        onToggle = { id ->
                            session.setToolbarHidden(ToolbarButtons.toggleHidden(settings.toolbarHidden, id))
                        },
                        onReorder = { session.setToolbarOrder(it) }
                    )
                    // 横画面ではツールバーとタブが縦 2 列のレールになる (0.8.432)。
                    // 左右どちら側に出すかを選べるようにする (0.8.433・要望)。
                    Text(
                        text = stringResource(R.string.settings_landscape_rail_desc),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    ChipRow(
                        options = listOf(
                            AppSettings.LANDSCAPE_RAIL_LEFT,
                            AppSettings.LANDSCAPE_RAIL_RIGHT
                        ),
                        labels = mapOf(
                            AppSettings.LANDSCAPE_RAIL_LEFT to stringResource(R.string.settings_landscape_rail_left),
                            AppSettings.LANDSCAPE_RAIL_RIGHT to stringResource(R.string.settings_landscape_rail_right)
                        ),
                        selected = settings.landscapeRailPosition,
                        onSelect = { session.setLandscapeRailPosition(it) }
                    )
                }
            }

            SettingsGroupSection(SettingsGroup.KEYBOARD) {
                // キーボードサイズ (高さ) は頻繁に調整するため表示設定の近く (上部) に置く。
                Section(title = stringResource(R.string.settings_section_keyboard_size)) {
                    // キーボードの高さは縦画面・横画面で別々に保持し、向きに合わせて自動で切り替わる。
                    SliderField(
                        title = stringResource(
                            if (isLandscape) R.string.settings_kb_height_landscape
                            else R.string.settings_kb_height_portrait
                        ),
                        value = if (isLandscape) settings.landscapeKeyboardHeightDp
                                else settings.portraitKeyboardHeightDp,
                        range = if (isLandscape)
                            AppSettings.MIN_LANDSCAPE_KB_HEIGHT_DP..AppSettings.MAX_LANDSCAPE_KB_HEIGHT_DP
                        else
                            AppSettings.MIN_PORTRAIT_KB_HEIGHT_DP..AppSettings.MAX_PORTRAIT_KB_HEIGHT_DP,
                        // 20dp 刻み (横 140..500dp / 縦 200..460dp)。
                        steps = if (isLandscape) 17 else 12,
                        valueLabel = { "%.0fdp".format(it) },
                        onChange = {
                            if (isLandscape) session.setLandscapeKeyboardHeightDp(it)
                            else session.setPortraitKeyboardHeightDp(it)
                        }
                    )
                    Text(
                        text = stringResource(R.string.settings_kb_height_desc),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    // 下配置キーボードの幅 (0.8.431)。縦画面と横画面下配置で別々に持つ。
                    // 左/右配置のときは実寸の幅 (下の settings_landscape_kb_width) が効くので出さない。
                    if (!isLandscape || settings.landscapeKeyboardPosition == AppSettings.LANDSCAPE_KB_BOTTOM) {
                        SliderField(
                            title = stringResource(R.string.settings_kb_width_bottom),
                            value = if (isLandscape) settings.landscapeBottomKeyboardWidthPercent
                                    else settings.portraitKeyboardWidthPercent,
                            range = AppSettings.MIN_KB_WIDTH_PERCENT..AppSettings.MAX_KB_WIDTH_PERCENT,
                            steps = 11,  // 40 → 100 を 5% 刻み (13 段)
                            valueLabel = { "%.0f%%".format(it) },
                            onChange = {
                                if (isLandscape) session.setLandscapeBottomKeyboardWidthPercent(it)
                                else session.setPortraitKeyboardWidthPercent(it)
                            }
                        )
                    }
                    // 全キーの字の大きさ (1.2.52)。表示の大きい端末で字が折り返すときに縮める。
                    SliderField(
                        title = stringResource(R.string.settings_key_label_scale),
                        value = settings.keyLabelScalePercent,
                        range = AppSettings.MIN_KEY_LABEL_SCALE_PERCENT..AppSettings.MAX_KEY_LABEL_SCALE_PERCENT,
                        steps = 19,  // 50 → 150 を 5% 刻み (21 段)
                        valueLabel = { "%.0f%%".format(it) },
                        onChange = { session.setKeyLabelScalePercent(it) }
                    )
                    // 配置 (左/下/右) とサイドキーボード幅は横画面でのみ意味があるので横画面の時だけ出す。
                    if (isLandscape) {
                        val posOptions = listOf(
                            AppSettings.LANDSCAPE_KB_LEFT,
                            AppSettings.LANDSCAPE_KB_BOTTOM,
                            AppSettings.LANDSCAPE_KB_RIGHT
                        )
                        ChipRow(
                            options = posOptions,
                            labels = mapOf(
                                AppSettings.LANDSCAPE_KB_LEFT to stringResource(R.string.settings_landscape_kb_left),
                                AppSettings.LANDSCAPE_KB_BOTTOM to stringResource(R.string.settings_landscape_kb_bottom),
                                AppSettings.LANDSCAPE_KB_RIGHT to stringResource(R.string.settings_landscape_kb_right)
                            ),
                            selected = settings.landscapeKeyboardPosition,
                            onSelect = { session.setLandscapeKeyboardPosition(it) }
                        )
                        Text(
                            text = stringResource(R.string.settings_landscape_keyboard_desc),
                            color = ZtsTextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        SliderField(
                            title = stringResource(R.string.settings_landscape_kb_width),
                            value = settings.landscapeKeyboardWidthDp,
                            range = AppSettings.MIN_LANDSCAPE_KB_WIDTH_DP..AppSettings.MAX_LANDSCAPE_KB_WIDTH_DP,
                            steps = 13,  // 280 → 700 を 30dp 刻み (15 段)
                            valueLabel = { "%.0fdp".format(it) },
                            onChange = { session.setLandscapeKeyboardWidthDp(it) }
                        )
                    }
                }

                KeyboardFontSection(
                    selectedId = settings.keyboardFontId,
                    onSelect = { session.setKeyboardFontId(it) }
                )

                // 自分で作るキー配列 (0.8.408・段階 2)。⚠ キーボードスタイル (高さ・字の
                // 大きさ) は**そのまま残す** — 配列は「並び・幅・割り当て」だけを持ち、
                // 大きさは今までどおり上の設定が全部の面にまとめて効く。
                KeyLayoutSection(
                    settings = settings,
                    session = session,
                    onEditLayout = { keyLayoutEditingId = it },
                )

                // 日本語入力の枠 (1.0.117): 学習履歴とユーザー辞書は日本語の入力でしか使わないのでまとめる。
                // ⚠ アプリの表示言語では隠さない。表示が英語でも日本語の面を ON にして日本語を打つ人がいる。
                // 日本語の入力が使えない間 (Z2ImeService と同じ [KeyboardFaceConfig.kanaInputAvailable]) は
                // たたんで出す。隠さないのは、面を OFF にしても登録済みの辞書や学習を見て消せるように。
                val kanaInputAvailable = remember(
                    settings.keyboardFaceOrder, settings.keyboardFaceEnabledIds, settings.keyboardLayoutsJson,
                    settings.keyboardNumberFace, settings.keyboardLayoutActiveId,
                ) {
                    val japanese = LocaleHelper.language(context) == LocaleHelper.LANG_JA
                    KeyboardFaceConfig.kanaInputAvailable(
                        enabledEntries = KeyboardFaceConfig.enabledEntriesFromJson(
                            orderValue = settings.keyboardFaceOrder,
                            enabledValue = settings.keyboardFaceEnabledIds,
                            layoutsJson = settings.keyboardLayoutsJson,
                            legacyNumberEnabled = settings.keyboardNumberFace,
                            legacyActiveLayoutId = settings.keyboardLayoutActiveId,
                            legacyKanaAvailable = japanese,
                        ),
                        appLanguageJapanese = japanese,
                    )
                }
                FoldableGroup(
                    title = stringResource(R.string.settings_section_japanese_input),
                    foldedNote = stringResource(R.string.settings_japanese_input_folded),
                    initiallyOpen = kanaInputAvailable,
                ) {
                    // 次の言葉の予測 (1.0.139)。既定 ON。端末でコマンドを打つときに邪魔なら切れるよう、枠の先頭に置く。
                    ToggleField(
                        title = stringResource(R.string.settings_ime_next_word),
                        description = stringResource(R.string.settings_ime_next_word_desc),
                        checked = settings.imePrediction,
                        onChange = { session.setImePrediction(it) }
                    )
                    // 後から入れる変換辞書 (Mozc・1.2.13)。APK に入れず、押した人だけが取りに行く。
                    // 日本語の面を使わない人にはこの枠ごとたたまれているので、目に入るのは使う人だけ。
                    MozcDictSection()
                    // IME 学習履歴 (キーボードパッチ): 件数表示 + 管理ボタン (シートを開く)
                    Section(title = stringResource(R.string.settings_section_ime_history)) {
                        val historyVersion by com.zerotoship.z2term.ui.terminal.keyboard.ImeHistoryStore.versionFlow.collectAsState()
                        // approximateCount は version 変化のたびに再評価される (collectAsState 経由)
                        val count = remember(historyVersion) {
                            com.zerotoship.z2term.ui.terminal.keyboard.ImeHistoryStore.approximateCount()
                        }
                        Text(
                            text = pluralStringResource(R.plurals.settings_ime_history_count, count, count),
                            color = ZtsTextSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        ActionButton(
                            label = stringResource(R.string.settings_ime_history_open),
                            onClick = { imeHistoryOpen = true }
                        )
                    }

                    // ユーザー辞書 (SKK 形式のテキストを取り込んで変換候補に混ぜる)。
                    // 学習履歴の隣に置く — どちらも「自分の語を IME に覚えさせる」設定なので。
                    Section(title = stringResource(R.string.settings_section_user_dict)) {
                        val dictFiles by UserDictStore.files.collectAsState()
                        val dictWords by UserDictStore.wordCount.collectAsState()
                        val newDictionaryTarget = "__new_dictionary__"
                        val newDictionaryLabel = stringResource(R.string.settings_user_dict_new_dictionary)
                        var dictionaryTarget by remember { mutableStateOf(newDictionaryTarget) }
                        var newDictionaryName by remember { mutableStateOf("") }
                        var registrationReading by remember { mutableStateOf("") }
                        var registrationWord by remember { mutableStateOf("") }
                        LaunchedEffect(dictFiles) {
                            if (dictionaryTarget != newDictionaryTarget && dictFiles.none { it.name == dictionaryTarget }) {
                                dictionaryTarget = newDictionaryTarget
                            }
                        }
                        Text(
                            text = stringResource(R.string.settings_user_dict_desc),
                            color = ZtsTextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = stringResource(
                                R.string.settings_user_dict_count, dictWords, dictFiles.size
                            ),
                            color = ZtsTextSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = stringResource(R.string.settings_user_dict_register_title),
                            color = ZtsTextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                        )
                        ChipRow(
                            options = listOf(newDictionaryTarget) + dictFiles.map { it.name },
                            labels = buildMap {
                                put(newDictionaryTarget, newDictionaryLabel)
                                dictFiles.forEach { put(it.name, it.name) }
                            },
                            selected = dictionaryTarget,
                            onSelect = { dictionaryTarget = it },
                        )
                        if (dictionaryTarget == newDictionaryTarget) {
                            key("user-dict-new-name") {
                                TextField(
                                    title = stringResource(R.string.settings_user_dict_new_name),
                                    placeholder = stringResource(R.string.settings_user_dict_new_name_placeholder),
                                    value = newDictionaryName,
                                    onChange = { newDictionaryName = it },
                                )
                            }
                        }
                        key("user-dict-reading") {
                            TextField(
                                title = stringResource(R.string.settings_user_dict_reading),
                                placeholder = stringResource(R.string.settings_user_dict_reading_placeholder),
                                value = registrationReading,
                                onChange = { registrationReading = it },
                            )
                        }
                        key("user-dict-word") {
                            TextField(
                                title = stringResource(R.string.settings_user_dict_word),
                                placeholder = stringResource(R.string.settings_user_dict_word_placeholder),
                                value = registrationWord,
                                onChange = { registrationWord = it },
                            )
                        }
                        ActionButton(
                            label = stringResource(R.string.settings_user_dict_register),
                            onClick = {
                                scope.launch {
                                    val creating = dictionaryTarget == newDictionaryTarget
                                    val result = UserDictStore.registerWord(
                                        context = context,
                                        dictionaryName = if (creating) newDictionaryName else dictionaryTarget,
                                        createNew = creating,
                                        reading = registrationReading,
                                        word = registrationWord,
                                    )
                                    val msg = when (result) {
                                        is UserDictStore.RegisterResult.Success -> {
                                            dictionaryTarget = result.name
                                            newDictionaryName = ""
                                            registrationReading = ""
                                            registrationWord = ""
                                            context.getString(R.string.settings_user_dict_registered, result.name)
                                        }
                                        UserDictStore.RegisterResult.InvalidReading ->
                                            context.getString(R.string.settings_user_dict_invalid_reading)
                                        UserDictStore.RegisterResult.InvalidWord ->
                                            context.getString(R.string.settings_user_dict_invalid_word)
                                        UserDictStore.RegisterResult.DictionaryMissing ->
                                            context.getString(R.string.settings_user_dict_dictionary_missing)
                                        UserDictStore.RegisterResult.TooLarge ->
                                            context.getString(R.string.settings_user_dict_too_large)
                                        is UserDictStore.RegisterResult.Failed ->
                                            context.getString(R.string.settings_user_dict_failed, result.message)
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                }
                            },
                        )
                        val dictPicker = rememberLauncherForActivityResult(
                            ActivityResultContracts.OpenDocument()
                        ) { uri ->
                            if (uri != null) scope.launch {
                                // 取り込みの結果は Toast で返す。⚠ 形式違い/大きすぎは黙って
                                // 無視せず必ず伝える (入ったつもりで変換が変わらないと原因を追えない)。
                                val msg = when (val r = UserDictStore.import(context, uri)) {
                                    is UserDictStore.ImportResult.Success ->
                                        context.getString(R.string.settings_user_dict_added, r.name, r.words)
                                    UserDictStore.ImportResult.TooLarge ->
                                        context.getString(R.string.settings_user_dict_too_large)
                                    UserDictStore.ImportResult.NoEntries ->
                                        context.getString(R.string.settings_user_dict_no_entries)
                                    is UserDictStore.ImportResult.Failed ->
                                        context.getString(R.string.settings_user_dict_failed, r.message)
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            }
                        }
                        ActionButton(
                            label = stringResource(R.string.settings_user_dict_add),
                            // ⚠ MIME は絞らない。テキストなのに provider が octet-stream を返すことが
                            // あり、text/* だけだと選べないファイルが出る。
                            onClick = { runCatching { dictPicker.launch(arrayOf("*/*")) } }
                        )
                        dictFiles.forEach { f ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_user_dict_file, f.name, f.words),
                                    color = ZtsTextPrimary,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.weight(1f)
                                )
                                // 1 語ずつ直す・消す (1.2.63)。辞書ごと消さなくてよい。
                                ActionButton(
                                    label = stringResource(R.string.settings_user_dict_words),
                                    onClick = { userDictWordsOpen = f.name }
                                )
                                Spacer(Modifier.width(6.dp))
                                ActionButton(
                                    label = stringResource(R.string.settings_user_dict_remove),
                                    danger = true,
                                    onClick = { scope.launch { UserDictStore.remove(context, f.name) } }
                                )
                            }
                        }
                    }
                }

                // 自分で足す顔文字・AA。パッドの「✎」タブに並ぶ。ユーザー辞書の次に置く —
                // どちらも「自分のものをキーボードへ足す」設定なので。
                Section(title = stringResource(R.string.settings_section_kaomoji_custom)) {
                    val customKaomoji by CustomKaomojiStore.items.collectAsState()
                    LaunchedEffect(Unit) { CustomKaomojiStore.ensureLoaded(context) }
                    var kaomojiDraft by remember { mutableStateOf("") }
                    Text(
                        text = stringResource(R.string.settings_kaomoji_custom_desc),
                        color = ZtsTextSecondary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    key("kaomoji-custom-text") {
                        TextField(
                            title = stringResource(R.string.settings_kaomoji_custom_text),
                            placeholder = stringResource(R.string.settings_kaomoji_custom_placeholder),
                            value = kaomojiDraft,
                            onChange = { kaomojiDraft = it },
                        )
                    }
                    ActionButton(
                        label = stringResource(R.string.settings_kaomoji_custom_add),
                        onClick = {
                            scope.launch {
                                val msg = when (CustomKaomojiStore.add(context, kaomojiDraft)) {
                                    CustomKaomojiStore.AddResult.Added -> {
                                        kaomojiDraft = ""
                                        R.string.settings_kaomoji_custom_added
                                    }
                                    CustomKaomojiStore.AddResult.Empty -> R.string.settings_kaomoji_custom_empty
                                    CustomKaomojiStore.AddResult.Duplicate -> R.string.settings_kaomoji_custom_duplicate
                                    CustomKaomojiStore.AddResult.TooLarge -> R.string.settings_kaomoji_custom_too_large
                                    CustomKaomojiStore.AddResult.Full -> R.string.settings_kaomoji_custom_full
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                    // ⚠ 足したものはここに並べない。数が増えると設定の他の項目が下へ押し出される
                    // ので、件数だけ出して一覧 ([CustomKaomojiSheet]) で見る・消す。
                    Text(
                        text = stringResource(
                            R.string.settings_kaomoji_custom_count,
                            customKaomoji.size,
                            CustomKaomojiStore.MAX_ENTRIES,
                        ),
                        color = ZtsTextSecondary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    ActionButton(
                        label = stringResource(R.string.settings_kaomoji_custom_open),
                        onClick = { customKaomojiOpen = true }
                    )
                }

            }

            // 電池と通信 (1.2.64・利用者の要望)。アプリ全体に効くのに機能の画面に散っていたものを集めた:
            // 省電力モードと通信量の上限 (📜 › サーバー から)、🔒 🔅 (ツールバーの節でボタンを隠したときだけ
            // 出ていた)、プロセス保護 (権限の群から)。保存の値は変えていない。
            SettingsGroupSection(SettingsGroup.POWER) {
                ActionButton(label = stringResource(R.string.usage_open), onClick = { usageOpen = true })
                ToggleField(
                    title = stringResource(R.string.settings_low_power),
                    description = stringResource(R.string.settings_low_power_desc),
                    checked = settings.serversLowPower,
                    onChange = {
                        session.setServersLowPower(it)
                        if (settings.keepAliveService) com.zerotoship.z2term.service.TerminalService.start(context)
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
                ToggleField(
                    title = stringResource(R.string.settings_ssh_responsive),
                    description = stringResource(R.string.settings_ssh_responsive_desc),
                    checked = settings.sshResponsive,
                    onChange = { session.setSshResponsive(it) }
                )
                // ツールバーの🔒と同じく、常駐サーバー稼働中はトグル不可にして終了の出口を出す
                // (0.8.211)。素通しにすると「常駐に閉じ込められてセッションを終了できない」状態になる。
                ToggleField(
                    title = stringResource(R.string.tb_keep_alive),
                    description = stringResource(R.string.settings_keep_alive_desc),
                    // ロック中は**必ず ON 表示**にする。常駐サーバーが動いている間はプロセスが
                    // 生き続けるので、設定値が OFF でも実際には常駐している (実機フィードバック 2026-07-25)。
                    checked = settings.keepAliveService || serversRunning,
                    onChange = { session.setKeepAliveService(it) },
                    locked = serversRunning,
                    onLockedTap = { residentDialogOpen = true }
                )
                ToggleField(
                    title = stringResource(R.string.tb_screen_on),
                    description = stringResource(R.string.settings_screen_on_desc),
                    checked = settings.keepScreenOn,
                    onChange = { session.setKeepScreenOn(it) }
                )
                NetLimitSection(settings = settings, session = session)
                Section(stringResource(R.string.settings_section_process_guard)) {
                    Text(stringResource(R.string.settings_phantom_title), color = ZtsTextPrimary, fontSize = 12.sp)
                    Text(stringResource(R.string.settings_phantom_desc), color = ZtsTextSecondary, fontSize = 10.sp)
                    CopyableCommand(label = stringResource(R.string.settings_cmd_copy_label), command = BatteryGuard.PHANTOM_DISABLE_ADB)
                }

            }

            SettingsGroupSection(
                SettingsGroup.LINUX,
                // OS 未導入の案内 ([NoOsSettingsNotice]) から飛ぶ先。スクロール量を足して
                // 「先頭からの距離」にする (verticalScroll は子の位置をスクロール分ずらすため)。
                modifier = Modifier.onGloballyPositioned {
                    linuxGroupY = it.positionInParent().y.toInt() + scrollState.value
                }
            ) {
                // バックグラウンド常駐トグルはツールバーの 🔒 ロックアイコンへ移動した (要望)。
                // 設定からは出さない (ツールバーで ON/OFF する)。

                Section(title = stringResource(R.string.settings_section_distro)) {
                    ChipRow(
                        options = DistroSpec.ALL.map { it.id },
                        labels = DistroSpec.ALL.associate {
                            it.id to (it.displayName + (it.approxDownload?.let { s -> " ⬇$s" } ?: ""))
                        },
                        selected = settings.distroId,
                        onSelect = { id ->
                            val spec = DistroSpec.byId(id)
                            if (distroCleanArmed && spec != null) {
                                // クリーンインストール: rootfs + DL キャッシュを消して入れ直す。
                                // 必ず再 DL が走るので、確認 ON なら先にダイアログを出す。
                                if (settings.confirmBeforeDownload) {
                                    pendingDistroSwitch = spec
                                    pendingCleanInstall = true
                                } else {
                                    distroCleanArmed = false
                                    session.openDistro(id, clean = true)
                                    onDismiss()
                                }
                            } else {
                                val extracted = java.io.File(
                                    context.filesDir, "distros/$id/bin"
                                ).exists()
                                // 未展開なら初回切替でネットから DL が走る。
                                val needsDownload = spec != null && !extracted
                                // ⚠ **既に選ばれている OS でも、入っていなければ押せる** (0.8.314)。
                                // 初回は既定 (Alpine) が選択済みなのに未導入という状態から
                                // 始まるので、`id != 選択中` で弾くと**その OS だけ入れられなかった**
                                // (自動ダウンロードの催促をやめた分、ここが唯一の入口になる)。
                                val alreadyUsable = id == settings.distroId && extracted
                                if (alreadyUsable) {
                                    // 選択中でそのまま使える: 何もしない。
                                } else if (needsDownload && settings.confirmBeforeDownload) {
                                    pendingDistroSwitch = spec   // 確認ダイアログを出す
                                    pendingCleanInstall = false
                                } else {
                                    // 選んだ OS を保存して新しいタブで開く (作業中のタブは残す)。
                                    // 展開済みなら DL は走らない。
                                    session.openDistro(id)
                                    onDismiss()
                                }
                            }
                        }
                    )
                    ToggleField(
                        title = stringResource(R.string.settings_clean_install),
                        description = stringResource(R.string.settings_clean_install_desc),
                        checked = distroCleanArmed,
                        onChange = { distroCleanArmed = it }
                    )
                    Text(
                        text = stringResource(R.string.settings_distro_note),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                // 実行エンジン (1.1.6): 7 回タップを待たずにいつも出す。既定は z2k (1.2.0。1.1.6〜1.1.134 は z2root)、
                // z2root は選べる前からのエンジン。並びも既定を先に。
                // chroot だけは開発者向けの 7 回タップで root を確かめたときに足す (下の DEVELOPER)。
                Section(title = stringResource(R.string.settings_section_engine)) {
                    // x86_64 版には z2root が入っていないので出さない
                    val hasZ2root = remember { java.io.File(context.applicationInfo.nativeLibraryDir, "libz2root.so").exists() }
                    val engineOptions = buildList {
                        add(AppSettings.ENGINE_Z2K)
                        if (hasZ2root) add(AppSettings.ENGINE_Z2ROOT)
                        if (settings.engineSelectorUnlocked && settings.rootChrootUnlocked) add(AppSettings.ENGINE_CHROOT)
                    }
                    ChipRow(
                        options = engineOptions,
                        selected = settings.executionEngine,
                        labels = mapOf(
                            AppSettings.ENGINE_Z2ROOT to stringResource(R.string.settings_engine_z2root),
                            AppSettings.ENGINE_Z2K to stringResource(R.string.settings_engine_z2k),
                            AppSettings.ENGINE_CHROOT to stringResource(R.string.settings_engine_chroot),
                        ),
                        onSelect = { session.setExecutionEngine(it) }
                    )
                    Text(
                        text = stringResource(R.string.settings_engine_desc),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    // 実際に動いているエンジン (チップは「次に起動する選択値」、これはこのタブが本当に起動したもの。
                    // z2k が起動できず z2root へ退避したときもここに出る)
                    val actualEngineLabel = when (actualEngine) {
                        AppSettings.ENGINE_Z2ROOT -> stringResource(R.string.settings_engine_z2root)
                        AppSettings.ENGINE_Z2K -> stringResource(R.string.settings_engine_z2k)
                        AppSettings.ENGINE_CHROOT -> stringResource(R.string.settings_engine_chroot)
                        AppSettings.ENGINE_ANDROID_SH -> stringResource(R.string.settings_engine_android_sh)
                        else -> stringResource(R.string.settings_engine_current_starting)
                    }
                    InfoRow(
                        label = stringResource(R.string.settings_engine_current),
                        value = actualEngineLabel
                    )
                    // 7 回タップのあとで、まだ chroot が使えない (root の確かめが通っていない) ときだけ、再試行のボタンを
                    // 選択肢のすぐ下に出す (1.1.10。開発者向けのまとまりにあると、chroot が並ばない理由と直し方が離れていた)。
                    // su の許可を一度拒否しても、ここから何度でも root の確かめをやり直せる
                    if (settings.engineSelectorUnlocked && !settings.rootChrootUnlocked) {
                        Text(
                            text = stringResource(R.string.settings_root_retry_hint),
                            color = ZtsTextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        ActionButton(
                            label = if (rootProbing)
                                stringResource(R.string.settings_root_retry_probing)
                            else
                                stringResource(R.string.settings_root_retry_button),
                            onClick = { runRootProbe(true) }
                        )
                    }
                }

                // OS データ削除 (ストレージ解放)。rootfs を持つ OS を列挙し、不要なものを削除できる。
                // 選択中も確認後に削除できる。稼働中の対象 OS は削除処理側で停止する。
                //
                // OS 一覧はディレクトリ列挙だけで即座に確定させ (行数=セクション高さを最初から固定)、
                // 重い使用量計算 (rootfs 全走査) だけを後から非同期で埋める。こうしないと、
                // スクロール中に数秒後の集計完了で行数が増え、表示位置が勝手にずれてしまう。
                val installedOs = remember(osDataRefresh) { listInstalledOs(context) }

                val osSizes by produceState(emptyMap<String, Long>(), osDataRefresh, installedOs) {
                    value = withContext(Dispatchers.IO) { computeOsSizes(installedOs, context) }
                }

                Section(title = stringResource(R.string.settings_section_delete_os)) {
                    Text(
                        text = stringResource(R.string.settings_delete_os_desc),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    if (deletingOs != null) {
                        Text(stringResource(R.string.settings_delete_os_progress), color = ZtsTextSecondary, fontSize = 12.sp)
                    }
                    osDeleteError?.let { Text(it, color = ZtsError, fontSize = 12.sp) }
                    if (installedOs.isEmpty()) {
                        Text(
                            text = stringResource(R.string.settings_delete_os_empty),
                            color = ZtsTextSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    } else {
                        installedOs.forEach { os ->
                            OsDataRow(
                                name = os.displayName,
                                // 集計前は "…"。文字数は変わっても 1 行高は不変なので位置ずれは起きない。
                                sizeLabel = osSizes[os.id]?.let { formatStorageSize(it) } ?: "…",
                                isActive = os.id == settings.distroId,
                                enabled = deletingOs == null,
                                onDelete = { pendingOsDelete = os.id }
                            )
                        }
                    }
                }

                SshAccessHelper(session = session)

                // 外部 SD カードを proot 内へ認識させる ON/OFF + 検出されたパスの表示。
                // ON のときだけ ExternalStorageDetector を呼ぶ (OFF 時はゼロコスト)。
                // マウントの実反映は次のセッション再起動時 (proot 起動引数として渡すため)。
                Section(title = stringResource(R.string.settings_section_external_storage)) {
                    ToggleField(
                        title = stringResource(R.string.settings_external_storage_toggle),
                        description = stringResource(R.string.settings_external_storage_toggle_desc),
                        checked = settings.externalStorageEnabled,
                        onChange = { session.setExternalStorageEnabled(it) }
                    )
                    if (settings.externalStorageEnabled) {
                        val volumes = remember(settings.externalStorageEnabled) {
                            com.zerotoship.z2term.storage.ExternalStorageDetector.detect(context)
                        }
                        if (volumes.isEmpty()) {
                            Text(
                                text = stringResource(R.string.settings_external_storage_none),
                                color = ZtsTextSecondary,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.settings_external_storage_detected),
                                color = ZtsTextSecondary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            volumes.forEach { vol ->
                                Text(
                                    text = vol,
                                    color = ZtsTextPrimary,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.settings_external_storage_disabled),
                            color = ZtsTextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                ToggleField(
                    title = stringResource(R.string.settings_confirm_download),
                    description = stringResource(R.string.settings_confirm_download_desc),
                    checked = settings.confirmBeforeDownload,
                    onChange = { session.setConfirmBeforeDownload(it) }
                )

                TextField(
                    title = stringResource(R.string.settings_init_command),
                    placeholder = stringResource(R.string.settings_init_command_placeholder),
                    value = settings.initCommand,
                    onChange = { session.setInitCommand(it) }
                )
            }

            // GUI (1.1.118)。Linux 環境から独立させ、タッチ操作もここに直接並べる。
            SettingsGroupSection(SettingsGroup.GUI) {
                ToggleField(
                    title = stringResource(R.string.settings_gui_direct),
                    description = stringResource(R.string.settings_gui_direct_desc),
                    checked = settings.guiDirect,
                    onChange = { session.setGuiDirect(it) }
                )
                if (settings.guiDirect) {
                    Section(title = stringResource(R.string.settings_gui_size)) {
                        // 数値で決めた大きさは、一覧の後ろに足して選ばれていることを見せる。
                        val sizes = (GuiSize.OPTIONS + settings.guiSize).distinct()
                        ChipRow(
                            options = sizes,
                            labels = sizes.associateWith {
                                if (it == GuiSize.FIT) stringResource(R.string.settings_gui_size_fit) else it.replace("x", "×")
                            },
                            selected = settings.guiSize,
                            onSelect = { session.setGuiSize(it) }
                        )
                        GuiCustomSizeFields(settings.guiSize) { session.setGuiSize(it) }
                        Text(
                            text = stringResource(R.string.settings_gui_size_desc),
                            color = ZtsTextSecondary,
                            fontSize = 11.sp
                        )
                    }
                }
                // 大きさのすぐ下にいつも出す。大きさを決めたときは、倍率をかけた実際の大きさも見せる (1.2.220)。
                val fixedSize = settings.guiDirect && settings.guiSize != GuiSize.FIT
                SliderField(
                    title = stringResource(R.string.settings_gui_magnification),
                    value = if (fixedSize) settings.guiSizeMagnification else settings.guiMagnification,
                    range = AppSettings.MIN_GUI_MAGNIFICATION..AppSettings.MAX_GUI_MAGNIFICATION,
                    steps = 4,  // 0.5 / 1.0 / 1.5 / 2.0 / 2.5 / 3.0 の 6 段階 (内部 4 ステップ)
                    valueLabel = {
                        if (fixedSize) {
                            val (w, h) = GuiSize.scaled(settings.guiSize, it)
                            "%.1f× (%d×%d)".format(it, w, h)
                        } else {
                            "%.1f×".format(it)
                        }
                    },
                    onChange = { if (fixedSize) session.setGuiSizeMagnification(it) else session.setGuiMagnification(it) }
                )
                ToggleField(
                    title = stringResource(R.string.settings_gui_audio),
                    description = stringResource(R.string.settings_gui_audio_desc),
                    checked = settings.guiAudioEnabled,
                    onChange = { session.setGuiAudioEnabled(it) }
                )
                // ジェスチャーごとの動き・時間・速さ (1.1.116 で別画面に作ったものを 1.1.118 でここへ)。
                GuiTouchSettings(settings = settings, session = session)
            }

            SettingsGroupSection(SettingsGroup.PERMISSIONS) {
                var notificationSettings by rememberSaveable { mutableStateOf(false) }
                PermissionSettingsTabs(notificationSettings, onSelect = { notificationSettings = it })
                if (!notificationSettings) {
                    PermissionsSection(
                        rootAvailable = settings.engineSelectorUnlocked,
                        rootUnlocked = settings.rootChrootUnlocked,
                        rootProbing = rootProbing,
                        onRootProbe = { runRootProbe(true) }
                    )

                    // アプリロック (0.8.421)。1.1.118 で独立した見出しからここへ (利用者の判断。
                    // GUI を独立させた分、見出しを増やさない。誰が何をできるかの設定を 1 か所に)。
                    // 本人確認の手段が端末に無ければ、ON にさせない。⛔ ON にできてしまうと
                    // 「二度と開けないアプリ」を作ることになる。判定は OS の状態なので
                    // remember しない (設定画面で PIN を掛けて戻ってきたら効いてほしい)。
                    val lockAvailable = AppLock.isAvailable(context)
                    Section(title = stringResource(R.string.settings_section_app_lock)) {
                        if (!lockAvailable) {
                            Text(
                                text = stringResource(R.string.settings_app_lock_unavailable),
                                color = ZtsWarning,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        ToggleField(
                            title = stringResource(R.string.settings_app_lock_toggle),
                            description = stringResource(R.string.settings_app_lock_toggle_desc),
                            checked = settings.appLockEnabled && lockAvailable,
                            onChange = { session.setAppLockEnabled(it) },
                            locked = !lockAvailable
                        )
                        // 猶予は ON のときだけ出す (OFF のまま並べても意味を持たない)。
                        if (settings.appLockEnabled && lockAvailable) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.settings_app_lock_grace),
                                color = ZtsTextPrimary,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = stringResource(R.string.settings_app_lock_grace_desc),
                                color = ZtsTextSecondary,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            ChipRow(
                                options = AppSettings.APP_LOCK_GRACE_CHOICES.map { it.toString() },
                                selected = settings.appLockGraceSec.toString(),
                                labels = AppSettings.APP_LOCK_GRACE_CHOICES.associate { sec ->
                                    sec.toString() to stringResource(appLockGraceLabel(sec))
                                },
                                onSelect = { v -> v.toIntOrNull()?.let { session.setAppLockGraceSec(it) } }
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        // ⚠ 何を守れないかを画面に書く。ここを書かないと「ロックしたのだから
                        //    裏の作業も止まる/守られる」と読まれる。
                        Text(
                            text = stringResource(R.string.settings_app_lock_note),
                            color = ZtsTextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                } else {
                    NotificationPermissionHints(
                        notifications = settings.notificationCaptureEnabled,
                        sms = settings.smsCaptureEnabled,
                        admin = settings.unlockWatchEnabled,
                        onOpen = { notificationSettings = false }
                    )
                    // 通知検知 (汎用入口): OS の「通知アクセス」許可 + 設定 ON のとき、届いた通知を
                    // ~/.z2term/notifications.jsonl へ生ログ追記する。加工・配信はユーザーがターミナル側で自由に。
                    Section(title = stringResource(R.string.settings_section_notif)) {
                        ToggleField(
                            title = stringResource(R.string.settings_notif_capture),
                            description = stringResource(R.string.settings_notif_capture_desc),
                            checked = settings.notificationCaptureEnabled,
                            onChange = { session.setNotificationCaptureEnabled(it) }
                        )
                        // ログ保存の ON/OFF (検知とは独立)。OFF なら検知だけ行いファイルには書かない。
                        ToggleField(
                            title = stringResource(R.string.settings_notif_log),
                            description = stringResource(R.string.settings_notif_log_desc),
                            checked = settings.notificationLogEnabled,
                            onChange = { session.setNotificationLogEnabled(it) }
                        )

                        // 出力フォーマット: プリセットで埋めてから自由に編集できるテンプレート。
                        val fmtPresets = remember {
                            listOf(
                                "jsonl" to "",
                                "readable" to "[{time}] {app}\\n{title}\\n{text}\\n",
                                "line" to "{time} [{app}] {title1}: {text1}",
                                "tsv" to "{time}\\t{app}\\t{title1}\\t{text1}",
                            )
                        }
                        val fmtSelected = fmtPresets.firstOrNull { it.second == settings.notificationLogFormat }?.first ?: ""
                        ChipRow(
                            options = fmtPresets.map { it.first },
                            selected = fmtSelected,
                            labels = mapOf(
                                "jsonl" to "JSONL",
                                "readable" to stringResource(R.string.settings_notif_fmt_readable),
                                "line" to stringResource(R.string.settings_notif_fmt_line),
                                "tsv" to "TSV",
                            ),
                            onSelect = { id ->
                                session.setNotificationLogFormat(fmtPresets.first { it.first == id }.second)
                            }
                        )
                        TextField(
                            title = stringResource(R.string.settings_notif_fmt_title),
                            placeholder = "{time} [{app}] {title1}: {text1}",
                            value = settings.notificationLogFormat,
                            onChange = { session.setNotificationLogFormat(it) }
                        )
                        ToggleField(
                            title = stringResource(R.string.settings_log_prepend),
                            description = stringResource(R.string.settings_log_prepend_desc),
                            checked = settings.notificationLogPrepend,
                            onChange = { session.setNotificationLogPrepend(it) }
                        )
                        LogKeepDaysField(settings.notificationLogKeepDays) { session.setNotificationLogKeepDays(it) }
                        LogSizeWarning(
                            bytes = remember(permissionRefresh, settings.notificationLogPrepend) {
                                NotificationLogService.logFile(context).length()
                            },
                            prepend = settings.notificationLogPrepend,
                            path = "~/" + NotificationLogService.LOG_REL
                        )
                        Text(
                            text = stringResource(R.string.settings_notif_fmt_help),
                            color = ZtsTextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )

                        Text(
                            text = stringResource(R.string.settings_notif_logpath),
                            color = ZtsTextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        CopyableCommand(
                            label = stringResource(R.string.settings_cmd_read_label),
                            command = readLogCommand(
                                "~/" + NotificationLogService.LOG_REL,
                                settings.notificationLogPrepend
                            )
                        )
                    }

                    // SMS 受信検知 (汎用入口): RECEIVE_SMS 許可 + 設定 ON のとき、着信 SMS を ~/.z2term/sms.jsonl へ追記。
                    // 通知と違い機微通知の伏せ字 (Android 15+) やロック状態の影響を受けないので OTP を確実に取れる。
                    Section(title = stringResource(R.string.settings_section_sms)) {
                        ToggleField(
                            title = stringResource(R.string.settings_sms_capture),
                            description = stringResource(R.string.settings_sms_capture_desc),
                            checked = settings.smsCaptureEnabled,
                            onChange = { session.setSmsCaptureEnabled(it) }
                        )

                        // 出力フォーマット: プリセットで埋めてから自由に編集できるテンプレート。
                        val smsPresets = remember {
                            listOf(
                                "jsonl" to "",
                                "readable" to "[{time}] {from}\\n{body}\\n",
                                "line" to "{time} [{from}] {body1}",
                                "tsv" to "{time}\\t{from}\\t{body1}",
                            )
                        }
                        val smsSelected = smsPresets.firstOrNull { it.second == settings.smsLogFormat }?.first ?: ""
                        ChipRow(
                            options = smsPresets.map { it.first },
                            selected = smsSelected,
                            labels = mapOf(
                                "jsonl" to "JSONL",
                                "readable" to stringResource(R.string.settings_notif_fmt_readable),
                                "line" to stringResource(R.string.settings_notif_fmt_line),
                                "tsv" to "TSV",
                            ),
                            onSelect = { id ->
                                session.setSmsLogFormat(smsPresets.first { it.first == id }.second)
                            }
                        )
                        TextField(
                            title = stringResource(R.string.settings_sms_fmt_title),
                            placeholder = "{time} [{from}] {body1}",
                            value = settings.smsLogFormat,
                            onChange = { session.setSmsLogFormat(it) }
                        )
                        ToggleField(
                            title = stringResource(R.string.settings_log_prepend),
                            description = stringResource(R.string.settings_log_prepend_desc),
                            checked = settings.smsLogPrepend,
                            onChange = { session.setSmsLogPrepend(it) }
                        )
                        LogKeepDaysField(settings.smsLogKeepDays) { session.setSmsLogKeepDays(it) }
                        LogSizeWarning(
                            bytes = remember(permissionRefresh, settings.smsLogPrepend) {
                                SmsLogReceiver.logFile(context).length()
                            },
                            prepend = settings.smsLogPrepend,
                            path = "~/" + SmsLogReceiver.LOG_REL
                        )
                        Text(
                            text = stringResource(R.string.settings_sms_help),
                            color = ZtsTextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        CopyableCommand(
                            label = stringResource(R.string.settings_cmd_read_label),
                            command = readLogCommand("~/" + SmsLogReceiver.LOG_REL, settings.smsLogPrepend)
                        )
                    }

                    // システムイベント検知 (汎用入口): 設定 ON のとき FG サービスが常駐し、画面 ON/OFF・ロック解除・
                    // 充電・電池・Wi‑Fi のイベントを ~/.z2term/events.jsonl へ追記する。加工はユーザーがターミナル側で。
                    Section(title = stringResource(R.string.settings_section_events)) {
                        ToggleField(
                            title = stringResource(R.string.settings_events_capture),
                            description = stringResource(R.string.settings_events_capture_desc),
                            checked = settings.systemEventCaptureEnabled,
                            onChange = { enabled ->
                                session.setSystemEventCaptureEnabled(enabled)
                                SystemEventService.sync(context, enabled)
                            }
                        )

                        // 出力フォーマット: プリセットで埋めてから自由に編集できるテンプレート。
                        val evtPresets = remember {
                            listOf(
                                "jsonl" to "",
                                "line" to "{time} {event} {level}{ssid}",
                                "tsv" to "{time}\\t{event}\\t{level}\\t{ssid}",
                            )
                        }
                        val evtSelected = evtPresets.firstOrNull { it.second == settings.systemEventLogFormat }?.first ?: ""
                        ChipRow(
                            options = evtPresets.map { it.first },
                            selected = evtSelected,
                            labels = mapOf(
                                "jsonl" to "JSONL",
                                "line" to stringResource(R.string.settings_notif_fmt_line),
                                "tsv" to "TSV",
                            ),
                            onSelect = { id ->
                                session.setSystemEventLogFormat(evtPresets.first { it.first == id }.second)
                            }
                        )
                        TextField(
                            title = stringResource(R.string.settings_notif_fmt_title),
                            placeholder = "{time} {event} {level}{ssid}",
                            value = settings.systemEventLogFormat,
                            onChange = { session.setSystemEventLogFormat(it) }
                        )
                        ToggleField(
                            title = stringResource(R.string.settings_log_prepend),
                            description = stringResource(R.string.settings_log_prepend_desc),
                            checked = settings.systemEventLogPrepend,
                            onChange = { session.setSystemEventLogPrepend(it) }
                        )
                        LogSizeWarning(
                            bytes = remember(permissionRefresh, settings.systemEventLogPrepend) {
                                SystemEventService.logFile(context).length()
                            },
                            prepend = settings.systemEventLogPrepend,
                            path = "~/" + SystemEventService.LOG_REL
                        )
                        Text(
                            text = stringResource(R.string.settings_events_fmt_help),
                            color = ZtsTextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = stringResource(R.string.settings_events_logpath),
                            color = ZtsTextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        CopyableCommand(
                            label = stringResource(R.string.settings_cmd_read_label),
                            command = readLogCommand(
                                "~/" + SystemEventService.LOG_REL,
                                settings.systemEventLogPrepend
                            )
                        )
                    }

                    // ロック解除の失敗監視 (盗難対策マクロの検知入口): 設定 ON + 端末管理者が有効なとき、
                    // ロック解除の失敗/成功を events.jsonl へ unlock_failed / unlock_succeeded として流す。
                    // 撮影・送信・警報などのアクションはハードコードせず、ユーザーがマクロで組む。
                    Section(title = stringResource(R.string.settings_section_unlock_watch)) {
                        ToggleField(
                            title = stringResource(R.string.settings_unlock_watch),
                            description = stringResource(R.string.settings_unlock_watch_desc),
                            checked = settings.unlockWatchEnabled,
                            onChange = { session.setUnlockWatchEnabled(it) }
                        )
                        Text(
                            text = stringResource(R.string.settings_unlock_watch_help),
                            color = ZtsTextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            SettingsGroupSection(SettingsGroup.EDGE_PANEL) {
                // エッジパネルの設定の入口 (0.8.654)。オフのままでも設定だけを開く
                // (端のバーは出さず、閉じてもオフのまま・利用者の選択)。重ねて表示の許可が
                // 無ければ許可の画面へ、パネルがまだ無ければ作り方の案内へ回す。
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .clickable {
                            val edge = com.zerotoship.z2term.edge.EdgeRuntime
                            if (!android.provider.Settings.canDrawOverlays(context)) {
                                runCatching { com.zerotoship.z2term.edge.EdgeCommands.command(context, listOf("permission")) }
                                Toast.makeText(context, R.string.settings_edge_overlay, Toast.LENGTH_LONG).show()
                            } else if (runCatching { edge.store(context).panels().isEmpty() }.getOrDefault(true)) {
                                onShowGuide(Guide.EDGE_PANEL)
                            } else {
                                runCatching { edge.openSettings(context) }.onFailure {
                                    Toast.makeText(context, it.message ?: it.toString(), Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                        .background(ZtsBgCard)
                        .border(width = 1.dp, color = ZtsBorder, shape = RoundedCornerShape(4.dp))
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.settings_edge_open),
                        color = ZtsTextPrimary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    Box(modifier = Modifier.weight(1f))
                    Text(
                        text = "›",
                        color = ZtsTextSecondary,
                        fontSize = 14.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_edge_hint),
                    color = ZtsTextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(modifier = Modifier.height(8.dp))
                // 開いたパネルの外側の長押しで設定を開くか (1.0.85・利用者の指定。既定 ON)。
                ToggleField(
                    title = stringResource(R.string.settings_edge_outside_long_press),
                    description = stringResource(R.string.settings_edge_outside_long_press_desc),
                    checked = settings.edgeOutsideLongPressSettings,
                    onChange = { session.setEdgeOutsideLongPressSettings(it) }
                )
                // フリーフォームでしまったアプリをアイコンで浮かべるか (1.2.17・利用者の指定。既定 ON)。
                Spacer(modifier = Modifier.height(8.dp))
                ToggleField(
                    title = stringResource(R.string.settings_freeform_dock),
                    description = stringResource(R.string.settings_freeform_dock_desc),
                    checked = settings.freeformDock,
                    onChange = { session.setFreeformDock(it) }
                )
                if (Build.VERSION.SDK_INT >= 34) {
                    Spacer(modifier = Modifier.height(8.dp))
                    ToggleField(
                        title = stringResource(R.string.settings_attached_frame),
                        description = stringResource(R.string.settings_attached_frame_desc),
                        checked = settings.attachedFrame,
                        onChange = { session.setAttachedFrame(it) }
                    )
                }
                // しまったアイコンを枠で囲むか (1.2.53・利用者の指定。既定 ON)。
                Spacer(modifier = Modifier.height(8.dp))
                ToggleField(
                    title = stringResource(R.string.settings_freeform_icon_frame),
                    description = stringResource(R.string.settings_freeform_icon_frame_desc),
                    checked = settings.freeformIconFrame,
                    onChange = { session.setFreeformIconFrame(it) }
                )
                // QR ツール (0.8.602)。1.1.118 で独立した見出しからここへ (利用者の判断)。
                // どちらも画面の外から呼ぶ道具の入口なので並べる。
                Spacer(modifier = Modifier.height(8.dp))
                // QR ツールの入口 (0.8.602)。行ごと押せると分かるよう、ライセンスの行と同じ「枠 + ›」にする。
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { com.zerotoship.z2term.qr.QrToolsActivity.open(context) }
                        .background(ZtsBgCard)
                        .border(width = 1.dp, color = ZtsBorder, shape = RoundedCornerShape(4.dp))
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.settings_qr_tools_open),
                        color = ZtsTextPrimary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    Box(modifier = Modifier.weight(1f))
                    Text(
                        text = "›",
                        color = ZtsTextSecondary,
                        fontSize = 14.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_qr_tools_hint),
                    color = ZtsTextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            SettingsGroupSection(SettingsGroup.MAINTENANCE) {
                Spacer(modifier = Modifier.height(4.dp))

                // 持ち出し / 引き継ぎ。機種変・初期化で全部消えるのが今までで、
                // 持ち出せると分かって初めて腰を据えて積み上げられる (提案 19)。
                Section(title = stringResource(R.string.settings_backup)) {
                    Text(
                        text = stringResource(R.string.settings_backup_desc),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    val importPicker = rememberLauncherForActivityResult(
                        ActivityResultContracts.OpenDocument()
                    ) { uri -> if (uri != null) backupImportUri = uri }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionButton(
                            label = stringResource(R.string.settings_backup_export),
                            onClick = { backupExportOpen = true }
                        )
                        ActionButton(
                            label = stringResource(R.string.settings_backup_import),
                            onClick = { runCatching { importPicker.launch(arrayOf("*/*")) } }
                        )
                    }
                }

                // 決まった日時に自動で 1 本 (0.8.386)。手で押したときにしか残らないのが
                // 持ち出しの弱点だったので、押し忘れても昨日の状態が残る形にする。
                AutoBackupSection(settings = settings, session = session)

                // 初回ガイドをもう一度。復活の導線は「設定の奥に 1 行」に留める
                // (毎回出したい機能ではないので、目立つ場所には置かない)。
                Section(title = stringResource(R.string.settings_intro_again)) {
                    Text(
                        text = stringResource(R.string.settings_intro_again_desc),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    ActionButton(
                        label = stringResource(R.string.settings_intro_again),
                        onClick = {
                            session.setIntroDone(false)
                            Toast.makeText(
                                context, R.string.settings_intro_again_done, Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                }

                // 案内を表示 (0.8.314)。同梱サンプルのマクロは「入れてから使う」ものなので、
                // 入れる前は名前すら見えない。手順のカードをここから何度でも出せるようにする。
                // ⚠ 以前はリマインドだけスニペットに `remind.sh help` を置いていたが、入れて
                //   いない人が押すと「見つからない」と出るだけだった (利用者の指摘)。
                Section(title = stringResource(R.string.settings_guides)) {
                    Text(
                        text = stringResource(R.string.settings_guides_desc),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    // **名前と説明を必ず並べて出す** (0.8.335・利用者の指摘)。説明文だけを
                    // 横に並べていた頃は「入門: できごとに反応する」がどのマクロの話か読めず、
                    // 名前だけにすると今度は何をするものか分からなかった。どちらか片方では
                    // 足りないので、名前を主・説明を添えた 2 行の行リストにする。
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Guide.ALL.forEach { guide ->
                            // 行の本体は手順、右端は片付け (1.0.6)。使わないと決めたときに、同じ行から
                            // 元へ戻す手順を出せるようにする。別の一覧に分けると対応が読めなくなる。
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(ZtsBgCard)
                                    .border(1.dp, ZtsBorder, RoundedCornerShape(6.dp)),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { onShowGuide(guide) }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = guide.id,
                                        color = ZtsGreen,
                                        fontSize = 13.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        text = guideDesc(guide),
                                        color = ZtsTextSecondary,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                Text(
                                    text = stringResource(R.string.settings_guide_cleanup),
                                    color = ZtsTextSecondary,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier
                                        // 押せる範囲を枠で囲む (1.0.14・利用者の指摘)。枠が無いと行の本体 (手順) との
                                        // 境目が見えず、手順を出すつもりで片付けを押してしまう。
                                        .padding(end = 8.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .border(1.dp, ZtsBorder, RoundedCornerShape(4.dp))
                                        // 出し方 (シートを閉じる・端末タブへ移る) は手順と同じ道を通し、
                                        // そのあとで片付けの側へ切り替える ([GuideHost.current] は手順へ戻すため)。
                                        .clickable { onShowGuide(guide); GuideHost.cleanup = true }
                                        .padding(horizontal = 10.dp, vertical = 10.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = stringResource(R.string.settings_guides_cleanup_desc),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                // 端末リセット (アプリ初回起動時の状態に戻す = 端末タブ 1 つだけにして初期化)。
                // 画面クリア単体は CTRL+L で行える。
                // OS のクリーンインストールは「切替」セクションのチェックへ移動。
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ActionButton(
                        label = stringResource(R.string.settings_reset_terminal),
                        danger = true,
                        onClick = { pendingTerminalReset = true }
                    )
                    // キャッシュ削除 (rootfs 内のパッケージ/ビルドキャッシュ + アプリ一時)。
                    // ワンタップでは消さず、何をどれだけ消すか列挙した確認ダイアログを挟む。
                    ActionButton(
                        label = stringResource(
                            R.string.settings_clear_cache_sized,
                            cacheTotal?.let { formatStorageSize(it) } ?: "…"
                        ),
                        onClick = { pendingCacheClear = true }
                    )
                }
                ActionButton(
                    label = stringResource(R.string.settings_task_kill),
                    danger = true,
                    onClick = { pendingTaskKill = true }
                )
                // 設定の初期化 (すべての設定を既定値へ戻す)。グループの説明どおりメンテナンスに置き、
                // 元に戻せない操作をここへまとめる (1.0.98 で「このアプリについて」から移した・利用者判断)。
                // 横並びの 2 つには足さず 1 行で置く。ワンタップでは戻さず確認ダイアログを挟む。
                ActionButton(
                    label = stringResource(R.string.settings_reset_settings),
                    danger = true,
                    onClick = { pendingReset = true }
                )
            }

            SettingsGroupSection(SettingsGroup.DEVELOPER) {
                // 実験的: Android ホスト bind (/system /apex を proot/chroot 内に晒す)。
                // 端末内で aapt2 等の ARM aarch64 ELF (Android リンカ要求) を動かすための活路。
                // 反映は次のセッション再起動時 (ProotLauncher が起動引数に追加するため)。
                Section(title = stringResource(R.string.settings_section_experimental)) {
                    ToggleField(
                        title = stringResource(R.string.settings_android_host_bind_toggle),
                        description = stringResource(R.string.settings_android_host_bind_toggle_desc),
                        checked = settings.androidHostBindEnabled,
                        onChange = { session.setAndroidHostBindEnabled(it) }
                    )
                    if (settings.androidHostBindEnabled) {
                        Text(
                            text = stringResource(R.string.settings_android_host_bind_warning),
                            color = ZtsTextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    // Kitty graphics の file/temp/shm 外部ファイル経路 (`t=f`/`t=t`/`t=s`)。
                    // 既定 OFF。 ON のとき rootfs 配下のファイル読込を許可する (TUI 側で
                    // base64 でパスを送る image viewer 系で必要)。 反映は即時 (combine 監視)。
                    ToggleField(
                        title = stringResource(R.string.settings_kitty_external_file_toggle),
                        description = stringResource(R.string.settings_kitty_external_file_toggle_desc),
                        checked = settings.kittyExternalFileEnabled,
                        onChange = { session.setKittyExternalFileEnabled(it) }
                    )
                    if (settings.kittyExternalFileEnabled) {
                        Text(
                            text = stringResource(R.string.settings_kitty_external_file_warning),
                            color = ZtsTextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    // SGR mouse 入力 (タッチ→マウスイベント変換): 既定 OFF。
                    // ON 時はカレンダー pane / ファイラ / 複数 pane 切替を伴う TUI で
                    // タップ操作が届くようになる代わりに、 1 指でのテキスト選択は封じられる。
                    ToggleField(
                        title = stringResource(R.string.settings_sgr_mouse_input_toggle),
                        description = stringResource(R.string.settings_sgr_mouse_input_toggle_desc),
                        checked = settings.sgrMouseInputEnabled,
                        onChange = { session.setSgrMouseInputEnabled(it) }
                    )
                    if (settings.sgrMouseInputEnabled) {
                        Text(
                            text = stringResource(R.string.settings_sgr_mouse_input_warning),
                            color = ZtsTextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                // 裏機能 (7 回タップ) で解放されたときだけ: トレースログ。
                // エンジンの選択 (z2root / z2k / chroot) と root の確かめの再試行は Linux環境 の「実行エンジン」にまとめた (1.1.6・1.1.10)。
                if (settings.engineSelectorUnlocked) {
                    Section(title = stringResource(R.string.settings_section_engine_dev)) {
                        // 開発者用: z2root の syscall トレースログ ON/OFF。既定 OFF。ログは膨大で
                        // すぐ容量を圧迫するため、一般ユーザーは使わないよう警告を添える。
                        // エンジン選択と同じ 7タップ裏機能内に置く (解放済みのときだけ見える)。
                        ToggleField(
                            title = stringResource(R.string.settings_trace_log_toggle),
                            description = stringResource(R.string.settings_trace_log_toggle_desc),
                            checked = settings.traceLogEnabled,
                            onChange = { session.setTraceLogEnabled(it) }
                        )
                        Text(
                            text = stringResource(R.string.settings_trace_log_warning),
                            color = ZtsWarning,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            SettingsGroupSection(SettingsGroup.TIPS) {
                TipsSection()
            }

            SettingsGroupSection(SettingsGroup.ABOUT) {
                AppInfoSection(
                    distroId = settings.distroId,
                    engineUnlocked = settings.engineSelectorUnlocked,
                    updateKeepApk = settings.updateKeepApk,
                    updateDownloadDir = settings.updateDownloadDir,
                    onUpdateKeepApk = { session.setUpdateKeepApk(it) },
                    onUpdateDownloadDir = { session.setUpdateDownloadDir(it) },
                    onToggle = {
                        // 7タップで開発者向けの設定 (chroot の確かめ・トレースログ) を表示する。
                        if (settings.engineSelectorUnlocked) {
                            // 解除: 開発者向けの設定を隠す。chroot を選んでいたら隠れるので既定の z2k に戻す
                            // (z2root / z2k の選択は利用者のものなので残す・1.1.6。1.1.6〜1.1.134 は z2root に戻していた。
                            // 1.2.0 から z2root の保存値は「自分で選んだ」印として扱うので、ここでは書かない)。
                            if (settings.executionEngine == AppSettings.ENGINE_CHROOT) session.setExecutionEngine(AppSettings.ENGINE_Z2K)
                            session.setEngineSelectorUnlocked(false)
                            Toast.makeText(
                                context,
                                context.getString(R.string.settings_engine_lock_ok),
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            // 解放: まずエンジン選択を表示する。
                            session.setEngineSelectorUnlocked(true)
                            Toast.makeText(
                                context,
                                context.getString(R.string.settings_engine_unlock_ok),
                                Toast.LENGTH_SHORT
                            ).show()
                            // 続けて root セルフテストを試み、成功したときだけ chroot も選択肢に追加する。
                            // 非 root / SELinux で塞がれている場合は追加トーストを出さない (engine selector は解放済み)。
                            // 失敗しても、エンジン選択内の再試行ボタン (runRootProbe(true)) からやり直せる。
                            runRootProbe(false)
                        }
                    }
                )
            }
        }
        }
    }

    // distro 切替 / クリーンインストールの DL 確認 (M8-6 T7)。OK で起動時に DL/展開、シートを閉じる。
    pendingDistroSwitch?.let { spec ->
        val clean = pendingCleanInstall
        val sizeHint = spec.approxDownload?.let { " ($it)" } ?: ""
        DownloadConfirmDialog(
            title = if (clean) stringResource(R.string.confirm_clean_install_title, spec.displayName)
                    else stringResource(R.string.confirm_download_title, spec.displayName),
            message = if (clean)
                stringResource(R.string.confirm_clean_install_msg, spec.displayName, sizeHint)
            else
                stringResource(R.string.confirm_download_msg, spec.displayName, sizeHint),
            confirmLabel = if (clean) stringResource(R.string.action_clean_install)
                           else stringResource(R.string.action_download_and_switch),
            onConfirm = {
                val id = spec.id
                pendingDistroSwitch = null
                pendingCleanInstall = false
                distroCleanArmed = false
                session.openDistro(id, clean = clean)
                onDismiss()
            },
            onCancel = { pendingDistroSwitch = null; pendingCleanInstall = false }
        )
    }

    // OS データ削除の確認。削除すると元に戻せない旨を再確認させる。
    pendingOsDelete?.let { id ->
        val name = DistroSpec.byId(id)?.displayName ?: id
        DownloadConfirmDialog(
            title = stringResource(R.string.confirm_delete_os_title, name),
            message = stringResource(R.string.confirm_delete_os_msg, name),
            confirmLabel = stringResource(R.string.action_delete_os),
            onConfirm = {
                osDeleteError = null
                DistroDeletion.delete(context, id) { error ->
                    osDataRefresh++
                    cacheRefresh++
                    osDeleteError = when (error) {
                        null -> null
                        is DistroOperations.Busy -> context.getString(R.string.settings_delete_os_busy)
                        is DistroDataDeletion.Mounted -> context.getString(R.string.settings_delete_os_mounted)
                        else -> context.getString(R.string.settings_delete_os_failed)
                    }
                }
                pendingOsDelete = null
            },
            onCancel = { pendingOsDelete = null }
        )
    }

    // キャッシュ削除の確認。何を (項目名) どれだけ (サイズ) 消すかを 1 件ずつ列挙してから消す。
    // 対象は再取得できるキャッシュのみ。パッケージ本体・設定・作業ファイルは消えない旨も明示。
    if (pendingCacheClear) {
        val items = cacheItems.orEmpty()
        val total = items.sumOf { it.bytes }
        val message = if (items.isEmpty()) {
            stringResource(R.string.confirm_clear_cache_empty_msg)
        } else {
            val lines = items.joinToString("\n") { "・${it.label} … ${formatStorageSize(it.bytes)}" }
            stringResource(R.string.confirm_clear_cache_msg, formatStorageSize(total), lines)
        }
        DownloadConfirmDialog(
            title = stringResource(R.string.confirm_clear_cache_title),
            message = message,
            confirmLabel = stringResource(R.string.settings_clear_cache),
            onConfirm = {
                pendingCacheClear = false
                if (items.isNotEmpty()) {
                    scope.launch {
                        val freed = withContext(Dispatchers.IO) { RootfsCacheCleaner.clean(items) }
                        cacheRefresh++
                        val msg = if (freed > 0)
                            context.getString(R.string.settings_clear_cache_done, formatStorageSize(freed))
                        else
                            context.getString(R.string.settings_clear_cache_empty)
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onCancel = { pendingCacheClear = false }
        )
    }

    // 端末リセットの確認。何が消えて何が残るか (タブは 1 つになる / 設定・rootfs は無事) を
    // 明示してから実行する。実行後はトーストで効いたことを伝える (無言だと分からないため)。
    if (pendingTerminalReset) {
        DownloadConfirmDialog(
            title = stringResource(R.string.confirm_reset_terminal_title),
            message = stringResource(R.string.confirm_reset_terminal_msg),
            confirmLabel = stringResource(R.string.action_reset_terminal),
            onConfirm = {
                pendingTerminalReset = false
                SessionManager.resetToInitial(context)
                Toast.makeText(
                    context,
                    context.getString(R.string.settings_reset_terminal_done),
                    Toast.LENGTH_SHORT
                ).show()
            },
            onCancel = { pendingTerminalReset = false }
        )
    }

    // 端末リセットより強い完全停止。常駐サーバー・イベント検知・全セッション・常駐サービスを
    // 止めてタスクを閉じる。保存済み設定や Linux 側のファイルは消さない。
    if (pendingTaskKill) {
        DownloadConfirmDialog(
            title = stringResource(R.string.confirm_task_kill_title),
            message = stringResource(R.string.confirm_task_kill_msg),
            confirmLabel = stringResource(R.string.action_task_kill),
            onConfirm = {
                pendingTaskKill = false
                stopEverythingAndQuit(context)
            },
            onCancel = { pendingTaskKill = false }
        )
    }

    // 設定の初期化の確認。すべての設定が既定値に戻る旨を明示してから実行する。
    // OS 本体 (rootfs) や作業ファイルは消えないこと・元に戻せないことを再確認させる。
    if (pendingReset) {
        DownloadConfirmDialog(
            title = stringResource(R.string.confirm_reset_settings_title),
            message = stringResource(R.string.confirm_reset_settings_msg),
            confirmLabel = stringResource(R.string.action_reset_settings),
            onConfirm = {
                pendingReset = false
                session.resetSettings()
                Toast.makeText(
                    context,
                    context.getString(R.string.settings_reset_settings_done),
                    Toast.LENGTH_SHORT
                ).show()
            },
            onCancel = { pendingReset = false }
        )
    }

    // IME 学習履歴の管理シート (キーボードパッチ)。設定シートと**重ねて**開く。
    if (usageOpen) {
        UsageSheet(onDismiss = { usageOpen = false })
    }
    if (customKaomojiOpen) {
        CustomKaomojiSheet(onDismiss = { customKaomojiOpen = false })
    }
    userDictWordsOpen?.let { name ->
        UserDictWordsSheet(dictionaryName = name, onDismiss = { userDictWordsOpen = null })
    }
    if (imeHistoryOpen) {
        ImeHistorySheet(onDismiss = { imeHistoryOpen = false })
    }

    if (backupExportOpen) {
        BackupExportDialog(
            onDismiss = { backupExportOpen = false },
            onDone = { backupExportOpen = false }
        )
    }
    backupImportUri?.let { uri ->
        BackupImportDialog(
            uri = uri,
            onDismiss = { backupImportUri = null },
            onDone = { backupImportUri = null }
        )
    }

    // ロックされた🔒トグルをタップしたときの終了ダイアログ (ツールバー側と同じ出口)。
    if (residentDialogOpen) {
        ResidentActionDialog(
            onResetSession = {
                residentDialogOpen = false
                onDismiss()
                SessionManager.resetToInitial(context)
            },
            onStopAll = { residentDialogOpen = false; stopEverythingAndQuit(context) },
            onCancel = { residentDialogOpen = false }
        )
    }
}

/**
 * アプリ情報セクション (設定末尾)。
 * バージョン / フレーバー / applicationId / ROOTFS_VERSION / 現在の distro と
 * その os-release を表示する。
 */
@Composable
private fun AppInfoSection(
    distroId: String,
    engineUnlocked: Boolean,
    updateKeepApk: Boolean,
    updateDownloadDir: String,
    onUpdateKeepApk: (Boolean) -> Unit,
    onUpdateDownloadDir: (String) -> Unit,
    onToggle: () -> Unit
) {
    val context = LocalContext.current
    // 裏機能: バージョン行を 7 回タップでエンジン選択 (proot / z2root) の表示をトグル
    // (Android 開発者モードと同作法)。解放済みでも 7 タップで隠して既定へ戻せる。
    var tapCount by remember { mutableStateOf(0) }
    // os-release の PRETTY_NAME を rootfs から 1 度だけ読む (軽量なファイル read)
    val osPretty = remember(distroId) {
        runCatching {
            val f = java.io.File(context.filesDir, "distros/$distroId/etc/os-release")
            if (!f.exists()) return@runCatching null
            f.readLines().firstOrNull { it.startsWith("PRETTY_NAME=") }
                ?.substringAfter('=')?.trim('"', ' ')
        }.getOrNull()
    }
    // 連打したとき、前のトーストが消えるのを待たず即座に次の文言へ差し替える
    // (cancel しないと Android がトーストをキューイングして表示が大幅に遅延する)。
    var lastToast by remember { mutableStateOf<Toast?>(null) }
    // トグル発火後のクールダウン。7 タップ到達でトグルした直後、連打が続くとすぐ次の 7 タップに
    // 達して逆方向に切り替わってしまうため、発火後 3 秒はバージョン行自体を**タップ不可**にする
    // (従来は反応するのにタップが無視されて不自然だった)。
    var inCooldown by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // 解放済み・未解放のどちらでも 7 タップで反応させる (解放後に隠せなくなる問題の解消)。
    val versionClick: (() -> Unit) = {
        tapCount++
        val remaining = 7 - tapCount
        when {
            remaining <= 0 -> {
                tapCount = 0
                lastToast?.cancel()
                inCooldown = true
                scope.launch {
                    delay(3000L)
                    inCooldown = false
                }
                onToggle()
            }
            remaining in 1..3 -> {
                lastToast?.cancel()
                lastToast = Toast.makeText(
                    context,
                    context.resources.getQuantityString(
                        R.plurals.settings_root_unlock_countdown, remaining, remaining
                    ),
                    Toast.LENGTH_SHORT
                ).also { it.show() }
            }
        }
    }
    // 手動更新チェックの状態。null = まだ押していない。ボタンを押したときだけ
    // UpdateChecker.check() が走り、それ以外ではネットワークに一切触れない。
    var updateChecking by remember { mutableStateOf(false) }
    var updateResult by remember { mutableStateOf<com.zerotoship.z2term.update.UpdateResult?>(null) }
    // 入れ替え (ダウンロード → OS の確認画面) の進み具合。⚠ **押した後に何も出ない時間を作らない** —
    // 20MB のダウンロードの間ボタンが黙っていると、押せていないのか進んでいるのか分からない。
    var updateWorking by remember { mutableStateOf(false) }
    var updateNote by remember { mutableStateOf<String?>(null) }
    var updateNeedsPermission by remember { mutableStateOf(false) }
    // F-Droid などの配布元に更新を任せる版 (1.0.124)。⚠ GitHub の版と比べない — F-Droid は数日〜
    // 数週間遅れて追いつくので、「新しい版があります」と出しても、ここからは入れられない版になる。
    val updateByStore = remember { com.zerotoship.z2term.update.UpdateInstaller.isManagedByStore(context) }
    Section(title = stringResource(R.string.settings_section_app_info)) {
        InfoRow(
            stringResource(R.string.appinfo_version),
            "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            // クールダウン中は onClick=null で行を非タップ化 (ripple も出ない＝押せないことが分かる)。
            onClick = if (inCooldown) null else versionClick
        )
        InfoRow(stringResource(R.string.appinfo_package), BuildConfig.APPLICATION_ID)
        InfoRow(stringResource(R.string.appinfo_rootfs_generation), DistroBundle.ROOTFS_VERSION.toString())
        InfoRow(stringResource(R.string.appinfo_distro), osPretty ?: distroId)

        // 更新を確認: ボタンを押した瞬間だけ GitHub Releases に 1 回問い合わせる。
        // 自動チェックはしない (押すまで通信しない)。DL/インストールもしない —
        // 新版があればリリースページを開くところまで。
        Spacer(Modifier.height(4.dp))
        if (updateByStore) {
            Text(
                text = stringResource(R.string.settings_update_store),
                color = ZtsTextSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
            return@Section
        }
        ActionButton(
            label = if (updateChecking) stringResource(R.string.settings_check_update_checking)
            else stringResource(R.string.settings_check_update),
            onClick = {
                if (updateChecking) return@ActionButton
                updateChecking = true
                updateResult = null
                scope.launch {
                    updateResult = com.zerotoship.z2term.update.UpdateChecker.check()
                    updateChecking = false
                }
            }
        )
        when (val r = updateResult) {
            is com.zerotoship.z2term.update.UpdateResult.Available -> {
                Text(
                    text = stringResource(R.string.settings_update_available, r.latest),
                    color = ZtsGreen,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                // ⚠ APK が付いているリリースのときだけ出す。付いていない (作りかけの) リリースで
                //    押させると、落とすものが無いという分かりにくい断り方になる。
                if (r.apkUrl != null) {
                    ActionButton(
                        label = if (updateWorking) stringResource(R.string.settings_update_working)
                        else stringResource(R.string.settings_update_install),
                        onClick = {
                            if (updateWorking) return@ActionButton
                            updateWorking = true
                            updateNote = null
                            updateNeedsPermission = false
                            scope.launch {
                                val outcome = com.zerotoship.z2term.update.UpdateFlow.run(
                                    context, checkOnly = false
                                )
                                updateNote = when (outcome) {
                                    is com.zerotoship.z2term.update.UpdateFlow.Outcome.Handed ->
                                        context.getString(R.string.settings_update_handed)
                                    com.zerotoship.z2term.update.UpdateFlow.Outcome.NeedPermission -> {
                                        updateNeedsPermission = true
                                        context.getString(R.string.settings_update_need_permission)
                                    }
                                    com.zerotoship.z2term.update.UpdateFlow.Outcome.ManagedByStore ->
                                        context.getString(R.string.settings_update_store)
                                    is com.zerotoship.z2term.update.UpdateFlow.Outcome.NoApk ->
                                        context.getString(R.string.settings_update_no_apk)
                                    is com.zerotoship.z2term.update.UpdateFlow.Outcome.Failed ->
                                        context.getString(R.string.settings_update_failed, outcome.reason)
                                    is com.zerotoship.z2term.update.UpdateFlow.Outcome.UpToDate ->
                                        context.getString(R.string.settings_update_uptodate)
                                    is com.zerotoship.z2term.update.UpdateFlow.Outcome.Found ->
                                        context.getString(R.string.settings_update_available, outcome.latest)
                                }
                                updateWorking = false
                            }
                        }
                    )
                }
                ActionButton(
                    label = stringResource(R.string.settings_update_open_page),
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, r.url.toUri())
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                )
            }
            is com.zerotoship.z2term.update.UpdateResult.UpToDate -> Text(
                text = stringResource(R.string.settings_update_uptodate),
                color = ZtsTextSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
            is com.zerotoship.z2term.update.UpdateResult.Failed -> Text(
                text = stringResource(R.string.settings_update_failed, r.reason),
                color = ZtsError,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
            null -> {}
        }
        updateNote?.let { note ->
            Text(
                text = note,
                color = if (updateNeedsPermission) ZtsError else ZtsTextSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        // 許可が足りないときだけ、その設定画面への入口を出す (普段は出さない)。
        if (updateNeedsPermission) {
            ActionButton(
                label = stringResource(R.string.settings_update_allow),
                onClick = {
                    runCatching {
                        context.startActivity(
                            com.zerotoship.z2term.update.UpdateInstaller.unknownSourcesIntent(context)
                        )
                    }
                }
            )
        }
        Spacer(Modifier.height(8.dp))
        ToggleField(
            title = stringResource(R.string.settings_update_keep_apk),
            description = stringResource(R.string.settings_update_keep_apk_desc),
            checked = updateKeepApk,
            onChange = onUpdateKeepApk
        )
        TextField(
            title = stringResource(R.string.settings_update_dir),
            placeholder = stringResource(R.string.settings_update_dir_hint),
            value = updateDownloadDir,
            onChange = onUpdateDownloadDir
        )
        Text(
            text = stringResource(R.string.settings_update_dir_desc),
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
    }
    // 設定シート内にずらりと並べると視認性が悪いので、タップで開く Dialog に切り出す。
    var showLicensesDialog by remember { mutableStateOf(false) }
    Section(title = stringResource(R.string.settings_section_licenses)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .clickable { showLicensesDialog = true }
                .background(ZtsBgCard)
                .border(width = 1.dp, color = ZtsBorder, shape = RoundedCornerShape(4.dp))
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.licenses_open_button),
                color = ZtsTextPrimary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
            )
            Box(modifier = Modifier.weight(1f))
            Text(
                text = "›",
                color = ZtsTextSecondary,
                fontSize = 14.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
        Text(
            text = stringResource(R.string.licenses_summary),
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
    if (showLicensesDialog) {
        LicensesDialog(
            onDismiss = { showLicensesDialog = false },
            textPrimary = ZtsTextPrimary,
            textSecondary = ZtsTextSecondary,
            accent = ZtsGreen,
            border = ZtsBorder,
            background = ZtsBgPrimary,
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String, onClick: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .let { if (onClick != null) it.clickable { onClick() } else it },
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            color = ZtsTextSecondary,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace
        )
        Box(modifier = Modifier.weight(1f))
        Text(
            text = value,
            color = ZtsTextPrimary,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1
        )
    }
}

/**
 * 設定ページの上部バー。左に戻る矢印 (←)、その横にタイトル。タブバーと同じ枠線で
 * 「ページの見出し」であることを示し、下のスクロール領域とは分離する。
 */
@Composable
private fun SettingsTopBar(onBack: () -> Unit) {
    SettingsPageTopBar(
        title = stringResource(R.string.settings_header),
        onBack = onBack,
    )
}

/** Full-width navigation bar shared by Settings and its fixed editor pages. */
@Composable
internal fun SettingsPageTopBar(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(ZtsBgPrimary)
            .border(width = 1.dp, color = ZtsBorder)
            // バー全体をタップしても戻れるようにする (左上の矢印だけでなく上の設定バー全体・要望)。
            .clickable(onClick = onBack)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onBack)
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Text(
                text = "←",
                color = ZtsGreen,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
        Text(
            text = title,
            color = ZtsGreen,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
    }
}

/**
 * 設定項目のグループ (アコーディオン)。見出しをタップで開閉し、状態は
 * [SettingsGroupStore] で永続化する (アプリを閉じても保持)。
 *
 * 中身は従来の [Section] をそのまま並べるだけ。閉じている間は中身を composition しないので、
 * 重い項目 (OS 使用量の走査など) は開くまで走らない。
 */
@Composable
private fun SettingsGroupSection(
    group: SettingsGroup,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val openState by SettingsGroupStore.openState.collectAsState()
    val open = openState[group.id] ?: group.defaultOpen
    // 見出しだけでなく展開内容まで 1 枚のカードに収め、次のグループとの境界を明示する。
    // 見出しには内容の短い説明も常時出し、初見でも開く前に設定の種類を判断できるようにする。
    val headerBg = if (open) ZtsGreen.copy(alpha = 0.10f) else ZtsBgCard
    val headerBorder = if (open) ZtsGreen.copy(alpha = 0.55f) else ZtsBorder
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(ZtsBgCard)
            .border(1.dp, headerBorder, RoundedCornerShape(8.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(headerBg)
                .clickable { SettingsGroupStore.setOpen(group, !open) }
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(group.titleRes),
                    color = ZtsGreen,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = stringResource(group.descriptionRes),
                    color = ZtsTextSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            Text(
                text = if (open) "▾" else "▸",
                color = ZtsGreen,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
        if (open) {
            // 区切り線と内側余白を残すことで、どこまでがこの見出しの設定かを目で追える。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(headerBorder)
            )
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                content()
            }
        }
    }
}

/**
 * 通信量の上限 (0.8.388)。今期の使用量・上限・締め日と、いま止めているかどうかを出す。
 *
 * ⚠ **止まる範囲を画面に書き切る**のがこの節の仕事。「ネットワークを遮断する」と読めてしまうと、
 * ほかのアプリが止まらないことも、端末 (Linux) の中から出ていく通信が止まらないことも、
 * 期待外れとしてしか受け取られない。
 */
@Composable
internal fun NetLimitSection(settings: AppSettings.Snapshot, session: TerminalSession) {
    val context = LocalContext.current

    val permissionRevision = rememberPermissionRefresh()
    val usageAccess = remember(context, permissionRevision) { NetGuard.hasUsageAccess(context) }

    // 使用量は問い合わせが重いので画面を止めない。設定を変えたら・許可が変わったら測り直す。
    val status by produceState<NetGuard.Status?>(
        initialValue = null,
        settings.netLimitEnabled,
        settings.netLimitMb,
        settings.netLimitResetDay,
        settings.netLimitWifiExempt,
        usageAccess
    ) {
        value = withContext(Dispatchers.IO) { runCatching { NetGuard.status(context) }.getOrNull() }
    }

    Section(title = stringResource(R.string.settings_net_limit)) {
        Text(
            text = stringResource(R.string.settings_net_limit_desc),
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
        ToggleField(
            title = stringResource(R.string.net_limit_enable),
            description = stringResource(R.string.net_limit_enable_desc),
            checked = settings.netLimitEnabled,
            onChange = { session.setNetLimitEnabled(it) }
        )
        if (!settings.netLimitEnabled) return@Section

        // --- 上限 ---
        // つまみは目分量、欄はきっちり。⚠ **つまみだけでは契約の数字に合わせられない**
        // (4.5GB や 100GB はどの段にも無い) ので、打てる欄を必ず添える。
        val steps = NetGuard.LIMIT_STEPS_MB
        SliderField(
            title = stringResource(R.string.net_limit_amount),
            value = NetGuard.stepIndexOf(settings.netLimitMb).toFloat(),
            range = 0f..(steps.size - 1).toFloat(),
            steps = steps.size - 2,
            // ⚠ **つまみの位置ではなく、いまの設定値を出す**。手で打った値が段の上に無いとき、
            // つまみは近い段を指すが、**数字は打ったとおりでなければならない**。
            valueLabel = { NetGuard.formatBytes(settings.netLimitMb * 1024L * 1024L) },
            onChange = { session.setNetLimitMb(steps[it.toInt().coerceIn(steps.indices)]) }
        )
        var mbText by remember { mutableStateOf(settings.netLimitMb.toString()) }
        // つまみを動かした / 別の端末から戻したときは欄も追いつかせる (打っている最中は触らない)。
        LaunchedEffect(settings.netLimitMb) {
            if (mbText.toIntOrNull() != settings.netLimitMb) mbText = settings.netLimitMb.toString()
        }
        TextField(
            title = stringResource(R.string.net_limit_amount_field),
            placeholder = AppSettings.DEFAULT_NET_LIMIT_MB.toString(),
            value = mbText,
            numeric = true,
            onChange = { raw ->
                // 数字だけ通す (単位や記号を打たれても壊れない)。空のままも許す —
                // 消してから打ち直す間に勝手な値が入ると、打ち直せない欄になる。
                val digits = raw.filter { it.isDigit() }.take(7)
                mbText = digits
                digits.toIntOrNull()
                    ?.takeIf { it in NetGuard.TYPED_MIN_MB..NetGuard.TYPED_MAX_MB }
                    ?.let { session.setNetLimitMb(it) }
            }
        )

        // --- 数え直す日 ---
        val dayFormat = stringResource(R.string.net_limit_reset_day_value)
        SliderField(
            title = stringResource(R.string.net_limit_reset_day),
            value = settings.netLimitResetDay.toFloat(),
            range = 1f..28f,
            steps = 26,
            valueLabel = { dayFormat.format(it.toInt()) },
            onChange = { session.setNetLimitResetDay(it.toInt()) }
        )

        ToggleField(
            title = stringResource(R.string.net_limit_wifi_exempt),
            description = stringResource(R.string.net_limit_wifi_exempt_desc),
            checked = settings.netLimitWifiExempt,
            onChange = { session.setNetLimitWifiExempt(it) }
        )

        // --- いまの状況 ---
        val st = status
        when {
            // ⚠ 許可が無い間は**何も止まらない**。ここが一番伝わらないと「設定したのに効かない」
            // で終わるので、理由と行き先を先に出す。
            !usageAccess -> {
                Text(
                    text = stringResource(R.string.net_limit_need_access),
                    color = ZtsError,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                ActionButton(
                    label = stringResource(R.string.net_limit_grant),
                    onClick = { NetGuard.openUsageAccessSettings(context) }
                )
            }
            st == null -> Text(
                text = "…",
                color = ZtsTextSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
            // 許可はあるのに読めない端末では**止めない**ので、そのことも言う。
            !st.measurable -> Text(
                text = stringResource(R.string.net_limit_unmeasurable),
                color = ZtsError,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
            else -> {
                val fmt = remember { SimpleDateFormat("M/d", Locale.getDefault()) }
                Text(
                    text = stringResource(
                        R.string.net_limit_used,
                        NetGuard.formatBytes(st.usedBytes),
                        NetGuard.formatBytes(st.limitBytes),
                        fmt.format(Date(st.periodStart))
                    ),
                    color = if (st.blocking) ZtsError else ZtsTextPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
                if (st.blocking) {
                    Text(
                        text = stringResource(R.string.net_limit_blocked),
                        color = ZtsError,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                } else if (st.over) {
                    // 超えてはいるが Wi-Fi なので止めていない、という状態を隠さない。
                    Text(
                        text = stringResource(R.string.net_limit_paused_on_wifi),
                        color = ZtsTextSecondary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        Text(
            text = stringResource(R.string.net_limit_local_note) + "\n" +
                stringResource(R.string.net_limit_shell_note),
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

/**
 * 定期バックアップ (0.8.386)。日時と世代数を決めて、選んだフォルダへ自動で積む。
 *
 * **なぜ設定を即保存にしたか**: この画面には「保存」ボタンが無い (設定シート全体の作法)。
 * 途中まで直して閉じても、直したところまでは効く。⚠ 保存のたびに予約を貼り直すのは
 * [TerminalSession] 側の仕事 ([TerminalSession.setAutoBackupSchedule])。
 *
 * ⚠ **秘密は含めない**。理由は [AutoBackup] の KDoc に書いた。ここでは説明文でそう伝えるだけ。
 * 秘密が入らないことと**中身を読まれないこと**は別なので、合言葉の欄を別に置く (0.8.452)。
 * 空のままなら従来どおり平文で積むので、**決めなければ何も変わらない**。
 */
@Composable
private fun AutoBackupSection(settings: AppSettings.Snapshot, session: TerminalSession) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }

    // 保存先フォルダ。⚠ takePersistableUriPermission を忘れると、**アプリを再起動した時点で
    // 書けなくなる** (その日の夜中に静かに失敗する)。
    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            session.setAutoBackupFolder(uri.toString())
        }
    }

    // 1 か所だけ変えて残りは今の値のまま保存する (画面のどの操作も「1 項目を直す」なので)。
    fun save(
        interval: String = settings.autoBackupInterval,
        dayOfWeek: Int = settings.autoBackupDayOfWeek,
        dayOfMonth: Int = settings.autoBackupDayOfMonth,
        hour: Int = settings.autoBackupHour,
        minute: Int = settings.autoBackupMinute,
        keep: Int = settings.autoBackupKeep
    ) = session.setAutoBackupSchedule(interval, dayOfWeek, dayOfMonth, hour, minute, keep)

    Section(title = stringResource(R.string.settings_auto_backup)) {
        Text(
            text = stringResource(R.string.settings_auto_backup_desc),
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
        ToggleField(
            title = stringResource(R.string.auto_backup_enable),
            description = stringResource(R.string.auto_backup_enable_desc),
            checked = settings.autoBackupEnabled,
            onChange = { session.setAutoBackupEnabled(it) }
        )
        if (!settings.autoBackupEnabled) return@Section

        // --- 保存先 ---
        InfoRow(
            label = stringResource(R.string.auto_backup_folder),
            value = folderLabel(settings.autoBackupFolder)
                ?: stringResource(R.string.auto_backup_folder_none)
        )
        ActionButton(
            label = stringResource(R.string.auto_backup_folder_pick),
            onClick = { runCatching { folderPicker.launch(null) } }
        )

        // --- 合言葉 (0.8.452) ---
        // ⚠ 保存先の直後に置く。「どこへ置くか」と「読まれても平気か」は同じ判断で、
        // 間隔や世代より先に決めるものだから。
        TextField(
            title = stringResource(R.string.auto_backup_passphrase),
            placeholder = stringResource(R.string.auto_backup_passphrase_hint),
            value = settings.autoBackupPassphrase,
            secret = true,
            onChange = { session.setAutoBackupPassphrase(it) }
        )
        Text(
            text = stringResource(R.string.auto_backup_passphrase_desc),
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )

        // --- 間隔 ---
        Text(
            text = stringResource(R.string.auto_backup_interval),
            color = ZtsTextSecondary,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace
        )
        ChipRow(
            options = listOf(
                AutoBackup.INTERVAL_DAILY, AutoBackup.INTERVAL_WEEKLY, AutoBackup.INTERVAL_MONTHLY
            ),
            selected = settings.autoBackupInterval,
            labels = mapOf(
                AutoBackup.INTERVAL_DAILY to stringResource(R.string.auto_backup_daily),
                AutoBackup.INTERVAL_WEEKLY to stringResource(R.string.auto_backup_weekly),
                AutoBackup.INTERVAL_MONTHLY to stringResource(R.string.auto_backup_monthly)
            ),
            onSelect = { save(interval = it) }
        )
        when (settings.autoBackupInterval) {
            AutoBackup.INTERVAL_WEEKLY -> {
                Text(
                    text = stringResource(R.string.auto_backup_dow),
                    color = ZtsTextSecondary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
                val dowLabels = listOf(
                    R.string.auto_backup_sun, R.string.auto_backup_mon, R.string.auto_backup_tue,
                    R.string.auto_backup_wed, R.string.auto_backup_thu, R.string.auto_backup_fri,
                    R.string.auto_backup_sat
                ).map { stringResource(it) }
                ChipRow(
                    // Calendar.DAY_OF_WEEK と同じ 1=日 … 7=土 で持つ (計算側と数え方を揃える)。
                    options = (1..7).map { it.toString() },
                    selected = settings.autoBackupDayOfWeek.toString(),
                    labels = (1..7).associate { it.toString() to dowLabels[it - 1] },
                    onSelect = { save(dayOfWeek = it.toIntOrNull() ?: Calendar.SUNDAY) }
                )
            }
            AutoBackup.INTERVAL_MONTHLY -> {
                // ⚠ 目盛りの文言はここで先に解いておく。valueLabel は @Composable ではないので
                // 中で stringResource を呼べない。
                val dayFormat = stringResource(R.string.auto_backup_dom_value)
                SliderField(
                    title = stringResource(R.string.auto_backup_dom),
                    value = settings.autoBackupDayOfMonth.toFloat(),
                    range = 1f..28f,
                    steps = 26,
                    valueLabel = { dayFormat.format(it.toInt()) },
                    onChange = { save(dayOfMonth = it.toInt()) }
                )
            }
        }

        // --- 時刻 ---
        // 端末標準の時刻ピッカーを使う。スライダー 2 本より速く、24 時間表示の指定も端末に従う。
        InfoRow(
            label = stringResource(R.string.auto_backup_time),
            value = "%02d:%02d".format(settings.autoBackupHour, settings.autoBackupMinute),
            onClick = {
                runCatching {
                    android.app.TimePickerDialog(
                        context,
                        { _, h, m -> save(hour = h, minute = m) },
                        settings.autoBackupHour,
                        settings.autoBackupMinute,
                        android.text.format.DateFormat.is24HourFormat(context)
                    ).show()
                }
            }
        )

        // --- 世代 ---
        val keepFormat = stringResource(R.string.auto_backup_keep_value)
        SliderField(
            title = stringResource(R.string.auto_backup_keep),
            value = settings.autoBackupKeep.toFloat(),
            range = AutoBackup.KEEP_MIN.toFloat()..AutoBackup.KEEP_MAX.toFloat(),
            steps = AutoBackup.KEEP_MAX - AutoBackup.KEEP_MIN - 1,
            valueLabel = { keepFormat.format(it.toInt()) },
            onChange = { save(keep = it.toInt()) }
        )

        // --- 次回と最後 ---
        val fmt = remember { SimpleDateFormat("M/d HH:mm", Locale.getDefault()) }
        val nextAt = AutoBackup.nextAt(
            interval = settings.autoBackupInterval,
            dayOfWeek = settings.autoBackupDayOfWeek,
            dayOfMonth = settings.autoBackupDayOfMonth,
            hour = settings.autoBackupHour,
            minute = settings.autoBackupMinute,
            from = System.currentTimeMillis()
        )
        Text(
            text = stringResource(R.string.auto_backup_next, fmt.format(Date(nextAt))),
            color = ZtsTextSecondary,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace
        )
        val lastResult = settings.autoBackupLastResult
        val failed = lastResult.startsWith("err:")
        Text(
            text = when {
                settings.autoBackupLastAt == 0L -> stringResource(R.string.auto_backup_last_never)
                failed -> stringResource(
                    R.string.auto_backup_last_err,
                    fmt.format(Date(settings.autoBackupLastAt)),
                    stringResource(AutoBackup.reasonRes(lastResult))
                )
                else -> stringResource(
                    R.string.auto_backup_last_ok,
                    fmt.format(Date(settings.autoBackupLastAt)),
                    lastResult.removePrefix("ok:")
                )
            },
            color = if (failed) ZtsError else ZtsTextSecondary,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace
        )

        // 夜中まで待たずに 1 本作って、設定が本当に効いているかその場で確かめられるように。
        ActionButton(
            label = stringResource(
                if (running) R.string.auto_backup_running else R.string.auto_backup_run_now
            ),
            onClick = {
                if (running) return@ActionButton
                running = true
                scope.launch {
                    withContext(Dispatchers.IO) { AutoBackup.runAndRecord(context) }
                    running = false
                }
            }
        )
    }
}

/**
 * 保存先フォルダの見せ方。SAF の tree URI は人に見せる形ではないので、
 * ドキュメント ID (`primary:Download/z2term`) の末尾だけ出す。未選択なら null。
 */
private fun folderLabel(treeUri: String): String? {
    if (treeUri.isEmpty()) return null
    val decoded = Uri.decode(treeUri.substringAfterLast("/"))
    return decoded.substringAfterLast(':').ifEmpty { decoded }
}

/**
 * 自分で作るキー配列 (0.8.408〜0.8.411・段階 2〜4 + 既定サイズ改定)。
 *
 * 段階 3 の JSON 全量編集に加え、段階 4 では見た形のプレビューからキーを選ぶ GUI を追加。
 * 段・幅・分割・各ジェスチャのアクション列を触れ、レイヤー等の高度な項目は JSON で編集する。
 * 両モードは同じ下書きを共有し、保存時に構造検証と「逃げ場」の警告を通す。
 *
 * 文字・数字・記号・矢印は既定プリセットから [KeyWidth.Auto]。複製時は旧プリセット等に残る
 * `Fixed(1.0)` も [asTemplate] が Auto へ読み替え、1 枠を広げると残りが均等に縮む。
 */
@Composable
private fun KeyLayoutSection(
    settings: AppSettings.Snapshot,
    session: TerminalSession,
    onEditLayout: (String) -> Unit,
) {
    val context = LocalContext.current
    val layouts = remember(settings.keyboardLayoutsJson) {
        KeyLayoutJson.listFromJsonString(settings.keyboardLayoutsJson)
    }
    val newName = stringResource(R.string.settings_key_layout_new_name)
    val newKanaName = stringResource(R.string.settings_key_layout_new_kana_name)
    val newNumberName = stringResource(R.string.settings_key_layout_new_number_name)
    val newRomajiName = stringResource(R.string.settings_key_layout_new_romaji_name)
    val copyName = stringResource(R.string.settings_key_layout_copy_name)
    val builtinKanaLabel = stringResource(R.string.settings_keyboard_face_builtin_kana)
    val builtinAsciiLabel = stringResource(R.string.settings_keyboard_face_builtin_ascii)
    val builtinAsciiSimpleLabel = stringResource(R.string.settings_keyboard_face_builtin_ascii_simple)
    val builtinNumberLabel = stringResource(R.string.settings_keyboard_face_builtin_number)
    val builtinRomajiLabel = stringResource(R.string.settings_keyboard_face_builtin_romaji)
    val editedLabel = stringResource(R.string.settings_keyboard_face_edited)
    var keyboardTestText by remember { mutableStateOf("") }
    // 一覧の「削除」で確認を待っている自作配列 (1.0.142)。
    var deletePending by remember { mutableStateOf<KeyLayout?>(null) }
    val legacyKanaAvailable = LocaleHelper.language(context) == LocaleHelper.LANG_JA
    val faceEntries = remember(settings.keyboardFaceOrder, layouts) {
        KeyboardFaceConfig.allEntries(settings.keyboardFaceOrder, layouts)
    }
    val enabledFaceIds = remember(
        settings.keyboardFaceEnabledIds,
        faceEntries,
        settings.keyboardNumberFace,
        settings.keyboardLayoutActiveId,
        legacyKanaAvailable,
    ) {
        KeyboardFaceConfig.enabledIds(
            enabledValue = settings.keyboardFaceEnabledIds,
            entries = faceEntries,
            legacyNumberEnabled = settings.keyboardNumberFace,
            legacyActiveLayoutId = settings.keyboardLayoutActiveId,
            legacyKanaAvailable = legacyKanaAvailable,
        )
    }
    fun saveFaceConfig(entries: List<KeyboardFaceEntry>, enabled: Set<String>) {
        val known = entries.mapTo(HashSet()) { it.id }
        val safeEnabled = enabled.filterTo(LinkedHashSet()) { it in known }
        if (safeEnabled.isEmpty()) entries.firstOrNull()?.let { safeEnabled += it.id }
        session.setKeyboardFaceOrder(KeyboardFaceConfig.encodeOrder(entries))
        session.setKeyboardFaceEnabledIds(KeyboardFaceConfig.encodeEnabled(entries, safeEnabled))
    }

    fun duplicate(source: KeyLayout, baseName: String) {
        val copy = source.withEditorDefaults().asTemplate(
            id = newKeyLayoutId(layouts),
            name = uniqueKeyLayoutName(layouts, baseName),
        )
        session.setKeyboardLayoutsJson(KeyLayoutJson.toJsonString(layouts.upsertLayout(copy)))
        session.setKeyboardLayoutActiveId(copy.id)
        val copyFace = KeyboardFaceEntry.custom(copy)
        saveFaceConfig(faceEntries + copyFace, enabledFaceIds + copyFace.id)
        // 複製した直後に同じ流れで編集へ入る。DataStore の反映後に editingLayout が見つかり、
        // 固定エディタへ切り替わる。
        onEditLayout(copy.id)
    }

    fun asciiSource(compact: Boolean): KeyLayout {
        val main = asciiKeyLayout(
            compact = compact,
            hasFaceKey = true,
            symbols = false,
            fourWayFlick = !compact,
        )
        val symbols = asciiKeyLayout(
            compact = compact,
            hasFaceKey = true,
            symbols = true,
            fourWayFlick = !compact,
        )
        return main.copy(symbolRows = symbols.rows)
    }

    Section(title = stringResource(R.string.settings_section_key_layout)) {
        Text(
            text = stringResource(R.string.settings_key_layout_desc),
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = stringResource(R.string.settings_keyboard_faces_title),
            color = ZtsTextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = stringResource(R.string.settings_keyboard_faces_desc),
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
        )
        faceEntries.forEachIndexed { index, entry ->
            val label = entry.customLayout?.takeUnless { entry.isBuiltin }?.let { layout ->
                val target = when (entry.face) {
                    KeyboardFace.KANA -> "あ"
                    KeyboardFace.ASCII -> if (layout.styleId == KeyboardStyle.COMPACT.id) "ABC-S" else "ABC"
                    KeyboardFace.NUMBER -> "12"
                    KeyboardFace.ROMAJI -> "あa"
                }
                "★ ${layout.name.ifBlank { layout.id }}  [$target]"
            } ?: (if (entry.id == KeyboardFaceEntry.BUILTIN_ASCII_SIMPLE_ID) {
                builtinAsciiSimpleLabel
            } else when (entry.face) {
                KeyboardFace.KANA -> builtinKanaLabel
                KeyboardFace.ASCII -> builtinAsciiLabel
                KeyboardFace.NUMBER -> builtinNumberLabel
                KeyboardFace.ROMAJI -> builtinRomajiLabel
            }).let { if (entry.isEditedBuiltin) editedLabel.format(it) else it }
            FaceOrderRow(
                label = label,
                enabled = entry.id in enabledFaceIds,
                canDisable = enabledFaceIds.size > 1 || entry.id !in enabledFaceIds,
                canMoveUp = index > 0,
                canMoveDown = index < faceEntries.lastIndex,
                canEdit = true,
                onEnabledChange = { enable ->
                    val changed = LinkedHashSet(enabledFaceIds)
                    if (enable) changed += entry.id else if (changed.size > 1) changed -= entry.id
                    saveFaceConfig(faceEntries, changed)
                },
                onMove = { delta ->
                    val to = index + delta
                    if (to in faceEntries.indices) {
                        val changed = faceEntries.toMutableList()
                        val moving = changed.removeAt(index)
                        changed.add(to, moving)
                        saveFaceConfig(changed, enabledFaceIds)
                    }
                },
                onDuplicate = {
                    when {
                        entry.customLayout != null -> duplicate(entry.customLayout, copyName)
                        entry.id == KeyboardFaceEntry.BUILTIN_ASCII_SIMPLE_ID ->
                            duplicate(asciiSource(compact = true), newName)
                        entry.face == KeyboardFace.KANA -> duplicate(japaneseKeyLayout(), newKanaName)
                        entry.face == KeyboardFace.NUMBER -> duplicate(numberKeyLayout(), newNumberName)
                        entry.face == KeyboardFace.ROMAJI -> duplicate(
                            romajiKeyLayout(hasFaceKey = true).copy(
                                symbolRows = romajiKeyLayout(hasFaceKey = true, symbols = true).rows,
                            ),
                            newRomajiName,
                        )
                        else -> duplicate(asciiSource(compact = false), newName)
                    }
                },
                // 内蔵の面もそのまま編集できる (1.2.62)。id は内蔵面の id のまま。
                onEdit = { onEditLayout(entry.customLayout?.id ?: entry.id) },
                // 複製したもの (自作の面) だけ消せる。内蔵の面には出さない (1.0.142)。編集した内蔵面も同じ。
                onDelete = entry.customLayout?.takeUnless { entry.isBuiltin }?.let { layout -> { deletePending = layout } },
            )
        }
        deletePending?.let { layout ->
            com.zerotoship.z2term.ui.components.ConfirmDialog(
                title = stringResource(R.string.settings_key_layout_delete_confirm_title),
                message = stringResource(
                    R.string.settings_key_layout_delete_confirm_msg,
                    layout.name.ifBlank { layout.id },
                ),
                confirmLabel = stringResource(R.string.settings_key_layout_delete_action),
                confirmColor = ZtsError,
                onConfirm = {
                    deletePending = null
                    deleteCustomKeyLayout(settings, session, context, layout.id)
                },
                onCancel = { deletePending = null },
            )
        }
        Text(
            text = stringResource(
                R.string.settings_keyboard_faces_preview,
                faceEntries.filter { it.id in enabledFaceIds }.joinToString(" → ") { it.switchLabel },
            ),
            color = ZtsGreen,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
        )
        ToggleField(
            title = stringResource(R.string.settings_special_key_bar),
            description = stringResource(R.string.settings_special_key_bar_desc),
            checked = settings.specialKeyBar,
            onChange = { session.setSpecialKeyBar(it) },
        )
        ActionButton(
            label = stringResource(R.string.settings_key_layout_edit_action),
            onClick = { onEditLayout(SPECIAL_KEY_LAYOUT_ID) },
        )
        TextField(
            title = stringResource(R.string.settings_keyboard_test_title),
            placeholder = stringResource(R.string.settings_keyboard_test_placeholder),
            value = keyboardTestText,
            onChange = { keyboardTestText = it },
        )
        Text(
            text = stringResource(R.string.settings_keyboard_test_desc),
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
        )
    }

}

/**
 * 自作のキー配列 (面) を 1 つ消す。編集画面の「この配列を削除」と、設定の面の一覧の「削除」
 * (1.0.142) が同じ手順を通る。面の並び・ON/OFF・旧来の「使用中の配列」も一緒に直す。
 */
private fun deleteCustomKeyLayout(
    settings: AppSettings.Snapshot,
    session: TerminalSession,
    context: android.content.Context,
    id: String,
) {
    val latest = KeyLayoutJson.listFromJsonString(settings.keyboardLayoutsJson)
    val remaining = latest.removeLayout(id)
    val entries = KeyboardFaceConfig.allEntries(settings.keyboardFaceOrder, remaining)
    val enabled = KeyboardFaceConfig.enabledIds(
        enabledValue = settings.keyboardFaceEnabledIds,
        entries = entries,
        legacyNumberEnabled = settings.keyboardNumberFace,
        legacyActiveLayoutId = nextActiveAfterRemove(settings.keyboardLayoutActiveId, id),
        legacyKanaAvailable = LocaleHelper.language(context) == LocaleHelper.LANG_JA,
    )
    session.setKeyboardLayoutActiveId(nextActiveAfterRemove(settings.keyboardLayoutActiveId, id))
    session.setKeyboardLayoutsJson(KeyLayoutJson.toJsonString(remaining))
    session.setKeyboardFaceOrder(KeyboardFaceConfig.encodeOrder(entries))
    session.setKeyboardFaceEnabledIds(KeyboardFaceConfig.encodeEnabled(entries, enabled))
}

@Composable
private fun FaceOrderRow(
    label: String,
    enabled: Boolean,
    canDisable: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    canEdit: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onMove: (Int) -> Unit,
    onDuplicate: () -> Unit,
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ZtsBgCard, RoundedCornerShape(8.dp))
            .border(1.dp, ZtsBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                modifier = Modifier.weight(1f),
                color = if (enabled) ZtsTextPrimary else ZtsTextSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Switch(
                checked = enabled,
                onCheckedChange = if (canDisable) onEnabledChange else null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.Black,
                    checkedTrackColor = ZtsGreen,
                    uncheckedThumbColor = ZtsTextSecondary,
                    uncheckedTrackColor = ZtsBgSecondary,
                    uncheckedBorderColor = ZtsBorder,
                ),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FaceMoveButton("↑", canMoveUp) { onMove(-1) }
            FaceMoveButton("↓", canMoveDown) { onMove(1) }
            FaceRowAction(
                label = stringResource(R.string.settings_key_layout_duplicate_action),
                modifier = Modifier.weight(1f),
                enabled = true,
                onClick = onDuplicate,
            )
            FaceRowAction(
                label = stringResource(R.string.settings_key_layout_edit_action),
                modifier = Modifier.weight(1f),
                enabled = canEdit,
                onClick = { onEdit?.invoke() },
            )
            if (onDelete != null) FaceRowAction(
                label = stringResource(R.string.settings_key_layout_delete_action),
                modifier = Modifier.weight(1f),
                enabled = true,
                danger = true,
                onClick = onDelete,
            )
        }
    }
}

@Composable
private fun FaceRowAction(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .background(ZtsBgSecondary, RoundedCornerShape(6.dp))
            .border(1.dp, if (danger) ZtsError else ZtsBorder, RoundedCornerShape(6.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .alpha(if (enabled) 1f else 0.35f)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = when {
                !enabled -> ZtsTextSecondary
                danger -> ZtsError
                else -> ZtsTextPrimary
            },
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun FaceMoveButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .background(ZtsBgSecondary, RoundedCornerShape(6.dp))
            .border(1.dp, ZtsBorder, RoundedCornerShape(6.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .alpha(if (enabled) 1f else 0.35f)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = ZtsGreen,
            fontSize = 14.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * 使い方 (Tips) — **画面に出ていない操作**を並べる読み物 (0.8.399)。
 *
 * ⛔ **持っていない機能を書かない。** 1 つでも「書いてあるのに効かない」があると Tips 全体が
 * 信用されなくなる (「Ctrl+T でスクロール」は z2term の機能ではないので載せていない)。
 * ⛔ ここに設定 (トグル) を混ぜない。読み物として上から読めることに価値がある。
 *
 * 見た目は他の設定セクションと同じ [Section] を使う。Tips だけ別の意匠にすると、
 * 設定の中に別のアプリが挟まったように見える。
 */
/**
 * アプリロックの猶予 (秒) → 画面の文言。
 *
 * ⚠ **秒数を組み立てて表示しない** (`"%d秒後"`)。「すぐ」と「起動時だけ」は秒では
 * 言い表せず、数字で出すと 0 秒・-1 秒という意味の分からない選択肢になる。
 */
@StringRes
private fun appLockGraceLabel(sec: Int): Int = when (sec) {
    AppSettings.APP_LOCK_GRACE_IMMEDIATE -> R.string.settings_app_lock_grace_0
    60 -> R.string.settings_app_lock_grace_60
    300 -> R.string.settings_app_lock_grace_300
    AppSettings.APP_LOCK_GRACE_LAUNCH_ONLY -> R.string.settings_app_lock_grace_launch
    else -> R.string.settings_app_lock_grace_30
}

@Composable
private fun TipsSection() {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        TipGroup(R.string.tip_group_toolbar) {
            TipLine(R.string.tip_toolbar_paste)
            TipLine(R.string.tip_toolbar_brightness)
            TipLine(R.string.tip_toolbar_log)
            TipLine(R.string.tip_toolbar_kb_hide)
            TipLine(R.string.tip_toolbar_kb_size)
        }
        TipGroup(R.string.tip_group_tabs) {
            TipLine(R.string.tip_tab_close)
            TipLine(R.string.tip_tab_rename)
            TipLine(R.string.tip_tab_reorder)
            TipLine(R.string.tip_tab_pinch)
            TipLine(R.string.tip_tab_os)
        }
        TipGroup(R.string.tip_group_split) {
            TipLine(R.string.tip_split_gui)
            TipLine(R.string.tip_split_broadcast)
            TipNote(R.string.tip_split_broadcast_note)
        }
        TipGroup(R.string.tip_group_keyboard) {
            TipLine(R.string.tip_key_esc)
            TipLine(R.string.tip_key_backspace)
            TipLine(R.string.tip_key_voice)
            TipNote(R.string.tip_key_voice_note)
        }
        TipGroup(R.string.tip_group_macro) {
            TipLine(R.string.tip_macro_bar)
            TipLine(R.string.tip_macro_human)
            TipLine(R.string.tip_edge_settings)
        }
        TipGroup(R.string.tip_group_terminal) {
            TipLine(R.string.tip_term_select)
            TipLine(R.string.tip_term_commands)
            TipLine(R.string.tip_term_gui_clean)
            TipLine(R.string.tip_term_ai)
        }
    }
}

/** 小技のまとまり (1.2.144)。項目が増えて 1 件ずつの見出しでは探しにくくなったので、場所ごとにまとめる。 */
@Composable
private fun TipGroup(@StringRes titleRes: Int, lines: @Composable () -> Unit) {
    Section(title = stringResource(titleRes)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { lines() }
    }
}

/** 小技 1 行 = 「操作 → 起きること」。操作の側だけ明るくして、目で探せるようにする。 */
@Composable
private fun TipLine(@StringRes textRes: Int) {
    val text = stringResource(textRes)
    val gesture = text.substringBefore('→', "")
    Text(
        text = androidx.compose.ui.text.buildAnnotatedString {
            append(text)
            addStyle(androidx.compose.ui.text.SpanStyle(color = ZtsTextPrimary), 0, gesture.length)
        },
        color = ZtsTextSecondary,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        fontFamily = FontFamily.Monospace
    )
}

/** すぐ上の行の注意。 */
@Composable
private fun TipNote(@StringRes textRes: Int) {
    Text(
        text = stringResource(textRes),
        color = ZtsTextSecondary,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier.padding(start = 12.dp)
    )
}

/**
 * 見出しを押して開け閉めできる枠 (1.0.117、日本語入力)。中の [Section] は左の線で枠の中と分かるようにする。
 * [initiallyOpen] が変わったら (面の ON/OFF)、開け閉めもそれに合わせ直す。閉じている間は [foldedNote] を出す。
 */
@Composable
internal fun FoldableGroup(title: String, foldedNote: String, initiallyOpen: Boolean, content: @Composable () -> Unit) {
    var open by remember(initiallyOpen) { mutableStateOf(initiallyOpen) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text(
                text = if (open) "▾" else "▸",
                color = ZtsGreen,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = title,
                color = ZtsTextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace
            )
        }
        if (open) {
            Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(ZtsBorder)
                )
                Column(
                    modifier = Modifier.padding(start = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) { content() }
            }
        } else {
            Text(
                text = foldedNote,
                color = ZtsTextSecondary,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(14.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(ZtsGreen.copy(alpha = 0.75f))
            )
            Text(
                text = title,
                color = ZtsTextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace
            )
        }
        content()
    }
}

@Composable
private fun ThemeChipRow(
    themes: List<TerminalTheme>,
    selectedName: String,
    onSelect: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        themes.forEach { theme ->
            ThemeChip(
                theme = theme,
                selected = theme.name == selectedName,
                onClick = { onSelect(theme.name) }
            )
        }
    }
}

@Composable
private fun ThemeChip(
    theme: TerminalTheme,
    selected: Boolean,
    onClick: () -> Unit
) {
    val border = if (selected) ZtsGreen else ZtsBorder
    val bg = if (selected) ZtsGreen.copy(alpha = 0.12f) else ZtsBgCard
    val fg = if (selected) ZtsGreen else ZtsTextPrimary
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Text(
            text = theme.name,
            color = fg,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
        )
        // 代表色 6 色 (bg, fg, red, green, blue, yellow)
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(3.dp))
                .border(1.dp, ZtsBorder, RoundedCornerShape(3.dp)),
            horizontalArrangement = Arrangement.Start
        ) {
            ThemeSwatch(Color(theme.background))
            ThemeSwatch(Color(theme.foreground))
            ThemeSwatch(Color(theme.red))
            ThemeSwatch(Color(theme.green))
            ThemeSwatch(Color(theme.blue))
            ThemeSwatch(Color(theme.yellow))
        }
    }
}

@Composable
private fun ThemeSwatch(color: Color) {
    Box(
        modifier = Modifier
            .size(width = 14.dp, height = 12.dp)
            .background(color)
    )
}

/** フォントファイルを取り込むボタン。取り込めたら [onImported] に fontId を渡す (端末用・キーボード用で共通)。 */
@Composable
private fun FontImportButton(onImported: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fontPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) scope.launch {
            // ⚠ 読めなかったときも黙らずに伝える (入ったつもりで表示が変わらないと
            // 原因を追えない)。取り込めたらそのまま選ぶ。
            val msg = when (val r = UserFonts.import(context, uri)) {
                is UserFonts.ImportResult.Success -> {
                    onImported(r.option.id)
                    context.getString(R.string.settings_font_imported, r.option.displayName)
                }
                UserFonts.ImportResult.TooLarge ->
                    context.getString(R.string.settings_font_too_large)
                UserFonts.ImportResult.NotAFont ->
                    context.getString(R.string.settings_font_not_a_font)
                is UserFonts.ImportResult.Failed ->
                    context.getString(R.string.settings_user_dict_failed, r.message)
            }
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }
    ActionButton(
        label = stringResource(R.string.settings_font_import),
        // ⚠ MIME は絞らない。フォントに決まった MIME を返さない provider が多く、
        // font/* だけだと選べないファイルが出る。中身は取り込み時に確かめる。
        onClick = { runCatching { fontPicker.launch(arrayOf("*/*")) } }
    )
}

/**
 * キーボードのフォント (1.2.174)。端末のフォントとは別に選ぶ。
 * 取り込んだフォントは端末と共通で、消すのは「フォントファミリー」の側。
 */
@Composable
private fun KeyboardFontSection(selectedId: String, onSelect: (String) -> Unit) {
    val context = LocalContext.current
    val userFonts by UserFonts.options.collectAsState()
    LaunchedEffect(Unit) { UserFonts.reload(context) }
    Section(title = stringResource(R.string.settings_keyboard_font)) {
        FontChipRow(
            options = TerminalFontOptions.ALL + userFonts,
            selectedId = selectedId,
            isAvailable = { TerminalFontOptions.isAvailable(context, it) },
            onSelect = onSelect
        )
        FontImportButton(onImported = onSelect)
        Text(
            text = stringResource(R.string.settings_keyboard_font_desc),
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun FontChipRow(
    options: List<TerminalFontOption>,
    selectedId: String,
    isAvailable: (TerminalFontOption) -> Boolean,
    onSelect: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        options.forEach { opt ->
            FontChip(
                option = opt,
                available = isAvailable(opt),
                selected = opt.id == selectedId,
                onClick = { onSelect(opt.id) }
            )
        }
    }
}

@Composable
private fun FontChip(
    option: TerminalFontOption,
    available: Boolean,
    selected: Boolean,
    onClick: () -> Unit
) {
    val border = when {
        selected -> ZtsGreen
        !available -> ZtsBorder
        else -> ZtsBorder
    }
    val bg = if (selected) ZtsGreen.copy(alpha = 0.12f) else ZtsBgCard
    val fg = when {
        !available -> ZtsTextSecondary.copy(alpha = 0.5f)
        selected -> ZtsGreen
        else -> ZtsTextPrimary
    }
    val fontFamily = if (available) rememberTerminalFontFamily(option) else FontFamily.Monospace
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .let { if (available) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Text(
            text = option.displayName + if (!available) " (未配置)" else "",
            color = fg,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
        )
        // 実フォントでサンプル表示。digit と紛らわしい文字 (0/O, 1/l/I) を並べる
        Text(
            text = "Aa Bb 0Oo 1Il",
            color = if (available) ZtsTextPrimary else ZtsTextSecondary.copy(alpha = 0.4f),
            fontSize = 14.sp,
            fontFamily = fontFamily
        )
    }
}

@Composable
internal fun ChipRow(
    options: List<String>,
    selected: String,
    labels: Map<String, String> = emptyMap(),
    enabled: Map<String, Boolean> = emptyMap(),
    onSelect: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        options.forEach { opt ->
            val active = (opt == selected)
            val isEnabled = enabled[opt] != false
            val display = labels[opt] ?: opt
            val bg = if (active) ZtsGreen.copy(alpha = 0.18f) else ZtsBgCard
            val border = if (active) ZtsGreen else ZtsBorder
            val fg = when {
                !isEnabled -> ZtsTextSecondary.copy(alpha = 0.5f)
                active -> ZtsGreen
                else -> ZtsTextPrimary
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(bg)
                    .border(1.dp, border, RoundedCornerShape(8.dp))
                    .let { if (isEnabled) it.clickable { onSelect(opt) } else it }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = display,
                    color = fg,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal
                )
            }
        }
    }
}

@Composable
internal fun SliderField(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    valueLabel: (Float) -> String,
    onChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                color = ZtsTextSecondary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = valueLabel(value),
                color = ZtsGreen,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium
            )
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = ZtsGreen,
                activeTrackColor = ZtsGreen,
                inactiveTrackColor = ZtsBorder
            )
        )
    }
}

/**
 * ツールバーに出すボタンを選ぶ行 (要望: ボタンが増えても各自で減らせるように)。
 *
 * 実際のツールバーと同じ見た目のチップを並べ、**タップで出す / 隠すを切り替える**。
 * 出しているものは緑で点灯、隠しているものは暗く落として一目で分かるようにする。
 * ⚙ 設定は隠すと設定画面へ戻れなくなるので切り替えられない (押しても変わらない)。
 *
 * **長押ししてから左右にドラッグすると並べ替えられる** (0.8.509・要望)。端末画面でボタンを
 * 直接掴むのと同じ作法・同じ保存先 ([com.zerotoship.z2term.settings.AppSettings.Data.toolbarOrder])
 * で、ここには**端末タブと GUI タブの両方のボタン**が出るので、どちらのタブを開いていなくても
 * 既定の並びを決められる。⚙ はツールバーで右端固定なので、ここでも列の最後に置いたまま動かさない。
 */
@Composable
private fun ToolbarVisibilityRow(
    hidden: String,
    savedOrder: String,
    onToggle: (String) -> Unit,
    onReorder: (String) -> Unit,
) {
    val hiddenIds = ToolbarButtons.parseHidden(hidden)
    // 並べ替えの対象は ⚙ 以外の全ボタン。⚙ は右端固定なので列の最後に別で置く。
    val movable = remember { ToolbarButtons.CATALOG.filter { it.id != ToolbarButtons.SETTINGS } }
    val fixed = remember { ToolbarButtons.CATALOG.filter { it.id == ToolbarButtons.SETTINGS } }
    val allIds = remember(movable) { movable.map { it.id } }
    val specById = remember(movable) { movable.associateBy { it.id } }
    // ⭐ **スクロール領域を並べ替えにも渡す**。ボタンは 10 個あって一度に 6 個ほどしか見えないので、
    // これが無いと**見えている範囲より先へは運べない** (指を画面の外へは動かせないため)。
    // 端に寄せている間は自動でスクロールし、そのぶん順番も進む。
    val chipScroll = rememberScrollState()
    val reorder = rememberReorderState(spacing = 8.dp, vertical = false, scrollState = chipScroll) { order ->
        // ここでは隠しているボタンも全部出しているので、この並びがそのまま全体の並びになる。
        onReorder(ToolbarButtons.normalizeOrder(savedOrder, allIds, emptySet(), order))
    }
    reorder.sync(ToolbarButtons.mergeOrder(ToolbarButtons.parseOrder(savedOrder), allIds))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(chipScroll),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // ⛔ **`key(id)` を `forEach` の直下に置くこと**（0.8.511 で修正）。
        // `if (…) { key(id) { … } }` のように条件分岐を外側に挟むと、key の移動は
        // **その分岐グループの中でしか起きない**ので、並べ替えで順序が変わるたびにチップが
        // 破棄されて作り直される。作り直された瞬間に進行中の pointerInput が消えるため、
        // **1 個入れ替えたところでドラッグが切れて終わる** — 「一気に運べない・1 個ずつしか
        // 動かない」の正体だった (タブの並べ替えにも同じ注意書きがある)。
        reorder.order.forEach { id ->
            key(id) {
                val spec = specById[id]
                if (spec != null) {
                    ToolbarPickerChip(
                        spec = spec,
                        shown = spec.id !in hiddenIds,
                        onToggle = { onToggle(spec.id) },
                        modifier = Modifier
                            .reorderItem(reorder, id)
                            .reorderLongPressHandle(reorder, id)
                    )
                }
            }
        }
        fixed.forEach { spec ->
            key(spec.id) { ToolbarPickerChip(spec = spec, shown = true, onToggle = null) }
        }
    }
}

/**
 * [ToolbarVisibilityRow] の 1 チップ (アイコン + 説明)。
 *
 * [onToggle] が null、または隠せないボタン ([ToolbarButtonSpec.canHide] = false) は押しても
 * 変わらない。並べ替え用の modifier は呼び出し側から渡す (⚙ には付けない)。
 */
@Composable
private fun ToolbarPickerChip(
    spec: ToolbarButtonSpec,
    shown: Boolean,
    onToggle: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val bg = when {
        !spec.canHide -> ZtsBgCard
        shown -> ZtsGreen
        else -> ZtsBgCard.copy(alpha = 0.35f)
    }
    val fg = when {
        !spec.canHide -> ZtsTextSecondary
        shown -> Color.Black
        else -> ZtsTextSecondary.copy(alpha = 0.4f)
    }
    val border = when {
        !spec.canHide -> ZtsBorder
        shown -> ZtsGreen
        else -> ZtsBorder.copy(alpha = 0.35f)
    }
    Column(
        modifier = modifier.width(64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(bg)
                .border(1.dp, border, RoundedCornerShape(6.dp))
                .then(
                    if (spec.canHide && onToggle != null) Modifier.clickable { onToggle() } else Modifier
                )
                .padding(horizontal = 10.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = spec.icon,
                color = fg,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        Text(
            text = stringResource(spec.labelRes),
            color = if (shown) ZtsTextPrimary else ZtsTextSecondary,
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        // 隠せないボタンは理由を短く添える (押しても反応しないのを不具合と思わせない)。
        if (!spec.canHide) {
            Text(
                text = stringResource(R.string.settings_toolbar_always),
                color = ZtsTextSecondary,
                fontSize = 8.sp,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun ToggleField(
    title: String,
    description: String? = null,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    /** true の間はトグル不可にして薄く見せ、タップは [onLockedTap] へ回す (ツールバーの dimmed と同じ扱い)。 */
    locked: Boolean = false,
    onLockedTap: (() -> Unit)? = null,
) {
    val dim = if (locked) 0.5f else 1f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (locked && onLockedTap != null) Modifier.clickable { onLockedTap() } else Modifier
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).alpha(dim)) {
            Text(
                text = title,
                color = ZtsTextPrimary,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace
            )
            if (description != null) {
                Text(
                    text = description,
                    color = ZtsTextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
        Switch(
            checked = checked,
            // ロック中は null にしてスイッチ自身がタップを食わないようにし、行の clickable へ通す。
            onCheckedChange = if (locked) null else onChange,
            modifier = Modifier.alpha(dim),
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

/** 先頭追記のログがこのサイズを超えたら設定画面に注意を出す。 */
private const val LOG_SIZE_WARN_BYTES = 10L * 1024 * 1024

/**
 * ログを目で追うコマンド例。**追記方向で新着が来る場所が逆になる**ので出すコマンドを変える。
 *
 *  - 末尾追記 (新着が下): `tail -f` でそのまま流れる。
 *  - 先頭追記 (新着が上): 新着はファイル末尾に来ないので `tail -f` は永久に何も出さない。
 *    先頭を定期的に出し直す (`watch` + `head`) 形にする。
 *
 * ここはあくまで「中身を目で見る」用。マクロから読むときは形式・追記方向のどちらにも依存しない
 * 差分読み (同梱サンプル参照) を使うこと。
 */
private fun readLogCommand(path: String, prepend: Boolean): String =
    if (prepend) "watch -n 1 head -n 20 $path" else "tail -f $path"

/**
 * 設定画面に載せる「コマンド例」を **タップでクリップボードにコピー** できる形で見せる共通部品。
 *
 * 設定画面の例をターミナルで打ち直すのは端末では手間なので、例を出す箇所はコピーできるようにする。
 * コピー後はトーストで結果を返す (押しても何も起きないように見えるのを避ける)。
 */
@Composable
private fun CopyableCommand(label: String, command: String) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = command,
            color = ZtsGreen,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .background(ZtsBgCard)
                .border(1.dp, ZtsBorder, RoundedCornerShape(4.dp))
                .clickable {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE)
                        as? android.content.ClipboardManager
                    cm?.setPrimaryClip(
                        android.content.ClipData.newPlainText("command", command)
                    )
                    Toast.makeText(
                        context,
                        context.getString(R.string.settings_cmd_copied),
                        Toast.LENGTH_SHORT
                    ).show()
                }
                .padding(horizontal = 8.dp, vertical = 6.dp)
        )
    }
}

/**
 * 「新しいものを先頭に」が ON で、かつログが [LOG_SIZE_WARN_BYTES] を超えたときだけ出す注意書き。
 *
 * 先頭追記は 1 行書くたびにファイル全体を読み直して書き戻すため、肥大するほど 1 件あたりのコストが
 * 増え、最後にはメモリ不足で記録できなくなる (末尾追記はサイズの影響を受けない)。サイズ上限による
 * ローテーションを撤廃した代わりに、危険域に入ったことをユーザーが自分で気付けるようにする。
 *
 * [bytes] は呼び出し側が `remember` で取得する (設定を開いた時点のサイズ。毎コンポーズで stat しない)。
 */
/**
 * 通知・SMS の記録を何日分残すか (1.0.50)。既定は無制限で、選んだときだけ古い記録を消す
 * ([com.zerotoship.z2term.service.LogRetention])。
 */
@Composable
private fun LogKeepDaysField(days: Int, onSelect: (Int) -> Unit) {
    val options = listOf(0, 7, 30, 90, 365).let { if (days in it) it else (it + days).sorted() }
    Text(stringResource(R.string.settings_log_keep_title), color = ZtsTextPrimary, fontSize = 12.sp)
    ChipRow(
        options = options.map { it.toString() },
        selected = days.toString(),
        labels = options.associate { d ->
            d.toString() to (if (d == 0) stringResource(R.string.settings_log_keep_unlimited)
                else stringResource(R.string.settings_log_keep_days, d))
        },
        onSelect = { onSelect(it.toInt()) }
    )
    Text(stringResource(R.string.settings_log_keep_desc), color = ZtsTextSecondary, fontSize = 10.sp)
}

@Composable
private fun LogSizeWarning(bytes: Long, prepend: Boolean, path: String) {
    if (!prepend || bytes < LOG_SIZE_WARN_BYTES) return
    val mb = remember(bytes) { String.format(Locale.US, "%.1f", bytes / 1024.0 / 1024.0) }
    // 周りの補助テキスト (10sp・secondary) と同じ見た目だと注意だと気付けないため、
    // 警告色の枠＋淡い背景で囲み、本文も本文色・12sp で読ませる。
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(ZtsWarning.copy(alpha = 0.12f))
            .border(1.dp, ZtsWarning, RoundedCornerShape(6.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = stringResource(R.string.settings_log_size_warn, mb),
            color = ZtsWarning,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = stringResource(R.string.settings_log_size_warn_desc),
            color = ZtsTextPrimary,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace
        )
        CopyableCommand(
            label = stringResource(R.string.settings_log_size_warn_cmd_label),
            command = ": > $path"
        )
    }
}

/** GUI の画面の大きさを数値で決める欄 (1.2.219)。打っている途中の値で保存しないよう、ボタンで決める。 */
@Composable
private fun GuiCustomSizeFields(current: String, onApply: (String) -> Unit) {
    val sides = (if (current == GuiSize.FIT) GuiSize.DEFAULT else current).split('x')
    var width by remember(current) { mutableStateOf(sides[0]) }
    var height by remember(current) { mutableStateOf(sides[1]) }
    val entered = GuiSize.custom(width, height)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(modifier = Modifier.weight(1f)) {
            TextField(stringResource(R.string.settings_gui_size_width), GuiSize.MIN_SIDE.toString(), width, numeric = true) { width = it }
        }
        Box(modifier = Modifier.weight(1f)) {
            TextField(stringResource(R.string.settings_gui_size_height), GuiSize.MIN_SIDE.toString(), height, numeric = true) { height = it }
        }
    }
    Text(
        text = stringResource(R.string.settings_gui_size_limit, GuiSize.MIN_SIDE, GuiSize.MAX_SIDE, GuiSize.MAX_PIXELS),
        color = if (entered == null) ZtsError else ZtsTextSecondary,
        fontSize = 11.sp
    )
    if (entered != null && entered != current) {
        ActionButton(label = stringResource(R.string.settings_gui_size_apply, entered.replace("x", "×"))) { onApply(entered) }
    }
}

@Composable
private fun TextField(
    title: String,
    placeholder: String,
    value: String,
    /** 合言葉などは初期状態を伏せ字にし、利用者が明示した間だけ表示する。 */
    secret: Boolean = false,
    /** 数字しか入らない欄は数字のキーパッドで開く (0.8.389)。 */
    numeric: Boolean = false,
    onChange: (String) -> Unit
) {
    // draft はローカルに保持し、外部 (プリセット選択等) で value が変わったときだけ同期する。
    // remember(value) にすると、入力→onChange→DataStore 書込→flow 再emit→value 変化 で
    // 毎キーストロークごとに TextFieldValue が作り直されてカーソルが先頭へ飛ぶ (途中編集不可・
    // 文字が逆順に見える) 不具合になるため、自分の編集による value 変化では作り直さない。
    var draft by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    LaunchedEffect(value) {
        if (value != draft.text) {
            draft = TextFieldValue(value, TextRange(value.length))
        }
    }
    var secretVisible by remember(title) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            color = ZtsTextSecondary,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(ZtsBgCard)
                .border(1.dp, ZtsBorder, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(modifier = Modifier.weight(1f)) {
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
                    onValueChange = {
                        draft = it
                        onChange(it.text)
                    },
                    visualTransformation = if (secret && !secretVisible) {
                        PasswordVisualTransformation()
                    } else {
                        VisualTransformation.None
                    },
                    textStyle = TextStyle(
                        color = ZtsTextPrimary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    ),
                    keyboardOptions = if (numeric) {
                        KeyboardOptions(keyboardType = KeyboardType.Number)
                    } else {
                        KeyboardOptions.Default
                    },
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(ZtsGreen),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (secret) {
                ActionButton(
                    label = stringResource(
                        if (secretVisible) R.string.password_hide else R.string.password_show
                    ),
                    onClick = { secretVisible = !secretVisible },
                )
            }
        }
    }
}

@Composable
internal fun ActionButton(
    label: String,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    val border = if (danger) ZtsError else ZtsBorder
    val fg = if (danger) ZtsError else ZtsTextPrimary
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(ZtsBgSecondary)
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace
        )
    }
}

/** ストレージ上に rootfs を持つ OS 1 件分のメタ (削除 UI 用)。使用量は別途 [computeOsSizes] で。 */
private data class InstalledOs(val id: String, val displayName: String)

/**
 * filesDir/distros/<id> 配下に展開済みの OS を **ディレクトリ列挙だけ** で列挙する (使用量は付けない)。
 * これは軽いので合成中 (メインスレッド) に呼んでも問題ない。表示順は名前で安定させ、
 * 後から使用量が判明しても行が並べ替わらないようにする (位置ずれ防止)。
 */
private fun listInstalledOs(context: Context): List<InstalledOs> {
    val distrosDir = java.io.File(context.filesDir, "distros")
    val dirs = distrosDir.listFiles()?.filter { it.isDirectory } ?: return emptyList()
    return dirs.map { dir ->
        InstalledOs(id = dir.name, displayName = DistroSpec.byId(dir.name)?.displayName ?: dir.name)
    }.sortedBy { it.displayName }
}

/**
 * [listInstalledOs] で得た各 OS の rootfs 使用量 (id → bytes) を集計する。
 * symlink は辿らず実ファイルのみ加算する (rootfs 内の循環 symlink で詰まらないように)。
 * ファイル全走査があるので IO スレッドから呼ぶこと。
 */
private fun computeOsSizes(list: List<InstalledOs>, context: Context): Map<String, Long> {
    val distrosDir = java.io.File(context.filesDir, "distros")
    return list.associate { it.id to approxDirSize(java.io.File(distrosDir, it.id)) }
}

private fun approxDirSize(dir: java.io.File): Long {
    var total = 0L
    dir.walkTopDown()
        // symlink のディレクトリには入らない (循環・二重計上を防ぐ)
        .onEnter { !java.nio.file.Files.isSymbolicLink(it.toPath()) }
        .forEach { f ->
            if (f.isFile && !java.nio.file.Files.isSymbolicLink(f.toPath())) total += f.length()
        }
    return total
}


private fun formatStorageSize(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024) "%.1f GB".format(mb / 1024.0) else "%.0f MB".format(mb)
}

/** OS データ削除セクションの 1 行: 名前 + 使用量 + 選択中の印 + 削除ボタン。 */
@Composable
private fun OsDataRow(
    name: String,
    sizeLabel: String,
    isActive: Boolean,
    enabled: Boolean,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                color = ZtsTextPrimary,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = sizeLabel,
                color = ZtsTextSecondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        if (isActive) {
            Text(
                text = stringResource(R.string.settings_delete_os_in_use),
                modifier = Modifier.padding(end = 12.dp),
                color = ZtsTextSecondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(ZtsBgSecondary)
                .border(1.dp, ZtsError, RoundedCornerShape(8.dp))
                .clickable(enabled = enabled, onClick = onDelete)
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_delete_os_button),
                color = if (enabled) ZtsError else ZtsTextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

/**
 * 「日本語変換の精度を上げる」(1.2.13)。後から入れる Mozc の辞書 ([MozcDict]) を入れる・消す。
 * 取りに行っている最中に設定を閉じても続く (状態は [MozcDict.state] が持つ)。
 */
@Composable
private fun MozcDictSection() {
    val context = LocalContext.current
    val dictState by com.zerotoship.z2term.ui.terminal.keyboard.MozcDict.state.collectAsState()
    var confirmRemove by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { com.zerotoship.z2term.ui.terminal.keyboard.MozcDict.refresh(context) }
    fun size(bytes: Long) = android.text.format.Formatter.formatShortFileSize(context, bytes)
    val packSize = size(com.zerotoship.z2term.ui.terminal.keyboard.MozcDict.SIZE)
    Section(title = stringResource(R.string.settings_section_mozc_dict)) {
        Text(
            text = stringResource(R.string.settings_mozc_dict_desc, packSize),
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
        when (val st = dictState) {
            is com.zerotoship.z2term.ui.terminal.keyboard.MozcDict.State.Absent,
            is com.zerotoship.z2term.ui.terminal.keyboard.MozcDict.State.Failed -> {
                if (st is com.zerotoship.z2term.ui.terminal.keyboard.MozcDict.State.Failed) Text(
                    text = stringResource(R.string.settings_mozc_dict_failed, st.message),
                    color = ZtsError,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                ActionButton(label = stringResource(R.string.settings_mozc_dict_install, packSize)) {
                    com.zerotoship.z2term.ui.terminal.keyboard.MozcDict.install(context)
                }
            }
            is com.zerotoship.z2term.ui.terminal.keyboard.MozcDict.State.Downloading -> {
                val pct = if (st.total > 0) ((st.done * 100) / st.total).toInt().coerceIn(0, 100) else 0
                Text(
                    text = stringResource(R.string.settings_mozc_dict_downloading, pct, size(st.done), size(st.total)),
                    color = ZtsTextPrimary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                ActionButton(label = stringResource(R.string.settings_mozc_dict_cancel)) {
                    com.zerotoship.z2term.ui.terminal.keyboard.MozcDict.remove(context)
                }
            }
            is com.zerotoship.z2term.ui.terminal.keyboard.MozcDict.State.Installing -> Text(
                text = stringResource(R.string.settings_mozc_dict_installing),
                color = ZtsTextPrimary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
            is com.zerotoship.z2term.ui.terminal.keyboard.MozcDict.State.Installed -> {
                Text(
                    text = stringResource(R.string.settings_mozc_dict_installed, size(st.bytes)),
                    color = ZtsTextPrimary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                ActionButton(label = stringResource(R.string.settings_mozc_dict_remove), danger = true) {
                    confirmRemove = true
                }
            }
        }
    }
    if (confirmRemove) {
        com.zerotoship.z2term.ui.components.ConfirmDialog(
            title = stringResource(R.string.settings_mozc_dict_remove_title),
            message = stringResource(R.string.settings_mozc_dict_remove_msg),
            confirmLabel = stringResource(R.string.settings_mozc_dict_remove),
            onConfirm = {
                confirmRemove = false
                com.zerotoship.z2term.ui.terminal.keyboard.MozcDict.remove(context)
            },
            onCancel = { confirmRemove = false }
        )
    }
}
