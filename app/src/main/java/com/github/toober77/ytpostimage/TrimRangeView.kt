package com.github.toober77.ytpostimage

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View

/**
 * 雙把手時間軸（v1.10.0）：連續時間（不吸附關鍵幀），兩側把手裁切範圍；
 * 兩把手中間顯示白色播放指針，點擊／拖曳中間區域可調整播放進度。
 */
class TrimRangeView(ctx: Context) : View(ctx) {
    var durationUs = 1L
        private set
    var startUs = 0L
        private set
    var endUs = 1L
        private set
    var playheadUs = 0L
        private set

    /** 拖曳中或放開時，把手位置改變（which：0＝起點、1＝終點）。 */
    var onRangeChanged: ((which: Int, timeUs: Long, finished: Boolean) -> Unit)? = null
    /** 點擊／拖曳中間區域，播放指針改變。 */
    var onPlayheadChanged: ((timeUs: Long, finished: Boolean) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3A3A3A.toInt() }
    private val rangePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEF5350.toInt() }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val handleEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEF5350.toInt(); style = Paint.Style.STROKE; strokeWidth = dp(3f) }
    private val gripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEF5350.toInt(); strokeWidth = dp(2f) }
    private val playheadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); strokeWidth = dp(2.5f); strokeCap = Paint.Cap.ROUND }
    private val playheadShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99000000.toInt(); strokeWidth = dp(4.5f); strokeCap = Paint.Cap.ROUND }

    /** 目前拖曳目標：0＝起點把手、1＝終點把手、2＝播放指針、-1＝無。 */
    private var dragging = -1

    fun setDuration(durationUs: Long, startUs: Long = 0L, endUs: Long = durationUs) {
        this.durationUs = durationUs.coerceAtLeast(1L)
        val (s, e) = TrimMath.normalizeRange(startUs, endUs, this.durationUs)
        this.startUs = s
        this.endUs = e
        playheadUs = s
        invalidate()
    }

    fun setRange(startUs: Long, endUs: Long) {
        val (s, e) = TrimMath.normalizeRange(startUs, endUs, durationUs)
        this.startUs = s
        this.endUs = e
        playheadUs = TrimMath.clampPlayhead(playheadUs, s, e)
        invalidate()
    }

    fun setPlayhead(us: Long) {
        val p = TrimMath.clampPlayhead(us, startUs, endUs)
        if (p != playheadUs) { playheadUs = p; invalidate() }
    }

    private val handleW get() = dp(14f)
    private fun trackLeft() = paddingLeft + handleW
    private fun trackRight() = width - paddingRight - handleW

    private fun xOf(us: Long): Float {
        val l = trackLeft(); val r = trackRight()
        return l + (r - l) * (us.toFloat() / durationUs.toFloat())
    }

    private fun timeAt(x: Float): Long {
        val l = trackLeft(); val r = trackRight()
        val f = ((x - l) / (r - l).coerceAtLeast(1f)).coerceIn(0f, 1f)
        return (durationUs * f).toLong()
    }

    override fun onDraw(canvas: Canvas) {
        val cy = height / 2f
        val th = dp(6f)
        val l = trackLeft(); val r = trackRight()
        canvas.drawRoundRect(l, cy - th, r, cy + th, th, th, trackPaint)
        val xs = xOf(startUs); val xe = xOf(endUs)
        canvas.drawRect(xs, cy - th, xe, cy + th, rangePaint)
        drawHandle(canvas, xs, cy, true)
        drawHandle(canvas, xe, cy, false)
        // 播放指針：白色直線＋頂端小圓點
        val px = xOf(TrimMath.clampPlayhead(playheadUs, startUs, endUs))
        val top = cy - dp(28f); val bottom = cy + dp(26f)
        canvas.drawLine(px, top, px, bottom, playheadShadow)
        canvas.drawLine(px, top, px, bottom, playheadPaint)
        canvas.drawCircle(px, top, dp(6.5f), playheadShadow)
        canvas.drawCircle(px, top, dp(5f), handlePaint)
    }

    private fun drawHandle(canvas: Canvas, x: Float, cy: Float, start: Boolean) {
        val w = handleW
        val left = if (start) x - w else x
        val right = if (start) x else x + w
        val top = cy - dp(24f); val bottom = cy + dp(24f)
        canvas.drawRoundRect(left, top, right, bottom, dp(4f), dp(4f), handlePaint)
        canvas.drawRoundRect(left, top, right, bottom, dp(4f), dp(4f), handleEdge)
        val gx = (left + right) / 2f
        canvas.drawLine(gx, cy - dp(10f), gx, cy + dp(10f), gripPaint)
    }

    /** 決定觸控點要操作哪個目標：靠近把手就拉把手，否則調整播放指針。 */
    internal fun targetFor(x: Float): Int {
        val xs = xOf(startUs); val xe = xOf(endUs)
        val leftCenter = xs - handleW / 2f
        val rightCenter = xe + handleW / 2f
        val radius = dp(24f)
        val ds = Math.abs(x - leftCenter)
        val de = Math.abs(x - rightCenter)
        val hitS = ds <= radius
        val hitE = de <= radius
        return when {
            hitS && hitE -> if (ds < de) 0 else if (de < ds) 1 else if (x < (leftCenter + rightCenter) / 2f) 0 else 1
            hitS -> 0
            hitE -> 1
            else -> 2
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = targetFor(ev.x)
                parent?.requestDisallowInterceptTouchEvent(true)
                moveTo(ev.x, false)
                return true
            }
            MotionEvent.ACTION_MOVE -> { if (dragging >= 0) moveTo(ev.x, false); return true }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging >= 0) moveTo(ev.x, true)
                dragging = -1
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    private fun moveTo(x: Float, finished: Boolean) {
        val t = timeAt(x)
        when (dragging) {
            0 -> {
                val s = TrimMath.clampStart(t, endUs, durationUs)
                val changed = s != startUs
                startUs = s
                playheadUs = s
                if (changed || finished) onRangeChanged?.invoke(0, s, finished)
            }
            1 -> {
                val e = TrimMath.clampEnd(t, startUs, durationUs)
                val changed = e != endUs
                endUs = e
                playheadUs = e
                if (changed || finished) onRangeChanged?.invoke(1, e, finished)
            }
            2 -> {
                val p = TrimMath.clampPlayhead(t, startUs, endUs)
                val changed = p != playheadUs
                playheadUs = p
                if (changed || finished) onPlayheadChanged?.invoke(p, finished)
            }
        }
        invalidate()
    }

    private fun xForTest(t: Long) = trackLeft() + (trackRight() - trackLeft()) * (t.toFloat() / durationUs.toFloat())

    /** 測試用：模擬把某個把手拖到時間 [t]。 */
    fun dragForTest(which: Int, t: Long, finished: Boolean = true) {
        dragging = which
        moveTo(xForTest(t), finished)
        dragging = -1
    }

    /** 測試用：模擬在時間 [t] 的位置按下並拖曳（依觸控分區決定操作把手或指針）。 */
    fun touchForTest(downT: Long, moveT: Long = downT) {
        dragging = targetFor(xForTest(downT))
        moveTo(xForTest(downT), false)
        if (moveT != downT) moveTo(xForTest(moveT), false)
        moveTo(xForTest(moveT), true)
        dragging = -1
    }
}
