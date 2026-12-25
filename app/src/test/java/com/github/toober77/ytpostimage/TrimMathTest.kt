package com.github.toober77.ytpostimage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.10.0：連續裁切的範圍限制與時間顯示。 */
class TrimMathTest {
    private val sec = 1_000_000L

    @Test fun minSpanIsHalfSecondOrWholeShortVideo() {
        assertEquals(500_000L, TrimMath.MIN_SPAN_US)
        assertEquals(500_000L, TrimMath.minSpan(65 * sec))
        assertEquals(300_000L, TrimMath.minSpan(300_000L))
        assertEquals(500_000L, TrimMath.minSpan(0L))
    }

    @Test fun startHandleIsContinuousAndStopsBeforeEnd() {
        val d = 65 * sec
        assertEquals(2_700_000L, TrimMath.clampStart(2_700_000L, 40 * sec, d)) // 不吸附
        assertEquals(0L, TrimMath.clampStart(-5, 40 * sec, d))
        assertEquals(40 * sec - 500_000L, TrimMath.clampStart(60 * sec, 40 * sec, d))
        assertEquals(40 * sec - 500_000L, TrimMath.clampStart(40 * sec, 40 * sec, d))
    }

    @Test fun endHandleIsContinuousAndStopsAfterStart() {
        val d = 65 * sec
        assertEquals(8_300_000L, TrimMath.clampEnd(8_300_000L, 2 * sec, d))
        assertEquals(d, TrimMath.clampEnd(99 * sec, 2 * sec, d))
        assertEquals(2 * sec + 500_000L, TrimMath.clampEnd(0, 2 * sec, d))
    }

    @Test fun shortVideoAllowsWholeLength() {
        val d = 300_000L
        assertEquals(0L, TrimMath.clampStart(200_000L, d, d))
        assertEquals(d, TrimMath.clampEnd(0L, 0L, d))
    }

    @Test fun playheadStaysInsideRange() {
        assertEquals(5 * sec, TrimMath.clampPlayhead(5 * sec, 2 * sec, 8 * sec))
        assertEquals(2 * sec, TrimMath.clampPlayhead(0, 2 * sec, 8 * sec))
        assertEquals(8 * sec, TrimMath.clampPlayhead(20 * sec, 2 * sec, 8 * sec))
    }

    @Test fun normalizeSavedRange() {
        assertEquals(2 * sec to 10 * sec, TrimMath.normalizeRange(2 * sec, 10 * sec, 12 * sec))
        assertEquals(0L to 12 * sec, TrimMath.normalizeRange(-1, 99 * sec, 12 * sec))
        val (s, e) = TrimMath.normalizeRange(11_900_000L, 11_950_000L, 12 * sec)
        assertTrue(e - s >= 500_000L)
        assertTrue(e <= 12 * sec)
    }

    @Test fun timeFormatting() {
        assertEquals("0:00.0", TrimMath.formatTime(0))
        assertEquals("0:02.4", TrimMath.formatTime(2_450_000))
        assertEquals("0:11.8", TrimMath.formatTime(11_800_000))
        assertEquals("1:05.0", TrimMath.formatTime(65_000_000))
        assertEquals("9.4 秒", TrimMath.formatSeconds(9_400_000))
        assertEquals("0:02.4 – 0:11.8（9.4 秒）", TrimMath.rangeText(2_400_000, 11_800_000))
    }

    @Test fun trimSpecDetectsActualTrim() {
        assertFalse(TrimSpec(0, 10 * sec, 10 * sec).isTrimmed)
        assertTrue(TrimSpec(0, 10 * sec, 10 * sec).isFull)
        assertTrue(TrimSpec(2 * sec, 10 * sec, 10 * sec).isTrimmed)
        assertFalse(TrimSpec(0, 8 * sec, 10 * sec).isFull)
        assertEquals(6 * sec, TrimSpec(2 * sec, 8 * sec, 10 * sec).lengthUs)
    }
}
