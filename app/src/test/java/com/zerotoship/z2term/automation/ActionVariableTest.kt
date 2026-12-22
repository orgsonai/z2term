package com.zerotoship.z2term.automation

import org.junit.Assert.*
import org.junit.Test

/** `set` / `add` and `var` conditions (1.0.192). */
class ActionVariableTest {
    @Test fun parsesSetAddAndVarTerms() {
        val steps = ActionDefinition.parse("version=2\nset name 残り 3 回   # 値は行の残り\nadd count -2\nif var count>3,!var name=x\n  wait 1\nend").steps
        assertEquals(ActionDefinition.Step.Set("name", "残り 3 回"), steps[0])
        assertEquals(ActionDefinition.Step.Set("count", "-2", add = true), steps[1])
        val terms = ActionCondition.parse("var count>3,!var name=x").terms
        assertEquals(ActionCondition.Term.Var(false, "count", ">", "3"), terms[0])
        assertEquals(ActionCondition.Term.Var(true, "name", "=", "x"), terms[1])
        for (body in listOf("set count", "set 1x 3", "add count", "add count 1.5", "add count x", "add count 1 2",
            "if var count>x\nwait 1\nend", "if var count\nwait 1\nend")) {
            assertThrows(body, IllegalArgumentException::class.java) { ActionDefinition.parse("version=2\n$body") }
        }
        assertThrows(IllegalArgumentException::class.java) { ActionDefinition.parse("version=1\nset a 1") }
    }

    @Test fun comparesNumbersAndText() {
        fun matches(spec: String, vars: Map<String, String>): Boolean? {
            var answer: Boolean? = null
            ActionCondition.evaluate(ActionCondition.parse(spec), { emptyMap() }, { _, _ -> error("no probe") },
                variables = { vars }) { matched, _ -> answer = matched }
            return answer
        }
        assertEquals(true, matches("var count=0", emptyMap()))       // 入れていない変数は 0
        assertEquals(true, matches("var count>3", mapOf("count" to "4")))
        assertEquals(false, matches("var count<3", mapOf("count" to "4")))
        assertEquals(true, matches("var count=4.0", mapOf("count" to "4")))
        assertEquals(true, matches("var name=OK", mapOf("name" to "OK")))
        assertEquals(false, matches("var name=ok", mapOf("name" to "OK")))
        assertEquals(null, matches("var name>1", mapOf("name" to "OK")))  // 数でないものを比べたら失敗
        assertThrows(IllegalStateException::class.java) { ActionCondition.matches("var a=1", emptyMap()) }
    }

    @Test fun countsAcrossLoopsAndCallsAndStartsEmpty() {
        val tasks = mutableListOf<() -> Unit>()
        val engine = ActionExecution({ _, block -> tasks += block; val cancel: () -> Unit = {}; cancel })
        val results = mutableListOf<ActionExecution.Result>()
        val bump = ActionDefinition.parse("version=2\ntimeout=0\nadd done 1")
        val root = ActionDefinition.parse("version=2\ntimeout=0\nrepeat until var done>2\n  call bump\nend\nset name 終わり")
        fun run() {
            engine.start(root, { _, done -> done(null); null }, { _, _ -> }, { results += it }, resolve = { bump },
                condition = { spec ->
                    val term = ActionCondition.parse(spec).terms.single() as ActionCondition.Term.Var
                    ActionCondition.variableMatches(term, engine.variables)
                })
            while (tasks.isNotEmpty()) tasks.removeAt(0)()
        }
        run()
        assertEquals("completed", results.last().state)
        assertEquals(mapOf("done" to "3", "name" to "終わり"), engine.variables.toMap())
        run()
        assertEquals("completed", results.last().state)
        assertEquals("3", engine.variables["done"])
    }

    @Test fun addingToTextFailsAndTryCatchesIt() {
        val tasks = mutableListOf<() -> Unit>()
        val engine = ActionExecution({ _, block -> tasks += block; val cancel: () -> Unit = {}; cancel })
        var result: ActionExecution.Result? = null
        engine.start(ActionDefinition.parse("version=2\ntimeout=0\nset a x\ntry\n  add a 1\nelse\n  set a 0\nend\nadd a 1"),
            { _, done -> done(null); null }, { _, _ -> }, { result = it })
        while (tasks.isNotEmpty()) tasks.removeAt(0)()
        assertEquals("completed", result?.state)
        assertEquals("1", engine.variables["a"])
    }

    /** Runs [text] to the end; returns the result and every step that was sent (after `$NAME` was filled in). */
    private fun runAll(text: String): Pair<ActionExecution.Result?, List<ActionDefinition.Step>> {
        val tasks = mutableListOf<() -> Unit>()
        val engine = ActionExecution({ _, block -> tasks += block; val cancel: () -> Unit = {}; cancel })
        val sent = mutableListOf<ActionDefinition.Step>()
        var result: ActionExecution.Result? = null
        val definition = ActionDefinition.parse(text)
        engine.start(definition, { step, done -> sent += step; done(null); null }, { _, _ -> }, { result = it },
            condition = { spec ->
                val term = ActionCondition.parse(spec).terms.single() as ActionCondition.Term.Var
                ActionCondition.variableMatches(term, engine.variables)
            },
            realize = { ActionDefinition.realize(it, engine.variables, definition.screen) })
        while (tasks.isNotEmpty()) tasks.removeAt(0)()
        return result to sent
    }

    /** `$NAME` in coordinates and waits (1.2.137, issue #11): filled in when the step runs. */
    @Test fun coordinatesTakeVariables() {
        val (result, sent) = runAll("version=2\ntimeout=0\nscreen=1080x2400@0\nset x 692\nrepeat until var x<4\n" +
            "  tap px \$x 2227\n  set ms 50\n  wait \$ms\n  add x -172\nend")
        assertEquals("completed", result?.state)
        val taps = sent.filterIsInstance<ActionDefinition.Step.Stroke>()
        assertEquals(listOf(692f, 520f, 348f, 176f, 4f), taps.map { it.x1 })
        assertTrue(taps.all { it.y1 == 2227f && it.x1 == it.x2 })
        assertEquals(5, sent.count { it == ActionDefinition.Step.Wait(50) })
        // 書いた行はそのまま残る (実行する時に読む)。
        val steps = ActionDefinition.parse("version=2\nscreen=1080x2400@0\ndrag px 50 \$x,\$y 10,10 exact\ntap ui text=\$x").steps
        assertEquals(ActionDefinition.Step.Deferred("current", "drag px 50 \$x,\$y 10,10 exact"), steps[0])
        assertTrue(steps[1] is ActionDefinition.Step.UiTap)  // 選択子の $ は文字のまま
    }

    @Test fun badVariablesFailWhenTheStepRuns() {
        for (body in listOf("tap px \$nope 10", "set x abc\ntap px \$x 10", "set x 5000\ntap px \$x 10")) {
            val (result, sent) = runAll("version=2\ntimeout=0\nscreen=1080x2400@0\n$body")
            assertEquals(body, "failed", result?.state)
            assertTrue(body, sent.none { it is ActionDefinition.Step.Stroke })
        }
        val error = runAll("version=2\ntimeout=0\nscreen=1080x2400@0\ntap px \$nope 10").first?.error
        assertTrue(error, error!!.contains("nope"))
        // version=2 と、座標なら screen= が要る。
        assertThrows(IllegalArgumentException::class.java) { ActionDefinition.parse("version=1\nscreen=1080x2400@0\ntap px \$x 1") }
        assertThrows(IllegalArgumentException::class.java) { ActionDefinition.parse("version=2\ntap px \$x 1") }
        ActionDefinition.parse("version=2\nwait \$ms")  // 待つだけなら画面は要らない
    }

    @Test fun repeatCountAddAndCompareTakeVariables() {
        val (result, sent) = runAll("version=2\ntimeout=0\nset n 3\nset step 5\nset limit 12\nrepeat \$n\n  add total \$step\n" +
            "  wait 1\nend\nrepeat until var total>\$limit\n  add total 1\nend\nset zero 0\nrepeat \$zero\n  wait 2\nend")
        assertEquals("completed", result?.state)
        assertEquals(3, sent.count { it == ActionDefinition.Step.Wait(1) })
        assertTrue(sent.none { it == ActionDefinition.Step.Wait(2) })
        assertEquals(ActionDefinition.Step.Repeat(null, listOf(ActionDefinition.Step.Wait(1)), countVariable = "n"),
            ActionDefinition.parse("version=2\nrepeat \$n\n  wait 1\nend").steps.single())
        assertEquals("failed", runAll("version=2\ntimeout=0\nset n 10001\nrepeat \$n\n  wait 1\nend").first?.state)
        assertEquals("failed", runAll("version=2\ntimeout=0\nadd x \$nope").first?.state)
        assertEquals("failed", runAll("version=2\ntimeout=0\nif var x<\$nope\n  wait 1\nend").first?.state)
        assertThrows(IllegalArgumentException::class.java) { ActionDefinition.parse("version=2\nadd x x\$y") }
    }

    @Test fun compareWithAnotherVariable() {
        fun matches(spec: String, vars: Map<String, String>) =
            ActionCondition.variableMatches(ActionCondition.parse(spec).terms.single() as ActionCondition.Term.Var, vars)
        assertTrue(matches("var a<\$b", mapOf("a" to "3", "b" to "4")))
        assertFalse(matches("var a>\$b", mapOf("a" to "3", "b" to "4")))
        assertTrue(matches("var a=\$b", mapOf("a" to "OK", "b" to "OK")))
        assertTrue(matches("var a=\$b", mapOf("a" to "4", "b" to "4.0")))
    }

    /** 条件の右側の計算 (1.2.140、issue #11)。 */
    @Test fun compareWithCalculation() {
        fun matches(spec: String, vars: Map<String, String>) =
            ActionCondition.variableMatches(ActionCondition.parse(spec).terms.single() as ActionCondition.Term.Var, vars)
        assertTrue(matches("var foo>\$bar - 40", mapOf("foo" to "61", "bar" to "100")))
        assertFalse(matches("var foo>\$bar - 40", mapOf("foo" to "60", "bar" to "100")))
        assertTrue(matches("var foo<(\$a + \$b) * 2", mapOf("foo" to "9", "a" to "2", "b" to "3")))
        assertTrue(matches("var foo>100 / 2", mapOf("foo" to "51")))
        assertTrue(matches("var foo=\$a + 0.2", mapOf("foo" to "0.3", "a" to "0.1")))
        // `=` は $名前 の無いもの・式の形でないものを文字のまま比べる。
        assertTrue(matches("var day=2026-12-22", mapOf("day" to "2026-12-22")))
        assertFalse(matches("var n=4-1", mapOf("n" to "3")))
        assertTrue(matches("var path=\$HOME/tmp", mapOf("path" to "\$HOME/tmp")))
        // 書き間違いは保存の時、値の間違いは動かす時に失敗する。
        for (spec in listOf("var a>\$b -", "var a<(\$b", "var a>b - 1", "var a>==\$b")) {
            assertThrows(spec, IllegalArgumentException::class.java) { ActionCondition.parse(spec) }
        }
        assertThrows(IllegalArgumentException::class.java) { matches("var a>\$nope - 1", mapOf("a" to "1")) }
        assertThrows(IllegalArgumentException::class.java) { matches("var a>1 / \$b", mapOf("a" to "1", "b" to "0")) }
        // ほかの条件と並べられる。
        assertEquals(3, ActionCondition.parse("var a>\$b - 40,charging|var a<\$b / 2").terms.size)
        // 繰り返しの中では毎回計算し直す。
        val (result, sent) = runAll("version=2\ntimeout=0\nset hoge 10\nrepeat until var foo>\$hoge / 2\n" +
            "  wait 1\n  add foo 1\n  add hoge -1\nend")
        assertEquals("completed", result?.state)
        assertEquals(4, sent.count { it == ActionDefinition.Step.Wait(1) })
    }

    /** `>=` `<=` `!=` と、頭に付けた calc (1.2.141)。 */
    @Test fun moreOperatorsAndExplicitCalc() {
        fun matches(spec: String, vars: Map<String, String>) =
            ActionCondition.variableMatches(ActionCondition.parse(spec).terms.single() as ActionCondition.Term.Var, vars)
        val five = mapOf("x" to "5", "b" to "45")
        assertTrue(matches("var x>=5", five)); assertTrue(matches("var x<=5", five))
        assertFalse(matches("var x>=6", five)); assertFalse(matches("var x<=4", five))
        assertTrue(matches("var x >= \$b - 40", five))
        assertFalse(matches("var x!=5.0", five)); assertTrue(matches("var x!=6", five))
        assertTrue(matches("var name!=OK", mapOf("name" to "NG")))
        assertFalse(matches("var x!=\$b - 40", five))
        assertEquals(ActionCondition.Term.Var(true, "x", "!=", "5"), ActionCondition.parse("!var x!=5").terms.single())
        // calc を付けると = でも必ず計算する。付けなければ $名前 の無いものは文字。
        assertTrue(matches("var x=calc \$b - 40", five)); assertTrue(matches("var x<calc \$b - 39", five))
        assertTrue(matches("var x=calc 10 / 2", five)); assertFalse(matches("var x=10 / 2", five))
        assertTrue(matches("var word=calc", mapOf("word" to "calc")))
        assertTrue(matches("var word=calculator", mapOf("word" to "calculator")))
        for (spec in listOf("var x==5", "var x == \$b", "var x=calc \$b -", "var x>calc", "var x>=", "var x>=abc", "var x<=calc a")) {
            assertThrows(spec, IllegalArgumentException::class.java) { ActionCondition.parse(spec) }
        }
        assertThrows(IllegalStateException::class.java) { matches("var x>=1", mapOf("x" to "abc")) }
    }

    @Test fun typeVarTypesTheValue() {
        val (result, sent) = runAll("version=2\ntimeout=0\nset word 残り \$x 円\ntype-var word")
        assertEquals("completed", result?.state)
        assertEquals(ActionDefinition.Step.Input("current", "残り \$x 円"), sent.single())
        assertEquals("failed", runAll("version=2\ntimeout=0\ntype-var nope").first?.state)
        assertThrows(IllegalArgumentException::class.java) { ActionDefinition.parse("version=2\ntype-var a b") }
        // type の $ はこれまでどおり文字のまま。
        assertEquals(ActionDefinition.Step.Input("current", "\$x"), ActionDefinition.parse("version=2\ntype \$x").steps.single())
    }
}
