package dev.nanochat

import java.util.concurrent.atomic.AtomicBoolean

/** The worker retains ownership of its native handle until it unbinds it. */
internal class GgufReplyAbort {
    private val stopped = AtomicBoolean()
    private var handle: Long = 0

    val stopRequested: Boolean get() = stopped.get()
    fun requestStop() { stopped.set(true) }

    @Synchronized
    fun bind(value: Long): Boolean {
        if (stopped.get()) return false
        handle = value
        return true
    }

    @Synchronized
    fun unbind() { handle = 0 }

    @Synchronized
    fun signal(cancel: (Long) -> Unit) {
        if (handle != 0L && stopped.get()) cancel(handle)
    }
}
