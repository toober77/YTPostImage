package com.github.toober77.ytpostimage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.8.0：關鍵幀吸附點、把手吸附與時間顯示。 */
class TrimMathTest {
    private val sec = 1_000_000L

    @Test fun snapPointsAreSortedKeyframesPlusDuration() {
        val pts = TrimMath.snapPoints(listOf(4 * sec, 0, 2 * sec, 2 * sec, 6 * sec), 12 * sec)
        assertEquals(listOf(0L, 2 * sec, 4 * sec, 6 * sec, 12 * sec), pts)
    }

    @Test fun singleKeyframeAtZeroGivesStartAndDuration() {
        assertEquals(listOf(0L, 12 * sec), TrimMath.snapPoints(listOf(0L), 12 * sec))
    }

    @Test fun noKeyframesFallsBackToStartAndDuration() {
        assertEquals(listOf(0L, 12 * sec), TrimMath.snapPoints(emptyList(), 12 * sec))
    }

    @Test fun keyframesOutsideRangeAreDroppedAndDurationNotDuplicated() {
        val pts = TrimMath.snapPoints(listOf(-5, 0, 3 * sec, 12 * sec, 20 * sec), 12 * sec)
        assertEquals(listOf(0L, 3 * sec, 12 * sec), pts)
    }

    @Test fun twoKeyframes() {
        val pts = TrimMath.snapPoints(listOf(0, 5 * sec), 10 * sec)
        assertEquals(listOf(0L, 5 * sec, 10 * sec), pts)
        // 起點不能停在結尾
        assertEquals(1, TrimMath.snapStart(pts, 10 * sec, 2))
        // 終點不能停在 0
        assertEquals(1, TrimMath.snapEnd(pts, 0, 0))
    }

    @Test fun nearestSnapAndTieGoesEarlier() {
        val pts = listOf(0L, 2 * sec, 4 * sec, 6 * sec)
        assertEquals(1, TrimMath.nearestIndex(pts, 2_400_000))
        assertEquals(2, TrimMath.nearestIndex(pts, 3_600_000))
        assertEquals(1, TrimMath.nearestIndex(pts, 3 * sec)) // 正中間 → 較早
        assertEquals(0, TrimMath.nearestIndex(pts, -100))
        assertEquals(3, TrimMath.nearestIndex(pts, 99 * sec))
    }

    @Test fun startHandleNeverReachesOrPassesEndHandle() {
        val pts = listOf(0L, 2 * sec, 4 * sec, 6 * sec, 8 * sec)
        assertEquals(2, TrimMath.snapStart(pts, 4 * sec, 3))
        assertEquals(2, TrimMath.snapStart(pts, 6 * sec, 3)) // 想拖到終點 → 停在前一點
        assertEquals(2, TrimMath.snapStart(pts, 99 * sec, 3))
        assertEquals(0, TrimMath.snapStart(pts, -1, 1))
    }

    @Test fun endHandleNeverReachesOrPassesStartHandle() {
        val pts = listOf(0L, 2 * sec, 4 * sec, 6 * sec, 8 * sec)
        assertEquals(3, TrimMath.snapEnd(pts, 6 * sec, 1))
        assertEquals(2, TrimMath.snapEnd(pts, 0, 1)) // 想拖到起點 → 停在後一點
        assertEquals(2, TrimMath.snapEnd(pts, -5, 1))
        assertEquals(4, TrimMath.snapEnd(pts, 99 * sec, 1)) // 可停在結尾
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
        assertTrue(TrimSpec(2 * sec, 10 * sec, 10 * sec).isTrimmed)
        assertTrue(TrimSpec(0, 8 * sec, 10 * sec).isTrimmed)
        assertEquals(6 * sec, TrimSpec(2 * sec, 8 * sec, 10 * sec).lengthUs)
    }
}
