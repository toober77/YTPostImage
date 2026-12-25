package com.github.toober77.ytpostimage

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.Executors

/**
 * 檢查更新的畫面（v1.9.0）：右上角按鈕的對話框、手動檢查、下載進度、安裝權限引導與喚起系統安裝程式。
 * 只有使用者主動操作才會出現任何對話框。
 */
class UpdateUi(private val a: Activity) {
    companion object {
        private const val COL_TEXT = 0xFFE6E6E6.toInt()
        private const val COL_SUB = 0xFFAAAAAA.toInt()
        private const val COL_ACCENT = 0xFFEF5350.toInt()
        private const val COL_BOX = 0xFF1E1E1E.toInt()
    }

    private val io = Executors.newSingleThreadExecutor()
    private fun dp(v: Int) = (v * a.resources.displayMetrics.density + 0.5f).toInt()

    private var dialog: Dialog? = null
    private var statusText: TextView? = null
    private var installBtn: Button? = null
    private var checkBtn: Button? = null
    private var progressDialog: Dialog? = null
    private var progressText: TextView? = null
    private var progressBar: ProgressBar? = null
    @Volatile private var downloadCancelled = false
    @Volatile private var downloading = false
    /** 最近一次手動檢查的結果文字（測試用）。 */
    var lastManualStatus: String? = null
        private set

    val currentVersion: String get() = try {
        a.packageManager.getPackageInfo(a.packageName, 0).versionName ?: "?"
    } catch (_: Throwable) { "?" }

    /** 快取中的 release 是否比目前版本新。 */
    fun hasUpdate(): Boolean {
        val r = UpdateChecker.cachedRelease(a) ?: return false
        return UpdateChecker.isNewer(r.tag, currentVersion)
    }

    private fun box() = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(18), dp(20), dp(10))
        background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(COL_BOX) }
    }

    private fun text(s: String, size: Float, color: Int) = TextView(a).apply { text = s; textSize = size; setTextColor(color) }

    private fun button(s: String, accent: Boolean = false, onClick: () -> Unit) =
        Button(a, null, android.R.attr.borderlessButtonStyle).apply {
            text = s
            isAllCaps = false
            textSize = 14f
            setTextColor(if (accent) COL_ACCENT else COL_TEXT)
            minHeight = 0; minimumHeight = dp(44)
            setOnClickListener { onClick() }
        }

    private fun show(content: View, cancelable: Boolean = true): Dialog {
        val d = Dialog(a)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        d.setContentView(content)
        d.setCancelable(cancelable)
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        d.show()
        d.window?.setLayout((a.resources.displayMetrics.widthPixels * 0.88f).toInt(), -2)
        return d
    }

    private fun statusFor(r: ReleaseInfo?): String = when {
        r == null -> a.getString(R.string.update_unknown)
        UpdateChecker.isNewer(r.tag, currentVersion) -> a.getString(R.string.update_latest_new, r.display)
        else -> a.getString(R.string.update_latest_yes)
    }

    /** 使用者點右上角按鈕：顯示版本資訊對話框（不會自動出現）。 */
    fun showDialog() {
        dialog?.dismiss()
        val b = box()
        b.addView(text(a.getString(R.string.update_title), 18f, COL_TEXT))
        b.addView(text(a.getString(R.string.update_current, currentVersion), 14f, COL_SUB).apply { setPadding(0, dp(10), 0, 0) })
        val cached = UpdateChecker.cachedRelease(a)
        val st = text(statusFor(cached), 15f, COL_TEXT).apply { setPadding(0, dp(4), 0, dp(8)); tag = "update_status" }
        statusText = st
        b.addView(st)
        val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        row.addView(button(a.getString(R.string.update_close)) { dialog?.dismiss() })
        checkBtn = button(a.getString(R.string.update_check)) { manualCheck() }
        row.addView(checkBtn)
        installBtn = button(a.getString(R.string.update_download_install), accent = true) { startDownload() }.apply {
            tag = "update_install"
            visibility = if (cached != null && UpdateChecker.isNewer(cached.tag, currentVersion) && cached.apkUrl != null) View.VISIBLE else View.GONE
        }
        row.addView(installBtn)
        b.addView(row, LinearLayout.LayoutParams(-1, -2))
        dialog = show(b).also { it.setOnDismissListener { dialog = null } }
    }

    private fun manualCheck() {
        val st = statusText ?: return
        st.text = a.getString(R.string.update_checking)
        checkBtn?.isEnabled = false
        io.execute {
            val r = try { UpdateChecker.fetchLatest() } catch (_: Throwable) { null }
            a.runOnUiThread {
                if (a.isDestroyed) return@runOnUiThread
                checkBtn?.isEnabled = true
                val msg = if (r == null) a.getString(R.string.update_failed)
                else {
                    UpdateChecker.cacheRelease(a, r)
                    UpdateChecker.setLastCheckMs(a, System.currentTimeMillis())
                    if (UpdateChecker.isNewer(r.tag, currentVersion)) a.getString(R.string.update_found, r.display)
                    else a.getString(R.string.update_latest_yes)
                }
                lastManualStatus = msg
                if (dialog?.isShowing == true) {
                    st.text = msg
                    installBtn?.visibility = if (r != null && UpdateChecker.isNewer(r.tag, currentVersion) && r.apkUrl != null) View.VISIBLE else
                        if (r == null && hasUpdate() && UpdateChecker.cachedRelease(a)?.apkUrl != null) View.VISIBLE else View.GONE
                }
                onChanged?.invoke()
            }
        }
    }

    /** 測試用：Robolectric 不會記錄無法解析的隱式安裝 Intent，這裡保留最後一次送出的安裝 Intent。 */
    var lastInstallIntentForTest: Intent? = null
    var lastSettingsIntentForTest: Intent? = null

    /** 紅點狀態可能改變時通知 MainActivity。 */
    var onChanged: (() -> Unit)? = null

    // ---------------- 下載 ----------------

    private fun startDownload() {
        val r = UpdateChecker.cachedRelease(a) ?: return
        val url = r.apkUrl ?: return
        if (downloading) return
        dialog?.dismiss()
        downloading = true
        downloadCancelled = false
        val b = box()
        b.addView(text(a.getString(R.string.update_downloading, r.display), 16f, COL_TEXT))
        progressBar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            isIndeterminate = true
            progressTintList = android.content.res.ColorStateList.valueOf(COL_ACCENT)
        }
        b.addView(progressBar, LinearLayout.LayoutParams(-1, dp(12)).apply { topMargin = dp(14) })
        progressText = text("", 13f, COL_SUB).apply { setPadding(0, dp(6), 0, dp(6)); tag = "update_progress" }
        b.addView(progressText)
        val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        row.addView(button(a.getString(R.string.cancel)) { downloadCancelled = true; UpdateChecker.cancelActiveDownload() })
        b.addView(row, LinearLayout.LayoutParams(-1, -2))
        progressDialog = show(b, cancelable = false)
        io.execute {
            try {
                val f = UpdateChecker.downloadApk(a, url, r.tag, { downloadCancelled }) { read, total ->
                    a.runOnUiThread { updateProgress(read, total) }
                }
                a.runOnUiThread {
                    downloading = false
                    progressDialog?.dismiss(); progressDialog = null
                    if (!a.isDestroyed) installOrAsk(f)
                }
            } catch (e: Throwable) {
                a.runOnUiThread {
                    downloading = false
                    progressDialog?.dismiss(); progressDialog = null
                    // 取消不提示；失敗才提示（使用者主動下載，可以知道結果）
                    if (!downloadCancelled && e !is SaveCancelledException && !a.isDestroyed)
                        Toast.makeText(a, R.string.update_download_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun mb(n: Long) = String.format(java.util.Locale.US, "%.1f", n / 1048576.0)

    private fun updateProgress(read: Long, total: Long) {
        val pb = progressBar ?: return
        if (total > 0) {
            pb.isIndeterminate = false
            pb.progress = ((read * 1000) / total).toInt().coerceIn(0, 1000)
            progressText?.text = "${mb(read)} / ${mb(total)} MB（${read * 100 / total}%）"
        } else {
            progressText?.text = "${mb(read)} MB"
        }
    }

    // ---------------- 安裝 ----------------

    private fun canInstall(): Boolean = try { a.packageManager.canRequestPackageInstalls() } catch (_: Throwable) { false }

    fun installOrAsk(f: File) {
        if (!f.isFile) return
        if (canInstall()) {
            UpdateChecker.setPendingApk(a, null)
            launchInstaller(f)
        } else {
            UpdateChecker.setPendingApk(a, f)
            showPermissionGuide()
        }
    }

    private fun showPermissionGuide() {
        val b = box()
        b.addView(text(a.getString(R.string.update_perm_title), 18f, COL_TEXT))
        b.addView(text(a.getString(R.string.update_perm_msg), 14f, COL_SUB).apply { setPadding(0, dp(10), 0, dp(8)) })
        val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        row.addView(button(a.getString(R.string.cancel)) { UpdateChecker.setPendingApk(a, null); permissionDialog?.dismiss() })
        row.addView(button(a.getString(R.string.update_perm_open), accent = true) {
            try {
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}")).also {
                    lastSettingsIntentForTest = it
                    a.startActivity(it)
                }
            } catch (_: Throwable) {
                try { a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)) } catch (_: Throwable) {}
            }
        }.apply { tag = "update_perm_open" })
        b.addView(row, LinearLayout.LayoutParams(-1, -2))
        val d = show(b)
        // 取消按鈕關閉對話框
        (row.getChildAt(0) as Button).setOnClickListener { UpdateChecker.setPendingApk(a, null); d.dismiss() }
        permissionDialog = d
    }
    private var permissionDialog: Dialog? = null

    fun launchInstaller(f: File) {
        try {
            val uri = FileProvider.getUriForFile(a, "${a.packageName}.fileprovider", f)
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            lastInstallIntentForTest = i
            a.startActivity(i)
        } catch (e: Throwable) {
            Toast.makeText(a, R.string.update_download_failed, Toast.LENGTH_SHORT).show()
        }
    }

    /** 從「允許安裝未知應用程式」設定頁回來：已允許就繼續安裝。 */
    fun onResume() {
        val p = UpdateChecker.pendingApk(a) ?: return
        if (canInstall()) {
            UpdateChecker.setPendingApk(a, null)
            permissionDialog?.dismiss(); permissionDialog = null
            launchInstaller(p)
        }
    }

    fun dialogShowingForTest() = dialog?.isShowing == true
    fun progressShowingForTest() = progressDialog?.isShowing == true
    fun statusForTest() = statusText?.text?.toString()
    fun installVisibleForTest() = installBtn?.visibility == View.VISIBLE
    fun cancelDownloadForTest() { downloadCancelled = true; UpdateChecker.cancelActiveDownload() }
    fun downloadingForTest() = downloading
    fun shutdown() { downloadCancelled = true; io.shutdownNow() }
}
