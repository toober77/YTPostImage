package com.github.toober77.ytpostimage

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 儲存狀態（v1.7.0）：服務寫入、畫面觀察。與服務同在一個行程，畫面旋轉或退到背景再回來都能重新接上。
 */
object SaveState {
    sealed class State {
        object Idle : State()
        class Running(val jobId: Long, val progress: SaveProgress?, val cancelling: Boolean) : State()
        class Done(val result: SaveResult) : State()
    }

    fun interface Listener { fun onState(s: State) }

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<Listener>()
    @Volatile var state: State = State.Idle
        private set

    val isRunning get() = state is State.Running

    fun addListener(l: Listener) { listeners.addIfAbsent(l) }
    fun removeListener(l: Listener) { listeners.remove(l) }

    fun set(s: State) {
        state = s
        main.post { listeners.forEach { it.onState(s) } }
    }

    /** 畫面已處理完結果後呼叫。 */
    fun clearDone(jobId: Long) {
        val s = state
        if (s is State.Done && s.result.jobId == jobId) state = State.Idle
    }

    /** App 是否在前景（MainActivity 可見）。 */
    @Volatile var mainVisible = false
}

/** 前景服務（dataSync）：在背景繼續儲存，顯示進度通知（含「中斷」）。不使用 wake lock。 */
class SaveService : Service() {
    companion object {
        const val ACTION_START = "com.github.toober77.ytpostimage.SAVE_START"
        const val ACTION_CANCEL = "com.github.toober77.ytpostimage.SAVE_CANCEL"
        const val EXTRA_JOB = "job"

        /** 送出工作並啟動服務；回傳是否成功啟動。 */
        fun start(ctx: Context, job: SaveJob): Boolean {
            SaveJobs.put(job)
            return try {
                val i = Intent(ctx, SaveService::class.java).setAction(ACTION_START).putExtra(EXTRA_JOB, job.id)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
                true
            } catch (t: Throwable) {
                android.util.Log.w("SaveService", "start failed", t)
                SaveJobs.remove(job.id)
                false
            }
        }

        fun cancel(ctx: Context) {
            try { ctx.startService(Intent(ctx, SaveService::class.java).setAction(ACTION_CANCEL)) } catch (_: Throwable) {}
        }
    }

    @Volatile private var cancelled = false
    @Volatile private var running = false
    private var worker: Thread? = null
    private var lastNotify = 0L
    private var lastProgress: SaveProgress? = null
    private var currentJobId = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            if (running) {
                cancelled = true
                SaveState.set(SaveState.State.Running(currentJobId, lastProgress, true))
                updateNotification(lastProgress, true, force = true)
            } else if (!SaveState.isRunning) {
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }
        val jobId = intent?.getLongExtra(EXTRA_JOB, -1L) ?: -1L
        val job = SaveJobs.get(jobId)
        if (job == null) {
            if (!running) stopSelf(startId)
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY
        running = true
        cancelled = false
        currentJobId = job.id
        lastProgress = null
        SaveNotifications.ensureChannels(this)
        promoteToForeground(SaveNotifications.buildProgress(this, null, false))
        SaveState.set(SaveState.State.Running(job.id, null, false))
        val app = applicationContext
        worker = Thread({
            var result: SaveResult? = null
            try {
                result = SaveEngine.run(app, job, { cancelled }) { p -> onProgress(job.id, p) }
            } catch (t: Throwable) {
                // 非預期錯誤：已處理的保留，其餘標為失敗
                result = SaveResult(job.id, job.prefix, cancelled, job.items.map {
                    FileOutcome(it.index, ImageSaver.fileName(job.prefix, it.index + 1, if (it.image.isVideo) "mp4" else "jpg"), it.image.isVideo, false, FailReason.DOWNLOAD)
                }, 0)
            } finally {
                try {
                    val r = result!!
                    try { SaveResultStore.save(app, r) } catch (_: Throwable) {}
                    SaveJobs.remove(job.id)
                    SaveState.set(SaveState.State.Done(r))
                    Handler(Looper.getMainLooper()).post { showFinishToast(app, r) }
                    if (SaveNotifications.needsResultNotification(r, SaveState.mainVisible)) SaveNotifications.postResult(app, r)
                } finally {
                    running = false
                    stopForegroundCompat()
                    stopSelf()
                }
            }
        }, "save-worker").apply { start() }
        return START_NOT_STICKY
    }

    private fun promoteToForeground(n: android.app.Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(SaveNotifications.ID_PROGRESS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(SaveNotifications.ID_PROGRESS, n)
        } catch (_: Throwable) {
            // 無法進入前景時仍繼續在背景執行（行程仍存活）
        }
    }

    private fun stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
        } catch (_: Throwable) {}
        try { getSystemService(NotificationManager::class.java).cancel(SaveNotifications.ID_PROGRESS) } catch (_: Throwable) {}
    }

    private fun onProgress(jobId: Long, p: SaveProgress) {
        lastProgress = p
        if (!cancelled) SaveState.set(SaveState.State.Running(jobId, p, false))
        updateNotification(p, cancelled, force = false)
    }

    private fun updateNotification(p: SaveProgress?, cancelling: Boolean, force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastNotify < 400) return
        lastNotify = now
        if (!SaveNotifications.canPost(this)) return
        try { getSystemService(NotificationManager::class.java).notify(SaveNotifications.ID_PROGRESS, SaveNotifications.buildProgress(this, p, cancelling)) } catch (_: Throwable) {}
    }

    override fun onDestroy() {
        if (running) cancelled = true
        super.onDestroy()
    }

    /** dataSync 前景服務時間用完（Android 15）時系統會呼叫；中斷並停止。 */
    override fun onTimeout(startId: Int, fgsType: Int) {
        cancelled = true
        stopForegroundCompat()
        stopSelf()
    }
}

/** 儲存完成的 toast（用 applicationContext，App 在背景也會顯示）。 */
fun showFinishToast(ctx: Context, r: SaveResult) {
    val msg = when {
        r.cancelled -> ctx.getString(R.string.cancelled_n, r.savedCount)
        r.failedCount == 0 -> {
            var m = savedMessageFor(ctx, r.savedCount, r.savedVideos)
            if (r.lowRes > 0) m += ctx.getString(R.string.saved_lowres, r.lowRes)
            m
        }
        else -> {
            var m = ctx.getString(R.string.saved_partial_short, r.savedCount, r.failedCount)
            if (r.timeoutCount > 0) m += "（" + ctx.getString(R.string.timeout_n, r.timeoutCount) + "）"
            m
        }
    }
    Toast.makeText(ctx, msg, if (!r.cancelled && r.failedCount == 0) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
}

fun savedMessageFor(ctx: Context, ok: Int, videos: Int): String = when {
    videos == 0 -> ctx.getString(R.string.saved_n, ok)
    videos == ok -> ctx.getString(R.string.saved_videos_only, ok)
    else -> ctx.getString(R.string.saved_mixed, ok - videos, videos)
}
