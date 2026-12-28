package com.zerotoship.z2term.ui.terminal.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentConversionTest {

    private val words = mapOf(
        "きょうは" to listOf("今日は", "京は"),
        "きょう" to listOf("今日", "京", "強"),
        "いしゃに" to listOf("医者に", "慰謝に"),
        "はいしゃに" to listOf("歯医者に", "敗者に"),
        "いく" to listOf("行く", "逝く"),
    )

    private fun conversion(reading: String = "きょうはいしゃにいく") = SegmentConversion(
        reading = reading,
        split = { r ->
            when (r) {
                "きょうはいしゃにいく" -> listOf("きょうは" to "今日は", "いしゃに" to "医者に", "いく" to "行く")
                "はいしゃにいく" -> listOf("はいしゃに" to "歯医者に", "いく" to "行く")
                else -> emptyList()
            }
        },
        lookup = { r, _ -> words[r] ?: emptyList() },
    )

    @Test
    fun `押した時点で文全体が変換された形になる`() {
        val c = conversion()
        assertEquals("今日は医者に行く", c.text)
        assertEquals("今日は", c.text.substring(c.focusStart, c.focusEnd))
    }

    @Test
    fun `次の候補と前の候補で 注目している文節だけが替わる`() {
        val c = conversion()
        c.cycle(1)
        assertEquals("京は医者に行く", c.text)
        c.cycle(-1)
        assertEquals("今日は医者に行く", c.text)
        c.cycle(-1)  // 反対側へ回る
        assertEquals("キョウハ医者に行く", c.text)
    }

    @Test
    fun `文節を移っても 前の文節で選んだものは残る`() {
        val c = conversion()
        c.cycle(1)
        c.moveFocus(1)
        c.cycle(1)
        assertEquals("京は慰謝に行く", c.text)
        assertEquals("慰謝に", c.text.substring(c.focusStart, c.focusEnd))
        c.moveFocus(-1)
        assertEquals("京は", c.candidates[c.selected])
        c.moveFocus(-5)
        assertEquals(0, c.focus)
        c.moveFocus(9)
        assertEquals(2, c.focus)
    }

    @Test
    fun `区切りを縮めると 後ろが分け直される`() {
        val c = conversion()
        c.resize(-1)
        assertEquals("今日歯医者に行く", c.text)
        assertEquals(listOf("きょう", "はいしゃに", "いく"), c.segments.map { it.reading })
    }

    @Test
    fun `区切りは 1 文字より短くも 文の終わりより長くもならない`() {
        val c = conversion("いく")
        c.resize(1)
        assertEquals(listOf("いく"), c.segments.map { it.reading })
        c.resize(-1)
        c.resize(-1)
        assertEquals(listOf("い", "く"), c.segments.map { it.reading })
    }

    @Test
    fun `辞書に無い読みは そのまま残る`() {
        val c = conversion("ぬぽ")
        assertEquals("ぬぽ", c.text)
        assertEquals(listOf("ぬぽ", "ヌポ"), c.candidates)
    }

    @Test
    fun `カタカナにできる`() {
        val c = conversion()
        c.moveFocus(2)
        c.replaceFocused("イク")
        assertEquals("今日は医者にイク", c.text)
    }

    @Test
    fun `打ちかけを続けると変換は畳まれ 全文が確定する`() {
        val out = ArrayList<String>()
        val s = ComposingState(onCommit = { out.add(it) })
        "あいう".forEach { s.append(it) }
        s.startSegments()
        assertTrue(s.segments != null)
        s.append('え')
        assertNull(s.segments)
        s.moveCursorLeft()  // カーソルが途中でも、全部確定する
        s.commitAll()
        assertEquals(listOf("あいうえ"), out)
        assertEquals("", s.text)
        "か".forEach { s.append(it) }
        s.startSegments()
        s.segments!!.replaceFocused("蚊")
        s.commitAll()
        assertEquals("蚊", out.last())
        assertEquals("", s.text)
        assertNull(s.segments)
    }
}
