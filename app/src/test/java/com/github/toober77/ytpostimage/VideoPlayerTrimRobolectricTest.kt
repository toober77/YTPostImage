package com.github.toober77.ytpostimage

import android.content.Intent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** v1.10.0：外部播放器套用已儲存的裁切。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoPlayerTrimRobolectricTest {
    private val sec = 1_000_000L
    private val id = "ig_playtrim"
    private val url = "http://127.0.0.1:9/v.mp4"
    private lateinit var cache: File

    @Before fun setUp() {
        EditStore.clear()
        cache = File.createTempFile("playcache", ".mp4").apply { writeBytes(ByteArray(1024)) }
    }

    @After fun tearDown() { EditStore.clear(); cache.delete() }

    private fun launch(withId: Boolean = true): VideoPlayerActivity {
        val i = Intent(RuntimeEnvironment.getApplication(), VideoPlayerActivity::class.java).putExtra(VideoPlayerActivity.EXTRA_URL, url)
        if (withId) i.putExtra(VideoPlayerActivity.EXTRA_ID, id)
        return Robolectric.buildActivity(VideoPlayerActivity::class.java, i).setup().get()
    }

    @Test fun noTrimStreamsUrlAndKeepsFullBehavior() {
        val a = launch()
        assertFalse(a.trimmedForTest())
        assertEquals(url, a.sourceForTest)
    }

    @Test fun fullTrimIsIgnored() {
        EditStore.setTrim(id, TrimSpec(0, 12 * sec, 12 * sec))
        val a = launch()
        assertFalse(a.trimmedForTest())
        assertEquals(url, a.sourceForTest)
    }

    @Test fun trimmedUsesCachedFileAndClampsWindow() {
        EditStore.setCachedVideo(id, cache)
        EditStore.setTrim(id, TrimSpec(2 * sec, 8 * sec, 12 * sec, cache.absolutePath))
        val a = launch()
        assertTrue(a.trimmedForTest())
        assertEquals(2000 to 8000, a.trimWindowForTest())
        assertEquals(cache.absolutePath, a.sourceForTest)
    }

    @Test fun trimmedWithoutCacheFallsBackToStreaming() {
        EditStore.setTrim(id, TrimSpec(2 * sec, 8 * sec, 12 * sec, "/nonexistent/x.mp4"))
        val a = launch()
        assertTrue(a.trimmedForTest())
        assertEquals(url, a.sourceForTest)
    }

    @Test fun trimmedUsesTrimCachePathWhenStoreCacheMissing() {
        EditStore.setTrim(id, TrimSpec(1 * sec, 3 * sec, 12 * sec, cache.absolutePath))
        val a = launch()
        assertEquals(cache.absolutePath, a.sourceForTest)
    }

    @Test fun seekBarMapsToTrimmedSpan() {
        EditStore.setTrim(id, TrimSpec(2 * sec, 8 * sec, 12 * sec))
        val a = launch()
        assertEquals(2000, a.progressToMsForTest(0))
        assertEquals(5000, a.progressToMsForTest(500))
        assertEquals(8000, a.progressToMsForTest(1000))
    }

    @Test fun missingIdKeepsStreaming() {
        EditStore.setTrim(id, TrimSpec(2 * sec, 8 * sec, 12 * sec))
        val a = launch(withId = false)
        assertFalse(a.trimmedForTest())
        assertEquals(url, a.sourceForTest)
    }

    @Test fun mainScreenPassesVideoIdToPlayer() {
        val video = PostImage(id, "127.0.0.1", null, null, MediaKind.VIDEO, url)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.showImagesForTest(listOf(video), "ig_PLAY")
        val play = a.playButtonForTest(0)!!
        play.performClick()
        val next = shadowOf(a).nextStartedActivity
        assertEquals(VideoPlayerActivity::class.java.name, next.component!!.className)
        assertEquals(id, next.getStringExtra(VideoPlayerActivity.EXTRA_ID))
        assertEquals(url, next.getStringExtra(VideoPlayerActivity.EXTRA_URL))
    }
}
