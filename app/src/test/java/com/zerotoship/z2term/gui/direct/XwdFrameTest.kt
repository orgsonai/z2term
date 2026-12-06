package com.zerotoship.z2term.gui.direct

import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class XwdFrameTest {
    private fun header(order: Int = 0): ByteArray {
        val h = ByteBuffer.allocate(100).order(ByteOrder.BIG_ENDIAN)
        val words = mapOf(0 to 104, 1 to 7, 2 to 2, 3 to 24, 4 to 640, 5 to 480,
            7 to order, 11 to 32, 12 to 2560, 13 to 4, 14 to 0xFF0000, 15 to 0xFF00, 16 to 0xFF, 19 to 256)
        words.forEach { (index, value) -> h.putInt(index * 4, value) }
        return h.array()
    }
    @Test fun headerIsAlwaysNetworkOrderButPixelsHaveTheirOwnOrder() {
        for (order in 0..1) {
            val frame = XwdFrame.parse(header(order), 104L + 256 * 12 + 640 * 480 * 4)
            assertEquals(640, frame.width); assertEquals(480, frame.height)
            assertEquals(3176L, frame.offset)
            assertEquals(if (order == 0) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN, frame.order)
        }
    }
    @Test fun rejectsTruncationDimensionsStrideAndOverflow() {
        assertThrows(IllegalArgumentException::class.java) { XwdFrame.parse(header(), 100) }
        for ((word, value) in listOf(0 to Int.MAX_VALUE, 4 to 0, 5 to 4097, 12 to 1, 14 to 255, 19 to Int.MAX_VALUE)) {
            val bad = header().also { ByteBuffer.wrap(it).putInt(word * 4, value) }
            assertThrows(IllegalArgumentException::class.java) { XwdFrame.parse(bad, Long.MAX_VALUE) }
        }
    }

    @Test fun clippedReadUpdatesOnlyItsColumnsAndWorksWithBothPixelOrders() {
        for (order in listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
            val path = Files.createTempFile("xwd-region-", ".bin")
            try {
                RandomAccessFile(path.toFile(), "rw").use { file ->
                    val frame = XwdFrame(width = 8, height = 3, offset = 32, order = order)
                    val initial = ByteBuffer.allocate(frame.bytes).order(order)
                    repeat(24) { initial.putInt(0x00112233) }
                    file.seek(frame.offset)
                    file.write(initial.array())
                    val reader = XwdFrameReader(file, frame)
                    assertEquals(reader.bounds, reader.read(reader.bounds, force = true))
                    assertNull(reader.read(reader.bounds))
                    val changed = ByteBuffer.allocate(8).order(order)
                        .putInt(0x00776655).putInt(0x00443322).array()
                    for (row in 1..2) {
                        file.seek(frame.offset + row * 8L * 4)
                        file.write(changed)
                    }
                    val requested = XwdRegion(-2, 1, 1, 8)
                    assertEquals(XwdRegion(0, 1, 1, 3), reader.read(requested))
                    assertEquals(0xff776655.toInt(), reader.pixels[8])
                    assertEquals(0xff776655.toInt(), reader.pixels[16])
                    assertEquals(0xff112233.toInt(), reader.pixels[9])
                    assertEquals(0xff112233.toInt(), reader.pixels[17])
                    assertNull(reader.read(requested))
                    assertNull(reader.read(XwdRegion(9, 0, 10, 3)))
                    assertEquals(reader.bounds, reader.read(reader.bounds))
                    assertEquals(0xff443322.toInt(), reader.pixels[9])
                    assertEquals(0xff443322.toInt(), reader.pixels[17])
                }
            } finally {
                Files.deleteIfExists(path)
            }
        }
    }
}
