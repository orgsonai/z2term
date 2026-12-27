package com.zerotoship.z2term.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zerotoship.z2term.R
import com.zerotoship.z2term.service.UsageLog
import com.zerotoship.z2term.service.UsageRecorder
import com.zerotoship.z2term.ui.components.Z2TermDragHandle
import com.zerotoship.z2term.ui.theme.ZtsBgPrimary
import com.zerotoship.z2term.ui.theme.ZtsBorder
import com.zerotoship.z2term.ui.theme.ZtsGreen
import com.zerotoship.z2term.ui.theme.ZtsTextPrimary
import com.zerotoship.z2term.ui.theme.ZtsTextSecondary
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 電池と CPU の記録 (1.2.200)。設定の「電池と通信」から開く。
 *
 * 新しい順に 1 行ずつ、電池の減りと z2term の CPU 時間を出す。押すと、その時間の内訳とプロセスが開く。
 * 中身は `z2-usage` と同じもの ([UsageRecorder.hours])。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsageSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var forceClose by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target ->
            target != SheetValue.Hidden || forceClose ||
                (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0)
        }
    )
    val closeSheet: () -> Unit = {
        forceClose = true
        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
    }

    var daily by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<Long?>(null) }
    val hours by produceState<List<UsageLog.Hour>?>(null) {
        value = withContext(Dispatchers.IO) { UsageRecorder.hours(context) }
    }
    val rows = remember(hours, daily) {
        val zone = ZoneId.systemDefault()
        hours?.let { if (daily) UsageLog.byDay(it, zone) else UsageLog.byHour(it, zone) }?.asReversed()
    }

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
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.usage_title),
                color = ZtsGreen,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace
            )
            Text(stringResource(R.string.usage_note), color = ZtsTextSecondary, fontSize = 11.sp, lineHeight = 15.sp)
            ChipRow(
                options = listOf("hour", "day"),
                labels = mapOf(
                    "hour" to stringResource(R.string.usage_by_hour),
                    "day" to stringResource(R.string.usage_by_day)
                ),
                selected = if (daily) "day" else "hour",
                onSelect = { daily = it == "day"; opened = null }
            )
            if (rows != null && rows.isEmpty()) {
                Text(stringResource(R.string.usage_empty), color = ZtsTextSecondary, fontSize = 12.sp)
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
            ) {
                items(items = rows.orEmpty(), key = { it.start }) { row ->
                    UsageRow(row, open = opened == row.start) { opened = if (opened == row.start) null else row.start }
                }
            }
        }
    }
}

@Composable
private fun UsageRow(row: UsageLog.Row, open: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val d = row.delta
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(Modifier.padding(vertical = 9.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Mono(row.label, Modifier.weight(1f), ZtsTextPrimary)
                Mono(UsageLog.battery(d), color = ZtsTextPrimary)
            }
            Value(stringResource(R.string.usage_cpu), UsageLog.clock(d.cpuMs))
            if (open) {
                Value(stringResource(R.string.usage_lock), UsageLog.clock(d.lockMs))
                Value(stringResource(R.string.usage_ssh), UsageLog.clock(d.sshMs))
                Value(stringResource(R.string.usage_slept), UsageLog.clock(d.sleptMs))
                Value(stringResource(R.string.usage_screen), UsageLog.clock(d.screenMs))
                Value(stringResource(R.string.usage_packets), UsageLog.count(d.txPackets))
                Value(stringResource(R.string.usage_traffic), "↓${UsageLog.mb(d.rxBytes)} ↑${UsageLog.mb(d.txBytes)}")
                Value(stringResource(R.string.usage_recorded), UsageLog.clock(d.spanMs))
                Text(
                    stringResource(R.string.usage_processes),
                    color = ZtsTextPrimary,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 8.dp)
                )
                UsageLog.top(d.cpu, UsageRecorder.SHOW_PROCESSES).forEach { (name, ms) ->
                    Value(UsageRecorder.processLabel(context, name), UsageLog.clock(ms))
                }
            }
        }
        HorizontalDivider(color = ZtsBorder)
    }
}

@Composable
private fun Value(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(label, color = ZtsTextSecondary, fontSize = 11.sp, modifier = Modifier.weight(1f))
        Mono(value)
    }
}

@Composable
private fun Mono(text: String, modifier: Modifier = Modifier, color: Color = ZtsTextSecondary) {
    Text(text, color = color, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = modifier)
}
