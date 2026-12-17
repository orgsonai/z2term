package com.zerotoship.z2term.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * GIF の書き出し (1.2.78)。書いた GIF をこのテストの中の小さな読み手で読み戻し、コマの絵 (前のコマに重ねた後) と
 * 長さが元どおりかを確かめる。雑音の絵で LZW の表が一杯になって最初からやり直す所も通す。
 */
class GifWriterTest {

    /** 0〜31 の値ごとに、1 色 5 ビットに丸めても重ならない色 (8 の倍数。色の表で元の色のまま残る)。 */
    private fun rgb(v: Int) = (0xff shl 24) or ((v * 8) shl 16) or (((31 - v) * 8) shl 8) or ((v * 5 % 32) * 8)

    @Test fun framesRoundTrip() {
        val w = 97; val h = 61
        val rnd = java.util.Random(1)
        val base = IntArray(w * h) { rgb(rnd.nextInt(32)) }      // 32 色の雑音
        val changed = base.copyOf().also { for (y in 10 until 20) for (x in 30 until 50) it[y * w + x] = rgb((x * y) % 7) }
        val same = changed.copyOf()
        val flat = IntArray(w * h) { rgb(5) }
        val builder = GifPalette.Builder()
        listOf(base, changed, flat).forEach { builder.add(it) }
        val palette = builder.build()
        val out = ByteArrayOutputStream()
        val gif = GifWriter(out, w, h, palette)
        gif.frame(0.0, base); gif.frame(0.1, changed); gif.frame(0.2, same); gif.frame(0.3, flat)
        gif.finish(1.3)

        val decoded = MiniGifReader(out.toByteArray())
        assertEquals(w, decoded.width); assertEquals(h, decoded.height)
        assertEquals(listOf(10, 20, 100), decoded.delays)       // 変わらないコマは飛ばし、前のコマを長く
        val expected = listOf(base, changed, flat)
        for ((i, frame) in expected.withIndex()) assertArrayEquals("frame $i", frame, decoded.frames[i])
        // 1/30 秒ずつ 30 コマ: コマごとに丸めると 3/100 秒 × 30 = 0.9 秒になる。始めからの時刻で丸めれば 1 秒ちょうど
        val many = ByteArrayOutputStream()
        val g2 = GifWriter(many, w, h, palette)
        for (i in 0 until 30) g2.frame(i / 30.0, if (i % 2 == 0) base else flat)
        g2.finish(1.0)
        val d2 = MiniGifReader(many.toByteArray()).delays
        assertEquals(30, d2.size)
        assertEquals(100, d2.sum())
    }

    /** テスト用の読み手。全体の色の表・前のコマを残す・LZW だけを読む。 */
    private class MiniGifReader(bytes: ByteArray) {
        val width: Int; val height: Int
        val frames = ArrayList<IntArray>(); val delays = ArrayList<Int>()
        private var p = 0
        private val b = bytes
        private fun u8() = b[p++].toInt() and 0xff
        private fun u16() = u8() or (u8() shl 8)

        init {
            p = 6
            width = u16(); height = u16()
            val packed = u8(); u8(); u8()
            val size = 2 shl (packed and 7)
            val table = IntArray(size) { (0xff shl 24) or (u8() shl 16) or (u8() shl 8) or u8() }
            val canvas = IntArray(width * height)
            var delay = 0
            loop@ while (p < b.size) {
                when (u8()) {
                    0x21 -> {
                        val label = u8()
                        if (label == 0xF9) { u8(); u8(); delay = u16(); u8(); u8() }
                        else { while (true) { val n = u8(); if (n == 0) break; p += n } }
                    }
                    0x2C -> {
                        val left = u16(); val top = u16(); val w = u16(); val h = u16(); u8()
                        val min = u8()
                        val data = ByteArrayOutputStream()
                        while (true) { val n = u8(); if (n == 0) break; data.write(b, p, n); p += n }
                        val px = lzw(data.toByteArray(), min, w * h)
                        for (y in 0 until h) for (x in 0 until w) canvas[(top + y) * width + left + x] = table[px[y * w + x]]
                        frames += canvas.copyOf(); delays += delay
                    }
                    0x3B -> break@loop
                }
            }
        }

        private fun lzw(data: ByteArray, min: Int, count: Int): IntArray {
            val clear = 1 shl min; val end = clear + 1
            val out = IntArray(count); var o = 0
            var size = min + 1; var bit = 0
            val prefix = IntArray(4096); val suffix = IntArray(4096); val len = IntArray(4096)
            for (i in 0 until clear) { suffix[i] = i; len[i] = 1; prefix[i] = -1 }
            var next = end + 1; var prev = -1
            fun read(): Int {
                var v = 0
                for (i in 0 until size) { val byte = data[(bit + i) / 8].toInt(); if (((byte shr ((bit + i) % 8)) and 1) == 1) v = v or (1 shl i) }
                bit += size; return v
            }
            fun emit(code: Int) {
                val n = len[code]; var c = code
                for (i in n - 1 downTo 0) { out[o + i] = suffix[c]; c = prefix[c] }
                o += n
            }
            fun first(code: Int): Int { var c = code; while (prefix[c] >= 0) c = prefix[c]; return suffix[c] }
            while (o < count) {
                val code = read()
                if (code == clear) { size = min + 1; next = end + 1; prev = -1; continue }
                if (code == end) break
                if (prev < 0) { emit(code); prev = code; continue }
                val k = if (code < next) first(code) else first(prev)
                if (next < 4096) { prefix[next] = prev; suffix[next] = k; len[next] = len[prev] + 1; next++ }
                emit(code)
                if (next == (1 shl size) && size < 12) size++
                prev = code
            }
            return out
        }
    }
}
