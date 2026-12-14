package com.wh1tesh1t.hlwst.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

internal class CheckerboardView(context: Context) : View(context) {
    private val lightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(72, 78, 88) }
    private val darkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(43, 48, 57) }
    private val cellSize = (12 * resources.displayMetrics.density).coerceAtLeast(1f)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val columns = (width / cellSize).toInt() + 1
        val rows = (height / cellSize).toInt() + 1
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val paint = if ((row + column) % 2 == 0) lightPaint else darkPaint
                val left = column * cellSize
                val top = row * cellSize
                canvas.drawRect(left, top, left + cellSize, top + cellSize, paint)
            }
        }
    }
}
