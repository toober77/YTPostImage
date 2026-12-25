package com.github.toober77.ytpostimage

import android.content.Intent
import android.content.pm.PackageManager
import android.view.View
import android.view.ViewGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** play flavor：主畫面沒有更新按鈕／紅點，也沒有自我更新程式與安裝權限。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class PlayFlavorRobolectricTest {
    private fun allViews(v: View, out: MutableList<View> = ArrayList()): List<View> {
        out.add(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) allViews(v.getChildAt(i), out)
        return out
    }

    private fun launch(intent: Intent? = null): MainActivity =
        (if (intent == null) Robolectric.buildActivity(MainActivity::class.java)
        else Robolectric.buildActivity(MainActivity::class.java, intent)).setup().get()

    private fun assertNoUpdateUi(a: MainActivity) {
        val views = allViews(a.window.decorView)
        assertNull("no update button", views.firstOrNull { it.tag == "update_button" })
        assertNull("no update red dot", views.firstOrNull { it.tag == "update_dot" })
        assertTrue("no view described as 檢查更新", views.none { it.contentDescription?.toString() == "檢查更新" })
    }

    @Test fun mainScreenHasNoUpdateButtonOrDot() {
        val a = launch()
        assertNoUpdateUi(a)
        // 主畫面其他功能仍在
        assertTrue(allViews(a.window.decorView).any { it is android.widget.EditText })
    }

    @Test fun shareLaunchHasNoUpdateUi() {
        val a = launch(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "hello"))
        assertNoUpdateUi(a)
    }

    @Test fun noSelfUpdateClassesOrState() {
        val loader = MainActivity::class.java.classLoader!!
        for (name in listOf("UpdateChecker", "UpdateUi")) {
            val present = try { Class.forName("com.github.toober77.ytpostimage.$name", false, loader); true } catch (_: ClassNotFoundException) { false }
            assertFalse("$name must not be in play flavor", present)
        }
        val app = RuntimeEnvironment.getApplication()
        // 沒有任何更新相關的偏好設定被寫入（例如 last_check）
        Thread.sleep(300)
        val prefs = app.getSharedPreferences("updates", 0)
        assertTrue("no update prefs written", prefs.all.isEmpty())
        assertFalse("no updates cache dir", java.io.File(app.cacheDir, "updates").exists())
    }

    @Test fun manifestHasNoInstallPermissionOrFileProvider() {
        val app = RuntimeEnvironment.getApplication()
        val pm = app.packageManager
        val info = pm.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS or PackageManager.GET_PROVIDERS)
        val perms = info.requestedPermissions?.toList() ?: emptyList()
        assertFalse("REQUEST_INSTALL_PACKAGES absent", perms.contains("android.permission.REQUEST_INSTALL_PACKAGES"))
        assertTrue("INTERNET kept", perms.contains("android.permission.INTERNET"))
        val providers = info.providers?.map { it.name } ?: emptyList()
        assertFalse("no FileProvider", providers.contains("androidx.core.content.FileProvider"))
        assertEquals("com.github.toober77.ytpostimage", app.packageName)
    }

    @Test fun noStartedActivitiesOnResume() {
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        c.pause().resume()
        assertNull(shadowOf(c.get()).nextStartedActivity)
    }
}
