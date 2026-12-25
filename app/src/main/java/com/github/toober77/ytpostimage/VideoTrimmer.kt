package com.github.toober77.ytpostimage

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** 掃描結果：關鍵幀時間（微秒，已排序）與影片長度。 */
data class KeyframeScan(val keyframesUs: List<Long>, val durationUs: Long, val syncFound: Boolean, val rotation: Int = 0)

/**
 * 讀取來源抽象（v1.8.0）：正式版用 [ExtractorSource]（MediaExtractor），單元測試用假物件。
 * 一次只選取一個軌。
 */
interface TrimSource {
    val trackCount: Int
    fun trackMime(i: Int): String
    fun trackFormat(i: Int): MediaFormat
    fun selectTrack(i: Int)
    fun seekTo(timeUs: Long, mode: Int)
    val sampleTime: Long
    val sampleFlags: Int
    val sampleSize: Long
    fun readSampleData(buf: ByteBuffer, offset: Int): Int
    fun advance(): Boolean
    fun release()
}

/** 輸出抽象：正式版用 [MuxerSink]（MediaMuxer），單元測試用假物件。 */
interface TrimSink {
    fun addTrack(format: MediaFormat): Int
    fun setOrientationHint(degrees: Int)
    fun start()
    fun writeSampleData(track: Int, buf: ByteBuffer, info: MediaCodec.BufferInfo)
    fun stop()
    fun release()
}

class ExtractorSource(path: String) : TrimSource {
    private val ex = MediaExtractor().apply { setDataSource(path) }
    override val trackCount: Int get() = ex.trackCount
    override fun trackMime(i: Int) = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
    override fun trackFormat(i: Int): MediaFormat = ex.getTrackFormat(i)
    override fun selectTrack(i: Int) = ex.selectTrack(i)
    override fun seekTo(timeUs: Long, mode: Int) = ex.seekTo(timeUs, mode)
    override val sampleTime: Long get() = ex.sampleTime
    override val sampleFlags: Int get() = ex.sampleFlags
    override val sampleSize: Long get() = ex.sampleSize
    override fun readSampleData(buf: ByteBuffer, offset: Int) = ex.readSampleData(buf, offset)
    override fun advance() = ex.advance()
    override fun release() = ex.release()
}

class MuxerSink(path: String) : TrimSink {
    private val m = MediaMuxer(path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    override fun addTrack(format: MediaFormat) = m.addTrack(format)
    override fun setOrientationHint(degrees: Int) = m.setOrientationHint(degrees)
    override fun start() = m.start()
    override fun writeSampleData(track: Int, buf: ByteBuffer, info: MediaCodec.BufferInfo) = m.writeSampleData(track, buf, info)
    override fun stop() = m.stop()
    override fun release() = m.release()
}

/** 影片關鍵幀掃描與無損裁切（v1.8.0）。 */
object VideoTrimmer {
    const val SEEK_PREVIOUS_SYNC = MediaExtractor.SEEK_TO_PREVIOUS_SYNC

    /** 來源工廠（測試可替換）。 */
    @Volatile var sourceFactory: (String) -> TrimSource = { ExtractorSource(it) }
    @Volatile var sinkFactory: (String) -> TrimSink = { MuxerSink(it) }

    private fun rotationOf(f: MediaFormat): Int = try {
        if (f.containsKey(MediaFormat.KEY_ROTATION)) f.getInteger(MediaFormat.KEY_ROTATION) else 0
    } catch (_: Throwable) { 0 }

    private fun durationOf(f: MediaFormat): Long = try {
        if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else 0L
    } catch (_: Throwable) { 0L }

    /**
     * 掃描影片軌的同步樣本（關鍵幀）時間，不解碼畫面。
     * 找不到同步樣本時 [KeyframeScan.syncFound] 為 false。
     */
    fun scanKeyframes(path: String): KeyframeScan {
        val src = sourceFactory(path)
        try {
            var vt = -1
            for (i in 0 until src.trackCount) if (src.trackMime(i).startsWith("video/")) { vt = i; break }
            if (vt < 0) throw IOException("no video track")
            val fmt = src.trackFormat(vt)
            src.selectTrack(vt)
            val keys = ArrayList<Long>()
            var last = 0L
            while (true) {
                val t = src.sampleTime
                if (t < 0) break
                if (src.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) keys.add(t)
                last = t
                if (!src.advance()) break
            }
            var dur = durationOf(fmt)
            if (dur <= 0L) dur = last
            val sorted = keys.filter { it >= 0 }.distinct().sorted()
            return KeyframeScan(sorted, dur, sorted.isNotEmpty(), rotationOf(fmt))
        } finally {
            src.release()
        }
    }

    /**
     * 無損裁切 [input] 到 [output]。
     * - 影片：seek 到 startUs 之前最近的關鍵幀，從實際第一個樣本 [baseStartUs] 開始複製，直到樣本時間 >= endUs（endUs >= durationUs 時到結尾）。
     * - 音訊：從 baseStartUs 開始，複製到 actualEndUs（endUs >= durationUs 時到結尾）。
     * - 保留同步旗標與旋轉資訊。
     * 取消或錯誤時刪除 [output] 並往外丟出例外。
     */
    fun trim(input: File, output: File, startUs: Long, endUs: Long, durationUs: Long, isCancelled: () -> Boolean = { false }) {
        val src = sourceFactory(input.absolutePath)
        var sink: TrimSink? = null
        var ok = false
        try {
            var vt = -1; var at = -1
            for (i in 0 until src.trackCount) {
                val m = src.trackMime(i)
                if (vt < 0 && m.startsWith("video/")) vt = i
                else if (at < 0 && m.startsWith("audio/")) at = i
            }
            if (vt < 0) throw IOException("no video track")
            val vFmt = src.trackFormat(vt)
            val toEnd = endUs >= durationUs
            sink = sinkFactory(output.absolutePath)
            val rotation = rotationOf(vFmt)
            if (rotation != 0) sink.setOrientationHint(((rotation % 360) + 360) % 360)
            val vOut = sink.addTrack(vFmt)
            val aOut = if (at >= 0) sink.addTrack(src.trackFormat(at)) else -1
            sink.start()

            var bufSize = 1 shl 20
            for (f in listOfNotNull(vFmt, if (at >= 0) src.trackFormat(at) else null)) {
                try { if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) bufSize = maxOf(bufSize, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)) } catch (_: Throwable) {}
            }
            var buf = ByteBuffer.allocate(bufSize)
            val info = MediaCodec.BufferInfo()

            // ---- 影片 ----
            src.selectTrack(vt)
            src.seekTo(startUs.coerceAtLeast(0L), SEEK_PREVIOUS_SYNC)
            var baseStartUs = -1L
            var lastVideoUs = -1L
            while (true) {
                if (isCancelled()) throw SaveCancelledException()
                val t = src.sampleTime
                if (t < 0) break
                if (!toEnd && t >= endUs) break
                if (baseStartUs < 0) baseStartUs = t
                val size = readSample(src, buf).let { (b, n) -> buf = b; n }
                if (size < 0) break
                info.set(0, size, (t - baseStartUs).coerceAtLeast(0L), muxerFlags(src.sampleFlags))
                sink.writeSampleData(vOut, buf, info)
                lastVideoUs = t
                if (!src.advance()) break
            }
            if (baseStartUs < 0) throw IOException("no video samples in range")

            // ---- 音訊 ----
            if (at >= 0) {
                src.selectTrack(at)
                src.seekTo(baseStartUs, SEEK_PREVIOUS_SYNC)
                val actualEndUs = if (toEnd) Long.MAX_VALUE else endUs
                while (true) {
                    if (isCancelled()) throw SaveCancelledException()
                    val t = src.sampleTime
                    if (t < 0) break
                    if (t >= actualEndUs) break
                    if (t >= baseStartUs) {
                        val size = readSample(src, buf).let { (b, n) -> buf = b; n }
                        if (size < 0) break
                        info.set(0, size, (t - baseStartUs).coerceAtLeast(0L), muxerFlags(src.sampleFlags))
                        sink.writeSampleData(aOut, buf, info)
                    }
                    if (!src.advance()) break
                }
            }
            sink.stop()
            ok = true
        } finally {
            try { sink?.release() } catch (_: Throwable) {}
            try { src.release() } catch (_: Throwable) {}
            if (!ok) output.delete()
        }
    }

    /** 讀取目前樣本；緩衝區不夠時加大。回傳（緩衝區, 大小）。 */
    private fun readSample(src: TrimSource, buf: ByteBuffer): Pair<ByteBuffer, Int> {
        var b = buf
        val need = src.sampleSize
        if (need > b.capacity()) b = ByteBuffer.allocate((need + 65536).toInt())
        b.clear()
        val n = src.readSampleData(b, 0)
        return b to n
    }

    /** MediaExtractor 旗標轉成 MediaCodec 旗標（同步樣本 → KEY_FRAME）。 */
    fun muxerFlags(sampleFlags: Int): Int {
        var f = 0
        if (sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) f = f or MediaCodec.BUFFER_FLAG_KEY_FRAME
        return f
    }
}
