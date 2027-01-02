package com.zerotoship.z2term.ui.terminal.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 払った向きの見分け (1.2.222)。斜めを割り当てたキーだけが 8 方向になる。 */
class FlickDirectionTest {

    private fun key(vararg gestures: KeyGesture) = KeyDef(
        label = "x",
        bindings = (listOf(KeyGesture.TAP) + gestures).associateWith { listOf(KeyAction.Text(it.id)) },
    )

    private fun dir(key: KeyDef, dx: Float, dy: Float) = flickDirection(dx, dy, 10f, key)

    @Test fun keysWithoutDiagonalsKeepFourDirections() {
        val k = key(KeyGesture.UP, KeyGesture.DOWN, KeyGesture.LEFT, KeyGesture.RIGHT)
        assertEquals(KeyGesture.RIGHT, dir(k, 20f, -19f))
        assertEquals(KeyGesture.UP, dir(k, 19f, -20f))
        // 斜めに動いても、縦横どちらかがしきい値を超えるまではタップのまま。
        assertNull(dir(k, 9f, -9f))
    }

    /** 既定の面のキーは、どれも斜め・長押しの割り当てを持たない = 動きが変わらない。 */
    @Test fun builtinFacesDoNotUseTheNewGestures() {
        val newOnes = KeyGesture.entries - KeyGesture.ACCESSORY.toSet() + KeyGesture.LONG_PRESS
        for (id in KeyboardFaceEntry.BUILTIN_IDS) builtinFaceTemplate(id)!!.allKeys().forEach { k ->
            assertFalse("$id ${k.label}", k.hasDiagonal())
            assertTrue("$id ${k.label}", newOnes.none { it in k.bindings })
        }
    }

    @Test fun eightDirectionsWhenDiagonalsAreAssigned() {
        val k = key(*KeyGesture.DIRECTIONS.toTypedArray())
        assertEquals(KeyGesture.UP_LEFT, dir(k, -20f, -20f))
        assertEquals(KeyGesture.UP_RIGHT, dir(k, 20f, -20f))
        assertEquals(KeyGesture.DOWN_LEFT, dir(k, -20f, 20f))
        assertEquals(KeyGesture.DOWN_RIGHT, dir(k, 20f, 20f))
        assertEquals(KeyGesture.UP, dir(k, 5f, -20f))
        assertEquals(KeyGesture.LEFT, dir(k, -20f, 5f))
        assertNull(dir(k, 5f, 5f))
    }

    /** 割り当ての無い斜めは近い上下左右へ寄せ、それも無ければタップ。 */
    @Test fun anUnassignedDiagonalFallsBackToTheNearestSide() {
        val k = key(KeyGesture.DOWN_RIGHT, KeyGesture.RIGHT)
        assertEquals(KeyGesture.RIGHT, dir(k, 21f, -20f))
        assertNull(dir(k, -21f, -20f))
    }

    /** 払って止めたときだけの割り当ても、その向きとして見分ける。 */
    @Test fun aHoldOnlyDirectionIsReachable() {
        val k = key(KeyGesture.DOWN_LEFT_LONG)
        assertTrue(k.hasFlick())
        assertEquals(KeyGesture.DOWN_LEFT, dir(k, -20f, 20f))
    }

    @Test fun everyDirectionHasItsOwnHold() {
        val holds = (KeyGesture.DIRECTIONS + null).map { KeyGesture.holdOf(it) }
        assertEquals(9, holds.toSet().size)
        assertEquals(KeyGesture.LONG_PRESS, KeyGesture.holdOf(null))
    }

    @Test fun newGesturesSurviveSaving() {
        val layout = KeyLayout("x", "x", listOf(KeyRow(listOf(KeySlot.of(key(*KeyGesture.FLICK_EVENTS.toTypedArray()))))))
        assertEquals(layout, KeyLayoutCodec.decode(KeyLayoutCodec.encode(layout)))
    }

    /** 長押しの字の表示 (1.2.223) に出る字。割り当ての無い向きは出さない。 */
    @Test fun holdLabelsShowWhatTheHoldDoes() {
        val k = key(KeyGesture.UP, KeyGesture.UP_LONG)
        assertTrue(k.hasHold())
        assertEquals("up_long", k.holdLabel(KeyGesture.UP))
        assertNull(k.holdLabel(null))
        assertNull(k.holdLabel(KeyGesture.LEFT))
        // 字だけでなく、キー操作も出す (1.2.225)。
        fun hold(a: KeyAction) = KeyDef(bindings = mapOf(KeyGesture.LONG_PRESS to listOf(a))).holdLabel(null)
        assertEquals("ESC", hold(KeyAction.Named(NamedKey.ESC)))
        assertEquals("^w", hold(KeyAction.Chord(setOf(ModKey.CTRL), text = "w")))
        // 内蔵の面には長押しの字が無い = 表示を切り替えても何も変わらない。
        for (id in KeyboardFaceEntry.BUILTIN_IDS) {
            assertTrue(id, builtinFaceTemplate(id)!!.allKeys().none { it.hasHold() })
        }
    }

    /** 長押しが成立した後に向きを変えても長押しのまま (1.2.224)。無い向きは普通の払い、それも無ければ中央。 */
    @Test fun aHoldStaysAHoldWhenTheFingerMoves() {
        val k = key(KeyGesture.LONG_PRESS, KeyGesture.UP, KeyGesture.UP_LONG, KeyGesture.RIGHT)
        assertEquals(KeyGesture.LONG_PRESS, k.heldEvent(null))
        assertEquals(KeyGesture.UP_LONG, k.heldEvent(KeyGesture.UP))
        assertEquals(KeyGesture.RIGHT, k.heldEvent(KeyGesture.RIGHT))
        assertEquals(KeyGesture.LONG_PRESS, k.heldEvent(KeyGesture.LEFT))
        assertEquals(KeyGesture.TAP, key(KeyGesture.UP_LONG).heldEvent(null))
    }

    /** すぐ確定するキー (⌫ など) も、払ったまま止める割り当てのある向きだけは待つ (1.2.225)。 */
    @Test fun aFireAtOnceKeyWaitsOnlyWhereAHoldIsAssigned() {
        val k = key(KeyGesture.LEFT, KeyGesture.LEFT_LONG, KeyGesture.RIGHT).copy(flickOnRelease = false)
        assertFalse(k.firesAtOnce(KeyGesture.LEFT))
        assertTrue(k.firesAtOnce(KeyGesture.RIGHT))
        assertFalse(k.copy(flickOnRelease = true).firesAtOnce(KeyGesture.RIGHT))
    }

    /** 面全体に長押しの字を出す設定は、保存・複製・デフォルトに戻すで失われない (1.2.225)。 */
    @Test fun theBoardWideHoldSettingIsKept() {
        val off = KeyLayout("x", "x", listOf(KeyRow(listOf(KeySlot.of(key(KeyGesture.LONG_PRESS)))))).asTemplate("x", "x")
        assertFalse(off.holdLabels)
        val on = off.copy(holdLabels = true)
        assertEquals(on, KeyLayoutCodec.decode(KeyLayoutCodec.encode(on)))
        assertFalse(on.matchesDefaults())
        assertFalse(on.restoreDefaults().holdLabels)
        val copy = on.asTemplate("y", "y")
        assertTrue(copy.holdLabels)
        assertTrue(copy.copy(holdLabels = false).restoreDefaults().holdLabels)
        assertEquals(copy, KeyLayoutCodec.decode(KeyLayoutCodec.encode(copy)))
    }
}
