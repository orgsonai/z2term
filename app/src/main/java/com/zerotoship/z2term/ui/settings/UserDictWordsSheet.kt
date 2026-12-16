package com.zerotoship.z2term.ui.settings

import android.widget.Toast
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zerotoship.z2term.R
import com.zerotoship.z2term.ui.components.Z2TermDragHandle
import com.zerotoship.z2term.ui.terminal.keyboard.UserDictStore
import com.zerotoship.z2term.ui.theme.ZtsBgCard
import com.zerotoship.z2term.ui.theme.ZtsBgPrimary
import com.zerotoship.z2term.ui.theme.ZtsBgSecondary
import com.zerotoship.z2term.ui.theme.ZtsBorder
import com.zerotoship.z2term.ui.theme.ZtsError
import com.zerotoship.z2term.ui.theme.ZtsGreen
import com.zerotoship.z2term.ui.theme.ZtsTextPrimary
import com.zerotoship.z2term.ui.theme.ZtsTextSecondary
import kotlinx.coroutines.launch

/** 一覧に並べる最大の語数。取り込んだ大きな辞書 (数十万語) をそのまま並べない。 */
private const val MAX_SHOWN = 500

/**
 * ユーザー辞書 1 つぶんの語の一覧 (1.2.63)。設定のユーザー辞書の各行の「単語」から開く。
 *
 *  - ファイルの順に「よみ → 単語」を並べ、上の欄で読みか単語を含むものに絞る。
 *  - 行を押すと、よみと単語を直す画面が出る。「保存」でその語だけを書き換え、「削除」でその語だけを消す。
 *    ほかの語・ほかの辞書は変わらない ([UserDictStore.editWord])。
 *
 * 1.2.62 までは、登録した語を直すには辞書ごと消すしかなかった。作りは [CustomKaomojiSheet] にそろえた。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserDictWordsSheet(dictionaryName: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var forceClose by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target ->
            if (target == SheetValue.Hidden)
                forceClose || (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0)
            else true
        }
    )
    val closeSheet: () -> Unit = {
        forceClose = true
        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
    }

    // 直すたびに読み直す (書き換えたファイルを正とする)。
    var generation by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf<List<UserDictStore.Entry>?>(null) }
    var missing by remember { mutableStateOf(false) }
    LaunchedEffect(dictionaryName, generation) {
        val read = UserDictStore.entries(context, dictionaryName)
        missing = read == null
        entries = read.orEmpty()
    }
    var query by remember { mutableStateOf("") }
    val filtered = remember(entries, query) {
        val q = query.trim()
        val all = entries.orEmpty()
        if (q.isEmpty()) all else all.filter { it.reading.contains(q) || it.word.contains(q, ignoreCase = true) }
    }
    var editing by remember { mutableStateOf<UserDictStore.Entry?>(null) }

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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = dictionaryName,
                    color = ZtsGreen,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Text(
                    text = stringResource(R.string.user_dict_words_count, filtered.size),
                    color = ZtsTextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                Box(Modifier.weight(1f))
                WordsPillButton(label = stringResource(R.string.action_cancel)) { closeSheet() }
            }
            Text(
                text = stringResource(R.string.user_dict_words_desc),
                color = ZtsTextSecondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )

            if (!entries.isNullOrEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(ZtsBgCard)
                        .border(1.dp, ZtsBorder, RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = stringResource(R.string.user_dict_words_search_hint),
                            color = ZtsTextSecondary.copy(alpha = 0.55f),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = ZtsTextPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                        cursorBrush = SolidColor(ZtsGreen),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            when {
                entries == null -> Unit
                missing -> EmptyNote(stringResource(R.string.settings_user_dict_dictionary_missing))
                entries!!.isEmpty() -> EmptyNote(stringResource(R.string.user_dict_words_empty))
                filtered.isEmpty() -> EmptyNote(stringResource(R.string.ime_history_search_empty))
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 480.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        itemsIndexed(filtered.take(MAX_SHOWN)) { _, entry ->
                            WordRow(entry) { editing = entry }
                        }
                    }
                    if (filtered.size > MAX_SHOWN) {
                        Text(
                            text = stringResource(R.string.user_dict_words_more, filtered.size - MAX_SHOWN),
                            color = ZtsTextSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }

    editing?.let { entry ->
        WordEditDialog(
            entry = entry,
            onDismiss = { editing = null },
            onSubmit = { changed ->
                scope.launch {
                    val result = UserDictStore.editWord(context, dictionaryName, entry, changed)
                    val msg = when (result) {
                        UserDictStore.EditResult.Success -> {
                            editing = null
                            generation++
                            context.getString(if (changed == null) R.string.user_dict_word_deleted else R.string.user_dict_word_saved)
                        }
                        UserDictStore.EditResult.NotFound -> {
                            editing = null
                            generation++
                            context.getString(R.string.user_dict_word_not_found)
                        }
                        UserDictStore.EditResult.InvalidReading -> context.getString(R.string.settings_user_dict_invalid_reading)
                        UserDictStore.EditResult.InvalidWord -> context.getString(R.string.settings_user_dict_invalid_word)
                        UserDictStore.EditResult.DictionaryMissing -> context.getString(R.string.settings_user_dict_dictionary_missing)
                        UserDictStore.EditResult.TooLarge -> context.getString(R.string.settings_user_dict_too_large)
                        is UserDictStore.EditResult.Failed -> context.getString(R.string.user_dict_word_failed, result.message)
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            },
        )
    }
}

@Composable
private fun EmptyNote(text: String) {
    Text(
        text = text,
        color = ZtsTextSecondary,
        fontSize = 12.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier.padding(vertical = 24.dp)
    )
}

@Composable
private fun WordRow(entry: UserDictStore.Entry, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(ZtsBgCard)
            .border(1.dp, ZtsBorder, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = entry.reading,
            color = ZtsTextSecondary,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = entry.word,
            color = ZtsTextPrimary,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/** 1 語を直す。[onSubmit] に直した語 (消すときは null) を渡す。閉じるのは呼んだ側が結果を見てから。 */
@Composable
private fun WordEditDialog(
    entry: UserDictStore.Entry,
    onDismiss: () -> Unit,
    onSubmit: (UserDictStore.Entry?) -> Unit,
) {
    var reading by remember(entry) { mutableStateOf(entry.reading) }
    var word by remember(entry) { mutableStateOf(entry.word) }
    var confirmDelete by remember(entry) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(if (confirmDelete) R.string.user_dict_word_delete_confirm else R.string.user_dict_word_edit_title),
                color = ZtsGreen,
                fontFamily = FontFamily.Monospace
            )
        },
        text = {
            if (confirmDelete) {
                Text(
                    text = "${entry.reading} → ${entry.word}",
                    color = ZtsTextPrimary,
                    fontFamily = FontFamily.Monospace
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    WordField(stringResource(R.string.settings_user_dict_reading), reading) { reading = it }
                    WordField(stringResource(R.string.settings_user_dict_word), word) { word = it }
                    WordsPillButton(label = stringResource(R.string.ssh_action_delete), danger = true) { confirmDelete = true }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (confirmDelete) onSubmit(null) else onSubmit(UserDictStore.Entry(reading, word))
            }) {
                Text(
                    text = stringResource(if (confirmDelete) R.string.ssh_action_delete else R.string.action_save),
                    color = if (confirmDelete) ZtsError else ZtsGreen,
                    fontFamily = FontFamily.Monospace
                )
            }
        },
        dismissButton = {
            TextButton(onClick = { if (confirmDelete) confirmDelete = false else onDismiss() }) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    color = ZtsTextSecondary,
                    fontFamily = FontFamily.Monospace
                )
            }
        },
        containerColor = ZtsBgSecondary
    )
}

@Composable
private fun WordField(title: String, value: String, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = title, color = ZtsTextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = ZtsTextPrimary, fontSize = 13.sp, fontFamily = FontFamily.Monospace),
            cursorBrush = SolidColor(ZtsGreen),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(ZtsBgCard)
                .border(1.dp, ZtsBorder, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp)
        )
    }
}

/** 小さな丸ボタン ([CustomKaomojiSheet] のものと同じ見た目)。 */
@Composable
private fun WordsPillButton(label: String, danger: Boolean = false, onClick: () -> Unit) {
    val border = if (danger) ZtsError else ZtsBorder
    val fg = if (danger) ZtsError else ZtsTextPrimary
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(ZtsBgCard)
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace
        )
    }
}
