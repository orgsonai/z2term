package com.zerotoship.z2term.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.zerotoship.z2term.ui.components.Z2TermDragHandle
import com.zerotoship.z2term.ui.theme.ZtsBgCard
import com.zerotoship.z2term.ui.theme.ZtsBgPrimary
import com.zerotoship.z2term.ui.theme.ZtsBorder
import com.zerotoship.z2term.ui.theme.ZtsError
import com.zerotoship.z2term.ui.theme.ZtsGreen
import com.zerotoship.z2term.ui.theme.ZtsTextPrimary
import com.zerotoship.z2term.ui.theme.ZtsTextSecondary
import kotlinx.coroutines.launch

/**
 * GUI のタッチ操作 (1.1.116・利用者の要望)。⚙設定 › GUI の「GUI のタッチ操作…」から開く。
 *
 * ジェスチャーごとに動きを選ぶ一覧と、長押しの時間・ポインターの速さをまとめる
 * (1.1.114 / 1.1.115 で GUI の欄に並べていたスライダーはここへ移した)。
 * 割り当ては [GuiGestures] の文字列 1 つで保存し、既定と同じものは書かない。
 * ローカル GUI・VNC・RDP・仮想マシンのどの GUI タブにも同じものが効く。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuiGesturesSheet(settings: AppSettings.Snapshot, session: TerminalSession, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val closeSheet: () -> Unit = {
        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
    }
    val gestures = remember(settings.guiGestures) { GuiGestures.decode(settings.guiGestures) }
    var editing by remember { mutableStateOf<GuiGesture?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ZtsBgPrimary,
        contentColor = ZtsTextPrimary,
        scrimColor = Color.Black.copy(alpha = 0.55f),
        contentWindowInsets = { WindowInsets.systemBars },
        dragHandle = { Z2TermDragHandle(onClose = closeSheet) }
    ) {
        BackHandler(onBack = closeSheet)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = stringResource(R.string.gui_gestures_title),
                color = ZtsGreen,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = stringResource(R.string.gui_gestures_note),
                color = ZtsTextSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )

            Section(title = stringResource(R.string.gui_gestures_section_tap)) {
                GestureRows(GuiGesture.entries.filter { it.kind == GuiGesture.Kind.TAP }, gestures) { editing = it }
            }
            Section(title = stringResource(R.string.gui_gestures_section_move)) {
                GestureRows(GuiGesture.entries.filter { it.kind != GuiGesture.Kind.TAP }, gestures) { editing = it }
            }
            ActionButton(label = stringResource(R.string.gui_gestures_reset)) { session.setGuiGestures("") }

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
                }
            }
        }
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
        GuiGesture.DOUBLE_TAP_DRAG -> R.string.gui_gesture_double_tap_drag
        GuiGesture.ANCHOR_SWIPE -> R.string.gui_gesture_anchor_swipe
        GuiGesture.TWO_FINGER_MOVE -> R.string.gui_gesture_two_finger_move
        GuiGesture.THREE_FINGER_MOVE -> R.string.gui_gesture_three_finger_move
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
    }
)

@Composable
private fun actionLabel(a: GuiGestureAction): String =
    if (a.type == GuiGestureAction.Type.KEY) stringResource(R.string.gui_action_key_value, a.key) else typeLabel(a.type)
