package com.huntertrip.tester

import org.junit.Assert.*
import org.junit.Test

class SessionWriteQueueTest {
    @Test fun disconnectCancelsQueueAndInvalidatesOldSession() {
        val queue = SessionWriteQueue<String>(); val old = queue.session
        queue.add(old, "old packet"); queue.cancel()
        assertTrue(queue.isEmpty); assertFalse(queue.add(old, "late old packet"))
        assertNull(queue.take(old))
    }
}

