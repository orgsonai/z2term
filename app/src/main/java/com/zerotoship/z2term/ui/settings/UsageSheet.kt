package com.zerotoship.z2term.ui.settings

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.text.format.DateFormat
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalConfiguration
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
import com.zerotoship.z2term.ui.theme.ZtsBgCard
import com.zerotoship.z2term.ui.theme.ZtsBgPrimary
import com.zerotoship.z2term.ui.theme.ZtsBorder
import com.zerotoship.z2term.ui.theme.ZtsGreen
import com.zerotoship.z2term.ui.theme.ZtsTextPrimary
import com.zerotoship.z2term.ui.theme.ZtsTextSecondary
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 電池と CPU の記録 (1.2.200)。設定の「電池と通信」から開く。
 *
 * 新しい順に、電池の減り・z2term の CPU 時間・主に何が使ったかを出す。押すと、何がどれだけ使ったかと、
 * 電池に関わる時間・通信が開く (1.2.211 で作り直した。パケットの数は、見ても使い道が無いので出さない)。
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
            val zone = ZoneId.systemDefault()
            val locale = LocalConfiguration.current.locales[0]
            // 棒の長さは、この一覧でいちばん CPU を使った行を端までとして比べる。
            val most = remember(rows) { rows.orEmpty().maxOfOrNull { it.delta.cpuMs } ?: 0L }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
            ) {
                rows.orEmpty().groupBy { if (daily) null else UsageLog.dayOf(it.start, zone) }.forEach { (day, list) ->
                    if (day != null) item(key = "day $day") {
                        Text(
                            dayLabel(day, locale),
                            color = ZtsGreen,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 14.dp, bottom = 2.dp)
                        )
                    }
                    items(items = list, key = { it.start }) { row ->
                        val at = Instant.ofEpochMilli(row.start).atZone(zone)
                        val label = if (daily) dayLabel(at.toLocalDate(), locale) else HOUR.format(at)
                        UsageRow(row, label, most, open = opened == row.start) {
                            opened = if (opened == row.start) null else row.start
                        }
                    }
                }
            }
        }
    }
}

private val PANEL = RoundedCornerShape(6.dp)
private val HOUR = DateTimeFormatter.ofPattern("H:00", Locale.US)

private fun dayLabel(day: LocalDate, locale: Locale): String =
    DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMdEEE"), locale).format(day)

/** `1 時間 5 分`・`13 分 30 秒`・`8 秒`。`0:13:30` の形は、時刻なのか長さなのか分からない。 */
private fun duration(ms: Long, locale: Locale): String {
    val s = (ms + 500) / 1000
    val m = (s + 30) / 60  // 1 時間を超えたら秒は出さず、分に丸める
    val parts = when {
        s >= 3600 -> listOf(Measure(m / 60, MeasureUnit.HOUR), Measure(m % 60, MeasureUnit.MINUTE).takeIf { m % 60 > 0 })
        s >= 60 -> listOf(Measure(s / 60, MeasureUnit.MINUTE), Measure(s % 60, MeasureUnit.SECOND).takeIf { s % 60 > 0 })
        else -> listOf(Measure(s, MeasureUnit.SECOND))
    }.filterNotNull()
    return MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.SHORT).formatMeasures(*parts.toTypedArray())
}

/** 閉じているときは、電池・CPU・主に何が使ったかだけ。押すと内訳が開く。 */
@Composable
private fun UsageRow(row: UsageLog.Row, label: String, most: Long, open: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val d = row.delta
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${if (open) "▾" else "▸"} $label", color = if (open) ZtsGreen else ZtsTextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(stringResource(R.string.usage_battery, UsageLog.batteryPercent(d)), color = ZtsTextPrimary, fontSize = 13.sp)
                Text("CPU ${duration(d.cpuMs, locale)}", color = ZtsTextPrimary, fontSize = 13.sp)
            }
            Bar(d.cpuMs, most)
            if (!open) {
                val names = UsageLog.uses(d.cpu, 3).filter { it.name != UsageLog.OTHER }
                    .joinToString(" · ") { UsageRecorder.processLabel(context, it.name) }
                if (names.isNotEmpty()) Note(stringResource(R.string.usage_mainly, names))
            } else {
                // 中身は枠の中に入れて一段下げる。行と同じ左端・同じ棒で並べると、どこまでがこの行の中身か分からない。
                Column(
                    modifier = Modifier
                        .padding(start = 12.dp, top = 6.dp, bottom = 4.dp)
                        .fillMaxWidth()
                        .background(ZtsBgCard, PANEL)
                        .border(1.dp, ZtsBorder, PANEL)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Heading(stringResource(R.string.usage_processes))
                    Note(stringResource(R.string.usage_processes_note))
                    val uses = UsageLog.uses(d.cpu, UsageRecorder.SHOW_PROCESSES)
                    val top = uses.maxOfOrNull { it.ms } ?: 0L
                    uses.forEach { use ->
                        Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Value(
                                UsageRecorder.processLabel(context, use.name),
                                "${duration(use.ms, locale)}  ${UsageLog.percent(use.ms, d.cpuMs)}",
                                ZtsTextPrimary,
                            )
                            Bar(use.ms, top, inner = true)
                            if (use.name == UsageLog.APP) Note(stringResource(R.string.usage_app_note))
                            if (use.startedMs > 0) Value(stringResource(R.string.usage_started), duration(use.startedMs, locale))
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 6.dp), color = ZtsBorder)
                    Value(stringResource(R.string.usage_drain), UsageLog.battery(d))
                    Value(stringResource(R.string.usage_screen), duration(d.screenMs, locale))
                    Value(stringResource(R.string.usage_lock), duration(d.lockMs, locale))
                    Value(stringResource(R.string.usage_slept), duration(d.sleptMs, locale))
                    if (d.sshMs > 0) Value(stringResource(R.string.usage_ssh), duration(d.sshMs, locale))
                    Value(stringResource(R.string.usage_traffic), "↓${UsageLog.mb(d.rxBytes)} ↑${UsageLog.mb(d.txBytes)}")
                    Value(stringResource(R.string.usage_recorded), duration(d.spanMs, locale))
                }
            }
        }
        HorizontalDivider(color = ZtsBorder)
    }
}

/** [value] の [most] に対する長さの棒。[inner] は開いた中身の棒 (行の棒より細く淡い)。 */
@Composable
private fun Bar(value: Long, most: Long, inner: Boolean = false) {
    val height = if (inner) 2.dp else 4.dp
    Box(Modifier.fillMaxWidth().height(height).background(if (inner) ZtsBorder else ZtsBgCard)) {
        val part = if (most > 0) (value.toFloat() / most).coerceIn(0f, 1f) else 0f
        if (part > 0f) Box(Modifier.fillMaxWidth(part).height(height).background(if (inner) ZtsGreen.copy(alpha = 0.6f) else ZtsGreen))
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, color = ZtsTextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Note(text: String, modifier: Modifier = Modifier) {
    Text(text, color = ZtsTextSecondary, fontSize = 11.sp, lineHeight = 15.sp, modifier = modifier)
}

@Composable
private fun Value(label: String, value: String, color: Color = ZtsTextSecondary) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, color = color, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(value, color = color, fontSize = 12.sp)
    }
}
