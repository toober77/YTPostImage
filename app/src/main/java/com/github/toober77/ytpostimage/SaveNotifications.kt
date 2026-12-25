package com.github.toober77.ytpostimage

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/** 進度通知與背景失敗結果通知（v1.7.0）。 */
object SaveNotifications {
    const val CHANNEL_PROGRESS = "save_progress"
    const val CHANNEL_RESULT = "save_result"
    const val ID_PROGRESS = 1701
    const val ID_RESULT = 1702
    const val EXTRA_SHOW_RESULT = "com.github.toober77.ytpostimage.SHOW_SAVE_RESULT"
    private const val PREFS = "save_prefs"
    private const val KEY_ASKED = "notif_permission_asked"

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_PROGRESS, ctx.getString(R.string.channel_progress), NotificationManager.IMPORTANCE_LOW).apply {
            description = ctx.getString(R.string.channel_progress_desc)
            setShowBadge(false)
        })
        nm.createNotificationChannel(NotificationChannel(CHANNEL_RESULT, ctx.getString(R.string.channel_result), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = ctx.getString(R.string.channel_result_desc)
        })
    }

    /** Android 13+ 是否可以發通知（未授權時服務仍可執行，只是看不到通知）。 */
    fun canPost(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** 是否還需要在第一次儲存時請求通知權限（只問一次，拒絕後不再打擾）。 */
    fun shouldAskPermission(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33 || canPost(ctx)) return false
        return !ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ASKED, false)
    }

    fun markPermissionAsked(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ASKED, true).apply()
    }

    private fun openApp(ctx: Context, req: Int, showResult: Boolean): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (showResult) putExtra(EXTRA_SHOW_RESULT, true)
        }
        return PendingIntent.getActivity(ctx, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun progressText(ctx: Context, p: SaveProgress?): String {
        if (p == null) return ctx.getString(R.string.dlg_preparing)
        return ctx.getString(R.string.dlg_file, p.n, p.total, p.name) + bytesSuffix(ctx, p)
    }

    fun bytesSuffix(ctx: Context, p: SaveProgress): String {
        fun mb(b: Long) = if (b >= 1048576) "%.1f MB".format(b / 1048576.0) else "%.0f KB".format(b / 1024.0)
        return when {
            p.trimPercent >= 0 -> "　" + ctx.getString(R.string.dlg_trimming, p.trimPercent)
            p.editing -> "　" + ctx.getString(R.string.dlg_editing)
            p.totalBytes > 0 -> "　" + ctx.getString(R.string.dlg_bytes_total, mb(p.bytes), mb(p.totalBytes), p.percent)
            p.bytes > 0 -> "　" + ctx.getString(R.string.dlg_bytes, mb(p.bytes))
            else -> ""
        }
    }

    /** 進行中的通知（前景服務用，ongoing，有「中斷」動作）。 */
    fun buildProgress(ctx: Context, p: SaveProgress?, cancelling: Boolean): Notification {
        ensureChannels(ctx)
        val cancel = PendingIntent.getService(
            ctx, 1, Intent(ctx, SaveService::class.java).setAction(SaveService.ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = if (p == null) ctx.getString(R.string.dlg_title) else ctx.getString(R.string.notif_saving_title, p.n, p.total)
        val b = Notification.Builder(ctx, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_save)
            .setContentTitle(title)
            .setContentText(if (cancelling) ctx.getString(R.string.dlg_cancelling) else progressText(ctx, p))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(ctx, 2, false))
            .setCategory(Notification.CATEGORY_PROGRESS)
        if (p != null) {
            if (p.totalBytes > 0) b.setProgress(100, p.percent, false)
            else b.setProgress(p.total, p.n - 1, p.totalBytes <= 0 && p.bytes <= 0)
        } else b.setProgress(0, 0, true)
        if (!cancelling) b.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, ctx.getString(R.string.notif_cancel), cancel).build())
        return b.build()
    }

    /** 結果通知標題，例如「已存 3 個，2 個失敗」。 */
    fun resultTitle(ctx: Context, r: SaveResult): String =
        ctx.getString(if (r.cancelled) R.string.result_title_cancelled else R.string.result_title, r.savedCount, r.failedCount)

    /** 結果通知內文：失敗原因簡短統計，例如「1 個下載逾時、1 個下載失敗」。 */
    fun resultBreakdown(ctx: Context, r: SaveResult): String {
        val parts = ArrayList<String>()
        for (reason in FailReason.values()) {
            val n = r.failed.count { it.reason == reason }
            if (n > 0) parts.add(ctx.getString(R.string.result_reason_n, n, reasonText(ctx, reason)))
        }
        val skipped = r.files.count { it.notAttempted }
        if (skipped > 0) parts.add(ctx.getString(R.string.result_not_attempted, skipped))
        return parts.joinToString("、")
    }

    fun reasonText(ctx: Context, r: FailReason) = ctx.getString(
        when (r) {
            FailReason.NETWORK -> R.string.reason_network
            FailReason.DOWNLOAD -> R.string.reason_download
            FailReason.MEMORY -> R.string.reason_memory
            FailReason.EDIT -> R.string.reason_edit
            FailReason.STORAGE -> R.string.reason_storage
            FailReason.TIMEOUT -> R.string.reason_timeout
        }
    )

    /** 背景失敗的結果通知（與進度通知分開，服務結束後仍保留）；點一下開啟結果，點了就消失。 */
    fun buildResult(ctx: Context, r: SaveResult): Notification {
        ensureChannels(ctx)
        val breakdown = resultBreakdown(ctx, r)
        val big = breakdown + "\n" + ctx.getString(R.string.result_hint)
        return Notification.Builder(ctx, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_save)
            .setContentTitle(resultTitle(ctx, r))
            .setContentText(breakdown)
            .setStyle(Notification.BigTextStyle().bigText(big))
            .setAutoCancel(true)
            .setContentIntent(openApp(ctx, 3, true))
            .setCategory(Notification.CATEGORY_STATUS)
            .build()
    }

    /** 是否需要發結果通知：有檔案失敗（或中斷時有失敗）且 App 在背景。 */
    fun needsResultNotification(r: SaveResult, appInForeground: Boolean): Boolean =
        !appInForeground && (r.failedCount > 0)

    fun postResult(ctx: Context, r: SaveResult) {
        if (!canPost(ctx)) return
        try { ctx.getSystemService(NotificationManager::class.java).notify(ID_RESULT, buildResult(ctx, r)) } catch (_: Throwable) {}
    }

    fun cancelResult(ctx: Context) {
        try { ctx.getSystemService(NotificationManager::class.java).cancel(ID_RESULT) } catch (_: Throwable) {}
    }
}
