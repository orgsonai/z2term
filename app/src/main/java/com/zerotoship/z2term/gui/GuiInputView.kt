package com.zerotoship.z2term.gui

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import com.zerotoship.z2term.settings.AppSettings

/**
 * GUI セッションの入力オーバーレイ View (M8-3)。
 *
 * [GuiScreen] の Compose Canvas の上に透明で重ね、タッチとキーを
 * [RemoteDesktopClient.sendPointerEvent] / [RemoteDesktopClient.sendKeyEvent] へ変換して送る。
 *
 * ⚠ 既定は 1.1.113 までの動き (1.2.5 で戻した。1.1.129〜1.2.4 は利用者の割り当てが既定だった・[GuiGestures])。
 * ⭐ **下に書くのは既定の動き。** 1 本指でポインタを動かす以外のジェスチャーは、⚙設定 › GUI の
 * タッチ操作で動きを変えられる（1.1.116・[GuiGestures]。ローカル GUI・VNC・RDP・仮想マシンで共通）。
 * 判定（どのジェスチャーか）はここで固定し、成立したら [gestures] を引いて [perform] で実行する。
 *
 * ポインタ（トラックパッド式の「相対移動」。仮想カーソルを保持し触った位置へは飛ばない）:
 *  - 1 本指移動        : カーソルを相対移動（リモート側 X カーソルが動く）
 *  - 単タップ          : 現在位置で左クリック（タッチ位置へは飛ばない）
 *                        ⚠ 送るのはダブルタップの猶予が過ぎてから（下記）
 *  - 長押し            : 動かさず保持して輪が閉じたら、**指を離した時に**現在位置で右クリック
 *                        （タップの時間を越えてから輪が出る。タップでは何も出ない。
 *                        輪が閉じた後でも動かせば取り消し＝そのままポインタ移動。1.1.114）
 *                        輪が出るまで・一周するまでの時間は ⚙設定で変えられる
 *  - ダブルタップ＋移動 : 左押下を保持したまま移動（ウィンドウ移動・選択。離すと解放）
 *                        **時間制限は無い** — 押したまま狙いを定めてから動かしてよい
 *  - ダブルタップして離す: 左クリック（1 回目のタップと合わせてダブルクリック）
 *  - 片指で押さえて    : もう一方の指で**スワイプ = 左ドラッグ**（押さえた指を離すまで押下を保持。
 *    もう一方の指で操作  2 本目は離して置き直してもよい）、**2 回叩く = 右クリック**（1.1.115）。
 *                        押さえる指を [anchorDelayMs] 以上置いてから 2 本目を置いたときだけ。
 *                        すぐ 2 本置けば下のピンチ / パン
 *  - ダブルタップの 2 回目: もう一方の指で叩く / 2 回叩く / スワイプ / ピンチ（1.1.118）。既定はどれも
 *    を押さえたまま      「何もしない」で、そのときは下のピンチ / パンになる。割り当てたときだけ入る
 *  ⭐ 2 つの「押さえたまま」は**同じ 4 つの動作**を持つ（1.1.125・[GuiGesture.Hold]）。片指押さえの
 *    1 回叩く・ピンチと、ダブルタップ押さえの 2 回叩くは既定「何もしない」= 1.1.124 までと同じ。
 *    ピンチは押さえた指のほかに 2 本 (合計 3 本) で行う（1.1.126）
 *  - ピンチ            : ズーム（[GuiViewport] を更新、[GuiScreen] と共有）
 *  - 2 本指移動        : パン（等倍でもホイール入力にはしない）
 *  - 3 本指縦移動      : ホイールスクロール
 *  - 2 本指 / 3 本指で  : 割り当てたときだけ、払った向きごとに 1 回動く（1.1.119。既定は何もしない
 *    左右へ払う          = 上の 2 本指 / 3 本指の動きのまま）
 *  - 4 本指タップ        : 割り当てたときだけ（1.1.119）
 *
 * ※ 単タップ長押しの右クリックは M8-6 T3/T4/T5 で一度**廃止**した。長押しタイマーがピンチや
 *   ダブルタップドラッグと干渉して誤右クリック・ドラッグ解除を起こしていたため。
 *   ⭐ **0.8.431 で戻した**（利用者の要望。右クリックはメニューを出す一番よく使う操作なので、
 *   ダブルタップの 2 回目を保持する道だけでは遠い）。今度干渉しないのは、①ダブルタップの
 *   2 回目 (`dtHolding` 中) では長押しを始めない ②2 本指になった時点で捨てる
 *   ③touch slop を超えたら捨てる ④成立したら同じタッチの離しをタップにしない (`holdFired`)、
 *   を入口で守っているから。
 *
 * ※ ⛔ **ダブルタップ側の右クリックは 0.8.435 で外した。** 長押しで右クリックが出せるように
 *   なった時点で**同じ操作への 2 本目の道**になっていたうえ、⚠ **タイマーが先に発火すると
 *   判定が終わってしまい、そのあと動かしてもドラッグに入れない**（利用者の報告
 *   「ダブルタップ判定でドラッグできない」）。⇒ ダブルタップの 2 回目は**ドラッグかクリックか
 *   だけ**を見る。時間で勝手に決めないので、**押したまま狙いを定めてから動かせる**。
 *
 * キーボード:
 *  - OS ソフト IME の確定文字 (commitText) → 文字ごとに keysym down/up
 *  - 物理キー / 機能キー (Enter/BS/矢印/修飾) → [GuiKeyMapper] で keysym 化し down/up
 *  端末用 keyboard はバイト送出なので、ここは独立した keysym 経路（HANDOFF 3-3）。
 *
 * 表示↔FB 座標変換は [GuiScreen] の「中央フィット」計算と一致させる（同じ Box を fillMaxSize するため
 * この View と Canvas の寸法は等しい）。
 */
class GuiInputView(context: Context) : View(context) {

    var desktopClient: RemoteDesktopClient? = null

    /** ズーム/パンの表示変換 (GuiScreen と共有)。null の間は等倍フィット相当。 */
    var viewport: GuiViewport? = null

    /** 仮想カーソルの位置と形 (GuiSession / GuiScreen と共有)。 */
    var cursor: GuiCursor? = null

    /** SYSTEM キーボード時の sticky Ctrl。ON の間、OS IME 確定文字を Ctrl 修飾付きで送る。 */
    var ctrlSticky: Boolean = false

    /** sticky Ctrl を 1 文字に適用したら呼ぶ (呼び出し側でトグル解除する)。 */
    var onCtrlConsumed: (() -> Unit)? = null

    private var imeShown: Boolean = false

    // --- 仮想カーソル（トラックパッド式の相対移動）---
    // RFB は絶対座標しか送れないので、GuiSession の GuiCursor に位置 (FB 座標) を保持し、
    // 指の移動量ぶんだけ動かして「現在位置」へ PointerEvent を送る。タップは現在位置で
    // クリック（タッチ位置へはジャンプしない）。カーソルの絵は GuiScreen が必ず描く。
    private var dragHeld = false          // 左ボタン押下保持中（ダブルタップ→ドラッグ）
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    // --- タップ / ダブルタップの判定 (0.8.436 で GestureDetector から自前へ) ---
    //
    // ⛔ **1 回目のタップの左クリックを、その場で送らない。**
    // 送ってしまうと、続けてダブルタップドラッグに入ったとき相手側には
    // 「クリック → 至近距離ですぐ押下」= **ダブルクリックしてから引きずった**と見える
    // (利用者の報告「ダブルタップ後わずかに停止してドラッグしないと正しく動作しない」。
    //  止めると間隔が空くので、相手のダブルクリック判定から外れて正しくドラッグになる)。
    // ⇒ タップの左クリックは [doubleTapMs] だけ**保留**し、
    //    ・2 回目の指が来たら **捨てる**（ドラッグ or ダブルクリックのどちらかになる）
    //    ・関係ないタップが来たら **その場で送って**取りこぼさない
    //    ・時間切れなら送る（＝ふつうの単クリック）
    // ⚠ **代償はクリックが [doubleTapMs] 遅れること。** 相手のダブルクリック判定より短い
    //    間隔で「クリック → 押下」を出さないためには、これしか方法が無い
    //    (位置をずらして誤魔化す手は、相手側のしきい値と拡大率に依存するので使わない)。
    //
    // ダブルタップの 2 回目を押している間 (`dtHolding`):
    //  - touchSlop 超え → 左ドラッグへ切替（押したまま狙いを定めてからでよい）
    //  - 離した        → 左クリック 2 連打 = ダブルクリック（1 回目を捨てているため）
    private var dtHolding = false
    private var pendingClick = false
    private var lastTapUpTime = 0L
    private var lastTapUpX = 0f
    private var lastTapUpY = 0f
    private var downX = 0f
    private var downY = 0f
    private var movedFar = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val doubleTapSlop = ViewConfiguration.get(context).scaledDoubleTapSlop.toFloat()
    /**
     * ダブルタップの間隔 (ms)。1 回目のタップからこの時間内に 2 回目が来ればダブルタップ。
     * タップの動きもこの時間だけ待ってから送る。⚙設定 `guiDoubleTapMs` (1.1.117)。
     */
    var doubleTapMs: Long = AppSettings.DEFAULT_GUI_DOUBLE_TAP_MS.toLong()

    /**
     * 指を置いてから離すまでがこれ以内なら「叩いた」に数える (ms)。2 本指 / 3 本指タップと、
     * 片指で押さえてもう一方で叩くときに使う。⚙設定 `guiMultiTapMs` (1.1.117)。
     */
    var multiTapMs: Long = AppSettings.DEFAULT_GUI_MULTI_TAP_MS.toLong()

    // --- 1 本指長押し → 右クリック (0.8.431 / 1.1.114 で「離して確定」へ) ---
    // 動かさずに [holdRingDelayMs] + [holdRingMs] 保持すると輪が閉じて**準備完了** ([holdArmed])。
    // ⭐ **右クリックは指を離した時に送る** (1.1.114・利用者の要望)。以前は輪が閉じた瞬間に
    //    送っていたので、ポインタを動かす前に迷って止まるとメニューが出てしまい、取り消せなかった。
    //    今は輪が閉じた後でも、touch slop を越えて動かせば取り消してそのままポインタ移動になる。
    // 押している間は [GuiCursor.holdStart] を立てて [GuiScreen] に輪を描かせる（何も出ないと
    // 「押しているつもり」がどこまで進んだのか分からない）。輪が閉じたら触覚で知らせる。
    // ⚠ 準備完了のまま離したら [holdFired] を立てて、同じ離しを「ふつうのタップ」にしない
    // （しないと**右クリックの直後に左クリックが出る**）。
    private var pendingHoldClick = false
    private var holdArmed = false
    private var holdFired = false
    private var holdDownX = 0f
    private var holdDownY = 0f

    /** 指を置いてから輪が出始めるまで (ms)。⚙設定 `guiHoldRingDelayMs` を [GuiScreen] が渡す。 */
    var holdRingDelayMs: Long = AppSettings.DEFAULT_GUI_HOLD_RING_DELAY_MS.toLong()

    /** 輪が一周する (= 右クリックの準備ができる) までの時間 (ms)。⚙設定 `guiHoldRingMs`。 */
    var holdRingMs: Long = AppSettings.DEFAULT_GUI_HOLD_RING_MS.toLong()

    /**
     * 1 本目をこれ以上置いてから 2 本目が来たら「タップしたまま」(ms)。⚙設定 `guiAnchorDelayMs`
     * (1.1.127・利用者の要望。1.1.126 までは [holdRingDelayMs] と共通で、長押しの輪と別に縮められなかった)。
     */
    var anchorDelayMs: Long = AppSettings.DEFAULT_GUI_ANCHOR_DELAY_MS.toLong()

    /** ジェスチャーごとの動き (⚙設定 `guiGestures`)。[GuiScreen] が渡す。 */
    var gestures: GuiGestures = GuiGestures()

    /** ドラッグで押しているボタン (左・右・中ドラッグ)。[dragHeld] の間だけ意味がある。 */
    private var dragButton = RemoteDesktopClient.BUTTON_LEFT

    /**
     * このタッチの残りの移動の扱い (ダブルタップして動かす = スクロール / 何もしない のとき)。
     * null = ふつう (ポインタ移動 / ドラッグ)。指を置くたびに null へ戻す。
     */
    private var touchMove: GuiGestureAction.Type? = null

    // --- 2 本指 / 3 本指タップ (1.1.116) ---
    // 全部の指が離れたときに「どの指も touch slop 内」「最初の指から長押し未満」なら叩いたとみなす。
    private var multiTapCandidate = false
    private var multiMoved = false
    private var multiMaxPointers = 0
    private val multiDown = HashMap<Int, Pair<Float, Float>>()

    // --- ポインターの速さ・加速 (1.1.115) ---
    // 相対移動 ([moveCursorBy]) だけに掛ける。絶対モードは「触れた所へ動く」なので掛けない。
    /** 指の移動量に掛ける倍率。⚙設定 `guiPointerSpeed`。 */
    var pointerSpeed: Float = AppSettings.DEFAULT_GUI_POINTER_SPEED

    /** 加速の強さ (0 = なし〜3)。⚙設定 `guiPointerAccel`。 */
    var pointerAccel: Int = AppSettings.DEFAULT_GUI_POINTER_ACCEL

    /** 速さを測るための直前の移動の時刻。指を置くたびに置いた時刻へ戻す。 */
    private var lastMoveTime = 0L

    // --- 片指で押さえて、もう一方の指で操作 (1.1.115・利用者の要望) ---
    // ノートパソコンのタッチパッドと同じく「押さえた指 = ボタン」。
    //  - 2 本目がスワイプ → 左ドラッグ。**押さえた指を離すまで左ボタンを保持**するので、
    //    2 本目は離して置き直し、続きから動かせる（長い距離を運べる）
    //  - 2 本目を動かさず 2 回叩く → 右クリック
    //    ⚠ 1 回では右クリックにしない（利用者の指定）。ドラッグで選んだ後に 2 本目が
    //    軽く触れただけで、選択がメニューに変わってしまうのを避けるため
    // ⛔ **ピンチとの見分けは「押さえる指が先に置かれていたか」** — 1 本目を [anchorDelayMs] 以上
    //    動かさずに置いてから 2 本目が来たときだけ。ほぼ同時に 2 本置けば従来どおりズーム / パン。
    private var anchorMode = false
    private var anchorId = -1
    private var swipeId = -1
    private var swipeDownX = 0f
    private var swipeDownY = 0f
    private var swipeLastX = 0f
    private var swipeLastY = 0f
    private var swipeDownTime = 0L
    private var swipeMoved = false
    private var anchorTapPending = false
    private var anchorTapUpTime = 0L
    private var anchorTapX = 0f
    private var anchorTapY = 0f

    /**
     * 押さえたままの 1 回叩くを、2 回目が来ないと分かるまで保留している (1.1.125)。
     * 2 回叩くにも動きがあるときだけ使う ([doubleTapMs] 待つ)。無ければその場で送る。
     * ⚠ [endAnchor] では捨てない — 叩いてすぐ押さえた指を離しても取りこぼさないように。
     */
    private var holdSinglePending = false
    private var holdSingleAction = GuiGestureAction(GuiGestureAction.Type.NONE)
    private val holdSingleRunnable = Runnable {
        if (!holdSinglePending) return@Runnable
        holdSinglePending = false
        perform(holdSingleAction)
    }

    private fun cancelHoldSingle() {
        holdSinglePending = false
        removeCallbacks(holdSingleRunnable)
    }

    // --- ダブルタップの 2 回目を押さえたまま、もう一方の指で操作 (1.1.118・利用者の要望) ---
    // 片指押さえ ([anchorMode]) と同じ仕組みに乗せ、引く表が DT_HOLD_* に変わるだけ ([holdAction])。
    // 1.1.125 から 2 つの押さえたままは同じ動作 (叩く・2 回叩く・スワイプ・ピンチ。1.1.128 から
    // もう 2 本 / 3 本の指で叩く・動かすも) を持つ:
    //  - 1 回叩く: 2 回叩くに動きが無ければその場で、あれば [doubleTapMs] 待ってから送る
    //  - ピンチは**押さえた指のほかに 2 本** (合計 3 本) で行う (1.1.126)。2 本 / 3 本の指の
    //    動作は [multiHold] (下) で扱う。
    //    ⛔ 1.1.125 までは押さえた指と 2 本目の間隔を見ていたが、2 本目を押さえた指へ寄せる /
    //    離すのはスワイプとほとんど区別できず、スワイプ (既定は左ドラッグ) になってしまった
    //    (利用者の指摘)。指の本数で分ければ迷わない
    private var anchorFromDoubleTap = false

    // --- 押さえたまま、ほかに 2 本 / 3 本の指 (1.1.126 のピンチ・1.1.128 の叩く / 動かす) ---
    // 押さえた指のほかに 2 本以上置いたら [multiHold] に入り、全部離れるまで (押さえた指だけに
    // 戻るまで) その指たちで扱う。叩いた (どの指も動かさず [multiTapMs] 以内に全部離した) なら、
    // 置いた最大の本数の「叩く」。動いたら、2 本ならピンチか動かすか ([MhMode])、3 本なら動かす。
    // ピンチと 2 本で動かすの両方に動きがあるときは、動き出しで「間隔の変化 ≥ 重心の移動」ならピンチ
    // (2 本とも動かす操作どうしなので、1.1.125 の押さえた指 vs 2 本目の見分けと違って取り違えにくい)。
    private enum class MhMode { UNDECIDED, PINCH, MOVE, DONE }
    private var multiHold = false
    private var mhMode = MhMode.UNDECIDED
    private var mhMax = 0
    private var mhStartTime = 0L
    private var mhMoved = false
    private val mhDown = HashMap<Int, Pair<Float, Float>>()
    private var mhBaseCx = 0f
    private var mhBaseCy = 0f
    private var mhBaseSpan = 0f
    private var mhPrevCx = 0f
    private var mhPrevCy = 0f
    private var mhPrevSpan = 0f

    // --- 2 本指ジェスチャ（ピンチ=ズーム / ドラッグ=パン）---
    private var twoFinger = false        // 2 本指中フラグ (1 本に戻った後のクリック抑止)
    private var twoFingerActive = false  // span/centroid 追跡中
    private var prevSpan = 0f
    private var prevCx = 0f
    private var prevCy = 0f
    private var scrollAccumY = 0f        // ホイール用 (画面 px 蓄積)
    // --- 2 本指 / 3 本指で左右へ払う (1.1.119・利用者の要望) ---
    // 払う向きに動きを割り当てたときだけ、複数の指が置かれてから touch slop を越えるまで
    // 「動かす」か「払う」かを決めずに待つ ([MultiMode.UNDECIDED])。重心の動きが横向き
    // (|横| ≥ 2×|縦|) で、指の間隔がそれほど変わらず (ピンチでない)、その向きに動きがあれば払う。
    // それ以外は今までどおり動かす (ズーム / パン / スクロール)。待っていた間の移動は、
    // 動かすと決まった最初のフレームでまとめて反映される (前回位置を更新していないため)。
    // PINCH (1.2.28): 2 本指の間隔を変える操作に動きを割り当てたときだけ、間隔の変化が重心の移動より大きければピンチ。
    private enum class MultiMode { UNDECIDED, MOVE, SWIPE, PINCH }
    private var multiMode = MultiMode.MOVE
    private var multiBaseX = 0f
    private var multiBaseY = 0f
    private var multiBaseSpan = 0f
    private var multiSwipeFired = false

    /** スクロールの速さ (倍率)。⚙設定 `guiScrollSpeed` (1.1.119)。 */
    var scrollSpeed: Float = AppSettings.DEFAULT_GUI_SCROLL_SPEED

    /** スクロールの向きを逆にするか。⚙設定 `guiScrollReverse` (1.1.119)。 */
    var scrollReverse: Boolean = false

    /**
     * 指を離した後も、離す直前の速さでスクロールを続け、だんだん遅くして止める (慣性・1.2.14)。
     * ⚙設定 `guiScrollFling`。⚠ 相手に送れるのはホイールの 1 ノッチ単位だけなので、
     * 「ノッチを送る間隔がだんだん空いていく」形で減速する (1 ノッチより細かくは動かせない)。
     */
    var scrollFling: Boolean = true

    // --- 慣性スクロール (1.2.14) ---
    /** 最近のスクロール量 (時刻 ms, 画面 px)。指を離したときの速さを出すのに使う。 */
    private val scrollSamples = ArrayDeque<Pair<Long, Float>>()
    private var flingFx = 0
    private var flingFy = 0
    /** いまの慣性の速さ (画面 px / ms)。0 なら止まっている。 */
    private var flingVelocity = 0f
    private var flingLastFrameNs = 0L
    private var flinging = false
    private val flingFrame = object : Runnable {
        override fun run() {
            if (!flinging) return
            val now = System.nanoTime()
            val dtMs = ((now - flingLastFrameNs) / 1_000_000f).coerceIn(1f, 50f)
            flingLastFrameNs = now
            // 速さは指数で減らす (スマホのスクロールと同じ減り方)。
            flingVelocity *= kotlin.math.exp(-dtMs / FLING_DECAY_MS)
            // 次のノッチまで [FLING_TAIL_MS] より空く速さになったら止める (1.2.25)。
            // ⚠ 見た目が止まった後も滑っている扱いを残さない。1.2.14〜1.2.24 は 0.05 px/ms まで続け、ノッチが
            // 0.8 秒に 1 回しか出ない「見えない滑り」が最大 1.6 秒ほど残った。その間に押した指は止めるための指
            // ([flingStopTouch]) になり、長押し・押したままのドラッグが始まらなかった (利用者の指摘)。
            val stop = maxOf(FLING_STOP_PX_PER_MS, wheelStep() / FLING_TAIL_MS)
            if (kotlin.math.abs(flingVelocity) < stop) { stopFling(); return }
            flingSending = true
            try {
                accumulateWheelFb(flingVelocity * dtMs, flingFx, flingFy)
            } finally {
                flingSending = false
            }
            postOnAnimation(this)
        }
    }
    /** 慣性で送っている最中か (その量を速さの記録に入れない)。 */
    private var flingSending = false
    /** 慣性を止めるために触った指か。動かせばポインターは動くが、タップ・長押しのクリックにはしない。 */
    private var flingStopTouch = false

    // --- 3 本指ジェスチャ (アプリ内スクロール) ---
    private var scrollGesture = false    // 一度 3 本指になったら全指が離れるまでスクロール扱い
    private var prevCx3 = 0f
    private var prevCy3 = 0f

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // 物理キーボード / キー注入が即届くようフォーカスを確保（ソフト IME は FAB で出す）。
        requestFocus()
        // ⚠ タブを切り替えたときは、この後で前のタブの入力の受け口が外れ、一緒にフォーカスも消える。
        // 消えたままだと物理キーは画面のボタンへ行き、Enter でタブが切り替わる。外れた後に取り直す (1.2.207)。
        post { if (isAttachedToWindow && !isFocused) requestFocus() }
    }

    override fun onDetachedFromWindow() {
        // タブ切替や切断で View が破棄されても、相手側の左ボタンと共有カーソルの
        // 押下表示を保持したままにしない。
        dtHolding = false
        cancelPendingClick()
        cancelHoldClick()
        holdFired = false
        cancelHoldSingle()
        endAnchor()
        releaseDrag()
        stopFling()
        super.onDetachedFromWindow()
    }

    /** 表示座標 (x,y) → FB 座標。ズーム/パン (viewport) を反映。FB 未確定・画面外は null。 */
    /** The phone acts as a relative touchpad while its desktop is on another display. */
    var forceRelativeTouch = false

    private fun toFb(x: Float, y: Float): Pair<Int, Int>? {
        val client = desktopClient ?: return null
        val fbW = client.width
        val fbH = client.height
        if (fbW <= 0 || fbH <= 0 || width <= 0 || height <= 0) return null
        val fitScale = minOf(width.toFloat() / fbW, height.toFloat() / fbH)
        if (fitScale <= 0f) return null
        val vp = viewport
        val eff = fitScale * (vp?.scale ?: 1f)
        val left = (width - fbW * eff) / 2f + (vp?.panX ?: 0f)
        val top = (height - fbH * eff) / 2f + (vp?.panY ?: 0f)
        val fx = ((x - left) / eff).toInt().coerceIn(0, fbW - 1)
        val fy = ((y - top) / eff).toInt().coerceIn(0, fbH - 1)
        return fx to fy
    }

    /** 表示倍率 (フィット × ズーム)。未確定なら null。相対移動量を FB 量へ換算するのに使う。 */
    private fun effScale(): Float? {
        val c = desktopClient ?: return null
        if (c.width <= 0 || c.height <= 0 || width <= 0 || height <= 0) return null
        val fit = minOf(width.toFloat() / c.width, height.toFloat() / c.height)
        if (fit <= 0f) return null
        return fit * (viewport?.scale ?: 1f)
    }

    /** 仮想カーソルを FB 中央に初期化（セッション中の初回だけ）。 */
    private fun ensureCursor(): GuiCursor.Snapshot? {
        val c = desktopClient ?: return null
        return cursor?.fitTo(c.width, c.height)
    }

    /**
     * 指の移動量 (画面 px) ぶん仮想カーソルを動かし、現在位置へ送る（ドラッグ中は左押下のまま）。
     * [eventTime] は速さ (加速) を測るためのイベント時刻。
     */
    private fun moveCursorBy(dxScreen: Float, dyScreen: Float, eventTime: Long) {
        val c = desktopClient ?: return
        val eff = effScale() ?: return
        val g = pointerGain(dxScreen, dyScreen, eventTime)
        val pos = cursor?.moveBy(dxScreen * g / eff, dyScreen * g / eff, c.width, c.height) ?: return
        c.sendPointerEvent(if (dragHeld) dragButton else 0, pos.x.toInt(), pos.y.toInt())
    }

    /**
     * 相対移動に掛ける倍率 = 速さ × 加速。加速は指の速さ (dp/ms) が 0.2 を超えたぶんだけ効かせる
     * — ゆっくり狙うときは等倍のまま、速く払うと遠くまで届く。
     * 例 (加速 2 = 中): 0.2 dp/ms 以下 → 1 倍、1.2 dp/ms → 2 倍、3.2 dp/ms 以上 → 4 倍。
     */
    private fun pointerGain(dx: Float, dy: Float, eventTime: Long): Float {
        val dt = (eventTime - lastMoveTime).coerceIn(4L, 100L)
        lastMoveTime = eventTime
        var g = pointerSpeed
        if (pointerAccel > 0) {
            val v = kotlin.math.hypot(dx, dy) / resources.displayMetrics.density / dt
            g *= 1f + pointerAccel * 0.5f * (v - 0.2f).coerceIn(0f, 3f)
        }
        return g
    }

    /** 画面上で触れている位置へ仮想カーソルを直接移動する（絶対座標モード）。 */
    private fun moveCursorTo(xScreen: Float, yScreen: Float) {
        val c = desktopClient ?: return
        val (fx, fy) = toFb(xScreen, yScreen) ?: return
        val pos = cursor?.moveTo(fx.toFloat(), fy.toFloat(), c.width, c.height) ?: return
        c.sendPointerEvent(if (dragHeld) dragButton else 0, pos.x.toInt(), pos.y.toInt())
    }

    /** 現在のカーソル位置で 1 クリック（ボタン押下→解放）。 */
    private fun clickAtCursor(button: Int) {
        val c = desktopClient ?: return
        val pos = ensureCursor() ?: return
        c.sendPointerEvent(button, pos.x.toInt(), pos.y.toInt())
        c.sendPointerEvent(0, pos.x.toInt(), pos.y.toInt())
    }

    /** [button] を押したままにしてドラッグを始める。カーソルが未確定なら false。 */
    private fun beginDrag(button: Int): Boolean {
        val pos = ensureCursor() ?: return false
        dragButton = button
        dragHeld = true
        cursor?.setPressed(true)
        desktopClient?.sendPointerEvent(button, pos.x.toInt(), pos.y.toInt())
        return true
    }

    /** ドラッグ系の動きが押すボタン。ドラッグ以外は null。 */
    private fun dragButtonOf(type: GuiGestureAction.Type): Int? = when (type) {
        GuiGestureAction.Type.LEFT_DRAG -> RemoteDesktopClient.BUTTON_LEFT
        GuiGestureAction.Type.RIGHT_DRAG -> RemoteDesktopClient.BUTTON_RIGHT
        GuiGestureAction.Type.MIDDLE_DRAG -> RemoteDesktopClient.BUTTON_MIDDLE
        else -> null
    }

    /** 叩く・押す系のジェスチャーが成立したときの動きを実行する (1.1.116)。 */
    private fun perform(action: GuiGestureAction) {
        when (action.type) {
            GuiGestureAction.Type.LEFT_CLICK -> clickAtCursor(RemoteDesktopClient.BUTTON_LEFT)
            GuiGestureAction.Type.RIGHT_CLICK -> clickAtCursor(RemoteDesktopClient.BUTTON_RIGHT)
            GuiGestureAction.Type.MIDDLE_CLICK -> clickAtCursor(RemoteDesktopClient.BUTTON_MIDDLE)
            GuiGestureAction.Type.DOUBLE_CLICK -> {
                clickAtCursor(RemoteDesktopClient.BUTTON_LEFT)
                clickAtCursor(RemoteDesktopClient.BUTTON_LEFT)
            }
            GuiGestureAction.Type.KEY -> {
                val c = desktopClient ?: return
                GuiKeyCombo.parse(action.key)?.send(c)
            }
            else -> Unit
        }
    }

    /**
     * ダブルタップを見分ける必要があるか。ダブルタップにもダブルタップして動かすにも
     * 動きが無ければ、タップを [doubleTapMs] 待たせずにその場で送れる。
     */
    private fun needsDoubleTap(): Boolean =
        !gestures[GuiGesture.DOUBLE_TAP].isNone ||
            gestures[GuiGesture.DOUBLE_TAP_DRAG].type !in setOf(GuiGestureAction.Type.NONE, GuiGestureAction.Type.POINTER_MOVE) ||
            doubleTapHoldUsed()

    /** 「ダブルタップの 2 回目を押さえたまま」のどれかに動きがあるか。無ければこの操作に入らない。 */
    private fun doubleTapHoldUsed(): Boolean = holdUsed(GuiGesture.Hold.DOUBLE_TAP)

    /** その「押さえたまま」と組む動作のどれかに動きがあるか。 */
    private fun holdUsed(hold: GuiGesture.Hold): Boolean = hold.seconds.any { !gestures[it].isNone }

    /** いまの押さえたまま (片指押さえ / ダブルタップ押さえ) で、もう一方の指の [second] に割り当てた動き。 */
    private fun holdAction(second: GuiGesture.Second): GuiGestureAction = gestures[
        GuiGesture.of(if (anchorFromDoubleTap) GuiGesture.Hold.DOUBLE_TAP else GuiGesture.Hold.TAP, second)
    ]

    /** 1 本の指の縦移動 (画面 px) を、カーソルの位置でのホイールにする。[ctrl] なら Ctrl を押しながら。 */
    private fun wheelAtCursor(dyScreen: Float, ctrl: Boolean = false) {
        val pos = ensureCursor() ?: return
        accumulateWheelFb(dyScreen, pos.x.toInt(), pos.y.toInt(), ctrl)
    }

    /** 保持中のドラッグを解放する。 */
    private fun releaseDrag() {
        if (!dragHeld) return
        dragHeld = false
        cursor?.setPressed(false)
        val pos = ensureCursor() ?: return
        desktopClient?.sendPointerEvent(0, pos.x.toInt(), pos.y.toInt())
    }

    /**
     * 輪が閉じた = 右クリックの**準備完了**。ここではまだ送らない（指を離した時に送る）。
     * 輪は閉じた形のまま残す（[GuiCursor.endHold] しない）ので、「離せば右クリック」と見て分かる。
     */
    private val holdClickRunnable = Runnable {
        if (!pendingHoldClick) return@Runnable
        holdArmed = true
        // 触覚は「離せば右クリック」の合図。輪が閉じるのと同時に鳴らす。
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    /**
     * 輪を出し始める（指を置いてから [holdRingDelayMs] 後）。
     *
     * ⛔ **指を置いた瞬間には出さない。** タップやドラッグのたびに一瞬光ってうるさい
     * (0.8.433・利用者の指摘)。**タップと長押しは別の操作**なので、タップの時間を
     * 越えて初めて「長押しが始まった」ことを見せる。
     */
    private val holdRingRunnable = Runnable {
        if (!pendingHoldClick) return@Runnable
        // postDelayed と同じ時計 (uptimeMillis) で輪の進み具合を計る。イベントの時刻を使うと
        // 数 ms 過去から数え始めて、輪が閉じた後に少し間があく。
        cursor?.beginHold(SystemClock.uptimeMillis())
    }

    /** 長押し判定を開始する（指を置いた所を覚え、輪と右クリックのタイマーを張る）。 */
    private fun beginHoldClick(e: MotionEvent) {
        if (gestures[GuiGesture.LONG_PRESS].isNone) return   // 長押しに動きが無い = 輪も出さない
        pendingHoldClick = true
        holdFired = false
        holdDownX = e.x
        holdDownY = e.y
        holdArmed = false
        removeCallbacks(holdRingRunnable)
        removeCallbacks(holdClickRunnable)
        postDelayed(holdRingRunnable, holdRingDelayMs)
        postDelayed(holdClickRunnable, holdRingDelayMs + holdRingMs)
    }

    /** 長押し判定を捨てる（移動・2 本指・指を離した・ダブルタップへ移行）。輪も消す。 */
    private fun cancelHoldClick() {
        pendingHoldClick = false
        holdArmed = false
        removeCallbacks(holdRingRunnable)
        removeCallbacks(holdClickRunnable)
        cursor?.endHold()
    }

    /** 保留していたタップの左クリックを送る（ダブルタップが来なかった＝ふつうの単クリック）。 */
    private val singleClickRunnable = Runnable {
        if (!pendingClick) return@Runnable
        pendingClick = false
        perform(gestures[GuiGesture.TAP])
        performClick()
    }

    /** 保留中のタップを**今すぐ**送る。関係ないタッチが始まったときに取りこぼさないため。 */
    private fun flushPendingClick() {
        if (!pendingClick) return
        removeCallbacks(singleClickRunnable)
        singleClickRunnable.run()
    }

    /** 保留中のタップを**捨てる**。ダブルタップの 2 回目が来たときだけ使う。 */
    private fun cancelPendingClick() {
        pendingClick = false
        removeCallbacks(singleClickRunnable)
    }

    /**
     * この ACTION_DOWN が直前のタップの続き（＝ダブルタップの 2 回目）か。
     * 判定は Android の作法に合わせ、**時間 ([doubleTapMs]) と距離 ([doubleTapSlop])** の両方で見る。
     */
    private fun isSecondTap(e: MotionEvent): Boolean =
        pendingClick &&
            (e.eventTime - lastTapUpTime) <= doubleTapMs &&
            kotlin.math.hypot(e.x - lastTapUpX, e.y - lastTapUpY) <= doubleTapSlop

    // クリック通知 (performClick) は [singleClickRunnable] で出している。
    // lint はこのメソッド本体しか見ないため検出できず誤検知になる。
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        // 慣性スクロール (1.2.14): 滑っている間に触れたら止める。その指はそのままポインターを動かせるが、
        // 動かさずに離してもクリックにはしない (止めるための指。1.2.15・利用者の要望。1.2.14 は離すまで
        // 何も受け付けず、滑っている間にポインターを動かせなかった)。
        if (action == MotionEvent.ACTION_DOWN) {
            if (!isFocused) requestFocus()  // 触れたら物理キーの宛先をここへ戻す (端末と同じ)
            scrollSamples.clear()
            flingStopTouch = flinging
            stopFling()
        }
        // 最後の指を離したら、直前の速さで続ける。
        if (action == MotionEvent.ACTION_UP) maybeStartFling(event.eventTime)

        // 片指で押さえて、もう一方の指で操作 (1.1.115)。始まったら全部の指が離れるまでここで扱う。
        if (anchorMode) {
            handleAnchor(event)
            return true
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN && event.pointerCount == 2) {
            if (canStartDoubleTapHold(event)) {
                startAnchor(event, fromDoubleTap = true)
                return true
            }
            if (canStartAnchor(event)) {
                startAnchor(event, fromDoubleTap = false)
                return true
            }
        }

        // 2 本指: ピンチ=ズーム / ドラッグ=パン
        // 3 本指: アプリ内スクロール (縦移動をホイールへ。ズーム/パンはしない)
        if (event.pointerCount >= 2) {
            if (!twoFingerActive) {
                // 2 本指 / 3 本指タップの候補。片指押さえから抜けた後などは数えない。
                multiTapCandidate = !twoFinger && !movedFar && !dragHeld
                multiMoved = false
                multiMaxPointers = 0
                multiDown.clear()
                for (i in 0 until event.pointerCount) multiDown[event.getPointerId(i)] = event.getX(i) to event.getY(i)
            } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
                val i = event.actionIndex
                multiDown[event.getPointerId(i)] = event.getX(i) to event.getY(i)
                // 指が増えた: 重心の基準を取り直す (指 1 本ぶん重心が跳んだのを移動と数えない)。
                val a = avgCentroid(event); prevCx3 = a.first; prevCy3 = a.second
                if (multiMode != MultiMode.SWIPE) startMultiDecision(event)
            } else if (action == MotionEvent.ACTION_POINTER_UP) {
                // 指が減る: 離れる指を除いた重心で基準を取り直す。取り直さないと、次の MOVE で重心が
                // 指 1 本ぶん跳び、指を離すたびにスクロールが余分に進んでいた (1.2.14)。
                val a = avgCentroidWithout(event, event.actionIndex); prevCx3 = a.first; prevCy3 = a.second
            } else if (action == MotionEvent.ACTION_MOVE && !multiMoved) {
                for (i in 0 until event.pointerCount) {
                    val d = multiDown[event.getPointerId(i)] ?: continue
                    if (kotlin.math.hypot(event.getX(i) - d.first, event.getY(i) - d.second) > touchSlop) multiMoved = true
                }
            }
            multiMaxPointers = maxOf(multiMaxPointers, event.pointerCount)
            if (dragHeld) releaseDrag() // 1→2 本指に増えたらドラッグ保持を解除
            dtHolding = false           // 2 本指へ移行 → ダブルタップの判定は破棄 (T3)
            cancelPendingClick()       // ピンチ中に前のタップのクリックを送らない
            cancelHoldClick()           // 2 本指はズーム/パン。長押し右クリックにはしない
            holdFired = false
            // 一度でも 3 本指になったら、指が 2 本に減っても全部離すまでスクロール扱い。
            if (event.pointerCount >= 3) scrollGesture = true
            if (!twoFingerActive) {
                twoFingerActive = true
                prevSpan = spanOf(event)
                val c = centroidOf(event); prevCx = c.first; prevCy = c.second
                val a = avgCentroid(event); prevCx3 = a.first; prevCy3 = a.second
                scrollAccumY = 0f
                multiSwipeFired = false
                startMultiDecision(event)
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (multiMode == MultiMode.UNDECIDED) decideMulti(event)
                when (multiMode) {
                    MultiMode.SWIPE -> handleMultiSwipe(event)
                    MultiMode.PINCH -> handlePinch(event)
                    MultiMode.UNDECIDED -> Unit
                    MultiMode.MOVE -> {
                        val g = if (scrollGesture) GuiGesture.THREE_FINGER_MOVE else GuiGesture.TWO_FINGER_MOVE
                        when (gestures[g].type) {
                            GuiGestureAction.Type.ZOOM_PAN -> handleTwoFingerTransform(event)
                            GuiGestureAction.Type.SCROLL -> handleThreeFingerScroll(event)
                            else -> Unit
                        }
                    }
                }
            }
            twoFinger = true
            return true
        }
        twoFingerActive = false
        scrollGesture = false

        if (twoFinger) {
            // 2→1 本指へ戻った直後。全指が離れるまでクリック等を起こさない。
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                twoFinger = false
                scrollAccumY = 0f
                // 2 本指 / 3 本指で叩いた (動かさず、長押しせずに全部離した)。
                if (action == MotionEvent.ACTION_UP && multiTapCandidate && !multiMoved &&
                    event.eventTime - event.downTime <= multiTapMs
                ) {
                    perform(gestures[when {
                        multiMaxPointers >= 4 -> GuiGesture.FOUR_FINGER_TAP
                        multiMaxPointers >= 3 -> GuiGesture.THREE_FINGER_TAP
                        else -> GuiGesture.TWO_FINGER_TAP
                    }])
                }
                multiTapCandidate = false
            }
            return true
        }

        // 1 本指: タップ / ダブルタップ / 長押し / 移動をすべてここで判定する。
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                lastTouchY = event.y
                lastMoveTime = event.eventTime
                anchorId = event.getPointerId(0)
                downX = event.x
                downY = event.y
                movedFar = false
                touchMove = null
                scrollAccumY = 0f
                // ⭐ **ここが肝**: 2 回目の指なら 1 回目のクリックを**送らずに捨てる**。
                // 別のタップなら取りこぼさないよう**その場で送る**
                // (⚠ 絶対座標モードでカーソルを動かす前に送る。動かした後だと、
                //  保留していたクリックが今触った場所へ飛んでしまう)。
                if (needsDoubleTap() && !flingStopTouch && isSecondTap(event)) {
                    cancelPendingClick()
                    ensureCursor()
                    dtHolding = true
                } else {
                    flushPendingClick()
                    dtHolding = false
                }
                if (!forceRelativeTouch && cursor?.snapshot()?.mode == GuiCursor.Mode.ABSOLUTE) {
                    moveCursorTo(event.x, event.y)
                }
                // ダブルタップの 2 回目はドラッグ / ダブルクリックの判定に任せる
                // (長押し右クリックはここでは始めない)。慣性を止めた指も始めない (1.2.15)。
                if (!dtHolding && !flingStopTouch) beginHoldClick(event)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!movedFar &&
                    kotlin.math.hypot(event.x - downX, event.y - downY) > touchSlop
                ) {
                    movedFar = true
                }
                if (dtHolding) {
                    // ダブルタップ保持中。slop を超えて動いたら左ドラッグへ切替。
                    // ⭐ **待ち時間は無い** — ここで止まっていても判定は終わらないので、
                    // 狙いを定めてから動かしてもドラッグになる。
                    if (!movedFar) return true
                    dtHolding = false
                    val type = gestures[GuiGesture.DOUBLE_TAP_DRAG].type
                    val button = dragButtonOf(type)
                    if (button != null) {
                        if (beginDrag(button)) {
                            // ボタンを押した位置から、slop を越えた現在位置までの最初の移動も
                            // 捨てずに送る。絶対は現在の指位置、相対はその差分を使う。
                            if (!forceRelativeTouch && cursor?.snapshot()?.mode == GuiCursor.Mode.ABSOLUTE) {
                                moveCursorTo(event.x, event.y)
                            } else {
                                moveCursorBy(event.x - lastTouchX, event.y - lastTouchY, event.eventTime)
                            }
                        }
                        lastTouchX = event.x
                        lastTouchY = event.y
                        return true
                    }
                    // スクロール / 何もしない は、このタッチの残りをそれで扱う。
                    // ポインター移動 は下のふつうの移動へそのまま落とす。
                    if (type == GuiGestureAction.Type.SCROLL || type == GuiGestureAction.Type.NONE) touchMove = type
                }
                if (touchMove != null) {
                    val dy = event.y - lastTouchY
                    lastTouchX = event.x
                    lastTouchY = event.y
                    if (touchMove == GuiGestureAction.Type.SCROLL) wheelAtCursor(dy)
                    return true
                }
                if (pendingHoldClick && movedFar) {
                    // 指が動いた = カーソルを運びたいだけ。右クリックにはしない。
                    // ⭐ 輪が閉じた後 ([holdArmed]) でも同じ — 迷って止まってから動かしても取り消せる。
                    cancelHoldClick()
                }
                val dx = event.x - lastTouchX
                val dy = event.y - lastTouchY
                lastTouchX = event.x
                lastTouchY = event.y
                if (!forceRelativeTouch && cursor?.snapshot()?.mode == GuiCursor.Mode.ABSOLUTE) {
                    moveCursorTo(event.x, event.y)
                } else if (dx != 0f || dy != 0f) {
                    moveCursorBy(dx, dy, event.eventTime)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                // 輪が閉じたまま (= 動かしていない) 離した → ここで右クリックを送る。
                // ACTION_CANCEL (システムに奪われた) では送らない。
                if (holdArmed && pendingHoldClick && action == MotionEvent.ACTION_UP) {
                    holdFired = true    // この離しを左クリックにしない
                    perform(gestures[GuiGesture.LONG_PRESS])
                }
                cancelHoldClick()   // 時間前に離した = 長押しではない。輪を消す
                // 慣性を止めた指は、動かさずに離してもクリックにしない (1.2.15)。
                if (flingStopTouch) { holdFired = true; flingStopTouch = false }
                when {
                    dragHeld -> releaseDrag() // ドラッグ保持の終了 = 左ボタン解放
                    dtHolding -> {
                        // ダブルタップの 2 回目を、動かさずに離した。
                        // ⭐ **1 回目のクリックは捨ててあるので、ここで 2 連打**して
                        // ダブルクリックにする (押していた長さは見ない)。
                        dtHolding = false
                        if (action == MotionEvent.ACTION_UP) perform(gestures[GuiGesture.DOUBLE_TAP])
                    }
                    action == MotionEvent.ACTION_UP && !holdFired && !movedFar && !needsDoubleTap() -> {
                        // ダブルタップに動きが無い = 2 回目を待つ必要が無い。その場で送る。
                        perform(gestures[GuiGesture.TAP])
                        performClick()
                    }
                    action == MotionEvent.ACTION_UP && !holdFired && !movedFar -> {
                        // ふつうのタップ。⚠ **ここでは送らない** — 次にダブルタップの
                        // 2 回目が来るかもしれないので、[doubleTapMs] だけ保留する。
                        lastTapUpTime = event.eventTime
                        lastTapUpX = event.x
                        lastTapUpY = event.y
                        pendingClick = true
                        removeCallbacks(singleClickRunnable)
                        postDelayed(singleClickRunnable, doubleTapMs)
                    }
                }
                holdFired = false
                touchMove = null
            }
        }
        return true
    }

    /**
     * 2 本目の指が来たとき、「片指で押さえて操作」に入るか。
     * 1 本目が [anchorDelayMs] 以上置かれていて、動いておらず、ほかの操作の途中でないときだけ。
     */
    private fun canStartAnchor(event: MotionEvent): Boolean =
        !twoFinger && !dragHeld && !dtHolding && !movedFar &&
            holdUsed(GuiGesture.Hold.TAP) &&
            event.getPointerId(0) == anchorId &&
            event.eventTime - event.downTime >= anchorDelayMs

    /**
     * 2 本目の指が来たとき、「ダブルタップの 2 回目を押さえたまま操作」に入るか (1.1.118)。
     * 2 回目の指をまだ動かしておらず (ドラッグに入っていない)、どれかに動きがあるときだけ。
     */
    private fun canStartDoubleTapHold(event: MotionEvent): Boolean =
        dtHolding && !twoFinger && !dragHeld && !movedFar && doubleTapHoldUsed() &&
            event.getPointerId(0) == anchorId

    private fun startAnchor(event: MotionEvent, fromDoubleTap: Boolean) {
        cancelHoldClick()       // 押さえる指の長押し右クリックは捨てる (輪も消す)
        holdFired = false
        cancelPendingClick()
        dtHolding = false       // ダブルクリックにもドラッグにもしない
        anchorMode = true
        anchorFromDoubleTap = fromDoubleTap
        anchorTapPending = false
        beginSwipe(event)
    }

    /** 2 本目の指 (今回の ACTION_POINTER_DOWN の指) を覚える。 */
    private fun beginSwipe(event: MotionEvent) {
        val i = event.actionIndex
        swipeId = event.getPointerId(i)
        swipeDownX = event.getX(i)
        swipeDownY = event.getY(i)
        swipeLastX = swipeDownX
        swipeLastY = swipeDownY
        swipeDownTime = event.eventTime
        swipeMoved = false
        lastMoveTime = event.eventTime
        scrollAccumY = 0f
    }

    /** 押さえたまま、ほかに [n] 本の指 (2 / 3) の動作のどれかに動きがあるか。 */
    private fun multiHoldUsed(n: Int): Boolean = if (n == 2) {
        !holdAction(GuiGesture.Second.PINCH).isNone ||
            !holdAction(GuiGesture.Second.TWO_FINGER_TAP).isNone ||
            !holdAction(GuiGesture.Second.TWO_FINGER_MOVE).isNone
    } else {
        !holdAction(GuiGesture.Second.THREE_FINGER_TAP).isNone ||
            !holdAction(GuiGesture.Second.THREE_FINGER_MOVE).isNone
    }

    /**
     * 押さえたまま、ほかの指が 2 本以上になった (または増えた)。
     * 2 本目のスワイプが先に始まっていたら (指を置く間に少し動いた)、そのドラッグは放す。
     */
    private fun enterMultiHold(event: MotionEvent, extras: Int) {
        if (!multiHold) {
            releaseDrag()
            anchorTapPending = false
            multiHold = true
            mhStartTime = swipeDownTime     // 1 本目を置いた時刻から叩いたかを測る
            mhMoved = swipeMoved
            mhMax = 0
            mhDown.clear()
            if (swipeId >= 0) mhDown[swipeId] = swipeDownX to swipeDownY
            swipeId = -1
            swipeMoved = false
        }
        val i = event.actionIndex
        mhDown[event.getPointerId(i)] = event.getX(i) to event.getY(i)
        mhMax = maxOf(mhMax, extras)
        // 本数が変わったら見分けをやり直す (基準 = いまの重心と間隔)。
        mhMode = MhMode.UNDECIDED
        val (cx, cy, span) = extrasShape(event, -1)
        mhBaseCx = cx; mhBaseCy = cy; mhBaseSpan = span
        mhPrevCx = cx; mhPrevCy = cy; mhPrevSpan = span
        scrollAccumY = 0f
    }

    /**
     * 押さえた指以外の指の重心と広がり ([skipIndex] の指は除く・離れていく指用)。
     * 広がり = 重心からの平均距離 × 2 (2 本ならちょうど 2 本の間隔)。
     */
    private fun extrasShape(event: MotionEvent, skipIndex: Int): Triple<Float, Float, Float> {
        var n = 0; var sx = 0f; var sy = 0f
        for (i in 0 until event.pointerCount) {
            if (i == skipIndex || event.getPointerId(i) == anchorId) continue
            sx += event.getX(i); sy += event.getY(i); n++
        }
        if (n == 0) return Triple(0f, 0f, 0f)
        val cx = sx / n; val cy = sy / n
        var d = 0f
        for (i in 0 until event.pointerCount) {
            if (i == skipIndex || event.getPointerId(i) == anchorId) continue
            d += kotlin.math.hypot(event.getX(i) - cx, event.getY(i) - cy)
        }
        return Triple(cx, cy, d / n * 2f)
    }

    /** 押さえたまま、ほかに 2 本 / 3 本の指が動いた。 */
    private fun handleMultiHoldMove(event: MotionEvent) {
        if (mhMode == MhMode.DONE) return
        if (!mhMoved) {
            for (i in 0 until event.pointerCount) {
                val d = mhDown[event.getPointerId(i)] ?: continue
                if (kotlin.math.hypot(event.getX(i) - d.first, event.getY(i) - d.second) > touchSlop) mhMoved = true
            }
            if (!mhMoved) return
        }
        val extras = event.pointerCount - 1
        val (cx, cy, span) = extrasShape(event, -1)
        if (mhMode == MhMode.UNDECIDED) {
            mhMode = if (extras >= 3) {
                if (holdAction(GuiGesture.Second.THREE_FINGER_MOVE).isNone) MhMode.DONE else MhMode.MOVE
            } else {
                val pinch = !holdAction(GuiGesture.Second.PINCH).isNone
                val move = !holdAction(GuiGesture.Second.TWO_FINGER_MOVE).isNone
                when {
                    pinch && move ->
                        if (kotlin.math.abs(span - mhBaseSpan) >= kotlin.math.hypot(cx - mhBaseCx, cy - mhBaseCy)) MhMode.PINCH
                        else MhMode.MOVE
                    pinch -> MhMode.PINCH
                    move -> MhMode.MOVE
                    else -> MhMode.DONE
                }
            }
            if (mhMode == MhMode.DONE) return
            // 見分けるまでに動いたぶんも、最初のフレームでまとめて反映する (前回 = 基準のまま)。
        }
        when (mhMode) {
            MhMode.PINCH -> when (holdAction(GuiGesture.Second.PINCH).type) {
                GuiGestureAction.Type.ZOOM -> zoomBySpan(span, cx, cy)
                GuiGestureAction.Type.CTRL_SCROLL -> wheelAtCursor(span - mhPrevSpan, ctrl = true)
                GuiGestureAction.Type.SCROLL -> wheelAtCursor(span - mhPrevSpan)
                else -> Unit
            }
            MhMode.MOVE -> {
                val g = if (extras >= 3) GuiGesture.Second.THREE_FINGER_MOVE else GuiGesture.Second.TWO_FINGER_MOVE
                when (holdAction(g).type) {
                    GuiGestureAction.Type.ZOOM_PAN -> {
                        zoomBySpan(span, cx, cy)
                        viewport?.let { panBy(it, cx - mhPrevCx, cy - mhPrevCy) }
                    }
                    GuiGestureAction.Type.SCROLL -> accumulateWheel(cy - mhPrevCy, cx, cy)
                    else -> Unit
                }
            }
            else -> Unit
        }
        mhPrevCx = cx; mhPrevCy = cy; mhPrevSpan = span
    }

    /** 広がりの変化ぶん、手元の表示を ([cx],[cy]) を中心に拡大・縮小する。 */
    private fun zoomBySpan(span: Float, cx: Float, cy: Float) {
        val vp = viewport ?: return
        if (mhPrevSpan <= 0f || span <= 0f) return
        val newScale = (vp.scale * (span / mhPrevSpan)).coerceIn(1f, MAX_ZOOM)
        if (newScale != vp.scale) zoomAround(vp, newScale, cx, cy)
    }

    /**
     * 押さえたまま、ほかの指が 1 本離れた。全部離れた (押さえた指だけになった) ら、叩いたかを見て終える。
     * まだ残っていれば、残りは全部離すまで何もしない (本数が減った途中で別の動きにしない)。
     */
    private fun leaveMultiHoldFinger(event: MotionEvent) {
        val left = event.pointerCount - 2   // 離れていく指と押さえた指を除く
        if (left > 0) {
            mhMode = MhMode.DONE
            return
        }
        multiHold = false
        if (!mhMoved && event.eventTime - mhStartTime <= multiTapMs) {
            val a = holdAction(if (mhMax >= 3) GuiGesture.Second.THREE_FINGER_TAP else GuiGesture.Second.TWO_FINGER_TAP)
            if (!a.isNone) perform(a)
        }
    }

    /** 片指押さえの操作を終える。保持していた左ボタンも放す。 */
    private fun endAnchor() {
        if (!anchorMode) return
        anchorMode = false
        anchorFromDoubleTap = false
        multiHold = false
        swipeId = -1
        anchorTapPending = false
        releaseDrag()
    }

    private fun handleAnchor(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> {
                // 押さえた指のほかの本数 (いま置いた指を含む)。1 本 = 叩く / スワイプ、
                // 2 本 = ピンチ・2 本で叩く / 動かす、3 本 = 3 本で叩く / 動かす (1.1.128)。
                // その本数に動きが無いか、4 本以上は別の操作のつもり。ドラッグを放し、全部離すまで何もしない。
                val extras = event.pointerCount - 1
                when {
                    extras == 1 -> beginSwipe(event)
                    extras == 2 && (multiHoldUsed(2) || multiHoldUsed(3)) -> enterMultiHold(event, extras)
                    extras == 3 && multiHoldUsed(3) -> enterMultiHold(event, extras)
                    extras == 3 && multiHold -> mhMode = MhMode.DONE    // 2 本の途中で 3 本目: 全部離すまで何もしない
                    else -> {
                        endAnchor()
                        twoFinger = true
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (multiHold) {
                    handleMultiHoldMove(event)
                    return
                }
                val i = event.findPointerIndex(swipeId)
                if (i < 0) return           // 押さえている指だけが動いた: 何もしない
                val x = event.getX(i)
                val y = event.getY(i)
                val type = holdAction(GuiGesture.Second.SWIPE).type
                if (!swipeMoved) {
                    if (kotlin.math.hypot(x - swipeDownX, y - swipeDownY) <= touchSlop) return
                    anchorTapPending = false
                    swipeMoved = true
                    val button = dragButtonOf(type)
                    if (button != null && !dragHeld && !beginDrag(button)) return
                }
                if (swipeMoved) {
                    // 押さえる指は無視し、2 本目の動きだけで扱う (絶対モードでもカーソルは相対)。
                    when (type) {
                        GuiGestureAction.Type.SCROLL -> wheelAtCursor(y - swipeLastY)
                        GuiGestureAction.Type.NONE -> Unit
                        else -> moveCursorBy(x - swipeLastX, y - swipeLastY, event.eventTime)
                    }
                    swipeLastX = x
                    swipeLastY = y
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val id = event.getPointerId(event.actionIndex)
                if (id == anchorId) {
                    // 押さえていた指を離した = ボタンを放した。残りの指は全部離れるまで何もしない。
                    endAnchor()
                    twoFinger = true
                    return
                }
                if (multiHold) {
                    leaveMultiHoldFinger(event)
                    return
                }
                if (id != swipeId) return
                swipeId = -1
                if (swipeMoved || dragHeld) return
                // 置いたまましばらく止めてから離したものは「叩いた」に数えない。
                if (event.eventTime - swipeDownTime > multiTapMs) {
                    anchorTapPending = false
                    return
                }
                // 2 本目を動かさずに離した = 叩いた。片指押さえ・ダブルタップ押さえで同じ扱い (1.1.125)。
                val single = holdAction(GuiGesture.Second.TAP)
                val double = holdAction(GuiGesture.Second.DOUBLE_TAP)
                if (double.isNone) {
                    // 2 回叩くに動きが無い = 2 回目を待たなくてよい。その場で送る。
                    anchorTapPending = false
                    if (!single.isNone) perform(single)
                    return
                }
                val second = anchorTapPending &&
                    event.eventTime - anchorTapUpTime <= doubleTapMs &&
                    kotlin.math.hypot(swipeDownX - anchorTapX, swipeDownY - anchorTapY) <= doubleTapSlop
                if (second) {
                    // 2 回目。保留していた 1 回目の動きは送らない。
                    anchorTapPending = false
                    cancelHoldSingle()
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    perform(double)
                } else {
                    anchorTapPending = true
                    anchorTapUpTime = event.eventTime
                    anchorTapX = swipeDownX
                    anchorTapY = swipeDownY
                    // 1 回叩くにも動きがあれば、2 回目が来ないと分かってから送る。
                    if (!single.isNone) {
                        holdSingleAction = single
                        holdSinglePending = true
                        removeCallbacks(holdSingleRunnable)
                        postDelayed(holdSingleRunnable, doubleTapMs)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                endAnchor()
                twoFinger = false
            }
        }
    }

    /** 払う向きの割り当て (2 本指 / 3 本指 × 左 / 右)。4 本以上は 3 本指として扱う。 */
    private fun swipeGestureOf(three: Boolean, left: Boolean): GuiGesture = when {
        three && left -> GuiGesture.THREE_FINGER_SWIPE_LEFT
        three -> GuiGesture.THREE_FINGER_SWIPE_RIGHT
        left -> GuiGesture.TWO_FINGER_SWIPE_LEFT
        else -> GuiGesture.TWO_FINGER_SWIPE_RIGHT
    }

    /** どれかの払う向きに動きがあるか。無ければ待たずに「動かす」で始める (今までと同じ)。 */
    private fun multiSwipeUsed(): Boolean =
        !gestures[GuiGesture.TWO_FINGER_SWIPE_LEFT].isNone || !gestures[GuiGesture.TWO_FINGER_SWIPE_RIGHT].isNone ||
            !gestures[GuiGesture.THREE_FINGER_SWIPE_LEFT].isNone || !gestures[GuiGesture.THREE_FINGER_SWIPE_RIGHT].isNone

    /** 「動かす」か「払う」かの見分けを (やり直し) 始める。基準 = いまの重心と指の間隔。 */
    private fun startMultiDecision(event: MotionEvent) {
        multiMode = if (multiSwipeUsed() || pinchUsed()) MultiMode.UNDECIDED else MultiMode.MOVE
        val (cx, cy) = avgCentroid(event)
        multiBaseX = cx
        multiBaseY = cy
        multiBaseSpan = spanOf(event)
    }

    /** 重心が touch slop を越えたら、払うか動かすかを決める (以後その指が全部離れるまで変えない)。 */
    private fun decideMulti(event: MotionEvent) {
        val (cx, cy) = avgCentroid(event)
        val dx = cx - multiBaseX
        val dy = cy - multiBaseY
        val spanDelta = kotlin.math.abs(spanOf(event) - multiBaseSpan)
        // ピンチは重心がほとんど動かないので、間隔の変化でも決める (1.2.28)。
        if (kotlin.math.hypot(dx, dy) <= touchSlop && (!pinchUsed() || spanDelta <= touchSlop)) return
        // 2 本指で、間隔の変化が重心の移動より大きければピンチ (割り当てがあるときだけ)。
        if (pinchUsed() && !scrollGesture && event.pointerCount == 2 && spanDelta >= kotlin.math.hypot(dx, dy)) {
            multiMode = MultiMode.PINCH
            return
        }
        val horizontal = kotlin.math.abs(dx) >= 2f * kotlin.math.abs(dy)
        val pinching = spanDelta >= kotlin.math.abs(dx)
        val g = swipeGestureOf(scrollGesture, dx < 0f)
        multiMode = if (horizontal && !pinching && !gestures[g].isNone) MultiMode.SWIPE else MultiMode.MOVE
    }

    /** 払うと決まった後: 重心が [SWIPE_DISTANCE_DP] 横へ動いたら 1 回だけ動きを実行する。 */
    private fun handleMultiSwipe(event: MotionEvent) {
        if (multiSwipeFired) return
        val dx = avgCentroid(event).first - multiBaseX
        if (kotlin.math.abs(dx) < SWIPE_DISTANCE_DP * resources.displayMetrics.density) return
        multiSwipeFired = true
        val a = gestures[swipeGestureOf(scrollGesture, dx < 0f)]
        if (!a.isNone) perform(a)
    }

    /** 「2 本指でピンチイン・アウト」([GuiGesture.PINCH]、1.2.28) に動きがあるか。無ければ今までどおり 2 本指で動かすに含める。 */
    private fun pinchUsed(): Boolean = !gestures[GuiGesture.PINCH].isNone

    /**
     * ピンチと決まった後の 1 フレーム (1.2.28)。間隔の変化ぶんを、割り当てた動きにする。
     * 見分けるまでに変わったぶんも、最初のフレームでまとめて反映する ([prevSpan] は 2 本になった時点のまま)。
     */
    private fun handlePinch(event: MotionEvent) {
        if (event.pointerCount < 2) return
        val span = spanOf(event)
        val (cx, cy) = centroidOf(event)
        when (gestures[GuiGesture.PINCH].type) {
            GuiGestureAction.Type.ZOOM -> viewport?.let { vp ->
                if (prevSpan > 0f && span > 0f) {
                    val newScale = (vp.scale * (span / prevSpan)).coerceIn(1f, MAX_ZOOM)
                    if (newScale != vp.scale) zoomAround(vp, newScale, cx, cy)
                }
            }
            GuiGestureAction.Type.CTRL_SCROLL -> wheelAtCursor(span - prevSpan, ctrl = true)
            GuiGestureAction.Type.SCROLL -> wheelAtCursor(span - prevSpan)
            else -> Unit
        }
        prevSpan = span; prevCx = cx; prevCy = cy
    }

    /** 2 本指の移動 1 フレーム分を処理: ピンチでズーム、並進でパン。ホイールは3本指だけ。 */
    private fun handleTwoFingerTransform(event: MotionEvent) {
        val vp = viewport ?: return
        val c = centroidOf(event)
        val cx = c.first; val cy = c.second
        val span = spanOf(event)

        // 1) ピンチ → ズーム (centroid を固定点にして拡大)
        if (prevSpan > 0f && span > 0f) {
            val newScale = (vp.scale * (span / prevSpan)).coerceIn(1f, MAX_ZOOM)
            if (newScale != vp.scale) zoomAround(vp, newScale, cx, cy)
        }
        // 縮小して等倍へ戻ってもホイールへ切り替えない。
        // 背景上のホイールは接続先でデスクトップ切替に割り当てられることがある。
        val dx = cx - prevCx
        val dy = cy - prevCy
        panBy(vp, dx, dy)

        prevSpan = span
        prevCx = cx
        prevCy = cy
    }

    /** 全ポインタの重心 (3 本指スクロール用)。 */
    /** [skip] 番目の指を除いた重心 (その指が離れた後の重心)。 */
    private fun avgCentroidWithout(e: MotionEvent, skip: Int): Pair<Float, Float> {
        var sx = 0f; var sy = 0f; var n = 0
        for (i in 0 until e.pointerCount) {
            if (i == skip) continue
            sx += e.getX(i); sy += e.getY(i); n++
        }
        return if (n == 0) avgCentroid(e) else (sx / n) to (sy / n)
    }

    private fun avgCentroid(e: MotionEvent): Pair<Float, Float> {
        val n = e.pointerCount
        if (n <= 0) return e.x to e.y
        var sx = 0f; var sy = 0f
        for (i in 0 until n) { sx += e.getX(i); sy += e.getY(i) }
        return (sx / n) to (sy / n)
    }

    /** 3 本指の縦移動をホイールに変換 (アプリ内スクロール)。ズーム/パンはしない。 */
    private fun handleThreeFingerScroll(event: MotionEvent) {
        val (cx, cy) = avgCentroid(event)
        val dy = cy - prevCy3
        prevCx3 = cx
        prevCy3 = cy
        accumulateWheel(dy, cx, cy)
    }

    private fun spanOf(e: MotionEvent): Float {
        if (e.pointerCount < 2) return 0f
        return kotlin.math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))
    }

    private fun centroidOf(e: MotionEvent): Pair<Float, Float> {
        if (e.pointerCount < 2) return e.x to e.y
        return ((e.getX(0) + e.getX(1)) / 2f) to ((e.getY(0) + e.getY(1)) / 2f)
    }

    /** centroid (cx,cy) の下の FB 点を固定したまま [newScale] へズーム。 */
    private fun zoomAround(vp: GuiViewport, newScale: Float, cx: Float, cy: Float) {
        val client = desktopClient ?: return
        val fbW = client.width; val fbH = client.height
        if (fbW <= 0 || fbH <= 0 || width <= 0 || height <= 0) return
        val fitScale = minOf(width.toFloat() / fbW, height.toFloat() / fbH)
        if (fitScale <= 0f) return
        val oldEff = fitScale * vp.scale
        val oldLeft = (width - fbW * oldEff) / 2f + vp.panX
        val oldTop = (height - fbH * oldEff) / 2f + vp.panY
        val fbx = (cx - oldLeft) / oldEff
        val fby = (cy - oldTop) / oldEff
        val newEff = fitScale * newScale
        val newDw = fbW * newEff; val newDh = fbH * newEff
        val panX = (cx - fbx * newEff) - (width - newDw) / 2f
        val panY = (cy - fby * newEff) - (height - newDh) / 2f
        val (cpx, cpy) = clampPan(panX, panY, newDw, newDh)
        vp.apply(newScale, cpx, cpy)
    }

    private fun panBy(vp: GuiViewport, dx: Float, dy: Float) {
        val client = desktopClient ?: return
        val fbW = client.width; val fbH = client.height
        if (fbW <= 0 || fbH <= 0 || width <= 0 || height <= 0) return
        val eff = minOf(width.toFloat() / fbW, height.toFloat() / fbH) * vp.scale
        val (cpx, cpy) = clampPan(vp.panX + dx, vp.panY + dy, fbW * eff, fbH * eff)
        vp.apply(vp.scale, cpx, cpy)
    }

    /** パン量を画像が画面から外れない範囲にクランプ (拡大表示が画面より大きいときのみ移動可)。 */
    private fun clampPan(panX: Float, panY: Float, dw: Float, dh: Float): Pair<Float, Float> {
        val maxX = maxOf(0f, (dw - width) / 2f)
        val maxY = maxOf(0f, (dh - height) / 2f)
        return panX.coerceIn(-maxX, maxX) to panY.coerceIn(-maxY, maxY)
    }

    /**
     * 指の縦移動 (画面 px) を貯めて一定量ごとにホイール 1 ノッチを送る。
     *
     * ⚠ 送る場所: 相対 (タッチパッド) のときは**ポインターの位置**、絶対のときは指の位置 (1.2.14)。
     * 以前は相対でも指の位置へ送っていたので、ポインターの下ではなく指を置いた所がスクロールし、
     * ホイールと一緒に送る位置でポインターまで指の所へ飛んでいた。
     */
    private fun accumulateWheel(dyScreen: Float, cx: Float, cy: Float) {
        if (relativeTouch()) {
            val pos = ensureCursor() ?: return
            accumulateWheelFb(dyScreen, pos.x.toInt(), pos.y.toInt())
            return
        }
        val (fx, fy) = toFb(cx, cy) ?: return
        accumulateWheelFb(dyScreen, fx, fy)
    }

    /** 指でポインターを動かす (タッチパッドの) 使い方か。絶対座標モードでなければそう。 */
    private fun relativeTouch(): Boolean =
        forceRelativeTouch || cursor?.snapshot()?.mode != GuiCursor.Mode.ABSOLUTE

    /** 最後の指を離したとき、直前のスクロールが速ければ慣性で続ける。 */
    private fun maybeStartFling(upTime: Long) {
        val samples = scrollSamples.toList()
        scrollSamples.clear()
        if (!scrollFling || samples.isEmpty()) return
        // 離す前に指が止まっていたら続けない (止めてから離したのに流れるのを防ぐ)。
        if (upTime - samples.last().first > FLING_IDLE_MS) return
        val from = samples.first().first
        val span = (upTime - from).coerceAtLeast(16L)
        val v = samples.sumOf { it.second.toDouble() }.toFloat() / span
        if (kotlin.math.abs(v) < FLING_START_PX_PER_MS) return
        flingVelocity = v.coerceIn(-FLING_MAX_PX_PER_MS, FLING_MAX_PX_PER_MS)
        flingLastFrameNs = System.nanoTime()
        flinging = true
        postOnAnimation(flingFrame)
    }

    private fun stopFling() {
        if (!flinging) return
        flinging = false
        flingVelocity = 0f
        removeCallbacks(flingFrame)
        scrollAccumY = 0f
    }

    /**
     * 縦移動 (画面 px) を貯めて、FB 座標 (fx,fy) でホイールを送る。
     * [ctrl] なら 1 ノッチごとに Ctrl を押して放す (ピンチの Ctrl+ホイール・1.1.118)。
     */
    private fun accumulateWheelFb(dyScreen: Float, fx: Int, fy: Int, ctrl: Boolean = false) {
        val c = desktopClient ?: return
        // 速さ・向き (1.1.119)。⚠ Ctrl+ホイール (ピンチの拡大・縮小) の向きは変えない —
        // 逆にすると「広げたのに縮む」になる。速さは指の移動量を何 px で 1 ノッチにするか。
        val step = wheelStep()
        // 指で動かした分を速さの記録に入れる (Ctrl+ホイールの拡大・縮小と、慣性で送る分は入れない)。
        if (!ctrl && !flingSending) {
            val now = SystemClock.uptimeMillis()
            scrollSamples.addLast(now to dyScreen)
            while (scrollSamples.isNotEmpty() && now - scrollSamples.first().first > FLING_WINDOW_MS) scrollSamples.removeFirst()
            flingFx = fx; flingFy = fy
        }
        scrollAccumY += if (scrollReverse && !ctrl) -dyScreen else dyScreen
        while (scrollAccumY <= -step) {     // 指を上へ → コンテンツ下スクロール
            wheelNotch(c, RemoteDesktopClient.BUTTON_WHEEL_DOWN, fx, fy, ctrl)
            scrollAccumY += step
        }
        while (scrollAccumY >= step) {      // 指を下へ → コンテンツ上スクロール
            wheelNotch(c, RemoteDesktopClient.BUTTON_WHEEL_UP, fx, fy, ctrl)
            scrollAccumY -= step
        }
    }

    /** ホイール 1 ノッチにする指の移動量 (画面 px)。 */
    private fun wheelStep(): Float =
        WHEEL_STEP / scrollSpeed.coerceIn(AppSettings.MIN_GUI_SCROLL_SPEED, AppSettings.MAX_GUI_SCROLL_SPEED)

    private fun wheelNotch(c: RemoteDesktopClient, button: Int, fx: Int, fy: Int, ctrl: Boolean) {
        if (ctrl) c.sendKeyEvent(GuiKeyMapper.XK_Control_L, down = true)
        try {
            c.sendPointerEvent(button, fx, fy)
            c.sendPointerEvent(0, fx, fy)
        } finally {
            if (ctrl) c.sendKeyEvent(GuiKeyMapper.XK_Control_L, down = false)
        }
    }

    // ---- キーボード -------------------------------------------------------

    /** OS ソフト IME を表示する (SYSTEM キーボードモードで使う)。冪等。 */
    fun showIme() {
        if (imeShown) return
        if (!isFocused) requestFocus()
        val imm = context.getSystemService(InputMethodManager::class.java)
        imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        imeShown = true
    }

    /** OS ソフト IME を隠す。冪等。 */
    fun hideIme() {
        if (!imeShown) return
        val imm = context.getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(windowToken, 0)
        imeShown = false
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_NULL
        outAttrs.imeOptions = (
            EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                EditorInfo.IME_FLAG_NO_FULLSCREEN or
                EditorInfo.IME_ACTION_NONE
            )
        return GuiInputConnection(this)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // BACK 等は系統に委ねる（戻る/IME 閉じる）。
        if (keyCode == KeyEvent.KEYCODE_BACK) return super.onKeyDown(keyCode, event)
        val keysym = GuiKeyMapper.keysymForKeyEvent(event)
        if (keysym == 0) return super.onKeyDown(keyCode, event)
        desktopClient?.sendKeyEvent(keysym, down = true)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) return super.onKeyUp(keyCode, event)
        val keysym = GuiKeyMapper.keysymForKeyEvent(event)
        if (keysym == 0) return super.onKeyUp(keyCode, event)
        desktopClient?.sendKeyEvent(keysym, down = false)
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private companion object {
        /** ホイール 1 ノッチに必要な縦移動量(画面 px)。小さいほど敏感。 */
        const val WHEEL_STEP = 40f
        /** ピンチズームの最大倍率 (フィット基準)。 */
        const val MAX_ZOOM = 5f
        /** 2 本指 / 3 本指で左右へ払ったとみなす、重心の横の移動量 (dp)。 */
        const val SWIPE_DISTANCE_DP = 48f
        /** 慣性: 離す直前のこの時間 (ms) の動きから速さを出す。 */
        const val FLING_WINDOW_MS = 100L
        /** 慣性: 最後の動きから離すまでがこれより長ければ (指を止めてから離した) 続けない。 */
        const val FLING_IDLE_MS = 80L
        /** 慣性: これより遅ければ始めない / これより遅くなったら止める (画面 px / ms)。 */
        const val FLING_START_PX_PER_MS = 0.3f
        const val FLING_STOP_PX_PER_MS = 0.05f
        /** 慣性: 速さの上限 (画面 px / ms)。 */
        const val FLING_MAX_PX_PER_MS = 8f
        /** 慣性: 速さが 1/e になるまでの時間 (ms)。大きいほど長く滑る。 */
        const val FLING_DECAY_MS = 325f
        /** 慣性: ノッチの間隔がこれ (ms) より空く速さになったら、もう滑って見えないので止める (1.2.25)。 */
        const val FLING_TAIL_MS = 250f
    }

    /** IME の確定文字を keysym で送る InputConnection。 */
    private class GuiInputConnection(
        private val view: GuiInputView,
    ) : BaseInputConnection(view, /* fullEditor = */ false) {

        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            sendAsKeysyms(text)
            return true
        }

        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
            // GUI 側に変換中表示は無いので、確定 (commitText) でまとめて送る。ここでは何もしない。
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            val c = view.desktopClient ?: return true
            repeat(beforeLength.coerceAtLeast(0)) { c.tapKey(GuiKeyMapper.XK_BackSpace) }
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            // 一部 IME は Enter/Backspace 等を KeyEvent で送ってくる。
            val keysym = GuiKeyMapper.keysymForKeyEvent(event)
            if (keysym != 0) {
                view.desktopClient?.sendKeyEvent(keysym, down = event.action == KeyEvent.ACTION_DOWN)
                return true
            }
            return super.sendKeyEvent(event)
        }

        private fun sendAsKeysyms(text: CharSequence?) {
            val c = view.desktopClient ?: return
            val s = text?.toString() ?: return
            var i = 0
            while (i < s.length) {
                val cp = s.codePointAt(i)
                val keysym = GuiKeyMapper.keysymForCodePoint(cp)
                if (keysym != 0) {
                    if (view.ctrlSticky) {
                        GuiKeyMapper.sendKeysymWithCtrl(c, keysym)
                        view.onCtrlConsumed?.invoke()
                    } else {
                        c.tapKey(keysym)
                    }
                }
                i += Character.charCount(cp)
            }
        }
    }
}
