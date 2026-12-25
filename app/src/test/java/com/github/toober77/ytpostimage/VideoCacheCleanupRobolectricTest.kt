package com.github.toober77.ytpostimage

import android.app.Application
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

/** 啟動自動清理 cacheDir/video_trim 殘留影片暫存檔，以及使用中檔案的保護。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoCacheCleanupRobolectricTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val dir get() = File(app.cacheDir, "video_trim")
    private val hour = 60 * 60 * 1000L

    private fun nameFor(id: String) =
        MessageDigest.getInstance("SHA-1").digest(id.toByteArray()).joinToString("") { "%02x".format(it) } + ".mp4"

    private fun file(name: String, size: Int = 100, ageMs: Long = 0): File =
        File(dir.apply { mkdirs() }, name).apply {
            writeBytes(ByteArray(size) { 1 })
            if (ageMs > 0) setLastModified(System.currentTimeMillis() - ageMs)
        }

    private fun names() = dir.listFiles()?.map { it.name }?.sorted() ?: emptyList()

    @Before fun setup() {
        EditStore.clear()
        VideoCache.resetForTest()
        dir.deleteRecursively()
    }

    @After fun tearDown() {
        EditStore.clear()
        VideoCache.resetForTest()
        dir.deleteRecursively()
    }

    /** 模擬「上次行程留下檔案 → 行程重新啟動」：先放檔案，再觸發啟動清理並等背景執行緒結束。 */
    private fun simulateStartup() {
        VideoCache.startStartupCleanup(app)
        val t = VideoCache.startupThread
        assertNotNull("啟動清理應在背景執行緒執行", t)
        assertFalse("不在主執行緒執行", t!!.name == Thread.currentThread().name)
        t.join(10_000)
        assertFalse(t.isAlive)
    }

    @Test fun applicationClassTriggersStartupCleanup() {
        assertTrue("Manifest 應使用 App", app is App)
        // Robolectric 建立 Application 時已執行 App.onCreate → 已排程啟動清理
        assertTrue(VideoCache.startupCleanupStarted)
    }

    @Test fun startupDeletesLeftoversFromPreviousRun() {
        file("aaaa.mp4")
        file("bbbb.mp4.part")
        file("cccc.tmp")
        simulateStartup()
        assertEquals(emptyList<String>(), names())
    }

    @Test fun startupKeepsFilesReferencedByEditStore() {
        val kept = file(nameFor("v1"))
        val keptByTrim = file(nameFor("v2"))
        val orphan = file(nameFor("v3"))
        EditStore.setCachedVideo("v1", kept)
        EditStore.setTrim("v2", TrimSpec(1_000_000, 2_000_000, 3_000_000, keptByTrim.absolutePath))
        simulateStartup()
        assertTrue(kept.exists())
        assertTrue(keptByTrim.exists())
        assertFalse(orphan.exists())
    }

    @Test fun startupKeepsLeftoverReusedByThisRun() {
        val id = "reuse"
        val reused = file(nameFor(id))
        val orphan = file("orphan.mp4")
        // 啟動時記錄既有檔案，但背景清理還沒執行
        VideoCache.captureStartupFilesForTest(app)
        // 清理前，編輯器重用了上次留下的完整檔案（內容與修改時間都不變）
        val got = VideoCache.getOrDownload(app, id, "http://127.0.0.1:9/none", null)
        assertEquals(reused.absolutePath, got.absolutePath)
        VideoCache.cleanup(app)
        assertTrue(reused.exists())
        assertFalse(orphan.exists())
    }

    @Test fun startupKeepsDownloadInProgress() {
        val id = "downloading"
        val server = TinyHttpServer(mapOf("/v.mp4" to ("video/mp4" to ByteArray(5000) { 2 })))
        server.stall.add("/v.mp4")
        val part = file(nameFor(id) + ".part", size = 10) // 上次留下的半成品，這次下載會覆寫同一個檔名
        val orphan = file("orphan.mp4")
        val result = arrayOfNulls<Any>(1)
        val worker = Thread {
            result[0] = try { VideoCache.getOrDownload(app, id, server.url("/v.mp4"), null) } catch (e: Throwable) { e }
        }
        try {
            worker.start()
            // 等下載開始寫入 .part
            val end = System.currentTimeMillis() + 5000
            while ((server.hits["/v.mp4"] ?: 0) == 0 && System.currentTimeMillis() < end) Thread.sleep(20)
            assertTrue((server.hits["/v.mp4"] ?: 0) > 0)
            simulateStartup()
            assertTrue("下載中的 .part 不可刪", part.exists())
            assertFalse(orphan.exists())
        } finally {
            worker.interrupt()
            server.stop()
            worker.join(5000)
        }
    }

    @Test fun filesCreatedAfterStartupAreKept() {
        VideoCache.startStartupCleanup(app)
        VideoCache.startupThread!!.join(10_000)
        // 啟動後才出現、且不經 VideoCache 的檔案（模擬其他流程），不會被啟動清理誤刪
        val fresh = file("fresh.mp4")
        VideoCache.cleanup(app)
        assertTrue(fresh.exists())
    }

    @Test fun ageCapDeletesOldUnprotectedOnly() {
        VideoCache.startStartupCleanup(app)
        VideoCache.startupThread!!.join(10_000)
        val old = file("old.mp4", ageMs = 25 * hour)
        val oldKept = file(nameFor("k"), ageMs = 25 * hour)
        val recent = file("recent.mp4", ageMs = 2 * hour)
        EditStore.setCachedVideo("k", oldKept)
        VideoCache.cleanup(app)
        assertFalse(old.exists())
        assertTrue(oldKept.exists())
        assertTrue(recent.exists())
    }

    @Test fun sizeCapEvictsOldestUnprotectedOnly() {
        VideoCache.startStartupCleanup(app)
        VideoCache.startupThread!!.join(10_000)
        val a = file("a.mp4", size = 1000, ageMs = 5 * hour)
        val b = file("b.mp4", size = 1000, ageMs = 4 * hour)
        val c = file("c.mp4", size = 1000, ageMs = 3 * hour)
        val kept = file(nameFor("k"), size = 5000, ageMs = 6 * hour)
        EditStore.setCachedVideo("k", kept)
        VideoCache.cleanup(app, maxBytes = 2500)
        assertFalse("最舊的先刪", a.exists())
        assertTrue(b.exists())
        assertTrue(c.exists())
        assertTrue("受保護的不列入也不刪", kept.exists())
    }
}
