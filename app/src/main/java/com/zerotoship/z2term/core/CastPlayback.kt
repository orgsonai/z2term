package com.zerotoship.z2term.core

import android.content.Context
import com.zerotoship.z2term.emulator.TerminalEmulator
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.File

/** Play directly from the recording. No shell, PTY echo, clipboard writes or terminal replies. */
internal object CastPlayback {
    data class Screen(val emu: TerminalEmulator, val cols: Int, val rows: Int, val fontSp: Float?)

    fun play(context: Context, cast: File) {
        val tab = SessionManager.openNew(context.applicationContext)
        tab.setLabel(("▶ " + cast.name.removeSuffix(".cast")).take(20), pinned = true)
        tab.playRecording(cast)
    }

    /** Run on a worker. Keep one event in flight, never a second copy of the entire recording. */
    suspend fun stream(file: File, screen: suspend (Screen) -> Unit, redraw: () -> Unit) {
        file.bufferedReader(Charsets.UTF_8, 64 * 1024).use { reader ->
            val header = Cast.readHeader(reader)
            val emu = TerminalEmulator(output = {}, initialRows = header.rows, initialColumns = header.cols)
            var view = Screen(emu, header.cols, header.rows, header.fontSp)
            screen(view)
            var last = 0.0
            var deadline = System.nanoTime()
            var nextDraw = deadline
            var dirty = false
            while (true) {
                currentCoroutineContext().ensureActive()
                val event = Cast.parseEvent(reader.readLine() ?: break) ?: continue
                if (!event.seconds.isFinite()) continue
                // Use the recording clock: decoding, parsing and scheduling time count towards the wait.
                deadline += ((event.seconds - last).coerceIn(0.0, 2.0) * 1e9).toLong()
                last = event.seconds
                if (dirty && deadline > nextDraw) {
                    val untilDraw = nextDraw - System.nanoTime()
                    if (untilDraw > 0) delay((untilDraw + 999_999) / 1_000_000)
                    redraw()
                    nextDraw = System.nanoTime() + 16_000_000L
                }
                val wait = deadline - System.nanoTime()
                if (wait > 0) delay((wait + 999_999) / 1_000_000)
                when (event.type) {
                    "o" -> {
                        emu.processBytes(event.data.toByteArray(Charsets.UTF_8))
                        emu.mergeKeptReprint()
                    }
                    "r" -> Cast.size(event.data)?.let { (cols, rows) ->
                        emu.resize(rows, cols)
                        view = view.copy(cols = cols, rows = rows)
                        screen(view)
                    }
                    "m" -> Cast.fontSize(event.data)?.let {
                        view = view.copy(fontSp = it)
                        screen(view)
                    }
                }
                // Keep every terminal operation. Only coalesce screen invalidations.
                val now = System.nanoTime()
                dirty = now < nextDraw
                if (!dirty) {
                    redraw()
                    nextDraw = now + 16_000_000L
                }
            }
            redraw()
            delay(250)
        }
    }
}
