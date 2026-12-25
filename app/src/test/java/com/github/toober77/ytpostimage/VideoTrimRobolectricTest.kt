package com.github.toober77.ytpostimage

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaExtractor
import android.media.MediaFormat
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.ByteBuffer

/** v1.8.0：影片裁切編輯器與主畫面影片編輯鈕。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class VideoTrimRobolectricTest {
    private val sec = 1_000_000L
    private val outDir = File("/workspace/release/YTPostImage-v1.8.0-screens").apply { mkdirs() }

    /** 12 秒、每 2 秒一個關鍵幀的假影片來源。 */
    class FakeSource(private val noSync: Boolean = false) : TrimSource {
        private val samples = (0 until 360).map { it to it * 1_000_000L / 30 }
        private var pos = 0
        override val trackCount = 1
        override fun trackMime(i: Int) = "video/avc"
        override fun trackFormat(i: Int): MediaFormat = MediaFormat().apply {
            setString(MediaFormat.KEY_MIME, "video/avc"); setLong(MediaFormat.KEY_DURATION, 12_000_000L)
        }
        override fun selectTrack(i: Int) { pos = 0 }
        override fun seekTo(timeUs: Long, mode: Int) {}
        override val sampleTime: Long get() = if (pos >= samples.size) -1 else samples[pos].second
        override val sampleFlags: Int get() = if (sampleTime >= 0 && samples[pos].first % 60 == 0 && !noSync) MediaExtractor.SAMPLE_FLAG_SYNC else 0
        override val sampleSize: Long get() = 4
        override fun readSampleData(buf: ByteBuffer, offset: Int) = 4
        override fun advance(): Boolean { pos++; return pos < samples.size }
        override fun release() {}
    }

    private lateinit var cache: File
    private val video = PostImage("ig_trimvid", "127.0.0.1", null, null, MediaKind.VIDEO, "http://127.0.0.1:9/v.mp4")

    @Before fun setup() {
        EditStore.clear()
        cache = File.createTempFile("trimcache", ".mp4").apply { writeBytes(ByteArray(2048)) }
        EditStore.registerImages(listOf(video))
        EditStore.setCachedVideo(video.id, cache)
        VideoTrimmer.sourceFactory = { FakeSource() }
    }

    @After fun tearDown() {
        VideoTrimmer.sourceFactory = { ExtractorSource(it) }
        EditStore.clear()
    }

    private fun allViews(v: View, out: MutableList<View> = ArrayList()): List<View> {
        out.add(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) out.addAll(allViews(v.getChildAt(i)))
        return out
    }

    private fun launch(): VideoTrimActivity {
        val i = Intent(RuntimeEnvironment.getApplication(), VideoTrimActivity::class.java).putExtra(VideoTrimActivity.EXTRA_ID, video.id)
        val a = Robolectric.buildActivity(VideoTrimActivity::class.java, i).setup().get()
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !a.doneEnabledForTest()) {
            shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(20)
        }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        return a
    }

    private fun btn(a: VideoTrimActivity, text: String) =
        allViews(a.window.decorView).filterIsInstance<Button>().first { it.text.toString() == text }

    private fun shot(v: View, name: String) {
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        File(outDir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SHOT ${File(outDir, name).absolutePath} ${v.width}x${v.height}")
    }

    @Test fun loadsKeyframesAndShowsFullRange() {
        val a = launch()
        assertTrue(a.doneEnabledForTest())
        assertEquals(listOf(0L, 2 * sec, 4 * sec, 6 * sec, 8 * sec, 10 * sec, 12 * sec), a.pointsForTest())
        val r = a.rangeForTest()
        assertEquals(0, r.startIndex)
        assertEquals(6, r.endIndex)
        assertEquals("0:00.0 – 0:12.0（12.0 秒）", a.timeTextForTest())
        assertTrue(allViews(a.window.decorView).filterIsInstance<TextView>().any { it.text.toString().contains("關鍵幀 6 個") })
    }

    @Test fun handlesSnapToKeyframesAndKeepOrder() {
        val a = launch()
        val r = a.rangeForTest()
        r.dragForTest(0, 2_700_000) // 接近 2 秒
        assertEquals(1, r.startIndex)
        r.dragForTest(1, 8_300_000) // 接近 8 秒
        assertEquals(4, r.endIndex)
        assertEquals("0:02.0 – 0:08.0（6.0 秒）", a.timeTextForTest())
        // 起點拖過終點 → 停在終點前一個吸附點
        r.dragForTest(0, 11_900_000)
        assertEquals(3, r.startIndex)
        // 終點拖到起點之前 → 停在起點後一個吸附點
        r.dragForTest(1, 0)
        assertEquals(4, r.endIndex)
        assertTrue(r.startIndex < r.endIndex)
        // 終點可以停在影片結尾
        r.dragForTest(1, 12 * sec)
        assertEquals(6, r.endIndex)
    }

    @Test fun doneStoresTrimAndReentryRestoresHandles() {
        val a = launch()
        val r = a.rangeForTest()
        r.dragForTest(0, 2 * sec)
        r.dragForTest(1, 10 * sec)
        btn(a, "完成").performClick()
        assertTrue(a.isFinishing)
        val t = EditStore.getTrim(video.id)!!
        assertEquals(2 * sec, t.startUs)
        assertEquals(10 * sec, t.endUs)
        assertEquals(12 * sec, t.durationUs)
        assertEquals(cache.absolutePath, t.cachePath)

        val b = launch()
        assertEquals(1, b.rangeForTest().startIndex)
        assertEquals(5, b.rangeForTest().endIndex)
        assertEquals("0:02.0 – 0:10.0（8.0 秒）", b.timeTextForTest())
    }

    @Test fun cancelDiscardsSessionEdits() {
        EditStore.setTrim(video.id, TrimSpec(2 * sec, 10 * sec, 12 * sec, cache.absolutePath))
        val a = launch()
        a.rangeForTest().dragForTest(0, 6 * sec)
        assertEquals(3, a.rangeForTest().startIndex)
        btn(a, "取消").performClick()
        assertTrue(a.isFinishing)
        assertEquals(2 * sec, EditStore.getTrim(video.id)!!.startUs)
    }

    @Test fun resetThenDoneClearsTrim() {
        EditStore.setTrim(video.id, TrimSpec(2 * sec, 10 * sec, 12 * sec, cache.absolutePath))
        val a = launch()
        btn(a, "重設").performClick()
        assertEquals(0, a.rangeForTest().startIndex)
        assertEquals(6, a.rangeForTest().endIndex)
        // 重設後按取消：保留原本的裁切
        assertNotNull(EditStore.getTrim(video.id))
        btn(a, "完成").performClick()
        assertNull(EditStore.getTrim(video.id))
    }

    @Test fun noKeyframesShowsMessageAndFallbackPoints() {
        VideoTrimmer.sourceFactory = { FakeSource(noSync = true) }
        val a = launch()
        assertEquals(listOf(0L, 12 * sec), a.pointsForTest())
        assertTrue(a.messageForTest(), a.messageForTest().contains("找不到關鍵幀"))
    }

    @Test fun editorAvoidsSystemBars() {
        val a = launch()
        val decor = a.window.decorView
        val root = (a.findViewById<ViewGroup>(android.R.id.content)).getChildAt(0)
        ViewCompat.dispatchApplyWindowInsets(decor, WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 72, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 132))
            .build())
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(72, root.paddingTop)
        assertEquals(132, root.paddingBottom)
        val cancel = btn(a, "取消")
        val loc = IntArray(2); cancel.getLocationInWindow(loc)
        assertTrue("cancel below status bar", loc[1] >= 72)
        val reset = btn(a, "重設")
        reset.getLocationInWindow(loc)
        assertTrue("reset above nav bar", loc[1] + reset.height <= decor.height - 132)
    }

    @Test fun screenshot() {
        val a = launch()
        val r = a.rangeForTest()
        r.dragForTest(0, 2 * sec)
        r.dragForTest(1, 10 * sec)
        ViewCompat.dispatchApplyWindowInsets(a.window.decorView, WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 72, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 132))
            .build())
        shadowOf(android.os.Looper.getMainLooper()).idle()
        // 預覽區畫一個示意畫面（Robolectric 不會真的解碼影片）
        val tv = allViews(a.window.decorView).filterIsInstance<android.view.TextureView>().firstOrNull()
        a.hideLoadingForTest()
        shot(a.window.decorView, "video_trim.png")
        assertNotNull(tv)
    }

    // ---------- 主畫面 ----------
    private fun solid(w: Int, h: Int, color: Int): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
        Canvas(it).drawColor(color)
    }

    @Test fun mainScreenShowsEditButtonOnVideoAndTrimBadge() {
        val photo = PostImage("ig_photo", "127.0.0.1", "http://127.0.0.1:9/p.jpg", null)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.showImagesForTest(listOf(video, photo), "ig_TRIM")
        a.seedThumb(video, solid(360, 640, 0xFF335577.toInt()))
        a.seedThumb(photo, solid(640, 480, 0xFF775533.toInt()))
        repeat(20) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(20) }
        val edits = allViews(a.window.decorView).filter { it is android.widget.ImageView && it.contentDescription == "編輯" }
        assertEquals(2, edits.size)
        assertTrue(edits.all { it.visibility == View.VISIBLE })
        val play = a.playButtonForTest(0)!!
        assertEquals(View.VISIBLE, play.visibility)

        // 影片的編輯鈕開啟裁切編輯器
        edits.first { it.parent.let { p -> allViews(p as View).any { v -> v === play } } }.performClick()
        val next = shadowOf(a).nextStartedActivityForResult
        assertNotNull(next)
        assertEquals(VideoTrimActivity::class.java.name, next.intent.component!!.className)
        assertEquals(video.id, next.intent.getStringExtra(VideoTrimActivity.EXTRA_ID))

        // 播放鈕仍然開啟播放器
        play.performClick()
        val next2 = shadowOf(a).nextStartedActivity
        assertEquals(VideoPlayerActivity::class.java.name, next2.component!!.className)

        // 已裁切徽章
        EditStore.setTrim(video.id, TrimSpec(2 * sec, 10 * sec, 12 * sec))
        a.showImagesForTest(listOf(video, photo), "ig_TRIM")
        repeat(10) { shadowOf(android.os.Looper.getMainLooper()).idle() }
        val badges = allViews(a.window.decorView).filterIsInstance<TextView>().filter { it.visibility == View.VISIBLE && it.text.toString().startsWith("已裁切") }
        assertEquals(1, badges.size)
        assertEquals("已裁切 8.0 秒", badges[0].text.toString())
        shot(a.window.decorView, "main_video_edit_button.png")
        assertFalse(a.isFinishing)
    }
}
