package com.wh1tesh1t.hlwst.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

internal class TextureUvOverlay(context: Context) : View(context) {
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 60, 230, 206)
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
    }
    private val fittedTextureBounds = RectF()
    private var textureWidth = 0
    private var textureHeight = 0
    private var uvCoordinates = FloatArray(0)
    private val inset = 8f * resources.displayMetrics.density

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setUvLayout(width: Int, height: Int, coordinates: FloatArray) {
        textureWidth = width
        textureHeight = height
        uvCoordinates = coordinates
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (textureWidth <= 0 || textureHeight <= 0 || uvCoordinates.isEmpty()) return
        val availableWidth = (width - inset * 2).coerceAtLeast(0f)
        val availableHeight = (height - inset * 2).coerceAtLeast(0f)
        val scale = minOf(
            availableWidth / textureWidth,
            availableHeight / textureHeight
        )
        val fittedWidth = textureWidth * scale
        val fittedHeight = textureHeight * scale
        fittedTextureBounds.set(
            (width - fittedWidth) * 0.5f,
            (height - fittedHeight) * 0.5f,
            (width + fittedWidth) * 0.5f,
            (height + fittedHeight) * 0.5f
        )
        val saveCount = canvas.save()
        canvas.clipRect(fittedTextureBounds)
        var index = 0
        while (index + 3 < uvCoordinates.size) {
            val startX = fittedTextureBounds.left + uvCoordinates[index] * scale
            val startY = fittedTextureBounds.top + uvCoordinates[index + 1] * scale
            val endX = fittedTextureBounds.left + uvCoordinates[index + 2] * scale
            val endY = fittedTextureBounds.top + uvCoordinates[index + 3] * scale
            canvas.drawLine(startX, startY, endX, endY, linePaint)
            index += 4
        }
        canvas.restoreToCount(saveCount)
    }
}
