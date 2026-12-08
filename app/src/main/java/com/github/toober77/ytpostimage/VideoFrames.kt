package com.github.toober77.ytpostimage

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever

/** 影片縮圖來源：取得影片的第一幀（可在測試中替換成假的）。 */
fun interface FrameProvider {
    fun firstFrame(videoUrl: String, maxSide: Int): Bitmap?
}

/** 用 MediaMetadataRetriever 直接從影片網址取第一幀（約 0.1 秒處，取最近的關鍵影格）。 */
object RetrieverFrameProvider : FrameProvider {
    override fun firstFrame(videoUrl: String, maxSide: Int): Bitmap? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(videoUrl, mapOf("User-Agent" to YouTubeClient.IG_USER_AGENT))
            var bmp = r.getFrameAtTime(100_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return null
            val side = maxOf(bmp.width, bmp.height)
            if (side > maxSide && side > 0) {
                val scale = maxSide.toDouble() / side
                val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
                if (scaled !== bmp) bmp.recycle()
                bmp = scaled
            }
            return bmp
        } catch (_: Throwable) {
            return null
        } finally {
            try { r.release() } catch (_: Throwable) {}
        }
    }
}
