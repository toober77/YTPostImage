package com.github.toober77.ytpostimage

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.view.View
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * edge-to-edge 處理（v1.6.1）：targetSdk 35 在 Android 15 會強制 edge-to-edge，內容會畫到狀態列／導航列底下。
 * 這裡用 AndroidX 的 ViewCompat 監聽 insets，把系統列＋螢幕缺口（可選加上鍵盤）的大小加到指定 view 的 padding，
 * 並讓所有 Android 版本都採 edge-to-edge，行為一致。padding 一律是「原本的 padding＋insets」，每次重算，不會累加。
 */
object SystemBarInsets {
    /** 所有版本都改成 edge-to-edge，並把狀態列／導航列設為透明、圖示白色（深色主題）。 */
    fun enableEdgeToEdge(activity: Activity) {
        val w = activity.window
        WindowCompat.setDecorFitsSystemWindows(w, false)
        w.statusBarColor = Color.TRANSPARENT
        w.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) {
            w.isStatusBarContrastEnforced = false
            w.isNavigationBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(w, w.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
    }

    fun barTypes(includeIme: Boolean): Int {
        var t = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        if (includeIme) t = t or WindowInsetsCompat.Type.ime()
        return t
    }

    /** 系統列＋缺口（＋鍵盤）的 insets；鍵盤蓋住導航列時取較大值，不會重複計算。 */
    fun bars(insets: WindowInsetsCompat, includeIme: Boolean): Insets = insets.getInsets(barTypes(includeIme))

    /**
     * 對 [view] 加上 padding：原本的 padding（[baseLeft]…）加上 insets。
     * [sides]／[top]／[bottom] 控制要套用哪些邊。
     */
    fun pad(
        view: View,
        includeIme: Boolean = false,
        baseLeft: Int = view.paddingLeft,
        baseTop: Int = view.paddingTop,
        baseRight: Int = view.paddingRight,
        baseBottom: Int = view.paddingBottom,
        left: Boolean = true,
        top: Boolean = true,
        right: Boolean = true,
        bottom: Boolean = true,
    ) {
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val b = bars(insets, includeIme)
            v.setPadding(
                baseLeft + if (left) b.left else 0,
                baseTop + if (top) b.top else 0,
                baseRight + if (right) b.right else 0,
                baseBottom + if (bottom) b.bottom else 0,
            )
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }
}
