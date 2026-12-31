package com.example.appupdater

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class TransferQueueTest {
    @Test fun ownEntryUsesManualUpdateAndNeverRelaunches() {
        val release = AvailableRelease(3, "1.2", "https://example.test/a.apk", "a".repeat(64), 1)
        val app = Candidate("example.tv", release, setOf("b".repeat(64)), 26, emptySet())
        val item = Listing(app, File("unused"), isHost = true).apply { installed = true }
        assertEquals("检查更新", item.action)
        assertEquals(listOf("检查更新", "返回"), item.options())
        item.newer = true
        assertEquals("更新", item.action)
        assertEquals(listOf("更新", "返回"), item.options())
        item.phase = Phase.QUEUED
        assertEquals("取消排队", item.action)
        item.blocked = "签名不符"
        assertEquals(listOf("返回"), item.options())
        val other = Listing(app, File("unused")).apply { installed = true; newer = true }
        assertEquals("打开", other.action)
        assertEquals(listOf("更新", "打开", "返回"), other.options())
    }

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
