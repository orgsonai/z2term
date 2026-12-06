package com.zerotoship.z2term.gui.direct

/**
 * The X server's keysym table for one connection, and the choice of keycode for each keysym.
 *
 * Keysyms that are not on the keyboard (text committed by an IME, for example) are placed on
 * keycodes that had no keysyms when the table was loaded. The least recently used one is
 * reassigned first, and a keycode that is still held down is never reassigned.
 *
 * X clients look a keycode up when they read the event, not when it was sent. A keycode used
 * moments ago may still be unread, so it is reassigned only [reuseMillis] after its last use.
 * The caller waits until [Assignment.notBefore] before remapping it.
 */
internal class X11Keymap(
    private val minKeycode: Int,
    private val keysymsPerKeycode: Int,
    keysyms: IntArray,
    /** Keycodes this connection assigned before the table was reloaded. They stay spare. */
    previousSpare: List<Int> = emptyList(),
    private val reuseMillis: Long = REUSE_MILLIS,
) {
    data class Key(val keycode: Int, val shifted: Boolean)

    /** A keycode to remap, not before the uptime [notBefore] (milliseconds), then press. */
    data class Assignment(val keycode: Int, val keysym: Int, val notBefore: Long)

    private val table = keysyms.copyOf()
    private val count = table.size / keysymsPerKeycode
    private val spare = ArrayDeque<Int>()
    private val lastUse = HashMap<Int, Long>()

    init {
        require(keysymsPerKeycode > 0 && table.size % keysymsPerKeycode == 0)
        for (index in 0 until count) {
            if ((0 until keysymsPerKeycode).all { table[index * keysymsPerKeycode + it] == 0 }) {
                spare.addLast(minKeycode + index)
            }
        }
        for (keycode in previousSpare) {
            if (keycode - minKeycode in 0 until count && keycode !in spare) spare.addFirst(keycode)
        }
    }

    /** Spare keycodes, least recently used first. */
    val spareKeycodes: List<Int> get() = spare.toList()

    val spareCount get() = spare.size

    /** Returns the key for [keysym], or null when the keyboard does not have it. */
    fun find(keysym: Int): Key? {
        for (level in 0..minOf(1, keysymsPerKeycode - 1)) {
            for (index in 0 until count) {
                if (table[index * keysymsPerKeycode + level] == keysym) return Key(minKeycode + index, level == 1)
            }
        }
        return null
    }

    /**
     * Places [keysym] on a spare keycode that is not in [held]. Returns null when every spare
     * keycode is held. The caller sends ChangeKeyboardMapping for the returned keycode.
     */
    fun assign(keysym: Int, held: Set<Int>, now: Long): Assignment? {
        val keycode = spare.firstOrNull { it !in held } ?: return null
        val notBefore = lastUse[keycode]?.let { it + reuseMillis } ?: now
        used(keycode, maxOf(now, notBefore))
        val base = (keycode - minKeycode) * keysymsPerKeycode
        table.fill(0, base, base + keysymsPerKeycode)
        table[base] = keysym
        if (keysymsPerKeycode > 1) table[base + 1] = keysym
        return Assignment(keycode, keysym, notBefore)
    }

    /** Records a press or release of a spare keycode at uptime [now] (milliseconds). */
    fun used(keycode: Int, now: Long) {
        if (spare.remove(keycode)) {
            spare.addLast(keycode)
            lastUse[keycode] = now
        }
    }

    /** The keysyms ChangeKeyboardMapping should carry for [assignment]. */
    fun row(assignment: Assignment): IntArray = IntArray(keysymsPerKeycode).also {
        it[0] = assignment.keysym
        if (keysymsPerKeycode > 1) it[1] = assignment.keysym
    }

    fun isSpare(keycode: Int) = keycode in spare

    companion object {
        const val REUSE_MILLIS = 150L
    }
}
