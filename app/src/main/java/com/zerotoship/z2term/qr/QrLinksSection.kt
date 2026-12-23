package com.zerotoship.z2term.qr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zerotoship.z2term.R
import com.zerotoship.z2term.edge.AppPickerActivity
import com.zerotoship.z2term.ui.settings.Field
import com.zerotoship.z2term.ui.settings.PillButton
import com.zerotoship.z2term.ui.theme.ZtsBgCard
import com.zerotoship.z2term.ui.theme.ZtsBorder
import com.zerotoship.z2term.ui.theme.ZtsTextPrimary
import com.zerotoship.z2term.ui.theme.ZtsTextSecondary
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * リンクの紐づけ (1.2.152)。種類ごとに「対応するアプリで開く」か「コマンドに渡す」を利用者が決める。
 * 行は履歴の行と同じ形。[suggestion] は今の中身の種類 (まだ紐づけていないときだけ) で、種類の欄に入れておく。
 * 親の Column に直接並べる (間隔は親の spacedBy に任せる)。
 */
@Composable
internal fun QrLinksSection(
    links: Map<String, String?>,
    suggestion: String,
    enabled: Boolean,
    onChange: (Map<String, String?>) -> Unit,
) {
    var scheme by remember(suggestion) { mutableStateOf(suggestion) }
    var command by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    /** The app's name for a command made by the "choose app" button (shown instead of the command). */
    fun appLabel(command: String?): String? = QrLinks.appOf(command)?.let { pkg ->
        runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString() }
            .getOrDefault(pkg)
    }
    Text(stringResource(R.string.qr_links_title), color = ZtsTextSecondary, fontSize = 11.sp,
        fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 6.dp))
    ToolNote(stringResource(R.string.qr_links_note))
    links.forEach { (name, run) ->
        key(name) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ZtsBgCard)
                    .border(1.dp, ZtsBorder, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(name, color = ZtsTextPrimary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                    Text(appLabel(run)?.let { stringResource(R.string.qr_links_opens_in, it) } ?: run ?: stringResource(R.string.qr_links_open_app),
                        color = ZtsTextSecondary, fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                PillButton(label = stringResource(R.string.qr_links_remove), danger = true, enabled = enabled) {
                    onChange(links - name)
                }
            }
        }
    }
    Field(label = stringResource(R.string.qr_links_scheme), value = scheme, placeholder = "otpauth",
        onChange = { if (it.length <= 32) { scheme = it; invalid = false } })
    Field(label = stringResource(R.string.qr_links_command), value = command, placeholder = "~/bin/qr.sh",
        onChange = { if (it.length <= QrLinks.COMMAND_LIMIT && '\n' !in it) command = it })
    // アプリを選ぶ (1.2.157): 選んだアプリで開くコマンドを入れる。パッケージ名やコマンドを書かずに済む。
    appLabel(command)?.let { ToolNote(stringResource(R.string.qr_links_opens_in, it)) }
    PillButton(label = stringResource(R.string.qr_links_pick_app), fill = true, enabled = enabled) {
        scope.launch {
            val pkg = withContext(Dispatchers.IO) { runCatching { AppPickerActivity.pick(context.applicationContext) }.getOrNull() }
                ?: return@launch
            command = QrLinks.appCommand(pkg)
        }
    }
    if (invalid) ToolError(stringResource(R.string.qr_links_invalid))
    PillButton(label = stringResource(R.string.qr_links_add), fill = true,
        enabled = enabled && scheme.isNotBlank() && (scheme.trim().lowercase(Locale.ROOT) in links || links.size < QrLinks.MAX)) {
        val name = scheme.trim().lowercase(Locale.ROOT)
        if (!QrLinks.valid(name)) { invalid = true; return@PillButton }
        onChange(links + (name to command.trim().takeIf { it.isNotEmpty() }))
        scheme = ""; command = ""
    }
}
