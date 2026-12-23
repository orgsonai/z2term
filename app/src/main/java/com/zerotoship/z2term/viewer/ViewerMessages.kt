package com.zerotoship.z2term.viewer

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap

/** One bounded text channel per approved, open page. No commands or paths are interpreted here. */
internal class ViewerMessages(private val wake: () -> Unit) {
    private val incoming = ArrayBlockingQueue<String>(16)
    private val outgoing = ArrayBlockingQueue<String>(16)
    fun attach(id: String) { check(active.putIfAbsent(id, this) == null) }
    fun detach(id: String) { active.remove(id, this) }
    fun poll(): String? = incoming.poll()
    fun reply(value: String) = offer(outgoing, value)

    private fun offer(queue: ArrayBlockingQueue<String>, text: String) {
        require(text.isNotEmpty() && '\u0000' !in text && text.toByteArray().size <= 65536) { "Expected 1..65536 bytes of text" }
        check(queue.offer(text)) { "Viewer queue full" }
    }

    companion object {
        private val active = ConcurrentHashMap<String, ViewerMessages>()
        fun exchange(command: String, args: List<String>): String? {
            require(args.size == if (command == "view-send") 2 else 1)
            val channel = active[args.first()] ?: error("Viewer session closed or not ready")
            if (command == "view-receive") return channel.outgoing.poll() ?: error("No reply available")
            require(command == "view-send")
            channel.offer(channel.incoming, args[1])
            channel.wake()
            return null
        }
    }
}
