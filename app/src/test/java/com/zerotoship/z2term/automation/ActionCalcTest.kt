package com.zerotoship.z2term.automation

import org.junit.Assert.*
import org.junit.Test

/** `calc 名前 = 式` (1.2.139)。 */
class ActionCalcTest {
    private fun calc(text: String, vars: Map<String, String> = emptyMap()) = ActionCalc.evaluate(ActionCalc.parse(text), vars)

    @Test fun fourOperationsInTheUsualOrder() {
        assertEquals("7", calc("1 + 2 * 3"))
        assertEquals("9", calc("(1 + 2) * 3"))
        assertEquals("1", calc("7 - 3 - 3"))            // 左から
        assertEquals("2", calc("12 / 3 / 2"))
        assertEquals("-5", calc("-\$a", mapOf("a" to "5")))
        assertEquals("3", calc("\$a - -\$b", mapOf("a" to "1", "b" to "2")))
        assertEquals("8", calc("+8"))
        assertEquals("-12", calc("-(3 * 4)"))
        assertEquals("332", calc("(\$w - 40)/3*5", mapOf("w" to "239.2")))
    }

    @Test fun decimalsAreExactAndDivisionRoundsAtSixPlaces() {
        assertEquals("0.3", calc("0.1 + 0.2"))
        assertEquals("3.333333", calc("10 / 3"))
        assertEquals("6.666667", calc("20 / 3"))
        assertEquals("2.5", calc("5 / 2"))
        assertEquals("0", calc("0.5 - 0.5"))
        assertEquals("1000", calc("10 * 100"))           // 1E+3 にしない
        assertEquals("0.007813", calc("1 / 128"))
        assertEquals("-0.25", calc("-1 / 4"))
    }

    @Test fun badExpressionsAreRefusedWhenParsed() {
        for (text in listOf("", "1 +", "(1 + 2", "1 + 2)", "1 ** 2", "x + 1", "$1x", "1 % 2", "sin(1)", "1 2", ".5", "(".repeat(40) + "1" + ")".repeat(40))) {
            assertThrows(text, IllegalArgumentException::class.java) { ActionCalc.parse(text) }
        }
    }

    @Test fun badValuesFailWhenEvaluated() {
        assertThrows(IllegalArgumentException::class.java) { calc("1 / 0") }
        assertThrows(IllegalArgumentException::class.java) { calc("1 / (\$a - 2)", mapOf("a" to "2")) }
        assertThrows(IllegalArgumentException::class.java) { calc("\$nope + 1") }
        assertThrows(IllegalArgumentException::class.java) { calc("\$a + 1", mapOf("a" to "abc")) }
        assertThrows(IllegalArgumentException::class.java) { calc("1000000 * 1000000 * 1000") }
    }

    @Test fun calcStepSetsTheVariableAndFeedsTaps() {
        val definition = ActionDefinition.parse("version=2\ntimeout=0\nscreen=1080x2400@0\nset w 1080\nset i 0\n" +
            "repeat 3\n  calc x = \$w / 6 + \$i * \$w / 3   # 列の真ん中\n  tap px \$x 1200\n  add i 1\nend\ncalc half=\$w/2")
        assertEquals(ActionDefinition.Step.Calc("x", "\$w / 6 + \$i * \$w / 3"),
            (definition.steps[2] as ActionDefinition.Step.Repeat).body[0])
        val tasks = mutableListOf<() -> Unit>()
        val engine = ActionExecution({ _, block -> tasks += block; val cancel: () -> Unit = {}; cancel })
        val sent = mutableListOf<ActionDefinition.Step>()
        var result: ActionExecution.Result? = null
        engine.start(definition, { step, done -> sent += step; done(null); null }, { _, _ -> }, { result = it },
            realize = { ActionDefinition.realize(it, engine.variables, definition.screen) })
        while (tasks.isNotEmpty()) tasks.removeAt(0)()
        assertEquals("completed", result?.state)
        assertEquals(listOf(180f, 540f, 900f), sent.filterIsInstance<ActionDefinition.Step.Stroke>().map { it.x1 })
        assertEquals("540", engine.variables["half"])
    }

    @Test fun calcStepIsChecked() {
        for (body in listOf("calc x", "calc x =", "calc 1x = 2", "calc x = 1 +", "calc x 1 + 2")) {
            assertThrows(body, IllegalArgumentException::class.java) { ActionDefinition.parse("version=2\n$body") }
        }
        assertThrows(IllegalArgumentException::class.java) { ActionDefinition.parse("version=1\ncalc x = 1") }
        val tasks = mutableListOf<() -> Unit>()
        val engine = ActionExecution({ _, block -> tasks += block; val cancel: () -> Unit = {}; cancel })
        var result: ActionExecution.Result? = null
        engine.start(ActionDefinition.parse("version=2\ntimeout=0\ntry\n  calc x = 1 / 0\nelse\n  set caught yes\nend"),
            { _, done -> done(null); null }, { _, _ -> }, { result = it })
        while (tasks.isNotEmpty()) tasks.removeAt(0)()
        assertEquals("completed", result?.state)
        assertEquals("yes", engine.variables["caught"])
    }
}
