package com.github.toober77.ytpostimage

import java.util.Locale

/** 影片裁切設定（v1.8.0）。時間單位：微秒。[cachePath] 是編輯時下載的快取檔（儲存時可重用）。 */
data class TrimSpec(val startUs: Long, val endUs: Long, val durationUs: Long, val cachePath: String? = null) {
    /** 是否真的有裁掉東西。 */
    val isTrimmed: Boolean get() = startUs > 0L || endUs < durationUs
    /** 是否保留整支影片。 */
    val isFull: Boolean get() = !isTrimmed
    val lengthUs: Long get() = (endUs - startUs).coerceAtLeast(0L)
}

/**
 * 連續裁切的範圍計算與時間顯示（v1.10.0 起不再吸附關鍵幀）。純 Kotlin，方便單元測試。
 * 時間單位：微秒。兩把手之間至少 [MIN_SPAN_US]（影片更短時為整支長度）。
 */
object TrimMath {
    const val MIN_SPAN_US = 500_000L

    fun minSpan(durationUs: Long): Long {
        val d = durationUs.coerceAtLeast(0L)
        return if (d in 1 until MIN_SPAN_US) d else MIN_SPAN_US
    }

    /** 起點把手：限制在 [0, endUs - minSpan]。 */
    fun clampStart(t: Long, endUs: Long, durationUs: Long): Long {
        val hi = (endUs - minSpan(durationUs)).coerceAtLeast(0L)
        return t.coerceIn(0L, hi)
    }

    /** 終點把手：限制在 [startUs + minSpan, durationUs]。 */
    fun clampEnd(t: Long, startUs: Long, durationUs: Long): Long {
        val d = durationUs.coerceAtLeast(0L)
        val lo = (startUs + minSpan(d)).coerceAtMost(d)
        return t.coerceIn(lo, d.coerceAtLeast(lo))
    }

    /** 播放指針：限制在 [startUs, endUs]。 */
    fun clampPlayhead(t: Long, startUs: Long, endUs: Long): Long = t.coerceIn(startUs, endUs.coerceAtLeast(startUs))

    /** 把已儲存的裁切範圍整理成合法範圍（重新進入編輯器時用）。回傳 (startUs, endUs)。 */
    fun normalizeRange(startUs: Long, endUs: Long, durationUs: Long): Pair<Long, Long> {
        val d = durationUs.coerceAtLeast(0L)
        var e = endUs.coerceIn(0L, d)
        var s = startUs.coerceIn(0L, d)
        if (e - s < minSpan(d)) {
            e = (s + minSpan(d)).coerceAtMost(d)
            s = (e - minSpan(d)).coerceAtLeast(0L)
        }
        return s to e
    }

    /** 例如 0:02.4、1:05.0。十分之一秒無條件捨去。 */
    fun formatTime(us: Long): String {
        val tenths = (us.coerceAtLeast(0L) / 100_000L)
        val totalSec = tenths / 10
        val m = totalSec / 60
        val s = totalSec % 60
        return String.format(Locale.US, "%d:%02d.%d", m, s, tenths % 10)
    }

    /** 例如 9.4 秒。 */
    fun formatSeconds(us: Long): String = String.format(Locale.US, "%.1f 秒", us.coerceAtLeast(0L) / 1_000_000.0)

    /** 時間列文字，例如「0:02.4 – 0:11.8（9.4 秒）」。 */
    fun rangeText(startUs: Long, endUs: Long): String =
        "${formatTime(startUs)} – ${formatTime(endUs)}（${formatSeconds(endUs - startUs)}）"
}
