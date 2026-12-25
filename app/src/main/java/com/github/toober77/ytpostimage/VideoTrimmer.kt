package com.github.toober77.ytpostimage

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import androidx.media3.common.MediaItem
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch

/**
 * 影片長度讀取與連續精準裁切（v1.10.0）。
 * 裁切改用 Jetpack Media3 Transformer 重新編碼，可從任意時間點開始／結束（不再受限於關鍵幀）。
 */
object VideoTrimmer {
    /** 測試可替換的裁切實作（Robolectric 沒有硬體編解碼器）。 */
    fun interface TrimRunner {
        fun run(
            context: Context,
            input: File,
            output: File,
            startUs: Long,
            endUs: Long,
            durationUs: Long,
            isCancelled: () -> Boolean,
            onProgress: (Int) -> Unit,
        )
    }

    @Volatile var trimRunner: TrimRunner = TrimRunner { c, i, o, s, e, d, cancel, progress ->
        transformerTrim(c, i, o, s, e, d, cancel, progress)
    }

    /** 測試可替換的長度讀取。 */
    @Volatile var durationReader: (File) -> Long = { readDurationUs(it) }

    /** 用 MediaMetadataRetriever 讀影片長度（微秒）；讀不到回傳 0。 */
    fun readDurationUs(file: File): Long {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.absolutePath)
            (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1000L
        } catch (_: Throwable) {
            0L
        } finally {
            try { r.release() } catch (_: Throwable) {}
        }
    }

    /**
     * 精準裁切 [input] 的 [startUs, endUs] 到 [output]（重新編碼）。
     * 取消時丟出 [SaveCancelledException]；取消或錯誤時刪除 [output]。
     */
    fun trim(
        context: Context,
        input: File,
        output: File,
        startUs: Long,
        endUs: Long,
        durationUs: Long,
        isCancelled: () -> Boolean = { false },
        onProgress: (Int) -> Unit = {},
    ) {
        var ok = false
        try {
            if (isCancelled()) throw SaveCancelledException()
            trimRunner.run(context, input, output, startUs, endUs, durationUs, isCancelled, onProgress)
            if (isCancelled()) throw SaveCancelledException()
            if (!output.isFile || output.length() <= 0L) throw IOException("trim produced no output")
            ok = true
        } finally {
            if (!ok) output.delete()
        }
    }

    private fun transformerTrim(
        context: Context,
        input: File,
        output: File,
        startUs: Long,
        endUs: Long,
        durationUs: Long,
        isCancelled: () -> Boolean,
        onProgress: (Int) -> Unit,
    ) {
        val startMs = (startUs.coerceAtLeast(0L)) / 1000L
        val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs)
        if (endUs < durationUs || durationUs <= 0L) clip.setEndPositionMs((endUs / 1000L).coerceAtLeast(startMs + 1))
        val mediaItem = MediaItem.Builder()
            .setUri(Uri.fromFile(input))
            .setClippingConfiguration(clip.build())
            .build()
        val edited = EditedMediaItem.Builder(mediaItem).build()

        val ht = HandlerThread("video-trim-transformer").apply { start() }
        val handler = Handler(ht.looper)
        val latch = CountDownLatch(1)
        var error: Throwable? = null
        var cancelledByUs = false
        var transformer: Transformer? = null

        val started = handler.post {
            try {
                val t = Transformer.Builder(context.applicationContext)
                    .setLooper(ht.looper)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            latch.countDown()
                        }
                        override fun onError(composition: Composition, exportResult: ExportResult, exception: ExportException) {
                            error = exception
                            latch.countDown()
                        }
                    })
                    .build()
                transformer = t
                t.start(edited, output.absolutePath)
                val holder = ProgressHolder()
                val poll = object : Runnable {
                    override fun run() {
                        if (latch.count == 0L) return
                        if (isCancelled()) {
                            cancelledByUs = true
                            try { t.cancel() } catch (_: Throwable) {}
                            latch.countDown()
                            return
                        }
                        try {
                            if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                                onProgress(holder.progress.coerceIn(0, 100))
                            }
                        } catch (_: Throwable) {}
                        handler.postDelayed(this, 150)
                    }
                }
                handler.postDelayed(poll, 150)
            } catch (e: Throwable) {
                error = e
                latch.countDown()
            }
        }
        try {
            if (!started) throw IOException("cannot start transformer thread")
            latch.await()
            if (cancelledByUs || isCancelled()) throw SaveCancelledException()
            error?.let { throw IOException("trim failed: ${it.message}", it) }
            onProgress(100)
        } catch (e: InterruptedException) {
            handler.post { try { transformer?.cancel() } catch (_: Throwable) {} }
            Thread.currentThread().interrupt()
            throw SaveCancelledException()
        } finally {
            ht.quitSafely()
        }
    }
}
