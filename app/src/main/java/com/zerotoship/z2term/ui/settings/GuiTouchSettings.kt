package com.zerotoship.z2term.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zerotoship.z2term.R
import com.zerotoship.z2term.core.TerminalSession
import com.zerotoship.z2term.gui.GuiGesture
import com.zerotoship.z2term.gui.GuiGestureAction
import com.zerotoship.z2term.gui.GuiGestures
import com.zerotoship.z2term.gui.GuiKeyCombo
import com.zerotoship.z2term.settings.AppSettings
import com.zerotoship.z2term.ui.components.ConfirmDialog
import com.zerotoship.z2term.ui.theme.ZtsBgCard
import com.zerotoship.z2term.ui.theme.ZtsBgPrimary
import com.zerotoship.z2term.ui.theme.ZtsBorder
import com.zerotoship.z2term.ui.theme.ZtsError
import com.zerotoship.z2term.ui.theme.ZtsGreen
import com.zerotoship.z2term.ui.theme.ZtsTextPrimary
import com.zerotoship.z2term.ui.theme.ZtsTextSecondary

/**
 * GUI のタッチ操作 (1.1.116・利用者の要望)。⚙設定 › GUI のグループの中に直接並べる
 * (1.1.118 まで「GUI のタッチ操作…」から開く別画面だった)。
 *
 * ジェスチャーごとに動きを選ぶ一覧と、長押しの時間・ポインターの速さをまとめる。
 * 割り当ては [GuiGestures] の文字列 1 つで保存し、既定と同じものは書かない。
 * 「既定に戻す」は割り当てに加えて時間・速さも最初の値へ戻す (1.1.118・確認を挟む)。
 * ローカル GUI・VNC・RDP・仮想マシンのどの GUI タブにも同じものが効く。
 */
@Composable
fun GuiTouchSettings(settings: AppSettings.Snapshot, session: TerminalSession) {
    val gestures = remember(settings.guiGestures) { GuiGestures.decode(settings.guiGestures) }
    var editing by remember { mutableStateOf<GuiGesture?>(null) }
    var confirmReset by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            text = stringResource(R.string.gui_gestures_note),
            color = ZtsTextSecondary,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace
        )

        Section(title = stringResource(R.string.gui_gestures_section_tap)) {
            GestureRows(GuiGesture.entries.filter { it.kind == GuiGesture.Kind.TAP && !it.isDoubleTapHold && !it.isSwipe }, gestures) { editing = it }
        }
        Section(title = stringResource(R.string.gui_gestures_section_move)) {
            GestureRows(
                GuiGesture.entries.filter { (it.kind != GuiGesture.Kind.TAP || it.isSwipe) && !it.isDoubleTapHold },
                gestures
            ) { editing = it }
        }
        // ダブルタップの 2 回目を押さえたまま、もう一方の指で操作 (1.1.118)。
        Section(title = stringResource(R.string.gui_gestures_section_dt_hold)) {
            Text(
                text = stringResource(R.string.gui_gestures_dt_hold_note),
                color = ZtsTextSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
            GestureRows(GuiGesture.entries.filter { it.isDoubleTapHold }, gestures) { editing = it }
        }

        Section(title = stringResource(R.string.gui_gestures_section_timing)) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // 1 本指長押しの時間 (1.1.114)。輪が出るまでと、輪が一周するまで。
                // 「片指で押さえて」に入るまでの待ちも前者を使う。
                SliderField(
                    title = stringResource(R.string.settings_gui_hold_delay),
                    value = settings.guiHoldRingDelayMs.toFloat(),
                    range = AppSettings.MIN_GUI_HOLD_RING_DELAY_MS.toFloat()..AppSettings.MAX_GUI_HOLD_RING_DELAY_MS.toFloat(),
                    steps = (AppSettings.MAX_GUI_HOLD_RING_DELAY_MS - AppSettings.MIN_GUI_HOLD_RING_DELAY_MS) / 50 - 1,  // 0.05 秒刻み
                    valueLabel = { "%.2fs".format(it / 1000f) },
                    onChange = { session.setGuiHoldRingDelayMs(kotlin.math.round(it).toInt()) }
                )
                SliderField(
                    title = stringResource(R.string.settings_gui_hold_ring),
                    value = settings.guiHoldRingMs.toFloat(),
                    range = AppSettings.MIN_GUI_HOLD_RING_MS.toFloat()..AppSettings.MAX_GUI_HOLD_RING_MS.toFloat(),
                    steps = (AppSettings.MAX_GUI_HOLD_RING_MS - AppSettings.MIN_GUI_HOLD_RING_MS) / 50 - 1,  // 0.05 秒刻み
                    valueLabel = { "%.2fs".format(it / 1000f) },
                    onChange = { session.setGuiHoldRingMs(kotlin.math.round(it).toInt()) }
                )
                // ダブルタップの間隔と、叩いたに数える長さ (1.1.117)。
                SliderField(
                    title = stringResource(R.string.settings_gui_double_tap),
                    value = settings.guiDoubleTapMs.toFloat(),
                    range = AppSettings.MIN_GUI_DOUBLE_TAP_MS.toFloat()..AppSettings.MAX_GUI_DOUBLE_TAP_MS.toFloat(),
                    steps = (AppSettings.MAX_GUI_DOUBLE_TAP_MS - AppSettings.MIN_GUI_DOUBLE_TAP_MS) / 50 - 1,  // 0.05 秒刻み
                    valueLabel = { "%.2fs".format(it / 1000f) },
                    onChange = { session.setGuiDoubleTapMs(kotlin.math.round(it).toInt()) }
                )
                SliderField(
                    title = stringResource(R.string.settings_gui_multi_tap),
                    value = settings.guiMultiTapMs.toFloat(),
                    range = AppSettings.MIN_GUI_MULTI_TAP_MS.toFloat()..AppSettings.MAX_GUI_MULTI_TAP_MS.toFloat(),
                    steps = (AppSettings.MAX_GUI_MULTI_TAP_MS - AppSettings.MIN_GUI_MULTI_TAP_MS) / 50 - 1,  // 0.05 秒刻み
                    valueLabel = { "%.2fs".format(it / 1000f) },
                    onChange = { session.setGuiMultiTapMs(kotlin.math.round(it).toInt()) }
                )
                // ポインターの速さ・加速 (1.1.115)。相対移動 (トラックパッド式) のときだけ効く。
                SliderField(
                    title = stringResource(R.string.settings_gui_pointer_speed),
                    value = settings.guiPointerSpeed,
                    range = AppSettings.MIN_GUI_POINTER_SPEED..AppSettings.MAX_GUI_POINTER_SPEED,
                    steps = 9,  // 0.5〜3.0 を 0.25 刻み (11 段階・内部 9 ステップ)
                    valueLabel = { "%.2f×".format(it) },
                    onChange = { session.setGuiPointerSpeed(it) }
                )
                val accelLabels = listOf(
                    stringResource(R.string.settings_gui_pointer_accel_off),
                    stringResource(R.string.settings_gui_pointer_accel_low),
                    stringResource(R.string.settings_gui_pointer_accel_mid),
                    stringResource(R.string.settings_gui_pointer_accel_high),
                )
                SliderField(
                    title = stringResource(R.string.settings_gui_pointer_accel),
                    value = settings.guiPointerAccel.toFloat(),
                    range = 0f..AppSettings.MAX_GUI_POINTER_ACCEL.toFloat(),
                    steps = AppSettings.MAX_GUI_POINTER_ACCEL - 1,
                    valueLabel = { accelLabels[kotlin.math.round(it).toInt().coerceIn(0, accelLabels.lastIndex)] },
                    onChange = { session.setGuiPointerAccel(kotlin.math.round(it).toInt()) }
                )
                // スクロールの速さと向き (1.1.119)。1 本指・3 本指・片指押さえのスクロールと、
                // ピンチのスクロールに効く (Ctrl+ホイールの拡大・縮小は向きを変えない)。
                SliderField(
                    title = stringResource(R.string.settings_gui_scroll_speed),
                    value = settings.guiScrollSpeed,
                    range = AppSettings.MIN_GUI_SCROLL_SPEED..AppSettings.MAX_GUI_SCROLL_SPEED,
                    steps = 14,  // 0.25〜4.0 を 0.25 刻み (16 段階・内部 14 ステップ)
                    valueLabel = { "%.2f×".format(it) },
                    onChange = { session.setGuiScrollSpeed(it) }
                )
                ToggleField(
                    title = stringResource(R.string.settings_gui_scroll_reverse),
                    description = stringResource(R.string.settings_gui_scroll_reverse_desc),
                    checked = settings.guiScrollReverse,
                    onChange = { session.setGuiScrollReverse(it) }
                )
            }
        }
        ActionButton(label = stringResource(R.string.gui_gestures_reset)) { confirmReset = true }
    }

    if (confirmReset) {
        ConfirmDialog(
            title = stringResource(R.string.gui_gestures_reset_title),
            message = stringResource(R.string.gui_gestures_reset_msg),
            confirmLabel = stringResource(R.string.gui_gestures_reset),
            onConfirm = {
                confirmReset = false
                session.resetGuiTouch()
            },
            onCancel = { confirmReset = false }
        )
    }

    editing?.let { g ->
        GestureActionDialog(
            gesture = g,
            current = gestures[g],
            onDismiss = { editing = null },
            onChoose = { a ->
                session.setGuiGestures(gestures.with(g, a).encode())
                editing = null
            }
        )
    }
}

/** ジェスチャーの一覧。左に名前、右に今の動き。行を押すと選ぶ画面。 */
@Composable
private fun GestureRows(list: List<GuiGesture>, gestures: GuiGestures, onEdit: (GuiGesture) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .border(1.dp, ZtsBorder, RoundedCornerShape(6.dp))
    ) {
        list.forEachIndexed { i, g ->
            if (i > 0) HorizontalDivider(color = ZtsBorder, thickness = 1.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onEdit(g) }
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = gestureLabel(g),
                    color = ZtsTextPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f)
                )
                val a = gestures[g]
                Text(
                    text = actionLabel(a),
                    color = if (a.isNone) ZtsTextSecondary else ZtsGreen,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

/** 動きを選ぶ画面。「キーを送る」を選んだときだけキーの入力欄を出す。 */
@Composable
private fun GestureActionDialog(
    gesture: GuiGesture,
    current: GuiGestureAction,
    onDismiss: () -> Unit,
    onChoose: (GuiGestureAction) -> Unit,
) {
    var type by remember { mutableStateOf(current.type) }
    var key by remember { mutableStateOf(current.key) }
    val keyOk = type != GuiGestureAction.Type.KEY || GuiKeyCombo.parse(key) != null

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ZtsBgPrimary,
        title = {
            Text(
                text = gestureLabel(gesture),
                color = ZtsTextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                gesture.kind.choices.forEach { t ->
                    val selected = t == type
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { type = t }
                            .padding(horizontal = 8.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = if (selected) "●" else "○",
                            color = if (selected) ZtsGreen else ZtsTextSecondary,
                            fontSize = 12.sp
                        )
                        Text(
                            text = typeLabel(t),
                            color = if (selected) ZtsGreen else ZtsTextPrimary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
                if (type == GuiGestureAction.Type.KEY) {
                    Box(
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(ZtsBgCard)
                            .border(1.dp, if (keyOk) ZtsBorder else ZtsError, RoundedCornerShape(6.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        if (key.isEmpty()) {
                            Text(
                                text = stringResource(R.string.gui_gesture_key_hint),
                                color = ZtsTextSecondary.copy(alpha = 0.55f),
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        BasicTextField(
                            value = key,
                            onValueChange = { key = it },
                            singleLine = true,
                            textStyle = TextStyle(color = ZtsTextPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                            cursorBrush = SolidColor(ZtsGreen),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (!keyOk && key.isNotBlank()) {
                        Text(
                            text = stringResource(R.string.gui_gesture_key_invalid),
                            color = ZtsError,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = keyOk,
                onClick = {
                    onChoose(GuiGestureAction(type, if (type == GuiGestureAction.Type.KEY) key.trim() else ""))
                }
            ) { Text(stringResource(R.string.action_save), color = if (keyOk) ZtsGreen else ZtsTextSecondary) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel), color = ZtsTextSecondary) }
        }
    )
}

@Composable
private fun gestureLabel(g: GuiGesture): String = stringResource(
    when (g) {
        GuiGesture.TAP -> R.string.gui_gesture_tap
        GuiGesture.DOUBLE_TAP -> R.string.gui_gesture_double_tap
        GuiGesture.LONG_PRESS -> R.string.gui_gesture_long_press
        GuiGesture.ANCHOR_DOUBLE_TAP -> R.string.gui_gesture_anchor_double_tap
        GuiGesture.TWO_FINGER_TAP -> R.string.gui_gesture_two_finger_tap
        GuiGesture.THREE_FINGER_TAP -> R.string.gui_gesture_three_finger_tap
        GuiGesture.FOUR_FINGER_TAP -> R.string.gui_gesture_four_finger_tap
        GuiGesture.DOUBLE_TAP_DRAG -> R.string.gui_gesture_double_tap_drag
        GuiGesture.ANCHOR_SWIPE -> R.string.gui_gesture_anchor_swipe
        GuiGesture.TWO_FINGER_MOVE -> R.string.gui_gesture_two_finger_move
        GuiGesture.THREE_FINGER_MOVE -> R.string.gui_gesture_three_finger_move
        GuiGesture.TWO_FINGER_SWIPE_LEFT -> R.string.gui_gesture_two_finger_swipe_left
        GuiGesture.TWO_FINGER_SWIPE_RIGHT -> R.string.gui_gesture_two_finger_swipe_right
        GuiGesture.THREE_FINGER_SWIPE_LEFT -> R.string.gui_gesture_three_finger_swipe_left
        GuiGesture.THREE_FINGER_SWIPE_RIGHT -> R.string.gui_gesture_three_finger_swipe_right
        GuiGesture.DT_HOLD_TAP -> R.string.gui_gesture_dt_hold_tap
        GuiGesture.DT_HOLD_SWIPE -> R.string.gui_gesture_dt_hold_swipe
        GuiGesture.DT_HOLD_PINCH -> R.string.gui_gesture_dt_hold_pinch
    }
)

@Composable
private fun typeLabel(t: GuiGestureAction.Type): String = stringResource(
    when (t) {
        GuiGestureAction.Type.NONE -> R.string.gui_action_none
        GuiGestureAction.Type.LEFT_CLICK -> R.string.gui_action_left_click
        GuiGestureAction.Type.RIGHT_CLICK -> R.string.gui_action_right_click
        GuiGestureAction.Type.MIDDLE_CLICK -> R.string.gui_action_middle_click
        GuiGestureAction.Type.DOUBLE_CLICK -> R.string.gui_action_double_click
        GuiGestureAction.Type.KEY -> R.string.gui_action_key
        GuiGestureAction.Type.LEFT_DRAG -> R.string.gui_action_left_drag
        GuiGestureAction.Type.RIGHT_DRAG -> R.string.gui_action_right_drag
        GuiGestureAction.Type.MIDDLE_DRAG -> R.string.gui_action_middle_drag
        GuiGestureAction.Type.POINTER_MOVE -> R.string.gui_action_pointer_move
        GuiGestureAction.Type.SCROLL -> R.string.gui_action_scroll
        GuiGestureAction.Type.ZOOM_PAN -> R.string.gui_action_zoom_pan
        GuiGestureAction.Type.ZOOM -> R.string.gui_action_zoom
        GuiGestureAction.Type.CTRL_SCROLL -> R.string.gui_action_ctrl_scroll
    }
)

@Composable
private fun actionLabel(a: GuiGestureAction): String =
    if (a.type == GuiGestureAction.Type.KEY) stringResource(R.string.gui_action_key_value, a.key) else typeLabel(a.type)
