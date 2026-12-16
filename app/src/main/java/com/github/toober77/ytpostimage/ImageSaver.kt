package com.github.toober77.ytpostimage

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** 把圖片存到「圖片/YTPostImage」、IG 影片存到「影片/YTPostImage」。API 29+ 用 MediaStore；API 28 直接寫檔再通知媒體庫。 */
object ImageSaver {
    const val FOLDER = "YTPostImage"

    fun fileName(postId: String, index: Int, ext: String) = "${postId}_$index.$ext"

    fun save(ctx: Context, name: String, img: DownloadedImage) {
        if (Build.VERSION.SDK_INT >= 29) saveMediaStore(ctx, name, img) else saveLegacy(ctx, name, img)
    }

    /**
     * 圖片串流存檔（v1.7.0）：與 [save] 相同位置與規則，但由 [writer] 以串流寫入，方便中斷時清掉半成品。
     * API 29+：IS_PENDING=1 建立，成功才改 0；失敗或中斷刪除該筆。API 28：先寫暫存檔，成功才改名。
     */
    fun saveImageStream(ctx: Context, name: String, mime: String, writer: (OutputStream) -> Unit) {
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = ctx.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw IOException("insert failed")
            try {
                (resolver.openOutputStream(uri) ?: throw IOException("open failed")).use { writer(it) }
                resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            } catch (e: Throwable) {
                try { resolver.delete(uri, null, null) } catch (_: Throwable) {}
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), FOLDER)
            if (!dir.exists() && !dir.mkdirs()) throw IOException("mkdirs failed")
            val f = uniqueFile(dir, name)
            val tmp = File(dir, "." + f.name + ".part")
            try {
                tmp.outputStream().use { writer(it) }
                if (!tmp.renameTo(f)) throw IOException("rename failed")
            } catch (e: Throwable) {
                tmp.delete()
                throw e
            }
            MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), arrayOf(mime), null)
        }
    }

    /** 把已下載的位元組寫到目的地，分段寫入並可中斷（v1.7.0）。 */
    fun writeBytes(out: OutputStream, bytes: ByteArray, ctl: TransferControl?) {
        var off = 0
        while (off < bytes.size) {
            ctl?.check()
            val n = minOf(64 * 1024, bytes.size - off)
            out.write(bytes, off, n)
            off += n
        }
        out.flush()
    }

    private fun saveMediaStore(ctx: Context, name: String, img: DownloadedImage) {
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, img.mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("insert failed")
        try {
            resolver.openOutputStream(uri)!!.use { it.write(img.bytes) }
            val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun saveLegacy(ctx: Context, name: String, img: DownloadedImage) {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), FOLDER)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("mkdirs failed")
        var f = File(dir, name)
        var n = 1
        while (f.exists()) {
            f = File(dir, name.substringBeforeLast('.') + " ($n)." + name.substringAfterLast('.'))
            n++
        }
        f.outputStream().use { it.write(img.bytes) }
        MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), arrayOf(img.mimeType), null)
    }

    // ---------------- 影片（v1.4.0）----------------

    /** 只保留檔頭前 16 位元組，用來確認寫進去的是 MP4。 */
    private class HeadCapture(private val out: OutputStream) : OutputStream() {
        val head = ByteArray(16)
        var headLen = 0
            private set
        private fun capture(b: ByteArray, off: Int, len: Int) {
            if (headLen < head.size) {
                val n = minOf(len, head.size - headLen)
                System.arraycopy(b, off, head, headLen, n)
                headLen += n
            }
        }
        override fun write(b: Int) { if (headLen < head.size) head[headLen++] = b.toByte(); out.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) { capture(b, off, len); out.write(b, off, len) }
        override fun flush() = out.flush()
        override fun close() = out.close()
    }

    /**
     * 以串流方式把影片存到「影片/YTPostImage」（MediaStore.Video，video/mp4）。
     * [writer] 負責把資料寫進給它的 OutputStream（例如 [YouTubeClient.downloadTo]）。
     * API 29+：先以 IS_PENDING=1 建立，成功才改成 0；任何失敗（下載中斷、內容不是 MP4）都刪除這筆，不留半成品。
     * API 28：先寫暫存檔 `.xxx.part`，成功才改名成正式檔名。
     */
    fun saveVideoStream(ctx: Context, name: String, writer: (OutputStream) -> Unit) {
        if (Build.VERSION.SDK_INT >= 29) saveVideoMediaStore(ctx, name, writer) else saveVideoLegacy(ctx, name, writer)
    }

    private fun checkMp4(h: HeadCapture) {
        if (!YouTubeClient.looksLikeMp4(h.head.copyOf(h.headLen))) throw IOException("not an mp4")
    }

    private fun saveVideoMediaStore(ctx: Context, name: String, writer: (OutputStream) -> Unit) {
        val resolver = ctx.contentResolver
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("insert failed")
        try {
            val h = HeadCapture(resolver.openOutputStream(uri) ?: throw IOException("open failed"))
            h.use { writer(it) }
            checkMp4(h)
            val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } catch (e: Throwable) {
            try { resolver.delete(uri, null, null) } catch (_: Throwable) {}
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun saveVideoLegacy(ctx: Context, name: String, writer: (OutputStream) -> Unit) {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), FOLDER)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("mkdirs failed")
        val f = uniqueFile(dir, name)
        val tmp = File(dir, "." + f.name + ".part")
        try {
            val h = HeadCapture(tmp.outputStream())
            h.use { writer(it) }
            checkMp4(h)
            if (!tmp.renameTo(f)) throw IOException("rename failed")
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
        MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), arrayOf("video/mp4"), null)
    }

    private fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        var n = 1
        while (f.exists()) {
            f = File(dir, name.substringBeforeLast('.') + " ($n)." + name.substringAfterLast('.'))
            n++
        }
        return f
    }
}
