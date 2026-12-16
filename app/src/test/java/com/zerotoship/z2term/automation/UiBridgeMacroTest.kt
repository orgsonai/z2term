package com.zerotoship.z2term.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** `z2-ui run` の前にマクロの中身を調べる ([UiBridgeMacro.plan]、1.2.69)。 */
class UiBridgeMacroTest {
    private val screen = ActionDefinition.Screen(1080, 2400, 0)
    private fun plan(vararg macros: Pair<String, String>): UiBridgeMacro.Plan {
        val texts = macros.toMap()
        return UiBridgeMacro.plan(ActionProgram.load(macros.first().first, emptyList()) { name ->
            ActionDefinition.parse("version=2\nscreen=current\n" + texts.getValue(name), screen)
        })
    }

    @Test fun findsAppsIrreversibleButtonsAndUncheckablePresses() {
        val p = plan("main" to """
            launch org.example.app
            click text=次へ
            click text=送信
            tap px 100 200
            swipe px 100 200 300 400 300
        """.trimIndent())
        assertEquals(setOf("org.example.app"), p.packages)
        assertEquals(listOf("click text=送信"), p.irreversible)
        assertEquals(1, p.unverifiable.size)
    }

    @Test fun looksIntoCalledMacrosAndBlocks() {
        val p = plan("main" to "repeat 2\ncall sub\nend", "sub" to "click text=OK\nenter")
        assertTrue(p.irreversible.any { "OK" in it })
        assertTrue("enter" in p.unverifiable)
    }

    @Test fun aPlainMacroNeedsNoQuestion() {
        val p = plan("main" to "click text=検索\nwait 500\nswipe px 1 2 3 4 300")
        assertTrue(p.irreversible.isEmpty())
        assertTrue(p.unverifiable.isEmpty())
        assertFalse(p.packages.isNotEmpty() && "current" in p.packages)
    }
}
