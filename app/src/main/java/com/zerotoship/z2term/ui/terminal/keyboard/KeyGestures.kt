package com.zerotoship.z2term.ui.terminal.keyboard

import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * キーの押し始めを待つ。**キーの枠の外で置かれた指は受け付けない** (1.2.26)。
 *
 * ⚠ Compose は小さな部品を押しやすくするため、部品の少し外で置かれた指もその部品へ回すことがある。
 * GUI タブで GUI (埋め込んだ Android の部品) の上に 2 本指を置くと、その指が近くのキーへ回され、
 * キーボードの外を触っているのに指の下の方にあるキーが押されていた (利用者の指摘。ピンチでも 2 本指の移動でも)。
 * 受け取った指の位置がキーの枠の外なら、その指は見送って次を待つ。
 */
internal suspend fun AwaitPointerEventScope.awaitKeyDown(
    requireUnconsumed: Boolean = true,
    pass: PointerEventPass = PointerEventPass.Main,
): PointerInputChange {
    while (true) {
        val down = awaitFirstDown(requireUnconsumed = requireUnconsumed, pass = pass)
        val p = down.position
        val inside = p.x >= 0f && p.y >= 0f && p.x < size.width && p.y < size.height
        // 調査用 (1.2.27): GUI に指を置いている間にキーが指を受け取ったら、その位置を残す。
        com.zerotoship.z2term.gui.TouchProbe.onKeyDown(p.x, p.y, size.width, size.height, inside)
        if (inside) return down
    }
}

/** 補助バーでは、割り当て済みフリックを優先し、未割り当て方向のドラッグはスクロールへ渡す。 */
internal suspend fun PointerInputScope.detectAccessoryKeyGestures(
    scope: CoroutineScope,
    key: KeyDef,
    onPressedChange: (Boolean) -> Unit,
    onFlickChange: (KeyGesture?) -> Unit,
    onGesture: (KeyGesture) -> Unit,
) {
    var pendingTap: Job? = null
    var hold: Job? = null
    var lastUp = 0L
    val hasDouble = key.actionsFor(KeyGesture.DOUBLE_TAP).isNotEmpty()
    val hasLong = key.actionsFor(KeyGesture.LONG_PRESS).isNotEmpty()
    val doubleTimeout = viewConfiguration.doubleTapTimeoutMillis
    val longTimeout = viewConfiguration.longPressTimeoutMillis
    val slop = viewConfiguration.touchSlop
    try {
        awaitPointerEventScope {
            while (true) {
                val down = awaitKeyDown(requireUnconsumed = true, pass = PointerEventPass.Initial)
                val secondTap = pendingTap?.isActive == true && down.uptimeMillis - lastUp <= doubleTimeout
                pendingTap?.cancel()
                onPressedChange(true)
                onFlickChange(null)
                var flick: KeyGesture? = null
                var fired = false
                var cancelled = false
                if (hasLong || key.repeatable) {
                    hold = scope.launch {
                        delay(if (hasLong) longTimeout else key.repeatInitialMs)
                        fired = true
                        if (hasLong) onGesture(KeyGesture.LONG_PRESS)
                        else while (isActive) {
                            onGesture(KeyGesture.TAP)
                            delay(key.repeatIntervalMs)
                        }
                    }
                }
                while (true) {
                    // Initial で方向を決め、フリックは親の横スクロールが始まる前に消費する。
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    val dx = change.position.x - down.position.x
                    val dy = change.position.y - down.position.y
                    if (change.isConsumed) cancelled = true
                    if (!cancelled && !fired && maxOf(abs(dx), abs(dy)) > slop) {
                        hold?.cancel()
                        val direction = if (abs(dx) > abs(dy)) {
                            if (dx < 0) KeyGesture.LEFT else KeyGesture.RIGHT
                        } else if (dy < 0) KeyGesture.UP else KeyGesture.DOWN
                        if (key.actionsFor(direction).isNotEmpty()) {
                            flick = direction
                            onFlickChange(direction)
                            change.consume()
                            if (!key.flickOnRelease) {
                                fired = true
                                onGesture(direction)
                            }
                        } else if (flick == null) cancelled = true
                    }
                    if (cancelled) {
                        hold?.cancel()
                        onPressedChange(false)
                    } else if (flick != null || fired) change.consume()
                    if (!change.pressed) {
                        hold?.cancel()
                        if (!cancelled && !fired) {
                            when {
                                flick != null -> onGesture(flick)
                                secondTap -> onGesture(KeyGesture.DOUBLE_TAP)
                                hasDouble -> {
                                    lastUp = change.uptimeMillis
                                    pendingTap = scope.launch { delay(doubleTimeout); onGesture(KeyGesture.TAP) }
                                }
                                else -> onGesture(KeyGesture.TAP)
                            }
                        }
                        break
                    }
                }
                hold?.cancel()
                onPressedChange(false)
                onFlickChange(null)
            }
        }
    } finally {
        hold?.cancel()
        pendingTap?.cancel()
        onPressedChange(false)
        onFlickChange(null)
    }
}

/** 連打 (キーリピート) のタイミング既定値。 */
internal const val KEY_REPEAT_INITIAL_MS = 400L
internal const val KEY_REPEAT_INTERVAL_MS = 55L

/**
 * タップ + 長押し連打を検出する共通ジェスチャ。
 *
 *  - 短いタップ (連打が始まる前に離す) → onTap() 1 回
 *  - 押しっぱなし → 初回ディレイ後に onTap() を一定間隔で連打
 *
 * フリックを併用するキー (英字/かな) では使わず、FlickKey 側で独自に統合する。
 * 数字・矢印・space・⌫ などフリックの無いキー用。
 *
 * [onFlickLeft] を渡したときだけ、連打が始まる前に左へ払って離すと onTap の代わりにそれを呼ぶ
 * (かな面・数字面の ⏎ の 🎤・1.0.62)。null なら従来どおり (指がずれてもタップ)。
 */
internal suspend fun PointerInputScope.detectTapWithRepeat(
    scope: CoroutineScope,
    onPressedChange: (Boolean) -> Unit = {},
    onFlickLeft: (() -> Unit)? = null,
    onTap: () -> Unit
) {
    val flickThreshold = viewConfiguration.touchSlop * 1.4f
    awaitPointerEventScope {
        while (true) {
            val down = awaitKeyDown(requireUnconsumed = false)
            onPressedChange(true)
            var repeated = false
            var flicked = false
            val repeatJob = scope.launch {
                delay(KEY_REPEAT_INITIAL_MS)
                if (flicked) return@launch
                repeated = true
                while (isActive) {
                    onTap()
                    delay(KEY_REPEAT_INTERVAL_MS)
                }
            }
            // 指が離れるまで待つ
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (onFlickLeft != null && !repeated) {
                    val dx = change.position.x - down.position.x
                    val dy = change.position.y - down.position.y
                    flicked = -dx > flickThreshold && abs(dx) > abs(dy)
                }
                if (!change.pressed) break
            }
            repeatJob.cancel()
            onPressedChange(false)
            when {
                flicked -> onFlickLeft?.invoke()
                !repeated -> onTap()
            }
        }
    }
}
