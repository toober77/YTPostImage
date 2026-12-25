package com.github.toober77.ytpostimage

import java.util.Locale

/** 影片裁切設定（v1.8.0）。時間單位：微秒。[cachePath] 是編輯時下載的快取檔（儲存時可重用）。 */
data class TrimSpec(val startUs: Long, val endUs: Long, val durationUs: Long, val cachePath: String? = null) {
    /** 是否真的有裁掉東西。 */
    val isTrimmed: Boolean get() = startUs > 0L || endUs < durationUs
    val lengthUs: Long get() = (endUs - startUs).coerceAtLeast(0L)
}

/**
 * 關鍵幀吸附與時間顯示（v1.8.0）。純 Kotlin，方便單元測試。
 *
 * 吸附點＝所有關鍵幀時間（排序、去重、限制在 [0, duration]）＋影片結尾 durationUs。
 * 起點把手可停在除了最後一點以外的吸附點；終點把手可停在除了第一點以外的吸附點；永遠保持 startIndex < endIndex。
 */
object TrimMath {
    fun snapPoints(keyframesUs: List<Long>, durationUs: Long): List<Long> {
        val dur = durationUs.coerceAtLeast(0L)
        val pts = sortedSetOf<Long>()
        for (k in keyframesUs) if (k in 0..dur) pts.add(k)
        if (pts.isEmpty()) pts.add(0L)
        if (dur > 0L) pts.add(dur) else if (pts.size == 1) { /* 長度未知：只有一點 */ }
        return pts.toList()
    }

    /** 最接近 [t] 的吸附點索引（距離相同時取較早的）。 */
    fun nearestIndex(points: List<Long>, t: Long): Int {
        if (points.isEmpty()) return 0
        var best = 0
        var bestD = Long.MAX_VALUE
        for (i in points.indices) {
            val d = Math.abs(points[i] - t)
            if (d < bestD) { bestD = d; best = i }
        }
        return best
    }

    /** 起點把手：吸附到最近點，且必須小於 [endIndex]，也不能是最後一點。 */
    fun snapStart(points: List<Long>, t: Long, endIndex: Int): Int {
        val maxIdx = (endIndex - 1).coerceAtMost(points.size - 2).coerceAtLeast(0)
        return nearestIndex(points, t).coerceIn(0, maxIdx)
    }

    /** 終點把手：吸附到最近點，且必須大於 [startIndex]。 */
    fun snapEnd(points: List<Long>, t: Long, startIndex: Int): Int {
        val minIdx = (startIndex + 1).coerceAtMost(points.size - 1).coerceAtLeast(0)
        return nearestIndex(points, t).coerceIn(minIdx, (points.size - 1).coerceAtLeast(0))
    }

    /** 把已儲存的時間對回索引（重新進入編輯器時用）。 */
    fun indexOfTime(points: List<Long>, t: Long): Int = nearestIndex(points, t)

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
