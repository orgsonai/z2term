package com.zerotoship.z2term.ui.terminal

import com.zerotoship.z2term.core.scrollXToShowColumn
import com.zerotoship.z2term.core.ptyColumns
import com.zerotoship.z2term.core.maxScrollX
import androidx.core.graphics.withClip
import androidx.compose.runtime.derivedStateOf
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.zerotoship.z2term.core.TerminalScrollViewport
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.core.graphics.withTranslation
import kotlinx.coroutines.delay
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import com.zerotoship.z2term.core.CellMetrics
import com.zerotoship.z2term.core.TerminalSelection
import com.zerotoship.z2term.core.TerminalSession
import com.zerotoship.z2term.emulator.SgrAttribute
import com.zerotoship.z2term.emulator.TerminalColors
import com.zerotoship.z2term.emulator.TerminalRow
import com.zerotoship.z2term.ui.terminal.input.UrlFinder
import com.zerotoship.z2term.ui.theme.TerminalFontOptions
import com.zerotoship.z2term.ui.theme.UserFonts

/**
 * エミュレータバッファをネイティブ Canvas に描く。
 *
 * 設計ポイント:
 * - **セル単位 drawText**: 同 SGR の文字列をまとめて drawText すると、フォントの
 *   実 advance と cellW (= measureText("M")) のサブピクセル誤差が累積し、
 *   行末に向かってカーソルとの間が広がる症状になる。各セルを `c * cellW` で
 *   個別 drawText することで厳密にグリッドへ吸着させる。
 * - **CellMetrics 公開**: InputView がピクセル → セル変換に使えるよう
 *   `session.updateCellMetrics` で寸法を流す。
 * - **選択ハイライト**: background ペイント → selection 半透明オーバーレイ →
 *   テキスト の順で描き、選択中の文字も読める色を保つ。
 * - 全角文字は `wideCont` セルをスキップして 1 文字を 2 セル幅で描く。
 * - カーソルは前景・背景を反転 (cursorColor を背景に、defaultBackground を文字色に)。
 */
@Composable
fun TerminalRenderer(
    session: TerminalSession,
    composingText: CharSequence = "",
    searchMatches: List<SearchMatch> = emptyList(),
    currentMatch: SearchMatch? = null,
    modifier: Modifier = Modifier
) {
    val hostView = LocalView.current
    val viewportOwner = remember(session.id, hostView) { Any() }
    DisposableEffect(viewportOwner) {
        onDispose { TerminalScrollViewport.remove(viewportOwner) }
    }
    val redrawTick by session.redrawTick.collectAsState()
    val replay by session.playback.collectAsState()
    val displayed = replay?.emu ?: session.emulator
    val scrollOffset by session.scrollOffset.collectAsState()
    val settings by session.settingsFlow.collectAsState()
    val selection by session.selection.collectAsState()
    val noWrap by session.noWrap.collectAsState()
    val scrollX by session.scrollXPx.collectAsState()
    // 毎回の出力で作り直さないよう、値が変わったときだけ読み直す。
    val altScreen by remember(session.id) {
        derivedStateOf { redrawTick; !session.emulator.buffer.primaryActive }
    }
    val bufferCols by remember(session.id) { derivedStateOf { redrawTick; session.emulator.buffer.columns } }
    val cursorCol by remember(session.id) { derivedStateOf { redrawTick; session.emulator.cursorCol } }
    // Kitty graphics animation の再描画 tick。 redrawTick とは別経路で、 frame 切替が
    // 起きた瞬間だけインクリメントする (アイドル時は idle poll で CPU を握らない)。
    var animTick by remember { mutableIntStateOf(0) }

    // Animation 再生 driver。 hasActiveAnimations が true の間だけ withFrameMillis で
    // フレーム同期し、 advanceAnimations が state を進めたら animTick を bump して
    // Canvas の recomposition を促す。 アイドル時は見回らず、バッファがアニメの増減を
    // 知らせる番号 (animationRevision) が変わるまで寝る。⚠ 以前の 100 ms ごとの見回りは
    // 1 回ごとにメインスレッドへ戻ってフレームを要求するので、アニメが無くても
    // アプリの CPU のかなりの部分を使っていた。
    LaunchedEffect(displayed) {
        val buf = displayed.buffer
        buf.animationRevision.collect {
            while (buf.hasActiveAnimations()) {
                withFrameMillis { /* フレーム同期 */ }
                if (buf.advanceAnimations(System.currentTimeMillis())) {
                    animTick++
                }
            }
        }
    }

    val density = LocalDensity.current
    val context = LocalContext.current

    val fontOption = remember(settings.fontId) { TerminalFontOptions.byId(settings.fontId) }
    // 取り込んだフォントのファイルが入れ替わったら (バックアップから同じ名前のものを戻したなど)、
    // fontId が同じでも書体を作り直す。
    val userFontRevision by UserFonts.revision.collectAsState()
    val typeface = remember(fontOption.id, userFontRevision) {
        // 同梱 (assets) と取り込んだフォント (filesDir/fonts) のどちらも。読めなければ monospace。
        TerminalFontOptions.loadTypeface(context, fontOption) ?: Typeface.MONOSPACE
    }

    // 端末の文字はアプリの表示の大きさ (UiScale・1.2.135) に連れて変えない (専用の大きさを持つため・利用者の判断)。
    val uiScale = com.zerotoship.z2term.settings.UiScale.of(context)
    val fontSizePx = with(density) { settings.fontSizeSp.sp.toPx() } / uiScale
    val textPaint = remember(typeface, fontSizePx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface
            textSize = fontSizePx
            isSubpixelText = true
        }
    }
    // ⚠ マスの境目は画素の途中に来る (cellW / lineHeight が端数)。Android 16 では Paint() でも
    //    アンチエイリアスが有効で、隣り合う 2 マスが境目の画素を半端に塗り、下の背景が線に透ける。
    //    四角は切って塗る。丸いつまみは滑らかさが要るので別の Paint にする。
    val bgPaint = remember { Paint().apply { isAntiAlias = false } }
    val handlePaint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val underlinePaint = remember(fontSizePx) {
        Paint().apply { strokeWidth = (fontSizePx / 14f).coerceAtLeast(1f) }
    }

    val metrics = textPaint.fontMetrics
    val lineHeight = (metrics.descent - metrics.ascent + metrics.leading).coerceAtLeast(1f)
    val cellW = textPaint.measureText("M").coerceAtLeast(1f)
    val baselineOffset = -metrics.ascent

    BoxWithConstraints(modifier = modifier) {
        val canvasWPx = with(density) { maxWidth.toPx() }
        val canvasHPx = with(density) { maxHeight.toPx() }
        // 左右に余白を設け、文字が画面端で見切れないようにする (選択も端までしやすく)。
        val hPadPx = H_PAD_DP * density.density
        // Older recordings only have a grid. Measure the actual typeface, including Android font scaling.
        val recorded = replay
        LaunchedEffect(session.id, recorded, canvasWPx, canvasHPx, typeface, density) {
            if (recorded != null && recorded.fontSp == null && canvasWPx > 2 * hPadPx && canvasHPx > 0) {
                val probe = Paint(textPaint)
                var low = com.zerotoship.z2term.settings.AppSettings.MIN_FONT_SIZE_SP
                var high = com.zerotoship.z2term.settings.AppSettings.MAX_FONT_SIZE_SP
                repeat(12) {
                    val mid = (low + high) / 2
                    probe.textSize = with(density) { mid.sp.toPx() } / uiScale
                    val fm = probe.fontMetrics
                    if (probe.measureText("M") * recorded.cols <= canvasWPx - 2 * hPadPx &&
                        (fm.descent - fm.ascent + fm.leading) * recorded.rows <= canvasHPx) low = mid
                    else high = mid
                }
                session.setTabFontSize(low)
            }
        }
        val cols = ((canvasWPx - 2 * hPadPx) / cellW).toInt().coerceAtLeast(1)
        val rows = (canvasHPx / lineHeight).toInt().coerceAtLeast(1)
        val noWrapActive = recorded == null && noWrap && !altScreen
        val ptyCols = ptyColumns(cols, noWrap, altScreen, settings.noWrapCols)
        val contentCols = if (noWrapActive) maxOf(cols, bufferCols) else cols
        val maxScrollXPx = if (noWrapActive) maxScrollX(contentCols, cellW, canvasWPx, hPadPx) else 0f
        val composing = composingText.isNotEmpty()

        // 打っている場所が画面の外へ出ないように追いかける。出力だけでは動かさない (読んでいる位置を保つ)。
        LaunchedEffect(session.id, cursorCol, composing, noWrapActive, maxScrollXPx) {
            if (noWrapActive && (composing || session.typedRecently)) {
                session.setScrollX(
                    scrollXToShowColumn(session.scrollXPx.value, cursorCol, cellW, canvasWPx, hPadPx, maxScrollXPx)
                )
            }
        }

        LaunchedEffect(session.id, rows, ptyCols) {
            // ピンチ中はフォントサイズが連続変化し rows/cols が高速に変わる。
            // 120ms 待って「最後の値」だけで resize することで、連打 resize による
            // バッファ再構築で文字が一瞬消える症状を防ぐ。
            //
            // session.id をキーに含めないと、同寸の新規タブへ切り替えたときラムダが
            // 再評価されず、新セッションの PTY が初期値 (24x80) のまま残る。すると:
            //  - canvas の rows/cols と PTY の rows/cols がズレ、画面下端に空行ぶんの
            //    隙間が出る (キーボードとの間に「末端じゃない」帯)。
            //  - PTY の cols のほうが広いと、シェルが折り返さず長行が画面外へはみ出す。
            // pinch で fontSize が変わると rows/cols のキーが変わって onResize が再走し
            // 「ピンチすると直る」現象になっていた。session.id をキーに足して、タブ切替
            // 時点で必ず再走させる ([updateCellMetrics] と同じ修正パターン)。
            delay(120)
            session.onResize(rows, ptyCols)
        }
        // session.id をキーに含めないと、同寸の新規タブへ切り替えたとき再実行されず、
        // 新 session の cellMetrics が初期値(0)のままになる。すると pixelToAbsCell() が
        // null を返し、ピンチで resize するまで長押し選択が効かない。
        LaunchedEffect(session.id, displayed, cellW, lineHeight, rows, cols, contentCols, maxScrollXPx) {
            session.updateCellMetrics(
                CellMetrics(
                    cellW = cellW,
                    lineHeight = lineHeight,
                    canvasRows = rows,
                    canvasCols = cols,
                    horizontalPaddingPx = hPadPx,
                    contentCols = contentCols,
                    maxScrollXPx = maxScrollXPx
                )
            )
            // Kitty graphics 等で `c=N`/`r=N` 省略時に画像ピクセル数から
            // セル数を自動算出するためのヒントを emulator に伝える。
            displayed.setCellMetricsHint(cellW, lineHeight)
        }

        Canvas(modifier = Modifier.matchParentSize().onGloballyPositioned { layout ->
            val bounds = layout.boundsInWindow()
            val screen = IntArray(2)
            val window = IntArray(2)
            hostView.getLocationOnScreen(screen)
            hostView.getLocationInWindow(window)
            val dx = screen[0] - window[0]
            val dy = screen[1] - window[1]
            TerminalScrollViewport.update(viewportOwner, session.id, hostView, android.graphics.Rect(
                kotlin.math.ceil(bounds.left + dx).toInt(), kotlin.math.ceil(bounds.top + dy).toInt(),
                kotlin.math.floor(bounds.right + dx).toInt(), kotlin.math.floor(bounds.bottom + dy).toInt()))
        }) {
            @Suppress("UNUSED_VARIABLE")
            val tick = redrawTick
            @Suppress("UNUSED_VARIABLE")
            val so = scrollOffset
            @Suppress("UNUSED_VARIABLE")
            val sel = selection
            @Suppress("UNUSED_VARIABLE")
            val atick = animTick  // Kitty graphics animation 駆動の再描画 tick
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                // パディング部分も含め全面を背景色で塗ってから、中身を右へずらして描く。
                bgPaint.color = displayed.colors.defaultBackground
                nc.drawRect(0f, 0f, canvasWPx, lineHeight * rows, bgPaint)
                nc.withClip(0f, 0f, canvasWPx, canvasHPx) {
                    nc.withTranslation(x = hPadPx - scrollX.coerceIn(0f, maxScrollXPx)) {
                        // Preserve the recorded grid even if the keyboard or orientation has changed.
                        if (recorded != null) {
                            val fit = minOf(1f, (canvasWPx - 2 * hPadPx) / (cellW * recorded.cols),
                                canvasHPx / (lineHeight * recorded.rows)).coerceAtLeast(0f)
                            nc.scale(fit, fit)
                        }
                        drawBuffer(
                            nativeCanvas = nc,
                            emu = displayed,
                            textPaint = textPaint,
                            bgPaint = bgPaint,
                            handlePaint = handlePaint,
                            underlinePaint = underlinePaint,
                            cellW = cellW,
                            lineHeight = lineHeight,
                            baselineOffset = baselineOffset,
                            canvasRows = recorded?.rows ?: rows,
                            canvasCols = recorded?.cols ?: contentCols,
                            scrollOffset = if (recorded == null) scrollOffset else 0,
                            selection = selection,
                            composingText = composingText,
                            searchMatches = searchMatches,
                            currentMatch = currentMatch
                        )
                    }
                }
            }
        }
    }
}

/**
 * セル (col) の描画文字列を返す。BMP 外 (絵文字 / CJK Ext) は高サロゲートを左セルに、
 * 低サロゲートを右セル (wideCont) に分けて持つため、結合して 1 グリフとして渡す。
 * 孤立した高サロゲートを単独で drawText すると豆腐/? になるのを防ぐ。
 */
private fun glyphAt(row: TerminalRow, col: Int): String {
    val ch = row.getCell(col).char
    if (ch.isHighSurrogate() && col + 1 < row.columns) {
        val next = row.getCell(col + 1)
        if (next.wideCont && next.char.isLowSurrogate()) return "$ch${next.char}"
    }
    return ch.toString()
}

internal const val H_PAD_DP = 4f  // 端末描画の左右余白 (dp)
private const val SELECTION_OVERLAY_ARGB: Int = 0x6622C55E.toInt() // ZtsGreen translucent
private const val HANDLE_FILL_ARGB: Int = 0xFF22C55E.toInt()
private const val HANDLE_BORDER_ARGB: Int = 0xFF0A0A0A.toInt()
private const val PREEDIT_BG_ARGB: Int = 0x3322C55E // 変換中プリエディットの背景 (薄緑)
private const val PREEDIT_FOCUS_BG_ARGB: Int = 0x9922C55E.toInt() // そのうち注目している文節 (濃い緑)
private const val SEARCH_MATCH_ARGB: Int = 0x66FFD54F.toInt()   // 検索ヒット (薄い琥珀)
private const val SEARCH_CURRENT_ARGB: Int = 0xCCFF9800.toInt() // 現在ヒット (濃いオレンジ)

/**
 * 画面の中身 ([emu]) を描く。タブの描画のほか、再生用の記録を動画にするとき ([com.zerotoship.z2term.core.CastVideo]、
 * 1.2.77) も同じ描き方を使う (1.2.76 まではタブ (TerminalSession) を受け取っていたが、使うのはエミュレータだけだった)。
 */
internal fun drawBuffer(
    nativeCanvas: android.graphics.Canvas,
    emu: com.zerotoship.z2term.emulator.TerminalEmulator,
    textPaint: Paint,
    bgPaint: Paint,
    handlePaint: Paint,
    underlinePaint: Paint,
    cellW: Float,
    lineHeight: Float,
    baselineOffset: Float,
    canvasRows: Int,
    canvasCols: Int,
    scrollOffset: Int,
    selection: TerminalSelection?,
    composingText: CharSequence = "",
    searchMatches: List<SearchMatch> = emptyList(),
    currentMatch: SearchMatch? = null
): Unit = synchronized(emu.buffer) {
    // The reader must see one complete update: scrollback eviction/insertion and screen
    // shifting are a single transaction shared with processBytes and resize.

    val buf = emu.buffer
    val colors = emu.colors
    // 検索ヒットを行ごとに引けるようにしておく (可視行ループでの線形走査を避ける)。
    val matchesByRow: Map<Int, List<SearchMatch>> =
        if (searchMatches.isEmpty()) emptyMap() else searchMatches.groupBy { it.absRow }

    // 全面を default 背景でクリア
    bgPaint.color = colors.defaultBackground
    nativeCanvas.drawRect(
        0f, 0f,
        cellW * canvasCols, lineHeight * canvasRows,
        bgPaint
    )

    val cursorAbsRow = buf.scrollbackSize + emu.cursorRow
    // 下端 (張り付き = scrollOffset 0) の絶対行。表示行数 canvasRows を基準にして
    // 画面いっぱいに敷き詰める。scrollOffset 分だけここから上へずらす。
    //   旧実装は scrollOffset>0 のとき buf.rows を基準にしていたため、初回オープンで
    //   buf.rows (emulator) と canvasRows (表示) が未同期の間、scrollOffset 0→1 の瞬間に
    //   (buf.rows - canvasRows) 行ぶん下端が飛び、キーボードとの間に隙間が出ていた。
    //   両者を canvasRows に一本化し、resize 同期前でも自己整合させる (飛び/隙間を根治)。
    val bottomAtRest = cursorAbsRow.coerceAtLeast(buf.scrollbackSize + canvasRows - 1)
    // 履歴が消えてから出し直されるまでの間は、位置が履歴より大きいことがある (TerminalSession の reprinting)。
    // 描くときだけ履歴の量で抑え、空の行を見せない (位置そのものは保つ)。
    val bottomAbsRow = bottomAtRest - scrollOffset.coerceIn(0, buf.scrollbackSize)
    val topAbsRow = bottomAbsRow - canvasRows + 1

    val totalRows = buf.totalRows

    for (i in 0 until canvasRows) {
        val abs = topAbsRow + i
        if (abs < 0 || abs >= totalRows) continue
        val row = buf.getRow(abs)
        val y = i * lineHeight
        val rowBottom = (i + 1) * lineHeight  // 次の行の y と同じ式にして、丸め誤差でも境目をずらさない
        val baseline = y + baselineOffset
        val rowCols = minOf(row.columns, canvasCols)

        // --- Pass 1: 背景 (セル毎、default 背景はスキップ) ---
        var c = 0
        while (c < rowCols) {
            val cell = row.getCell(c)
            if (cell.wideCont) { c++; continue }
            val isWide = c + 1 < rowCols && row.getCell(c + 1).wideCont
            val span = if (isWide) 2 else 1
            val flags = cell.fgAttr and SgrAttribute.FLAG_INVERSE
            val inverse = flags != 0
            val fgArgb = resolveColor(colors, cell.fgAttr, isFg = true)
            val bgArgb = resolveColor(colors, cell.bgAttr, isFg = false)
            val drawBg = if (inverse) fgArgb else bgArgb
            if (drawBg != colors.defaultBackground) {
                bgPaint.color = drawBg
                nativeCanvas.drawRect(c * cellW, y, (c + span) * cellW, rowBottom, bgPaint)
            }
            c += span
        }

        // --- Pass 2: 選択ハイライト (半透明) ---
        if (selection != null && selection.contains(abs)) {
            val (from, to) = selection.colRangeFor(abs, rowCols)
            if (from < to) {
                bgPaint.color = SELECTION_OVERLAY_ARGB
                nativeCanvas.drawRect(from * cellW, y, to * cellW, rowBottom, bgPaint)
            }
        }

        // --- Pass 2.5: 検索ヒットのハイライト (現在ヒットは濃色、他は薄色) ---
        // 文字描画 (Pass 3) より前に塗るので、文字はハイライトの上に読める。
        matchesByRow[abs]?.forEach { m ->
            val from = m.colStart.coerceIn(0, canvasCols)
            val to = m.colEnd.coerceIn(0, canvasCols)
            if (from < to) {
                val isCurrent = currentMatch != null &&
                    m.absRow == currentMatch.absRow &&
                    m.colStart == currentMatch.colStart
                bgPaint.color = if (isCurrent) SEARCH_CURRENT_ARGB else SEARCH_MATCH_ARGB
                nativeCanvas.drawRect(from * cellW, y, to * cellW, rowBottom, bgPaint)
            }
        }

        // URL / OSC8 リンクのセル (下線でタップ可能と分かるように)。
        val linkMarks = UrlFinder.linkedColumns(buf, abs, rowCols)

        // --- Pass 2.7: 画像 (Kitty graphics 等) のうち z<0 をテキスト下層として描画 ---
        // anchor 行の images から zIndex < 0 のものだけを追加順に描画する。 これによって
        // 文字を画像の「上に」読みやすく重ねる表現 (字幕付きサムネ等) ができる。 z>=0 は
        // 後段 Pass 3.5 でテキストの上に重ねる。
        if (row.images.isNotEmpty()) {
            for (img in row.images) {
                if (img.zIndex >= 0) continue
                drawImagePlacement(nativeCanvas, img, buf, y, cellW, lineHeight)
            }
        }
        // Kitty Unicode placeholder (U=1) のタイル描画 — z<0 のみここで。
        drawPlaceholderTiles(nativeCanvas, buf, row, y, cellW, lineHeight, rowCols, onlyNegativeZ = true)

        // --- Pass 3: 文字 + 下線/取り消し線 (セル単位 drawText でグリッド吸着) ---
        c = 0
        while (c < rowCols) {
            val cell = row.getCell(c)
            if (cell.wideCont) { c++; continue }
            val isWide = c + 1 < rowCols && row.getCell(c + 1).wideCont
            val span = if (isWide) 2 else 1
            val flags = cell.fgAttr and (
                SgrAttribute.FLAG_BOLD or
                    SgrAttribute.FLAG_UNDERLINE or
                    SgrAttribute.FLAG_INVERSE or
                    SgrAttribute.FLAG_STRIKE
                )
            val inverse = (flags and SgrAttribute.FLAG_INVERSE) != 0
            val fgArgb = resolveColor(colors, cell.fgAttr, isFg = true)
            val bgArgb = resolveColor(colors, cell.bgAttr, isFg = false)
            val drawFg = if (inverse) bgArgb else fgArgb

            if (cell.char != ' ') {
                textPaint.color = drawFg
                textPaint.isFakeBoldText = (flags and SgrAttribute.FLAG_BOLD) != 0
                nativeCanvas.drawText(glyphAt(row, c), c * cellW, baseline, textPaint)
            }
            val isLinkCell = linkMarks != null && c < linkMarks.size && linkMarks[c]
            if ((flags and SgrAttribute.FLAG_UNDERLINE) != 0 || isLinkCell) {
                underlinePaint.color = drawFg
                val uy = y + lineHeight - underlinePaint.strokeWidth
                nativeCanvas.drawLine(c * cellW, uy, (c + span) * cellW, uy, underlinePaint)
            }
            if ((flags and SgrAttribute.FLAG_STRIKE) != 0) {
                underlinePaint.color = drawFg
                val sy = y + lineHeight * 0.55f
                nativeCanvas.drawLine(c * cellW, sy, (c + span) * cellW, sy, underlinePaint)
            }
            c += span
        }

        // --- Pass 3.5: 画像 (Kitty graphics 等) のうち z>=0 をテキスト上層として描画 ---
        // アイコン重ね・吹き出し風 placement など、文字の前面に出したいケースを表現する。
        if (row.images.isNotEmpty()) {
            for (img in row.images) {
                if (img.zIndex < 0) continue
                drawImagePlacement(nativeCanvas, img, buf, y, cellW, lineHeight)
            }
        }
        // Kitty Unicode placeholder (U=1) のタイル描画 — z>=0 のみここで。
        drawPlaceholderTiles(nativeCanvas, buf, row, y, cellW, lineHeight, rowCols, onlyNegativeZ = false)
    }

    // --- カーソル (選択中・変換中は描かない: 変換中はプリエディットが位置を示す) ---
    if (emu.cursorVisible && selection == null && composingText.isEmpty()) {
        val absCursorRow = buf.scrollbackSize + emu.cursorRow
        val canvasRow = absCursorRow - topAbsRow
        if (canvasRow in 0 until canvasRows && emu.cursorCol in 0 until canvasCols) {
            val y = canvasRow * lineHeight
            val cx = emu.cursorCol * cellW
            val row = buf.getRow(absCursorRow)
            val cellW2 = run {
                val isWide = emu.cursorCol + 1 < row.columns && row.getCell(emu.cursorCol + 1).wideCont
                if (isWide) cellW * 2f else cellW
            }
            bgPaint.color = colors.cursorColor
            nativeCanvas.drawRect(cx, y, cx + cellW2, y + lineHeight, bgPaint)
            if (emu.cursorCol < row.columns) {
                val cell = row.getCell(emu.cursorCol)
                if (cell.char != ' ' || cell.wideCont) {
                    textPaint.color = colors.defaultBackground
                    textPaint.isFakeBoldText = false
                    nativeCanvas.drawText(
                        glyphAt(row, emu.cursorCol),
                        cx, y + baselineOffset, textPaint
                    )
                }
            }
        }
    }

    // --- 変換中プリエディット (確定前の文字をカーソル位置に下線付きで重ねる) ---
    // 最新画面表示中 (scrollOffset==0) のみ。確定したら PTY へ書き込まれ通常文字になる。
    if (composingText.isNotEmpty() && scrollOffset == 0) {
        val absCursorRow = buf.scrollbackSize + emu.cursorRow
        var canvasRow = absCursorRow - topAbsRow
        var col = emu.cursorCol
        // 注目している文節 (入力メソッドが背景色を付けて送ってくる・1.2.210)。
        val focused = (composingText as? android.text.Spanned)?.let { sp ->
            sp.getSpans(0, sp.length, android.text.style.BackgroundColorSpan::class.java).firstOrNull()
                ?.let { sp.getSpanStart(it) until sp.getSpanEnd(it) }
        } ?: IntRange.EMPTY
        for ((index, ch) in composingText.withIndex()) {
            val span = if (ch.code < 0x80) 1 else 2  // かなになる前のローマ字は 1 セル、全角は 2 セル
            if (col + span > canvasCols) { col = 0; canvasRow++ }
            if (canvasRow !in 0 until canvasRows) break
            val x = col * cellW
            val y = canvasRow * lineHeight
            bgPaint.color = if (index in focused) PREEDIT_FOCUS_BG_ARGB else PREEDIT_BG_ARGB
            nativeCanvas.drawRect(x, y, x + span * cellW, y + lineHeight, bgPaint)
            textPaint.color = colors.defaultForeground
            textPaint.isFakeBoldText = false
            nativeCanvas.drawText(ch.toString(), x, y + baselineOffset, textPaint)
            underlinePaint.color = colors.defaultForeground
            val uy = y + lineHeight - underlinePaint.strokeWidth
            nativeCanvas.drawLine(x, uy, x + span * cellW, uy, underlinePaint)
            col += span
        }
    }

    // --- 選択ハンドル (start, end の cell 角に小さな円を描く) ---
    if (selection != null) {
        val handleRadius = lineHeight * 0.5f
        val borderWidth = (lineHeight * 0.07f).coerceAtLeast(1.5f)
        val startCanvasRow = selection.startAbsRow - topAbsRow
        if (startCanvasRow in 0 until canvasRows) {
            val sx = selection.startCol * cellW
            val sy = startCanvasRow * lineHeight + lineHeight
            drawHandle(nativeCanvas, handlePaint, sx, sy, handleRadius, borderWidth)
        }
        val endCanvasRow = selection.endAbsRow - topAbsRow
        if (endCanvasRow in 0 until canvasRows) {
            val ex = (selection.endCol + 1) * cellW
            val ey = endCanvasRow * lineHeight + lineHeight
            drawHandle(nativeCanvas, handlePaint, ex, ey, handleRadius, borderWidth)
        }
    }
}

/**
 * 1 つの [com.zerotoship.z2term.emulator.TerminalImage] を anchor 行の
 * 矩形 (`col`, `widthCells`, `heightCells`) にあわせて Canvas に伸縮描画する。
 * Pass 2.7 (z<0) と Pass 3.5 (z>=0) の両方から呼ばれる。
 *
 * Animation 対応: [img.imageId] が animation を持っているなら現在 frame の bitmap を引いて
 * 差し替える。 placement 登録時の bitmap (`img.bitmap`) は frame 0 を含む source なので、
 * 引けなかった場合 (imageId=0 / 未登録) はそのまま使う。
 */
private fun drawImagePlacement(
    canvas: android.graphics.Canvas,
    img: com.zerotoship.z2term.emulator.TerminalImage,
    buf: com.zerotoship.z2term.emulator.TerminalBuffer,
    y: Float,
    cellW: Float,
    lineHeight: Float
) {
    val bitmap = buf.currentBitmap(img.imageId) ?: img.bitmap
    val left = img.col * cellW
    val top = y
    val right = (img.col + img.widthCells) * cellW
    val bottom = y + img.heightCells * lineHeight
    canvas.drawBitmap(
        bitmap,
        null,
        android.graphics.RectF(left, top, right, bottom),
        null
    )
}

/**
 * Kitty Unicode placeholder (`U+10EEEE` + diacritic でタイル位置を指定するセル) を
 * 1 セル幅で描画する。 行内のセルを走査し、 [com.zerotoship.z2term.emulator.PlaceholderRef]
 * を持つセルそれぞれについて、 buffer に登録された virtual placement spec から
 * 元 bitmap を引き、 (srcCol / widthCells, srcRow / heightCells) の領域を 1 セル矩形へ
 * srcRect→dstRect で切り出し描画する。
 *
 * [onlyNegativeZ] で z<0 / z>=0 のフィルタを受ける (テキストの下層 / 上層を分ける呼び分け)。
 * Spec が未登録 (= まだ APC で送られていない / 削除済) の placeholder セルは描画スキップ
 * (TUI が再送/差し替えするまで空のまま)。
 */
private fun drawPlaceholderTiles(
    canvas: android.graphics.Canvas,
    buf: com.zerotoship.z2term.emulator.TerminalBuffer,
    row: TerminalRow,
    y: Float,
    cellW: Float,
    lineHeight: Float,
    rowCols: Int,
    onlyNegativeZ: Boolean
) {
    var c = 0
    while (c < rowCols) {
        val cell = row.getCell(c)
        val ref = cell.placeholder
        if (ref == null) { c++; continue }
        val spec = buf.getVirtualPlacement(ref.imageId)
        if (spec == null) { c++; continue }
        val negativeZ = spec.zIndex < 0
        if (onlyNegativeZ != negativeZ) { c++; continue }
        // Animation 中なら現在 frame の bitmap を引いて差し替える。 引けなければ spec.bitmap
        // (= 登録時の source) を使う。
        val bm = buf.currentBitmap(ref.imageId) ?: spec.bitmap
        val gridW = spec.widthCells.coerceAtLeast(1)
        val gridH = spec.heightCells.coerceAtLeast(1)
        val srcRow = ref.srcRow.coerceIn(0, gridH - 1)
        val srcCol = ref.srcCol.coerceIn(0, gridW - 1)
        val tileWpx = bm.width.toFloat() / gridW
        val tileHpx = bm.height.toFloat() / gridH
        val srcLeft = (srcCol * tileWpx).toInt().coerceAtMost(bm.width - 1).coerceAtLeast(0)
        val srcTop = (srcRow * tileHpx).toInt().coerceAtMost(bm.height - 1).coerceAtLeast(0)
        val srcRight = ((srcCol + 1) * tileWpx).toInt().coerceAtMost(bm.width).coerceAtLeast(srcLeft + 1)
        val srcBottom = ((srcRow + 1) * tileHpx).toInt().coerceAtMost(bm.height).coerceAtLeast(srcTop + 1)
        val srcRect = android.graphics.Rect(srcLeft, srcTop, srcRight, srcBottom)
        val dstRect = android.graphics.RectF(c * cellW, y, (c + 1) * cellW, y + lineHeight)
        canvas.drawBitmap(bm, srcRect, dstRect, null)
        c++
    }
}

private fun drawHandle(
    canvas: android.graphics.Canvas,
    paint: Paint,
    cx: Float,
    cy: Float,
    radius: Float,
    borderWidth: Float
) {
    paint.style = Paint.Style.FILL
    paint.color = HANDLE_FILL_ARGB
    canvas.drawCircle(cx, cy, radius, paint)
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = borderWidth
    paint.color = HANDLE_BORDER_ARGB
    canvas.drawCircle(cx, cy, radius, paint)
    paint.style = Paint.Style.FILL
}

private fun resolveColor(colors: TerminalColors, attr: Int, isFg: Boolean): Int {
    return when {
        SgrAttribute.isDefault(attr) ->
            if (isFg) colors.defaultForeground else colors.defaultBackground
        SgrAttribute.isIndexed(attr) ->
            colors.getColor(SgrAttribute.getIndex(attr))
        SgrAttribute.isRgb(attr) ->
            0xFF000000.toInt() or (attr and SgrAttribute.COLOR_MASK)
        else ->
            if (isFg) colors.defaultForeground else colors.defaultBackground
    }
}
