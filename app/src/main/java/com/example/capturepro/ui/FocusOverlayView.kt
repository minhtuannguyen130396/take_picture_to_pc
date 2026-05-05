package com.example.capturepro.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

class FocusOverlayView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    data class Dot(val x: Float, val y: Float, val index: Int, val confirmed: Boolean)

    private val confirmedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val confirmedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4400E676")
        style = Paint.Style.FILL
    }
    private val pendingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.YELLOW
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 36f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.YELLOW
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }

    private val dots = mutableListOf<Dot>()
    private val RADIUS = 60f
    private val CORNER = 30f

    fun addPendingDot(screenX: Float, screenY: Float, index: Int) {
        // Xóa dot pending cũ nếu có
        dots.removeAll { !it.confirmed }
        dots.add(Dot(screenX, screenY, index, confirmed = false))
        invalidate()
    }

    fun confirmLastDot() {
        val idx = dots.indexOfLast { !it.confirmed }
        if (idx >= 0) {
            dots[idx] = dots[idx].copy(confirmed = true)
        }
        invalidate()
    }

    fun clear() {
        dots.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        for (dot in dots) {
            val px = dot.x * width
            val py = dot.y * height
            if (dot.confirmed) {
                canvas.drawCircle(px, py, RADIUS, confirmedFillPaint)
                canvas.drawCircle(px, py, RADIUS, confirmedPaint)
                canvas.drawText(dot.index.toString(), px, py + numberPaint.textSize / 3f, numberPaint)
            } else {
                // Hình vuông góc nhọn (focus bracket)
                val h = CORNER
                canvas.drawLines(floatArrayOf(
                    px - RADIUS, py - RADIUS + h,  px - RADIUS, py - RADIUS,
                    px - RADIUS, py - RADIUS,       px - RADIUS + h, py - RADIUS,
                    px + RADIUS - h, py - RADIUS,  px + RADIUS, py - RADIUS,
                    px + RADIUS, py - RADIUS,       px + RADIUS, py - RADIUS + h,
                    px + RADIUS, py + RADIUS - h,  px + RADIUS, py + RADIUS,
                    px + RADIUS, py + RADIUS,       px + RADIUS - h, py + RADIUS,
                    px - RADIUS + h, py + RADIUS,  px - RADIUS, py + RADIUS,
                    px - RADIUS, py + RADIUS,       px - RADIUS, py + RADIUS - h,
                ), cornerPaint)
            }
        }
    }
}
