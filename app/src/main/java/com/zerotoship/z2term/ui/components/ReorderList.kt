package com.zerotoship.z2term.ui.components

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.zerotoship.z2term.R
import com.zerotoship.z2term.ui.theme.ZtsBorder
import com.zerotoship.z2term.ui.theme.ZtsError
import com.zerotoship.z2term.ui.theme.ZtsGreen
import com.zerotoship.z2term.ui.theme.ZtsTextSecondary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 縦に並んだカードの**ドラッグ並べ替え**（0.8.249）。
 *
 * スニペットタブ（`SnippetsSheet`）の操作感を、**行の高さが可変な一覧でも**使えるようにしたもの。
 * スニペットは行が固定高なので「1 行ぶんのピッチ」を定数で持てたが、常駐サーバー / 自動化の行は
 * 状態表示やログの開閉で高さが変わる。そこで各行が自分の高さを [ReorderState.reportSize] で
 * 報告し、入れ替えの判定には**隣の行の実測高さ**を使う。
 *
 * 使い方（呼び出し側は id のリストだけを扱う）:
 * ```
 * val reorder = rememberReorderState(spacing = 10.dp) { ids -> 並びを保存する(ids) }
 * reorder.sync(entries.map { it.id })
 * val byId = entries.associateBy { it.id }
 * reorder.order.mapNotNull { byId[it] }.forEach { e ->
 *     key(e.id) { Row(modifier = Modifier.reorderItem(reorder, e.id)) { ReorderHandle(reorder, e.id); …; if (reorder.arranging) ArrangeDeleteButton { 消す(e) } } }
 * }
 * ```
 * `key(id)` を付けること — ノードの identity が固定されないと、並べ替え中に掴んだ行から
 * ポインタが外れる。
 *
 * **横並びにも使える**（0.8.509）: `rememberReorderState(spacing, vertical = false)` にすると
 * 幅と `translationX` で同じことをする。掴み方は、一覧なら「編集」中に ✕ の左隣へ出る ≡ ([ReorderHandle])、
 * ツールバーのように置けないものは [reorderLongPressHandle]（長押ししてから動かす）。
 */
@Stable
class ReorderState internal constructor(
    private val spacingPx: Float,
    /**
     * 並ぶ向き。true = 縦に積む一覧 (既定)、false = 横に並ぶ帯 (ツールバー)。
     *
     * 入れ替えの判定は「隣の中心を跨いだか」だけなので、**見る軸が変わるだけで式は同じ**。
     * 縦なら高さと `translationY`、横なら幅と `translationX` を使う。
     */
    val isVertical: Boolean,
    private val scope: CoroutineScope,
    /**
     * 並びが入っているスクロール領域。渡すと、掴んだまま端へ寄せている間**自動でスクロール**する。
     * 渡さなければ従来どおり（画面に見えている範囲でだけ動かせる）。
     */
    private val scrollState: ScrollState?,
    private val onCommit: (List<String>) -> Unit,
) {

    /** いま表示している並び（ドラッグ中はこちらが真実で、外の一覧では上書きしない）。 */
    var order by mutableStateOf<List<String>>(emptyList())
        private set

    /**
     * 並び替え中か (見出しの「編集」で切り替える)。false の間は [ReorderHandle] を出さない。
     *
     * ⚠ ≡ は指が少し動いただけでドラッグが始まる。常に出しておくと、上下にスクロールしようと
     * した指が ≡ に触れて順番が変わってしまう (利用者の指摘)。
     * 長押しで掴む方式は項目が増えるほど手間が増えるので採らない (利用者の判断)。
     *
     * ⚠ **項目全体を掴ませない。** 1.1.118 で項目のどこを掴んでも動かせるようにしたところ、
     * 一覧が項目で埋まり、「編集」中は**スクロールする指の置き場が無くなった** (1.1.123 で戻した)。
     * ≡ は **✕ の左隣**に置く (1.1.123 で左端に置いたら操作しにくかったので 1.1.124 で戻した)。
     */
    var arranging by mutableStateOf(false)

    /**
     * 編集中に ✕ で外したもの (1.1.118)。**まだ消していない** — 「元に戻す」で戻せるように、
     * 編集を終えたとき (または画面を離れたとき) に呼び出し側が [PendingRemovals.take] して消す。
     */
    val removals = PendingRemovals()

    /** 掴んでいる行の id。掴んでいなければ null。 */
    var draggingId by mutableStateOf<String?>(null)
        private set

    /**
     * 指を離したあと、残っているズレを 0 へ戻している最中の行（0.8.272）。
     *
     * 掴んでいる間の [offset] は「隣を跨ぐたびに 1 行ぶん引く」ので、離した時点では
     * ふつう 0 ではなく**半端に残っている**。そのまま 0 を代入すると、その残りぶんだけ
     * 行が 1 フレームで飛び、「指を離した瞬間にパッと入れ替わった」ように見える。
     * 離したあとも [draggingId] と同じ扱いを続けて、0 まで滑らせるための印。
     */
    var settlingId by mutableStateOf<String?>(null)
        private set

    /** 掴んでいる項目の指追従オフセット（px・主軸ぶん）。 */
    var offset by mutableStateOf(0f)
        private set

    /** 項目の実測サイズ（px・主軸ぶん）。入れ替えのピッチに使うだけなので State にはしない。 */
    private val sizes = HashMap<String, Float>()

    /**
     * 項目の主軸方向の位置（**スクロール内容の座標**・px）。自動スクロールの判定だけに使う。
     * `graphicsLayer` の移動は含まない配置上の位置なので、掴んでいる項目の見かけの位置は
     * これに [offset] を足したもの。
     */
    private val positions = HashMap<String, Float>()

    /** 着地アニメーション。次のドラッグが始まったら止める。 */
    private var settleJob: Job? = null

    /** 端に寄せている間のスクロール。掴んでいる間だけ回る。 */
    private var autoScrollJob: Job? = null

    /**
     * [onCommit] で渡した並び。外の一覧がこれに追いつくまで [sync] を無視するために持つ。
     *
     * 保存は呼び出し側で非同期に走る（ファイルへ書く → 読み直す）ので、指を離した直後の
     * 数フレームは**外の一覧がまだ古い並び**を返す。そのまま取り込むと、並べ替えたものが
     * 一度元へ戻ってからまた入れ替わる — これも「勝手に入れ替わった」ように見える。
     */
    private var pending: List<String>? = null

    /**
     * 外の一覧が変わったら取り込む。**ドラッグ中と、保存が反映されるまでは無視する** —
     * 掴んでいる最中に元の並びで上書きされると指の下から行が飛び、離した直後に上書き
     * されると並びが往復して見えるため。
     */
    fun sync(source: List<String>) {
        if (draggingId != null) return
        removals.prune(source)
        // ✕ で外したもの (まだ消していない・消している最中) は出さない。
        val ids = removals.filter(source)
        val p = pending
        if (p != null) {
            // 中身が変わった（追加・削除された）なら、こちらの都合より外の一覧が正しい。
            if (ids.size != p.size || ids.toSet() != p.toSet()) pending = null
            // 並びが追いついた。以後はふつうに取り込む。
            else if (ids == p) pending = null
            // 同じ顔ぶれで並びだけ違う = まだ保存が反映されていない。自分の並びを保つ。
            else return
        }
        if (order != ids) order = ids
    }

    /** 編集中の ✕: 並びから外す (まだ消さない)。「元に戻す」で同じ位置へ戻る。 */
    fun removeLater(id: String) {
        if (draggingId == id) return
        val i = order.indexOf(id)
        if (i < 0) return
        removals.add(id, i)
        order = order - id
    }

    /** 最後に外したものを元の位置へ戻す。 */
    fun undoRemove() {
        val (id, i) = removals.undo() ?: return
        order = order.toMutableList().also { it.add(i.coerceIn(0, it.size), id) }
    }

    fun reportSize(id: String, sizePx: Float) {
        sizes[id] = sizePx
    }

    fun reportPosition(id: String, posPx: Float) {
        positions[id] = posPx
    }

    fun start(id: String) {
        // 前の行がまだ着地中なら止めて、そこから掴み直す。
        settleJob?.cancel()
        settleJob = null
        settlingId = null
        draggingId = id
        offset = 0f
        startAutoScroll()
    }

    /** 指の移動ぶん [amount] のうち**主軸ぶん**を足し込み、跨いだぶんだけ入れ替える。 */
    fun drag(amount: Offset) {
        val id = draggingId ?: return
        offset += if (isVertical) amount.y else amount.x
        swapWhilePossible(id)
    }

    /**
     * [offset] が隣を跨いでいる**間ずっと**入れ替える（0.8.510）。
     *
     * ⭐ **1 回のイベントで 1 つしか動かさないこと。** ドラッグのイベントは指の動きより粗い
     * 間隔で届くので、少し勢いよく動かすと 1 回に 2 個ぶん以上の移動が乗る。1 つで打ち切ると
     * **指だけ先へ行って順番が追いつかず**、「一気に運べない・1 個ずつしか動かない」と見える
     * （ボタンが 10 個並ぶ設定画面のツールバーで顕著だった）。
     *
     * ⚠ 実測サイズが 0 の項目 (`pitch <= spacingPx`) では回さない。無限に近い回数まわる。
     */
    private fun swapWhilePossible(id: String) {
        while (true) {
            val cur = order.indexOf(id)
            if (cur < 0) return
            if (offset > 0f && cur < order.lastIndex) {
                val pitch = (sizes[order[cur + 1]] ?: return) + spacingPx
                if (pitch > spacingPx && offset > pitch) {
                    order = order.toMutableList().also { it.add(cur + 1, it.removeAt(cur)) }
                    offset -= pitch
                    continue
                }
            } else if (offset < 0f && cur > 0) {
                val pitch = (sizes[order[cur - 1]] ?: return) + spacingPx
                if (pitch > spacingPx && offset < -pitch) {
                    order = order.toMutableList().also { it.add(cur - 1, it.removeAt(cur)) }
                    offset += pitch
                    continue
                }
            }
            return
        }
    }

    /**
     * 掴んだ項目が可視範囲の端に居る間、そちらへスクロールし続ける（0.8.510）。
     *
     * 指は画面の中でしか動かせないので、これが無いと**画面に見えている範囲より先へは運べない**
     * （設定画面のツールバーは 10 個並び、一度に見えるのは 6 個ほど）。
     *
     * ⚠ **スクロールしたぶんは [offset] にも足す。** 指は止まっているのに内容だけが流れるため、
     * 足さないと掴んだ項目が指から置き去りになる。足せば「指の下に留まったまま、下を流れていく
     * 列との相対位置が変わる」= そのぶん順番が進む、という自然な動きになる。
     */
    private fun startAutoScroll() {
        val ss = scrollState ?: return
        autoScrollJob?.cancel()
        autoScrollJob = scope.launch {
            while (true) {
                val id = draggingId ?: break
                val pos = positions[id]
                val size = sizes[id]
                if (pos != null && size != null && size > 0f && ss.viewportSize > 0) {
                    // 掴んでいる項目の見かけの中心 (スクロール内容の座標)。
                    val center = pos + offset + size / 2f
                    val head = ss.value.toFloat()
                    val tail = head + ss.viewportSize
                    // 端から 1 項目ぶんに入ったら、そちらへ流す。1 フレームで 1/5 項目ぶん。
                    val delta = when {
                        center < head + size && ss.value > 0 -> -size / 5f
                        center > tail - size && ss.value < ss.maxValue -> size / 5f
                        else -> 0f
                    }
                    if (delta != 0f) {
                        val moved = ss.scrollBy(delta)
                        if (moved != 0f) {
                            offset += moved
                            swapWhilePossible(id)
                        }
                    }
                }
                delay(16)
            }
            autoScrollJob = null
        }
    }

    /**
     * 指を離した。今の並びを 1 回だけ保存し、**残っているズレは 0 まで滑らせて**畳む。
     *
     * 保存はここで即座に呼ぶ（着地の終わりまで待たない）— 待つと、離してすぐ画面を閉じた
     * ときに並びが消える。見た目の着地と、並びの保存は別々に進めてよい。
     */
    fun end() {
        val finalOrder = order
        val id = draggingId
        draggingId = null
        autoScrollJob?.cancel()
        autoScrollJob = null
        pending = finalOrder
        // 保存する並びには、外しただけでまだ消していないものも戻して渡す (渡さないと、
        // 一覧を丸ごと書き直す保存先では並べ替えた時点で消えてしまい「元に戻す」が効かない)。
        onCommit(removals.restoreInto(finalOrder))
        if (id == null || offset == 0f) {
            offset = 0f
            return
        }
        settlingId = id
        settleJob = scope.launch {
            animate(
                initialValue = offset,
                targetValue = 0f,
                animationSpec = tween(durationMillis = REORDER_SETTLE_MS)
            ) { value, _ -> offset = value }
            offset = 0f
            settlingId = null
            settleJob = null
        }
    }
}

/**
 * 編集中に ✕ で外したものの控え (1.1.118・利用者の要望)。
 *
 * ✕ は確認を出さずにその場で一覧から外し、「元に戻す」で戻せる。**本当に消すのは編集を終えたとき**
 * ([take] した呼び出し側が消す)。先に消してしまうと、自動化ルールのように付随するもの (ログ・秘密)
 * まで消えるものを元どおりに戻せないため。
 */
@Stable
class PendingRemovals {
    /** 外した順の (id, 外したときの位置)。 */
    private val stack = mutableStateListOf<Pair<String, Int>>()

    /** [take] で消しに回したもの。保存先から消えたのを見届けるまで出さない (一瞬戻って見えないように)。 */
    private var gone by mutableStateOf(emptySet<String>())

    val canUndo: Boolean get() = stack.isNotEmpty()

    /** 外して、まだ消していない数。 */
    val count: Int get() = stack.size

    fun add(id: String, index: Int) {
        stack.add(id to index)
    }

    fun undo(): Pair<String, Int>? = stack.removeLastOrNull()

    fun hides(id: String): Boolean = id in gone || stack.any { it.first == id }

    fun filter(ids: List<String>): List<String> = ids.filterNot(::hides)

    /** 保存先の一覧に無くなったものは、見張りから外す。 */
    fun prune(source: Collection<String>) {
        if (gone.isNotEmpty() && gone.any { it !in source }) gone = gone.filterTo(HashSet()) { it in source }
    }

    /** 外したものを消しに回す。返した id を呼び出し側が本当に消す。 */
    fun take(): List<String> {
        if (stack.isEmpty()) return emptyList()
        val ids = stack.map { it.first }
        stack.clear()
        gone = gone + ids
        return ids
    }

    /** 外したものを、外したときの位置へ戻した並び (保存用)。後に外したものから順に差し戻す。 */
    fun restoreInto(order: List<String>): List<String> {
        if (stack.isEmpty()) return order
        val out = order.toMutableList()
        for ((id, i) in stack.asReversed()) out.add(i.coerceIn(0, out.size), id)
        return out
    }
}

/**
 * 画面を離れたときに走らせる片付け (外したものを本当に消す等)。画面のコルーチンは画面と一緒に
 * 止まるので、アプリが生きている間は最後まで走るこちらを使う。
 */
fun launchDetached(block: suspend () -> Unit) {
    detachedScope.launch { runCatching { block() } }
}

private val detachedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * 指を離したあとの着地にかける時間 (ms)。
 *
 * 行 1 つぶんの半端なズレを埋めるだけなので短くてよい — 長いと「離したのにまだ動いている」
 * ともたつきに見える。スニペットタブは並べ替えを独自に持っているので、そちらからも同じ値を使う
 * (操作感がタブごとに違うのは避ける)。
 */
internal const val REORDER_SETTLE_MS = 140

/**
 * [ReorderState] を作る。[spacing] は並びの間隔（`Arrangement.spacedBy` に渡している値）。
 * [vertical] = false で横並び（ツールバー）になる。
 * [onCommit] は指を離したときに新しい並び（id の順）で 1 回だけ呼ばれる。
 */
@Composable
fun rememberReorderState(
    spacing: Dp,
    vertical: Boolean = true,
    /** 並びを入れているスクロール領域。渡すと掴んだまま端へ寄せたときに自動スクロールする。 */
    scrollState: ScrollState? = null,
    onCommit: (List<String>) -> Unit,
): ReorderState {
    val spacingPx = with(LocalDensity.current) { spacing.toPx() }
    // 最新のラムダを呼ぶ (state を作り直さずに、呼び出し側が持つ最新の一覧を掴めるように)。
    val commit = rememberUpdatedState(onCommit)
    // 着地アニメーション・自動スクロール用。画面から消えれば一緒に止まる。
    val scope = rememberCoroutineScope()
    return remember(spacingPx, vertical, scrollState) {
        ReorderState(spacingPx, vertical, scope, scrollState) { commit.value(it) }
    }
}

/**
 * 並べ替え対象の 1 行に付ける。高さの計測・指追従・掴んだ行を前面に出すところまで。
 *
 * 指を離したあとも**着地し終わるまで**は掴んでいるときと同じ扱いにする
 * ([ReorderState.settlingId])。ここで先に元へ戻すと、残っていたズレのぶんだけ行が飛ぶ。
 */
fun Modifier.reorderItem(state: ReorderState, id: String): Modifier {
    val active = state.draggingId == id || state.settlingId == id
    return this
        // 実測は**主軸ぶんだけ**覚える (縦なら高さ・横なら幅)。入れ替えの判定に使うのはそれだけ。
        .onSizeChanged { state.reportSize(id, (if (state.isVertical) it.height else it.width).toFloat()) }
        // 自動スクロールの判定用に配置位置も控える (スクロール内容の座標)。
        .onPlaced { c ->
            val p = c.positionInParent()
            state.reportPosition(id, if (state.isVertical) p.y else p.x)
        }
        .zIndex(if (active) 1f else 0f)
        .graphicsLayer {
            val off = if (active) state.offset else 0f
            if (state.isVertical) translationY = off else translationX = off
        }
}

/** 掴む場所（ハンドル）に付ける。行全体をドラッグにすると、タップ操作と喧嘩する。 */
fun Modifier.reorderHandle(state: ReorderState, id: String): Modifier = this.pointerInput(id) {
    detectDragGestures(
        onDragStart = { state.start(id) },
        onDragEnd = { state.end() },
        onDragCancel = { state.end() },
        onDrag = { change, amount ->
            change.consume()
            state.drag(amount)
        }
    )
}

/**
 * ハンドルを置く余地が無いもの（ツールバーのボタン等）を**長押しから**掴ませる。
 *
 * 単タップはそのボタンの動作、長押ししてから動かすと並べ替え。ハンドル版
 * ([reorderHandle]) と違い項目そのものに付けるので、`clickable` を持つ中身と同居できる。
 */
fun Modifier.reorderLongPressHandle(state: ReorderState, id: String): Modifier =
    this.pointerInput(id, state) {
        detectDragGesturesAfterLongPress(
            onDragStart = { state.start(id) },
            onDragEnd = { state.end() },
            onDragCancel = { state.end() },
            onDrag = { change, amount ->
                change.consume()
                state.drag(amount)
            }
        )
    }

/**
 * ドラッグハンドル `≡`（見た目もスニペットタブと揃える）。「編集」中 ([ReorderState.arranging]) だけ、
 * ✕ の**左隣**に出る (1.1.124)。掴めるのはここだけ — 項目の残りの部分はスクロールに使える。
 */
@Composable
fun ReorderHandle(state: ReorderState, id: String, modifier: Modifier = Modifier) {
    if (!state.arranging) return
    Box(
        modifier = modifier
            .fillMaxHeight()
            .reorderHandle(state, id)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "≡",
            color = if (state.draggingId == id) ZtsGreen else ZtsTextSecondary,
            fontSize = 18.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

/**
 * 「編集」中に右端へ出す ✕ (1.1.118・利用者の要望)。確認は出さずにその場で一覧から外す —
 * 並べ替えながら要らないものを次々に片付けるための道。押し間違えは「元に戻す」で戻せる
 * ([ReorderState.removeLater] / [PendingRemovals])。ふだんは ✕ を出さない。
 */
@Composable
fun ArrangeDeleteButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "✕",
            color = ZtsError,
            fontSize = 15.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

/**
 * 「編集」中に外したものがあるとき、一覧の上に出す帯 (1.1.118)。外した数と「元に戻す」。
 * 戻すのは最後に外したものから 1 つずつ。「完了」を押すまでは消えていないことも書く。
 */
@Composable
fun ArrangeUndoBar(removals: PendingRemovals, onUndo: () -> Unit) {
    val n = removals.count
    if (n <= 0) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, ZtsBorder, RoundedCornerShape(8.dp))
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.list_removed_pending, n),
            color = ZtsTextSecondary,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(1f)
        )
        Box(
            modifier = Modifier
                .clickable(onClick = onUndo)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                text = stringResource(R.string.list_undo),
                color = ZtsGreen,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

/**
 * 全体の並び [all] のうち、[section] の名前が占めている場所だけを [section] の順に入れ直す (1.2.183)。
 * 一覧をアーカイブなどの区切りに分けて見せるとき、区切りの中だけの並べ替えを全体の並びへ戻すのに使う。
 */
fun mergeSection(all: List<String>, section: List<String>): List<String> {
    val members = section.filter { it in all }
    val next = members.iterator()
    return all.map { if (it in members) next.next() else it }
}

/** 一覧の下の「▸ アーカイブ（数）」(1.2.183)。押して開閉する。[mark] は中で動いているものがある印。 */
@Composable
fun ArchiveHeader(count: Int, open: Boolean, mark: String = "", onToggle: () -> Unit) {
    Text(
        text = (if (open) "▾ " else "▸ ") + stringResource(R.string.action_archive, count) + mark,
        color = ZtsTextSecondary,
        fontSize = 13.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 4.dp, vertical = 10.dp)
    )
}

/** 「編集」中に ≡ の左に出す「しまう」/「出す」(1.2.183)。 */
@Composable
fun ArchiveMoveButton(archived: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = stringResource(if (archived) R.string.action_archive_out else R.string.action_archive_in),
            color = ZtsTextSecondary,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

/**
 * 「編集」中の一覧を持つシートへ、編集中かどうかと「編集を終える」処理を知らせる先 (1.2.10)。
 * コマンド一覧のシートが渡し、編集の間は下スワイプ・外側のタップで閉じず、戻るは「完了」と同じにする
 * (行を動かしている指でシートごと閉じてしまうため。利用者の要望)。
 * 渡されていない所 (単独のシート) では何もしない。引数 null = 編集していない。
 */
val LocalArrangeGuard = androidx.compose.runtime.staticCompositionLocalOf<((() -> Unit)?) -> Unit> { {} }

/** [arranging] の間、[LocalArrangeGuard] に [finish] (「完了」と同じ処理) を知らせる。 */
@Composable
fun ReportArranging(arranging: Boolean, finish: () -> Unit) {
    val report = LocalArrangeGuard.current
    val latestFinish by rememberUpdatedState(finish)
    androidx.compose.runtime.LaunchedEffect(arranging, report) {
        report(if (arranging) ({ latestFinish() }) else null)
    }
    androidx.compose.runtime.DisposableEffect(report) { onDispose { report(null) } }
}
