package com.github.toober77.ytpostimage

import android.content.Context
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** 影片快取（v1.8.0）：編輯器先把影片下載到 cacheDir/video_trim，重新進入編輯器與儲存裁切時重用。 */
object VideoCache {
    fun dir(ctx: Context) = File(ctx.cacheDir, "video_trim").apply { mkdirs() }

    private fun nameFor(id: String): String {
        val md = MessageDigest.getInstance("SHA-1").digest(id.toByteArray())
        return md.joinToString("") { "%02x".format(it) } + ".mp4"
    }

    /** 取得快取檔；沒有就用 [ctl] 下載（進度、中斷、停滯逾時）。下載失敗或中斷會刪掉半成品。 */
    fun getOrDownload(ctx: Context, id: String, url: String, ctl: TransferControl?): File {
        EditStore.cachedVideo(id)?.let { return it }
        val target = File(dir(ctx), nameFor(id))
        if (target.isFile && target.length() > 0) { EditStore.setCachedVideo(id, target); return target }
        val part = File(dir(ctx), nameFor(id) + ".part")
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
}
