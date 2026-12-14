package com.wh1tesh1t.hlwst.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.View
import com.wh1tesh1t.hlwst.R

internal class AttachmentLabelsOverlay(
    context: Context,
    private val markerCoordinates: () -> FloatArray
) : View(context) {
    private val handler = Handler(Looper.getMainLooper())
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 15, 20, 28)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12f * resources.displayMetrics.density
        textAlign = Paint.Align.CENTER
    }
    private val labelBounds = RectF()
    private val labelHeight = 20f * resources.displayMetrics.density
    private val labelPadding = 6f * resources.displayMetrics.density
    private val update = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow || visibility != VISIBLE) return
            invalidate()
            handler.postDelayed(this, 33)
        }
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        contentDescription = context.getString(R.string.attachment_labels)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        scheduleUpdates()
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(update)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this) scheduleUpdates()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val coordinates = markerCoordinates()
        for (markerIndex in 0 until coordinates.size / 2) {
            val x = coordinates[markerIndex * 2]
            val y = coordinates[markerIndex * 2 + 1]
            if (!x.isFinite() || !y.isFinite() || x !in 0f..width.toFloat() ||
                y !in 0f..height.toFloat()
            ) {
                continue
            }
            val label = (markerIndex + 1).toString()
            val halfWidth = textPaint.measureText(label) * 0.5f + labelPadding
            val left = (x + labelPadding).coerceIn(0f, (width - halfWidth * 2).coerceAtLeast(0f))
            val top = (y - labelHeight * 0.5f).coerceIn(0f, (height - labelHeight).coerceAtLeast(0f))
            labelBounds.set(left, top, left + halfWidth * 2, top + labelHeight)
            canvas.drawRoundRect(labelBounds, labelHeight * 0.5f, labelHeight * 0.5f, backgroundPaint)
            canvas.drawText(label, labelBounds.centerX(), labelBounds.centerY() - (textPaint.ascent() + textPaint.descent()) * 0.5f, textPaint)
        }
    }

    private fun scheduleUpdates() {
        handler.removeCallbacks(update)
        if (isAttachedToWindow && visibility == VISIBLE) handler.post(update)
    }
}
