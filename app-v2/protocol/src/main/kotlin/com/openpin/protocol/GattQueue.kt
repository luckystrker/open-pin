package com.openpin.protocol

/** Serializes asynchronous ATT operations. Failures to start are synchronous
 * for the caller or reported to the original owner when dequeued later. */
class GattQueue {
    private data class Operation(val start: () -> Boolean, val rejected: () -> Unit)
    private val pending = ArrayDeque<Operation>()
    private var active = false

    @Synchronized
    fun submit(start: () -> Boolean, rejected: () -> Unit): Boolean {
        if (active) {
            if (pending.size >= 64) return false
            pending.addLast(Operation(start, rejected))
            return true
        }
        active = runCatching(start).getOrDefault(false)
        return active
    }

    @Synchronized
    fun completed() {
        while (pending.isNotEmpty()) {
            val next = pending.removeFirst()
            if (runCatching(next.start).getOrDefault(false)) return
            next.rejected()
        }
        active = false
    }

    @Synchronized
    fun clear() {
        pending.clear()
        active = false
    }
}
