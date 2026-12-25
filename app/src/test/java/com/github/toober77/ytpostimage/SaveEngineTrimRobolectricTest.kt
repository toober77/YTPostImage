package com.github.toober77.ytpostimage

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** v1.10.0：儲存時只有已裁切的影片才走精準裁切，並回報裁切進度、可中途取消。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SaveEngineTrimRobolectricTest {
    private val sec = 1_000_000L
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val defaultRunner = VideoTrimmer.trimRunner
    private lateinit var cache: File

    private fun mp4(size: Int): ByteArray {
        val b = ByteArray(size)
        b[3] = 0x18; "ftypisom".toByteArray().copyInto(b, 4)
        for (i in 12 until size) b[i] = (i % 251).toByte()
        return b
    }

    @Before fun setUp() {
        EditStore.clear()
        UiRobolectricTest.FakeMedia.reset()
        org.robolectric.Robolectric.setupContentProvider(UiRobolectricTest.FakeMedia::class.java, "media")
        cache = File.createTempFile("savecache", ".mp4").apply { writeBytes(mp4(4096)) }
    }

    @After fun tearDown() {
        VideoTrimmer.trimRunner = defaultRunner
        EditStore.clear()
    }

    private fun video(id: String, srv: TinyHttpServer) = PostImage(id, "127.0.0.1", null, null, MediaKind.VIDEO, srv.url("/v.mp4"))

    @Test fun untrimmedVideoBypassesTrimmer() {
        val srv = TinyHttpServer(mapOf("/v.mp4" to ("video/mp4" to mp4(2048))))
        try {
            var called = false
            VideoTrimmer.trimRunner = VideoTrimmer.TrimRunner { _, _, _, _, _, _, _, _ -> called = true }
            val v = video("sv_full", srv)
            val job = SaveJob(1, "ig_T", listOf(SaveItem(0, v, null, TrimSpec(0, 12 * sec, 12 * sec))), false)
            val r = SaveEngine.run(app, job, { false }) { }
            assertTrue(r.files.toString(), r.files[0].saved)
            assertFalse(called)
        } finally { srv.stop() }
    }

    @Test fun trimmedVideoCallsRunnerWithExactRangeAndReportsProgress() {
        val srv = TinyHttpServer(mapOf("/v.mp4" to ("video/mp4" to mp4(2048))))
        try {
            val v = video("sv_trim", srv)
            EditStore.setCachedVideo(v.id, cache)
            var range: Pair<Long, Long>? = null
            VideoTrimmer.trimRunner = VideoTrimmer.TrimRunner { _, i, o, s, e, _, _, p ->
                assertEquals(cache.absolutePath, i.absolutePath)
                range = s to e
                p(40)
                o.writeBytes(mp4(1024))
            }
            val seen = ArrayList<Int>()
            val job = SaveJob(2, "ig_T", listOf(SaveItem(0, v, null, TrimSpec(2_700_000, 8_300_000, 12 * sec))), false)
            val r = SaveEngine.run(app, job, { false }) { p -> if (p.trimPercent >= 0) seen.add(p.trimPercent) }
            assertTrue(r.files.toString(), r.files[0].saved)
            assertEquals(2_700_000L to 8_300_000L, range)
            assertEquals(listOf(40), seen)
        } finally { srv.stop() }
    }

    @Test fun cancelDuringTrimMarksCancelledAndDeletesTemp() {
        val srv = TinyHttpServer(mapOf("/v.mp4" to ("video/mp4" to mp4(2048))))
        try {
            val v = video("sv_cancel", srv)
            EditStore.setCachedVideo(v.id, cache)
            var cancel = false
            var tmpPath: String? = null
            VideoTrimmer.trimRunner = VideoTrimmer.TrimRunner { _, _, o, _, _, _, isCancelled, _ ->
                tmpPath = o.absolutePath
                o.writeBytes(mp4(512))
                cancel = true
                if (isCancelled()) throw SaveCancelledException()
            }
            val job = SaveJob(3, "ig_T", listOf(SaveItem(0, v, null, TrimSpec(1 * sec, 3 * sec, 12 * sec))), false)
            val r = SaveEngine.run(app, job, { cancel }) { }
            assertTrue(r.cancelled)
            assertFalse(r.files[0].saved)
            assertFalse(File(tmpPath!!).exists())
        } finally { srv.stop() }
    }
}
