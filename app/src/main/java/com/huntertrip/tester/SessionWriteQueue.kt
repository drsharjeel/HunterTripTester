package com.huntertrip.tester

/** Small session-bound queue. Cancelling invalidates callers holding the old token. */
class SessionWriteQueue<T>(private val allowAdd: () -> Boolean = { true }) {
    private val values = ArrayDeque<T>()
    var session: Long = 0
        private set
    val isEmpty get() = values.isEmpty()

    fun add(session: Long, value: T): Boolean {
        if (!allowAdd() || session != this.session) return false
        values.addLast(value)
        return true
    }

    fun take(session: Long): T? {
        if (session != this.session || values.isEmpty()) return null
        return values.removeFirst()
    }

    fun cancel(): Long {
        values.clear()
        session++
        return session
    }
}
