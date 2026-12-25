package com.github.toober77.ytpostimage

import android.content.Context
import java.io.File
import java.io.IOException

/** 儲存進度（v1.7.0）：第幾個／共幾個、檔名、這個檔案已下載位元組／總位元組（未知為 -1）。 */
data class SaveProgress(
    val jobId: Long,
    val n: Int,
    val total: Int,
    val name: String,
    val bytes: Long,
    val totalBytes: Long,
    val editing: Boolean = false,
    /** 影片精準裁切（重新編碼）進度 0..100；不是裁切階段時為 -1（v1.10.0）。 */
    val trimPercent: Int = -1,
) {
    /** 百分比；總大小未知時為 -1。 */
    val percent: Int get() = if (totalBytes > 0) ((bytes * 100) / totalBytes).toInt().coerceIn(0, 100) else -1
}

/**
 * 實際的儲存迴圈（v1.7.0，由前景服務在背景執行緒執行）。
 * 與舊版 Activity 內的迴圈相同的下載／編輯／存檔規則，另外：
 * - 串流下載並回報位元組進度；
 * - 可中斷：已存好的保留，下載中的半成品由 ImageSaver 清掉；
 * - 停滯逾時（[stallMs]）：該檔標為逾時失敗，清掉半成品，繼續下一個；
 * - 整體時間上限 [jobLimitMs]。
 */
object SaveEngine {
    @Volatile var stallMs: Long = 30_000L
    @Volatile var jobLimitMs: Long = 2 * 60 * 60 * 1000L

    fun interface ProgressListener { fun onProgress(p: SaveProgress) }

    fun run(ctx: Context, job: SaveJob, isCancelled: () -> Boolean, listener: ProgressListener): SaveResult {
        val outcomes = ArrayList<FileOutcome>()
        var lowRes = 0
        var cancelled = false
        val deadline = System.currentTimeMillis() + jobLimitMs
        val total = job.items.size
        for ((n, item) in job.items.withIndex()) {
            val img = item.image
            val baseName = if (img.isVideo) ImageSaver.fileName(job.prefix, item.index + 1, "mp4")
            else ImageSaver.fileName(job.prefix, item.index + 1, "jpg")
            if (cancelled || isCancelled()) {
                cancelled = true
                outcomes.add(FileOutcome(item.index, baseName, img.isVideo, false, null, notAttempted = true))
                continue
            }
            listener.onProgress(SaveProgress(job.id, n + 1, total, baseName, 0, -1))
            val ctl = TransferControl(stallMs, deadline, { isCancelled() || cancelled }) { read, tot ->
                listener.onProgress(SaveProgress(job.id, n + 1, total, baseName, read, tot))
            }
            ctl.start()
            var stage = Stage.DOWNLOAD
            var savedName = baseName
            try {
                if (img.isVideo) {
                    val vu = img.videoUrl ?: throw IOException("no video url")
                    val trim = item.trim
                    val phase = intArrayOf(0)
                    try {
                        if (trim != null && trim.isTrimmed) {
                            // 已裁切（v1.8.0；v1.10.0 改為精準重新編碼）：重用編輯器下載的快取，沒有才下載到快取；裁切後寫入相簿
                            val src = VideoCache.getOrDownload(ctx, img.id, vu, ctl)
                            stage = Stage.EDIT
                            listener.onProgress(SaveProgress(job.id, n + 1, total, baseName, 0, -1, editing = true))
                            val tmp = File.createTempFile("trim_", ".mp4", ctx.cacheDir)
                            try {
                                VideoTrimmer.trim(ctx, src, tmp, trim.startUs, trim.endUs, trim.durationUs, { isCancelled() || cancelled }) { pct ->
                                    listener.onProgress(SaveProgress(job.id, n + 1, total, baseName, 0, -1, editing = true, trimPercent = pct))
                                }
                                stage = Stage.STORAGE
                                ImageSaver.saveVideoStream(ctx, baseName) { out ->
                                    tmp.inputStream().use { inp ->
                                        val buf = ByteArray(64 * 1024)
                                        while (true) {
                                            ctl.check()
                                            val r = inp.read(buf)
                                            if (r < 0) break
                                            out.write(buf, 0, r)
                                        }
                                    }
                                }
                            } finally {
                                tmp.delete()
                            }
                        } else {
                            val cached = EditStore.cachedVideo(img.id)
                            ImageSaver.saveVideoStream(ctx, baseName) { out ->
                                phase[0] = 1
                                if (cached != null) {
                                    // 編輯器已下載過：直接用快取，不再下載
                                    cached.inputStream().use { inp ->
                                        val buf = ByteArray(64 * 1024)
                                        while (true) {
                                            ctl.check()
                                            val r = inp.read(buf)
                                            if (r < 0) break
                                            out.write(buf, 0, r)
                                        }
                                    }
                                } else {
                                    YouTubeClient.downloadTo(vu, out, ctl)
                                }
                            }
                        }
                    } catch (e: Throwable) {
                        // 下載途中失敗 → 下載失敗；裁切失敗 → 套用編輯失敗；寫入相簿失敗 → 儲存階段
                        if (stage != Stage.EDIT) stage = if (trim != null && trim.isTrimmed) Stage.DOWNLOAD
                            else if (phase[0] == 1) Stage.DOWNLOAD else Stage.STORAGE
                        throw e
                    }
                    savedName = baseName
                } else {
                    val edit = item.edit
                    if (edit == null) {
                        // 未編輯：下載到記憶體（串流、回報進度），再寫入相簿
                        val data = YouTubeClient.downloadImageControlled(img, ctl)
                        stage = Stage.STORAGE
                        savedName = ImageSaver.fileName(job.prefix, item.index + 1, data.extension)
                        ImageSaver.saveImageStream(ctx, savedName, data.mimeType) { ImageSaver.writeBytes(it, data.bytes, ctl) }
                    } else {
                        // 編輯過：取按下儲存當下快照的編輯狀態；原圖先看快取，沒有才下載
                        var data = EditStore.cachedOriginal(img.id)
                        if (data == null) {
                            data = YouTubeClient.downloadImageControlled(img, ctl)
                            EditStore.cacheOriginal(img.id, data)
                        }
                        stage = Stage.EDIT
                        listener.onProgress(SaveProgress(job.id, n + 1, total, baseName, 0, -1, editing = true))
                        val r = ImageEditor.apply(data, edit)
                        if (r.downscale > 1) lowRes++
                        data = r.image
                        stage = Stage.STORAGE
                        savedName = ImageSaver.fileName(job.prefix, item.index + 1, data.extension)
                        ImageSaver.saveImageStream(ctx, savedName, data.mimeType) { ImageSaver.writeBytes(it, data.bytes, ctl) }
                    }
                }
                outcomes.add(FileOutcome(item.index, savedName, img.isVideo, true, null))
            } catch (e: Throwable) {
                if (isCancel(e) || isCancelled()) {
                    cancelled = true
                    outcomes.add(FileOutcome(item.index, baseName, img.isVideo, false, null, notAttempted = true))
                } else {
                    outcomes.add(FileOutcome(item.index, baseName, img.isVideo, false, SaveErrors.classify(stage, e)))
                }
            } finally {
                ctl.close()
            }
        }
        return SaveResult(job.id, job.prefix, cancelled, outcomes, lowRes)
    }

    private fun isCancel(e: Throwable): Boolean {
        var c: Throwable? = e
        var depth = 0
        while (c != null && depth++ < 10) {
            if (c is SaveCancelledException) return true
            c = c.cause
        }
        return false
    }
}
