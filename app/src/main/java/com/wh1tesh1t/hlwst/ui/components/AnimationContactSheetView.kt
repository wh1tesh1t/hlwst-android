package com.wh1tesh1t.hlwst.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import com.wh1tesh1t.hlwst.model.StudioModel
import com.wh1tesh1t.hlwst.model.StudioSurface
import kotlin.math.max
import kotlin.math.min

internal class AnimationContactSheetView(
    context: Context,
    private val model: StudioModel,
    private val sequenceIndex: Int
) : View(context) {
    private val frameCount = model.sequences.getOrNull(sequenceIndex)?.frameCount?.coerceAtLeast(1) ?: 1
    private val sampleFrames = (0 until min(frameCount, 8)).map { sample ->
        val frame = if (frameCount <= 8) sample else
            (sample * (frameCount - 1).toFloat() / 7f).toInt()
        frame
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(104, 189, 190)
        style = Paint.Style.FILL
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12f * resources.displayMetrics.scaledDensity
    }
    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(35, 44, 57)
    }
    private val path = Path()

    init {
        setBackgroundColor(Color.rgb(25, 31, 41))
        contentDescription = context.getString(com.wh1tesh1t.hlwst.R.string.animation_contact_sheet)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (sampleFrames.isEmpty() || width <= 0 || height <= 0) return
        val columns = min(4, sampleFrames.size)
        val rows = (sampleFrames.size + columns - 1) / columns
        val cellWidth = width.toFloat() / columns
        val cellHeight = height.toFloat() / rows
        sampleFrames.forEachIndexed { index, frame ->
            val left = index % columns * cellWidth
            val top = index / columns * cellHeight
            canvas.drawRect(left + 3f, top + 3f, left + cellWidth - 3f, top + cellHeight - 3f, cellPaint)
            drawFrame(
                canvas,
                model.frameSurfaces(sequenceIndex, frame.toFloat()),
                left,
                top,
                cellWidth,
                cellHeight
            )
            canvas.drawText(
                frame.toString(),
                left + 8f,
                top + cellHeight - 8f,
                labelPaint
            )
        }
    }

    private fun drawFrame(
        canvas: Canvas,
        surfaces: List<StudioSurface>,
        left: Float,
        top: Float,
        cellWidth: Float,
        cellHeight: Float
    ) {
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        surfaces.forEach { surface ->
            var index = 0
            while (index + 7 < surface.vertices.size) {
                minX = min(minX, surface.vertices[index])
                maxX = max(maxX, surface.vertices[index])
                minZ = min(minZ, surface.vertices[index + 2])
                maxZ = max(maxZ, surface.vertices[index + 2])
                index += 8
            }
        }
        if (!minX.isFinite() || !minZ.isFinite()) return
        val spanX = (maxX - minX).coerceAtLeast(0.001f)
        val spanZ = (maxZ - minZ).coerceAtLeast(0.001f)
        val scale = min(
            (cellWidth - 20f) / spanX,
            (cellHeight - 32f) / spanZ
        )
        val drawnWidth = spanX * scale
        val drawnHeight = spanZ * scale
        val offsetX = left + (cellWidth - drawnWidth) * 0.5f
        val offsetY = top + (cellHeight - drawnHeight) * 0.5f
        surfaces.forEach { surface ->
            var index = 0
            while (index + 23 < surface.vertices.size) {
                path.reset()
                for (vertex in 0..2) {
                    val vertexOffset = index + vertex * 8
                    val x = offsetX + (surface.vertices[vertexOffset] - minX) * scale
                    val y = offsetY + (maxZ - surface.vertices[vertexOffset + 2]) * scale
                    if (vertex == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                canvas.drawPath(path, fillPaint)
                index += 24
            }
        }
    }
}
