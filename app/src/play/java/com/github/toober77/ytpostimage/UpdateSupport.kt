package com.github.toober77.ytpostimage

import android.app.Activity
import android.os.Bundle
import android.widget.LinearLayout

/**
 * play flavor：空實作。不含任何自我更新程式、更新按鈕或紅點，
 * 也不含 REQUEST_INSTALL_PACKAGES 權限與更新用的 FileProvider。
 */
class UpdateSupport(@Suppress("UNUSED_PARAMETER") a: Activity) {
    fun addButton(top: LinearLayout) {}
    fun onCreate(saved: Bundle?, shared: Boolean) {}
    fun onResume() {}
    fun onDestroy() {}
}
