package com.example.appupdater

import org.junit.Assert.*
import org.junit.Test

class TransferQueueTest {
    @Test fun serialAndDeduplicated() {
        val q = TransferQueue()
        listOf("a","b","a","c","b").forEach(q::offer)
        assertEquals("a", q.acquire())
        q.offer("a")
        assertNull(q.acquire())
        assertEquals(listOf("b","c"), q.waiting)
        q.release("a")
        assertEquals("b", q.acquire())
        q.release("b")
        assertEquals("c", q.acquire())
        q.release("c")
        assertNull(q.acquire())
    }

    @Test fun pauseResumeAndCancellation() {
        val q = TransferQueue()
        listOf("a","b","c","d").forEach(q::offer)
        q.acquire()
        q.remove("b")
        assertNull(q.acquire())
        q.release("a")
        q.offer("a")
        assertEquals("c", q.acquire())
        val restored = TransferQueue()
        (listOfNotNull(q.active) + q.waiting).forEach(restored::offer)
        assertEquals(listOf("c","d","a"), restored.waiting)
    }
}
