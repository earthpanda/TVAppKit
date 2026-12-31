package com.example.appupdater

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class TransferQueueTest {
    @Test fun transferShowsTheActualOffsetAtEachDigitBoundary() {
        fun listing(bytes: Long): Listing {
            val release = AvailableRelease(3, "1.2", "https://example.test/a.apk", "a".repeat(64), bytes)
            return Listing(Candidate("example.tv", release, emptySet(), 26, emptySet()), File("unused"))
        }
        val item = listing(75_209_344)
        item.downloadedBytes = 47_710_208
        assertEquals("63% · 45.5 MB / 71.7 MB", item.progressText)
        val large = listing(MAX_APK_BYTES)
        large.downloadedBytes = -1
        assertEquals("0% · 0.0 MB / 300.0 MB", large.progressText)
        large.downloadedBytes = 100L * 1024 * 1024
        assertEquals("33% · 100.0 MB / 300.0 MB", large.progressText)
        large.downloadedBytes = Long.MAX_VALUE
        assertEquals("100% · 300.0 MB / 300.0 MB", large.progressText)
        val small = listing(1024L * 1024 - 1)
        small.downloadedBytes = small.app.release.size
        assertEquals("100% · 1024.0 KB / 1024.0 KB", small.progressText)
    }

    @Test fun pendingInstallBadgeWinsUntilInstalledOrDiscarded() {
        val release = AvailableRelease(3, "1.2", "https://example.test/a.apk", "a".repeat(64), 1)
        val app = Candidate("example.tv", release, setOf("b".repeat(64)), 26, emptySet())
        val item = Listing(app, File("unused"))
        assertNull(item.ribbon)
        item.phase = Phase.CHECKING
        assertNull(item.ribbon)
        item.phase = Phase.READY
        assertEquals("待安装", item.ribbon)
        assertEquals("安装", item.action)
        item.installed = true
        item.newer = true
        assertEquals("待安装", item.ribbon)
        assertTrue("安装" in item.options())
        item.phase = Phase.IDLE
        assertEquals("可更新", item.ribbon)
        item.newer = false
        assertEquals("已安装", item.ribbon)
    }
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
