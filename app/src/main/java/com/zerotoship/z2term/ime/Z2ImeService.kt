package com.zerotoship.z2term.ime

import com.zerotoship.z2term.ui.terminal.input.AndroidKeyMapper
import com.zerotoship.z2term.ui.terminal.input.KeyModifiers
import com.zerotoship.z2term.ui.terminal.keyboard.NamedKey
import android.content.ClipDescription
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.inputmethodservice.InputMethodService.Insets
import android.os.SystemClock
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.UnderlineSpan
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.core.view.ViewCompat
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.zerotoship.z2term.R
import com.zerotoship.z2term.clipboard.ClipboardFilePaste
import com.zerotoship.z2term.clipboard.ClipboardHistoryStore
import com.zerotoship.z2term.emulator.resolveTheme
import com.zerotoship.z2term.settings.AppSettings
import com.zerotoship.z2term.settings.CustomThemeStore
import com.zerotoship.z2term.settings.LocaleHelper
import com.zerotoship.z2term.ui.terminal.CandidateBar
import com.zerotoship.z2term.ui.terminal.CandidateBarHeight
import com.zerotoship.z2term.ui.terminal.input.TerminalInputView
import com.zerotoship.z2term.ui.terminal.scaledKeyboardStyle
import com.zerotoship.z2term.ui.terminal.keyboard.ComposingState
import com.zerotoship.z2term.ui.terminal.keyboard.ImeHistoryStore
import com.zerotoship.z2term.ui.terminal.keyboard.KanaKanjiConverter
import com.zerotoship.z2term.ui.terminal.keyboard.KeyboardFaceConfig
import com.zerotoship.z2term.ui.terminal.keyboard.KeyboardFaceEntry
import com.zerotoship.z2term.ui.terminal.keyboard.KeyboardStyle
import com.zerotoship.z2term.ui.terminal.keyboard.KkcConverter
import com.zerotoship.z2term.ui.terminal.keyboard.LocalClipFilePaste
import com.zerotoship.z2term.ui.terminal.keyboard.SegmentConversion
import com.zerotoship.z2term.ui.terminal.keyboard.TerminalKeyboard
import com.zerotoship.z2term.ui.terminal.keyboard.hiraganaToKatakana
import com.zerotoship.z2term.ui.terminal.keyboard.UserDictStore
import com.zerotoship.z2term.ui.terminal.input.isPhysicalKeyboard
import com.zerotoship.z2term.ui.terminal.input.physicalKeyboardConnected
import com.zerotoship.z2term.ui.theme.AppColors
import com.zerotoship.z2term.ui.theme.TerminalFontOptions
import com.zerotoship.z2term.ui.theme.Z2TermTheme
import com.zerotoship.z2term.ui.theme.ZtsBgSecondary
import com.zerotoship.z2term.ui.theme.rememberTerminalFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 内蔵キーボードを **OS の入力メソッド (IME)** として提供するサービス。
 *
 * **なぜ要るか**: 内蔵キーボードは `TerminalKeyboard(onBytes = …)` という形で**端末へバイトを送る
 * 専用部品**として作られていて、アプリ内の入力欄 (スニペット・SSH プロファイル・SFTP・設定…) は
 * すべて OS の IME が相手だった。⚠ 端末では自前のかな漢字変換が使えるのに、同じアプリの中の
 * 入力欄では別のキーボードに切り替わる — 「アプリ内では内蔵キーボードで打てない」という状態。
 *
 * 入力欄ごとに自前描画へ差し替える手 (検索バーがそれ) もあるが、⚠ **それは文字選択・コピペ・
 * カーソル移動・オートフィルまで全部作り直す**ことになり、20 箇所ぶん品質を保てない。IME にすれば
 * **OS のキーボード切替がそのまま「内蔵 / システム」の切替**になり、アプリ内の全入力欄はもちろん
 * 他アプリでも同じキーボードで打てる。
 *
 * **同じ部品を使う**: 描画は端末と同じ [TerminalKeyboard] + [CandidateBar]、変換も同じ
 * [ComposingState] / [KkcConverter]。⚠ 見た目や候補の出方をここで作り分けない — 同じキーボードに
 * 見えなくなるうえ、直す場所が 2 つになる。違うのは**出口だけ** ([ImeKeyTranslator] が端末向けの
 * バイト列を `InputConnection` の操作へ読み替える)。
 *
 * ⚠ **`InputMethodService` は `LifecycleOwner` ではない**ので、`ComposeView` が要求する 3 つの
 * オーナー (lifecycle / ViewModelStore / SavedStateRegistry) を自前で用意して view tree に載せる。
 * ⚠ しかも **`ComposeView` 自身に付けるだけでは足りない** — Compose は窓の**根**から
 * `LifecycleOwner` を探すため ([AbstractComposeView] → windowRecomposer)、入力メソッドの窓
 * (`Dialog`) の decorView にも同じオーナーを載せないと、キーボードが出た瞬間に
 * `ViewTreeLifecycleOwner not found` でアプリごと落ちる ([attachOwners])。
 */
class Z2ImeService : InputMethodService(), LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private lateinit var appSettings: AppSettings

    /**
     * 変換中の状態。**サービスが持つ** — 入力ビューは設定変更などで作り直されるので、
     * Compose 側に持たせると打っている途中のかなが消える。
     *
     * 確定文字はここから直接 `InputConnection` へ渡す。⚠ `commitText` は composing 領域を
     * 置き換える仕様なので、先に `setComposingText` を出していても二重に入らない。
     */
    private val composing = ComposingState(onCommit = { text ->
        currentInputConnection?.commitText(text, 1)
        commitSerial.intValue++
    })

    /**
     * 確定した回数。⚠ 確定してすぐ同じ文字を打ちかけたとき、打ちかけの文字列だけを見ていると
     * 「変わっていない」と判断されて相手の欄へ出ない。数を一緒に見て、確定のたびに出し直す。
     */
    private val commitSerial = mutableIntStateOf(0)

    /** 相手の入力欄に見せる打ちかけ。[focusStart]..[focusEnd] は注目している文節 (無ければ同じ値)。 */
    private data class Inline(val text: String, val focusStart: Int, val focusEnd: Int, val serial: Int)

    private fun inline(): Inline {
        val serial = commitSerial.intValue
        composing.segments?.let { return Inline(it.text, it.focusStart, it.focusEnd, serial) }
        // まだかなになっていないローマ字も見せる (k → か)。PC と同じ。
        val before = composing.textBeforeCursor
        return Inline(before + romaji + composing.text.substring(before.length), 0, 0, serial)
    }

    /** 打ちかけの見た目。下線を付け、注目している文節には色を敷く。 */
    private fun styled(inline: Inline): CharSequence = SpannableString(inline.text).apply {
        val flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE or Spanned.SPAN_COMPOSING
        setSpan(UnderlineSpan(), 0, length, flags)
        if (inline.focusStart < inline.focusEnd) {
            setSpan(BackgroundColorSpan(FOCUSED_SEGMENT_ARGB), inline.focusStart, inline.focusEnd, flags)
        }
    }

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        appSettings = AppSettings(this)
        // 独自テーマは端末画面が読み込む作りなので、キーボードだけ先に使われたときのために
        // ここでも読む (どちらから呼んでも 1 度しか読まない)。
        CustomThemeStore.ensureLoaded(this)
        // ⚠ 入力ビューの中 (Compose) で見ても足りない — 物理キーボードだけで使う人は
        // 入力ビューが 1 度も作られないことがあるので、打鍵を受ける側で設定を追う。
        lifecycleScope.launch {
            appSettings.flow.collect { settings ->
                composing.updatePrediction(settings.imePrediction)
                enabledFaces = KeyboardFaceConfig.enabledEntriesFromJson(
                    orderValue = settings.keyboardFaceOrder,
                    enabledValue = settings.keyboardFaceEnabledIds,
                    layoutsJson = settings.keyboardLayoutsJson,
                    legacyNumberEnabled = settings.keyboardNumberFace,
                    legacyActiveLayoutId = settings.keyboardLayoutActiveId,
                    legacyKanaAvailable = false,
                )
            }
        }
        // 辞書は端末側と同じものを 1 度だけ読む (どちらから先に使っても二重に読まない)。
        lifecycleScope.launch {
            KanaKanjiConverter.ensureLoaded(this@Z2ImeService)
            KkcConverter.ensureLoaded(this@Z2ImeService)
            ImeHistoryStore.ensureLoaded(this@Z2ImeService)
            UserDictStore.ensureLoaded(this@Z2ImeService)
        }
    }

    override fun onCreateInputView(): View {
        // ⚠ 窓の decorView が先。ComposeView だけに付けても Compose は見つけられない (下記)。
        attachOwners(window?.window?.decorView)
        val view = ComposeView(this)
        attachOwners(view)
        // ⚠ Android 15 (targetSdk 35) は**入力メソッドの窓も画面の端まで**広げる。何もしないと
        // キーボードの最下段が 3 ボタンナビゲーションバーの裏に潜り、← ↓ ↑ → や ⏎ が押せない
        // (バーの側が反応して「戻る」等になる)。バーのぶんだけ下に余白を作って持ち上げる。
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            navBarInsetPx.intValue = navBarOverlap(v)
            insets
        }
        // 位置が決まってからでないと重なりは測れない。並びが変わるたびに測り直す
        // (余白は ComposeView の内側に入るので、下端の位置は動かず測り直しても値は変わらない)。
        view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            navBarInsetPx.intValue = navBarOverlap(v)
        }
        inputView = view
        view.setContent { KeyboardContent() }
        return view
    }

    private var inputView: View? = null

    /**
     * 下端に空けるナビゲーションバーぶんの余白 (px)。値は [navBarOverlap] で測る。
     *
     * ⚠ [WindowInsetsCompat.Type.navigationBars] ではなく **tappableElement** を見る —
     * ジェスチャー操作の端末では「バー」は細いハンドルだけでタップを奪わないので 0 が返り、
     * 余計な隙間が空かない。3 ボタン操作のときだけバーの高さぶん持ち上がる。
     */
    private val navBarInsetPx = mutableIntStateOf(0)

    /**
     * 入力ビューの下端が三ボタンのバーと**実際に重なっている**高さ (px)。
     *
     * ⚠ バーの高さをそのまま余白にしてはいけない。入力メソッドの窓がバーの裏まで広がるのは
     * Android 15 以降 (targetSdk 35) だけで、それより前の端末では窓の枠がバーのぶんを先に
     * 避けている。バーの高さを足すと**二重に持ち上がり、三ボタンとキーボードの間に隙間**が
     * できていた (別の端末での利用者報告)。窓の下端からバーの上端までと、ビューの下端の
     * 位置を比べ、はみ出しているぶんだけを返す — どの版でも、どの置き方でも同じ式で合う。
     */
    private fun navBarOverlap(view: View): Int {
        val raw = view.rootWindowInsets ?: return 0
        val bar = WindowInsetsCompat.toWindowInsetsCompat(raw)
            .getInsets(WindowInsetsCompat.Type.tappableElement()).bottom
        if (bar <= 0 || !view.isLaidOut) return 0
        val loc = IntArray(2)
        view.getLocationInWindow(loc)
        val belowView = view.rootView.height - (loc[1] + view.height)
        return (bar - belowView).coerceAtLeast(0)
    }

    /**
     * キーボードを何回目に出したか。⚠ **数そのものに意味は無い** — キーボードのサブツリーを
     * 作り直させるための鍵で、進めた瞬間に中の一時状態が捨てられる ([KeyboardContent])。
     *
     * ⚠ 進めるのは [onWindowHidden] (窓が隠れた = 閉じた)。[onStartInputView] ではない —
     * そちらは**キーボードが出たまま入力欄が変わっただけ**でも呼ばれるので、打っている
     * 最中に面や修飾が飛ぶ。
     */
    private val keyboardSession = mutableIntStateOf(0)

    /**
     * 入力メソッドの窓が隠れた。次に開くときは**素のキーボード**にしたいので鍵を進める。
     *
     * ⚠ ここを直すまで、パッド (絵文字 / 貼り付け) を開いたままキーボードを閉じると
     * **次に開いたときもパッドのまま**だった。入力ビューは使い回されるので、Compose 側の
     * `remember` は閉じただけでは捨てられない。
     */
    override fun onWindowHidden() {
        super.onWindowHidden()
        keyboardSession.intValue++
    }

    /**
     * 窓から今のナビゲーションバー高さを読み直す。
     * リスナー ([onCreateInputView]) が呼ばれないまま入力ビューが出る経路 (窓の作り直し・
     * 操作方法の変更直後) の取りこぼしを埋める。
     */
    private fun refreshNavBarInset() {
        val view = inputView ?: return
        navBarInsetPx.intValue = navBarOverlap(view)
    }

    /**
     * `ComposeView` が要求する 3 つのオーナーを [view] に載せる。
     *
     * ⚠ **`ComposeView` 自身に付けるだけでは動かない。** Compose は composition を作るとき
     * `AbstractComposeView.resolveParentCompositionContext()` → `windowRecomposer` と辿り、
     * **窓の根 (`contentChild`) から** `findViewTreeLifecycleOwner()` を呼ぶ。入力メソッドの窓は
     * `Dialog` (`SoftInputWindow`) なので根は decorView 配下の `parentPanel` になり、その上に
     * オーナーが無いと `IllegalStateException: ViewTreeLifecycleOwner not found` が
     * **メインスレッドの未捕捉例外**として上がる = キーボードが出た瞬間にアプリごと落ちる。
     * 端末セッションも一緒に死ぬので、キーボード切替で選んだだけで作業中の端末が消えていた。
     */
    private fun attachOwners(view: View?) {
        view ?: return
        view.setViewTreeLifecycleOwner(this)
        view.setViewTreeViewModelStoreOwner(this)
        view.setViewTreeSavedStateRegistryOwner(this)
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        // ⚠ 抜き差しに追従させるため、開くたびに見直す (打鍵が来たときにも立てている)。
        hardwareKeyboard.value = physicalKeyboardConnected()
        // ⚠ 外付けが無くなったらかなモードも畳む。画面のキーボードには「かな」の面が別に
        // あり、物理キーボードの都合で決めたモードが残っていると、ツールバーの印だけが嘘になる。
        if (!hardwareKeyboard.value) kanaMode = false
        super.onStartInputView(info, restarting)
        // 画面回転や設定変更で窓ごと作り直されることがある。作り直された decorView には
        // オーナーが付いていないので、出すたびに載せ直す (同じ値の付け直しなので無害)。
        attachOwners(window?.window?.decorView)
        refreshNavBarInset()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        // ⚠ 入力欄が変わったら変換中を捨てる。持ち越すと、前の欄へ打っていたかなが
        // 次の欄に確定されて入る (端末と検索バーで同じ事故を踏んだ)。
        romaji = ""
        composing.reset()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        romaji = ""
        composing.reset()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
        super.onDestroy()
    }

    @Composable
    private fun KeyboardContent() {
        val settings by appSettings.flow.collectAsState(initial = AppSettings.Snapshot())
        val customTheme by CustomThemeStore.theme.collectAsState()
        val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        val style = scaledKeyboardStyle(
            KeyboardStyle.SPACIOUS,
            if (isLandscape) settings.landscapeKeyboardHeightDp else settings.portraitKeyboardHeightDp,
            settings.keyLabelScalePercent,
            rememberTerminalFontFamily(TerminalFontOptions.byId(settings.keyboardFontId)),
        )
        // 配色もアプリで選んだテーマに揃える。⚠ AppColors を更新するのは端末画面なので、
        // アプリを開かずキーボードだけ使うときは既定色のままになる。ここでも当てておく。
        LaunchedEffect(settings.themeName, customTheme) {
            AppColors.applyFrom(resolveTheme(settings.themeName, customTheme))
        }
        // 変換中のかなは**下線付きのプリエディット**として相手の入力欄に見せる。端末では
        // 自前で描いているものを、ここでは OS の仕組み (setComposingText) に任せる。
        MirrorComposingText()
        // 3 ボタンナビゲーションバーのぶんだけ下に余白を足す (背景の内側なので色は続いて見える)。
        val navBarPadding = with(LocalDensity.current) { navBarInsetPx.intValue.toDp() }
        val isJa = LocaleHelper.language(this@Z2ImeService) == LocaleHelper.LANG_JA
        Z2TermTheme {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 候補バーの**席**。中身の有無にかかわらず高さを [CandidateBarHeight] で固定する。
                //
                // ⚠ ここを可変にしてはいけない。入力ビューの高さが変わると入力メソッドの窓が
                // リサイズされ、新しい窓枠がタップを配る側 (システム) に伝わるまでの数フレーム、
                // タップは**古い窓枠**を基準に座標へ直される = 実際に触った位置より候補バーの
                // 高さぶん上のキーが反応する。窓の高さを動かさなければ、この過渡期そのものが
                // 存在しない。候補バーが出てしまえばズレないのも同じ理由 (窓枠が伝わり終えている)。
                //
                // ⚠ 席は**塗らない** (背景を付けない)。候補バーが出ていない間ここは透けて下の
                // アプリが見え、[onComputeInsets] で insets からも外すので、席を確保している
                // ことは画面にも相手アプリのレイアウトにも一切現れない。
                // ⛔ **かなモードの印はここに置かない** (0.8.546・利用者の指摘「左下の
                // 『あ』が見にくい」)。この窓は端末の上に浮くので、席に文字を出すと**端末の
                // 文字と重なる**。モードは端末画面のツールバーの ⌨ が「あ」に変わることで示す
                // ([KanaModeState])。
                Box(modifier = Modifier.fillMaxWidth().height(CandidateBarHeight)) {
                    CandidateBar(composing = composing)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ZtsBgSecondary)
                        .padding(bottom = navBarPadding)
                ) {
                    // ⚠ **物理キーボードがあるときはキーの絵を出さない。** 打つ手はもう指の下に
                    // あるので、画面を占めるだけになる。出すのは候補バー (上の席) だけ。
                    if (!hardwareKeyboard.value) Column(modifier = Modifier.fillMaxWidth().height(style.naturalHeight)) {
                        // ⚠ **開き直したキーボードは素の状態から出す** ([keyboardSession])。
                        // 入力ビューは窓を閉じても壊されずに使い回されるので、キーボードの中の
                        // 一時状態 (パッドの開閉・⇧/CTRL/ALT/?#) が composition ごと生き残り、
                        // 絵文字や貼り付けを開いたまま閉じると**次に開いてもパッドのまま**出ていた。
                        // ⚠ 覚えておきたいのは**面だけ** (`initialFace`)。面は設定に書いてあるので
                        // 作り直しても復元される — 一時状態と永続する状態をここで分けている。
                        key(keyboardSession.intValue) {
                            val faceEntries = remember(
                                settings.keyboardFaceOrder,
                                settings.keyboardFaceEnabledIds,
                                settings.keyboardLayoutsJson,
                                settings.keyboardNumberFace,
                                settings.keyboardLayoutActiveId,
                                isJa,
                            ) {
                                KeyboardFaceConfig.enabledEntriesFromJson(
                                    orderValue = settings.keyboardFaceOrder,
                                    enabledValue = settings.keyboardFaceEnabledIds,
                                    layoutsJson = settings.keyboardLayoutsJson,
                                    legacyNumberEnabled = settings.keyboardNumberFace,
                                    legacyActiveLayoutId = settings.keyboardLayoutActiveId,
                                    legacyKanaAvailable = isJa,
                                )
                            }
                            // 📋 パッドの画像・ファイルは、文字としてではなく**そのもの**を渡す。
                            CompositionLocalProvider(LocalClipFilePaste provides ::pasteClipFiles) {
                                TerminalKeyboard(
                                    onBytes = ::sendBytes,
                                    onKey = ::sendNamedKey,
                                    composing = composing,
                                    style = style,
                                    faceEntries = faceEntries,
                                    initialFaceId = settings.imeFace,
                                    onFaceChange = ::rememberFace,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * 入力メソッドが**画面のどこを占めているか**をシステムへ伝える。
     *
     * 入力ビューの上端には候補バーの席 ([CandidateBarHeight]) が常にあるが、候補バーが出て
     * いない間そこは**透明な空き地**でしかない。既定の実装は入力ビューの上端をそのまま伝える
     * ので、放っておくと空き地のぶんだけ相手アプリが押し上げられ、キーボードの上に使っていない
     * 帯が居座って見える。席のぶんを差し引いて「キーボードの上端から下だけが入力メソッドだ」と
     * 伝えれば、席を確保していることは相手アプリからは見えない。
     *
     * - `contentTopInsets`: 相手アプリがレイアウトを避ける線。
     * - `visibleTopInsets`: 入力メソッドが実際に見えている線。この上のタップは相手アプリへ通る
     *   (既定の `touchableInsets` = `TOUCHABLE_INSETS_VISIBLE`)。空き地を押しても下のアプリが
     *   反応するので、透明な席がタップを食べてしまうことはない。
     *
     * ⚠ ここで返す値は**窓の大きさではない**。insets が変わっても入力メソッドの窓は 1px も
     * 動かない — だから候補バーの出し入れでタップがズレない。それがこの作りの目的。
     */
    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        // 候補バーが出ていれば席は「中身入り」= 入力メソッドの一部。出ていなければ空き地。
        // 予測変換が ON で日本語の面を開いている間は、空でも席ごと入力メソッドの一部にする (1.0.140)。
        // バーが出たり消えたりするたびに、相手のアプリの表示が上下しないように。
        if (composing.showsCandidateBar || composing.reservesCandidateBar) return
        val reserved = (CandidateBarHeight.value * resources.displayMetrics.density).toInt()
        outInsets.contentTopInsets += reserved
        outInsets.visibleTopInsets += reserved
    }

    /**
     * 切替キーで移った面を覚える。次にキーボードが開くときは同じ面で出る。
     *
     * ⚠ **端末画面の内蔵キーボードは覚えない** (常に英字面から始まる)。端末は英字で、
     * 他アプリは日本語で打ち始めることが多く、同じ設定を共有すると片方が必ず外れる。
     */
    private fun rememberFace(faceEntryId: String) {
        lifecycleScope.launch { appSettings.setImeFace(faceEntryId) }
    }

    /** [composing] の変化を `setComposingText` / `finishComposingText` へ流す。 */
    @Composable
    private fun MirrorComposingText() {
        LaunchedEffect(Unit) {
            snapshotFlow { inline() }.collect { shown ->
                val ic = currentInputConnection ?: return@collect
                if (shown.text.isEmpty()) {
                    // ⚠ `finishComposingText` **だけでは打ちかけのかなが確定されてしまう** —
                    // このメソッドは「今の変換中をそのまま残して装飾だけ外す」ものだから。
                    // 変換中が空になるのは (1) ⌫ の左右フリック等で**打ちかけを捨てた**とき、
                    // (2) 確定して commitText した後、の 2 つ。(1) で確定されるのは誤りなので、
                    // **先に空文字で置き換えてから**終える = 相手の欄からも消える。
                    // (2) は commitText の時点で変換中が無くなっているので、空の置き換えは何もしない。
                    ic.setComposingText("", 1)
                    ic.finishComposingText()
                } else {
                    ic.setComposingText(styled(shown), 1)
                }
            }
        }
    }

    // ── 物理キーボードからの日本語入力 (0.8.529) ──────────────────────────────
    //
    // ⛔ **これが無いと、外付けキーボードを繋いだ人は日本語を打てない。** 内蔵キーボードは
    // フリック入力なので「かなが直接入る」前提で作られており、打鍵がアルファベットで届く
    // 物理キーボードには変換の入口がどこにも無かった (利用者の指摘)。
    //
    // ⭐ **新しく書くのはローマ字 → かな ([RomajiKana]) だけ。** 変換・候補・確定・学習は
    // 画面のキーボードと同じ [composing] がそのまま受け持つので、両者の挙動がずれない。

    /**
     * かなモードか。⚠ **既定は OFF** — 端末で使う入力メソッドなので、繋いで最初に打つのは
     * ほぼコマンド。日本語から始まると毎回切り替える手間だけが残る。
     */
    private var kanaMode: Boolean
        get() = KanaModeState.enabled.value
        set(value) = KanaModeState.set(value)

    /** 利用者が自分で ON にしている面 (言語による既定は含めない)。設定を読み終えるまでは空。 */
    @Volatile private var enabledFaces: List<KeyboardFaceEntry> = emptyList()

    /**
     * かなモードへ入れるか ([KeyboardFaceConfig.kanaInputAvailable])。
     * ⚠ 言語は打鍵のたびに見る — アプリの言語は設定 (DataStore) とは別の場所にあり、
     * 切り替えても [enabledFaces] の更新は走らない。
     */
    private val kanaInputAvailable: Boolean
        get() = KeyboardFaceConfig.kanaInputAvailable(
            enabledEntries = enabledFaces,
            appLanguageJapanese = LocaleHelper.language(this) == LocaleHelper.LANG_JA,
        )

    /** まだかなになっていないローマ字 (`k` / `ky` など)。 */
    private var romaji by mutableStateOf("")

    /** 物理キーボードがあるか。⚠ あるときは入力ビューから**キーボード本体を外す**(下記)。 */
    private val hardwareKeyboard = mutableStateOf(false)

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        if (handleHardwareKey(keyCode, event)) true else super.onKeyDown(keyCode, event)

    /**
     * 物理キーの 1 打鍵。入力メソッドが食べたら true。
     *
     * ⚠ **かなモードでないときは何も食べない** — 端末に打つ文字を 1 つでも横取りすると、
     * コマンドが化ける。⚠ Ctrl / Alt / Meta 付きも同じ理由で必ず素通しする (Ctrl+C など)。
     */
    private fun handleHardwareKey(keyCode: Int, event: KeyEvent): Boolean {
        // ⚠ **本当に外付けキーボードから来た打鍵だけを見る** (0.8.548)。⛔ 打鍵が来たら無条件に
        // [hardwareKeyboard] を立てると、端末側のハードキー (指紋センサー等も `KEYBOARD` として
        // 数えられる) が 1 度来ただけで「外付けがある」ことになり、**以後キーの絵が描かれなく
        // なる** = 画面キーボードが空の帯になる。判定は端末画面と同じ [isPhysicalKeyboard]
        // (仮想を除く・`SOURCE_KEYBOARD`・`KEYBOARD_TYPE_ALPHABETIC`) を共有する。
        val device = event.device
        if (device == null ||
            !isPhysicalKeyboard(device.sources, device.keyboardType, device.isVirtual)
        ) return false
        hardwareKeyboard.value = true
        // ⛔ **日本語入力を使わない人の打鍵は 1 つも食べない** ([kanaInputAvailable])。
        // 切り替えキーごと素通しするので、`Shift+Space` はただの空白として相手へ届く。
        // ⚠ かなモードのまま設定で外された場合は、ここで畳んでから素通しする。
        if (!kanaInputAvailable) {
            if (kanaMode) {
                flushRomaji()
                composing.commitAll()
                kanaMode = false
                updateInputViewShown()
                requestHideSelf(0)
            }
            return false
        }
        // 打ちかけがあるときの「変換」キーは、かな・英数の切り替えではなく変換 (PC と同じ・1.2.210)。
        val convertKey = keyCode == KeyEvent.KEYCODE_HENKAN && kanaMode && (composing.isActive || romaji.isNotEmpty())
        if (!convertKey && isKanaToggle(keyCode, event)) {
            flushRomaji()
            composing.commitAll()
            kanaMode = !kanaMode
            updateInputViewShown()
            // ⛔ **切り替えた瞬間に入力メソッドが自分から出る** (0.8.547・利用者の指摘
            // 「英字で立ち上げて Shift+Space すると予測変換が出ない」)。[updateInputViewShown]
            // だけでは窓は開かない — `InputMethodService` は **「相手のアプリからの表示要求 ∧
            // [onEvaluateInputViewShown]」** で出すかを決めており、物理キーボードがあると
            // 相手のアプリは要求を出さない (端末画面も 0.8.527 で `requestKeyboard` を呼ばなく
            // なった)。⇒ **かなモードのまま起動した回だけ候補バーが見え、後から切り替えた回は
            // 1 度も見えない**という形で出ていた。⚠ OFF にしたら引っ込める (要求は自分で
            // 出した以上、自分で取り消さないと残る)。
            if (kanaMode) requestShowSelf(0) else if (hardwareKeyboard.value) requestHideSelf(0)
            return true
        }
        if (!kanaMode) return false
        if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) {
            composing.dismissNextWords()
            return false
        }

        val conversion = composing.segments
        val handled = if (conversion != null) handleSegmentKey(conversion, keyCode, event) else when (keyCode) {
            // 変換。⚠ 何も打っていないときは素の空白として通す。
            // 文全体を文節ごとに変換し、打っている場所の文字をその場で替える (1.2.210・[SegmentConversion])。
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_HENKAN -> whileComposing { composing.startSegments() }
            // 確定。
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> whileComposing { composing.commitAll() }
            KeyEvent.KEYCODE_F6, KeyEvent.KEYCODE_F7 -> whileComposing {
                composing.startSegments()
                composing.segments?.let { it.resize(it.reading.length - it.segments[0].reading.length); kanaForm(it, keyCode) }
            }
            // 変換中は次の候補へ。何も打っていないときは素の Tab として通す (1.2.209)。
            KeyEvent.KEYCODE_TAB -> whileComposing { composing.startSegments() }
            // ⚠ 打ちかけのローマ字が先。"ky" まで打って ⌫ を押したら "k" に戻る。
            KeyEvent.KEYCODE_DEL -> when {
                romaji.isNotEmpty() -> { romaji = romaji.dropLast(1); true }
                else -> composing.backspace()
            }
            KeyEvent.KEYCODE_ESCAPE -> whileComposing(flush = false) { romaji = ""; composing.reset() }
            // 文節の区切りを動かす (画面キーボードの ◀▶ と同じ)。
            KeyEvent.KEYCODE_DPAD_LEFT -> whileComposing(flush = false) { composing.moveCursorLeft() }
            KeyEvent.KEYCODE_DPAD_RIGHT -> whileComposing(flush = false) { composing.moveCursorRight() }
            else -> typeRomaji(event)
        }
        // 素通しした打鍵 (何も打っていないときの Enter・⌫・空白 など) で、次の言葉の予測を閉じる (1.0.139)。
        // 予測変換が ON なら、何も打っていないときの候補に替える (1.0.140)。
        if (!handled) composing.dismissNextWords()
        if (handled) {
            updateInputViewShown()
            // ⚠ 打ちかけがあるのに窓が閉じていると候補を選べない。表示要求は上と同じ理由で
            // 自分で出すしかない (他のアプリへ移って戻ったあとなど、閉じている場合の保険)。
            if (composing.isActive) requestShowSelf(0)
        }
        return handled
    }

    /**
     * 文節ごとの変換の途中の打鍵 (1.2.210)。PC の日本語入力と同じ割り当て。
     * 文字のキーは、いまの形で確定してから次の文を打ち始める。
     */
    private fun handleSegmentKey(conversion: SegmentConversion, keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_HENKAN, KeyEvent.KEYCODE_DPAD_DOWN -> conversion.cycle(1)
            KeyEvent.KEYCODE_TAB -> conversion.cycle(if (event.isShiftPressed) -1 else 1)
            KeyEvent.KEYCODE_DPAD_UP -> conversion.cycle(-1)
            KeyEvent.KEYCODE_DPAD_LEFT -> if (event.isShiftPressed) conversion.resize(-1) else conversion.moveFocus(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (event.isShiftPressed) conversion.resize(1) else conversion.moveFocus(1)
            KeyEvent.KEYCODE_F6, KeyEvent.KEYCODE_F7 -> kanaForm(conversion, keyCode)
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> composing.commitAll()
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_DEL -> composing.cancelSegments()
            else -> {
                if (!RomajiKana.isTypable(event.unicodeChar)) return false
                composing.commitAll()
                return typeRomaji(event)
            }
        }
        return true
    }

    /** 注目している文節を F6 = ひらがな・F7 = カタカナにする。 */
    private fun kanaForm(conversion: SegmentConversion, keyCode: Int) {
        val reading = conversion.segments[conversion.focus].reading
        conversion.replaceFocused(if (keyCode == KeyEvent.KEYCODE_F7) hiraganaToKatakana(reading) else reading)
    }

    /** 文字のキーをローマ字として積む。文字の無いキーは食べない。 */
    private fun typeRomaji(event: KeyEvent): Boolean {
        val code = event.unicodeChar
        // ⚠ Tab やテンキーの Enter にも文字コードがある (制御文字)。文字として積むと、打ちかけに
        // 空白のようなものが混ざり、相手のアプリへキーが届かなくなる (1.2.208 まで)。
        if (!RomajiKana.isTypable(code)) return false
        val result = RomajiKana.feed(romaji, code.toChar())
        romaji = result.pending
        result.kana.forEach { composing.append(it) }
        return true
    }

    /** 打ちかけが何も無ければ食べない (素のキーとして相手へ通す)。 */
    private inline fun whileComposing(flush: Boolean = true, body: () -> Unit): Boolean {
        if (!composing.isActive && romaji.isEmpty()) return false
        if (flush) flushRomaji()
        body()
        return true
    }

    /** 宙に浮いたローマ字をかなへ落とす。⚠ 変換・確定の前に呼ぶ ("kyo" の "ky" を残さない)。 */
    private fun flushRomaji() {
        if (romaji.isEmpty()) return
        RomajiKana.flush(romaji).forEach { composing.append(it) }
        romaji = ""
    }

    /**
     * かな ⇄ 英数の切り替えキー。
     *
     * ⚠ **半角/全角キーが無い配列がある** (英語配列の外付けキーボード) ので、`Shift + Space`
     * も受ける。⛔ `Ctrl + Space` は使わない — 端末で使う組み合わせを入力メソッドが奪うため。
     */
    private fun isKanaToggle(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_ZENKAKU_HANKAKU, KeyEvent.KEYCODE_KANA,
        KeyEvent.KEYCODE_LANGUAGE_SWITCH, KeyEvent.KEYCODE_HENKAN, KeyEvent.KEYCODE_MUHENKAN -> true
        KeyEvent.KEYCODE_SPACE -> event.isShiftPressed
        else -> false
    }

    /**
     * ⚠ 物理キーボードがあると OS は既定で入力ビューを出さない。⛔ しかし**変換中は候補が
     * 見えないと選べない**ので、そのときだけ出す (中身は候補バーだけ・下記)。
     *
     * ⚠ **かなモード中も開けたままにする。** 物理キーボードがあると相手のアプリはキーボードを
     * 要求しないので、変換が始まってから開こうとしても窓が出ず、**候補バーが 1 度も見えない**
     * (0.8.530 でここを変換中だけに絞ったときに踏んだ)。席は塗らないので、開いていても画面には
     * 何も出ない (印を席から外した 0.8.546 以降は、開いていること自体が見えない)。
     */
    override fun onEvaluateInputViewShown(): Boolean =
        composing.isActive || (hardwareKeyboard.value && kanaMode) || super.onEvaluateInputViewShown()

    /**
     * 📋 パッドで選んだ画像・ファイルを、いまの入力欄へ渡す。
     *
     * 相手が受け取れる種類を名乗っていれば (`contentMimeTypes`)、**画像・ファイルそのもの**を
     * 渡す (`commitContent`)。読む許可はその 1 回ぶんだけ相手に付く。
     *
     * ⚠ **名乗っていない入力欄には何も入れない。** クリップボードへ載せ直して「貼り付け」を
     * 押させる手もあるが、受け取れない入力欄はそれを `content://…` という文字にして入れる。
     * 入らなかったことを一言伝えるほうがましである。
     *
     * 相手が自分の端末のときだけは別で、端末に画像は入らないので、ホームに置いて
     * **パス**を入れる (アプリ内のキーボードで貼ったときと同じ結果にする)。
     */
    private fun pasteClipFiles(entry: ClipboardHistoryStore.ClipEntry) {
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo ?: return
        if (info.privateImeOptions == TerminalInputView.TERMINAL_IME_OPTION) {
            lifecycleScope.launch {
                val text = ClipboardFilePaste.terminalText(this@Z2ImeService, entry) ?: return@launch
                currentInputConnection?.commitText(text, 1)
            }
            return
        }
        val accepted = EditorInfoCompat.getContentMimeTypes(info)
        var sent = 0
        for (file in entry.files) {
            if (accepted.none { ClipDescription.compareMimeTypes(file.mime, it) }) continue
            val content = InputContentInfoCompat(
                ClipboardHistoryStore.uriOf(this, file),
                ClipDescription(file.name, arrayOf(file.mime)),
                null
            )
            val ok = runCatching {
                InputConnectionCompat.commitContent(
                    ic, info, content, InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null
                )
            }.getOrDefault(false)
            if (ok) sent++
        }
        if (sent == 0) Toast.makeText(applicationContext, R.string.clip_file_not_accepted, Toast.LENGTH_SHORT).show()
    }

    /** 内蔵キーボードのバイト列を入力欄の操作へ読み替えて流す。 */
    private fun sendBytes(bytes: ByteArray) {
        val ic = currentInputConnection ?: return
        // 自分の端末へは制御コードを捨てず、そのままキー入力として渡す。
        // 確定テキストや貼り付けの経路とは分け、Ctrl+J などの改行変換も避ける。
        if (currentInputEditorInfo?.privateImeOptions == TerminalInputView.TERMINAL_IME_OPTION &&
            bytes.any { (it.toInt() and 0xFF) < 0x20 || it == 0x7F.toByte() }) {
            val data = android.os.Bundle().apply { putByteArray("bytes", bytes) }
            if (ic.performPrivateCommand(TerminalInputView.TERMINAL_KEY_BYTES_ACTION, data)) return
        }
        for (action in ImeKeyTranslator.translate(bytes)) {
            when (action) {
                is ImeKeyAction.Insert -> ic.commitText(action.text, 1)
                // ⚠ 削除は deleteSurroundingText ではなくキーイベントで送る — 範囲選択中は
                // 前者では消えず、「選んでから ⌫」が効かない入力欄になる。
                ImeKeyAction.DeleteBack -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                ImeKeyAction.DeleteWordBack ->
                    deleteBefore(ic, KeyEvent.KEYCODE_W) { ImeKeyTranslator.wordBackLength(it) }
                ImeKeyAction.DeleteToLineStart ->
                    deleteBefore(ic, KeyEvent.KEYCODE_U) { ImeKeyTranslator.toLineStartLength(it) }
                ImeKeyAction.Newline -> sendNewline(ic)
                ImeKeyAction.Tab -> sendDownUpKeyEvents(KeyEvent.KEYCODE_TAB)
            }
        }
    }

    /**
     * キャレット前のテキストを見て、[length] が返す長さだけ消す。
     *
     * ⚠ **相手が端末のときはこの数え方が成り立たない**。端末は編集中の文字列を持たない
     * (`getTextBeforeCursor` が常に空) ので、どの欄でも長さ 0 = 何も起きない、になる。
     * 端末には数えた結果ではなく **[ctrlKeyCode] の Ctrl+キーそのもの**を渡し、どこまで
     * 消すかは shell に決めさせる (内蔵キーボードが Ctrl+W / Ctrl+U を送るのと同じ経路)。
     */
    private fun deleteBefore(ic: InputConnection, ctrlKeyCode: Int, length: (CharSequence) -> Int) {
        if (currentInputEditorInfo?.privateImeOptions == TerminalInputView.TERMINAL_IME_OPTION) {
            sendCtrlKey(ic, ctrlKeyCode)
            return
        }
        lifecycleScope.launch {
            val before = withContext(readText) { ic.getTextBeforeCursor(MAX_LOOKBACK, 0) } ?: return@launch
            if (currentInputConnection !== ic) return@launch
            val n = length(before)
            if (n > 0) ic.deleteSurroundingText(n, 0)
        }
    }

    /**
     * 入力欄の文字を読むためのスレッド (1 本。続けて払っても順に読む)。
     *
     * ⛔ メインスレッドで読まない。このアプリ自身の WebView の入力欄は、答えを作るのに同じ
     * メインスレッドを使う。待っている側がそれを塞ぐので、時間切れ (2 秒) まで固まり、
     * 何も消せずに終わる。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val readText = Dispatchers.IO.limitedParallelism(1)

    /**
     * Ctrl + [keyCode] を押して離すキーイベントを送る。
     *
     * `sendDownUpKeyEvents` は修飾キーを載せられないので自分で組む。端末側は
     * `AndroidKeyMapper.mapKeyEvent` でこれを制御コード (Ctrl+W = 0x17 / Ctrl+U = 0x15) に
     * 直して PTY へ流す。⚠ 端末以外の入力欄へは送らない ([deleteBefore] の判定を通すこと) —
     * アプリによっては Ctrl+W 等に別の割り当てがある。
     */
    private fun sendCtrlKey(ic: InputConnection, keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        val meta = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        fun event(action: Int) = KeyEvent(
            now, now, action, keyCode, 0, meta,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
            KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
        )
        ic.sendKeyEvent(event(KeyEvent.ACTION_DOWN))
        ic.sendKeyEvent(event(KeyEvent.ACTION_UP))
    }

    /**
     * ⏎ の行き先を決める。
     *
     * 1 行の入力欄で改行を入れても何も起きないので、**その欄が求めている動作** (検索・完了・次へ…)
     * を実行する。複数行の欄では素直に改行を入れる。
     */
    private fun sendNewline(ic: InputConnection) {
        val info = currentInputEditorInfo
        val multiline = (info?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
        val action = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        if (!multiline && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action)
        } else {
            ic.commitText("\n", 1)
        }
    }

    /** 修飾付き機能キーも一つの KeyEvent として送る。VT 列を入力欄へ入れない。 */
    private fun sendNamedKey(key: NamedKey, mods: KeyModifiers) {
        val ic = currentInputConnection ?: return
        val code = AndroidKeyMapper.keyCodeForNamed(key) ?: return
        if (key == NamedKey.ENTER && mods.isEmpty &&
            currentInputEditorInfo?.privateImeOptions != TerminalInputView.TERMINAL_IME_OPTION) {
            sendNewline(ic)
            return
        }
        val now = SystemClock.uptimeMillis()
        val meta = (if (mods.ctrl) KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON else 0) or
            (if (mods.alt) KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON else 0) or
            (if (mods.shift) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0)
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            ic.sendKeyEvent(KeyEvent(
                now, now, action, code, 0, meta,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE,
            ))
        }
    }

    private companion object {
        /** Ctrl+W / Ctrl+U で遡って見る文字数 (1 行ぶんあれば足りる)。 */
        const val MAX_LOOKBACK = 1000

        /** 変換中に注目している文節の背景 (相手の文字色が分からないので半透明)。 */
        const val FOCUSED_SEGMENT_ARGB = 0x6622C55E
    }
}
