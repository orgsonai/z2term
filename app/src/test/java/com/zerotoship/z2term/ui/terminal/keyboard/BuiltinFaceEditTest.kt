package com.zerotoship.z2term.ui.terminal.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 内蔵面をそのまま編集する (1.2.62)。保存の束の形は変えず、内蔵面の id のまま持つ。 */
class BuiltinFaceEditTest {

    private fun edited(id: String): KeyLayout {
        val template = builtinFaceTemplate(id)!!
        val row = template.rows.last()
        return template.copy(rows = template.rows.dropLast(1) + row.copy(slots = row.slots.dropLast(1)))
    }

    @Test fun everyBuiltinFaceHasATemplateThatStartsAtItsDefault() {
        for (id in KeyboardFaceEntry.BUILTIN_IDS) {
            val template = builtinFaceTemplate(id)
            assertNotNull(id, template)
            assertEquals(id, template!!.id)
            assertTrue("$id の雛形はデフォルトと同じ", template.matchesDefaults())
        }
        assertNull(builtinFaceTemplate("layout1"))
    }

    @Test fun templatesKeepTheFaceOfTheBuiltin() {
        assertEquals(KeyboardFace.KANA.id, builtinFaceTemplate(KeyboardFaceEntry.BUILTIN_KANA_ID)!!.faceId)
        assertEquals(KeyboardFace.NUMBER.id, builtinFaceTemplate(KeyboardFaceEntry.BUILTIN_NUMBER_ID)!!.faceId)
        assertEquals(KeyboardFace.ROMAJI.id, builtinFaceTemplate(KeyboardFaceEntry.BUILTIN_ROMAJI_ID)!!.faceId)
        assertEquals(KeyboardStyle.COMPACT.id, builtinFaceTemplate(KeyboardFaceEntry.BUILTIN_ASCII_SIMPLE_ID)!!.styleId)
    }

    @Test fun anEditIsNotTheDefaultAndRestoringMakesItTheDefaultAgain() {
        val layout = edited(KeyboardFaceEntry.BUILTIN_ASCII_ID)
        assertFalse(layout.matchesDefaults())
        assertTrue(layout.restoreDefaults().matchesDefaults())
        // JSON で保存して読み直しても同じ判定になる (幅の小数で食い違わない)。
        val reread = KeyLayoutCodec.decode(KeyLayoutCodec.encode(layout.restoreDefaults()))!!
        assertTrue(reread.matchesDefaults())
    }

    /** アプリの更新で内蔵の配列が変わっても、「デフォルトに戻す」は今の版の内蔵の配列に戻す。 */
    @Test fun defaultsFollowTheCurrentBuiltin() {
        val old = edited(KeyboardFaceEntry.BUILTIN_NUMBER_ID).let { it.copy(defaultRows = it.rows, defaultName = "old") }
        val refreshed = old.withBuiltinDefaults()
        val template = builtinFaceTemplate(KeyboardFaceEntry.BUILTIN_NUMBER_ID)!!
        assertEquals(template.defaultRows, refreshed.defaultRows)
        assertEquals(template.defaultName, refreshed.defaultName)
        assertEquals(old.rows, refreshed.rows)
        // 内蔵面でない配列はそのまま。
        val custom = old.copy(id = "layout1")
        assertEquals(custom, custom.withBuiltinDefaults())
    }

    @Test fun anEditedBuiltinStaysInItsPlaceAndIsNotListedAsCustom() {
        val kana = edited(KeyboardFaceEntry.BUILTIN_KANA_ID)
        val mine = builtinFaceTemplate(KeyboardFaceEntry.BUILTIN_ASCII_ID)!!.copy(id = "layout1", name = "mine")
        val entries = KeyboardFaceConfig.allEntries(null, listOf(kana, mine))
        assertEquals(1, entries.count { it.id == KeyboardFaceEntry.BUILTIN_KANA_ID })
        val entry = entries.first { it.id == KeyboardFaceEntry.BUILTIN_KANA_ID }
        assertTrue(entry.isEditedBuiltin)
        assertEquals(kana.rows, entry.customLayout!!.rows)
        assertEquals(KeyboardFace.KANA, entry.face)
        assertFalse(entries.any { it.id == KeyboardFaceEntry.customId(KeyboardFaceEntry.BUILTIN_KANA_ID) })
        assertTrue(entries.any { it.id == KeyboardFaceEntry.customId("layout1") && !it.isBuiltin })
        // 並びの保存値は内蔵面の id のまま。
        assertEquals(entries.map { it.id }, KeyboardFaceConfig.encodeOrder(entries).split(","))
    }

    @Test fun theSwitchKeyKeepsTheBuiltinLabelUntilRenamed() {
        val simple = builtinFaceTemplate(KeyboardFaceEntry.BUILTIN_ASCII_SIMPLE_ID)!!
        val entry = KeyboardFaceConfig.allEntries(null, listOf(simple)).first { it.id == KeyboardFaceEntry.BUILTIN_ASCII_SIMPLE_ID }
        assertEquals("ABC-S", entry.switchLabel)
        val renamed = KeyboardFaceConfig.allEntries(null, listOf(simple.copy(name = "Mine")))
            .first { it.id == KeyboardFaceEntry.BUILTIN_ASCII_SIMPLE_ID }
        assertEquals("Mine", renamed.switchLabel)
    }

    @Test fun theOldFaceNameStillFindsAnEditedBuiltin() {
        val entries = KeyboardFaceConfig.allEntries(null, listOf(edited(KeyboardFaceEntry.BUILTIN_KANA_ID)))
        assertEquals(KeyboardFaceEntry.BUILTIN_KANA_ID, KeyboardFaceConfig.initialEntryId("kana", entries))
    }

    /** 複製した面は、どの段も元の配列と同じ幅で始まる (最下段の切替キーが細って矢印が太らない)。 */
    @Test fun templatesKeepEveryKeyWidthOfTheSource() {
        fun check(name: String, source: List<KeyRow>, copy: List<KeyRow>) =
            source.zip(copy).forEachIndexed { i, (a, b) ->
                assertEquals("$name row $i", a.slots.size, b.slots.size)
                a.weights().zip(b.weights()).forEach { (x, y) -> assertEquals("$name row $i", x, y, 0.001f) }
            }
        for (compact in listOf(false, true)) for (symbols in listOf(false, true)) {
            val source = asciiKeyLayout(compact = compact, hasFaceKey = true, symbols = symbols)
            check(source.id, source.rows, source.asTemplate("x", "x").rows)
        }
        for (symbols in listOf(false, true)) {
            val source = romajiKeyLayout(hasFaceKey = true, symbols = symbols)
            check(source.id, source.rows, source.asTemplate("x", "x").rows)
        }
    }

    /** かな面・数字面の両端の列は、内蔵の描画と同じ「端 0.7 : 中央 1」になる。 */
    @Test fun twelveKeyTemplatesKeepTheBuiltinEdgeRatio() {
        for (id in listOf(KeyboardFaceEntry.BUILTIN_KANA_ID, KeyboardFaceEntry.BUILTIN_NUMBER_ID)) {
            builtinFaceTemplate(id)!!.rows.forEach { row ->
                val w = row.weights()
                assertEquals(5, w.size)
                assertEquals(JP_EDGE_WEIGHT, w.first() / w[2], 0.001f)
                assertEquals(JP_EDGE_WEIGHT, w.last() / w[2], 0.001f)
            }
        }
    }
}
