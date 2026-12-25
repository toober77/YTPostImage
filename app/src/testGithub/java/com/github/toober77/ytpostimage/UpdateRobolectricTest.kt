package com.github.toober77.ytpostimage

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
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
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** v1.9.0：靜默檢查更新、紅點、更新對話框、下載與安裝。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class UpdateRobolectricTest {
    private val outDir = File("/workspace/release/YTPostImage-v1.9.0-screens").apply { mkdirs() }
    private lateinit var srv: TinyHttpServer
    private val apk = ByteArray(300_000) { (it % 251).toByte() }

    private fun releaseJson(tag: String, withApk: Boolean = true): ByteArray {
        val assets = if (withApk) """{"name":"YTPostImage-$tag.apk","browser_download_url":"${srv.url("/dl/YTPostImage-$tag.apk")}","size":${apk.size}}""" else ""
        return """{"tag_name":"$tag","body":"notes","assets":[$assets]}""".toByteArray()
    }

    private val prefs get() = RuntimeEnvironment.getApplication().getSharedPreferences("updates", 0)

    @Before fun setup() {
        srv = TinyHttpServer(mapOf("/dl/YTPostImage-v1.10.0.apk" to ("application/vnd.android.package-archive" to apk)))
        srv.put("/latest", "application/json", releaseJson("v1.10.0"))
        UpdateChecker.latestUrl = srv.url("/latest")
        prefs.edit().clear().commit()
        // Robolectric 每個測試的 cacheDir 路徑不同，但 FileProvider 會靜態快取根目錄；清掉快取避免跨測試找不到路徑
        try {
            val f = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
            f.isAccessible = true
            (f.get(null) as MutableMap<*, *>).clear()
        } catch (_: Throwable) {}
    }

    @After fun tearDown() {
        srv.stop()
        UpdateChecker.latestUrl = UpdateChecker.LATEST_URL
    }

    private fun idle(ms: Long = 0) {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        if (ms > 0) Thread.sleep(ms)
    }

    private fun waitFor(timeoutMs: Long = 8000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end && !cond()) idle(20)
        idle()
    }

    private fun allViews(v: View, out: MutableList<View> = ArrayList()): List<View> {
        out.add(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) out.addAll(allViews(v.getChildAt(i)))
        return out
    }

    private fun dialogViews(): List<View> {
        val d: Dialog = ShadowDialog.getLatestDialog() ?: return emptyList()
        return allViews(d.window!!.decorView)
    }

    private fun dialogButton(text: String) = dialogViews().filterIsInstance<Button>().first { it.text.toString() == text }
    private fun dialogStatus() = dialogViews().firstOrNull { it.tag == "update_status" }?.let { (it as TextView).text.toString() }

    private fun shot(v: View, name: String) {
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        File(outDir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun launch(): MainActivity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

    @Test fun shareLaunchSkipsAutoCheck() {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "https://www.youtube.com/post/Ugkx")
        Robolectric.buildActivity(MainActivity::class.java, i).setup().get()
        repeat(30) { idle(20) }
        assertNull("no request on share launch", srv.hits["/latest"])
        assertEquals(0L, UpdateChecker.lastCheckMs(RuntimeEnvironment.getApplication()))
    }

    @Test fun normalLaunchChecksSilentlyShowsDotWithoutDialog() {
        val a = launch()
        waitFor { a.updateSupportForTest().updateDotVisibleForTest() }
        assertEquals(1, srv.hits["/latest"])
        assertTrue("red dot shown", a.updateSupportForTest().updateDotVisibleForTest())
        assertEquals("v1.10.0", UpdateChecker.cachedRelease(a)!!.tag)
        assertTrue(UpdateChecker.lastCheckMs(a) > 0)
        assertFalse("no dialog auto-opened", a.updateSupportForTest().updateUiForTest()!!.dialogShowingForTest())
        assertNull(ShadowDialog.getLatestDialog()?.takeIf { it.isShowing })
        shot(a.window.decorView, "main_update_red_dot.png")
    }

    @Test fun autoCheckObeys24hThrottleButKeepsDot() {
        // 上次檢查在 1 小時前，已快取新版
        prefs.edit().putLong("last_check", System.currentTimeMillis() - 60 * 60 * 1000)
            .putString("tag", "v1.10.0").putString("apk_url", srv.url("/dl/YTPostImage-v1.10.0.apk")).commit()
        val a = launch()
        repeat(30) { idle(20) }
        assertNull("throttled: no request", srv.hits["/latest"])
        assertTrue("dot stays from cache", a.updateSupportForTest().updateDotVisibleForTest())

        // 超過 24 小時 → 會檢查
        prefs.edit().putLong("last_check", System.currentTimeMillis() - UpdateChecker.DAY_MS - 1000).commit()
        val b = launch()
        waitFor { srv.hits["/latest"] != null }
        assertEquals(1, srv.hits["/latest"])
        assertTrue(b.updateSupportForTest().updateDotVisibleForTest())
    }

    @Test fun upToDateShowsNoDot() {
        srv.put("/latest", "application/json", releaseJson("v1.9.0"))
        val a = launch()
        waitFor { srv.hits["/latest"] != null && UpdateChecker.cachedRelease(a) != null }
        repeat(10) { idle(20) }
        assertFalse(a.updateSupportForTest().updateDotVisibleForTest())
    }

    @Test fun autoCheckErrorIsSilent() {
        srv.put("/latest", "application/json", "{broken".toByteArray())
        val a = launch()
        waitFor { srv.hits["/latest"] != null }
        repeat(10) { idle(20) }
        assertFalse(a.updateSupportForTest().updateDotVisibleForTest())
        assertNull(ShadowDialog.getLatestDialog()?.takeIf { it.isShowing })
        assertFalse(a.isFinishing)
    }

    /** 目前安裝版本（從 packageManager 讀，升版時不用改測試；AGP 8 預設不產生 BuildConfig）。 */
    private fun currentVersionName(a: MainActivity): String =
        a.packageManager.getPackageInfo(a.packageName, 0).versionName ?: "?"

    private fun openDialog(a: MainActivity) {
        a.window.decorView.findViewWithTag<View>("update_button").performClick()
        idle()
        assertTrue(a.updateSupportForTest().updateUiForTest()!!.dialogShowingForTest())
    }

    @Test fun manualCheckUpToDate() {
        srv.put("/latest", "application/json", releaseJson("v1.9.0"))
        prefs.edit().putLong("last_check", System.currentTimeMillis()).commit()
        val a = launch()
        openDialog(a)
        assertTrue(dialogViews().filterIsInstance<TextView>().any { it.text.toString() == "目前版本：v${currentVersionName(a)}" })
        dialogButton("檢查更新").performClick()
        val u = a.updateSupportForTest().updateUiForTest()!!
        waitFor { u.lastManualStatus != null }
        assertEquals("已是最新版本", dialogStatus())
        assertFalse(u.installVisibleForTest())
    }

    @Test fun manualCheckFindsNewerVersionAndBypassesThrottle() {
        prefs.edit().putLong("last_check", System.currentTimeMillis()).commit()
        val a = launch()
        repeat(10) { idle(20) }
        assertNull(srv.hits["/latest"])
        openDialog(a)
        assertEquals("尚未檢查", dialogStatus())
        dialogButton("檢查更新").performClick()
        val u = a.updateSupportForTest().updateUiForTest()!!
        waitFor { u.lastManualStatus != null }
        assertEquals(1, srv.hits["/latest"])
        assertEquals("發現新版本：v1.10.0", dialogStatus())
        assertTrue(u.installVisibleForTest())
        assertTrue(a.updateSupportForTest().updateDotVisibleForTest())
    }

    @Test fun manualCheckError() {
        srv.put("/latest", "application/json", "oops".toByteArray())
        prefs.edit().putLong("last_check", System.currentTimeMillis()).commit()
        val a = launch()
        openDialog(a)
        dialogButton("檢查更新").performClick()
        val u = a.updateSupportForTest().updateUiForTest()!!
        waitFor { u.lastManualStatus != null }
        assertEquals("檢查失敗，請稍後再試", dialogStatus())
        assertFalse(u.installVisibleForTest())
    }

    private fun updatesDir() = File(RuntimeEnvironment.getApplication().cacheDir, "updates")

    private fun prepareNewer(a: MainActivity) {
        UpdateChecker.cacheRelease(a, ReleaseInfo("v1.10.0", srv.url("/dl/YTPostImage-v1.10.0.apk"), apk.size.toLong(), null))
    }

    @Test fun downloadShowsProgressThenAsksPermissionWhenNotAllowed() {
        prefs.edit().putLong("last_check", System.currentTimeMillis()).commit()
        shadowOf(RuntimeEnvironment.getApplication().packageManager).setCanRequestPackageInstalls(false)
        srv.stall.add("/dl/YTPostImage-v1.10.0.apk")
        srv.stallAfter = 100_000
        val a = launch()
        prepareNewer(a)
        openDialog(a)
        assertEquals("有新版本：v1.10.0", dialogStatus())
        dialogButton("下載並安裝").performClick()
        val u = a.updateSupportForTest().updateUiForTest()!!
        waitFor { u.progressShowingForTest() && srv.hits["/dl/YTPostImage-v1.10.0.apk"] != null }
        assertTrue(u.progressShowingForTest())
        waitFor { dialogViews().any { it.tag == "update_progress" && (it as TextView).text.isNotEmpty() } }
        val pt = dialogViews().first { it.tag == "update_progress" } as TextView
        assertTrue(pt.text.toString(), pt.text.toString().contains("%"))
        // 取消 → 刪除半成品
        u.cancelDownloadForTest()
        waitFor { !u.downloadingForTest() }
        assertFalse(u.progressShowingForTest())
        val leftovers = updatesDir().listFiles()?.toList().orEmpty()
        assertTrue("partial deleted: $leftovers", leftovers.none { it.name.endsWith(".part") || it.name.endsWith(".apk") })
        assertNull("installer not launched", shadowOf(a).nextStartedActivity)
    }

    @Test fun downloadCompletesAndGuidesUnknownSourcesPermission() {
        prefs.edit().putLong("last_check", System.currentTimeMillis()).commit()
        shadowOf(RuntimeEnvironment.getApplication().packageManager).setCanRequestPackageInstalls(false)
        val a = launch()
        prepareNewer(a)
        openDialog(a)
        dialogButton("下載並安裝").performClick()
        val u = a.updateSupportForTest().updateUiForTest()!!
        waitFor { UpdateChecker.pendingApk(a) != null }
        val f = UpdateChecker.pendingApk(a)!!
        assertEquals("YTPostImage-v1.10.0.apk", f.name)
        assertEquals(apk.size.toLong(), f.length())
        assertTrue(dialogViews().filterIsInstance<TextView>().any { it.text.toString().contains("安裝未知應用程式") })
        assertNull(shadowOf(a).nextStartedActivity)

        dialogViews().filterIsInstance<Button>().first { it.tag == "update_perm_open" }.performClick()
        val settings = u.lastSettingsIntentForTest!!
        assertEquals(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, settings.action)
        assertEquals("package:${a.packageName}", settings.dataString)

        // 使用者允許後回到 App
        shadowOf(RuntimeEnvironment.getApplication().packageManager).setCanRequestPackageInstalls(true)
        u.onResume()
        val install = u.lastInstallIntentForTest!!
        assertNotNull(install)
        assertEquals(Intent.ACTION_VIEW, install.action)
        assertEquals("application/vnd.android.package-archive", install.type)
        assertEquals("content", install.dataString?.substringBefore(":"))
        assertTrue(install.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertNull(UpdateChecker.pendingApk(a))
    }

    @Test fun downloadLaunchesInstallerWhenAllowed() {
        prefs.edit().putLong("last_check", System.currentTimeMillis()).commit()
        shadowOf(RuntimeEnvironment.getApplication().packageManager).setCanRequestPackageInstalls(true)
        val a = launch()
        prepareNewer(a)
        openDialog(a)
        shot(ShadowDialog.getLatestDialog()!!.window!!.decorView, "update_dialog_newer.png")
        dialogButton("下載並安裝").performClick()
        val u = a.updateSupportForTest().updateUiForTest()!!
        waitFor { u.lastInstallIntentForTest != null }
        val install = u.lastInstallIntentForTest!!
        assertNotNull(install)
        assertEquals(Intent.ACTION_VIEW, install.action)
        assertEquals("application/vnd.android.package-archive", install.type)
        assertTrue(install.data.toString().startsWith("content://${a.packageName}.fileprovider/"))
        assertTrue(File(updatesDir(), "YTPostImage-v1.10.0.apk").isFile)
    }

    @Test fun downloadErrorDeletesPartial() {
        prefs.edit().putLong("last_check", System.currentTimeMillis()).commit()
        srv.truncate["/dl/YTPostImage-v1.10.0.apk"] = 1000
        val a = launch()
        prepareNewer(a)
        openDialog(a)
        dialogButton("下載並安裝").performClick()
        val u = a.updateSupportForTest().updateUiForTest()!!
        waitFor { srv.hits["/dl/YTPostImage-v1.10.0.apk"] != null && !u.downloadingForTest() && !u.progressShowingForTest() }
        repeat(10) { idle(20) }
        val leftovers = updatesDir().listFiles()?.toList().orEmpty()
        assertTrue("partial deleted: $leftovers", leftovers.isEmpty())
        assertNull(shadowOf(a).nextStartedActivity)
    }

    @Test fun staleApksCleanedOnStartup() {
        val d = updatesDir().apply { mkdirs() }
        File(d, "YTPostImage-v1.8.5.apk").writeBytes(ByteArray(10))
        File(d, "x.apk.part").writeBytes(ByteArray(10))
        prefs.edit().putLong("last_check", System.currentTimeMillis()).commit()
        launch()
        assertTrue(d.listFiles()!!.isEmpty())
    }
}
