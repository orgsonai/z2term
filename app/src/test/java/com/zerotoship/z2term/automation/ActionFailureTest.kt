package com.zerotoship.z2term.automation

import com.zerotoship.z2term.R
import org.junit.Assert.*
import org.junit.Test

/** 途中で止まった理由の通知 (1.2.142)。 */
class ActionFailureTest {
    @Test fun notifiesFailuresButNotTheUsersOwnStop() {
        assertTrue(ActionFailure.shouldNotify("failed", "x"))
        assertTrue(ActionFailure.shouldNotify("timeout", "Macro timed out"))
        assertTrue(ActionFailure.shouldNotify("cancelled", "Screen turned off"))
        assertFalse(ActionFailure.shouldNotify("cancelled", "Stopped"))
        assertFalse(ActionFailure.shouldNotify("cancelled", "App shutdown"))
        assertFalse(ActionFailure.shouldNotify("completed", null))
    }

    @Test fun recognisesCommonReasons() {
        assertEquals(R.string.action_fail_unset to listOf("x"), ActionFailure.reason("Variable x is not set"))
        assertEquals(R.string.action_fail_not_number to listOf("x", "abc"), ActionFailure.reason("Variable x is not a number: abc"))
        assertEquals(R.string.action_fail_not_whole to listOf("x", "1.5"), ActionFailure.reason("Variable x is not a whole number: 1.5"))
        assertEquals(R.string.action_fail_no_element to emptyList<String>(), ActionFailure.reason("UI element not found: text=OK"))
        assertEquals(R.string.action_fail_condition_wait to listOf("5000"), ActionFailure.reason("wait-until timed out after 5000 ms"))
        assertEquals(R.string.action_fail_command_timeout to listOf("30"), ActionFailure.reason("Command timed out (30s)"))
        assertNull(ActionFailure.reason("sh: foo: not found"))
    }

    @Test fun findsTheLineOfAStep() {
        val source = "version=2\n# メモ\nset x 1\ntarget org.example.app\nrepeat 3\n  if var x>0\n    wait 1\n    tap px \$x 10   # 押す\n" +
            "  else\n    wait 2\n  end\nend\nrun-output echo wait 1\n"
        assertEquals(3 to "set x …", ActionFailure.locate(source, "1"))
        assertEquals(5 to "repeat 3", ActionFailure.locate(source, "2"))
        assertEquals(8 to "tap px \$x 10", ActionFailure.locate(source, "2.1.yes.2"))
        assertEquals(10 to "wait 2", ActionFailure.locate(source, "2.1.no.1"))
        assertEquals(13 to "run-output …", ActionFailure.locate(source, "3.1"))  // 出力された手順は、出した行
        assertNull(ActionFailure.locate(source, ""))
        assertNull(ActionFailure.locate(source, "9"))
    }

    @Test fun hidesWhatMayBeSecret() {
        assertEquals("type …", ActionFailure.shown("  type hunter2"))
        assertEquals("command …", ActionFailure.shown("command curl -H 'token'"))
        assertEquals("set pass …", ActionFailure.shown("set pass hunter2"))
        assertEquals("call login …", ActionFailure.shown("call login hunter2"))
        assertEquals("call login", ActionFailure.shown("call login"))
        assertEquals("if charging,command …", ActionFailure.shown("if charging,command test secret"))
        assertEquals("tap px 1 2", ActionFailure.shown("tap px 1 2 # メモ"))
    }

    /** until の条件の失敗は、最後に動いた手順ではなく repeat の行を指す。 */
    @Test fun untilFailurePointsAtTheRepeat() {
        val tasks = mutableListOf<() -> Unit>()
        val engine = ActionExecution({ _, block -> tasks += block; val cancel: () -> Unit = {}; cancel })
        var result: ActionExecution.Result? = null
        var checks = 0
        engine.start(ActionDefinition.parse("version=2\ntimeout=0\nwait 1\nrepeat until charging\n  wait 1\n  wait 1\nend"),
            { _, done -> done(null); null }, { _, _ -> }, { result = it },
            condition = { if (++checks > 1) error("Condition failed") else false }, name = "demo")
        while (tasks.isNotEmpty()) tasks.removeAt(0)()
        assertEquals("failed", result?.state)
        assertEquals("2", engine.path)
        assertEquals("demo", engine.macro)
    }
}
