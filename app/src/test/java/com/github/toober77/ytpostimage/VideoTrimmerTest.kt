package com.github.toober77.ytpostimage

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer

/**
 * v1.8.0：VideoTrimmer 的裁切邏輯（用假的來源／輸出，因為 Robolectric 沒有原生 MediaExtractor／MediaMuxer）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoTrimmerTest {
    data class S(val t: Long, val sync: Boolean, val size: Int = 10)
    class Track(val mime: String, val samples: List<S>, val rotation: Int? = null, val durationUs: Long? = null)

    class FakeSource(val tracks: List<Track>) : TrimSource {
        var selected = -1
        var pos = 0
        var released = false
        val seeks = ArrayList<Pair<Long, Int>>()
        private val cur get() = tracks[selected].samples
        override val trackCount get() = tracks.size
        override fun trackMime(i: Int) = tracks[i].mime
        override fun trackFormat(i: Int): MediaFormat = MediaFormat().apply {
            setString(MediaFormat.KEY_MIME, tracks[i].mime)
            tracks[i].rotation?.let { setInteger(MediaFormat.KEY_ROTATION, it) }
            tracks[i].durationUs?.let { setLong(MediaFormat.KEY_DURATION, it) }
        }
        override fun selectTrack(i: Int) { selected = i; pos = 0 }
        override fun seekTo(timeUs: Long, mode: Int) {
            seeks.add(timeUs to mode)
            val s = cur
            // SEEK_TO_PREVIOUS_SYNC：往前找 <= timeUs 的同步樣本
            var idx = s.indexOfLast { it.t <= timeUs && it.sync }
            if (idx < 0) idx = 0
            pos = idx
        }
        override val sampleTime: Long get() = if (selected < 0 || pos >= cur.size) -1 else cur[pos].t
        override val sampleFlags: Int get() = if (sampleTime < 0) 0 else if (cur[pos].sync) MediaExtractor.SAMPLE_FLAG_SYNC else 0
        override val sampleSize: Long get() = if (sampleTime < 0) -1 else cur[pos].size.toLong()
        override fun readSampleData(buf: ByteBuffer, offset: Int): Int {
            if (sampleTime < 0) return -1
            val n = cur[pos].size
            buf.position(offset); repeat(n) { buf.put(1) }
            return n
        }
        override fun advance(): Boolean { pos++; return pos < cur.size }
        override fun release() { released = true }
    }

    data class W(val track: Int, val pts: Long, val flags: Int, val size: Int)
    class FakeSink(val file: File) : TrimSink {
        val tracks = ArrayList<String>()
        var orientation: Int? = null
        val writes = ArrayList<W>()
        var started = false
        var stopped = false
        var released = false
        override fun addTrack(format: MediaFormat): Int { tracks.add(format.getString(MediaFormat.KEY_MIME) ?: ""); return tracks.size - 1 }
        override fun setOrientationHint(degrees: Int) { orientation = degrees }
        override fun start() { started = true }
        override fun writeSampleData(track: Int, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
            writes.add(W(track, info.presentationTimeUs, info.flags, info.size))
        }
        override fun stop() { stopped = true }
        override fun release() { released = true }
    }

    private val sec = 1_000_000L
    private lateinit var src: FakeSource
    private lateinit var sink: FakeSink
    private val input = File.createTempFile("input", ".mp4")
    private val output = File.createTempFile("output", ".mp4")

    /** 12 秒、每 2 秒一個關鍵幀、30fps 影片；音訊每 0.5 秒一個樣本。 */
    private fun video(rotation: Int? = null): Track {
        val s = ArrayList<S>()
        for (i in 0 until 12 * 30) s.add(S(i * sec / 30, i % 60 == 0))
        return Track("video/avc", s, rotation, 12 * sec)
    }
    private fun audio(): Track {
        val s = ArrayList<S>()
        var t = 0L
        while (t < 12 * sec) { s.add(S(t, true, 4)); t += sec / 2 }
        return Track("audio/mp4a-latm", s)
    }

    private fun setup(tracks: List<Track>) {
        src = FakeSource(tracks)
        sink = FakeSink(output)
        VideoTrimmer.sourceFactory = { src }
        VideoTrimmer.sinkFactory = { output.writeBytes(ByteArray(5)); sink }
    }

    @After fun restore() {
        VideoTrimmer.sourceFactory = { ExtractorSource(it) }
        VideoTrimmer.sinkFactory = { MuxerSink(it) }
        input.delete(); output.delete()
    }

    @Test fun rebasesPtsAndCopiesVideoAndAudio() {
        setup(listOf(video(), audio()))
        VideoTrimmer.trim(input, output, 4 * sec, 8 * sec, 12 * sec)
        val v = sink.writes.filter { it.track == 0 }
        val a = sink.writes.filter { it.track == 1 }
        assertEquals(listOf("video/avc", "audio/mp4a-latm"), sink.tracks)
        assertEquals(0L, v.first().pts)
        assertEquals(4 * sec, v.size.toLong() * sec / 30) // 4 秒 × 30fps
        assertEquals(120, v.size)
        assertTrue(v.zipWithNext().all { (x, y) -> y.pts > x.pts })
        assertEquals(119 * sec / 30, v.last().pts)
        // 第一個影片樣本是關鍵幀
        assertTrue(v.first().flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
        assertTrue(v[1].flags and MediaCodec.BUFFER_FLAG_KEY_FRAME == 0)
        // 音訊：4.0 到 8.0（不含）每 0.5 秒 → 8 個，從 0 開始
        assertEquals(8, a.size)
        assertEquals(0L, a.first().pts)
        assertEquals(3_500_000L, a.last().pts)
        assertTrue(sink.started && sink.stopped && sink.released && src.released)
        assertTrue(output.exists())
    }

    @Test fun startBetweenKeyframesUsesPreviousSyncAsBase() {
        setup(listOf(video(), audio()))
        // 起點 5 秒不是關鍵幀 → 從 4 秒的關鍵幀開始
        VideoTrimmer.trim(input, output, 5 * sec, 8 * sec, 12 * sec)
        // 要求從來源 seek 到 startUs（之前最近的關鍵幀）；實際起點由來源決定
        assertEquals(5 * sec to MediaExtractor.SEEK_TO_PREVIOUS_SYNC, src.seeks.first())
        val v = sink.writes.filter { it.track == 0 }
        assertEquals(120, v.size)
        assertEquals(0L, v.first().pts)
        val a = sink.writes.filter { it.track == 1 }
        assertEquals(0L, a.first().pts)
        assertEquals(8, a.size)
    }

    @Test fun endAtDurationCopiesToEof() {
        setup(listOf(video(), audio()))
        VideoTrimmer.trim(input, output, 10 * sec, 12 * sec, 12 * sec)
        val v = sink.writes.filter { it.track == 0 }
        assertEquals(60, v.size)
        assertEquals(4, sink.writes.count { it.track == 1 })
    }

    @Test fun endBoundaryExcludesSampleAtEnd() {
        setup(listOf(video()))
        VideoTrimmer.trim(input, output, 0, 2 * sec, 12 * sec)
        val v = sink.writes.filter { it.track == 0 }
        assertEquals(60, v.size)
        assertTrue(v.all { it.pts < 2 * sec })
    }

    @Test fun videoOnlyHasNoAudioTrack() {
        setup(listOf(video()))
        VideoTrimmer.trim(input, output, 2 * sec, 6 * sec, 12 * sec)
        assertEquals(listOf("video/avc"), sink.tracks)
        assertEquals(120, sink.writes.size)
    }

    @Test fun orientationHintPreserved() {
        setup(listOf(video(rotation = 90), audio()))
        VideoTrimmer.trim(input, output, 2 * sec, 6 * sec, 12 * sec)
        assertEquals(90, sink.orientation)
    }

    @Test fun noRotationMeansNoHint() {
        setup(listOf(video()))
        VideoTrimmer.trim(input, output, 2 * sec, 6 * sec, 12 * sec)
        assertEquals(null, sink.orientation)
    }

    @Test fun cancelStopsAndDeletesOutput() {
        setup(listOf(video(), audio()))
        var n = 0
        try {
            VideoTrimmer.trim(input, output, 0, 8 * sec, 12 * sec) { ++n > 20 }
            fail("should be cancelled")
        } catch (e: SaveCancelledException) {
        }
        assertFalse("output removed on cancel", output.exists())
        assertTrue(src.released)
    }

    @Test fun errorDeletesOutput() {
        setup(listOf(audio()))
        try {
            VideoTrimmer.trim(input, output, 0, 8 * sec, 12 * sec)
            fail("no video track")
        } catch (e: java.io.IOException) {
        }
        assertFalse(output.exists())
    }

    @Test fun scanCollectsSyncSamples() {
        setup(listOf(video(rotation = 270), audio()))
        val scan = VideoTrimmer.scanKeyframes(input.absolutePath)
        assertEquals(listOf(0L, 2 * sec, 4 * sec, 6 * sec, 8 * sec, 10 * sec), scan.keyframesUs)
        assertEquals(12 * sec, scan.durationUs)
        assertTrue(scan.syncFound)
        assertEquals(270, scan.rotation)
        assertTrue(src.released)
    }

    @Test fun scanWithoutSyncSamplesReportsNotFound() {
        val t = Track("video/avc", (0 until 30).map { S(it * sec / 30, false) }, null, 1 * sec)
        setup(listOf(t))
        val scan = VideoTrimmer.scanKeyframes(input.absolutePath)
        assertFalse(scan.syncFound)
        assertEquals(listOf(0L, 1 * sec), TrimMath.snapPoints(scan.keyframesUs, scan.durationUs))
    }
}
