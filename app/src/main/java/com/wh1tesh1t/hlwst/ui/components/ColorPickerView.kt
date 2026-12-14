package com.wh1tesh1t.hlwst.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.wh1tesh1t.hlwst.R
import kotlin.math.max
import kotlin.math.min

internal class ColorPickerView(
    context: Context,
    initialColor: Int,
    private val onColorChanged: (Int) -> Unit
) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hsv = FloatArray(3)
    private val huePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var squareLeft = 0f
    private var squareTop = 0f
    private var squareSize = 0f
    private var hueLeft = 0f
    private var hueWidth = 0f
    private var draggingHue = false
    private var draggingSquare = false
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var movedBeyondSlop = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    var color: Int = initialColor
        private set

    init {
        Color.colorToHSV(initialColor, hsv)
        isFocusable = true
        isClickable = true
        contentDescription = context.getString(R.string.color_picker)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredWidth = (280f * density).toInt()
        val desiredHeight = (188f * density).toInt()
        setMeasuredDimension(
            resolveSize(desiredWidth, widthMeasureSpec),
            resolveSize(desiredHeight, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val inset = 2f * density
        val gap = 12f * density
        hueWidth = 22f * density
        squareSize = min(height - inset * 2f, width - hueWidth - gap - inset * 2f).coerceAtLeast(1f)
        squareLeft = inset
        squareTop = (height - squareSize) * 0.5f
        hueLeft = squareLeft + squareSize + gap
        val hueColor = Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f))
        paint.shader = LinearGradient(
            squareLeft,
            squareTop,
            squareLeft + squareSize,
            squareTop,
            Color.WHITE,
            hueColor,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(squareLeft, squareTop, squareLeft + squareSize, squareTop + squareSize, paint)
        paint.shader = LinearGradient(
            squareLeft,
            squareTop,
            squareLeft,
            squareTop + squareSize,
            Color.TRANSPARENT,
            Color.BLACK,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(squareLeft, squareTop, squareLeft + squareSize, squareTop + squareSize, paint)
        paint.shader = null
        val hueShader = LinearGradient(
            hueLeft,
            squareTop,
            hueLeft,
            squareTop + squareSize,
            intArrayOf(
                Color.RED,
                Color.YELLOW,
                Color.GREEN,
                Color.CYAN,
                Color.BLUE,
                Color.MAGENTA,
                Color.RED
            ),
            null,
            Shader.TileMode.CLAMP
        )
        huePaint.shader = hueShader
        canvas.drawRoundRect(
            hueLeft,
            squareTop,
            hueLeft + hueWidth,
            squareTop + squareSize,
            4f * density,
            4f * density,
            huePaint
        )
        huePaint.shader = null
        val markerX = squareLeft + hsv[1] * squareSize
        val markerY = squareTop + (1f - hsv[2]) * squareSize
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * density
        paint.color = Color.BLACK
        canvas.drawCircle(markerX, markerY, 6f * density, paint)
        paint.color = Color.WHITE
        canvas.drawCircle(markerX, markerY, 4f * density, paint)
        paint.style = Paint.Style.FILL
        val hueMarkerY = squareTop + hsv[0] / 360f * squareSize
        paint.color = Color.WHITE
        canvas.drawRoundRect(
            hueLeft - 3f * density,
            hueMarkerY - 3f * density,
            hueLeft + hueWidth + 3f * density,
            hueMarkerY + 3f * density,
            2f * density,
            2f * density,
            paint
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val insideSquare = event.x in squareLeft..(squareLeft + squareSize) &&
                    event.y in squareTop..(squareTop + squareSize)
                val insideHue = event.x in hueLeft..(hueLeft + hueWidth) &&
                    event.y in squareTop..(squareTop + squareSize)
                if (!insideSquare && !insideHue) return false
                draggingHue = insideHue
                draggingSquare = insideSquare
                touchStartX = event.x
                touchStartY = event.y
                movedBeyondSlop = false
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingHue || draggingSquare) {
                    if (!movedBeyondSlop) {
                        val deltaX = event.x - touchStartX
                        val deltaY = event.y - touchStartY
                        if (deltaX * deltaX + deltaY * deltaY <= touchSlop * touchSlop) return true
                        movedBeyondSlop = true
                    }
                    updateFromTouch(event.x, event.y)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!movedBeyondSlop && (draggingHue || draggingSquare)) {
                    updateFromTouch(event.x, event.y)
                }
                resetTouch()
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                resetTouch()
                return true
            }
        }
        return false
    }

    private fun resetTouch() {
        draggingHue = false
        draggingSquare = false
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    fun setColor(value: Int, notify: Boolean = false) {
        if (color == value && !notify) return
        color = value
        Color.colorToHSV(value, hsv)
        invalidate()
        if (notify) onColorChanged(value)
    }

    private fun updateFromTouch(x: Float, y: Float) {
        if (draggingHue) {
            hsv[0] = ((y - squareTop) / max(squareSize, 1f) * 360f).coerceIn(0f, 360f)
        } else {
            hsv[1] = ((x - squareLeft) / max(squareSize, 1f)).coerceIn(0f, 1f)
            hsv[2] = (1f - (y - squareTop) / max(squareSize, 1f)).coerceIn(0f, 1f)
        }
        color = Color.HSVToColor(hsv)
        invalidate()
        onColorChanged(color)
    }
}
