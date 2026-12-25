package com.github.toober77.ytpostimage

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View

/**
 * 雙把手時間軸（v1.8.0）：軌道上畫出關鍵幀刻度；起點／終點把手只能停在吸附點，且永遠 startIndex < endIndex。
 */
class TrimRangeView(ctx: Context) : View(ctx) {
    var points: List<Long> = listOf(0L, 1L)
        private set
    var startIndex = 0
        private set
    var endIndex = 1
        private set

    /** 拖曳中或放開時，把手位置改變（which：0＝起點、1＝終點）。 */
    var onHandleChanged: ((which: Int, index: Int, finished: Boolean) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3A3A3A.toInt() }
    private val rangePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEF5350.toInt() }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt(); strokeWidth = dp(1f) }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val handleEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEF5350.toInt(); style = Paint.Style.STROKE; strokeWidth = dp(3f) }
    private val gripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEF5350.toInt(); strokeWidth = dp(2f) }

    private var dragging = -1

    fun setPoints(p: List<Long>, start: Int, end: Int) {
        points = if (p.size >= 2) p else listOf(0L, 1L)
        startIndex = start.coerceIn(0, points.size - 2)
        endIndex = end.coerceIn(startIndex + 1, points.size - 1)
        invalidate()
    }

    fun setRange(start: Int, end: Int) {
        startIndex = start.coerceIn(0, points.size - 2)
        endIndex = end.coerceIn(startIndex + 1, points.size - 1)
        invalidate()
    }

    private val handleW get() = dp(14f)
    private fun trackLeft() = paddingLeft + handleW
    private fun trackRight() = width - paddingRight - handleW

    private fun xOf(i: Int): Float {
        val dur = points.last().coerceAtLeast(1L)
        val l = trackLeft(); val r = trackRight()
        return l + (r - l) * (points[i].toFloat() / dur.toFloat())
    }

    private fun timeAt(x: Float): Long {
        val l = trackLeft(); val r = trackRight()
        val f = ((x - l) / (r - l).coerceAtLeast(1f)).coerceIn(0f, 1f)
        return (points.last() * f).toLong()
    }

    override fun onDraw(canvas: Canvas) {
        val cy = height / 2f
        val th = dp(6f)
        val l = trackLeft(); val r = trackRight()
        canvas.drawRoundRect(l, cy - th, r, cy + th, th, th, trackPaint)
        // 關鍵幀刻度（不含結尾）
        for (i in 0 until points.size - 1) {
            val x = xOf(i)
            canvas.drawLine(x, cy - dp(12f), x, cy + dp(12f), tickPaint)
        }
        val xs = xOf(startIndex); val xe = xOf(endIndex)
        canvas.drawRect(xs, cy - th, xe, cy + th, rangePaint)
        drawHandle(canvas, xs, cy, true)
        drawHandle(canvas, xe, cy, false)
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

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val xs = xOf(startIndex); val xe = xOf(endIndex)
                val ds = Math.abs(ev.x - (xs - handleW / 2f))
                val de = Math.abs(ev.x - (xe + handleW / 2f))
                dragging = if (ds < de) 0 else if (de < ds) 1 else {
                    // 重疊時：點在左邊選起點
                    if (ev.x < xs) 0 else 1
                }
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
        if (dragging == 0) {
            val i = TrimMath.snapStart(points, t, endIndex)
            val changed = i != startIndex
            startIndex = i
            if (changed || finished) onHandleChanged?.invoke(0, i, finished)
        } else if (dragging == 1) {
            val i = TrimMath.snapEnd(points, t, startIndex)
            val changed = i != endIndex
            endIndex = i
            if (changed || finished) onHandleChanged?.invoke(1, i, finished)
        }
        invalidate()
    }

    /** 測試用：模擬把某個把手拖到時間 [t]。 */
    fun dragForTest(which: Int, t: Long, finished: Boolean = true) {
        dragging = which
        val dur = points.last().coerceAtLeast(1L)
        val x = trackLeft() + (trackRight() - trackLeft()) * (t.toFloat() / dur)
        moveTo(x, finished)
        dragging = -1
    }
}
