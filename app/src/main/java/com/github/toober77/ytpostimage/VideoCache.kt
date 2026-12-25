package com.github.toober77.ytpostimage

import android.content.Context
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** 影片快取（v1.8.0）：編輯器先把影片下載到 cacheDir/video_trim，重新進入編輯器與儲存裁切時重用。 */
object VideoCache {
    /** 未受保護的快取檔超過這個時間沒被修改就視為殘留（App 長時間不結束時的保險）。 */
    internal const val MAX_AGE_MS = 24 * 60 * 60 * 1000L
    /** 未受保護的快取檔總容量上限；超過時從最舊的開始刪。 */
    internal const val MAX_UNPROTECTED_BYTES = 512L * 1024 * 1024

    private val lock = Any()
    /** 行程啟動當下就存在的檔案（名稱 → 大小 to 修改時間）；只有這些才可能是上次行程留下的殘留。null 表示尚未記錄。 */
    private var startupFiles: Map<String, Pair<Long, Long>>? = null
    /** 這次行程中被使用過的檔名（下載中、下載完成、重用既有檔案），一律不刪。 */
    private val inUse = HashSet<String>()
    /** 啟動清理的背景執行緒（測試用來等待完成）。 */
    @Volatile internal var startupThread: Thread? = null
        private set
    /** 這個行程是否已啟動過啟動清理（測試用，不會被 [resetForTest] 清掉）。 */
    @Volatile internal var startupCleanupStarted = false
        private set

    fun dir(ctx: Context) = File(ctx.cacheDir, "video_trim").apply { mkdirs() }

    private fun nameFor(id: String): String {
        val md = MessageDigest.getInstance("SHA-1").digest(id.toByteArray())
        return md.joinToString("") { "%02x".format(it) } + ".mp4"
    }

    /** 取得快取檔；沒有就用 [ctl] 下載（進度、中斷、停滯逾時）。下載失敗或中斷會刪掉半成品。 */
    fun getOrDownload(ctx: Context, id: String, url: String, ctl: TransferControl?): File {
        EditStore.cachedVideo(id)?.let { return it }
        val target = File(dir(ctx), nameFor(id))
        val part = File(dir(ctx), nameFor(id) + ".part")
        // 從開始前就標記使用中，啟動清理就不會刪到正在下載或剛下載好的檔案
        synchronized(lock) { inUse.add(target.name); inUse.add(part.name) }
        if (target.isFile && target.length() > 0) { EditStore.setCachedVideo(id, target); return target }
        try {
            part.outputStream().use { out -> YouTubeClient.downloadTo(url, out, ctl) }
            ctl?.check()
            if (!part.renameTo(target)) throw IOException("rename failed")
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
        EditStore.setCachedVideo(id, target)
        return target
    }

    /** 清掉資料夾中沒有被 EditStore 記錄的殘留檔（例如上次行程留下的）。 */
    fun deleteOrphans(ctx: Context, keep: Set<String>) {
        dir(ctx).listFiles()?.forEach { f -> if (f.name !in keep) f.delete() }
    }

    /**
     * App 行程啟動時呼叫（[App.onCreate]）：先記下目前資料夾內的檔案，再到背景執行緒清理。
     * 只清「啟動前就存在、而且之後沒被修改過」的檔案，所以這次行程新下載或正在下載的檔案不會被刪。
     */
    fun startStartupCleanup(ctx: Context) {
        val app = ctx.applicationContext
        if (!captureStartupFiles(app)) return
        startupCleanupStarted = true
        startupThread = Thread({
            try { cleanup(app) } catch (_: Throwable) { /* 清理失敗不影響 App */ }
        }, "video-cache-cleanup").apply { isDaemon = true; start() }
    }

    /** 記錄行程啟動當下的檔案；已經記錄過（或已經清理過）就回傳 false。 */
    private fun captureStartupFiles(ctx: Context): Boolean = synchronized(lock) {
        if (startupFiles != null) return false
        startupFiles = snapshot(ctx)
        true
    }

    /** 測試用：只記錄啟動時的檔案，不啟動背景清理（方便控制清理時機）。 */
    internal fun captureStartupFilesForTest(ctx: Context) { captureStartupFiles(ctx) }

    private fun snapshot(ctx: Context): Map<String, Pair<Long, Long>> {
        val d = File(ctx.cacheDir, "video_trim")
        val m = HashMap<String, Pair<Long, Long>>()
        d.listFiles()?.forEach { f -> if (f.isFile) m[f.name] = f.length() to f.lastModified() }
        return m
    }

    /** EditStore 目前記錄的影片快取檔名（含裁切設定記住的路徑）。 */
    private fun referencedNames(): Set<String> = EditStore.cachedVideoPaths().map { File(it).name }.toSet()

    /**
     * 清理 cacheDir/video_trim：
     * 1. 刪除上次行程留下的殘留檔（啟動時已存在且未被修改、這次行程沒使用、EditStore 沒記錄）；
     * 2. 刪除超過 [MAX_AGE_MS] 未修改的未保護檔案；
     * 3. 未保護檔案總量超過 [MAX_UNPROTECTED_BYTES] 時，從最舊的開始刪。
     * 受保護（不刪）：EditStore 記錄的快取、這次行程下載／重用過的檔案、啟動後才建立或被修改的檔案。
     */
    internal fun cleanup(
        ctx: Context,
        now: Long = System.currentTimeMillis(),
        maxAgeMs: Long = MAX_AGE_MS,
        maxBytes: Long = MAX_UNPROTECTED_BYTES,
    ) {
        val d = File(ctx.cacheDir, "video_trim")
        synchronized(lock) {
            val files = d.listFiles()?.filter { it.isFile } ?: return
            val startup = startupFiles ?: emptyMap()
            val referenced = referencedNames()
            fun protected(f: File) = f.name in referenced || f.name in inUse
            fun leftoverFromLastRun(f: File) = startup[f.name] == (f.length() to f.lastModified())

            // 1. 上次行程的殘留
            for (f in files) {
                if (!protected(f) && leftoverFromLastRun(f)) f.delete()
            }
            // 2. 過舊的未保護檔案
            var rest = files.filter { it.exists() && !protected(it) }
            for (f in rest) {
                if (now - f.lastModified() > maxAgeMs) f.delete()
            }
            // 3. 容量上限
            rest = rest.filter { it.exists() }.sortedBy { it.lastModified() }
            var total = rest.sumOf { it.length() }
            for (f in rest) {
                if (total <= maxBytes) break
                val len = f.length()
                if (f.delete()) total -= len
            }
        }
    }

    /** 測試用：重設行程狀態。 */
    internal fun resetForTest() {
        synchronized(lock) { startupFiles = null; inUse.clear(); startupThread = null }
    }
}
