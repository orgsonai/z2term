package com.zerotoship.z2term.gui.direct

import java.io.RandomAccessFile
import java.nio.ByteBuffer

internal data class XwdRegion(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top

    fun intersect(other: XwdRegion): XwdRegion? {
        val left = maxOf(left, other.left)
        val top = maxOf(top, other.top)
        val right = minOf(right, other.right)
        val bottom = minOf(bottom, other.bottom)
        return if (left < right && top < bottom) XwdRegion(left, top, right, bottom) else null
    }
}

/** Reads a clipped XWD rectangle and retains the Android-colored pixels for comparison. */
internal class XwdFrameReader(private val file: RandomAccessFile, private val layout: XwdFrame) {
    val bounds = XwdRegion(0, 0, layout.width, layout.height)
    val pixels = IntArray(layout.width * layout.height)
    private val raw = ByteArray(layout.bytes)
    private val input = ByteBuffer.wrap(raw).order(layout.order).asIntBuffer()
    private val decoded = IntArray(pixels.size)

    /** Returns the updated area, or null when no visible pixel changed. */
    fun read(requested: XwdRegion, force: Boolean = false): XwdRegion? {
        val clipped = requested.intersect(bounds) ?: return null
        // Read wide bands with one seek/read. Keep narrow changes bounded to their columns.
        val area = if (clipped.width > 1 && clipped.width * 2 >= layout.width) {
            XwdRegion(0, clipped.top, layout.width, clipped.bottom)
        } else {
            clipped
        }
        val bytesPerRow = area.width * 4
        if (area.width == layout.width) {
            file.seek(fileOffset(0, area.top))
            file.readFully(raw, 0, bytesPerRow * area.height)
        } else {
            for (row in 0 until area.height) {
                file.seek(fileOffset(area.left, area.top + row))
                file.readFully(raw, row * bytesPerRow, bytesPerRow)
            }
        }

        input.position(0)
        input.get(decoded, 0, area.width * area.height)
        var changed = force
        var index = 0
        for (row in area.top until area.bottom) {
            val start = row * layout.width + area.left
            for (target in start until start + area.width) {
                val color = decoded[index++] or 0xFF000000.toInt()
                changed = changed || pixels[target] != color
                pixels[target] = color
            }
        }
        return if (changed) area else null
    }

    private fun fileOffset(x: Int, y: Int): Long = layout.offset + 4L * (y * layout.width + x)
}
