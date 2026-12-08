package com.github.toober77.ytpostimage

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** v1.6.1：edge-to-edge 系統列 insets 測試（模擬 Android 15 狀態列／導航列／鍵盤）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class InsetsRobolectricTest {
    private val statusBar = 72
    private val navBar = 132

    private fun insets(status: Int = statusBar, nav: Int = navBar, ime: Int = 0, cutoutTop: Int = 0): WindowInsetsCompat =
        WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, status, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, nav))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, ime))
            .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, cutoutTop, 0, 0))
            .build()

    private fun allViews(v: View): List<View> {
        val out = ArrayList<View>()
        out.add(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) out.addAll(allViews(v.getChildAt(i)))
        return out
    }

    private fun contentRoot(a: android.app.Activity): View =
        (a.findViewById<ViewGroup>(android.R.id.content)).getChildAt(0)

    /** view 在視窗座標中的上下緣。 */
    private fun windowY(v: View): Pair<Int, Int> {
        val loc = IntArray(2)
        v.getLocationInWindow(loc)
        return loc[1] to loc[1] + v.height
    }

    private fun player(): VideoPlayerActivity {
        val i = Intent(org.robolectric.RuntimeEnvironment.getApplication(), VideoPlayerActivity::class.java)
            .putExtra(VideoPlayerActivity.EXTRA_URL, "http://127.0.0.1:9/none.mp4")
        return Robolectric.buildActivity(VideoPlayerActivity::class.java, i).setup().get()
    }

    @Test fun playerControlsAvoidSystemBars() {
        val a = player()
        val decor = a.window.decorView
        val controls = decor.findViewWithTag<View>("player_controls")
        assertEquals(0, controls.paddingTop)
        ViewCompat.dispatchApplyWindowInsets(decor, insets())
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(statusBar, controls.paddingTop)
        assertEquals(navBar, controls.paddingBottom)

        val h = decor.height
        val close = allViews(controls).filterIsInstance<TextView>().first { it.text.toString() == "✕" }
        val seek = allViews(controls).filterIsInstance<SeekBar>().first()
        val playPause = allViews(controls).filterIsInstance<TextView>().first { it.contentDescription?.toString() == "播放／暫停" }
        val (ct, _) = windowY(close)
        assertTrue("close button below status bar: top=$ct", ct >= statusBar)
        for (v in listOf(seek, playPause)) {
            val (_, b) = windowY(v)
            assertTrue("control above nav bar: bottom=$b limit=${h - navBar}", b <= h - navBar)
        }
        // 再送一次相同 insets：不會累加
        ViewCompat.dispatchApplyWindowInsets(decor, insets())
        assertEquals(statusBar, controls.paddingTop)
        assertEquals(navBar, controls.paddingBottom)
        // 影片本身維持滿版
        val video = allViews(contentRoot(a)).filterIsInstance<android.widget.VideoView>().first()
        val root = contentRoot(a)
        assertEquals(0, root.paddingTop)
        assertEquals(0, root.paddingBottom)
        assertTrue(video.width > 0)
    }

    @Test fun playerCutoutLargerThanStatusBar() {
        val a = player()
        val decor = a.window.decorView
        ViewCompat.dispatchApplyWindowInsets(decor, insets(status = 40, cutoutTop = 110))
        assertEquals(110, decor.findViewWithTag<View>("player_controls").paddingTop)
    }

    @Test fun mainRootPadsBarsAndImeWithoutDoubling() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val root = contentRoot(a)
        val d = a.resources.displayMetrics.density
        val baseV = (4 * d + 0.5f).toInt()
        val baseH = (6 * d + 0.5f).toInt()
        ViewCompat.dispatchApplyWindowInsets(a.window.decorView, insets())
        assertEquals(baseV + statusBar, root.paddingTop)
        assertEquals(baseV + navBar, root.paddingBottom)
        assertEquals(baseH, root.paddingLeft)
        // 鍵盤比導航列高：底部用鍵盤高度
        ViewCompat.dispatchApplyWindowInsets(a.window.decorView, insets(ime = 900))
        assertEquals(baseV + 900, root.paddingBottom)
        // 重複派送不累加
        ViewCompat.dispatchApplyWindowInsets(a.window.decorView, insets(ime = 900))
        assertEquals(baseV + 900, root.paddingBottom)
        assertEquals(baseV + statusBar, root.paddingTop)
    }

    @Test fun editRootPadsBars() {
        val img = PostImage("test", "yt3.ggpht.com")
        EditStore.registerImages(listOf(img))
        val i = Intent(org.robolectric.RuntimeEnvironment.getApplication(), EditActivity::class.java)
            .putExtra(EditActivity.EXTRA_ID, "test").putExtra(EditActivity.EXTRA_HOST, "yt3.ggpht.com")
        val a = Robolectric.buildActivity(EditActivity::class.java, i).setup().get()
        val root = contentRoot(a)
        ViewCompat.dispatchApplyWindowInsets(a.window.decorView, insets())
        assertEquals(statusBar, root.paddingTop)
        assertEquals(navBar, root.paddingBottom)
        ViewCompat.dispatchApplyWindowInsets(a.window.decorView, insets(ime = 800))
        assertEquals(800, root.paddingBottom)
    }

    @Test fun playerScreenshotWithSimulatedInsets() {
        val a = player()
        val decor = a.window.decorView
        ViewCompat.dispatchApplyWindowInsets(decor, insets())
        val views = allViews(decor)
        val loading = views.filterIsInstance<TextView>().first { it.text.toString() == "載入影片中…" }.parent as View
        loading.visibility = View.GONE
        decor.measure(View.MeasureSpec.makeMeasureSpec(decor.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(decor.height, View.MeasureSpec.EXACTLY))
        decor.layout(0, 0, decor.width, decor.height)
        val bmp = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        decor.draw(c)
        // 畫出模擬的狀態列／導航列範圍（半透明紅色）方便檢查控制項沒有被蓋住
        val p = android.graphics.Paint().apply { color = 0x55FF0000 }
        c.drawRect(0f, 0f, decor.width.toFloat(), statusBar.toFloat(), p)
        c.drawRect(0f, (decor.height - navBar).toFloat(), decor.width.toFloat(), decor.height.toFloat(), p)
        val dir = File(System.getenv("YTPOST_SHOTS_V161") ?: "/workspace/release/YTPostImage-v1.6.1-screens").apply { mkdirs() }
        File(dir, "player_with_system_bar_insets.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SHOT ${File(dir, "player_with_system_bar_insets.png").absolutePath}")
    }
}
