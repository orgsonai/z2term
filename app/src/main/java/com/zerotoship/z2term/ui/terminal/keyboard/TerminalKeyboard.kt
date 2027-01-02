package com.zerotoship.z2term.ui.terminal.keyboard

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.zerotoship.z2term.ui.terminal.input.AndroidKeyMapper
import com.zerotoship.z2term.ui.terminal.input.KeyModifiers
import com.zerotoship.z2term.ui.theme.ZtsBgCard
import com.zerotoship.z2term.ui.theme.ZtsBgSecondary
import com.zerotoship.z2term.ui.theme.ZtsBorder
import com.zerotoship.z2term.ui.theme.ZtsGreen
import com.zerotoship.z2term.ui.theme.ZtsGreenBright
import com.zerotoship.z2term.ui.theme.ZtsGreenDim
import com.zerotoship.z2term.ui.theme.ZtsTextPrimary
import com.zerotoship.z2term.ui.theme.ZtsTextSecondary
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Z2Term 独自キーボード。
 *
 * 主な仕様:
 *  - 面 ([KeyboardFace]) の入口。かな / 数字は別の Composable が描き、ここは英字面と
 *    面の巡回を持つ。最下段の左端が**面の切替キー**で、ラベルは**行き先の面** (あ / 12)。
 *    面が英字だけ (英語ロケール ∧ 数字面 OFF) のときは切替キーを出さず、その席は
 *    CTRL / 貼り付けの入口が使う (= 従来の英語レイアウトのまま)。
 *  - Shift は OFF / ONESHOT / LOCKED の 3 状態 (タップ毎に循環)
 *  - ⌫ 長押しで連打、左フリックで `Ctrl+W` (単語削除)、右フリックで `Ctrl+U` (行頭まで削除)
 *  - 各英字キー: スタイルに応じて 1 方向 (compact) or 4 方向 (spacious) フリック
 *
 * レイアウト (spacious / 日本語ロケール = 従来どおり):
 *   Row 1: ESC  1〜0 (or 記号)                              ⌫
 *   Row 2: TAB  q w e r t y u i o p
 *   Row 3: ⇧    a s d f g h j k l                            ⏎
 *   Row 4: CTRL z x c v b n m , . /
 *   Row 5: 面切替 ?#  ALT  SPACE                            ← ↓ ↑ →
 *   切替キーが無いときのみ ⇧/CTRL を 1 段下げ、Row 3 左を貼り付けの入口、Row 5 左を CTRL にする
 *   (切替キーが座らない分の縦 1 列を埋め、a 行頭の空きをなくす)。
 *
 * レイアウト (compact, 特殊キーを上に追い出して主キー幅を広く):
 *   Top  : [ ESC ][ TAB ][ ⇧ ][ CTRL / 貼り付け・絵文字(切替キー無し) ]
 *   Row 1: 1〜0                                              ⌫
 *   Row 2: q w e r t y u i o p
 *   Row 3: a s d f g h j k l                                 ⏎
 *   Row 4: z x c v b n m , . /
 *   Row 5: 面切替 / CTRL(切替キー無し)  ?#  ALT  SPACE       ← ↓ ↑ →
 *   切替キー無しの英字面では、右上を貼り付け・絵文字、左下を CTRL にする。
 *
 * 各英字キーの下フリック = そのローマ字の大文字 (ヒント非表示)。
 */
@Composable
fun TerminalKeyboard(
    onBytes: (ByteArray) -> Unit,
    onKey: (NamedKey, KeyModifiers) -> Unit,
    /** GUI タブだけが使う日本語入力方式キーの出口。null の端末/IME では完全な no-op。 */
    onNamedKey: ((NamedKey) -> Unit)? = null,
    composing: ComposingState,
    style: KeyboardStyle = KeyboardStyle.COMPACT,
    /** `next_face` が巡回する有効面。内蔵面とカスタム面を保存順のまま受け取る。 */
    faceEntries: List<KeyboardFaceEntry> = listOf(KeyboardFaceEntry.builtin(KeyboardFace.ASCII)),
    /**
     * 開いたときの面。既定は英字面。
     *
     * ⚠ 面を覚えるかどうかは**呼出し側が決める**。端末画面は常に英字面から始め、
     * OS の入力メソッド ([com.zerotoship.z2term.ime.Z2ImeService]) だけが前回の面を渡す —
     * 端末では英字で打ち始めることが多く、他アプリでは日本語で打ち始めることが多いため。
     */
    initialFaceId: String = KeyboardFaceEntry.BUILTIN_ASCII_ID,
    /** 切替キーで面が変わったときの通知。面を永続化する呼出し側だけが受ける。 */
    onFaceChange: (String) -> Unit = {},
    /** 補助バーは行ごとの高さを保ち、収まらないキーを横スクロールする。 */
    accessoryBar: Boolean = false,
    /** OS IME / 外付けキー入力と共有する Ctrl 状態。 */
    ctrlState: MutableState<Boolean>? = null,
    /** 🎤 (`voice_input`) の出口。端末タブだけが渡す。null なら押しても何もしない。 */
    onVoiceInput: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var shift by remember { mutableStateOf(ShiftState.OFF) }
    // 次の言葉の予測 (1.0.139) は、端末へキーを送ったら何も打っていないときの候補に替える
    // (Enter・⌫・空白・矢印・英字 … 1.0.140)。
    // ⚠ キーの出口はここ 2 つにまとめる。直に onBytes / onKey を呼ぶと候補が残り続ける。
    val sendBytes: (ByteArray) -> Unit = { composing.dismissNextWords(); onBytes(it) }
    val sendKey: (NamedKey, KeyModifiers) -> Unit = { k, m -> composing.dismissNextWords(); onKey(k, m) }
    val localCtrl = remember { mutableStateOf(false) }
    var ctrl by (ctrlState ?: localCtrl)
    var alt by remember { mutableStateOf(false) }
    var sym by remember { mutableStateOf(false) }
    val faces = faceEntries.ifEmpty { listOf(KeyboardFaceEntry.builtin(KeyboardFace.ASCII)) }
    var faceEntryId by remember(initialFaceId, faces.map { it.id }) {
        mutableStateOf(KeyboardFaceConfig.initialEntryId(initialFaceId, faces))
    }
    val currentFace = faces.firstOrNull { it.id == faceEntryId } ?: faces.first()
    val face = currentFace.face
    // 日本語の面か (1.0.140)。複製した面も元の面の種類を持つので、かな・ローマ字を複製した面も入る。
    // 予測変換が ON の間、候補バーの場所を空けたままにするのに使う ([ComposingState.reservesCandidateBar])。
    val japaneseFace = face == KeyboardFace.KANA || face == KeyboardFace.ROMAJI
    SideEffect { composing.japaneseFace = japaneseFace }
    DisposableEffect(composing) { onDispose { composing.japaneseFace = false } }
    // 開いているパッド (絵文字 / 貼り付け)。⚠ 入口は**面の切替キーがこの面に無いときだけ**出す。
    // 切替キーがあるときは、その席 (日本語面の「あ」の位置) を切替キーが使うため。
    // 入口はかな面 (ESC の上下フリック) と数字面 (😀 キー) にもある。
    var pad by remember { mutableStateOf(PadMode.NONE) }
    // 長押しの字の表示 (1.2.223)。切り替えてあるとき、または面全体に出す配列で長押しが成立している間に出す。
    val context = LocalContext.current
    remember(context) { HoldLabels.load(context) }
    var heldKeys by remember { mutableStateOf(0) }

    // 面が 2 つ以上あるなら、最下段の左端は面の切替キー (= 日本語面の「あ」の席)。
    // ⛔ 切替キーを新設しない — 面が増えても画面に見えるキーの数は変わらない。
    val hasFaceKey = faces.size > 1
    val currentIndex = faces.indexOfFirst { it.id == currentFace.id }.coerceAtLeast(0)
    val nextFace = faces[(currentIndex + 1) % faces.size]

    // ローマ字面: 宙に浮いた打ちかけ (`かn`) を、変換・確定の前にかなへ落とす。他の面では何もしない。
    fun flushRomaji() {
        if (face != KeyboardFace.ROMAJI) return
        RomajiTyping.flush(composing.textBeforeCursor)?.let { composing.replaceBeforeCursor(it.delete, it.insert) }
    }

    // 面を移る。⚠ 打ちかけのかなは**先に確定**する (面をまたいで持ち越さない)。
    fun switchFace(to: KeyboardFaceEntry) {
        flushRomaji()
        composing.commitRaw()
        sym = false
        pad = PadMode.NONE
        faceEntryId = to.id
        onFaceChange(to.id)
    }

    val customForFace = currentFace.customLayout
    // シンプル / 4方向はグローバル設定ではなく面自身が決める。総高さだけ呼出し側の設定へ揃える。
    // 全キーの字の倍率 (1.2.52) は呼出し側の [style] が持っている。面ごとに作り直すスタイルにも掛け直す。
    val entryStyle = KeyboardStyle.byId(currentFace.styleId).scaledToHeight(style.naturalHeight)
        .withLabelScale(style.labelScale)
        .copy(fontFamily = style.fontFamily)

    if (face == KeyboardFace.KANA && customForFace == null) {
        JapaneseFlickKeyboard(
            onBytes = sendBytes,
            onCursorKey = { sendKey(AndroidKeyMapper.namedKeyForCursor(it), KeyModifiers()) },
            onSwitchFace = { switchFace(nextFace) },
            switchLabel = nextFace.switchLabel,
            composing = composing,
            selectedStyle = entryStyle,
            onVoiceInput = onVoiceInput,
            modifier = modifier
        )
        return
    }

    if (face == KeyboardFace.NUMBER && customForFace == null) {
        NumberKeyboard(
            onBytes = sendBytes,
            onCursorKey = { sendKey(AndroidKeyMapper.namedKeyForCursor(it), KeyModifiers()) },
            onSwitchFace = { switchFace(nextFace) },
            switchLabel = nextFace.switchLabel,
            composing = composing,
            selectedStyle = entryStyle,
            onVoiceInput = onVoiceInput,
            modifier = modifier
        )
        return
    }

    fun cycleShift() {
        shift = when (shift) {
            ShiftState.OFF -> ShiftState.ONESHOT
            ShiftState.ONESHOT -> ShiftState.LOCKED
            ShiftState.LOCKED -> ShiftState.OFF
        }
    }

    fun resetOneShotMods() {
        if (shift == ShiftState.ONESHOT) shift = ShiftState.OFF
        if (ctrl) ctrl = false
        if (alt) alt = false
    }

    fun currentMods(extra: Set<ModKey> = emptySet()) = KeyModifiers(
        ctrl = ctrl || ModKey.CTRL in extra,
        alt = alt || ModKey.ALT in extra,
        shift = shift != ShiftState.OFF || ModKey.SHIFT in extra,
    )

    fun emitText(text: String, mods: KeyModifiers, applyShift: Boolean) {
        val out = StringBuilder()
        var offset = 0
        while (offset < text.length) {
            val cp = text.codePointAt(offset)
            val effective = if (applyShift && mods.shift) Character.toUpperCase(cp) else cp
            if (mods.alt) out.append('\u001B')
            val control = if (mods.ctrl && effective <= Char.MAX_VALUE.code)
                AndroidKeyMapper.controlByteFor(effective.toChar()) else null
            if (control != null) out.append(control.toInt().toChar()) else out.appendCodePoint(effective)
            offset += Character.charCount(cp)
        }
        if (out.isNotEmpty()) sendBytes(out.toString().toByteArray(Charsets.UTF_8))
        resetOneShotMods()
    }

    fun emitChar(raw: Char) = emitText(raw.toString(), currentMods(), applyShift = !sym)
    // フリック先の大文字・記号はそのまま使い、Ctrl / Alt は失わない。
    fun emitFlick(raw: Char) = emitText(raw.toString(), currentMods(), applyShift = false)

    fun emitSpecial(bytes: ByteArray) {
        sendBytes(if (alt) byteArrayOf(0x1B) + bytes else bytes)
        resetOneShotMods()
    }

    fun emitKey(key: NamedKey, mods: KeyModifiers = currentMods()) {
        if (key in setOf(NamedKey.ZENKAKU_HANKAKU, NamedKey.HENKAN, NamedKey.MUHENKAN,
                NamedKey.KATAKANA_HIRAGANA, NamedKey.EISU)) {
            onNamedKey?.let { send -> composing.commitRaw(); send(key) }
            return
        }
        // 未確定文字の編集は修飾なしの操作だけで行う。ショートカットは確定後に送る。
        val consumed = if (mods.isEmpty) when (key) {
            NamedKey.ESC -> if (composing.isActive) { composing.reset(); true } else false
            NamedKey.ENTER -> { flushRomaji(); composing.commitRaw() }
            NamedKey.BACKSPACE -> composing.backspace()
            NamedKey.LEFT -> if (composing.isActive) { composing.moveCursorLeft(); true } else false
            NamedKey.RIGHT -> if (composing.isActive) { composing.moveCursorRight(); true } else false
            else -> false
        } else false
        if (!consumed) {
            flushRomaji()
            composing.commitRaw()
            sendKey(key, mods)
        }
        resetOneShotMods()
    }

    // パッドの開閉。⚠ 同じキーをもう一度押したら閉じる (日本語面と同じ約束)。
    fun togglePad(mode: PadMode) { pad = if (pad == mode) PadMode.NONE else mode }

    // 絵文字 / 貼り付けの出口。⚠ **確定と同じ経路**を通すこと — バイト列 (onBytes) で送ると、
    // OS の入力メソッドとして使っているとき改行が performEditorAction (1 行欄では検索実行) へ
    // 読み替えられてしまう。
    fun insertText(text: String) { composing.commitExternalText(text) }

    fun handleConvert() {
        if (composing.isActive) {
            composing.convert()
        } else if (composing.canReconvert) {
            val toErase = composing.restoreLastCommit()
            if (toErase > 0) sendBytes(ByteArray(toErase) { 0x7F.toByte() })
            composing.convert()
        }
    }

    fun cycleDakuten() {
        val current = composing.charBeforeCaret() ?: return
        val (forms, index) = CYCLE_INDEX[current] ?: return
        composing.replaceLast(forms[(index + 1) % forms.size])
    }

    // ローマ字面の 1 打鍵。⚠ 変換・候補・確定はかな面と同じ [composing] に任せ、ここは
    // 「かなをどう作るか」だけを受け持つ ([RomajiTyping])。
    fun emitRomaji(ch: Char, isFlick: Boolean) {
        // 空白キーは、打ちかけがあれば変換・無ければ空白 (物理キーボードのかなモードと同じ)。
        if (ch == ' ' && !isFlick) {
            if (composing.isActive) { flushRomaji(); composing.convert() }
            else sendBytes(" ".toByteArray(Charsets.UTF_8))
            return
        }
        // フリック先・記号面・⇧ 中の字は、かなにせず打った字のまま入れる。
        // ⚠ 変換中ならその中へ積む (かな面の記号と同じ。先に送ると語順が入れ替わる)。
        if (isFlick || sym || shift != ShiftState.OFF) {
            val literal = if (!isFlick && !sym) ch.uppercaseChar() else ch
            if (composing.isActive) composing.append(literal)
            else sendBytes(literal.toString().toByteArray(Charsets.UTF_8))
            resetOneShotMods()
            return
        }
        val edit = RomajiTyping.type(composing.textBeforeCursor, ch)
        // 数字や記号だけで、打ちかけも無いなら、変換中にせずそのまま送る (`ls 123` を素で打てる)。
        if (!composing.isActive && !edit.hasKana && !edit.hasPending) {
            sendBytes(edit.insert.toByteArray(Charsets.UTF_8))
        } else {
            composing.replaceBeforeCursor(edit.delete, edit.insert)
        }
    }

    fun emitFaceText(text: String, isFlick: Boolean) {
        if (text.isEmpty()) return
        if (accessoryBar) {
            composing.commitRaw()
            emitText(text, currentMods(), applyShift = !isFlick && !sym)
            return
        }
        // カスタムかな／数字面に置いた Ctrl / Alt も文字入力へ落とさない。
        if (ctrl || alt) {
            composing.commitRaw()
            emitText(text, currentMods(), applyShift = !isFlick && !sym)
            return
        }
        when (face) {
            KeyboardFace.ASCII -> {
                val ch = text.first()
                if (isFlick) emitFlick(ch) else emitChar(ch)
            }
            KeyboardFace.KANA -> {
                val ch = text.first()
                // 「」〜 も内蔵のかな面と同じく、打ちかけが無くても変換中の文字に積む。
                if (ch in '\u3040'..'\u309f' || ch in "ー「」〜") composing.emitKana(ch)
                else if (composing.isActive) composing.append(ch)
                else sendBytes(ch.toString().toByteArray(Charsets.UTF_8))
            }
            KeyboardFace.NUMBER -> composing.commitExternalText(text)
            KeyboardFace.ROMAJI -> emitRomaji(text.first(), isFlick)
        }
    }

    // ⚠ ローマ字面は英字面と同じ 10 列の並びなので、12 キー用の寸法へは寄せない。
    val isTwelveKey = face == KeyboardFace.KANA || face == KeyboardFace.NUMBER
    val renderStyle = if (isTwelveKey) entryStyle.forTwelveKeyFace() else entryStyle
    val rowSpacing = if (renderStyle.keyHeight >= 56.dp) 4.dp else 3.dp
    // かな面・数字面を複製・編集した面は、内蔵の面と同じ見た目で描く。
    val twelveKey = if (isTwelveKey) TwelveKeyLook(rowSpacing, reconvert = composing.canReconvert) else null
    val isCompact = renderStyle.id == "compact"
    // 小さい字の下限 10sp は倍率を掛ける前の値で決める (掛けた後で止めると、縮めても小さくならない)。
    val smallFont = (renderStyle.keyFontSp / renderStyle.labelScale - 3f).coerceAtLeast(10f) * renderStyle.labelScale

    // 🎤 が使えない場面 (OS の入力方法・GUI タブ) では、🎤 だけが割り当たった向きをタップとして扱う。
    // 既定の ⏎ の左フリック ([KeyDef.enter]) が、そこでは今までどおり Enter になる。
    fun actionsOf(key: KeyDef, gesture: KeyGesture): List<KeyAction> {
        val actions = key.actionsFor(gesture)
        val voiceOnly = actions.isNotEmpty() &&
            actions.all { it is KeyAction.App && it.action == AppAction.VOICE_INPUT }
        return if (voiceOnly && onVoiceInput == null && gesture != KeyGesture.TAP) key.actionsFor(KeyGesture.TAP)
        else actions
    }

    // タップ・フリック・カスタム同時押しの修飾を共通の出口へ送る。
    fun runActions(actions: List<KeyAction>, gesture: KeyGesture) {
        val isFlick = gesture in KeyGesture.FLICK_EVENTS
        for (action in actions) {
            when (action) {
                is KeyAction.Text -> {
                    emitFaceText(action.text, isFlick)
                }
                is KeyAction.Named -> emitKey(action.key)
                is KeyAction.Chord -> {
                    val mods = currentMods(action.mods)
                    when {
                        action.key != null -> emitKey(action.key, mods)
                        !action.text.isNullOrEmpty() -> {
                            if (composing.isActive && mods.ctrl && !mods.alt &&
                                action.text in listOf("w", "u")) {
                                composing.reset()
                                resetOneShotMods()
                            } else {
                                composing.commitRaw()
                                emitText(action.text, mods, applyShift = true)
                            }
                        }
                    }
                }
                is KeyAction.Raw -> emitSpecial(action.bytes)
                is KeyAction.Modifier -> when (action.mod) {
                    ModKey.SHIFT -> cycleShift()
                    ModKey.CTRL -> ctrl = !ctrl
                    ModKey.ALT -> alt = !alt
                }
                // 記号面は**枠の数が変わる**ので、レイヤーではなく別レイアウトへ移る
                // (`layout` が sym を見て組み直す)。
                is KeyAction.Layer -> sym = action.layer == KeyLayout.LAYER_SYMBOL
                is KeyAction.App -> when (action.action) {
                    AppAction.NEXT_FACE -> switchFace(nextFace)
                    AppAction.PAD_PASTE -> togglePad(PadMode.CLIPBOARD)
                    AppAction.PAD_EMOJI -> togglePad(PadMode.EMOJI)
                    AppAction.CLOSE_PAD -> pad = PadMode.NONE
                    AppAction.IME_CONVERT -> handleConvert()
                    AppAction.IME_DAKUTEN -> cycleDakuten()
                    AppAction.VOICE_INPUT -> onVoiceInput?.invoke()
                    AppAction.HOLD_LABELS -> HoldLabels.toggle(context)
                    // ⚠ 設定 / キーボードを閉じる / IME 切替は、この面のキーにはまだ無い。
                    else -> Unit
                }
                // ⚠ スニペットとマクロもエディタが置けるようになってから配線する。
                is KeyAction.Snippet, is KeyAction.Macro -> Unit
            }
        }
    }

    if (pad != PadMode.NONE && isTwelveKey) {
        TwelveKeyPad(
            mode = pad,
            onMode = { pad = it },
            style = renderStyle,
            rowSpacing = rowSpacing,
            switchLabel = nextFace.switchLabel,
            onInsert = ::insertText,
            onLeft = { emitKey(NamedKey.LEFT) },
            onRight = { emitKey(NamedKey.RIGHT) },
            onSpace = { emitFaceText(" ", isFlick = false) },
            onSwitchFace = { switchFace(nextFace) },
            onBackspace = { emitKey(NamedKey.BACKSPACE) },
            onBackspaceLeft = { runActions(listOf(KeyAction.Chord(setOf(ModKey.CTRL), text = "w")), KeyGesture.LEFT) },
            onBackspaceRight = { runActions(listOf(KeyAction.Chord(setOf(ModKey.CTRL), text = "u")), KeyGesture.RIGHT) },
            onEnter = { emitKey(NamedKey.ENTER) },
            onVoiceInput = onVoiceInput,
            modifier = modifier,
        )
        return
    }

    if (pad != PadMode.NONE) {
        // パッド表示中: キーの面をまるごとパッドへ差し替え、**最下段だけ機能キーを残す**。
        // ⚠ 日本語面 ([JapaneseFlickKeyboard]) は両端の列を残せるが、こちらは 10 列あって
        Column(
            modifier = modifier
                .then(if (accessoryBar) Modifier.fillMaxWidth().height(240.dp) else Modifier.fillMaxSize())
                .background(ZtsBgSecondary)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(rowSpacing)
        ) {
            KeyboardPad(
                mode = pad,
                onMode = { pad = it },
                style = renderStyle,
                onInsert = ::insertText,
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
            // ⚠ 閉じるのはここ (×) か、開いた入口キーをもう一度押すか。⌫ を「閉じる」に
            // 置き換えない (パッドを開いている間に文字を消せなくなる)。
            val padRow = remember { asciiPadRow() }
            val padWeights = padRow.weights()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(rowSpacing)) {
                padRow.slots.forEachIndexed { index, keySlot ->
                    LayoutSlot(
                        content = keySlot.content,
                        modifier = Modifier.weight(padWeights[index]).height(renderStyle.keyHeight),
                        activeLayer = null,
                        style = renderStyle,
                        smallFont = smallFont,
                        shift = shift,
                        ctrl = ctrl,
                        alt = alt,
                        sym = sym,
                        faceLabel = nextFace.switchLabel,
                        onGesture = { key, g -> runActions(actionsOf(key, g), g) },
                    )
                }
            }
        }
        return
    }

    // ⭐ 段階 1c (0.8.404): **並び・幅・ラベル・フリック先をレイアウト定義から引く**。
    // ⚠ 見た目は 1 ドットも変えない。キーの描画そのもの (BasicKey / FlickKey / ShiftKey /
    //   SilentEscKey / BackspaceKey / PadKey / SpaceKey) は据え置きで、「**どのキーを・どこに・
    //   どの幅で**置くか」だけをデータへ移した。
    // ⚠ キーの描画を 1 つに統合する (= 専用部品をやめる) のは次の段階。ここで一緒にやると、
    //   壊れたときに「並びが悪いのか描画が悪いのか」を切り分けられなくなる。
    //
    // カスタム英字面は `symbolRows` を子配列として持つ。古い保存データだけは内蔵記号面へ
    // フォールバックし、エディタで開いた時点で編集可能な子配列が補われる。
    val layout = remember(isCompact, hasFaceKey, sym, renderStyle.fourDirectionFlick, customForFace, face) {
        when {
            customForFace != null && !sym -> customForFace
            customForFace != null && sym && customForFace.symbolRows != null ->
                customForFace.copy(rows = customForFace.symbolRows)
            accessoryBar && customForFace != null -> customForFace
            face == KeyboardFace.ROMAJI -> romajiKeyLayout(hasFaceKey = hasFaceKey, symbols = sym)
            else -> asciiKeyLayout(
                compact = isCompact,
                hasFaceKey = hasFaceKey,
                symbols = sym,
                fourWayFlick = renderStyle.fourDirectionFlick,
            )
        }
    }
    val holds = HoldView(HoldLabels.shown || layout.holdLabels && heldKeys > 0) { held -> heldKeys += if (held) 1 else -1 }
    // ⇧ は**キーの姿の差し替え** = レイヤーで表す。⚠ 記号面では大文字にしない (いまと同じ)。
    val activeLayer = if (!sym && shift != ShiftState.OFF) KeyLayout.LAYER_SHIFT else null

    // ⚠ **段の数が違う配列は 1 段の高さを割り直す** (0.8.408)。キーボードの席は
    // `style.naturalHeight` で固定してあり、その高さは「シンプル = 6 段 / 4 方向フリック =
    // 5 段」を前提に `style.keyHeight` から作られている。自分で作った配列は段の数が違い得る
    // (シンプルのときに複製した 6 段の配列を 4 方向フリックで使う等) ので、そのまま描くと
    // **席からはみ出して端末の画面にかぶる**。プリセットは段の数が一致するので何も変わらない。
    val presetRowCount = if (isCompact) 6 else 5
    val rowHeight =
        if (accessoryBar) 40.dp
        else if (layout.rows.size == presetRowCount) renderStyle.keyHeight
        // 段が減れば段の間の隙間も減る。そのぶんも段へ配り、席の高さをちょうど使い切る。
        else ((renderStyle.keyHeight * presetRowCount + rowSpacing * (presetRowCount - layout.rows.size)) /
            layout.rows.size).coerceAtLeast(1.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(ZtsBgSecondary)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(rowSpacing)
    ) {
        layout.rows.forEach { keyRow ->
            val weights = keyRow.weights()
            Row(
                Modifier.fillMaxWidth().then(
                    if (accessoryBar) Modifier.horizontalScroll(rememberScrollState()) else Modifier,
                ),
                horizontalArrangement = Arrangement.spacedBy(rowSpacing),
            ) {
                // 段の左右の余白 (1.0.27)。横スクロールする補助バーには使わない (幅が決まらない)。
                if (!accessoryBar && keyRow.startGap > 0f) Spacer(Modifier.weight(keyRow.startGap))
                keyRow.slots.forEachIndexed { index, keySlot ->
                    LayoutSlot(
                        content = keySlot.content,
                        accessoryBar = accessoryBar,
                        twelveKey = twelveKey,
                        holds = holds,
                        // ⚠ 段の高さはここで決める。枠を割ったときは中で分け合う。
                        modifier = (if (accessoryBar) Modifier.width(ACCESSORY_KEY_WIDTH * weights[index])
                            else Modifier.weight(weights[index])).height(rowHeight),
                        activeLayer = activeLayer,
                        style = renderStyle,
                        smallFont = smallFont,
                        shift = shift,
                        ctrl = ctrl,
                        alt = alt,
                        sym = sym,
                        faceLabel = nextFace.switchLabel,
                        onGesture = { key, g -> runActions(actionsOf(key, g), g) },
                    )
                }
                if (!accessoryBar && keyRow.endGap > 0f) Spacer(Modifier.weight(keyRow.endGap))
            }
        }
    }
}

/**
 * かな面・数字面 (を複製・編集した面) の描き方。内蔵の [JapaneseFlickKeyboard] / [NumberKeyboard] に合わせる。
 *
 * @param splitGap 割った枠の区画の間。内蔵の ◀/▼ と同じく、段の間と同じ幅。
 * @param reconvert 直前の確定を変換し直せるか。変換キーを緑にして「再変換」と出す。
 */
private data class TwelveKeyLook(val splitGap: Dp, val reconvert: Boolean)

/**
 * 長押しの字の表示 (1.2.223)。
 *
 * @param shown いま面全体に長押しの字を出すか。長押しを割り当てたキーだけ見た目が変わる。
 * @param onHeld キーの長押しが成立した (true) / 終わった (false)。
 */
private class HoldView(val shown: Boolean, val onHeld: (Boolean) -> Unit)

/**
 * レイアウト定義の枠 1 つを描く (0.8.407・段階 1d)。
 *
 * ⭐ **枠の分割はここで再帰する** — 縦割り・横割りを向き自由で深さ 2 まで
 * ([KeyLayout.MAX_SPLIT_DEPTH])。「上下左右キーは 1 つのキーの半分」(利用者) が
 * これで描けるようになった。⚠ 分割の中で `weight` を使うので、[modifier] は
 * **呼出し側が幅と高さを決めて渡す**（この関数は Row/Column どちらの中でも置ける）。
 */
@Composable
private fun LayoutSlot(
    content: SlotContent,
    accessoryBar: Boolean = false,
    twelveKey: TwelveKeyLook? = null,
    holds: HoldView? = null,
    modifier: Modifier,
    activeLayer: String?,
    style: KeyboardStyle,
    smallFont: Float,
    shift: ShiftState,
    ctrl: Boolean,
    alt: Boolean,
    sym: Boolean,
    faceLabel: String,
    onGesture: (KeyDef, KeyGesture) -> Unit,
) {
    when (content) {
        is SlotContent.Single -> {
            // ⚠ キーごとの字の倍率はレイヤー (⇧ の大文字など) の姿にも引き継ぐ。編集画面で変えるのは
            //   元のキーだけなので、引き継がないと ⇧ を押した間だけ元の大きさに戻る。
            val base = content.key
            val key = base.onLayer(activeLayer).let {
                if (it === base || it.labelScale == base.labelScale) it else it.copy(labelScale = base.labelScale)
            }
            KeyCell(
                key = key,
                accessoryBar = accessoryBar,
                twelveKey = twelveKey,
                holds = holds,
                modifier = modifier,
                style = style,
                smallFont = smallFont,
                shift = shift,
                ctrl = ctrl,
                alt = alt,
                sym = sym,
                faceLabel = faceLabel,
                onGesture = { g -> onGesture(key, g) },
            )
        }
        is SlotContent.Split -> {
            // 区画の間は狭めに空ける (段と段の間より詰める。1 つの枠に見えるように)。
            val gap = twelveKey?.splitGap ?: 2.dp
            if (content.dir == SplitDir.VERTICAL) {
                Column(modifier, verticalArrangement = Arrangement.spacedBy(gap)) {
                    content.parts.forEach { part ->
                        LayoutSlot(
                            content = part.content,
                            accessoryBar = accessoryBar,
                            twelveKey = twelveKey,
                            holds = holds,
                            modifier = Modifier.weight(part.ratio).fillMaxWidth(),
                            activeLayer = activeLayer,
                            style = style,
                            smallFont = smallFont,
                            shift = shift,
                            ctrl = ctrl,
                            alt = alt,
                            sym = sym,
                            faceLabel = faceLabel,
                            onGesture = onGesture,
                        )
                    }
                }
            } else {
                Row(modifier, horizontalArrangement = Arrangement.spacedBy(gap)) {
                    content.parts.forEach { part ->
                        LayoutSlot(
                            content = part.content,
                            accessoryBar = accessoryBar,
                            twelveKey = twelveKey,
                            holds = holds,
                            modifier = Modifier.weight(part.ratio).fillMaxHeight(),
                            activeLayer = activeLayer,
                            style = style,
                            smallFont = smallFont,
                            shift = shift,
                            ctrl = ctrl,
                            alt = alt,
                            sym = sym,
                            faceLabel = faceLabel,
                            onGesture = onGesture,
                        )
                    }
                }
            }
        }
    }
}

/**
 * キー 1 つ。⭐ **これがキーボードの唯一のキー部品** (0.8.407・段階 1d)。
 *
 * それまでは ESC / ⌫ / ⇧ / 貼り付け / スペース / 文字キーが**それぞれ専用の部品**で、
 * 隠し機能もその中に直接書いてあった。ここに統合したことで、**利用者が同じものを
 * [KeyDef] だけで作れる**ようになった（= カスタム配列の土台）。
 *
 * 見た目と手触りの違いは、すべて [KeyDef] のフィールドで表す:
 *
 * - [KeyDef.hintGestures] … どの方向の行き先をキーの上に小さく出すか
 *   (英字は上・左右だけ / 貼り付けは上下 / ESC・⌫ は**出さない**＝隠し操作のまま)
 * - [KeyDef.flickOnRelease] … 指を離したときに確定する (文字キー) か、しきい値を超えた
 *   瞬間に発火する (ESC・⌫・貼り付け) か
 * - [KeyDef.pressFeedback] … 押している間に背景を明るくするか (`space` は変えない)
 * - [KeyDef.labelTone] / [KeyDef.fontRole] … 字の色と大きさの役どころ
 * - [KeyDef.repeatable] / [KeyDef.repeatInitialMs] / [KeyDef.repeatIntervalMs] … 長押し連打
 *
 * ⚠ **⇧ だけは 3 状態 (OFF / 1 回だけ / 固定) を色で見せる**。これは修飾キーの状態表示で、
 * CTRL・ALT が `active` で緑になるのと同じ筋（[ShiftState] が 3 値なぶん色が 1 つ多い）。
 */
@Composable
private fun KeyCell(
    key: KeyDef,
    accessoryBar: Boolean,
    twelveKey: TwelveKeyLook?,
    holds: HoldView?,
    modifier: Modifier,
    style: KeyboardStyle,
    smallFont: Float,
    shift: ShiftState,
    ctrl: Boolean,
    alt: Boolean,
    sym: Boolean,
    faceLabel: String,
    onGesture: (KeyGesture) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val currentOnGesture by rememberUpdatedState(onGesture)
    var pressed by remember { mutableStateOf(false) }
    // いま指が向いている方向 (null = しきい値未到達 = このまま離せばタップ)。
    var flickTo by remember { mutableStateOf<KeyGesture?>(null) }
    // 長押し (払ったまま止めるのも含む) が成立したイベント。離すとこれを確定する。
    var heldTo by remember { mutableStateOf<KeyGesture?>(null) }
    // 成立している間だけ盤面を長押しの字にする。キーごと消えたときも必ず戻す。
    val held = heldTo != null
    val currentOnHeld by rememberUpdatedState(holds?.onHeld)
    DisposableEffect(held) {
        if (held) currentOnHeld?.invoke(true)
        onDispose { if (held) currentOnHeld?.invoke(false) }
    }
    // 押しているキー自身は、面全体に出さない配列でも長押しの字にする。
    val holdView = (held || holds?.shown == true) && key.hasHold()
    fun hintOf(gesture: KeyGesture): String? =
        if (holdView) key.holdLabel(gesture)?.let { if (it == " ") "␣" else it } else hintTextOrNull(key, gesture)

    val tap = key.actionsFor(KeyGesture.TAP).firstOrNull()
    val isShiftKey = tap is KeyAction.Modifier && tap.mod == ModKey.SHIFT
    val isVoiceKey = tap is KeyAction.App && tap.action == AppAction.VOICE_INPUT
    // 🎤 は聞いている間だけ光る (話しているのが伝わるように)。
    val listening = isVoiceKey && com.zerotoship.z2term.service.SpeechListen.listening.collectAsState().value
    val reconvert = twelveKey?.reconvert == true && tap is KeyAction.App && tap.action == AppAction.IME_CONVERT
    val active = key.highlighted || listening || reconvert || when {
        tap is KeyAction.Modifier && tap.mod == ModKey.CTRL -> ctrl
        tap is KeyAction.Modifier && tap.mod == ModKey.ALT -> alt
        tap is KeyAction.Layer -> sym
        else -> false
    }
    val lit = pressed && key.pressFeedback

    val bg: Color
    val fg: Color
    val border: Color
    val label: String
    if (isShiftKey) {
        when (shift) {
            ShiftState.OFF -> { bg = ZtsBgCard; fg = ZtsTextPrimary; border = ZtsBorder; label = "⇧" }
            ShiftState.ONESHOT -> { bg = ZtsGreen; fg = Color.Black; border = ZtsGreen; label = "⇧" }
            ShiftState.LOCKED -> { bg = ZtsGreenDim; fg = Color.Black; border = ZtsGreen; label = "⇪" }
        }
    } else {
        bg = when {
            lit -> ZtsGreenBright
            active -> ZtsGreen
            else -> ZtsBgCard
        }
        fg = when {
            lit || active -> Color.Black
            key.labelTone == LabelTone.SECONDARY -> ZtsTextSecondary
            else -> ZtsTextPrimary
        }
        border = if (lit || active) ZtsGreen else ZtsBorder
        // ⚠ 面の切替キーだけラベルが空。「押すと**行く**面」を入れるのは呼出し側の仕事。
        label = if (reconvert && key.label == "変換") "再変換"
            else key.label.ifEmpty { if (isVoiceKey) "🎤" else faceLabel }
    }
    // 長押しの字の表示: 中央に長押しの字が無いキーは、どのキーか分かるよう普通の字を薄く残す。
    val holdFace = if (holdView) key.holdLabel(null) else null
    val face = if (holdFace == " ") "␣" else holdFace ?: label
    val faceColor = if (holdView && holdFace == null) fg.copy(alpha = 0.3f) else fg
    val fontSp = when (key.fontRole) {
        KeyFontRole.SMALL -> smallFont
        KeyFontRole.NORMAL -> style.keyFontSp
        KeyFontRole.MAIN -> style.mainKeyFontSp
    } * key.labelScale * (if (holdFace != null && holdFace.length > 2) 0.6f else 1f)  // ESC・HOME などを枠へ収める
    val hasFlick = key.hasFlick()

    Box(
        modifier = modifier
            .zIndex(if (pressed) 1f else 0f)
            .background(bg, RoundedCornerShape(6.dp))
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .pointerInput(key, accessoryBar) {
                if (accessoryBar) {
                    detectAccessoryKeyGestures(
                        scope = scope,
                        key = key,
                        onPressedChange = { pressed = it },
                        onFlickChange = { flickTo = it },
                        onGesture = { currentOnGesture(it) },
                    )
                    return@pointerInput
                }
                val threshold = viewConfiguration.touchSlop * 1.4f
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitKeyDown(requireUnconsumed = false)
                        pressed = true
                        flickTo = null
                        heldTo = null
                        val startX = down.position.x
                        val startY = down.position.y
                        var fired = false        // しきい値到達で発火済み (flickOnRelease=false)
                        var repeating = false    // 長押し連打が始まった
                        var repeatJob: Job? = null
                        var holdJob: Job? = null
                        // いまの向きで止め続けたら長押しにする。成立するまでは、向きが変わるたびに数え直す。
                        // 成立した後は指を離すまで長押しのまま、向きに合わせて字だけを替える (1.2.224)。
                        // ⚠ 割り当ての無いキーでは何も始めない (今までどおりの動き)。
                        fun startHold(direction: KeyGesture?) {
                            if (heldTo != null) { heldTo = key.heldEvent(direction); return }
                            holdJob?.cancel()
                            val held = KeyGesture.holdOf(direction)
                            if (key.actionsFor(held).isEmpty()) return
                            holdJob = scope.launch {
                                delay(key.repeatInitialMs)
                                if (key.flickOnRelease) heldTo = held
                                else { fired = true; currentOnGesture(held) }
                            }
                        }
                        startHold(null)
                        // 長押しに別の割り当てがあるキーは連打しない (補助キーバーと同じ)。
                        if (key.repeatable && key.actionsFor(KeyGesture.LONG_PRESS).isEmpty()) {
                            repeatJob = scope.launch {
                                delay(key.repeatInitialMs)
                                // フリックへ向かっている最中は連打を始めない。
                                if (flickTo == null && !fired) {
                                    repeating = true
                                    while (isActive) {
                                        currentOnGesture(KeyGesture.TAP)
                                        delay(key.repeatIntervalMs)
                                    }
                                }
                            }
                        }
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (hasFlick && !fired && !repeating) {
                                val dx = change.position.x - startX
                                val dy = change.position.y - startY
                                val dir = flickDirection(dx, dy, threshold, key)
                                if (dir != null && key.firesAtOnce(dir)) {
                                    // ESC / ⌫ / 貼り付け: しきい値を超えた瞬間に発火する。
                                    fired = true
                                    repeatJob?.cancel()
                                    holdJob?.cancel()
                                    currentOnGesture(dir)
                                    change.consume()
                                } else {
                                    // 文字キーと、その向きに払ったまま止める割り当てがあるキー: 離すまで確定しない (途中で方向を変えられる)。
                                    if (dir != flickTo) startHold(dir)
                                    flickTo = dir
                                    if (dir != null) repeatJob?.cancel()
                                }
                            }
                            if (!change.pressed) {
                                repeatJob?.cancel()
                                holdJob?.cancel()
                                if (!repeating && !fired) {
                                    val dir = flickTo?.takeIf { key.bindings.containsKey(it) }
                                    currentOnGesture(heldTo ?: dir ?: KeyGesture.TAP)
                                }
                                break
                            }
                        }
                        repeatJob?.cancel()
                        holdJob?.cancel()
                        pressed = false
                        flickTo = null
                        heldTo = null
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (twelveKey != null) {
            // 内蔵のかな面と同じ描き方: 中央の字を太く、行き先を字の色の薄い色で四辺へ重ねる。
            Text(
                text = face,
                color = faceColor,
                fontSize = fontSp.sp,
                fontWeight = if (key.hintGestures.any { key.actionsFor(it).firstOrNull() is KeyAction.Text }) FontWeight.Bold
                    else FontWeight.Medium,
                fontFamily = style.fontFamily
            )
            for (gesture in KeyGesture.DIRECTIONS) {
                val hint = hintOf(gesture) ?: continue
                Text(
                    text = hint,
                    color = fg.copy(alpha = 0.6f),
                    fontSize = style.flickHintFontSp.sp,
                    fontFamily = style.fontFamily,
                    modifier = when (gesture) {
                        KeyGesture.UP -> Modifier.align(Alignment.TopCenter)
                        KeyGesture.DOWN -> Modifier.align(Alignment.BottomCenter)
                        KeyGesture.LEFT -> Modifier.align(Alignment.CenterStart).padding(start = 2.dp)
                        KeyGesture.RIGHT -> Modifier.align(Alignment.CenterEnd).padding(end = 2.dp)
                        else -> Modifier.align(cornerOf(gesture)).padding(horizontal = 2.dp)
                    }
                )
            }
        } else
        // ⚠ 上のヒントがあるときだけ Column にする。⚠ ヒントの無いキーまで Column にすると
        //   縦の余白 1dp のぶん中央の字が動く (統合前の [BasicKey] と揃わない)。
        if (if (holdView) hintOf(KeyGesture.UP) != null || hintOf(KeyGesture.DOWN) != null
            else key.showsHintFor(KeyGesture.UP) || key.showsHintFor(KeyGesture.DOWN)) {
            Column(
                modifier = Modifier.fillMaxSize().padding(vertical = 1.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                hintOf(KeyGesture.UP)?.let { HintText(it, style, pressed) }
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = face,
                        color = faceColor,
                        fontSize = fontSp.sp,
                        lineHeight = fontSp.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = style.fontFamily
                    )
                }
                hintOf(KeyGesture.DOWN)?.let { HintText(it, style, pressed) }
            }
        } else {
            Text(
                text = face,
                color = faceColor,
                fontSize = fontSp.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = style.fontFamily
            )
        }
        // 左右のヒントは Box に重ねる (縦の並びと独立)。
        if (twelveKey == null) hintOf(KeyGesture.LEFT)?.let {
            HintText(it, style, pressed, Modifier.align(Alignment.CenterStart).padding(start = 3.dp))
        }
        if (twelveKey == null) hintOf(KeyGesture.RIGHT)?.let {
            HintText(it, style, pressed, Modifier.align(Alignment.CenterEnd).padding(end = 3.dp))
        }
        // 斜めの行き先は四隅へ重ねる (斜めを割り当てたキーだけ)。
        if (twelveKey == null) KeyGesture.DIAGONALS.forEach { gesture ->
            hintOf(gesture)?.let {
                HintText(it, style, pressed, Modifier.align(cornerOf(gesture)).padding(horizontal = 3.dp, vertical = 1.dp))
            }
        }
        // 押下中: キー直上に「今このまま離すと確定する 1 文字」を大きく出す (かな面と同じ)。
        // ⚠ **離してから確定するキーだけ**。しきい値で即発火するキー (ESC・⌫・貼り付け) では
        //   出しても見る間が無いうえ、行き先を隠す約束と食い違う。
        //   かな・数字の面では、払って文字が出るキーだけ (内蔵の面の ⏎ は出さない)。
        val showsPopup = twelveKey == null ||
            KeyGesture.FLICK_EVENTS.any { key.actionsFor(it).firstOrNull() is KeyAction.Text }
        if (pressed && key.flickOnRelease && (hasFlick && showsPopup || heldTo != null)) {
            val action = (heldTo ?: flickTo)?.let { key.actionsFor(it).firstOrNull() }
            // 長押しはキー操作や動作も出す。タップに戻る向きと普通の払いは今までどおり。
            val text = (if (heldTo != null && heldTo != KeyGesture.TAP) keyActionLabel(action)
                else (action as? KeyAction.Text)?.text) ?: label
            FlickCommitPopup(text = if (text == " ") "␣" else text, style = style)
        }
    }
}

/** その向きのヒントに出す文字。出さない設定 / 割り当て無しなら null。 */
private fun hintTextOrNull(key: KeyDef, gesture: KeyGesture): String? {
    if (!key.showsHintFor(gesture)) return null
    return when (val a = key.actionsFor(gesture).firstOrNull()) {
        is KeyAction.Text -> if (a.text == " ") "␣" else a.text
        is KeyAction.App -> when (a.action) {
            AppAction.PAD_PASTE -> "📋"
            AppAction.PAD_EMOJI -> "😀"
            AppAction.HOLD_LABELS -> "⇄"
            else -> null
        }
        else -> null
    }
}

/** 斜めの行き先を出す隅。 */
private fun cornerOf(gesture: KeyGesture): Alignment = when (gesture) {
    KeyGesture.UP_LEFT -> Alignment.TopStart
    KeyGesture.UP_RIGHT -> Alignment.TopEnd
    KeyGesture.DOWN_LEFT -> Alignment.BottomStart
    else -> Alignment.BottomEnd
}

@Composable
private fun HintText(
    text: String,
    style: KeyboardStyle,
    pressed: Boolean,
    modifier: Modifier = Modifier
) {
    Text(
        text = text,
        // ⚠ **押下中はキーの背景が緑 (ZtsGreenBright) になる**ので、ヒントを緑のままにすると
        //    背景に溶けて**押している間だけ消える** (0.8.406・利用者指摘)。かな面も同じ理由で
        //    ヒント色を前景色から作っている (`fg.copy(alpha = 0.6f)`)。
        //    ⚠ 平常時は緑のまま (利用者の指定。かな面は薄白、英字面は緑)。
        color = if (pressed) Color.Black else ZtsGreenBright,
        fontSize = style.flickHintFontSp.sp,
        lineHeight = style.flickHintFontSp.sp,
        fontFamily = style.fontFamily,
        fontWeight = FontWeight.Medium,
        modifier = modifier
    )
}
