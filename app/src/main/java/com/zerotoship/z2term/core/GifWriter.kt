package com.zerotoship.z2term.core

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * GIF (GIF89a・アニメーション) を書く (1.2.78・利用者の要望)。Android に GIF を作る仕組みが無いので自前で書く
 * (外のライブラリは使わない。ライセンスの追加なし)。Android 非依存 (`GifWriterTest` で読み戻して確かめる)。
 *
 * - 色は全部のコマで共通の 256 色 ([GifPalette])。端末の画面は文字の色と背景の色、その間の中間の色
 *   (文字の縁) がほとんどなので、共通の色で足りる。
 * - 2 コマ目からは、前のコマと違う四角だけを書く (端末は一部だけ変わることが多いので小さくなる)。
 *   前のコマは残す (disposal = 1)。変わった所が無いコマは書かず、前のコマを長く見せる。
 * - 1 コマの長さは 1/100 秒単位 (最短 2。それより短いとブラウザが 1/10 秒に延ばすため)。最後まで来たら繰り返す。
 *   丸めはコマごとではなく、始めからの時刻で行う (誤差がたまらないので、全体の長さが終わりの時刻と合う。1.2.84)。
 * - 画素の圧縮は GIF の LZW (12 ビットまで、表が一杯になったら最初から)。
 */
internal class GifWriter(private val out: OutputStream, private val width: Int, private val height: Int,
    private val palette: GifPalette) {
    private var shown: ByteArray? = null
    private var pending: Pending? = null
    /** ここまでに書いたコマの長さの合計 (1/100 秒)。 */
    private var writtenCs = 0L

    private class Pending(val time: Double, val left: Int, val top: Int, val w: Int, val h: Int, val pixels: ByteArray)

    init {
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        short(width); short(height)
        out.write(0xF7)                       // 全体の色の表あり・256 色
        out.write(0); out.write(0)            // 背景の番号・画素の縦横比
        val table = palette.colors
        for (i in 0 until 256) {
            val c = if (i < table.size) table[i] else 0
            out.write((c shr 16) and 0xff); out.write((c shr 8) and 0xff); out.write(c and 0xff)
        }
        // 繰り返し (NETSCAPE2.0、0 = ずっと)
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B) + "NETSCAPE2.0".toByteArray(Charsets.US_ASCII) +
            byteArrayOf(0x03, 0x01, 0x00, 0x00, 0x00))
    }

    /** [time] 秒 (0 始まり) の画面 ([argb]、width×height) を 1 コマ足す。 */
    fun frame(time: Double, argb: IntArray) {
        val idx = ByteArray(width * height)
        for (i in idx.indices) idx[i] = palette.index(argb[i])
        val prev = shown
        var left = 0; var top = 0; var right = width - 1; var bottom = height - 1
        if (prev != null) {
            left = width; top = height; right = -1; bottom = -1
            for (y in 0 until height) {
                val row = y * width
                for (x in 0 until width) if (idx[row + x] != prev[row + x]) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    bottom = y
                }
            }
            if (right < 0) return             // 変わった所が無い: 前のコマを長く見せる
        }
        val w = right - left + 1
        val h = bottom - top + 1
        val sub = ByteArray(w * h)
        for (y in 0 until h) System.arraycopy(idx, (top + y) * width + left, sub, y * w, w)
        pending?.let { write(it, time) }
        pending = Pending(time, left, top, w, h, sub)
        shown = idx
    }

    /** 終わり。最後のコマを [endTime] 秒まで見せて閉じる (out は閉じない)。 */
    fun finish(endTime: Double) {
        pending?.let { write(it, endTime) }
        pending = null
        out.write(0x3B)
        out.flush()
    }

    /** [f] を、次のコマの時刻 [until] 秒まで見せるコマとして書く。 */
    private fun write(f: Pending, until: Double) {
        val delay = (Math.round(until * 100) - writtenCs).toInt().coerceIn(2, 65535)
        writtenCs += delay
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 0x04, 0x04))   // 描画の制御: 前のコマを残す
        short(delay)
        out.write(0); out.write(0)
        out.write(0x2C)
        short(f.left); short(f.top); short(f.w); short(f.h)
        out.write(0)
        out.write(8)                                               // LZW の最小の符号の長さ
        GifLzw.encode(f.pixels, out)
    }

    private fun short(v: Int) { out.write(v and 0xff); out.write((v shr 8) and 0xff) }
}

/** GIF の LZW (8 ビットの画素・符号は 9〜12 ビット)。並びは GIF の仕様どおり (下位ビットから)。 */
internal object GifLzw {
    private const val CLEAR = 256
    private const val END = 257
    private const val MAX_CODES = 4096
    /** (前の符号 << 8 | 画素) → 符号 + 1。4 MB あるのでコマごとに作らず使い回す (書き出しは 1 本ずつ)。 */
    private val table = IntArray(1 shl 20)

    @Synchronized
    fun encode(pixels: ByteArray, out: OutputStream) {
        val blocks = SubBlocks(out)
        if (pixels.isEmpty()) { blocks.bits(CLEAR, 9); blocks.bits(END, 9); blocks.finish(); return }
        table.fill(0)
        var codeSize = 9
        var maxCode = (1 shl codeSize) - 1
        var next = 258
        var clearFlag = false
        fun output(code: Int) {
            blocks.bits(code, codeSize)
            if (next > maxCode || clearFlag) {
                if (clearFlag) { codeSize = 9; maxCode = (1 shl 9) - 1; clearFlag = false }
                else { codeSize++; maxCode = if (codeSize == 12) MAX_CODES else (1 shl codeSize) - 1 }
            }
        }
        output(CLEAR)
        var ent = pixels[0].toInt() and 0xff
        for (i in 1 until pixels.size) {
            val c = pixels[i].toInt() and 0xff
            val key = (ent shl 8) or c
            val found = table[key]
            if (found != 0) { ent = found - 1; continue }
            output(ent)
            ent = c
            if (next < MAX_CODES) {
                table[key] = next + 1
                next++
            } else {
                table.fill(0)
                next = 258
                clearFlag = true
                output(CLEAR)
            }
        }
        output(ent)
        output(END)
        blocks.finish()
    }

    /** ビットを詰めて 255 バイトずつの小分けで書く。最後に長さ 0 の小分け。 */
    private class SubBlocks(private val out: OutputStream) {
        private val block = ByteArrayOutputStream(255)
        private var acc = 0
        private var count = 0
        fun bits(code: Int, size: Int) {
            acc = acc or (code shl count)
            count += size
            while (count >= 8) { byte(acc and 0xff); acc = acc ushr 8; count -= 8 }
        }
        private fun byte(b: Int) {
            block.write(b)
            if (block.size() == 255) flushBlock()
        }
        private fun flushBlock() {
            if (block.size() == 0) return
            out.write(block.size()); block.writeTo(out); block.reset()
        }
        fun finish() {
            if (count > 0) { byte(acc and 0xff); acc = 0; count = 0 }
            flushBlock()
            out.write(0)
        }
    }
}

/**
 * 256 色の表 (1.2.78)。見本の画素の色の数を数え ([add])、メディアンカット (色の箱を、いちばん広がった色の向きに
 * 画素の数の真ん中で割っていく) で 256 色に分ける。色は 1 色 5 ビットに丸めた箱で数え、箱の中の本当の色の平均を使う
 * (背景のように大きい色は、ほぼそのままの色になる)。近い色の番号は 5 ビットの色ごとに覚えて速くする。
 */
internal class GifPalette private constructor(val colors: IntArray) {
    private val cache = ShortArray(1 shl 15) { -1 }

    fun index(argb: Int): Byte {
        val key = ((argb shr 9) and 0x7C00) or ((argb shr 6) and 0x03E0) or ((argb shr 3) and 0x001F)
        val hit = cache[key]
        if (hit >= 0) return hit.toByte()
        val r = (argb shr 16) and 0xff; val g = (argb shr 8) and 0xff; val b = argb and 0xff
        var best = 0
        var bestD = Int.MAX_VALUE
        for (i in colors.indices) {
            val c = colors[i]
            val dr = ((c shr 16) and 0xff) - r; val dg = ((c shr 8) and 0xff) - g; val db = (c and 0xff) - b
            val d = dr * dr * 3 + dg * dg * 4 + db * db * 2
            if (d < bestD) { bestD = d; best = i }
        }
        cache[key] = best.toShort()
        return best.toByte()
    }

    /** 見本の画素を数える。 */
    class Builder {
        private val count = LongArray(1 shl 15)
        private val sumR = LongArray(1 shl 15)
        private val sumG = LongArray(1 shl 15)
        private val sumB = LongArray(1 shl 15)

        /** [argb] の [step] 画素ごとに数える。 */
        fun add(argb: IntArray, step: Int = 1) {
            var i = 0
            while (i < argb.size) {
                val c = argb[i]
                val r = (c shr 16) and 0xff; val g = (c shr 8) and 0xff; val b = c and 0xff
                val key = ((r shr 3) shl 10) or ((g shr 3) shl 5) or (b shr 3)
                count[key]++; sumR[key] += r.toLong(); sumG[key] += g.toLong(); sumB[key] += b.toLong()
                i += step
            }
        }

        fun build(maxColors: Int = 256): GifPalette {
            val bins = (0 until (1 shl 15)).filter { count[it] > 0 }.toMutableList()
            if (bins.isEmpty()) return GifPalette(intArrayOf(0))
            val boxes = ArrayList<MutableList<Int>>()
            boxes += bins
            while (boxes.size < maxColors) {
                // 色の広がりがいちばん大きく、2 つ以上の箱を持つものを割る。
                var pick = -1; var pickRange = -1; var pickChannel = 0
                for ((i, box) in boxes.withIndex()) {
                    if (box.size < 2) continue
                    for (ch in 0..2) {
                        var lo = 31; var hi = 0
                        for (k in box) { val v = channel(k, ch); if (v < lo) lo = v; if (v > hi) hi = v }
                        if (hi - lo > pickRange) { pickRange = hi - lo; pick = i; pickChannel = ch }
                    }
                }
                if (pick < 0 || pickRange <= 0) break
                val box = boxes[pick]
                box.sortBy { channel(it, pickChannel) }
                val total = box.sumOf { count[it] }
                var acc = 0L
                var cut = 1
                for ((j, k) in box.withIndex()) {
                    acc += count[k]
                    if (acc * 2 >= total) { cut = (j + 1).coerceIn(1, box.size - 1); break }
                }
                boxes[pick] = box.subList(0, cut).toMutableList()
                boxes += box.subList(cut, box.size).toMutableList()
            }
            val colors = IntArray(boxes.size) { i ->
                val box = boxes[i]
                val n = box.sumOf { count[it] }.coerceAtLeast(1)
                val r = (box.sumOf { sumR[it] } / n).toInt(); val g = (box.sumOf { sumG[it] } / n).toInt(); val b = (box.sumOf { sumB[it] } / n).toInt()
                (0xff shl 24) or (r shl 16) or (g shl 8) or b
            }
            return GifPalette(colors)
        }

        private fun channel(key: Int, ch: Int) = when (ch) { 0 -> (key shr 10) and 31; 1 -> (key shr 5) and 31; else -> key and 31 }
    }
}
