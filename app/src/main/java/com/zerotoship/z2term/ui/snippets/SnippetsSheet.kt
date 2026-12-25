package com.zerotoship.z2term.ui.snippets

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import com.zerotoship.z2term.automation.ActionMacrosBody
import com.zerotoship.z2term.automation.ActionMacrosState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zerotoship.z2term.ui.components.LabelFirstRow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.zerotoship.z2term.R
import com.zerotoship.z2term.channel.SshProfile
import com.zerotoship.z2term.channel.RemoteService
import com.zerotoship.z2term.core.TerminalSession
import com.zerotoship.z2term.snippets.Snippet
import com.zerotoship.z2term.snippets.SnippetGroup
import com.zerotoship.z2term.snippets.SnippetTemplate
import com.zerotoship.z2term.snippets.SnippetStore
import com.zerotoship.z2term.ui.components.ArrangeDeleteButton
import com.zerotoship.z2term.ui.components.ArrangeUndoBar
import com.zerotoship.z2term.ui.components.LocalArrangeGuard
import com.zerotoship.z2term.ui.components.ReportArranging
import com.zerotoship.z2term.ui.components.PendingRemovals
import com.zerotoship.z2term.ui.components.REORDER_SETTLE_MS
import com.zerotoship.z2term.ui.components.ReorderState
import com.zerotoship.z2term.ui.components.launchDetached
import com.zerotoship.z2term.ui.components.rememberReorderState
import com.zerotoship.z2term.ui.components.ReorderHandle
import com.zerotoship.z2term.ui.components.reorderItem
import com.zerotoship.z2term.ui.components.Z2TermDragHandle
import com.zerotoship.z2term.ui.components.StickyFooter
import com.zerotoship.z2term.ui.components.StickyFooterSlot
import com.zerotoship.z2term.ui.components.ProvideStickyFooter
import com.zerotoship.z2term.ui.components.rememberStickyFooterHost
import com.zerotoship.z2term.ui.settings.ServersBody
import com.zerotoship.z2term.ui.settings.UiBridgeBody
import com.zerotoship.z2term.ui.settings.WhenRulesBody
import com.zerotoship.z2term.ui.ssh.SshProfilesBody
import com.zerotoship.z2term.ui.theme.ZtsBgCard
import com.zerotoship.z2term.ui.theme.ZtsBgPrimary
import com.zerotoship.z2term.ui.theme.ZtsBgSecondary
import com.zerotoship.z2term.ui.theme.ZtsBorder
import com.zerotoship.z2term.ui.theme.ZtsError
import com.zerotoship.z2term.ui.theme.ZtsGreen
import com.zerotoship.z2term.ui.theme.ZtsTextPrimary
import com.zerotoship.z2term.ui.theme.ZtsTextSecondary
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** ツールシートのタブ。スニペット / SSH・SFTP / 常駐サーバーを 1 枚にまとめる。 */
private enum class ToolsTab { SNIPPETS, HISTORY, SSH, SERVERS, WHEN }
private enum class AutomationTab { ACTIONS, RULES, AI }

/**
 * ツールシート (ツールバーの 📜 から開く)。
 *
 * 上部のタブで「スニペット」「SSH / SFTP」「サーバー」を切替える。
 *  - スニペット: よく使うコマンドを挿入 ([onRun])。並べ替え / 編集 / 削除可。
 *  - 履歴 (B2): 端末で実行した過去コマンドを絞り込んでタップで挿入。読み取り専用で、
 *    シェルの履歴ファイル (`~/.bash_history` / `~/.zsh_history`) をそのまま見る。
 *  - 接続先: SSH / SFTP と、その SSH に追加した FTP / SMB / WebDAV / VNC を開く。
 *  - サーバー: 常駐サーバーの起動/停止・ON/OFF・編集 ([ServersBody])。
 *  - 自動化: 自動化ルール・画面操作の管理画面・AI 操作 (z2-ui の許可) を切り替える。
 *
 * [showSshTab] は呼び出し元が接続先機能を提供できない特殊画面だけ false にできる。
 * サーバータブは [serverSession] が渡されたときだけ出す。
 *
 * 永続化はそれぞれ [SnippetStore] / SshProfileStore / AppSettings (DataStore)。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnippetsSheet(
    onDismiss: () -> Unit,
    onRun: (String) -> Unit,
    onConnect: (SshProfile) -> Unit = {},
    onSftp: (SshProfile) -> Unit = {},
    onService: (SshProfile, RemoteService) -> Unit = { _, _ -> },
    showSshTab: Boolean = true,
    serverSession: TerminalSession? = null
) {
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val actionMacros = rememberSaveable(saver = ActionMacrosState.saver) { ActionMacrosState() }
    var forceClose by remember { mutableStateOf(false) }
    // 一覧の「編集」を終える処理 (編集中だけ null 以外。1.2.10)。編集の間は下スワイプ・外側のタップで
    // 閉じず、戻るは「完了」と同じにする (行を動かす指でシートごと閉じてしまうため。利用者の要望)。
    // 取っ手のタップ (はっきり閉じる操作) では閉じる。外したものはそのとき消える (今までどおり)。
    var finishArranging by remember { mutableStateOf<(() -> Unit)?>(null) }
    // ⚠ 同じ関数を渡し続ける (毎回作ると、知らせる → 描き直し → 知らせ直し、が止まらない)。
    val arrangeGuard = remember<((() -> Unit)?) -> Unit> { { f -> finishArranging = f } }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        // 最上部だけスワイプ閉じを許可。マクロ編集中は閉じるボタン・戻るから未保存確認を通す。
        confirmValueChange = { target ->
            if (target != SheetValue.Hidden || forceClose) true
            else if (finishArranging != null) false
            else scrollState.value == 0 && actionMacros.editor?.let { it.editing || it.arranging } != true
        }
    )
    val closeSheet: () -> Unit = {
        forceClose = true
        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
    }
    val requestClose: () -> Unit = { actionMacros.requestLeave(closeSheet) }
    var tab by rememberSaveable { mutableStateOf(ToolsTab.SNIPPETS) }
    var automationTab by rememberSaveable { mutableStateOf(AutomationTab.RULES) }
    ModalBottomSheet(
        onDismissRequest = { if (finishArranging == null && actionMacros.editor?.arranging != true) requestClose() },
        sheetState = sheetState,
        containerColor = ZtsBgPrimary,
        contentColor = ZtsTextPrimary,
        scrimColor = Color.Black.copy(alpha = 0.55f),
        contentWindowInsets = { WindowInsets.systemBars },
        // 取っ手だけ (タップで閉じる)。QR ツールは ⚙設定と z2-qr から開く (0.8.602)。
        dragHandle = { Z2TermDragHandle(onClose = requestClose) }
    ) {
        BackHandler {
            val editor = actionMacros.editor
            val finish = finishArranging
            when {
                finish != null -> finish()
                editor?.editing == true -> editor.leave()
                editor?.arranging == true -> editor.finishArranging()
                else -> requestClose()
            }
        }
        androidx.compose.runtime.CompositionLocalProvider(LocalArrangeGuard provides arrangeGuard) {
        Column(Modifier.fillMaxWidth().weight(1f)) {
            ToolsTabBar(
                selected = tab, showSsh = showSshTab, showServers = serverSession != null,
                onSelect = { selected ->
                    if (selected != tab) actionMacros.requestLeave {
                        tab = selected; scope.launch { scrollState.scrollTo(0) }
                    }
                }
            )
            if (tab == ToolsTab.WHEN) {
                // 名前の幅を先に取り、余りを分ける (1.2.136)。等分だと「自動化ルール」が語の途中で折れていた。
                LabelFirstRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), gap = 8.dp) {
                    listOf(AutomationTab.RULES, AutomationTab.ACTIONS, AutomationTab.AI).forEach { option ->
                        AutomationTabChip(
                            label = stringResource(when (option) {
                                AutomationTab.ACTIONS -> R.string.tools_automation_actions
                                AutomationTab.RULES -> R.string.tools_automation_rules
                                AutomationTab.AI -> R.string.tools_automation_ai
                            }),
                            selected = automationTab == option,
                            onSelect = {
                                if (option != automationTab) actionMacros.requestLeave {
                                    automationTab = option; scope.launch { scrollState.scrollTo(0) }
                                }
                            }
                        )
                    }
                }
            }
            if (tab == ToolsTab.WHEN && automationTab == AutomationTab.ACTIONS) {
                ActionMacrosBody(actionMacros, scrollState, Modifier.weight(1f).fillMaxWidth(), onClose = requestClose)
            } else {
                // 接続先・サーバー・自動化ルールの編集中は「やめる / 保存」を下端に固定する (1.0.79)。
                val footer = rememberStickyFooterHost()
                ProvideStickyFooter(footer) {
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(scrollState)
                            .padding(horizontal = 16.dp).padding(top = 10.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        when (tab) {
                            ToolsTab.SNIPPETS -> SnippetsBody(onRun = onRun, onDismiss = onDismiss)
                            ToolsTab.HISTORY -> HistoryBody(onRun = { cmd -> onRun(cmd); onDismiss() })
                            ToolsTab.SSH -> SshProfilesBody(
                                onConnect = { p -> onConnect(p); onDismiss() },
                                onSftp = { p -> onSftp(p); onDismiss() },
                                onService = { p, service -> onService(p, service); onDismiss() }
                            )
                            ToolsTab.SERVERS -> serverSession?.let { ServersBody(session = it) }
                            ToolsTab.WHEN -> if (automationTab == AutomationTab.AI) UiBridgeBody() else WhenRulesBody()
                        }
                    }
                    StickyFooterSlot(footer)
                }
            }
        }
        }
    }
}

/** スニペット / 履歴 / SSH・SFTP / サーバー / 自動化 を切替えるセグメントタブ。出せないタブは省く。 */
@Composable
private fun ToolsTabBar(
    selected: ToolsTab,
    showSsh: Boolean,
    showServers: Boolean,
    onSelect: (ToolsTab) -> Unit
) {
    // 名前の幅を先に取り、余りを分ける (1.2.136)。等分だと長い名前だけが「…」で切れていた。
    LabelFirstRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        gap = 8.dp
    ) {
        TabChip(
            label = stringResource(R.string.tools_tab_snippets),
            selected = selected == ToolsTab.SNIPPETS,
            onSelect = { onSelect(ToolsTab.SNIPPETS) }
        )
        TabChip(
            label = stringResource(R.string.tools_tab_history),
            selected = selected == ToolsTab.HISTORY,
            onSelect = { onSelect(ToolsTab.HISTORY) }
        )
        if (showSsh) {
            TabChip(
                label = stringResource(R.string.tools_tab_ssh),
                selected = selected == ToolsTab.SSH,
                onSelect = { onSelect(ToolsTab.SSH) }
            )
        }
        if (showServers) {
            TabChip(
                label = stringResource(R.string.tools_tab_servers),
                selected = selected == ToolsTab.SERVERS,
                onSelect = { onSelect(ToolsTab.SERVERS) }
            )
        }
        // 自動化 (z2-when) はセッションに依存しないので、GUI タブからでも常に出す。
        TabChip(
            label = stringResource(R.string.tools_tab_when),
            selected = selected == ToolsTab.WHEN,
            onSelect = { onSelect(ToolsTab.WHEN) }
        )
    }
}

@Composable
private fun TabChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onSelect: () -> Unit) {
    val bg = if (selected) ZtsGreen.copy(alpha = 0.18f) else ZtsBgCard
    val border = if (selected) ZtsGreen else ZtsBorder
    val fg = if (selected) ZtsGreen else ZtsTextPrimary
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .selectable(selected = selected, role = Role.Tab, onClick = onSelect)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AutomationTabChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onSelect: () -> Unit) {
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

/**
 * スニペット一覧本体 (タブのコンテンツ)。スクロールは呼び出し側 ([SnippetsSheet]) が持つ。
 *
 * - リスト表示: 各行をタップすると [onRun] で command 文字列をターミナルへ挿入する
 *   (Enter は付けない、ユーザーが必要なら手動で確定)。
 * - 「編集」: 編集モードに切替えて name / command を編集、削除も可能。
 * - 「+ 新規」: 空エントリで編集モードに入る。
 */
@Composable
private fun SnippetsBody(
    onRun: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { SnippetStore(context.applicationContext) }
    val snippetsFlow = remember(store) {
        store.snippets.stateIn(scope, SharingStarted.Eagerly, emptyList())
    }
    val snippets by snippetsFlow.collectAsState()
    var editing by remember { mutableStateOf<Snippet?>(null) }
    var inputId by rememberSaveable { mutableStateOf<String?>(null) }
    snippets.firstOrNull { it.id == inputId }?.let { snippet ->
        SnippetInputDialog(snippet, onInsert = {
            inputId = null; onRun(it); onDismiss()
        }, onCancel = { inputId = null })
    }
    // グループ (0.8.387)。"" = 「すべて」= 絞らない。
    val groupsFlow = remember(store) {
        store.groups.stateIn(scope, SharingStarted.Eagerly, emptyList())
    }
    val groups by groupsFlow.collectAsState()
    var selectedGroup by remember { mutableStateOf("") }
    var groupEditing by remember { mutableStateOf<SnippetGroup?>(null) }
    // 最後に開いていたグループから始める。読み終わるまでは保存しない
    // (初期値の「すべて」で記憶を上書きしないため)。
    var selectionLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(store) {
        val saved = store.selectedGroup.first()
        if (saved.isNotEmpty() && store.groups.first().any { it.id == saved }) selectedGroup = saved
        selectionLoaded = true
    }
    LaunchedEffect(selectedGroup, selectionLoaded) {
        if (selectionLoaded) store.setSelectedGroup(selectedGroup)
    }
    // 開いていたグループが消えたら「すべて」へ戻す (**空の棚を開いたまま固まらせない**)。
    LaunchedEffect(groups) {
        if (selectedGroup.isNotEmpty() && groups.none { it.id == selectedGroup }) selectedGroup = ""
    }
    // いま出す行。「すべて」なら全部、グループを開いていればその中だけ。
    val visible = remember(snippets, selectedGroup) {
        if (selectedGroup.isEmpty()) snippets else snippets.filter { it.groupId == selectedGroup }
    }

    // 初回だけサンプル (ls -la --color=auto) を投入。
    LaunchedEffect(Unit) { store.ensureSeeded() }

    // ドラッグ並べ替え: 表示順はローカル [order] を真実とし、ドラッグ中は flow 更新で上書きしない。
    // ⚠ 考え方は共通部品の ReorderState と同じ (自動化タブ・常駐サーバータブが使っている方)。
    // こちらは行が固定高なので独自のままだが、直すときは両方を見ること。
    var draggingId by remember { mutableStateOf<String?>(null) }
    // 「編集」中か。行を掴んで並べ替え・✕ で外せるのはこの間だけ (常に掴めると、スクロールの指で
    // 順番が変わる)。1.1.118 で見出しを「並び替え」から「編集」へ。掴むのは ✕ の左隣の ≡ だけ (1.1.118 で行全体にしたら
    // 「編集」中にスクロールできなくなったので 1.1.123 で戻した。左端は掴みにくかったので 1.1.124 で ✕ の左隣へ)。
    var arranging by remember { mutableStateOf(false) }
    // 「編集」中に ✕ で外したもの。「完了」か画面を離れたときに本当に消す (それまでは「元に戻す」)。
    // ふだんは ✕ を出さない (1.1.118・利用者の要望)。
    val removals = remember { PendingRemovals() }
    fun deleteRemoved(ids: List<String>) {
        if (ids.isNotEmpty()) launchDetached { ids.forEach { store.delete(it) } }
    }
    DisposableEffect(Unit) { onDispose { deleteRemoved(removals.take()) } }
    // グループの並べ替え (1.1.118・利用者の要望)。「編集」中だけ、グループの札を左右に動かせる。
    val groupScroll = rememberScrollState()
    val groupReorder = rememberReorderState(spacing = 6.dp, vertical = false, scrollState = groupScroll) { ids ->
        scope.launch { store.reorderGroups(ids) }
    }
    LaunchedEffect(arranging) { groupReorder.arranging = arranging }
    // 「編集」中はシートを閉じない。戻るは「完了」と同じ (1.2.10)。
    ReportArranging(arranging) { deleteRemoved(removals.take()); arranging = false }
    var dragDy by remember { mutableStateOf(0f) }
    var order by remember { mutableStateOf<List<Snippet>>(emptyList()) }
    // 指を離したあと、半端に残ったズレを 0 まで滑らせている最中の行 (0.8.272)。
    // ここを即 0 にすると、残りぶんだけ行が 1 フレームで飛び「離した瞬間に入れ替わった」ように見える。
    var settlingId by remember { mutableStateOf<String?>(null) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    // 保存した並び。保存 (DataStore への書き込み → flow で戻ってくる) が反映されるまでは
    // flow 側の古い並びで上書きしない — 取り込むと並びが一度戻ってからまた入れ替わる。
    var pendingIds by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(visible, draggingId) {
        if (draggingId != null) return@LaunchedEffect
        removals.prune(snippets.map { it.id })
        // ✕ で外したもの (まだ消していない・消している最中) は出さない。
        val shown = visible.filterNot { removals.hides(it.id) }
        val p = pendingIds
        if (p != null) {
            val ids = shown.map { it.id }
            when {
                // 顔ぶれが変わった (追加・削除) なら flow 側が正しい。
                ids.size != p.size || ids.toSet() != p.toSet() -> pendingIds = null
                // 並びが追いついた。以後はふつうに取り込む。
                ids == p -> pendingIds = null
                // 同じ顔ぶれで並びだけ違う = まだ保存が反映されていない。自分の並びを保つ。
                else -> return@LaunchedEffect
            }
        }
        order = shown
    }
    // 1 行ぶんのピッチ (行高 + Column の spacedBy 10dp)。これを超えて動かしたら隣と入れ替える。
    val rowPitchPx = with(LocalDensity.current) { (SNIPPET_ROW_HEIGHT + 10.dp).toPx() }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val currentEdit = editing
        val currentGroupEdit = groupEditing
        if (currentEdit == null && currentGroupEdit == null) {
            // 新規は**開いているグループへ入れる**。開いてから「+ 新規」を押した人にとっては
            // それが自然で、未分類へ落ちると毎回移し替える羽目になる。
            ListHeader(
                onNew = { editing = newSnippet(selectedGroup) },
                arranging = arranging,
                onArrange = (order.isNotEmpty() || groups.size >= 2 || arranging).takeIf { it }?.let {
                    {
                        if (arranging) deleteRemoved(removals.take())
                        arranging = !arranging
                    }
                }
            )
            if (arranging) ArrangeUndoBar(removals) {
                val (id, i) = removals.undo() ?: return@ArrangeUndoBar
                val back = snippets.firstOrNull { it.id == id } ?: return@ArrangeUndoBar
                order = order.toMutableList().also { it.add(i.coerceIn(0, it.size), back) }
                pendingIds = pendingIds?.let { order.map { s -> s.id } }
            }
            GroupBar(
                groups = groups,
                selected = selectedGroup,
                reorder = groupReorder,
                scrollState = groupScroll,
                onSelect = { selectedGroup = it },
                onEditGroup = { groupEditing = it },
                onAddGroup = { groupEditing = newGroup() }
            )
            if (order.isEmpty()) {
                EmptyState(inGroup = selectedGroup.isNotEmpty())
            } else {
                // key(s.id) でノード identity を固定 → 並べ替え中も掴んだ行に
                // ポインタ(ドラッグ)が追従する (Column でも item が移動できる)。
                order.forEach { s ->
                    key(s.id) {
                        // 着地し終わるまでは掴んでいるときと同じ扱い (前面・指追従) にする。
                        val dragging = s.id == draggingId || s.id == settlingId
                        SnippetRow(
                            snippet = s,
                            // 「すべて」では行ごとに棚の名前を出す (1.0.26)。グループを開いて
                            // いるときは全部同じ棚なので出さない。未分類は何も出さない。
                            groupName = if (selectedGroup.isEmpty()) {
                                groups.firstOrNull { it.id == s.groupId }?.name?.ifBlank { null }
                            } else null,
                            // グループごとの色 (1.2.79・利用者の要望)。「すべて」ではグループ名を、グループのタブでは
                            // コマンドの名前 (ラベル) をその色で出す (1.2.81。1.2.79・1.2.80 はコマンドに付けていた)。
                            // 未分類は色を付けない。
                            groupColor = groupColor(groups, s.groupId),
                            colorLabel = selectedGroup.isNotEmpty(),
                            dragging = dragging,
                            arranging = arranging,
                            dragOffsetY = if (dragging) dragDy else 0f,
                            onRun = {
                                if (s.inputForm) inputId = s.id
                                else { onRun(s.command); onDismiss() }
                            },
                            onEdit = { editing = s },
                            onDelete = {
                                // 一覧から外すだけ (消すのは「完了」か画面を離れたとき)。
                                val i = order.indexOfFirst { it.id == s.id }
                                if (i >= 0 && draggingId != s.id) {
                                    removals.add(s.id, i)
                                    order = order.filterNot { it.id == s.id }
                                    pendingIds = pendingIds?.let { it - s.id }
                                }
                            },
                            onDragStart = {
                                // 前の行がまだ着地中なら止めて、そこから掴み直す。
                                settleJob?.cancel()
                                settleJob = null
                                settlingId = null
                                draggingId = s.id
                                dragDy = 0f
                            },
                            onDrag = { dy ->
                                dragDy += dy
                                val cur = order.indexOfFirst { it.id == draggingId }
                                if (cur >= 0) {
                                    if (dragDy > rowPitchPx && cur < order.lastIndex) {
                                        order = order.toMutableList()
                                            .also { it.add(cur + 1, it.removeAt(cur)) }
                                        dragDy -= rowPitchPx
                                    } else if (dragDy < -rowPitchPx && cur > 0) {
                                        order = order.toMutableList()
                                            .also { it.add(cur - 1, it.removeAt(cur)) }
                                        dragDy += rowPitchPx
                                    }
                                }
                            },
                            onDragEnd = {
                                val finalOrder = order
                                val id = draggingId
                                draggingId = null
                                // 保存は待たずに投げる (離してすぐ閉じても並びが残るように)。
                                pendingIds = finalOrder.map { it.id }
                                // ⚠ 絞り込み中は replaceAll に渡さない (出ていないグループが
                                // まるごと消える)。見えている行の位置だけ入れ替える。
                                scope.launch { store.replaceVisible(finalOrder) }
                                if (id != null && dragDy != 0f) {
                                    // 半端に残ったズレを 0 まで滑らせる (即 0 にすると行が飛ぶ)。
                                    settlingId = id
                                    settleJob = scope.launch {
                                        animate(
                                            initialValue = dragDy,
                                            targetValue = 0f,
                                            animationSpec = tween(durationMillis = REORDER_SETTLE_MS)
                                        ) { value, _ -> dragDy = value }
                                        dragDy = 0f
                                        settlingId = null
                                        settleJob = null
                                    }
                                } else {
                                    dragDy = 0f
                                }
                            }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            HintBlock()
        } else if (currentEdit != null) {
            EditForm(
                initial = currentEdit,
                groups = groups,
                onSave = { saved ->
                    scope.launch {
                        store.upsert(saved)
                        // 別のグループへ移したなら、移した先を開いて**行方を見せる**。
                        // 保存した途端に一覧から消えると、消えたのか移ったのか分からない。
                        if (selectedGroup.isNotEmpty() && saved.groupId != selectedGroup) {
                            selectedGroup = saved.groupId
                        }
                        editing = null
                    }
                },
                onCancel = { editing = null }
            )
        } else if (currentGroupEdit != null) {
            GroupEditForm(
                initial = currentGroupEdit,
                isNew = groups.none { it.id == currentGroupEdit.id },
                onSave = { saved ->
                    scope.launch {
                        store.upsertGroup(saved)
                        selectedGroup = saved.id
                        groupEditing = null
                    }
                },
                onDelete = {
                    scope.launch {
                        store.deleteGroup(currentGroupEdit.id)
                        selectedGroup = ""
                        groupEditing = null
                    }
                },
                onCancel = { groupEditing = null }
            )
        }
    }
}

private fun newSnippet(groupId: String = "") = Snippet(
    id = UUID.randomUUID().toString(),
    label = "",
    command = "",
    groupId = groupId
)

private fun newGroup() = SnippetGroup(id = UUID.randomUUID().toString(), name = "")

/** スニペット 1 行の固定高さ。ドラッグ並べ替えのピッチ計算に使うため固定にする。 */

/**
 * 履歴タブ (B2)。端末で実行した過去コマンドを絞り込んでタップで挿入する。
 *
 * **読み取り専用**で、入力・描画の経路には一切触らない。中身はシェルの履歴ファイルそのもの
 * ([ShellHistory] が `~/.bash_history` と `~/.zsh_history` をマージする) なので、
 * このアプリ独自の履歴を別に持つことはしない (二重管理を作らない)。
 *
 * タップで入るのは**入力行まで**。スニペットと同じく実行はしない (B1 と揃えた安全側の作法)。
 */
@Composable
private fun HistoryBody(onRun: (String) -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    // ファイル読み込みなので画面を止めない。タブを開くたびに読み直す (履歴は増え続けるため)。
    val entries by produceState(initialValue = emptyList<ShellHistory.Entry>()) {
        value = withContext(Dispatchers.IO) { ShellHistory.load(context.applicationContext) }
    }
    val shown = remember(entries, query) { ShellHistory.filter(entries, query) }
    val stamp = remember { SimpleDateFormat("MM/dd HH:mm", Locale.US) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = stringResource(R.string.history_desc),
            color = ZtsTextSecondary,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(ZtsBgCard)
                .border(1.dp, ZtsBorder, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 9.dp)
        ) {
            if (query.isEmpty()) {
                Text(
                    text = stringResource(R.string.history_search_hint),
                    color = ZtsTextSecondary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                textStyle = TextStyle(
                    color = ZtsTextPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                ),
                cursorBrush = SolidColor(ZtsGreen),
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (entries.isEmpty()) {
            Text(
                text = stringResource(R.string.history_empty),
                color = ZtsTextSecondary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
        } else if (shown.isEmpty()) {
            Text(
                text = stringResource(R.string.history_no_match),
                color = ZtsTextSecondary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
        }

        // ⚠ ここはシート全体の verticalScroll の中なので LazyColumn を入れ子にできない
        // (同じ向きのスクロールを重ねられない)。300 件を一度に組み立てると開くのが重くなるので、
        // **描くのは先頭 [HISTORY_RENDER_LIMIT] 件まで**にして、残りは絞り込みで辿ってもらう。
        shown.take(HISTORY_RENDER_LIMIT).forEach { e ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(ZtsBgCard)
                    .border(1.dp, ZtsBorder, RoundedCornerShape(8.dp))
                    .clickable { onRun(e.command) }
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = e.command,
                    color = ZtsTextPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                // zsh 側から来たものだけ時刻を持つ (bash は記録しない)。
                if (e.at > 0) {
                    Text(
                        text = stamp.format(Date(e.at * 1000)),
                        color = ZtsTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        if (shown.size > HISTORY_RENDER_LIMIT) {
            Text(
                text = stringResource(R.string.history_more, shown.size - HISTORY_RENDER_LIMIT),
                color = ZtsTextSecondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

/** 履歴タブで一度に描く行数の上限 (残りは絞り込んで辿る)。 */
private const val HISTORY_RENDER_LIMIT = 50

private val SNIPPET_ROW_HEIGHT = 52.dp

@Composable
private fun ListHeader(onNew: () -> Unit, arranging: Boolean = false, onArrange: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.snippets_title),
            color = ZtsGreen,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
        Box(modifier = Modifier.weight(1f))
        if (onArrange != null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (arranging) ZtsGreen.copy(alpha = 0.18f) else ZtsBgCard)
                    .border(1.dp, if (arranging) ZtsGreen else ZtsBorder, RoundedCornerShape(8.dp))
                    .clickable(onClick = onArrange)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = stringResource(if (arranging) R.string.list_reorder_done else R.string.list_edit),
                    color = if (arranging) ZtsGreen else ZtsTextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(ZtsGreen.copy(alpha = 0.18f))
                .border(1.dp, ZtsGreen, RoundedCornerShape(8.dp))
                .clickable(onClick = onNew)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = stringResource(R.string.snippets_new),
                color = ZtsGreen,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

/**
 * 1 件も出ていないときの箱。⚠ **「まだ 1 つも無い」と「このグループが空」を書き分ける** —
 * 同じ文面だと、絞り込んだせいで消えたのか元から無いのかが読めない。
 */
@Composable
private fun EmptyState(inGroup: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(ZtsBgCard)
            .border(1.dp, ZtsBorder, RoundedCornerShape(8.dp))
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = stringResource(
                if (inGroup) R.string.snippets_group_empty else R.string.snippets_empty
            ),
            color = ZtsTextSecondary,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun HintBlock() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(ZtsBgSecondary)
            .border(1.dp, ZtsBorder, RoundedCornerShape(6.dp))
            .padding(10.dp)
    ) {
        Text(
            text = stringResource(R.string.snippets_hint) + "\n" +
                stringResource(R.string.snippets_group_hint),
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

/**
 * グループの帯 (0.8.387)。`[すべて] [日常] [git] [+ グループ]` を横に並べる。
 *
 * **なぜページではなく棚か**: 増えた順に区切るページだと、**どこに何があるかが増減のたびに
 * 変わる**。自分で名前を付けた棚なら、中身が増えても場所は動かない
 * (利用者: 「日常系のスニペットとかgit管理系とか」)。
 *
 * ⚠ **開いているグループのチップにだけ ✎ を出す**。名前の変更と削除の入口はここしかないので、
 * 長押しのような隠し操作にはしない (見えないものは無いのと同じ)。
 */
@Composable
private fun GroupBar(
    groups: List<SnippetGroup>,
    selected: String,
    /** グループの並べ替え。「編集」中 ([ReorderState.arranging]) だけ札を左右に動かせる (1.1.118)。 */
    reorder: ReorderState,
    scrollState: ScrollState,
    onSelect: (String) -> Unit,
    onEditGroup: (SnippetGroup) -> Unit,
    onAddGroup: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        GroupChip(
            label = stringResource(R.string.snippets_group_all),
            selected = selected.isEmpty(),
            onClick = { onSelect("") }
        )
        reorder.sync(groups.map { it.id })
        val byId = groups.associateBy { it.id }
        reorder.order.mapNotNull { byId[it] }.forEach { g ->
            // key(id) でノード identity を固定 → 並べ替え中も掴んだ札に指が追従する。
            key(g.id) {
                val open = g.id == selected
                val dragging = reorder.draggingId == g.id
                GroupChip(
                    label = if (open && !reorder.arranging) g.name + " ✎" else g.name,
                    selected = open || dragging,
                    modifier = Modifier.reorderItem(reorder, g.id),
                    // 「編集」中は札の右端に ≡。掴めるのはそこだけ (札の残りは棚の横スクロールに使える)。
                    grip = { ReorderHandle(reorder, g.id) },
                    // 開いているものをもう一度押す = そのグループの編集。閉じているものは開くだけ。
                    // 「編集」中は開くだけ (並べている最中に編集画面へ飛ばない)。
                    onClick = { if (open && !reorder.arranging) onEditGroup(g) else onSelect(g.id) }
                )
            }
        }
        GroupChip(
            label = stringResource(R.string.snippets_group_add),
            selected = false,
            onClick = onAddGroup
        )
    }
}

@Composable
private fun GroupChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    /** 札の右端に置くもの (「編集」中の ≡)。 */
    grip: @Composable () -> Unit = {},
    onClick: () -> Unit
) {
    val border = if (selected) ZtsGreen else ZtsBorder
    val bg = if (selected) ZtsGreen.copy(alpha = 0.18f) else ZtsBgCard
    val fg = if (selected) ZtsGreen else ZtsTextPrimary
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label.ifBlank { stringResource(R.string.snippets_group_none) },
            color = fg,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        grip()
    }
}

/**
 * グループを作る / 名前を直す / 消す (0.8.387)。
 *
 * ⚠ **消すのは棚だけで、中身は消えない**ことをその場に書く。書いていないと、削除を押すのが
 * 怖くて棚が増え続ける (そして怖いまま押した人は中身を失ったと思う)。
 */
@Composable
private fun GroupEditForm(
    initial: SnippetGroup,
    isNew: Boolean,
    onSave: (SnippetGroup) -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit
) {
    var name by remember(initial.id) { mutableStateOf(initial.name) }

    Text(
        text = stringResource(
            if (isNew) R.string.snippets_group_new_title else R.string.snippets_group_edit_title
        ),
        color = ZtsGreen,
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        fontFamily = FontFamily.Monospace
    )
    Field(
        label = stringResource(R.string.snippets_group_name_field),
        value = name,
        onChange = { name = it },
        placeholder = stringResource(R.string.snippets_group_name_placeholder)
    )
    if (!isNew) {
        Text(
            text = stringResource(R.string.snippets_group_delete_note),
            color = ZtsTextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
    }
    // 「やめる / 保存」はシートの下端に固定する (接続先・サーバー・自動化ルールと同じ、1.1.60)。
    StickyFooter { Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SmallButton(label = stringResource(R.string.action_cancel), onClick = onCancel)
        if (!isNew) {
            SmallButton(
                label = stringResource(R.string.snippets_group_delete),
                danger = true,
                onClick = onDelete
            )
        }
        Box(modifier = Modifier.weight(1f))
        SmallButton(
            label = stringResource(R.string.action_save),
            accent = true,
            onClick = { if (name.isNotBlank()) onSave(initial.copy(name = name.trim())) }
        )
    } }
}

/**
 * スニペット 1 行 (固定高 [SNIPPET_ROW_HEIGHT])。
 *  - 左側のテキスト領域をタップ → 挿入 (onRun)。コマンドを主表示、ラベルは上に薄く添える。
 *  - 右側に QR / ✎ (編集)。見出しの「編集」中 ([arranging]) はそれらの代わりに ✕ (一覧から外す・確認なし)
 *    を出し、その左隣に ≡ (掴んで上下に動かすと並べ替え) を出す。
 *    ⚠ 行全体を掴ませない (1.1.118 でそうしたら、「編集」中に一覧をスクロールできなくなった。1.1.123 で ≡ に戻した)。
 *  - ドラッグ中は緑枠 + 前面 (zIndex) + 指追従 (translationY) で表示。
 */
@Composable
private fun SnippetRow(
    snippet: Snippet,
    groupName: String?,
    /** そのグループの色 (未分類は null)。グループ名と、[colorLabel] のときはコマンドの名前 (ラベル) もこの色。 */
    groupColor: Color?,
    colorLabel: Boolean,
    dragging: Boolean,
    arranging: Boolean,
    dragOffsetY: Float,
    onRun: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(SNIPPET_ROW_HEIGHT)
            .zIndex(if (dragging) 1f else 0f)
            .graphicsLayer { translationY = dragOffsetY }
            .clip(RoundedCornerShape(8.dp))
            .background(ZtsBgCard)
            .border(1.dp, if (dragging) ZtsGreen else ZtsBorder, RoundedCornerShape(8.dp)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // テキスト領域 = 挿入ボタン (行タップで挿入)。コマンドを主表示。
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                // 並び替え中は挿入しない (並べている最中のタップでコマンドが入るのを防ぐ)。
                .clickable(enabled = !arranging, onClick = onRun)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.Center
        ) {
            // 上の小さい行 = 「グループ名  ラベル」。行の高さは固定なので 2 行に収める。
            if (groupName != null || snippet.label.isNotBlank()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (groupName != null) {
                        Text(
                            text = groupName,
                            color = groupColor ?: ZtsGreen,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 120.dp)
                        )
                    }
                    if (snippet.label.isNotBlank()) {
                        Text(
                            text = snippet.label,
                            color = if (colorLabel && groupColor != null) groupColor else ZtsTextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Text(
                text = snippet.command.ifBlank { stringResource(R.string.snippets_empty_command) },
                color = ZtsTextPrimary,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1
            )
        }
        // ドラッグハンドル (≡)。「編集」中だけ ✕ の左隣に出す。ここを掴んで上下に動かすと並べ替え。
        if (arranging) Box(
            modifier = Modifier
                .fillMaxHeight()
                .pointerInput(snippet.id) {
                    detectDragGestures(
                        onDragStart = { onDragStart() },
                        onDragEnd = { onDragEnd() },
                        onDragCancel = { onDragEnd() },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            onDrag(dragAmount.y)
                        }
                    )
                }
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "≡",
                color = if (dragging) ZtsGreen else ZtsTextSecondary,
                fontSize = 18.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        // 「編集」中は ✕ だけ。確認は出さずに一覧から外す (「元に戻す」で戻せる)。
        if (arranging) ArrangeDeleteButton(onClick = onDelete)
        if (!arranging) {
            if (com.zerotoship.z2term.qr.QrContent.singleLine(snippet.command)) {
                IconCell(label = "QR", onClick = {
                    com.zerotoship.z2term.qr.QrToolsActivity.showCommand(context, snippet.label, snippet.command)
                })
            }
            IconCell(label = "✎", onClick = onEdit)
        }
    }
}

@Composable
private fun IconCell(
    label: String,
    enabled: Boolean = true,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    val fg = when {
        !enabled -> ZtsTextSecondary.copy(alpha = 0.3f)
        danger -> ZtsError
        else -> ZtsTextSecondary
    }
    Box(
        modifier = Modifier
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 15.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun EditForm(
    initial: Snippet,
    groups: List<SnippetGroup>,
    onSave: (Snippet) -> Unit,
    onCancel: () -> Unit
) {
    var label by remember(initial.id) { mutableStateOf(initial.label) }
    var command by remember(initial.id) { mutableStateOf(initial.command) }
    var groupId by remember(initial.id) { mutableStateOf(initial.groupId) }
    var inputForm by remember(initial.id) { mutableStateOf(initial.inputForm) }
    var shareAction by remember(initial.id) { mutableStateOf(initial.shareAction) }
    var processTextAction by remember(initial.id) { mutableStateOf(initial.processTextAction) }
    val validTemplate = !inputForm || runCatching { SnippetTemplate.fields(command) }.isSuccess

    Text(
        text = if (initial.label.isEmpty() && initial.command.isEmpty())
            stringResource(R.string.snippets_new_entry_title)
        else
            stringResource(R.string.snippets_edit_entry_title),
        color = ZtsGreen,
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        fontFamily = FontFamily.Monospace
    )

    Field(
        label = stringResource(R.string.snippets_label_field),
        value = label,
        onChange = { label = it },
        placeholder = stringResource(R.string.snippets_label_placeholder)
    )
    Field(
        label = stringResource(R.string.snippets_command_field),
        value = command,
        onChange = { command = it },
        placeholder = "ls -la --color=auto",
        multiline = true
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(inputForm, { inputForm = it })
        Text(stringResource(R.string.snippet_inputs_enable), color = ZtsTextPrimary, fontSize = 13.sp)
    }
    if (inputForm) {
        Text(stringResource(R.string.snippet_inputs_definition), color = ZtsTextSecondary, fontSize = 12.sp)
        if (!validTemplate) Text(stringResource(R.string.snippet_inputs_invalid), color = ZtsError, fontSize = 12.sp)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(shareAction, { shareAction = it })
        Text(stringResource(R.string.snippet_share_action), color = ZtsTextPrimary, fontSize = 13.sp)
    }
    if (shareAction) Text(stringResource(R.string.snippet_share_action_hint), color = ZtsTextSecondary, fontSize = 12.sp)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(processTextAction, { processTextAction = it })
        Text(stringResource(R.string.process_text_enable), color = ZtsTextPrimary, fontSize = 13.sp)
    }
    if (processTextAction) Text(stringResource(R.string.process_text_contract), color = ZtsTextSecondary, fontSize = 12.sp)
    // どのグループに置くか。⚠ **グループを 1 つも作っていない人には出さない** — 選べる先が
    // 「未分類」しかない欄は、置き場所を選べるように見えて何も決められない。
    if (groups.isNotEmpty()) {
        Text(
            text = stringResource(R.string.snippets_group_field),
            color = ZtsTextSecondary,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            GroupChip(
                label = stringResource(R.string.snippets_group_none),
                selected = groupId.isEmpty(),
                onClick = { groupId = "" }
            )
            groups.forEach { g ->
                GroupChip(label = g.name, selected = g.id == groupId, onClick = { groupId = g.id })
            }
        }
    }

    StickyFooter { Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SmallButton(label = stringResource(R.string.action_cancel), onClick = onCancel)
        Box(modifier = Modifier.weight(1f))
        SmallButton(
            label = stringResource(R.string.action_save),
            accent = true,
            onClick = {
                if (command.isNotBlank() && validTemplate) {
                    onSave(initial.copy(label = label.trim(), command = command, groupId = groupId, inputForm = inputForm, shareAction = shareAction, processTextAction = processTextAction))
                }
            }
        )
    } }
}

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String = "",
    multiline: Boolean = false
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            color = ZtsTextSecondary,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(ZtsBgCard)
                .border(1.dp, ZtsBorder, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    color = ZtsTextSecondary.copy(alpha = 0.55f),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = if (multiline) 6 else 1
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = !multiline,
                textStyle = TextStyle(
                    color = ZtsTextPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                ),
                cursorBrush = SolidColor(ZtsGreen),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun SmallButton(
    label: String,
    accent: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    val border = when {
        danger -> ZtsError
        accent -> ZtsGreen
        else -> ZtsBorder
    }
    val fg = when {
        danger -> ZtsError
        accent -> ZtsGreen
        else -> ZtsTextPrimary
    }
    val bg = when {
        accent -> ZtsGreen.copy(alpha = 0.18f)
        else -> ZtsBgSecondary
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

/**
 * グループの色 (1.2.79・利用者の要望)。グループの並び順に [GROUP_COLORS] を順に割り当てる (9 個目からは最初に戻る)。
 * どれも暗い背景で読める明るさ。並べ替えるとそれに合わせて色も入れ替わる。未分類 ([groupId] が空・無いグループ) は null。
 */
private fun groupColor(groups: List<SnippetGroup>, groupId: String): Color? {
    if (groupId.isEmpty()) return null
    val index = groups.indexOfFirst { it.id == groupId }
    return if (index < 0) null else GROUP_COLORS[index % GROUP_COLORS.size]
}

/** グループに割り当てる色。緑・水色・琥珀・桃・紫・橙・青緑・黄。 */
private val GROUP_COLORS = listOf(
    Color(0xFF22C55E), Color(0xFF38BDF8), Color(0xFFF59E0B), Color(0xFFF472B6),
    Color(0xFFA78BFA), Color(0xFFFB923C), Color(0xFF2DD4BF), Color(0xFFFACC15),
)
