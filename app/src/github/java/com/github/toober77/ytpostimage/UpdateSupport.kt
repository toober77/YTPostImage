package com.github.toober77.ytpostimage

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import java.util.concurrent.Executors

/**
 * github flavor：主畫面的檢查更新整合（v1.9.0）。
 * 右上角「檢查更新」按鈕＋小紅點、一般開啟時背景靜默檢查（每天最多一次）、更新對話框／下載／安裝。
 * play flavor 以同名的空實作取代（src/play）。
 */
class UpdateSupport(private val a: Activity) {
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private fun dp(v: Int) = (v * a.resources.displayMetrics.density + 0.5f).toInt()

    private var updateUi: UpdateUi? = null
    private lateinit var updateDot: View
    private var autoCheckStarted = false

    /** 在主畫面上列右側加入低調的「檢查更新」按鈕，有新版時顯示小紅點。 */
    fun addButton(top: LinearLayout) {
        val upd = FrameLayout(a).apply {
            contentDescription = a.getString(R.string.update_button)
            isClickable = true
            isFocusable = true
            tag = "update_button"
            setOnClickListener { updateUi?.showDialog() }
        }
        upd.addView(ImageView(a).apply {
            setImageResource(R.drawable.ic_update)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER))
        updateDot = View(a).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFF1744.toInt()); setStroke(dp(1), COL_BG) }
            visibility = View.GONE
            tag = "update_dot"
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        upd.addView(updateDot, FrameLayout.LayoutParams(dp(9), dp(9), Gravity.TOP or Gravity.END).apply { topMargin = dp(6); rightMargin = dp(6) })
        top.addView(upd, LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(2) })
    }

    /** @param shared 是否從分享選單進入；分享進入時不檢查更新。 */
    fun onCreate(saved: Bundle?, shared: Boolean) {
        val u = UpdateUi(a)
        updateUi = u
        u.onChanged = { refreshUpdateDot() }
        refreshUpdateDot()
        // 只在第一次建立時清理舊的更新 APK（轉螢幕重建不刪，避免刪掉等待安裝的檔案）
        if (saved == null && UpdateChecker.pendingApk(a) == null) { try { UpdateChecker.cleanStale(a, keep = null) } catch (_: Throwable) {} }
        // 從分享進入時不檢查更新；只有一般開啟主畫面才在背景靜默檢查（每天最多一次）
        if (!shared && !autoCheckStarted && UpdateChecker.shouldAutoCheck(UpdateChecker.lastCheckMs(a), System.currentTimeMillis())) {
            autoCheckStarted = true
            io.execute {
                // 記錄嘗試時間：失敗也等 24 小時再試，避免一直重試
                UpdateChecker.setLastCheckMs(a, System.currentTimeMillis())
                val r = try { UpdateChecker.fetchLatest() } catch (_: Throwable) { null }
                if (r != null) UpdateChecker.cacheRelease(a, r)
                ui.post { if (!a.isDestroyed) refreshUpdateDot() }
            }
        }
    }

    fun onResume() { updateUi?.onResume() }

    fun onDestroy() {
        updateUi?.shutdown()
        io.shutdownNow()
    }

    private fun refreshUpdateDot() {
        if (!::updateDot.isInitialized) return
        updateDot.visibility = if (updateUi?.hasUpdate() == true) View.VISIBLE else View.GONE
    }

    internal fun updateDotVisibleForTest() = ::updateDot.isInitialized && updateDot.visibility == View.VISIBLE
    internal fun updateUiForTest() = updateUi

    private companion object {
        const val COL_BG = 0xFF121212.toInt()
    }
}
