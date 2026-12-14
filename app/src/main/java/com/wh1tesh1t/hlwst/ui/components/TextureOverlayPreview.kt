package com.wh1tesh1t.hlwst.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

internal class TextureOverlayPreview(
    context: Context,
    private val textureBitmap: Bitmap,
    private val overlayBitmap: Bitmap,
    private val textureWidth: Int,
    private val textureHeight: Int,
    var centerX: Float,
    var centerY: Float,
    var overlayScale: Float,
    var rotationDegrees: Float
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val textureBounds = RectF()
    private var previousX = 0f
    private var previousY = 0f
    private var pixelsPerTextureUnit = 1f
    var onTransformChanged: (() -> Unit)? = null

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.rgb(30, 34, 42))
        val inset = 8f * resources.displayMetrics.density
        val fit = min(
            (width - inset * 2f).coerceAtLeast(1f) / textureWidth,
            (height - inset * 2f).coerceAtLeast(1f) / textureHeight
        )
        pixelsPerTextureUnit = fit
        val displayedWidth = textureWidth * fit
        val displayedHeight = textureHeight * fit
        textureBounds.set(
            (width - displayedWidth) * 0.5f,
            (height - displayedHeight) * 0.5f,
            (width + displayedWidth) * 0.5f,
            (height + displayedHeight) * 0.5f
        )
        canvas.drawBitmap(textureBitmap, null, textureBounds, paint)
        canvas.save()
        canvas.clipRect(textureBounds)
        canvas.translate(
            textureBounds.left + centerX * fit,
            textureBounds.top + centerY * fit
        )
        canvas.rotate(rotationDegrees)
        canvas.scale(fit * overlayScale, fit * overlayScale)
        canvas.drawBitmap(
            overlayBitmap,
            -overlayBitmap.width * 0.5f,
            -overlayBitmap.height * 0.5f,
            paint
        )
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!textureBounds.contains(event.x, event.y)) return false
                previousX = event.x
                previousY = event.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (pixelsPerTextureUnit <= 0f) return false
                centerX = (centerX + (event.x - previousX) / pixelsPerTextureUnit)
                    .coerceIn(0f, textureWidth.toFloat())
                centerY = (centerY + (event.y - previousY) / pixelsPerTextureUnit)
                    .coerceIn(0f, textureHeight.toFloat())
                previousX = event.x
                previousY = event.y
                invalidate()
                onTransformChanged?.invoke()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return true
        }
        return true
    }
}
