package com.zerotoship.z2term.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zerotoship.z2term.ui.theme.ZtsBorder
import com.zerotoship.z2term.ui.theme.ZtsGreen
import com.zerotoship.z2term.ui.theme.ZtsTextPrimary

/** タブの中の切り替え (下線の形)。「自動化ルール / 画面操作 / AI 操作」と「マクロ / ルーチン」が使う。 */
@Composable
fun UnderlineTab(label: String, selected: Boolean, modifier: Modifier = Modifier, onSelect: () -> Unit) {
    Column(
        modifier.width(IntrinsicSize.Max).selectable(selected = selected, role = Role.Tab, onClick = onSelect),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            color = if (selected) ZtsGreen else ZtsTextPrimary, fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, fontFamily = FontFamily.Monospace,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.fillMaxWidth().height(2.dp).background(if (selected) ZtsGreen else ZtsBorder))
    }
}
