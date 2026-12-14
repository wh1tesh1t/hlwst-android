package com.wh1tesh1t.hlwst.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import com.wh1tesh1t.hlwst.model.StudioModel
import com.wh1tesh1t.hlwst.model.StudioSurface
import kotlin.math.min

internal class ModelComparisonOverlayView(context: Context) : View(context) {
    private data class Silhouette(
        val surfaces: List<StudioSurface>,
        val minimumX: Float,
        val maximumX: Float,
        val minimumZ: Float,
        val maximumZ: Float
    )

    private val paints = arrayOf(
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(59, 206, 195) },
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(240, 102, 171) }
    )
    private val path = Path()
    private var silhouettes = emptyList<Silhouette>()
    private var overlayAlpha = 0.5f

    fun setComparison(
        models: List<StudioModel>,
        sequenceIndices: List<Int>,
        phase: Float,
        alpha: Float
    ) {
        overlayAlpha = alpha.coerceIn(0f, 1f)
        silhouettes = models.mapIndexed { index, model ->
            val sequenceIndex = sequenceIndices.getOrElse(index) { 0 }
            val frameCount = model.sequences.getOrNull(sequenceIndex)?.frameCount ?: 1
            val surfaces = model.frameSurfaces(
                sequenceIndex,
                phase.coerceIn(0f, 1f) * (frameCount - 1).coerceAtLeast(0)
            )
            var minimumX = Float.POSITIVE_INFINITY
            var maximumX = Float.NEGATIVE_INFINITY
            var minimumZ = Float.POSITIVE_INFINITY
            var maximumZ = Float.NEGATIVE_INFINITY
            surfaces.forEach { surface ->
                var vertex = 0
                while (vertex + 7 < surface.vertices.size) {
                    val x = surface.vertices[vertex]
                    val z = surface.vertices[vertex + 2]
                    minimumX = minOf(minimumX, x)
                    maximumX = maxOf(maximumX, x)
                    minimumZ = minOf(minimumZ, z)
                    maximumZ = maxOf(maximumZ, z)
                    vertex += 8
                }
            }
            Silhouette(surfaces, minimumX, maximumX, minimumZ, maximumZ)
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val drawingWidth = width * 0.82f
        val drawingHeight = height * 0.82f
        val validSilhouettes = silhouettes.filter {
            it.minimumX.isFinite() && it.minimumZ.isFinite()
        }
        val sharedSpanX = validSilhouettes.maxOfOrNull {
            (it.maximumX - it.minimumX).coerceAtLeast(0.001f)
        } ?: return
        val sharedSpanZ = validSilhouettes.maxOfOrNull {
            (it.maximumZ - it.minimumZ).coerceAtLeast(0.001f)
        } ?: return
        val sharedScale = min(drawingWidth / sharedSpanX, drawingHeight / sharedSpanZ)
        silhouettes.forEachIndexed { index, silhouette ->
            if (!silhouette.minimumX.isFinite() || !silhouette.minimumZ.isFinite()) return@forEachIndexed
            val spanX = (silhouette.maximumX - silhouette.minimumX).coerceAtLeast(0.001f)
            val spanZ = (silhouette.maximumZ - silhouette.minimumZ).coerceAtLeast(0.001f)
            val drawnWidth = spanX * sharedScale
            val drawnHeight = spanZ * sharedScale
            val left = (width - drawnWidth) * 0.5f
            val top = (height - drawnHeight) * 0.5f
            val paint = paints[index]
            paint.alpha = if (index == 0) 190 else (overlayAlpha * 190).toInt()
            silhouette.surfaces.forEach { surface ->
                var vertex = 0
                while (vertex + 23 < surface.vertices.size) {
                    path.reset()
                    for (corner in 0..2) {
                        val offset = vertex + corner * 8
                        val x = left + (surface.vertices[offset] - silhouette.minimumX) * sharedScale
                        val y = top + (silhouette.maximumZ - surface.vertices[offset + 2]) * sharedScale
                        if (corner == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    path.close()
                    canvas.drawPath(path, paint)
                    vertex += 24
                }
            }
        }
    }
}
