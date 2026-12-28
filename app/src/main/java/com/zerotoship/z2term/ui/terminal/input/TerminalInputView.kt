package com.zerotoship.z2term.ui.terminal.input

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.core.net.toUri
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.zerotoship.z2term.core.TerminalSelection
import com.zerotoship.z2term.core.TerminalSession
import com.zerotoship.z2term.settings.AppSettings

/** 選択ドラッグが画面端にある間、自動スクロールを繰り返す間隔。 */
private const val AUTO_SCROLL_INTERVAL_MS = 45L
/** フリング(慣性スクロール)の減衰係数。1 フレーム(約16ms)ごとに速度へ乗算。 */
private const val FLING_DECELERATION = 0.90f
private const val SWIPE_AXIS_NONE = 0
private const val SWIPE_AXIS_X = 1
private const val SWIPE_AXIS_Y = 2
private const val SELECTION_PAN_EDGE_CELLS = 3f
/** マウスレポーティング有効時、スワイプを 1 ホイールノッチに換算するピクセル量。 */
private const val MOUSE_WHEEL_STEP_PX = 40f

// alternate scroll (DECSET 1007) でカーソルキーへ読み替えるとき、1 回のジェスチャ
// イベント / 1 フリングフレームで送る上限行数。指を勢いよく走らせたときに矢印キーが
// 数百個 PTY へ流れ込み、TUI 側の描画が追いつかなくなるのを防ぐ。
private const val ARROW_SCROLL_MAX_ROWS = 24

/**
 * ターミナル入力専用 View。
 *
 * 役割:
 *  - 物理キー / OS IME 経由の確定文字を PTY に流す
 *  - タップ / 長押し / ドラッグ / ピンチをジェスチャ検出して
 *    フォーカス・IME 表示・選択開始・スクロール・フォント拡縮に変換する
 *
 * 2 つのキーボードモード:
 *  - [imeEnabled] = false (既定): OS IME 非表示。物理キーは onKeyDown 経由。
 *  - [imeEnabled] = true: BaseInputConnection で IME の commitText / setComposingText を受ける。
 *
 * 受け取るジェスチャ:
 *  - 単タップ : フォーカス確保。IME モードなら IME 表示。選択中なら選択解除。
 *  - 長押し → ドラッグ : テキスト選択 (anchor を長押し点に固定し head を追随)
 *  - 1 本指スワイプ : スクロールバック / 最新へ移動 (lineHeight px ≒ 1 行)
 *  - ハンドル (選択端) ドラッグ : 選択範囲調整
 *  - 2 本指ピンチ : フォントサイズ変更 (8sp〜32sp)
 */
class TerminalInputView(context: Context) : View(context) {

    companion object {
        /**
         * `EditorInfo.privateImeOptions` に載せる「この入力欄は端末だ」の印。
         * 受け手は [com.zerotoship.z2term.ime.Z2ImeService]。
         */
        const val TERMINAL_IME_OPTION = "com.zerotoship.z2term.terminal"
        /** IME のキー入力専用。確定文字や貼り付けは従来の commitText を使う。 */
        const val TERMINAL_KEY_BYTES_ACTION = "com.zerotoship.z2term.KEY_BYTES"
        const val ACCESSIBILITY_SCROLL_X = "com.zerotoship.z2term.SCROLL_X"
        const val ACCESSIBILITY_SCROLL_Y = "com.zerotoship.z2term.SCROLL_Y"
    }

    var session: TerminalSession? = null
        set(value) {
            // 選択の途中で別のタブへ替わっても、元のタブのコピーボタンを隠したままにしない。
            if (field !== value) field?.setSelectionDragging(false)
            field = value
        }

    var ctrlSticky: Boolean = false

    /** sticky Ctrl を確定文字へ 1 回適用したとき呼ばれる (呼び出し側で解除＝ワンショット)。 */
    var onCtrlConsumed: (() -> Unit)? = null

    /**
     * OS IME の**変換中 (確定前) テキスト**が変わったときに呼ばれる。空文字は変換終了/確定。
     * 呼び出し側 (TerminalScreen) がこれを端末のカーソル位置へインライン表示する
     * (内蔵キーボードの composing.text と同じ描画経路)。
     */
    var onComposingChanged: ((CharSequence) -> Unit)? = null

    var imeEnabled: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            // A newly constructed editor is not served yet. restartInput() here can
            // close the previous GUI editor's session and briefly hide the IME.
            if (!isAttachedToWindow) return
            val imm = context.getSystemService(InputMethodManager::class.java)
            imm?.restartInput(this)
            if (!value) {
                imm?.hideSoftInputFromWindow(windowToken, 0)
            }
        }

    private enum class TouchMode { NONE, SELECTING, ADJUSTING_START, ADJUSTING_END }
    private var touchMode = TouchMode.NONE
    private var selectionAnchorRow = 0
    private var selectionAnchorCol = 0
    private var fontPinch: com.zerotoship.z2term.core.FontPinch? = null
    private var initialSpan: Float = 0f
    /**
     * 直前の単タップが「リンクを開いてよいもの」だったか。
     * [GestureDetector.SimpleOnGestureListener.onSingleTapUp] が決め、
     * `onSingleTapConfirmed` (2 度目が来なかったと分かってから) が使う。
     */
    private var linkTapCandidate: Boolean = false
    private var scrollAccumDy: Float = 0f
    // 1 回のスワイプは縦か横のどちらかに決める (斜めに動かしても両方へ動かさない)。
    private var swipeAxis: Int = SWIPE_AXIS_NONE
    private var panFlingPxPerFrame: Float = 0f
    private val panFlingRunnable = object : Runnable {
        override fun run() {
            val sess = session ?: return
            val max = sess.cellMetrics.value.maxScrollXPx
            if (max <= 0f || kotlin.math.abs(panFlingPxPerFrame) < 1f) { panFlingPxPerFrame = 0f; return }
            sess.setScrollX((sess.scrollXPx.value.coerceIn(0f, max) + panFlingPxPerFrame).coerceIn(0f, max))
            panFlingPxPerFrame *= FLING_DECELERATION
            postDelayed(this, 16)
        }
    }
    private var mouseWheelAccumDy: Float = 0f
    private var arrowScrollAccumDy: Float = 0f

    // --- SGR mouse 入力 (opt-in: AppSettings.sgrMouseInputEnabled) のドラッグ状態 ---
    // ON 中 + TUI が mouse capture 有効化中の 1 指 swipe を button 0 の press → button 32 motion
    // 連発 → button 0 release で SGR 送出する。 セル変化のたびに 1 イベントだけ出す
    // (TUI が同じセルへの motion を 1 件として扱える前提)。 ACTION_UP/CANCEL で release。
    private var sgrMouseDragActive = false
    private var sgrMouseLastCol = -1
    private var sgrMouseLastRow = -1

    // --- 選択 UX 補助 (拡大鏡 / 端で自動スクロール) ---
    private var magnifier: android.widget.Magnifier? = null
    private var lastTouchX: Float = 0f
    private var lastTouchY: Float = 0f
    private var autoScrollDir: Int = 0  // -1=最新へ / +1=過去へ / 0=停止
    private var autoScrollRowsPerTick: Int = 1  // 端から離れるほど増やす
    private val autoScrollRunnable = object : Runnable {
        override fun run() {
            val sess = session ?: return
            if (autoScrollDir == 0 || touchMode == TouchMode.NONE) return
            repeat(autoScrollRowsPerTick) { sess.scrollBy(autoScrollDir) }
            applySelectionAt(lastTouchX, lastTouchY)
            showMagnifierAt(lastTouchX, lastTouchY)
            postDelayed(this, AUTO_SCROLL_INTERVAL_MS)
        }
    }

    // --- フリング(慣性スクロール) ---
    // 正 = 過去へ / 負 = 最新へ。1 フレームあたりに進める行数 (小数)。
    private var flingVelocityRows: Float = 0f
    // フリング開始時の指の位置 (alt screen で PTY wheel を送るときの (col,row) を、
    // 画面中央ではなくフリング開始位置のセルに合わせるため。複数ペインを持つ TUI は
    // 受信したセル位置のペインだけをスクロールする設計が多く、画面中央固定だと指の
    // 触れていないペインが慣性段階で勝手にスクロールする副作用を生む。-1f は「未設定
    // → sendMouseWheelRows で画面中央フォールバック」を表す。
    private var flingPxX: Float = -1f
    private var flingPxY: Float = -1f
    private val flingRunnable = object : Runnable {
        override fun run() {
            val sess = session ?: return
            // 選択中・速度ほぼ0 で停止
            if (touchMode != TouchMode.NONE) { flingVelocityRows = 0f; return }
            if (flingVelocityRows > -0.5f && flingVelocityRows < 0.5f) { flingVelocityRows = 0f; return }
            val delta = if (flingVelocityRows > 0)
                flingVelocityRows.toInt().coerceAtLeast(1)
            else
                flingVelocityRows.toInt().coerceAtMost(-1)
            // alt screen + mouseEnabled は scrollback が無いので PTY ホイール送信に振る
            // (alt screen TUI で慣性スクロール感を維持)。座標はフリング開始位置を引き継いで
            // 「指を離したセル」へ送る (複数ペインを持つ TUI が wheel の (col,row) で対象
            // ペインを判定する設計に対応するため。画面中央固定だと触れていないペインが
            // 慣性段階で勝手に動く)。
            if (sess.emulator.mouseEnabled && !sess.emulator.buffer.primaryActive) {
                sendMouseWheelRows(delta, sess, flingPxX, flingPxY)
            } else if (isAlternateScrollActive(sess)) {
                // alt screen + マウスレポート無しの TUI は wheel を受け取れないので、
                // 慣性ぶんもカーソルキー上下として送る ([sendArrowScrollRows])。
                sendArrowScrollRows(delta, sess)
            } else {
                sess.scrollBy(delta)
            }
            flingVelocityRows *= FLING_DECELERATION
            postDelayed(this, 16)
        }
    }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                fontPinch = session?.let { com.zerotoship.z2term.core.FontPinch(it) }
                // ピンチ開始時の指間距離を基準にする。以降は currentSpan/initialSpan の
                // 累積比でサイズを決める。旧実装は detector.scaleFactor (前イベント比) を
                // initial に掛けていたため、ほぼ 1.0 の値が揺れて「ウニョウニョ」していた。
                initialSpan = detector.currentSpan
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val pinch = fontPinch ?: return false
                if (initialSpan <= 0f) return false
                pinch.scale(detector.currentSpan / initialSpan)
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                // 走行中のフリングを止める (タップで即停止)
                flingVelocityRows = 0f
                removeCallbacks(flingRunnable)
                panFlingPxPerFrame = 0f
                removeCallbacks(panFlingRunnable)
                swipeAxis = SWIPE_AXIS_NONE
                scrollAccumDy = 0f
                mouseWheelAccumDy = 0f
                arrowScrollAccumDy = 0f
                return true
            }

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                if (scaleDetector.isInProgress) return false
                val sess = session ?: return false
                val m = sess.cellMetrics.value
                if (m.lineHeight <= 0f) return false
                if (swipeAxis == SWIPE_AXIS_X) {
                    panFlingPxPerFrame = -velocityX / 60f
                    removeCallbacks(panFlingRunnable)
                    post(panFlingRunnable)
                    return true
                }
                val isAltScreen = !sess.emulator.buffer.primaryActive
                // マウスモード中の「上方向フリング (=次へ進む方向)」は primary 画面で
                // scrollback==0 のときだけ no-op (もう過去側に戻る余地が無く、wheel イベントは
                // onScroll で送り済みなので空回りさせない)。scrollback > 0 のときは scrollback
                // fling で最新側へ慣性スクロール、下方向フリングも従来通り scrollback 慣性。
                // alt screen は scrollback が無いので両方向とも [flingRunnable] 内で PTY
                // ホイールへ変換 (慣性スクロール感を維持)。
                if (sess.emulator.mouseEnabled
                    && !isAltScreen
                    && velocityY < 0f
                    && sess.scrollOffset.value == 0
                ) return true
                // velocityY > 0 (指を下へ振る) = 過去へ。/30 で 1 フレームあたり行数へ。
                flingVelocityRows = velocityY / m.lineHeight / 30f
                // フリング開始位置を保存 (alt screen + mouseEnabled で PTY wheel を送るとき、
                // フォーカス枠の上で離した位置をそのまま座標として使うため)。連続フリング時の
                // 端数持ち越しをリセットして方向反転の取りこぼしも防ぐ。
                flingPxX = e2.x
                flingPxY = e2.y
                mouseWheelAccumDy = 0f
                arrowScrollAccumDy = 0f
                removeCallbacks(flingRunnable)
                post(flingRunnable)
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                val sess = session ?: return
                // 慣性スクロール中に長押し選択へ移る場合は止める
                flingVelocityRows = 0f
                removeCallbacks(flingRunnable)
                // SGR mouse 入力 opt-in が ON + TUI が mouse capture 有効化中なら、
                // ロングタップを右クリック (button 2) press+release として送り、 選択開始は
                // しない (1 指でのテキスト選択は opt-in ON では TUI 側に持っていかれる)。
                if (isSgrMouseInputActive(sess) && sendMouseRightClick(e.x, e.y, sess)) {
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    return
                }
                val cell = pixelToAbsCell(e.x, e.y) ?: return
                selectionAnchorRow = cell.first
                selectionAnchorCol = cell.second
                touchMode = TouchMode.SELECTING
                sess.setSelectionDragging(true)
                sess.setSelection(
                    TerminalSelection.of(cell.first, cell.second, cell.first, cell.second)
                )
                lastTouchX = e.x
                lastTouchY = e.y
                showMagnifierAt(e.x, e.y)
                // Haptic feedback (lightweight)
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                val sess = session ?: return false
                if (scaleDetector.isInProgress) return false
                // 選択中のドラッグは onTouchEvent 側で直接処理するためここには来ない。
                val m = sess.cellMetrics.value
                if (m.lineHeight <= 0f) return false
                // SGR mouse 入力 opt-in が ON + TUI が mouse capture 有効化中 + 1 指 swipe なら、
                // 1 指ドラッグを button 0 press → button 32 motion (セル変化のたび) として送る。
                // ACTION_UP/ACTION_CANCEL で button 0 release を送るのは onTouchEvent 側。
                // 2 指 swipe (pointerCount > 1) は wheel として既存経路に任せる。
                if (isSgrMouseInputActive(sess) && e2.pointerCount == 1) {
                    sendSgrMouseDrag(e2.x, e2.y, sess)
                    return true
                }
                if (m.maxScrollXPx > 0f) {
                    if (swipeAxis == SWIPE_AXIS_NONE) {
                        val dx = kotlin.math.abs(e2.x - (e1?.x ?: e2.x))
                        val dy = kotlin.math.abs(e2.y - (e1?.y ?: e2.y))
                        swipeAxis = if (dx > dy) SWIPE_AXIS_X else SWIPE_AXIS_Y
                    }
                    if (swipeAxis == SWIPE_AXIS_X) {
                        val current = sess.scrollXPx.value.coerceIn(0f, m.maxScrollXPx)
                        sess.setScrollX((current + distanceX).coerceIn(0f, m.maxScrollXPx))
                        return true
                    }
                }
                return scrollByDistance(e2.x, e2.y, distanceY)
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val sess = session ?: return false
                // このタップがリンクを開いてよいものかを、ここで決めて [onSingleTapConfirmed]
                // へ渡す。あちらは「2 度目が来なかった」ことしか知らないため。
                linkTapCandidate = false
                // 選択中ならタップで解除 (マウスモードでも選択操作を優先)
                if (sess.selection.value != null) {
                    sess.clearSelection()
                    return true
                }
                // mouse capture を有効化中の TUI なら、タップは左クリック (button 0)
                // press+release を PTY に送る。 0.8.116〜0.8.136 と同じ挙動 (opt-in に依存しない)。
                // 失敗 (scrollback 表示中 / オフスクリーン) なら通常の focus/IME 経路にフォールバック。
                // ロングタップ→右クリック / 1 指 drag→motion は引き続き opt-in
                // (sgrMouseInputEnabled) 配下なので、 単指タップだけは既定で TUI に伝わる。
                if (sess.emulator.mouseEnabled && sendMouseClick(e.x, e.y, sess)) {
                    return true
                }
                // 既にフォーカス済みのタップだけがリンクを開く候補 (フォーカス目的の
                // 初回タップで開くと誤爆になる)。
                linkTapCandidate = isFocused
                if (!isFocused) requestFocus()
                if (imeEnabled) requestKeyboard()
                performClick()
                return true
            }

            /**
             * リンクを開くのは**2 度目が来ないと確かめてから** (0.8.420)。
             *
             * ⚠ 押した瞬間 ([onSingleTapUp]) に開くと、**ダブルタップで単語を選ぼうとした
             * 1 度目でブラウザが起動する**。URL の上は単語選択が一番効いてほしい場所なので、
             * ここだけ「タップが確定してから」に遅らせる (遅れるのはリンクを開くときだけ)。
             */
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                val sess = session ?: return false
                if (!linkTapCandidate) return false
                linkTapCandidate = false
                val cell = pixelToAbsCell(e.x, e.y) ?: return false
                val url = UrlFinder.urlAt(sess.emulator.buffer, cell.first, cell.second)
                    ?: return false
                return openUri(url)
            }

            /**
             * ダブルタップで単語を選ぶ (0.8.420)。長押し → ドラッグより速く、
             * パス 1 つ・ホスト名 1 つを掴むのに要る操作がこれだけになる。
             *
             * ⛔ **マウスを読んでいる TUI からは奪わない** — その手の TUI は自前で
             * ダブルクリックを解釈する (単タップは既に PTY へ送っている)。過去を遡って
             * 見ている間 (scrollback) は PTY へ届かないので、そのときは選択に使う。
             */
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val sess = session ?: return false
                val cell = pixelToAbsCell(e.x, e.y) ?: return false
                if (sess.emulator.mouseEnabled) {
                    val screenRow = cell.first - sess.emulator.buffer.scrollbackSize
                    if (screenRow in 0 until sess.emulator.buffer.rows) return false
                }
                val word = WordFinder.wordAt(sess.emulator.buffer, cell.first, cell.second)
                    ?: return false
                // 掴んだ後にハンドルで伸ばせるよう、長押し選択と同じ状態にしておく。
                selectionAnchorRow = word.startAbsRow
                selectionAnchorCol = word.startCol
                sess.setSelection(word)
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                return true
            }
        }
    )

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        // quick scale (1本指ダブルタップ+ドラッグでズーム) は OFF。有効だと
        // ScaleGestureDetector が単指 DOWN を内部の double-tap 監視に取り込み、
        // GestureDetector.onLongPress が間欠的に発火しなくなる (2本指ピンチ後に
        // 直るのはその状態機械がリセットされるため)。本アプリは 2 本指ピンチのみ
        // 使うので影響なし。
        scaleDetector.isQuickScaleEnabled = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Claim the editor in the same traversal that replaces the GUI input view, so
        // Android does not briefly dismiss the IME between the two input targets.
        if (imeEnabled) {
            requestFocus()
            // GUI のタブから戻ったときは、この後で GUI の受け口が外れてフォーカスが消える (GuiInputView と同じ・1.2.207)。
            post { if (isAttachedToWindow && imeEnabled && !isFocused) requestFocus() }
        }
    }

    override fun onCheckIsTextEditor(): Boolean = imeEnabled

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        if (!imeEnabled) return null
        // **確定前のインライン変換を出すために TYPE_NULL をやめて通常のテキスト入力にする**。
        // TYPE_NULL だと多くの IME が変換 (composing) を行わず、日本語や予測入力が確定前に
        // 端末へ出なかった。FORCE_ASCII も外す (日本語を潰し、変換を抑制するため)。
        // NO_SUGGESTIONS はラテン文字のオートコレクトでコマンドが化けるのを避けるため付ける
        // (CJK の変換自体は主要 IME では維持される)。
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_VARIATION_NORMAL or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = (
            EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                EditorInfo.IME_FLAG_NO_FULLSCREEN or
                EditorInfo.IME_ACTION_NONE
            )
        // ⚠ **ここはテキスト欄ではなく端末だ**と入力メソッドへ知らせる印 ([TERMINAL_IME_OPTION])。
        // 端末は編集中の文字列 (editable) を持たないので `getTextBeforeCursor` が常に空で、
        // 「カーソル前を数えてから消す」形の操作 (単語削除・行削除) が組み立てられない。
        // 印を見た z2term キーボードは、削除の指示ではなく Ctrl+W / Ctrl+U を**制御コードのまま**
        // 送ってくる (どこまで消すかは shell が決める = 内蔵キーボードのときと同じ結果になる)。
        outAttrs.privateImeOptions = TERMINAL_IME_OPTION
        return TerminalInputConnection(this)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val sess = session ?: return super.onKeyDown(keyCode, event)
        AndroidKeyMapper.mapKeyEvent(event, ctrlSticky) { key ->
            sess.emulator.cursorKeyBytes(key)
        } ?: return super.onKeyDown(keyCode, event)
        // ブロードキャスト中は受け取る端末ごとに組み直す (矢印は端末ごとの DECCKM に従う)。
        com.zerotoship.z2term.workspace.Broadcast.writeKey(sess) { t ->
            AndroidKeyMapper.mapKeyEvent(event, ctrlSticky) { key -> t.emulator.cursorKeyBytes(key) }
        }
        if (ctrlSticky) onCtrlConsumed?.invoke()
        return true
    }

    fun requestKeyboard() {
        if (!imeEnabled) return
        if (!isFocused) requestFocus()
        val imm = context.getSystemService(InputMethodManager::class.java)
        imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }

    /** OS ソフトキーボードを明示的に隠す (設定シートを開くときなど)。 */
    fun hideKeyboard() {
        val imm = context.getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(windowToken, 0)
    }

    // タップのクリック通知 (performClick) は GestureDetector の onSingleTapUp で出している。
    // lint はこのメソッド本体しか見ないため検出できず誤検知になる。
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked

        // ハンドル当たり判定は DOWN のみ
        if (action == MotionEvent.ACTION_DOWN) {
            val handle = hitTestHandle(event.x, event.y)
            if (handle != null) {
                touchMode = when (handle) {
                    Handle.START -> TouchMode.ADJUSTING_START
                    Handle.END -> TouchMode.ADJUSTING_END
                }
                session?.setSelectionDragging(true)
            }
        }

        // 選択中 (長押し選択 / ハンドル調整) は detectors を通さず直接処理する。
        // GestureDetector は onLongPress 後 onScroll を送らない (mInLongPress) ため、
        // SELECTING のドラッグ追従もここで生 MOTION_MOVE から処理する。
        if (touchMode != TouchMode.NONE) {
            when (action) {
                MotionEvent.ACTION_MOVE -> {
                    applySelectionAt(event.x, event.y)
                    updateEdgeAutoScroll(event.x, event.y)
                    showMagnifierAt(event.x, event.y)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    endSelectionGesture()
                }
            }
            return true
        }

        scaleDetector.onTouchEvent(event)
        if (!scaleDetector.isInProgress) {
            gestureDetector.onTouchEvent(event)
        }
        // SGR mouse drag (button 32) 送信中の指離し / キャンセルは button 0 release で確定。
        // onSingleTapUp / onLongPress のタップ系には乗らないので onTouchEvent 側で拾う。
        if (sgrMouseDragActive &&
            (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
        ) {
            val sess = session
            if (sess != null) sendSgrMouseDragRelease(event.x, event.y, sess)
            sgrMouseDragActive = false
            sgrMouseLastCol = -1
            sgrMouseLastRow = -1
        }
        return true
    }

    /**
     * SGR mouse 入力 opt-in (AppSettings.sgrMouseInputEnabled) が ON で、
     * かつ TUI が `?1000`/`?1002`/`?1003`/`?1006` で mouse capture を有効化中か。
     */
    private fun isSgrMouseInputActive(sess: TerminalSession): Boolean =
        sess.emulator.mouseEnabled &&
            sess.settingsFlow.value.sgrMouseInputEnabled

    /**
     * SGR mouse のロングタップ→右クリック (button 2) press+release を PTY へ送る。
     * scrollback 表示中で画面外のタップなら false を返す (呼び出し側で既存挙動へフォールバック)。
     */
    private fun sendMouseRightClick(x: Float, y: Float, sess: TerminalSession): Boolean {
        val cell = pixelToAbsCell(x, y) ?: return false
        val emu = sess.emulator
        val screenRow = cell.first - emu.buffer.scrollbackSize
        if (screenRow !in 0 until emu.buffer.rows) return false
        val col = cell.second.coerceIn(0, emu.buffer.columns - 1)
        val press = emu.encodeMouseEvent(
            button = com.zerotoship.z2term.emulator.TerminalEmulator.MOUSE_BTN_RIGHT,
            col0 = col, row0 = screenRow, press = true
        ) ?: return false
        sess.writeBytes(press)
        val release = emu.encodeMouseEvent(
            button = com.zerotoship.z2term.emulator.TerminalEmulator.MOUSE_BTN_RIGHT,
            col0 = col, row0 = screenRow, press = false
        )
        if (release != null) sess.writeBytes(release)
        return true
    }

    /**
     * SGR mouse の 1 指ドラッグを PTY へ送る。
     *
     * 初回呼び出し時に **press** (`\x1b[<0;col;row M`) を送って drag を開始し、
     * 2 回目以降はセルが変化したときだけ **motion** (`\x1b[<32;col;row M`) を送る。
     * release (`\x1b[<0;col;row m`) は onTouchEvent の ACTION_UP/ACTION_CANCEL 側で送る。
     *
     * scrollback 表示中で画面外のセルは無視 (drag は始めない)。
     */
    private fun sendSgrMouseDrag(x: Float, y: Float, sess: TerminalSession) {
        val cell = pixelToAbsCell(x, y) ?: return
        val emu = sess.emulator
        val screenRow = cell.first - emu.buffer.scrollbackSize
        if (screenRow !in 0 until emu.buffer.rows) return
        val col = cell.second.coerceIn(0, emu.buffer.columns - 1)
        if (!sgrMouseDragActive) {
            val press = emu.encodeMouseEvent(
                button = com.zerotoship.z2term.emulator.TerminalEmulator.MOUSE_BTN_LEFT,
                col0 = col, row0 = screenRow, press = true
            ) ?: return
            sess.writeBytes(press)
            sgrMouseDragActive = true
            sgrMouseLastCol = col
            sgrMouseLastRow = screenRow
            return
        }
        if (col == sgrMouseLastCol && screenRow == sgrMouseLastRow) return
        val motion = emu.encodeMouseEvent(
            button = com.zerotoship.z2term.emulator.TerminalEmulator.MOUSE_BTN_LEFT,
            col0 = col, row0 = screenRow, press = true, motion = true
        ) ?: return
        sess.writeBytes(motion)
        sgrMouseLastCol = col
        sgrMouseLastRow = screenRow
    }

    /**
     * SGR mouse drag 中の指離し / キャンセル時に button 0 release を送る。
     * [sendSgrMouseDrag] とは違い座標が画面外でも最後の有効セル位置で送る (途中で view 外に
     * 抜けたまま離した場合に release が抜けて TUI 側で stuck することを防ぐ)。
     */
    private fun sendSgrMouseDragRelease(x: Float, y: Float, sess: TerminalSession) {
        val emu = sess.emulator
        val cols = emu.buffer.columns.coerceAtLeast(1)
        val rows = emu.buffer.rows.coerceAtLeast(1)
        val cell = pixelToAbsCell(x, y)
        val (col, screenRow) = if (cell != null) {
            val sr = cell.first - emu.buffer.scrollbackSize
            if (sr in 0 until rows) {
                cell.second.coerceIn(0, cols - 1) to sr
            } else {
                sgrMouseLastCol.coerceIn(0, cols - 1) to sgrMouseLastRow.coerceIn(0, rows - 1)
            }
        } else {
            sgrMouseLastCol.coerceIn(0, cols - 1) to sgrMouseLastRow.coerceIn(0, rows - 1)
        }
        val release = emu.encodeMouseEvent(
            button = com.zerotoship.z2term.emulator.TerminalEmulator.MOUSE_BTN_LEFT,
            col0 = col, row0 = screenRow, press = false
        ) ?: return
        sess.writeBytes(release)
    }

    /** 現在の touchMode に応じて (x,y) のセルへ選択を反映する。 */
    private fun applySelectionAt(x: Float, y: Float) {
        val sess = session ?: return
        lastTouchX = x
        lastTouchY = y
        // 折り返しなしで画面の端まで選んだら、続きが見えるように横へ動かす。
        val metrics = sess.cellMetrics.value
        if (metrics.maxScrollXPx > 0f) {
            val edge = metrics.cellW * SELECTION_PAN_EDGE_CELLS
            val step = when {
                x < edge -> -metrics.cellW
                x > width - edge -> metrics.cellW
                else -> 0f
            }
            if (step != 0f) {
                val current = sess.scrollXPx.value.coerceIn(0f, metrics.maxScrollXPx)
                sess.setScrollX((current + step).coerceIn(0f, metrics.maxScrollXPx))
            }
        }
        val cell = pixelToAbsCell(x, y) ?: return
        val sel = sess.selection.value
        val newSel = when (touchMode) {
            TouchMode.SELECTING ->
                TerminalSelection.of(selectionAnchorRow, selectionAnchorCol, cell.first, cell.second)
            TouchMode.ADJUSTING_START ->
                if (sel != null) TerminalSelection.of(cell.first, cell.second, sel.endAbsRow, sel.endCol) else null
            TouchMode.ADJUSTING_END ->
                if (sel != null) TerminalSelection.of(sel.startAbsRow, sel.startCol, cell.first, cell.second) else null
            TouchMode.NONE -> null
        } ?: return
        sess.setSelection(newSel)
    }

    /**
     * 指が画面上下端付近にあるとき、距離に応じた速度で自動スクロールして選択を伸ばす。
     * 画面外へ引っ張るほど速くなる (端内=1行, 画面外近=2, 中=3, 遠=5 行/tick)。
     * 大量スクロールバックでも端の外へ引っ張れば一気に遡れる。
     */
    private fun updateEdgeAutoScroll(x: Float, y: Float) {
        lastTouchX = x
        lastTouchY = y
        val m = session?.cellMetrics?.value ?: return
        val edge = (m.lineHeight * 2.5f).coerceAtLeast(80f)
        val (dir, rows) = when {
            y < 0 -> +1 to speedForDistance(-y, m.lineHeight)
            y < edge -> +1 to 1
            y > height -> -1 to speedForDistance(y - height, m.lineHeight)
            y > height - edge -> -1 to 1
            else -> 0 to 1
        }
        autoScrollRowsPerTick = rows
        if (dir != autoScrollDir) {
            autoScrollDir = dir
            removeCallbacks(autoScrollRunnable)
            if (dir != 0) post(autoScrollRunnable)
        }
    }

    /** 画面外へのはみ出し距離 [dist] (px) を 1tick あたりの行数へ。 */
    private fun speedForDistance(dist: Float, lineHeight: Float): Int = when {
        dist < lineHeight * 2 -> 2
        dist < lineHeight * 5 -> 3
        else -> 5
    }

    /** 選択ジェスチャ終了: 自動スクロール停止 + 拡大鏡を消す (選択結果は保持)。 */
    private fun endSelectionGesture() {
        touchMode = TouchMode.NONE
        autoScrollDir = 0
        removeCallbacks(autoScrollRunnable)
        dismissMagnifier()
        session?.setSelectionDragging(false)
    }

    // ---- 拡大鏡 (Magnifier) -------------------------------------------------

    /**
     * 端末を描画している View (Compose の AndroidComposeView) を拡大対象にする。
     * この View 自身は透明オーバーレイで文字を描かないため、親方向へ辿って
     * 実際に端末を描く View を探す。
     */
    private fun terminalDrawingView(): View {
        var p = parent
        while (p is View) {
            if (p.javaClass.simpleName.contains("AndroidComposeView")) return p
            p = p.parent
        }
        return rootView
    }

    private fun showMagnifierAt(x: Float, y: Float) {
        runCatching {
            val drawView = terminalDrawingView()
            val mag = magnifier ?: android.widget.Magnifier(drawView).also { magnifier = it }
            // この View 座標 → 拡大対象 View 座標へ変換
            val mine = IntArray(2); getLocationInWindow(mine)
            val theirs = IntArray(2); drawView.getLocationInWindow(theirs)
            val sx = x + (mine[0] - theirs[0])
            val sy = y + (mine[1] - theirs[1])
            // 拡大鏡ウィンドウを指の真上へ固定オフセットで出す。2 引数版は OEM 既定の
            // 位置任せで「バラバラ」になり、指で隠れることがあるため 4 引数版(API 29+)で
            // 拡大鏡中心を明示する。表示元(sx,sy)はそのまま、ウィンドウだけ上へずらす。
            val density = resources.displayMetrics.density
            val lift = mag.height / 2f + 24f * density
            val magCenterY = (sy - lift).coerceAtLeast(mag.height / 2f)
            mag.show(sx, sy, sx, magCenterY)
        }
    }

    private fun dismissMagnifier() {
        magnifier?.dismiss()
    }

    // ジェスチャ除外領域は onLayout のたびに設定し直すが、毎回 Rect とリストを作ると
    // レイアウト経路でゴミが出続ける (キーボード開閉やリサイズのたびに発火する)。
    // 内容だけ書き換えて使い回す。
    private val gestureExclusionLeft = android.graphics.Rect()
    private val gestureExclusionRight = android.graphics.Rect()
    private val gestureExclusionRects = listOf(gestureExclusionLeft, gestureExclusionRight)

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        // 画面左右端のシステム「戻る」ジェスチャ領域を除外し、端ぴったりでも
        // 長押し選択を開始できるようにする (API 29+)。端の縦帯のみ対象。
        val strip = (40 * resources.displayMetrics.density).toInt()
        gestureExclusionLeft.set(0, 0, strip, height)
        gestureExclusionRight.set(width - strip, 0, width, height)
        systemGestureExclusionRects = gestureExclusionRects
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(autoScrollRunnable)
        removeCallbacks(flingRunnable)
        removeCallbacks(panFlingRunnable)
        magnifier?.dismiss()
        magnifier = null
        session?.setSelectionDragging(false)
    }

    /** Share scrollback / wheel / alternate-scroll routing with accessibility; never send a drag. */
    private fun scrollByDistance(x: Float, y: Float, distanceY: Float): Boolean {
        val sess = session ?: return false
        val m = sess.cellMetrics.value
        if (m.lineHeight <= 0f || touchMode != TouchMode.NONE) return false
        // マウスレポーティング有効時のスワイプ処理:
        //  - **alt screen** (`primaryActive == false`) は scrollback が存在しないので
        //    **両方向**を PTY へ wheel として送る。
        //  - **primary 画面** は **前景に子プロセスが居る** (= PTY の tcgetpgrp が
        //    シェル PID 以外を返す) ときだけ、上方向 (`distanceY > 0`) かつ scrollback
        //    の最下端 (`scrollOffset == 0`) で wheel-down を送る。前景が対話シェル
        //    自身に戻っている (子プロセス exit 済み) ときに `mouseEnabled` が stale で
        //    残っていても wheel を送らず scrollback に倒し、`\e[<…M` がプロンプトに
        //    流出するのを防ぐ。scrollback > 0 のときは上方向も scrollback で「最新側
        //    へ戻る」操作として吸収する (writeBytes が scrollback リセットを含むため、
        //    scrollback 表示中に wheel を流すと最下端へジャンプする違和感の原因になる)。
        //    下方向 (`distanceY < 0`) は常に scrollback フォールバック (多くの読み物
        //    TUI が wheel-up を端末 scrollback に任せる設計のため)。
        val isAltScreen = !sess.emulator.buffer.primaryActive
        val atBottom = sess.scrollOffset.value == 0
        if (sess.emulator.mouseEnabled) {
            if (isAltScreen) {
                sendMouseWheelFromSwipe(x, y, distanceY, sess)
                return true
            }
            if (distanceY > 0f && atBottom && sess.hasForegroundChild) {
                sendMouseWheelFromSwipe(x, y, distanceY, sess)
                return true
            }
        }
        // マウスレポートを使わない alt screen TUI (全画面の pager / エディタ /
        // 全文表示など) は scrollback が無いためスワイプが完全に無反応になる。
        // alternate scroll (DECSET 1007) が有効ならカーソルキー上下へ読み替える。
        if (isAlternateScrollActive(sess)) {
            sendArrowScrollFromSwipe(distanceY, sess)
            return true
        }
        // 通常のドラッグ / scrollback で過去を見ている間 / マウスモードでも下方向は
        // ターミナルをスクロール。
        scrollAccumDy += distanceY
        val rowDelta = (scrollAccumDy / m.lineHeight).toInt()
        if (rowDelta != 0) {
            // distanceY > 0 (指が上に動いた = 最新へ) → scrollOffset 減少
            // distanceY < 0 (指が下に動いた = 過去へ) → scrollOffset 増加
            sess.scrollBy(-rowDelta)
            scrollAccumDy -= rowDelta * m.lineHeight
        }
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = TerminalInputView::class.java.name
        val sess = session ?: return
        if (sess.cellMetrics.value.lineHeight <= 0f) return
        val interactive = (sess.emulator.mouseEnabled &&
            (!sess.emulator.buffer.primaryActive || sess.hasForegroundChild)) || isAlternateScrollActive(sess)
        val backward = sess.scrollOffset.value < sess.emulator.buffer.scrollbackSize || interactive
        val forward = sess.scrollOffset.value > 0 || interactive
        info.isScrollable = backward || forward
        if (backward) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        }
        if (forward) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        }
        // The compat flag/argument supports older Android; publish the framework flag on API 35 too.
        AccessibilityNodeInfoCompat.wrap(info).isGranularScrollingSupported = true
        if (Build.VERSION.SDK_INT >= 35) info.isGranularScrollingSupported = true
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val direction = when (action) {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id,
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -1f
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id,
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 1f
            else -> return super.performAccessibilityAction(action, arguments)
        }
        val amount = when {
            Build.VERSION.SDK_INT >= 35 && arguments?.containsKey(AccessibilityNodeInfo.ACTION_ARGUMENT_SCROLL_AMOUNT_FLOAT) == true ->
                arguments.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_SCROLL_AMOUNT_FLOAT)
            else -> arguments?.getFloat(AccessibilityNodeInfoCompat.ACTION_ARGUMENT_SCROLL_AMOUNT_FLOAT, 1f) ?: 1f
        }
        if (!amount.isFinite() || amount <= 0f || height <= 0) return false
        val sess = session ?: return false
        if (sess.emulator.buffer.primaryActive) {
            if (direction < 0 && sess.scrollOffset.value >= sess.emulator.buffer.scrollbackSize) return false
            if (direction > 0 && sess.scrollOffset.value == 0 &&
                !(sess.emulator.mouseEnabled && sess.hasForegroundChild)) return false
        }
        flingVelocityRows = 0f
        removeCallbacks(flingRunnable)
        val location = IntArray(2).also(::getLocationOnScreen)
        val x = arguments?.getInt(ACCESSIBILITY_SCROLL_X, location[0] + width / 2) ?: location[0] + width / 2
        val y = arguments?.getInt(ACCESSIBILITY_SCROLL_Y, location[1] + height / 2) ?: location[1] + height / 2
        val before = sess.scrollOffset.value
        val accepted = scrollByDistance((x - location[0]).toFloat(), (y - location[1]).toFloat(),
            direction * height * amount.coerceAtMost(4f))
        if (accepted && before != sess.scrollOffset.value && parent != null) {
            @Suppress("DEPRECATION")
            val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_VIEW_SCROLLED)
            event.setSource(this)
            event.className = javaClass.name
            event.packageName = context.packageName
            val lineHeight = sess.cellMetrics.value.lineHeight
            event.scrollY = ((sess.emulator.buffer.scrollbackSize - sess.scrollOffset.value) * lineHeight).toInt()
            event.maxScrollY = (sess.emulator.buffer.scrollbackSize * lineHeight).toInt()
            event.scrollDeltaY = ((before - sess.scrollOffset.value) * lineHeight).toInt()
            parent?.requestSendAccessibilityEvent(this, event)
        }
        return accepted
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private enum class Handle { START, END }

    /**
     * 選択端ハンドルの当たり判定。掴みやすいよう判定半径を広く取り (≒ 3 セル分)、
     * 「ハンドルそのもの」でなく **末端付近をドラッグ** すれば調整に入れるようにする。
     * 両端が範囲内なら近い方を選ぶ。左端 (col 0) でも掴めるよう x はクランプしない。
     */
    private fun hitTestHandle(x: Float, y: Float): Handle? {
        val sess = session ?: return null
        val sel = sess.selection.value ?: return null
        val m = sess.cellMetrics.value
        if (m.cellW <= 0f || m.lineHeight <= 0f) return null

        val topAbsRow = currentTopAbsRow(sess, m) ?: return null
        // 半径は行高 2.2 倍と 96px の大きい方。指の腹で確実に掴めるサイズ。
        val radius = (m.lineHeight * 2.2f).coerceAtLeast(96f)
        val r2 = radius * radius

        val hPad = m.horizontalPaddingPx - sess.scrollXPx.value.coerceIn(0f, m.maxScrollXPx)
        var startD = Float.MAX_VALUE
        val startCanvasRow = sel.startAbsRow - topAbsRow
        if (startCanvasRow in 0 until m.canvasRows) {
            val sx = sel.startCol * m.cellW + hPad
            val sy = (startCanvasRow + 1) * m.lineHeight
            startD = (x - sx) * (x - sx) + (y - sy) * (y - sy)
        }
        var endD = Float.MAX_VALUE
        val endCanvasRow = sel.endAbsRow - topAbsRow
        if (endCanvasRow in 0 until m.canvasRows) {
            val ex = (sel.endCol + 1) * m.cellW + hPad
            val ey = (endCanvasRow + 1) * m.lineHeight
            endD = (x - ex) * (x - ex) + (y - ey) * (y - ey)
        }
        return when {
            startD > r2 && endD > r2 -> null
            startD <= endD -> Handle.START
            else -> Handle.END
        }
    }

    /**
     * マウスクリックをエミュレータに送る。
     *
     * 動作:
     *  - タップ位置 → セル座標 (画面内 row/col)
     *  - emulator.encodeMouseEvent(button=0) で press + release のバイト列を作り PTY へ
     *
     * 制約:
     *  - scrollback 表示中 (scrollOffset > 0) でタップ位置が画面外なら送らない
     *  - 画面サイズが 0 や cellMetrics 未計測の場合も送らない
     *
     * @return 実際に PTY 送信したら true
     */
    /** URL / OSC8 リンクを外部アプリ (ブラウザ等) で開く。開けたら true。 */
    private fun openUri(raw: String): Boolean {
        val uri = runCatching { raw.toUri() }.getOrNull() ?: return false
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    /**
     * マウスレポーティング有効時のスワイプを SGR ホイールイベント (button 64/65) へ変換し
     * PTY へ送る。
     *
     * GestureDetector.onScroll の distanceY 符号: `> 0` = 指が上に動いた = ユーザー視点で
     * 「次へ進めたい」= wheel-down (button 65) を送る。`< 0` = 指が下に動いた = ユーザー
     * 視点で「過去/上へ戻りたい」= wheel-up (button 64) を送る。
     *
     * 呼び出し元の振り分け方針:
     *  - primary 画面では「次へ」(distanceY > 0) のみここに渡す (戻り方向は scrollback に
     *    任せる方が多くの読み物 TUI の流儀に合う)。
     *  - alt screen は scrollback が無いので両方向ともここへ渡す。
     *
     * [MOUSE_WHEEL_STEP_PX] ぶんスワイプするごとに 1 ノッチ送る (長いスワイプ = 多行送り)。
     * 端数は [mouseWheelAccumDy] に符号付きで持ち越す。途中で方向が反転した場合は
     * 自然に打ち消し合うので明示リセットは不要。
     */
    private fun sendMouseWheelFromSwipe(
        x: Float,
        y: Float,
        distanceY: Float,
        sess: TerminalSession
    ) {
        if (distanceY == 0f) return
        mouseWheelAccumDy += distanceY
        // 符号付き整数除算は 0 へ向かう truncation (+45/40 = 1, -45/40 = -1)。
        val notches = (mouseWheelAccumDy / MOUSE_WHEEL_STEP_PX).toInt()
        if (notches == 0) return
        // 座標は画面内セルに丸める。pixelToAbsCell は absolute row を返すので
        // 画面 row へ落とす (scrollback 表示中でも画面内 0..rows-1 に収まるよう coerce)。
        val emu = sess.emulator
        val buf = emu.buffer
        val cell = pixelToAbsCell(x, y)
        val screenRow0 = if (cell != null) {
            (cell.first - buf.scrollbackSize).coerceIn(0, (buf.rows - 1).coerceAtLeast(0))
        } else 0
        val col0 = cell?.second?.coerceIn(0, (buf.columns - 1).coerceAtLeast(0)) ?: 0
        val button = if (notches > 0)
            com.zerotoship.z2term.emulator.TerminalEmulator.MOUSE_BTN_WHEEL_DOWN
        else
            com.zerotoship.z2term.emulator.TerminalEmulator.MOUSE_BTN_WHEEL_UP
        repeat(kotlin.math.abs(notches)) {
            val bytes = emu.encodeMouseEvent(
                button = button,
                col0 = col0, row0 = screenRow0, press = true
            ) ?: return@repeat
            sess.writeBytes(bytes)
        }
        mouseWheelAccumDy -= notches * MOUSE_WHEEL_STEP_PX
    }

    /**
     * フリング (慣性) を 1 フレームぶんホイールイベントとして PTY へ送るヘルパ。
     * [rowDelta] は scrollback semantics と同じく **正 = 過去方向 / 負 = 最新方向**。
     * alt screen + mouseEnabled での [flingRunnable] から呼ぶ (scrollback が無い分の代替)。
     *
     * [px]/[py] はフリング開始時の指のピクセル座標 ([onFling] で保存)。複数ペインを持つ
     * TUI は wheel が届いたセル位置のペインだけをスクロールする設計が多いため、慣性も
     * 「指を離したセル」へ送る必要がある。[pixelToAbsCell] が null (例: 未設定の -1f や
     * view 外) の場合のみ画面中央へフォールバック。
     */
    private fun sendMouseWheelRows(rowDelta: Int, sess: TerminalSession, px: Float, py: Float) {
        if (rowDelta == 0) return
        val emu = sess.emulator
        val buf = emu.buffer
        val rows = buf.rows.coerceAtLeast(1)
        val cols = buf.columns.coerceAtLeast(1)
        val cell = if (px >= 0f && py >= 0f) pixelToAbsCell(px, py) else null
        val row0 = if (cell != null) {
            (cell.first - buf.scrollbackSize).coerceIn(0, rows - 1)
        } else (rows / 2).coerceIn(0, rows - 1)
        val col0 = cell?.second?.coerceIn(0, cols - 1) ?: (cols / 2).coerceIn(0, cols - 1)
        // rowDelta > 0 (過去方向) = TUI 視点では wheel-up
        // rowDelta < 0 (最新方向) = TUI 視点では wheel-down
        val button = if (rowDelta > 0)
            com.zerotoship.z2term.emulator.TerminalEmulator.MOUSE_BTN_WHEEL_UP
        else
            com.zerotoship.z2term.emulator.TerminalEmulator.MOUSE_BTN_WHEEL_DOWN
        repeat(kotlin.math.abs(rowDelta)) {
            val bytes = emu.encodeMouseEvent(
                button = button, col0 = col0, row0 = row0, press = true
            ) ?: return@repeat
            sess.writeBytes(bytes)
        }
    }

    /**
     * alt screen 表示中 + マウスレポート OFF + alternate scroll (DECSET 1007) 有効か。
     *
     * この 3 つが揃うときだけスワイプをカーソルキー上下へ読み替える。alt screen には
     * scrollback が無いので読み替えないとスワイプが無反応になり、逆にマウスレポートを
     * 有効化している TUI へは wheel をそのまま送った方が正確 (水平位置やペインの区別が
     * 効く) なので、そちらを優先する。
     */
    private fun isAlternateScrollActive(sess: TerminalSession): Boolean {
        val emu = sess.emulator
        return !emu.buffer.primaryActive && !emu.mouseEnabled && emu.alternateScrollMode
    }

    /**
     * スワイプ量 [distanceY] (px, 正 = 指が上へ = 先へ進む方向) をカーソルキー上下へ
     * 読み替えて送る。1 行ぶん動かすごとに 1 個送るので、指の移動量と TUI 側の
     * スクロール量が 1:1 になり「掴んで動かす」感覚になる。
     */
    private fun sendArrowScrollFromSwipe(distanceY: Float, sess: TerminalSession) {
        if (distanceY == 0f) return
        val lineHeight = sess.cellMetrics.value.lineHeight
        if (lineHeight <= 0f) return
        arrowScrollAccumDy += distanceY
        val rowDelta = (arrowScrollAccumDy / lineHeight).toInt()
        if (rowDelta == 0) return
        arrowScrollAccumDy -= rowDelta * lineHeight
        // distanceY > 0 (指が上へ) は「先へ進む」= scrollback semantics では負。
        sendArrowScrollRows(-rowDelta, sess)
    }

    /**
     * カーソルキー上下を [rowDelta] 行ぶん PTY へ送る。[rowDelta] は scrollback semantics と
     * 同じく **正 = 過去方向 (= カーソルキー上) / 負 = 最新方向 (= カーソルキー下)**。
     *
     * 1 行 = 1 個なので、まとめて 1 回の write にする (行ごとに write すると PTY への
     * 書き込み回数だけ増えて取りこぼしやすくなる)。
     */
    private fun sendArrowScrollRows(rowDelta: Int, sess: TerminalSession) {
        if (rowDelta == 0) return
        val key = if (rowDelta > 0)
            com.zerotoship.z2term.emulator.TerminalEmulator.CursorKey.UP
        else
            com.zerotoship.z2term.emulator.TerminalEmulator.CursorKey.DOWN
        val one = sess.emulator.cursorKeyBytes(key)
        val count = kotlin.math.abs(rowDelta).coerceAtMost(ARROW_SCROLL_MAX_ROWS)
        val out = ByteArray(one.size * count)
        for (i in 0 until count) System.arraycopy(one, 0, out, i * one.size, one.size)
        sess.writeBytes(out)
    }

    private fun sendMouseClick(x: Float, y: Float, sess: TerminalSession): Boolean {
        val cell = pixelToAbsCell(x, y) ?: return false
        val emu = sess.emulator
        val screenRow = cell.first - emu.buffer.scrollbackSize
        if (screenRow !in 0 until emu.buffer.rows) return false
        val col = cell.second.coerceIn(0, emu.buffer.columns - 1)
        val press = emu.encodeMouseEvent(
            button = com.zerotoship.z2term.emulator.TerminalEmulator.MOUSE_BTN_LEFT,
            col0 = col, row0 = screenRow, press = true
        ) ?: return false
        sess.writeBytes(press)
        val release = emu.encodeMouseEvent(
            button = com.zerotoship.z2term.emulator.TerminalEmulator.MOUSE_BTN_LEFT,
            col0 = col, row0 = screenRow, press = false
        )
        if (release != null) sess.writeBytes(release)
        return true
    }

    private fun pixelToAbsCell(x: Float, y: Float): Pair<Int, Int>? {
        val sess = session ?: return null
        val m = sess.cellMetrics.value
        if (m.cellW <= 0f || m.lineHeight <= 0f) return null
        val topAbsRow = currentTopAbsRow(sess, m) ?: return null
        val canvasRow = (y / m.lineHeight).toInt().coerceIn(0, m.canvasRows - 1)
        // 描画は hPad 分右へずらしているので、タッチ x から余白を引いて列へ変換。
        val scrollX = sess.scrollXPx.value.coerceIn(0f, m.maxScrollXPx)
        val lastCol = maxOf(m.canvasCols, m.contentCols) - 1
        val canvasCol = ((x + scrollX - m.horizontalPaddingPx) / m.cellW).toInt().coerceIn(0, lastCol)
        return (topAbsRow + canvasRow) to canvasCol
    }

    private fun currentTopAbsRow(sess: TerminalSession, m: com.zerotoship.z2term.core.CellMetrics): Int? {
        if (m.canvasRows <= 0) return null
        val emu = sess.emulator
        val buf = emu.buffer
        val scrollOffset = sess.scrollOffset.value
        val cursorAbsRow = buf.scrollbackSize + emu.cursorRow
        val bottomAbsRow = if (scrollOffset == 0) {
            cursorAbsRow.coerceAtLeast(buf.scrollbackSize + m.canvasRows - 1)
        } else {
            buf.scrollbackSize + buf.rows - 1 - scrollOffset
        }
        return bottomAbsRow - m.canvasRows + 1
    }
}

private class TerminalInputConnection(
    private val targetView: TerminalInputView
) : BaseInputConnection(targetView, /* fullEditor = */ true) {

    private val session: TerminalSession? get() = targetView.session

    override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
        val r = super.setComposingText(text, newCursorPosition)
        // 変換中テキストは PTY へは送らず、端末カーソル位置へインライン表示するだけ。
        // ⚠ 飾り (注目している文節の背景色) も渡す。後から書き換えられないよう写しにする。
        targetView.onComposingChanged?.invoke(if (text == null) "" else android.text.SpannedString(text))
        return r
    }

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
        super.commitText(text, newCursorPosition)
        flushEditable()
        // 確定したのでインライン表示を消す。
        targetView.onComposingChanged?.invoke("")
        return true
    }

    override fun finishComposingText(): Boolean {
        super.finishComposingText()
        flushEditable()
        targetView.onComposingChanged?.invoke("")
        return true
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        super.deleteSurroundingText(beforeLength, afterLength)
        if (beforeLength > 0) {
            val sess = session
            if (sess != null) {
                val bs = ByteArray(beforeLength) { 0x7F }
                com.zerotoship.z2term.workspace.Broadcast.write(sess, bs)
            }
        }
        return true
    }

    override fun performPrivateCommand(action: String?, data: android.os.Bundle?): Boolean {
        if (action != TerminalInputView.TERMINAL_KEY_BYTES_ACTION) {
            return super.performPrivateCommand(action, data)
        }
        val bytes = data?.getByteArray("bytes") ?: return false
        val sess = session ?: return false
        if (bytes.isNotEmpty()) {
            com.zerotoship.z2term.workspace.Broadcast.write(sess, bytes)
            if (targetView.ctrlSticky) targetView.onCtrlConsumed?.invoke()
        }
        return true
    }

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val sess = session
            if (sess != null) {
                val bytes = AndroidKeyMapper.mapKeyEvent(event, targetView.ctrlSticky) { key ->
                    sess.emulator.cursorKeyBytes(key)
                }
                if (bytes != null) {
                    val sticky = targetView.ctrlSticky
                    com.zerotoship.z2term.workspace.Broadcast.writeKey(sess) { t ->
                        AndroidKeyMapper.mapKeyEvent(event, sticky) { key -> t.emulator.cursorKeyBytes(key) }
                    }
                    if (targetView.ctrlSticky) targetView.onCtrlConsumed?.invoke()
                    return true
                }
            }
        }
        return super.sendKeyEvent(event)
    }

    private fun flushEditable() {
        val editable = editable ?: return
        if (editable.isEmpty()) return
        val raw = editable.toString()
        editable.clear()
        val sess = session ?: return
        // sticky Ctrl が ON のときは、OS IME の確定文字を制御コードに変換して送る。
        // (システムキーボードでも内蔵 CTRL ボタン → c で Ctrl+C が効くようにする。
        //  GUI 側 GuiInputConnection.sendAsKeysyms と同じワンショット方式。)
        if (targetView.ctrlSticky) {
            val out = ArrayList<Byte>(raw.length)
            for (ch in raw) {
                val cb = AndroidKeyMapper.controlByteFor(ch)
                if (cb != null) {
                    out.add(cb)
                } else {
                    val s = if (ch == '\n') "\r" else ch.toString()
                    s.toByteArray(Charsets.UTF_8).forEach { out.add(it) }
                }
            }
            com.zerotoship.z2term.workspace.Broadcast.write(sess, out.toByteArray())
            targetView.onCtrlConsumed?.invoke()
            return
        }
        com.zerotoship.z2term.workspace.Broadcast.write(sess, raw.replace('\n', '\r').toByteArray(Charsets.UTF_8))
    }
}
