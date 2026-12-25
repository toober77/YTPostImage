package com.github.toober77.ytpostimage

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.widget.Button
import android.widget.SeekBar
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 以 Robolectric（NATIVE 繪圖）在無頭環境檢查版面、編輯器與「旋轉＋裁切套用到原圖」。
 * 截圖輸出到 build/screens/（環境變數 YTPOST_SHOTS 指定其他目錄）。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class UiRobolectricTest {
    private val outDir = File(System.getenv("YTPOST_SHOTS") ?: "build/screens").apply { mkdirs() }

    companion object {
        private val startedServices = HashMap<String, org.robolectric.android.controller.ServiceController<SaveService>>()
    }

    /**
     * Robolectric 不會自動建立 startForegroundService 啟動的服務；
     * 這裡把待處理的服務 Intent 交給 SaveService（START 建立服務，CANCEL 轉給執行中的服務）。
     */
    private fun driveSaveService() {
        val app = RuntimeEnvironment.getApplication()
        while (true) {
            val i = shadowOf(app).nextStartedService ?: break
            if (i.component?.className != SaveService::class.java.name) continue
            if (i.action == SaveService.ACTION_CANCEL) {
                startedServices.values.lastOrNull()?.get()?.let { it.onStartCommand(i, 0, 1) }
            } else {
                val c = Robolectric.buildService(SaveService::class.java, i).create()
                c.get().onStartCommand(i, 0, 1)
                startedServices["s"] = c
            }
        }
    }

    @Before fun reset() {
        EditStore.clear()
        // v1.7.0：既有儲存測試假設通知權限已授予（權限請求另有測試）
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun synthetic(w: Int, h: Int): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // 四象限不同顏色，方便驗證旋轉方向
        p.color = Color.RED; c.drawRect(0f, 0f, w / 2f, h / 2f, p)        // 左上 紅
        p.color = Color.GREEN; c.drawRect(w / 2f, 0f, w.toFloat(), h / 2f, p) // 右上 綠
        p.color = Color.BLUE; c.drawRect(0f, h / 2f, w / 2f, h.toFloat(), p)  // 左下 藍
        p.color = Color.YELLOW; c.drawRect(w / 2f, h / 2f, w.toFloat(), h.toFloat(), p) // 右下 黃
        p.color = Color.BLACK; p.textSize = w / 8f
        c.drawText("TOP", w * 0.1f, h * 0.2f, p)
        return b
    }

    private fun jpeg(b: Bitmap, q: Int = 95): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()
    private fun png(b: Bitmap): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    private fun near(c: Int, expected: Int, tol: Int = 40): Boolean =
        Math.abs(Color.red(c) - Color.red(expected)) <= tol && Math.abs(Color.green(c) - Color.green(expected)) <= tol && Math.abs(Color.blue(c) - Color.blue(expected)) <= tol

    private fun shot(v: View, name: String) {
        val w = v.width.takeIf { it > 0 } ?: 1080
        val h = v.height.takeIf { it > 0 } ?: 2337
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        File(outDir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SHOT ${File(outDir, name).absolutePath} ${w}x$h")
    }

    // ---------- ImageEditor：真正的像素驗證 ----------

    @Test fun applyRotate90Cw() {
        val src = DownloadedImage(png(synthetic(400, 200)), "image/png", "x")
        val st = EditState(400, 200, 1, 0.0, CropRect(0.0, 0.0, 200.0, 400.0)) // 順時針 90° 後畫布 200x400
        val out = ImageEditor.apply(src, st)
        assertEquals(1, out.downscale)
        val bmp = BitmapFactory.decodeByteArray(out.image.bytes, 0, out.image.bytes.size)
        assertEquals(200, bmp.width); assertEquals(400, bmp.height)
        // 原：左上紅、右上綠、左下藍、右下黃 → 順時針 90°：左上=藍、右上=紅、左下=黃、右下=綠
        assertTrue("top-right red", near(bmp.getPixel(180, 20), Color.RED))
        assertTrue("bottom-left yellow", near(bmp.getPixel(20, 380), Color.YELLOW))
        assertTrue("top-left blue", near(bmp.getPixel(20, 20), Color.BLUE))
        assertTrue("bottom-right green", near(bmp.getPixel(180, 380), Color.GREEN))
        assertEquals("image/png", out.image.contentType)
    }

    @Test fun applyCropOnlyJpeg() {
        val src = DownloadedImage(jpeg(synthetic(400, 800)), "image/jpeg", "x")
        // 9:16 取右下角 200x355
        val crop = CropRect(200.0, 445.0, 400.0, 800.0)
        val st = EditState(400, 800, 0, 0.0, crop)
        val out = ImageEditor.apply(src, st)
        val bmp = BitmapFactory.decodeByteArray(out.image.bytes, 0, out.image.bytes.size)
        assertEquals(200, bmp.width); assertEquals(355, bmp.height)
        assertTrue(near(bmp.getPixel(100, 100), Color.YELLOW))
        assertEquals("image/jpeg", out.image.contentType)
        assertEquals("jpg", out.image.extension)
    }

    @Test fun applyFineRotationHasNoBlankCorners() {
        val src = DownloadedImage(jpeg(synthetic(600, 800)), "image/jpeg", "x")
        val crop = EditMath.largestCentered(600.0, 800.0, 7.5, 9.0 / 16)
        val st = EditState(600, 800, 0, 7.5, crop)
        val out = ImageEditor.apply(src, st)
        val bmp = BitmapFactory.decodeByteArray(out.image.bytes, 0, out.image.bytes.size)
        val (ow, oh) = EditMath.outputSize(crop)
        assertEquals(ow, bmp.width); assertEquals(oh, bmp.height)
        // 四個角的像素都不應是（JPEG 填的）黑色背景
        for ((x, y) in listOf(2 to 2, bmp.width - 3 to 2, 2 to bmp.height - 3, bmp.width - 3 to bmp.height - 3)) {
            val c = bmp.getPixel(x, y)
            assertTrue("corner $x,$y = ${Integer.toHexString(c)}", Color.red(c) + Color.green(c) + Color.blue(c) > 150)
        }
    }

    @Test fun boundsReader() {
        assertEquals(400 to 200, ImageEditor.bounds(png(synthetic(400, 200))))
    }

    // ---------- EditActivity ----------

    private fun launchEditor(id: String, w: Int, h: Int): org.robolectric.android.controller.ActivityController<EditActivity> {
        EditStore.seedOriginal(id, DownloadedImage(jpeg(synthetic(w, h)), "image/jpeg", "x"))
        val intent = Intent(RuntimeEnvironment.getApplication(), EditActivity::class.java)
            .putExtra(EditActivity.EXTRA_ID, id).putExtra(EditActivity.EXTRA_HOST, "yt3.ggpht.com")
        return Robolectric.buildActivity(EditActivity::class.java, intent).setup()
    }

    private fun waitLoaded(ctrl: org.robolectric.android.controller.ActivityController<EditActivity>) {
        val a = ctrl.get()
        val done = a.findViewById<View>(android.R.id.content)
        repeat(100) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (findDone(done)?.isEnabled == true) return
            Thread.sleep(50)
        }
    }

    private fun allButtons(v: View, out: MutableList<Button> = ArrayList()): List<Button> {
        if (v is Button) out.add(v)
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) allButtons(v.getChildAt(i), out)
        return out
    }
    private fun findDone(root: View) = allButtons(root).firstOrNull { it.text == "完成" }
    private fun btn(a: Activity, text: String) = allButtons(a.findViewById(android.R.id.content)).first { it.text.toString().contains(text) }

    @Test fun editorFlow() {
        val id = "A".repeat(50)
        val ctrl = launchEditor(id, 1536, 2048)
        waitLoaded(ctrl)
        val a = ctrl.get()
        val root = a.window.decorView
        shot(root, "editor_initial.png")

        // 9:16
        btn(a, "9:16").performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        // 順時針 90° 後再微調 + 歸零
        btn(a, "⟳").performClick()
        val seek = allViews(root).filterIsInstance<SeekBar>().first()
        seek.progress = 45 * 10 + 85 // +8.5°
        val l = SeekBar::class.java.getDeclaredField("mOnSeekBarChangeListener").apply { isAccessible = true }.get(seek) as SeekBar.OnSeekBarChangeListener
        l.onProgressChanged(seek, seek.progress, true)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        shot(root, "editor_rotated.png")
        val cv = allViews(root).filterIsInstance<CropView>().first().state!!
        assertEquals("rotated crop keeps 9:16", 9.0 / 16, cv.crop.width / cv.crop.height, 1e-3)
        assertEquals(1, cv.quarter)
        assertEquals(8.5, cv.fine, 1e-6)

        btn(a, "歸零").performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(45 * 10, seek.progress)
        shot(root, "editor_reset.png")

        btn(a, "完成").performClick()
        val st = EditStore.getEdit(id)
        assertNotNull(st)
        assertEquals(0, st!!.quarter)
        assertEquals(0.0, st.fine, 1e-9)
        assertEquals(EditState.MODE_9_16, st.mode)
        assertEquals(9.0 / 16, st.crop.width / st.crop.height, 1e-3)
        assertTrue(a.isFinishing)
    }

    @Test fun editorCancelKeepsNothing() {
        val id = "B".repeat(50)
        val ctrl = launchEditor(id, 800, 600)
        waitLoaded(ctrl)
        val a = ctrl.get()
        btn(a, "⟳").performClick()
        btn(a, "取消").performClick()
        assertEquals(null, EditStore.getEdit(id))
        assertTrue(a.isFinishing)
    }

    @Test fun editorIdentityIsNotStored() {
        val id = "C".repeat(50)
        val ctrl = launchEditor(id, 800, 600)
        waitLoaded(ctrl)
        btn(ctrl.get(), "完成").performClick()
        assertEquals(null, EditStore.getEdit(id))
    }

    @Test fun editorRestoresPreviousState() {
        val id = "D".repeat(50)
        val first = launchEditor(id, 1536, 2048)
        waitLoaded(first)
        btn(first.get(), "2:3").performClick()
        btn(first.get(), "⟲").performClick()
        btn(first.get(), "完成").performClick()
        val saved = EditStore.getEdit(id)!!
        assertEquals(3, saved.quarter)
        assertEquals(EditState.MODE_2_3, saved.mode)
        val second = launchEditor(id, 1536, 2048)
        waitLoaded(second)
        btn(second.get(), "完成").performClick()
        val again = EditStore.getEdit(id)!!
        assertEquals(saved.quarter, again.quarter)
        assertEquals(saved.crop.width, again.crop.width, 1.0)
    }

    private fun allViews(v: View, out: MutableList<View> = ArrayList()): List<View> {
        out.add(v)
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) allViews(v.getChildAt(i), out)
        return out
    }

    // ---------- MainActivity 版面 ----------

    private fun solid(w: Int, h: Int, color: Int, label: String): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(color)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE; textSize = w / 5f }
        c.drawText(label, w * 0.1f, h / 2f, p)
        return b
    }

    private fun editButtons(root: View) = allViews(root).filter { it is android.widget.ImageView && it.contentDescription == "編輯" }

    private fun makeMain(ratios: List<Pair<Int, Int>>): Triple<org.robolectric.android.controller.ActivityController<MainActivity>, List<PostImage>, String> {
        val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = ctrl.get()
        val ids = ratios.indices.map { ('a' + it).toString().repeat(50) }
        val imgs = ids.map { PostImage(it, "yt3.ggpht.com") }
        val colors = listOf(0xFF1565C0, 0xFF2E7D32, 0xFF6A1B9A, 0xFFEF6C00, 0xFF00838F, 0xFFAD1457).map { it.toInt() }
        imgs.forEachIndexed { i, img -> a.seedThumb(img, solid(ratios[i].first, ratios[i].second, colors[i % colors.size], "${i + 1}")) }
        a.showImagesForTest(imgs, "UgkxTestPost0000000")
        shadowOf(android.os.Looper.getMainLooper()).idle()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        return Triple(ctrl, imgs, "UgkxTestPost0000000")
    }

    @Test fun mainScreenLayoutKeepsAspectRatios() {
        val ratios = listOf(1080 to 1080, 810 to 1080, 1080 to 608, 810 to 1080, 640 to 427)
        val (ctrl, _, _) = makeMain(ratios)
        val a = ctrl.get()
        shot(a.window.decorView, "main_grid.png")
        ratios.forEachIndexed { i, (w, h) ->
            assertEquals("cell $i aspect", h.toDouble() / w, a.cellAspectForTest(i), 1e-2)
        }
        assertTrue(allButtons(a.window.decorView).any { it.text.toString().contains("儲存 5 張") })
        assertEquals(5, editButtons(a.window.decorView).size)
    }

    @Test fun noLongPressAndTapTogglesSelection() {
        val (ctrl, _, _) = makeMain(listOf(1080 to 1080, 810 to 1080))
        val a = ctrl.get()
        val cell = (editButtons(a.window.decorView)[0].parent as View)
        assertTrue(!cell.isLongClickable)
        assertTrue(cell.isClickable)
        cell.performClick()
        assertTrue(allButtons(a.window.decorView).any { it.text.toString() == "儲存 1 張" })
        cell.performClick()
        assertTrue(allButtons(a.window.decorView).any { it.text.toString() == "儲存 2 張" })
    }

    @Test fun editButtonOpensEditor() {
        val (ctrl, imgs, _) = makeMain(listOf(1080 to 1080, 810 to 1080))
        val a = ctrl.get()
        editButtons(a.window.decorView)[1].performClick()
        val started = shadowOf(a).nextStartedActivity
        assertEquals(EditActivity::class.java.name, started.component!!.className)
        assertEquals(imgs[1].id, started.getStringExtra(EditActivity.EXTRA_ID))
    }

    @Test fun editedThumbnailShowsEditedResultAndResetsToOriginal() {
        val (ctrl, imgs, _) = makeMain(listOf(1080 to 1080, 810 to 1080, 1080 to 608))
        val a = ctrl.get()
        val id = imgs[1].id
        // 原圖 810x1080（直式）；編輯：9:16 裁切 + 順時針 90°
        val origAspect = a.cellAspectForTest(1)
        assertEquals(1080.0 / 810, origAspect, 1e-2)
        EditStore.seedOriginal(id, DownloadedImage(jpeg(synthetic(1536, 2048)), "image/jpeg", "x"))
        val ed = launchEditor(id, 1536, 2048)
        waitLoaded(ed)
        val e = ed.get()
        btn(e, "9:16").performClick()
        btn(e, "⟳").performClick()
        btn(e, "完成").performClick()
        val st = EditStore.getEdit(id)!!
        val thumb = EditStore.getEditedThumb(id)
        assertNotNull(thumb)
        assertTrue("edited thumb max side <= 900", maxOf(thumb!!.width, thumb.height) <= 900)
        assertEquals(st.crop.height / st.crop.width, thumb.height.toDouble() / thumb.width, 2e-2)
        // 回到主畫面：縮圖變成編輯後的比例（9:16 鎖定、旋轉後仍直式 16/9 高寬比）
        ctrl.pause().resume()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        val newAspect = a.cellAspectForTest(1)
        assertEquals(16.0 / 9, newAspect, 2e-2)
        assertTrue(a.cellBitmapForTest(1) === thumb)
        shot(a.window.decorView, "main_edited.png")
        // 徽章可見
        assertTrue(allViews(a.window.decorView).any { it is android.widget.TextView && it.text == "已編輯" && it.visibility == View.VISIBLE })

        // 重設成沒編輯 → 回到原圖
        val ed2 = launchEditor(id, 1536, 2048)
        waitLoaded(ed2)
        btn(ed2.get(), "歸零").performClick()
        btn(ed2.get(), "自訂").performClick()
        btn(ed2.get(), "重設").performClick()
        btn(ed2.get(), "完成").performClick()
        assertEquals(null, EditStore.getEdit(id))
        assertEquals(null, EditStore.getEditedThumb(id))
        ctrl.pause().resume()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        assertEquals(origAspect, a.cellAspectForTest(1), 1e-2)
        assertTrue(allViews(a.window.decorView).none { it is android.widget.TextView && it.text == "已編輯" && it.visibility == View.VISIBLE })
    }

    @Test fun cancelledEditKeepsOriginalThumbnail() {
        val (ctrl, imgs, _) = makeMain(listOf(1080 to 1080, 810 to 1080))
        val a = ctrl.get()
        val id = imgs[1].id
        EditStore.seedOriginal(id, DownloadedImage(jpeg(synthetic(810, 1080)), "image/jpeg", "x"))
        val ed = launchEditor(id, 810, 1080)
        waitLoaded(ed)
        btn(ed.get(), "⟳").performClick()
        btn(ed.get(), "取消").performClick()
        ctrl.pause().resume()
        assertEquals(1080.0 / 810, a.cellAspectForTest(1), 1e-2)
        assertNull(EditStore.getEditedThumb(id))
    }

    /** 連真實 YouTube 的截圖（需 YTPOST_LIVE=貼文ID[,貼文ID…]）。 */
    @Test fun liveShots() {
        val pids = System.getenv("YTPOST_LIVE")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        org.junit.Assume.assumeTrue(!pids.isNullOrEmpty())
        pids!!.forEachIndexed { n, pid ->
            EditStore.clear()
            val link = LinkParser.parse(pid)!!
            val imgs = when (link) {
                is Link.YouTube -> PostParser.parseImages(YouTubeClient.fetchHtml(link.canonicalUrl), link.postId)
                is Link.Instagram -> InstagramParser.parse(YouTubeClient.fetchInstagramEmbed(link.link), link.link).images
                is Link.Threads -> ThreadsParser.parse(YouTubeClient.fetchThreadsEmbed(link.link), link.link.code ?: "").media
                is Link.Facebook -> FacebookLoader.load(link.link, FacebookClientSource).media
            }
            val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
            val a = ctrl.get()
            a.showImagesForTest(imgs, link.filePrefix)
            repeat(160) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(50) }
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
            println("LIVE $pid images=${imgs.size} aspects=" + imgs.indices.joinToString { "%.2f".format(a.cellAspectForTest(it)) })
            shot(a.window.decorView, "${if (link is Link.Instagram) "ig" else "yt"}_main_${n + 1}.png")
            // 編輯第 2 張（9:16 + 順時針 90° + 微調 -3°），回主畫面截圖
            val target = imgs[minOf(1, imgs.size - 1)]
            val intent = Intent(RuntimeEnvironment.getApplication(), EditActivity::class.java)
                .putExtra(EditActivity.EXTRA_ID, target.id).putExtra(EditActivity.EXTRA_HOST, target.host)
            val ed = Robolectric.buildActivity(EditActivity::class.java, intent).setup()
            waitLoaded(ed)
            assertNotNull("editor loaded original", EditStore.image(target.id))
            val e = ed.get()
            btn(e, "9:16").performClick()
            val seek = allViews(e.window.decorView).filterIsInstance<SeekBar>().first()
            seek.progress = 45 * 10 - 30
            val l = SeekBar::class.java.getDeclaredField("mOnSeekBarChangeListener").apply { isAccessible = true }.get(seek) as SeekBar.OnSeekBarChangeListener
            l.onProgressChanged(seek, seek.progress, true)
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (n == 0) shot(e.window.decorView, "live_editor.png")
            btn(e, "完成").performClick()
            ctrl.pause().resume()
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
            shot(a.window.decorView, "${if (link is Link.Instagram) "ig" else "yt"}_main_${n + 1}_edited.png")
        }
    }

    // ---------- 儲存流程（含自動關閉）----------

    class FakeMedia : android.content.ContentProvider() {
        companion object {
            val saved = ArrayList<Pair<String, File>>()
            var failInsert = false
            val failNames = HashSet<String>()
            /** 每個項目的中繼資料（集合路徑、MIME、相對路徑、插入時的 IS_PENDING）。 */
            val collections = ArrayList<String>()
            val mimes = ArrayList<String?>()
            val paths = ArrayList<String?>()
            val pendingAtInsert = ArrayList<Int?>()
            /** 已發佈（IS_PENDING 改為 0）與已刪除的項目名稱。 */
            val published = ArrayList<String>()
            val deleted = ArrayList<String>()
            fun reset() {
                saved.forEach { it.second.delete() }
                saved.clear(); failInsert = false; failNames.clear()
                collections.clear(); mimes.clear(); paths.clear(); pendingAtInsert.clear(); published.clear(); deleted.clear()
            }
            private fun idx(u: android.net.Uri) = u.lastPathSegment!!.toInt() - 1
        }
        override fun onCreate() = true
        override fun query(u: android.net.Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): android.database.Cursor? = null
        override fun getType(u: android.net.Uri): String? = null
        override fun insert(u: android.net.Uri, v: android.content.ContentValues?): android.net.Uri? {
            if (failInsert || FakeMedia.failNames.contains(v?.getAsString("_display_name"))) return null
            val f = File.createTempFile("saved", ".bin")
            saved.add((v?.getAsString("_display_name") ?: "?") to f)
            collections.add(u.path ?: "")
            mimes.add(v?.getAsString("mime_type"))
            paths.add(v?.getAsString("relative_path"))
            pendingAtInsert.add(v?.getAsInteger("is_pending"))
            // 回傳與插入相同集合的 uri（images 或 video）
            return android.net.Uri.withAppendedPath(u, saved.size.toString())
        }
        override fun delete(u: android.net.Uri, s: String?, a: Array<out String>?): Int {
            val i = idx(u)
            if (i in saved.indices) { deleted.add(saved[i].first); saved[i].second.delete() }
            return 1
        }
        override fun update(u: android.net.Uri, v: android.content.ContentValues?, s: String?, a: Array<out String>?): Int {
            val i = idx(u)
            if (v?.getAsInteger("is_pending") == 0 && i in saved.indices) published.add(saved[i].first)
            return 1
        }
        override fun openFile(u: android.net.Uri, mode: String): android.os.ParcelFileDescriptor {
            val i = idx(u)
            return android.os.ParcelFileDescriptor.open(saved[i].second, android.os.ParcelFileDescriptor.MODE_READ_WRITE or android.os.ParcelFileDescriptor.MODE_TRUNCATE)
        }
    }

    private fun saveScenario(fail: Boolean): Pair<MainActivity, List<Pair<String, File>>> {
        FakeMedia.saved.clear(); FakeMedia.failInsert = fail
        Robolectric.setupContentProvider(FakeMedia::class.java, "media")
        val id = "S".repeat(50)
        val src = DownloadedImage(jpeg(synthetic(800, 1200)), "image/jpeg", "x")
        EditStore.seedOriginal(id, src)
        val st = EditState(800, 1200, 1, 0.0, CropRect(0.0, 0.0, 1200.0, 800.0))
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.showImagesForTest(listOf(PostImage(id, "yt3.ggpht.com")), "UgkxSavePost00000")
        EditStore.setEdit(id, st)
        allButtons(a.window.decorView).first { it.text.toString().startsWith("儲存") }.performClick()
        repeat(100) { shadowOf(android.os.Looper.getMainLooper()).idle(); driveSaveService(); Thread.sleep(30) }
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        return a to FakeMedia.saved.toList()
    }

    @Test fun saveEditedThenAutoClose() {
        val (a, saved) = saveScenario(false)
        assertEquals(1, saved.size)
        assertEquals("UgkxSavePost00000_1.jpg", saved[0].first)
        val bmp = BitmapFactory.decodeFile(saved[0].second.path)
        assertEquals(1200, bmp.width); assertEquals(800, bmp.height) // 旋轉 90° 後的尺寸
        assertTrue("auto close after success", a.isFinishing)
    }

    @Test fun saveFailureDoesNotClose() {
        val (a, saved) = saveScenario(true)
        assertEquals(0, saved.size)
        assertTrue("must stay open on failure", !a.isFinishing)
    }

    @Test fun partialFailureUnselectsSavedAndRetries() {
        FakeMedia.saved.clear(); FakeMedia.failInsert = false; FakeMedia.failNames.clear()
        Robolectric.setupContentProvider(FakeMedia::class.java, "media")
        val pid = "UgkxRetryPost000000"
        val ids = listOf("p", "q", "r").map { it.repeat(50) }
        ids.forEach {
            EditStore.seedOriginal(it, DownloadedImage(jpeg(synthetic(300, 400)), "image/jpeg", "x"))
        }
        val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = ctrl.get()
        a.showImagesForTest(ids.map { PostImage(it, "yt3.ggpht.com") }, pid)
        ids.forEach { EditStore.setEdit(it, EditState(300, 400, 1, 0.0, CropRect(0.0, 0.0, 400.0, 300.0))) }
        FakeMedia.failNames.add("${pid}_2.jpg")
        fun wait() {
            repeat(100) { shadowOf(android.os.Looper.getMainLooper()).idle(); driveSaveService(); Thread.sleep(30) }
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        }
        fun saveBtn() = allButtons(a.window.decorView).first { it.text.toString().startsWith("儲存") || it.text.toString().startsWith("重試") }
        saveBtn().performClick(); wait()
        assertEquals(listOf("${pid}_1.jpg", "${pid}_3.jpg"), FakeMedia.saved.map { it.first })
        assertTrue("must stay open", !a.isFinishing)
        assertEquals("重試失敗的 1 張", saveBtn().text.toString())
        val statusText = allViews(a.window.decorView).filterIsInstance<android.widget.TextView>().map { it.text.toString() }.first { it.contains("失敗") }
        assertTrue(statusText, statusText.contains("寫入相簿失敗"))
        assertTrue(statusText, !statusText.contains("Exception") && !statusText.contains("IOException"))
        shot(a.window.decorView, "main_partial_failure.png")
        // 重試：只存失敗那張，成功後自動關閉
        FakeMedia.failNames.clear()
        saveBtn().performClick(); wait()
        assertEquals(3, FakeMedia.saved.size)
        assertEquals("${pid}_2.jpg", FakeMedia.saved.last().first)
        assertTrue("auto close after full success", a.isFinishing)
    }

    @Test fun instagramImagesSaveWithIgFilenames() {
        FakeMedia.saved.clear(); FakeMedia.failInsert = false; FakeMedia.failNames.clear()
        Robolectric.setupContentProvider(FakeMedia::class.java, "media")
        val link = LinkParser.parse("https://www.instagram.com/natgeo/p/DA4eKVWJTTT/?igsh=x") as Link.Instagram
        val imgs = listOf("ig_1", "ig_2").map { PostImage(it, "x.cdninstagram.com", "https://x.cdninstagram.com/v/$it.jpg?sig=1", "https://x.cdninstagram.com/v/${it}_t.jpg") }
        imgs.forEach { EditStore.seedOriginal(it.id, DownloadedImage(jpeg(synthetic(300, 400)), "image/jpeg", "x")) }
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        imgs.forEach { a.seedThumb(it, synthetic(300, 400)) }
        a.showImagesForTest(imgs, link.filePrefix)
        // 編輯第 1 張（不經網路：原圖已在快取）→ 走「編輯後儲存」；第 2 張也設編輯，避免網路下載
        imgs.forEach { EditStore.setEdit(it.id, EditState(300, 400, 1, 0.0, CropRect(0.0, 0.0, 400.0, 300.0))) }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        shot(a.window.decorView, "ig_main_synthetic.png")
        allButtons(a.window.decorView).first { it.text.toString().startsWith("儲存") }.performClick()
        repeat(100) { shadowOf(android.os.Looper.getMainLooper()).idle(); driveSaveService(); Thread.sleep(30) }
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        assertEquals(listOf("ig_DA4eKVWJTTT_1.jpg", "ig_DA4eKVWJTTT_2.jpg"), FakeMedia.saved.map { it.first })
        assertTrue(a.isFinishing)
    }

    @Test fun editorUsesRegisteredIgImageUrl() {
        val img = PostImage("ig_9", "x.cdninstagram.com", "https://x.cdninstagram.com/v/ig_9.jpg?sig=1")
        EditStore.registerImages(listOf(img))
        EditStore.seedOriginal(img.id, DownloadedImage(jpeg(synthetic(300, 400)), "image/jpeg", "x"))
        val intent = Intent(RuntimeEnvironment.getApplication(), EditActivity::class.java)
            .putExtra(EditActivity.EXTRA_ID, img.id).putExtra(EditActivity.EXTRA_HOST, img.host)
        val ctrl = Robolectric.buildActivity(EditActivity::class.java, intent).setup()
        waitLoaded(ctrl)
        btn(ctrl.get(), "⟳").performClick()
        btn(ctrl.get(), "完成").performClick()
        assertNotNull(EditStore.getEdit("ig_9"))
    }

    // ---------- IG 影片（v1.4.0）----------

    private fun mp4Bytes(size: Int): ByteArray {
        val b = ByteArray(size)
        // ftyp box
        b[0] = 0; b[1] = 0; b[2] = 0; b[3] = 0x18
        "ftypisom".toByteArray().copyInto(b, 4)
        for (i in 12 until size) b[i] = (i % 251).toByte()
        return b
    }

    @Test fun videoStreamSaveToMoviesWithPending() {
        FakeMedia.reset()
        Robolectric.setupContentProvider(FakeMedia::class.java, "media")
        val data = mp4Bytes(3 * 1024 * 1024 + 123)
        val srv = TinyHttpServer(mapOf("/v.mp4" to ("video/mp4" to data)))
        try {
            val progress = ArrayList<Pair<Long, Long>>()
            ImageSaver.saveVideoStream(RuntimeEnvironment.getApplication(), "ig_TEST_1.mp4") { out ->
                YouTubeClient.downloadTo(srv.url("/v.mp4"), out) { r, t -> progress.add(r to t) }
            }
            assertEquals(1, FakeMedia.saved.size)
            assertEquals("ig_TEST_1.mp4", FakeMedia.saved[0].first)
            assertTrue("video collection: ${FakeMedia.collections}", FakeMedia.collections[0].contains("/video/"))
            assertEquals("video/mp4", FakeMedia.mimes[0])
            assertEquals("Movies/YTPostImage", FakeMedia.paths[0])
            assertEquals(1, FakeMedia.pendingAtInsert[0])
            assertEquals(listOf("ig_TEST_1.mp4"), FakeMedia.published)
            assertTrue(FakeMedia.deleted.isEmpty())
            assertTrue(data.contentEquals(FakeMedia.saved[0].second.readBytes()))
            assertTrue("progress reported", progress.isNotEmpty())
            assertEquals(data.size.toLong() to data.size.toLong(), progress.last())
        } finally { srv.stop() }
    }

    @Test fun videoStreamFailureDeletesPendingRow() {
        FakeMedia.reset()
        Robolectric.setupContentProvider(FakeMedia::class.java, "media")
        val srv = TinyHttpServer(mapOf("/ok.mp4" to ("video/mp4" to mp4Bytes(1000))))
        try {
            // 1) 下載到一半斷線
            var threw = false
            try {
                ImageSaver.saveVideoStream(RuntimeEnvironment.getApplication(), "ig_FAIL_1.mp4") { out ->
                    out.write(mp4Bytes(5000))
                    throw java.io.IOException("connection reset")
                }
            } catch (e: java.io.IOException) { threw = true }
            assertTrue(threw)
            // 2) 下載到的不是 MP4（例如錯誤頁）
            threw = false
            try {
                ImageSaver.saveVideoStream(RuntimeEnvironment.getApplication(), "ig_FAIL_2.mp4") { out ->
                    out.write("<html>error</html>........".toByteArray())
                }
            } catch (e: java.io.IOException) { threw = true }
            assertTrue(threw)
            // 3) 404
            threw = false
            try {
                ImageSaver.saveVideoStream(RuntimeEnvironment.getApplication(), "ig_FAIL_3.mp4") { out ->
                    YouTubeClient.downloadTo(srv.url("/missing.mp4"), out)
                }
            } catch (e: HttpStatusException) { threw = true }
            assertTrue(threw)
            assertEquals(listOf("ig_FAIL_1.mp4", "ig_FAIL_2.mp4", "ig_FAIL_3.mp4"), FakeMedia.deleted)
            assertTrue("nothing published", FakeMedia.published.isEmpty())
        } finally { srv.stop() }
    }

    @Test fun incompleteDownloadDetected() {
        // 伺服器宣告長度但提早關閉連線 → downloadTo 要丟例外
        val srv = TinyHttpServer(mapOf("/short.mp4" to ("video/mp4" to mp4Bytes(100_000))))
        srv.truncate["/short.mp4"] = 1000
        try {
            var threw = false
            try {
                YouTubeClient.downloadTo(srv.url("/short.mp4"), java.io.ByteArrayOutputStream())
            } catch (e: java.io.IOException) { threw = true }
            assertTrue("incomplete download must fail", threw)
        } finally { srv.stop() }
    }

    @Test fun mixedCarouselVideoThumbnailsHavePlayIconNoEditButton() {
        val coverP = png(solid(720, 575, 0xFF336699.toInt(), "VIDEO"))
        val coverL = jpeg(solid(1080, 864, 0xFF996633.toInt(), "PHOTO"))
        val srv = TinyHttpServer(mapOf("/cover.jpg" to ("image/jpeg" to coverP), "/photo.jpg" to ("image/jpeg" to coverL)))
        try {
            val parsed = InstagramParser.parse(java.util.zip.GZIPInputStream(javaClass.classLoader!!.getResourceAsStream("ig_DfxRiPZIXJo.html.gz")!!).use { String(it.readBytes(), Charsets.UTF_8) })
            val imgs = parsed.images.mapIndexed { i, m ->
                val cover = if (m.isVideo) srv.url("/cover.jpg") else srv.url("/photo.jpg")
                m.copy(fullUrl = cover, thumb = cover)
            }
            assertEquals(MediaKind.VIDEO, imgs[0].kind)
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            a.showImagesForTest(imgs, "ig_DfxRiPZIXJo")
            repeat(120) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(40) }
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
            val views = allViews(a.window.decorView)
            val plays = views.filter { it.javaClass.simpleName == "PlayBadge" && it.visibility == View.VISIBLE }
            assertEquals("one play icon for one video", 1, plays.size)
            val edits = editButtons(a.window.decorView).filter { it.visibility == View.VISIBLE }
            assertEquals("edit buttons on 3 photos + 1 video (v1.8.0)", 4, edits.size)
            // 影片縮圖保持封面比例 575/720
            assertEquals(575.0 / 720, a.cellAspectForTest(0), 1e-2)
            assertEquals(1638.0 / 2048, a.cellAspectForTest(1), 1e-2)
            val dir = File(System.getenv("YTPOST_SHOTS_V140") ?: "/workspace/release/YTPostImage-v1.4.0-screens").apply { mkdirs() }
            val v = a.window.decorView
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(bmp))
            File(dir, "ig_mixed_carousel_video.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            println("SHOT ${File(dir, "ig_mixed_carousel_video.png").absolutePath}")
        } finally { srv.stop() }
    }

    private fun saveBtnOf(a: Activity) = allButtons(a.window.decorView).first { it.text.toString().startsWith("儲存") || it.text.toString().startsWith("重試") }
    private fun waitIdle() {
        repeat(100) { shadowOf(android.os.Looper.getMainLooper()).idle(); driveSaveService(); Thread.sleep(30) }
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
    }

    @Test fun mixedCarouselSavesPhotosToPicturesAndVideosToMovies() {
        FakeMedia.reset()
        Robolectric.setupContentProvider(FakeMedia::class.java, "media")
        val video = mp4Bytes(700_000)
        val photo = jpeg(solid(600, 480, 0xFF447744.toInt(), "P"))
        val srv = TinyHttpServer(mapOf("/v1.mp4" to ("video/mp4" to video), "/p.jpg" to ("image/jpeg" to photo)))
        try {
            val imgs = listOf(
                PostImage("ig_v1", "127.0.0.1", srv.url("/cover1.jpg"), null, MediaKind.VIDEO, srv.url("/v1.mp4")),
                PostImage("ig_p2", "127.0.0.1", srv.url("/p.jpg"), null),
                PostImage("ig_v3", "127.0.0.1", srv.url("/cover3.jpg"), null, MediaKind.VIDEO, srv.url("/v3-missing.mp4")),
            )
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            a.showImagesForTest(imgs, "ig_MIXED")
            saveBtnOf(a).performClick(); waitIdle()
            assertEquals("published items", listOf("ig_MIXED_1.mp4", "ig_MIXED_2.jpg"), FakeMedia.published)
            assertEquals("failed video's pending row removed", listOf("ig_MIXED_3.mp4"), FakeMedia.deleted)
            assertEquals(listOf("Movies/YTPostImage", "Pictures/YTPostImage", "Movies/YTPostImage"), FakeMedia.paths)
            assertEquals(listOf<Int?>(1, 1, 1), FakeMedia.pendingAtInsert)
            assertTrue("stays open on partial failure", !a.isFinishing)
            assertEquals("重試失敗的 1 張", saveBtnOf(a).text.toString())
            val st = allViews(a.window.decorView).filterIsInstance<android.widget.TextView>().map { it.text.toString() }.first { it.contains("失敗") }
            assertTrue(st, st.contains("下載失敗"))
            // 重試：第 3 個影片現在可以下載 → 只重試它，成功後自動關閉
            srv.put("/v3-missing.mp4", "video/mp4", video)
            saveBtnOf(a).performClick(); waitIdle()
            assertEquals(listOf("ig_MIXED_1.mp4", "ig_MIXED_2.jpg", "ig_MIXED_3.mp4"), FakeMedia.published)
            assertEquals("first video downloaded once", 1, srv.hits["/v1.mp4"])
            assertTrue("auto close after full success", a.isFinishing)
        } finally { srv.stop() }
    }

    // ---------- v1.5.0：Threads 混合輪播＋影片解析度徽章 ----------
    private fun gz(name: String): ByteArray =
        java.util.zip.GZIPInputStream(javaClass.classLoader!!.getResourceAsStream(name)!!).use { it.readBytes() }

    @Test fun threadsMixedCarouselShowsVideoResolutionBadges() {
        val html = String(gz("th_mixed_DWO52_igL3r.html.gz"), Charsets.UTF_8)
        val parsed = ThreadsParser.parse(html, "DWO52_igL3r")
        assertEquals(listOf(MediaKind.VIDEO, MediaKind.VIDEO, MediaKind.IMAGE), parsed.media.map { it.kind })
        val head = gz("mp4_threads_720x1280.bin.gz")
        // 第三個項目是照片；縮圖用合成圖
        val photo = jpeg(solid(1080, 1350, 0xFF6A4C93.toInt(), "PHOTO"))
        val srv = TinyHttpServer(mapOf(
            "/v1.mp4" to ("video/mp4" to head),
            "/v2.mp4" to ("video/mp4" to gz("mp4_ig_608x1080.bin.gz")),
            "/p.jpg" to ("image/jpeg" to photo),
        ))
        try {
            val imgs = parsed.media.mapIndexed { i, m ->
                if (m.isVideo) m.copy(videoUrl = srv.url(if (i == 0) "/v1.mp4" else "/v2.mp4"))
                else m.copy(fullUrl = srv.url("/p.jpg"), thumb = srv.url("/p.jpg"))
            }
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            a.showImagesAndProbeForTest(imgs, "th_DWO52_igL3r")
            val deadline = System.currentTimeMillis() + 15000
            while (System.currentTimeMillis() < deadline && (a.videoBadgeForTest(0) == null || a.videoBadgeForTest(1) == null)) {
                shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(50)
            }
            repeat(20) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(30) }
            assertEquals("720p", a.videoBadgeForTest(0))
            assertEquals("608p", a.videoBadgeForTest(1))
            assertNull("images have no resolution badge", a.videoBadgeForTest(2))
            val views = allViews(a.window.decorView)
            assertEquals(2, views.filter { it.javaClass.simpleName == "PlayBadge" && it.visibility == View.VISIBLE }.size)
            assertEquals("edit button on the photo and both videos (v1.8.0)", 3, editButtons(a.window.decorView).count { it.visibility == View.VISIBLE })
            val dir = File(System.getenv("YTPOST_SHOTS_V150") ?: "/workspace/release/YTPostImage-v1.5.0-screens").apply { mkdirs() }
            val v = a.window.decorView
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(bmp))
            File(dir, "threads_mixed_carousel_resolution_badges.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            println("SHOT ${File(dir, "threads_mixed_carousel_resolution_badges.png").absolutePath}")
        } finally { srv.stop() }
    }


    // ---------- v1.5.1：播放按鈕開啟播放器、第一幀縮圖 ----------
    private fun shotTo(v: View, dir: File, name: String) {
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SHOT ${File(dir, name).absolutePath}")
    }

    @Test fun playButtonOpensPlayerWithoutChangingSelection() {
        val html = String(gz("th_mixed_DWO52_igL3r.html.gz"), Charsets.UTF_8)
        val parsed = ThreadsParser.parse(html, "DWO52_igL3r")
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.showImagesForTest(parsed.media, "th_DWO52_igL3r")
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val before0 = a.isSelectedForTest(0)
        val before2 = a.isSelectedForTest(2)
        assertTrue(before0)
        val play = a.playButtonForTest(0)!!
        assertEquals(View.VISIBLE, play.visibility)
        assertTrue("play button is clickable", play.isClickable)
        play.performClick()
        val next = shadowOf(a).nextStartedActivity
        assertNotNull("player activity started", next)
        assertEquals(VideoPlayerActivity::class.java.name, next.component!!.className)
        assertEquals(parsed.media[0].videoUrl, next.getStringExtra(VideoPlayerActivity.EXTRA_URL))
        assertEquals("selection unchanged by play", before0, a.isSelectedForTest(0))
        assertEquals(before2, a.isSelectedForTest(2))
        // 點縮圖本體：仍切換選取
        val cell = play.parent as View
        cell.performClick()
        assertEquals(!before0, a.isSelectedForTest(0))
        // 圖片格沒有播放按鈕
        assertEquals(View.GONE, a.playButtonForTest(2)!!.visibility)
    }

    @Test fun threadsVideoUsesFirstFrameAsThumbnail() {
        val html = String(gz("th_mixed_DWO52_igL3r.html.gz"), Charsets.UTF_8)
        val parsed = ThreadsParser.parse(html, "DWO52_igL3r")
        val frame1 = solid(360, 450, 0xFF2E7D32.toInt(), "F1")
        val frame2 = solid(640, 360, 0xFF1565C0.toInt(), "F2")
        val calls = java.util.Collections.synchronizedList(ArrayList<String>())
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.frameProvider = FrameProvider { url, _ ->
            calls.add(url)
            when (url) { parsed.media[0].videoUrl -> frame1; parsed.media[1].videoUrl -> frame2; else -> null }
        }
        a.showImagesForTest(parsed.media, "th_DWO52_igL3r")
        a.loadThumbForTest(0); a.loadThumbForTest(1); a.loadThumbForTest(2)
        val deadline = System.currentTimeMillis() + 10000
        while (System.currentTimeMillis() < deadline && (a.cellImageForTest(0) == null || a.cellImageForTest(1) == null)) {
            shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(40)
        }
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        assertEquals(frame1, a.cellImageForTest(0))
        assertEquals(frame2, a.cellImageForTest(1))
        assertEquals("frame requested once per video", 2, calls.size)
        // 比例依第一幀
        assertEquals(450.0 / 360, a.cellAspectForTest(0), 1e-2)
        assertEquals(360.0 / 640, a.cellAspectForTest(1), 1e-2)
    }

    @Test fun gridScreenshotWithFirstFrameThumbnails() {
        val html = String(gz("th_mixed_DWO52_igL3r.html.gz"), Charsets.UTF_8)
        val parsed = ThreadsParser.parse(html, "DWO52_igL3r")
        val lion = BitmapFactory.decodeFile("/workspace/threads-test/v151/dc_first_frame_stream.jpg")
        org.junit.Assume.assumeTrue(lion != null)
        val creators1 = BitmapFactory.decodeFile("/workspace/threads-test/v151/creators_frame_1.jpg") ?: lion
        val creators2 = BitmapFactory.decodeFile("/workspace/threads-test/v151/creators_frame_2.jpg") ?: lion
        val photo = BitmapFactory.decodeFile("/workspace/threads-test/dl/creators_DWO52_igL3r_b0_3.jpg")
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.frameProvider = FrameProvider { url, _ -> if (url == parsed.media[0].videoUrl) creators1 else creators2 }
        a.showImagesForTest(parsed.media, "th_DWO52_igL3r")
        if (photo != null) a.seedThumb(parsed.media[2], photo)
        a.seedVideoLabel(parsed.media[0].videoUrl!!, "360p")
        a.seedVideoLabel(parsed.media[1].videoUrl!!, "360p")
        a.loadThumbForTest(0); a.loadThumbForTest(1)
        val deadline = System.currentTimeMillis() + 10000
        while (System.currentTimeMillis() < deadline && (a.cellImageForTest(0) == null || a.cellImageForTest(1) == null)) {
            shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(40)
        }
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        val dir = File(System.getenv("YTPOST_SHOTS_V151") ?: "/workspace/release/YTPostImage-v1.5.1-screens").apply { mkdirs() }
        shotTo(a.window.decorView, dir, "threads_grid_first_frame_thumbnails.png")
    }

    @Test fun firstFrameFailureKeepsPlaceholder() {
        val html = String(gz("th_video_DcT2YaUDaGM.html.gz"), Charsets.UTF_8)
        val parsed = ThreadsParser.parse(html, "DcT2YaUDaGM")
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.frameProvider = FrameProvider { _, _ -> throw RuntimeException("boom") }
        a.showImagesForTest(parsed.media, "th_DcT2YaUDaGM")
        a.loadThumbForTest(0)
        repeat(20) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(30) }
        assertNull(a.cellImageForTest(0))
        assertTrue(!a.isFinishing)
    }

    @Test fun playerScreenLayout() {
        val i = Intent(RuntimeEnvironment.getApplication(), VideoPlayerActivity::class.java)
            .putExtra(VideoPlayerActivity.EXTRA_URL, "http://127.0.0.1:9/none.mp4")
        val ctrl = Robolectric.buildActivity(VideoPlayerActivity::class.java, i).setup()
        val a = ctrl.get()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val dir = File(System.getenv("YTPOST_SHOTS_V151") ?: "/workspace/release/YTPostImage-v1.5.1-screens").apply { mkdirs() }
        val views = allViews(a.window.decorView)
        val loading = views.filterIsInstance<android.widget.TextView>().first { it.text.toString() == "載入影片中…" }.parent as View
        val err = views.filterIsInstance<android.widget.TextView>().first { it.text.toString().startsWith("無法播放") }
        println("PLAYER loading=${loading.visibility} error=${err.visibility}")
        shotTo(a.window.decorView, dir, "player_screen.png")
        // 模擬播放失敗 → 顯示中文錯誤、載入指示消失
        err.visibility = View.VISIBLE; loading.visibility = View.GONE
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(root.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(root.height, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, root.width, root.height)
        println("PLAYER error view ${err.width}x${err.height} vis=${err.visibility} parent=${(err.parent as View).javaClass.simpleName}")
        shotTo(a.window.decorView, dir, "player_screen_error.png")
        val texts = views.filterIsInstance<android.widget.TextView>().map { it.text.toString() }
        assertTrue(texts.contains("✕"))
    }


    // ---------- v1.6.0：Facebook（實驗性） ----------
    private class FbFixtures(val map: Map<String, String>) : FacebookSource {
        override fun followRedirects(url: String, maxRedirects: Int) = FbRedirectResult(url, 0, false)
        override fun fetchPage(url: String): String = map[url] ?: throw java.io.IOException("no fixture $url")
    }

    private fun fbEmbed(href: String) = FacebookParser.embedUrl(FacebookLink(href, FbKind.POST, null))

    @Test fun facebookMultiPhotoScreenshot() {
        val href = "https://www.facebook.com/61597486700923/posts/122093211663582890/"
        val src = FbFixtures(mapOf(
            fbEmbed(href) to String(gz("fb_embed_multi7_david.html.gz"), Charsets.UTF_8),
            "https://www.facebook.com/61597486700923/posts/122093211663582890/" to String(gz("fb_page_multi7_david.html.gz"), Charsets.UTF_8),
        ))
        val r = FacebookLoader.load(FacebookParser.parseLink(href)!!, src)
        assertEquals(5, r.media.size)
        assertEquals("fb_122093211663582890", r.filePrefix)
        assertEquals(2, r.moreCount)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        for ((i, m) in r.media.withIndex()) {
            val f = "/workspace/fb-v16/live-check/fb_122093211663582890_${i + 1}.jpg"
            BitmapFactory.decodeFile(f)?.let { a.seedThumb(m, it) }
        }
        a.showImagesForTest(r.media, r.filePrefix)
        a.setInputForTest(href)
        val pics = r.media.count { !it.isVideo }
        a.setStatusForTest(a.getString(R.string.found_n, r.media.size) + a.getString(R.string.fb_more, pics, r.moreCount))
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        val dir = File(System.getenv("YTPOST_SHOTS_V160") ?: "/workspace/release/YTPostImage-v1.6.0-screens").apply { mkdirs() }
        shotTo(a.window.decorView, dir, "fb_multi_photo_7_shows_5.png")
    }

    @Test fun facebookVideoScreenshotWithBadgeAndPlayButton() {
        val href = "https://www.facebook.com/NASA/videos/2144422086394464/"
        val src = FbFixtures(mapOf(fbEmbed(href) to String(gz("fb_embed_video_nasa.html.gz"), Charsets.UTF_8)))
        val r = FacebookLoader.load(FacebookParser.parseLink(href)!!, src)
        assertEquals(1, r.media.size)
        assertTrue(r.media[0].isVideo)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val frame = BitmapFactory.decodeFile("/workspace/fb-v16/frames/nasa_artemis_first_frame.jpg")
        if (frame != null) a.seedThumb(r.media[0], frame)
        a.showImagesForTest(r.media, r.filePrefix)
        a.setInputForTest("https://www.facebook.com/NASA/videos/artemis-ii-moon-mission-complete/2144422086394464/")
        a.seedVideoLabel(r.media[0].videoUrl!!, "720p")
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        assertEquals("720p", a.videoBadgeForTest(0))
        assertEquals(View.VISIBLE, a.playButtonForTest(0)!!.visibility)
        val dir = File(System.getenv("YTPOST_SHOTS_V160") ?: "/workspace/release/YTPostImage-v1.6.0-screens").apply { mkdirs() }
        shotTo(a.window.decorView, dir, "fb_video_720p_badge.png")
    }
}
