package com.github.toober77.ytpostimage

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/**
 * v1.10.0：VideoTrimmer 連續精準裁切（Media3 Transformer）的外層流程：
 * 參數傳遞、進度、取消與錯誤時刪除輸出。實際編碼由 trimRunner 取代（Robolectric 沒有編解碼器）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoTrimmerTest {
    private val sec = 1_000_000L
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val input = File.createTempFile("input", ".mp4").apply { writeBytes(ByteArray(64)) }
    private val output = File.createTempFile("output", ".mp4").apply { delete() }
    private val defaultRunner = VideoTrimmer.trimRunner

    data class Call(val startUs: Long, val endUs: Long, val durationUs: Long)

    @After fun restore() {
        VideoTrimmer.trimRunner = defaultRunner
        input.delete(); output.delete()
    }

    @Test fun passesExactRangeAndKeepsOutput() {
        var call: Call? = null
        VideoTrimmer.trimRunner = VideoTrimmer.TrimRunner { _, i, o, s, e, d, _, p ->
            assertEquals(input, i)
            call = Call(s, e, d)
            p(50)
            o.writeBytes(ByteArray(10) { 1 })
        }
        val progress = ArrayList<Int>()
        VideoTrimmer.trim(ctx, input, output, 2_700_000, 8_300_000, 12 * sec) { progress.add(it) }
        assertEquals(Call(2_700_000, 8_300_000, 12 * sec), call)
        assertEquals(listOf(50), progress)
        assertTrue(output.isFile && output.length() == 10L)
    }

    @Test fun cancellationDuringRunDeletesOutputAndThrows() {
        var cancel = false
        VideoTrimmer.trimRunner = VideoTrimmer.TrimRunner { _, _, o, _, _, _, isCancelled, _ ->
            o.writeBytes(ByteArray(10))
            cancel = true
            if (isCancelled()) throw SaveCancelledException()
        }
        try {
            VideoTrimmer.trim(ctx, input, output, 0, 5 * sec, 12 * sec, { cancel })
            fail("should be cancelled")
        } catch (e: SaveCancelledException) {
        }
        assertFalse(output.exists())
    }

    @Test fun cancelledBeforeStartDoesNotRun() {
        var ran = false
        VideoTrimmer.trimRunner = VideoTrimmer.TrimRunner { _, _, _, _, _, _, _, _ -> ran = true }
        try {
            VideoTrimmer.trim(ctx, input, output, 0, 5 * sec, 12 * sec, { true })
            fail("should be cancelled")
        } catch (e: SaveCancelledException) {
        }
        assertFalse(ran)
        assertFalse(output.exists())
    }

    @Test fun errorDeletesOutput() {
        VideoTrimmer.trimRunner = VideoTrimmer.TrimRunner { _, _, o, _, _, _, _, _ ->
            o.writeBytes(ByteArray(3))
            throw IOException("encoder failed")
        }
        try {
            VideoTrimmer.trim(ctx, input, output, 0, 5 * sec, 12 * sec)
            fail("should fail")
        } catch (e: IOException) {
        }
        assertFalse(output.exists())
    }

    @Test fun emptyOutputIsTreatedAsError() {
        VideoTrimmer.trimRunner = VideoTrimmer.TrimRunner { _, _, o, _, _, _, _, _ -> o.writeBytes(ByteArray(0)) }
        try {
            VideoTrimmer.trim(ctx, input, output, 0, 5 * sec, 12 * sec)
            fail("should fail")
        } catch (e: IOException) {
        }
        assertFalse(output.exists())
    }
}
