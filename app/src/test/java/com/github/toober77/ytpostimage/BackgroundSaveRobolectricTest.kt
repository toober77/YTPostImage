package com.github.toober77.ytpostimage

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.widget.Button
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
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

/** v1.7.0：背景儲存、進度對話框、中斷、停滯逾時、結果通知與結果還原。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class BackgroundSaveRobolectricTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private var service: org.robolectric.android.controller.ServiceController<SaveService>? = null
    private val oldStall = SaveEngine.stallMs

    @Before fun setUp() {
        EditStore.clear()
        UiRobolectricTest.FakeMedia.reset()
        Robolectric.setupContentProvider(UiRobolectricTest.FakeMedia::class.java, "media")
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        SaveState.set(SaveState.State.Idle)
        SaveState.mainVisible = false
    }

    @After fun tearDown() { SaveEngine.stallMs = oldStall }

    private fun jpeg(b: Bitmap): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    private fun img(w: Int, h: Int, label: String): ByteArray {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.drawColor(Color.rgb(40, 80, 120))
        c.drawText(label, 10f, h / 2f, Paint().apply { color = Color.WHITE; textSize = 30f })
        return jpeg(b)
    }
    private fun mp4(size: Int): ByteArray {
        val b = ByteArray(size)
        b[3] = 0x18; "ftypisom".toByteArray().copyInto(b, 4)
        for (i in 12 until size) b[i] = (i % 251).toByte()
        return b
    }

    private fun allButtons(v: View, out: MutableList<Button> = ArrayList()): List<Button> {
        if (v is Button) out.add(v)
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) allButtons(v.getChildAt(i), out)
        return out
    }
    private fun allTexts(v: View, out: MutableList<String> = ArrayList()): List<String> {
        if (v is android.widget.TextView) out.add(v.text.toString())
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) allTexts(v.getChildAt(i), out)
        return out
    }
    private fun saveBtn(a: MainActivity) = allButtons(a.window.decorView).first { it.text.toString().startsWith("儲存") || it.text.toString().startsWith("重試") }

    /** 把待處理的服務 Intent 交給 SaveService（Robolectric 不會自動建立服務）。 */
    private fun drive() {
        while (true) {
            val i = shadowOf(app).nextStartedService ?: break
            if (i.component?.className != SaveService::class.java.name) continue
            if (i.action == SaveService.ACTION_CANCEL) service?.get()?.onStartCommand(i, 0, 1)
            else {
                val c = Robolectric.buildService(SaveService::class.java, i).create()
                c.get().onStartCommand(i, 0, 1)
                service = c
            }
        }
    }

    private fun pump(ms: Long = 30) { shadowOf(android.os.Looper.getMainLooper()).idle(); drive(); Thread.sleep(ms) }

    private fun waitUntil(timeoutMs: Long = 15_000, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            pump(20)
            if (cond()) { pump(20); return true }
        }
        return cond()
    }


    private fun lastResult() = SaveResultStore.load(app)!!

    private fun photo(id: String, srv: TinyHttpServer, path: String) = PostImage(id, "127.0.0.1", srv.url(path), null)

    private fun nm() = shadowOf(app.getSystemService(NotificationManager::class.java))

    @Test fun progressDialogScreenshot() {
        val srv = TinyHttpServer(mapOf("/p1.jpg" to ("image/jpeg" to img(300, 400, "1")), "/v.mp4" to ("video/mp4" to mp4(5_200_000))))
        srv.stall.add("/v.mp4"); srv.stallAfter = 3_400_000
        try {
            val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
            val a = ctrl.get()
            a.showImagesForTest(listOf(
                photo("d1", srv, "/p1.jpg"),
                PostImage("d2", "127.0.0.1", null, null, MediaKind.VIDEO, srv.url("/v.mp4")),
                photo("d3", srv, "/p1.jpg"),
            ), "ig_DIALOG")
            saveBtn(a).performClick()
            assertTrue(waitUntil { (SaveState.state as? SaveState.State.Running)?.progress?.let { it.n == 2 && it.bytes >= 3_000_000 } == true })
            pump(100)
            assertTrue(a.progressDialogShowingForTest())
            val dlg = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            val texts = allTexts(dlg.window!!.decorView)
            println("DLG texts=$texts")
            assertTrue(texts.toString(), texts.any { it.startsWith("第 2/3 個：ig_DIALOG_2.mp4") })
            assertTrue(texts.toString(), texts.any { it.contains("%") })
            val dir = java.io.File("/workspace/release/YTPostImage-v1.7.0-screens").apply { mkdirs() }
            fun draw(v: View, name: String) {
                val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
                v.draw(android.graphics.Canvas(bmp))
                java.io.File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                println("SHOT " + java.io.File(dir, name).absolutePath + " ${v.width}x${v.height}")
            }
            draw(dlg.window!!.decorView, "progress_dialog.png")
            // 合成：主畫面＋對話框（置中）
            val act = a.window.decorView
            val bmp = Bitmap.createBitmap(act.width, act.height, Bitmap.Config.ARGB_8888)
            val cv = android.graphics.Canvas(bmp)
            act.draw(cv)
            cv.drawColor(0x99000000.toInt())
            val dv = dlg.window!!.decorView
            cv.save(); cv.translate((act.width - dv.width) / 2f, (act.height - dv.height) / 2f); dv.draw(cv); cv.restore()
            java.io.File(dir, "progress_dialog_over_main.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            println("SHOT " + java.io.File(dir, "progress_dialog_over_main.png").absolutePath)
            SaveService.cancel(a)
            waitUntil { !SaveState.isRunning }
        } finally { srv.stop() }
    }

    // ---------------- 中斷 ----------------

    @Test fun cancelKeepsCompletedFilesAndCleansPartialOne() {
        val srv = TinyHttpServer(mapOf(
            "/p1.jpg" to ("image/jpeg" to img(300, 400, "1")),
            "/p2.jpg" to ("image/jpeg" to img(300, 400, "2")),
            "/v3.mp4" to ("video/mp4" to mp4(400_000)),
        ))
        srv.stall.add("/v3.mp4")
        try {
            val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
            val a = ctrl.get()
            a.showImagesForTest(listOf(
                photo("c1", srv, "/p1.jpg"), photo("c2", srv, "/p2.jpg"),
                PostImage("c3", "127.0.0.1", null, null, MediaKind.VIDEO, srv.url("/v3.mp4")),
                photo("c4", srv, "/p1.jpg"),
            ), "ig_CANCEL")
            saveBtn(a).performClick()
            // 等到第 3 個（影片）開始下載且已建立 pending 項目
            assertTrue("video download started", waitUntil { UiRobolectricTest.FakeMedia.saved.any { it.first == "ig_CANCEL_3.mp4" } })
            assertTrue(a.progressDialogShowingForTest())
            val dlg = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            val cancelBtn = allButtons(dlg.window!!.decorView).first { it.text.toString() == "中斷" }
            cancelBtn.performClick()
            val okc = waitUntil { !SaveState.isRunning && SaveResultStore.load(app) != null && !a.progressDialogShowingForTest() }
            assertTrue("finished after cancel", okc)
            val r = lastResult()
            assertTrue(r.cancelled)
            assertEquals(listOf("ig_CANCEL_1.jpg", "ig_CANCEL_2.jpg"), r.files.filter { it.saved }.map { it.name })
            assertEquals(listOf("ig_CANCEL_1.jpg", "ig_CANCEL_2.jpg"), UiRobolectricTest.FakeMedia.published)
            assertEquals("partial video row deleted", listOf("ig_CANCEL_3.mp4"), UiRobolectricTest.FakeMedia.deleted)
            assertFalse("4th not attempted", UiRobolectricTest.FakeMedia.saved.any { it.first == "ig_CANCEL_4.jpg" })
            assertTrue(r.files.first { it.index == 2 }.notAttempted)
            assertTrue(r.files.first { it.index == 3 }.notAttempted)
            assertFalse("no auto close on cancel", a.isFinishing)
            val st = allTexts(a.window.decorView).first { it.startsWith("已中斷") }
            assertTrue(st, st.contains("已儲存 2 個檔案") && st.contains("ig_CANCEL_1.jpg") && st.contains("ig_CANCEL_3.mp4"))
            assertEquals("已中斷，已儲存 2 個檔案", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
            // 未儲存的保持勾選
            assertEquals("儲存 2 張", saveBtn(a).text.toString())
            assertTrue("service stopped", shadowOf(service!!.get()).isStoppedBySelf)
        } finally { srv.stop() }
    }

    // ---------------- 進度 ----------------

    @Test fun progressReportsFileIndexAndBytes() {
        val srv = TinyHttpServer(mapOf("/v.mp4" to ("video/mp4" to mp4(3 * 1024 * 1024)), "/p.jpg" to ("image/jpeg" to img(500, 700, "p"))))
        try {
            val seen = java.util.Collections.synchronizedList(ArrayList<SaveProgress>())
            val job = SaveJob(SaveJobs.nextId(), "ig_PROG", listOf(
                SaveItem(0, photo("g1", srv, "/p.jpg"), null),
                SaveItem(1, PostImage("g2", "127.0.0.1", null, null, MediaKind.VIDEO, srv.url("/v.mp4")), null),
            ), false)
            val r = SaveEngine.run(app, job, { false }) { seen.add(it) }
            assertTrue(r.allOk)
            assertEquals(listOf("ig_PROG_1.jpg", "ig_PROG_2.mp4"), r.files.map { it.name })
            val first = seen.filter { it.n == 1 }
            val second = seen.filter { it.n == 2 }
            assertTrue(first.isNotEmpty() && second.isNotEmpty())
            assertEquals(2, first[0].total)
            assertEquals("ig_PROG_1.jpg", first[0].name)
            assertTrue("image total known: ${first.map { it.totalBytes }}", first.any { it.totalBytes > 0 })
            assertEquals(100, first.last().percent)
            assertEquals("ig_PROG_2.mp4", second[0].name)
            assertTrue("video bytes increase", second.map { it.bytes }.distinct().size > 2)
            assertTrue(second.zipWithNext().all { (x, y) -> y.bytes >= x.bytes })
            assertEquals(3 * 1024 * 1024L, second.last().totalBytes)
            assertEquals(100, second.last().percent)
            assertEquals(-1, SaveProgress(1, 1, 1, "x", 10, -1).percent)
        } finally { srv.stop() }
    }

    // ---------------- 服務啟動與停止 ----------------

    @Test fun serviceStartsInForegroundAndStopsAfterSuccess() {
        val srv = TinyHttpServer(mapOf("/p.jpg" to ("image/jpeg" to img(300, 400, "s"))))
        try {
            val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
            val a = ctrl.get()
            a.showImagesForTest(listOf(photo("s1", srv, "/p.jpg"), photo("s2", srv, "/p.jpg")), "ig_SVC")
            saveBtn(a).performClick()
            assertTrue(waitUntil { service != null && !SaveState.isRunning && SaveResultStore.load(app)?.prefix == "ig_SVC" })
            val svc = service!!.get()
            assertTrue("foreground started then removed (id=${shadowOf(svc).lastForegroundNotificationId})", shadowOf(svc).lastForegroundNotificationId == SaveNotifications.ID_PROGRESS && shadowOf(svc).isForegroundStopped)
            val fgn = SaveNotifications.buildProgress(app, null, false)
            assertTrue(fgn.flags and Notification.FLAG_ONGOING_EVENT != 0)
            assertEquals(SaveNotifications.CHANNEL_PROGRESS, fgn.channelId)
            assertEquals("中斷", fgn.actions.single().title.toString())
            assertTrue("service stopped itself", shadowOf(svc).isStoppedBySelf)
            assertTrue("foreground removed", shadowOf(svc).isForegroundStopped)
            assertEquals(2, UiRobolectricTest.FakeMedia.published.size)
            assertEquals("已儲存 2 張到「圖片/YTPostImage」", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
            assertTrue("auto close on full success", a.isFinishing)
            assertNull("no result notification on success", nm().getNotification(SaveNotifications.ID_RESULT))
        } finally { srv.stop() }
    }

    // ---------------- 停滯逾時 ----------------

    @Test fun stalledDownloadTimesOutAndServiceStops() {
        SaveEngine.stallMs = 1_500
        val srv = TinyHttpServer(mapOf(
            "/p1.jpg" to ("image/jpeg" to img(300, 400, "1")),
            "/stall.jpg" to ("image/jpeg" to img(600, 800, "2")),
            "/p3.jpg" to ("image/jpeg" to img(300, 400, "3")),
            "/vstall.mp4" to ("video/mp4" to mp4(200_000)),
        ))
        srv.stall.add("/stall.jpg"); srv.stall.add("/vstall.mp4")
        try {
            val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
            val a = ctrl.get()
            a.showImagesForTest(listOf(
                photo("t1", srv, "/p1.jpg"), photo("t2", srv, "/stall.jpg"),
                PostImage("t3", "127.0.0.1", null, null, MediaKind.VIDEO, srv.url("/vstall.mp4")),
                photo("t4", srv, "/p3.jpg"),
            ), "ig_STALL")
            val t0 = System.currentTimeMillis()
            saveBtn(a).performClick()
            val oks = waitUntil(30_000) { service != null && !SaveState.isRunning && SaveResultStore.load(app)?.prefix == "ig_STALL" }
            assertTrue("job finished despite stalls", oks)
            val elapsed = System.currentTimeMillis() - t0
            assertTrue("did not hang: $elapsed ms", elapsed < 25_000)
            val r = lastResult()
            assertEquals(listOf(true, false, false, true), r.files.map { it.saved })
            assertEquals(FailReason.TIMEOUT, r.files[1].reason)
            assertEquals(FailReason.TIMEOUT, r.files[2].reason)
            assertEquals(2, r.timeoutCount)
            assertEquals(listOf("ig_STALL_1.jpg", "ig_STALL_4.jpg"), UiRobolectricTest.FakeMedia.published)
            // 影片是邊下載邊寫入相簿，停滯後要刪掉 pending 項目；圖片下載失敗時尚未建立相簿項目
            assertEquals("stalled pending video row removed", listOf("ig_STALL_3.mp4"), UiRobolectricTest.FakeMedia.deleted)
            assertFalse(UiRobolectricTest.FakeMedia.saved.any { it.first.startsWith("ig_STALL_2") })
            assertFalse(a.isFinishing)
            val toast = org.robolectric.shadows.ShadowToast.getTextOfLatestToast()
            assertTrue(toast, toast.contains("2 個逾時失敗"))
            val st = allTexts(a.window.decorView).first { it.contains("失敗") }
            assertTrue(st, st.contains("下載逾時") && st.contains("2 個逾時失敗"))
            assertTrue("service stopped", shadowOf(service!!.get()).isStoppedBySelf)
            assertTrue(shadowOf(service!!.get()).isForegroundStopped)
            // 前景失敗：不發結果通知
            assertNull(nm().getNotification(SaveNotifications.ID_RESULT))
        } finally { srv.stop() }
    }

    // ---------------- 背景失敗 → 結果通知 ----------------

    @Test fun backgroundFailurePostsResultNotification() {
        val srv = TinyHttpServer(mapOf("/p.jpg" to ("image/jpeg" to img(300, 400, "b"))))
        try {
            val ctrl: ActivityController<MainActivity> = Robolectric.buildActivity(MainActivity::class.java).setup()
            val a = ctrl.get()
            a.showImagesForTest(listOf(photo("b1", srv, "/p.jpg"), photo("b2", srv, "/missing.jpg"), photo("b3", srv, "/p.jpg")), "ig_BG")
            saveBtn(a).performClick()
            ctrl.pause() // App 退到背景
            assertTrue(waitUntil { service != null && !SaveState.isRunning && SaveResultStore.load(app)?.prefix == "ig_BG" })
            val n = nm().getNotification(SaveNotifications.ID_RESULT)
            assertNotNull("result notification posted in background", n)
            assertEquals("已存 2 個，1 個失敗", n.extras.getString(Notification.EXTRA_TITLE))
            assertEquals("1 個下載失敗", n.extras.getString(Notification.EXTRA_TEXT))
            assertEquals(SaveNotifications.CHANNEL_RESULT, n.channelId)
            assertTrue(n.flags and Notification.FLAG_AUTO_CANCEL != 0)
            assertTrue("separate from progress notification", nm().getNotification(SaveNotifications.ID_PROGRESS) == null)
            assertTrue(shadowOf(service!!.get()).isStoppedBySelf)
            assertFalse("activity stays for results", a.isFinishing)
            val toast = org.robolectric.shadows.ShadowToast.getTextOfLatestToast()
            assertTrue("toast also shown in background: $toast", toast.contains("已儲存 2 張，1 張失敗"))
        } finally { srv.stop() }
    }

    @Test fun resultNotificationContentAndTapIntent() {
        val r = SaveResult(7, "ig_X", false, listOf(
            FileOutcome(0, "ig_X_1.jpg", false, true, null),
            FileOutcome(1, "ig_X_2.jpg", false, false, FailReason.TIMEOUT),
            FileOutcome(2, "ig_X_3.mp4", true, true, null),
            FileOutcome(3, "ig_X_4.jpg", false, false, FailReason.DOWNLOAD),
            FileOutcome(4, "ig_X_5.jpg", false, false, FailReason.TIMEOUT),
        ), 0)
        val n = SaveNotifications.buildResult(app, r)
        assertEquals("已存 2 個，3 個失敗", n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("1 個下載失敗、2 個下載逾時", n.extras.getString(Notification.EXTRA_TEXT))
        val big = n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
        assertTrue(big, big.contains("1 個下載失敗、2 個下載逾時"))
        assertEquals(Notification.BigTextStyle::class.java.name, n.extras.getString(Notification.EXTRA_TEMPLATE))
        assertEquals(SaveNotifications.CHANNEL_RESULT, n.channelId)
        assertTrue(n.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertEquals(0, n.flags and Notification.FLAG_ONGOING_EVENT)
        val pi = n.contentIntent
        assertNotNull(pi)
        assertTrue(shadowOf(pi).isImmutable)
        val intent = shadowOf(pi).savedIntent
        assertEquals(MainActivity::class.java.name, intent.component!!.className)
        assertTrue(intent.getBooleanExtra(SaveNotifications.EXTRA_SHOW_RESULT, false))
        val ch = app.getSystemService(NotificationManager::class.java).getNotificationChannel(SaveNotifications.CHANNEL_RESULT)
        assertEquals("儲存結果", ch.name.toString())
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, ch.importance)
        assertTrue(SaveNotifications.needsResultNotification(r, appInForeground = false))
        assertFalse(SaveNotifications.needsResultNotification(r, appInForeground = true))
    }

    @Test fun resultsRestoredFromPersistedJobResult() {
        val r = SaveResult(9, "th_ABC", true, listOf(
            FileOutcome(0, "th_ABC_1.jpg", false, true, null),
            FileOutcome(1, "th_ABC_2.jpg", false, false, FailReason.TIMEOUT),
            FileOutcome(2, "th_ABC_3.mp4", true, false, null, notAttempted = true),
        ), 0, 1234L)
        SaveResultStore.save(app, r)
        val back = SaveResultStore.load(app)!!
        assertEquals(r.jobId, back.jobId)
        assertEquals(r.prefix, back.prefix)
        assertEquals(r.cancelled, back.cancelled)
        assertEquals(r.files, back.files)
        assertEquals(1234L, back.finishedAt)

        // 原本的畫面已結束；從通知重新開啟 App
        val original = Robolectric.buildActivity(MainActivity::class.java).setup()
        original.pause().stop().destroy()
        val intent = Intent(app, MainActivity::class.java).putExtra(SaveNotifications.EXTRA_SHOW_RESULT, true)
        val a = Robolectric.buildActivity(MainActivity::class.java, intent).setup().get()
        val dlg = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("result dialog shown", dlg)
        assertTrue(dlg.isShowing)
        val texts = allTexts(dlg.window!!.decorView).joinToString("\n")
        assertTrue(texts, texts.contains("已中斷：已存 1 個，1 個失敗"))
        assertTrue(texts, texts.contains("已儲存") && texts.contains("th_ABC_1.jpg"))
        assertTrue(texts, texts.contains("th_ABC_2.jpg（下載逾時）"))
        assertTrue(texts, texts.contains("th_ABC_3.mp4（已中斷）"))
        val status = allTexts(a.window.decorView)
        assertTrue(status.toString(), status.any { it.contains("th_ABC_2.jpg（下載逾時）") })
    }

    // ---------------- 通知權限只問一次 ----------------

    @Test fun notificationPermissionAskedOnceThenNeverAgain() {
        shadowOf(app).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val srv = TinyHttpServer(mapOf("/p.jpg" to ("image/jpeg" to img(300, 400, "n"))))
        try {
            assertTrue(SaveNotifications.shouldAskPermission(app))
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            a.showImagesForTest(listOf(photo("n1", srv, "/p.jpg")), "ig_PERM")
            saveBtn(a).performClick()
            val req = shadowOf(a).lastRequestedPermission
            assertNotNull(req)
            assertEquals(android.Manifest.permission.POST_NOTIFICATIONS, req.requestedPermissions.single())
            assertTrue(UiRobolectricTest.FakeMedia.saved.isEmpty())
            // 拒絕 → 仍照樣儲存
            a.onRequestPermissionsResult(2, arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), intArrayOf(android.content.pm.PackageManager.PERMISSION_DENIED))
            assertTrue(waitUntil { !SaveState.isRunning && UiRobolectricTest.FakeMedia.published.contains("ig_PERM_1.jpg") })
            assertFalse("never nag again", SaveNotifications.shouldAskPermission(app))
        } finally { srv.stop() }
    }
}

