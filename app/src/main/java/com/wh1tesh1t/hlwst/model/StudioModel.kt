package com.wh1tesh1t.hlwst.model

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal object StudioTextureFlags {
    const val CHROME = 0x0002
    const val FULLBRIGHT = 0x0004
    const val ADDITIVE = 0x0020
    const val MASKED = 0x0040
}

internal data class StudioTexture(
    val name: String,
    val width: Int,
    val height: Int,
    @Volatile var flags: Int,
    val headerOffset: Int,
    val pixelOffset: Int,
    val paletteOffset: Int,
    val palette: ByteArray,
    val sourceExternal: Boolean,
    @Volatile var rgba: ByteArray
)

private data class PaletteColor(
    val red: Int,
    val green: Int,
    val blue: Int,
    val count: Long
)

private data class EncodedTexture(
    val palette: ByteArray,
    val pixelIndices: ByteArray,
    val rgba: ByteArray
)

internal data class StudioMesh(
    val bodyPartIndex: Int,
    val modelIndex: Int,
    val skinReference: Int,
    val vertices: FloatArray
)

internal data class StudioBodyPart(
    val name: String,
    val base: Int,
    val modelNames: List<String>
)

internal data class StudioHitbox(
    var boneIndex: Int,
    var group: Int,
    val minimum: FloatArray,
    val maximum: FloatArray,
    val headerOffset: Int
)

internal data class StudioAttachment(
    var type: Int,
    var boneIndex: Int,
    val origin: FloatArray,
    val vectors: FloatArray,
    val headerOffset: Int
)

internal data class StudioSurface(
    var textureIndex: Int,
    var vertices: FloatArray
)

internal data class StudioBone(
    val name: String,
    val parent: Int,
    val values: FloatArray,
    val scales: FloatArray,
    val headerOffset: Int
) {
    val originalValues = values.copyOf()
}

internal data class StudioRun(
    val startFrame: Int,
    val totalFrames: Int,
    val values: ShortArray
) {
    fun valueAt(frame: Int): Float {
        if (values.isEmpty()) return 0f
        val index = min(frame - startFrame, values.lastIndex)
        return values[index].toFloat()
    }
}

internal data class StudioAnimationChannel(val runs: List<StudioRun>) {
    fun valueAt(frame: Int): Float {
        val run = runs.firstOrNull { frame < it.startFrame + it.totalFrames } ?: runs.lastOrNull()
            ?: return 0f
        return run.valueAt(frame)
    }

    fun sample(
        frame: Float,
        frameCount: Int,
        looping: Boolean,
        scale: Float = 1f,
        angular: Boolean = false,
        smoothLoop: Boolean = false
    ): Float {
        if (frameCount <= 1) return valueAt(0) * scale
        val frameLength = frameCount.toFloat()
        val position = if (looping) {
            ((frame % frameLength) + frameLength) % frameLength
        } else {
            frame.coerceIn(0f, frameLength - 1f)
        }
        if (smoothLoop && looping) {
            val blendFrames = min(
                min(8f, max(2f, frameLength * 0.12f)),
                frameLength * 0.5f
            )
            val blendStart = frameLength - blendFrames
            if (position >= blendStart) {
                val blend = (position - blendStart) / blendFrames
                val lastPose = sampleAt(blendStart, frameCount, false, scale, angular)
                val firstPose = valueAt(0) * scale
                return interpolate(lastPose, firstPose, blend, angular)
            }
        }
        return sampleAt(position, frameCount, looping, scale, angular)
    }

    private fun sampleAt(
        position: Float,
        frameCount: Int,
        looping: Boolean,
        scale: Float,
        angular: Boolean
    ): Float {
        val firstFrame = floor(position).toInt()
        val secondFrame = if (firstFrame + 1 < frameCount) {
            firstFrame + 1
        } else if (looping) {
            0
        } else {
            firstFrame
        }
        val fraction = position - firstFrame
        val first = valueAt(firstFrame) * scale
        val second = valueAt(secondFrame) * scale
        return interpolate(first, second, fraction, angular)
    }

    private fun interpolate(first: Float, second: Float, fraction: Float, angular: Boolean): Float {
        if (!angular) return first * (1f - fraction) + second * fraction
        var delta = (second - first) % TWO_PI
        if (delta > PI) delta -= TWO_PI
        if (delta < -PI) delta += TWO_PI
        return first + delta * fraction
    }

    private companion object {
        const val PI = 3.1415927f
        const val TWO_PI = 6.2831855f
    }
}

internal data class StudioSequence(
    var name: String,
    var fps: Float,
    val frameCount: Int,
    var flags: Int,
    val headerOffset: Int,
    val groupIndex: Int,
    val animationOffset: Int,
    val blendCount: Int,
    var blendChannels: List<Array<Array<StudioAnimationChannel?>>>,
    val blendTypes: IntArray,
    val blendStarts: FloatArray,
    val blendEnds: FloatArray,
    var blendValues: FloatArray
) {
    val blendAxisCount: Int
        get() = when (blendCount) {
            2 -> 1
            4, 9 -> 2
            else -> 0
        }

    fun updateBlendParameter(axis: Int, value: Float) {
        if (axis !in 0 until blendAxisCount || !value.isFinite()) {
            throw IOException("The animation blend value is invalid.")
        }
        val minimum = min(blendStarts[axis], blendEnds[axis])
        val maximum = max(blendStarts[axis], blendEnds[axis])
        if (value !in minimum..maximum) {
            throw IOException("The animation blend value is invalid.")
        }
        blendValues[axis] = value
    }

    fun sampleChannel(
        boneIndex: Int,
        axis: Int,
        frame: Float,
        frameCount: Int,
        looping: Boolean,
        scale: Float,
        angular: Boolean,
        smoothLoop: Boolean
    ): Float {
        val weights = blendWeights()
        fun sample(blendIndex: Int): Float =
            blendChannels.getOrNull(blendIndex)
                ?.getOrNull(boneIndex)
                ?.getOrNull(axis)
                ?.sample(frame, frameCount, looping, scale, angular, smoothLoop)
                ?: 0f

        if (!angular) {
            return weights.fold(0f) { total, (index, weight) ->
                total + sample(index) * weight
            }
        }
        val reference = sample(0)
        return reference + weights.fold(0f) { total, (index, weight) ->
            total + shortestAngularDelta(reference, sample(index)) * weight
        }
    }

    private fun blendWeights(): List<Pair<Int, Float>> {
        if (blendCount < 2) return listOf(0 to 1f)
        val xPosition = blendPosition(0)
        if (blendCount == 2) {
            val lower = floor(xPosition).toInt()
            val upper = min(lower + 1, 1)
            val fraction = xPosition - lower
            return listOf(lower to (1f - fraction), upper to fraction)
        }
        val gridSize = if (blendCount == 4) 2 else 3
        val yPosition = blendPosition(1)
        val lowerX = floor(xPosition).toInt()
        val lowerY = floor(yPosition).toInt()
        val upperX = min(lowerX + 1, gridSize - 1)
        val upperY = min(lowerY + 1, gridSize - 1)
        val fractionX = xPosition - lowerX
        val fractionY = yPosition - lowerY
        return listOf(
            (lowerY * gridSize + lowerX) to ((1f - fractionX) * (1f - fractionY)),
            (lowerY * gridSize + upperX) to (fractionX * (1f - fractionY)),
            (upperY * gridSize + lowerX) to ((1f - fractionX) * fractionY),
            (upperY * gridSize + upperX) to (fractionX * fractionY)
        )
    }

    private fun blendPosition(axis: Int): Float {
        val start = blendStarts[axis]
        val end = blendEnds[axis]
        val range = end - start
        if (range == 0f) return 0f
        val fraction = ((blendValues[axis] - start) / range).coerceIn(0f, 1f)
        return fraction * if (blendCount == 9) 2f else 1f
    }

    private fun shortestAngularDelta(first: Float, second: Float): Float {
        val fullTurn = 6.2831855f
        val halfTurn = 3.1415927f
        var delta = (second - first) % fullTurn
        if (delta > halfTurn) delta -= fullTurn
        if (delta < -halfTurn) delta += fullTurn
        return delta
    }
}

internal data class StudioSequenceGroup(val name: String, val dataOffset: Int)

internal data class StudioSequenceRuntimeState(
    val blendChannels: List<Array<Array<StudioAnimationChannel?>>>,
    val blendValues: FloatArray
)

internal data class StudioModelRuntimeState(
    val loadedSequenceGroups: Set<Int>,
    val bodyModelSelections: List<Int>,
    val skinFamilySelection: Int,
    val sequenceStates: List<StudioSequenceRuntimeState>,
    val warnings: List<String>
)

internal class StudioModel(
    val name: String,
    var sourceName: String,
    val mainBytes: ByteArray,
    var externalTextureBytes: ByteArray?,
    val bones: List<StudioBone>,
    val sequences: MutableList<StudioSequence>,
    var textures: List<StudioTexture>,
    val skinFamilies: List<IntArray>,
    val bodyParts: List<StudioBodyPart>,
    val hitboxes: List<StudioHitbox>,
    val attachments: List<StudioAttachment>,
    val meshes: List<StudioMesh>,
    val sequenceGroups: List<StudioSequenceGroup>,
    val externalTexturesExpected: Boolean,
    val warnings: MutableList<String>
) {
    val loadedSequenceGroups = mutableSetOf(0)
    private val bodyModelSelections = bodyParts.map { 0 }.toMutableList()
    var center: FloatArray
        private set
    var radius: Float
        private set
    @Volatile
    var mainModified = false
        private set
    @Volatile
    var externalTexturesModified = false
        private set
    val isModified: Boolean
        get() = mainModified || externalTexturesModified
    val canLoadCompanion: Boolean
        get() = (externalTexturesExpected && externalTextureBytes == null) ||
            sequences.any {
                it.animationOffset != 0 &&
                    it.groupIndex > 0 &&
                    it.groupIndex !in loadedSequenceGroups
            }

    init {
        val bounds = calculateBounds(renderFrame(0, 0f))
        center = bounds.first
        radius = bounds.second
    }

    val boneCount: Int
        get() = bones.size
    val skinFamilyCount: Int
        get() = skinFamilies.size
    private var skinFamilySelection = 0
    val meshCount: Int
        get() = selectedMeshes().size
    val polygonCount: Int
        get() = selectedMeshes().sumOf { it.vertices.size / 18 }

    @Synchronized
    fun selectedBodyModelIndex(bodyPartIndex: Int): Int =
        bodyModelSelections.getOrElse(bodyPartIndex) { 0 }

    @Synchronized
    fun updateBodyModel(bodyPartIndex: Int, modelIndex: Int) {
        val bodyPart = bodyParts.getOrNull(bodyPartIndex)
            ?: throw IOException("Body part selection is invalid.")
        if (modelIndex !in bodyPart.modelNames.indices) {
            throw IOException("Body model selection is invalid.")
        }
        if (bodyModelSelections[bodyPartIndex] == modelIndex) return
        bodyModelSelections[bodyPartIndex] = modelIndex
        val bounds = calculateBounds(renderFrame(0, 0f))
        center = bounds.first
        radius = bounds.second
    }

    @Synchronized
    fun selectedSkinFamilyIndex(): Int = skinFamilySelection

    @Synchronized
    fun captureRuntimeState(): StudioModelRuntimeState = StudioModelRuntimeState(
        loadedSequenceGroups = loadedSequenceGroups.toSet(),
        bodyModelSelections = bodyModelSelections.toList(),
        skinFamilySelection = skinFamilySelection,
        sequenceStates = sequences.map {
            StudioSequenceRuntimeState(it.blendChannels, it.blendValues.copyOf())
        },
        warnings = warnings.toList()
    )

    @Synchronized
    fun restoreRuntimeState(state: StudioModelRuntimeState) {
        loadedSequenceGroups.clear()
        loadedSequenceGroups.addAll(state.loadedSequenceGroups)
        bodyModelSelections.indices.forEach { index ->
            bodyModelSelections[index] = state.bodyModelSelections.getOrElse(index) { 0 }
                .coerceIn(0, bodyParts[index].modelNames.lastIndex.coerceAtLeast(0))
        }
        skinFamilySelection = if (skinFamilyCount > 0) {
            state.skinFamilySelection.coerceIn(0, skinFamilyCount - 1)
        } else {
            0
        }
        sequences.indices.forEach { index ->
            state.sequenceStates.getOrNull(index)?.let { sequenceState ->
                sequences[index].blendChannels = sequenceState.blendChannels
                sequences[index].blendValues = sequenceState.blendValues.copyOf()
            }
        }
        warnings.clear()
        warnings.addAll(state.warnings)
        val bounds = calculateBounds(renderFrame(0, 0f))
        center = bounds.first
        radius = bounds.second
    }

    @Synchronized
    fun updateSkinFamily(index: Int) {
        if (index !in skinFamilies.indices) {
            throw IOException("Skin family selection is invalid.")
        }
        skinFamilySelection = index
    }

    @Synchronized
    fun selectedBlendParameter(sequenceIndex: Int, axis: Int): Float =
        sequences.getOrNull(sequenceIndex)?.blendValues?.getOrNull(axis) ?: 0f

    @Synchronized
    fun updateBlendParameter(sequenceIndex: Int, axis: Int, value: Float) {
        val sequence = sequences.getOrNull(sequenceIndex)
            ?: throw IOException("Sequence selection is invalid.")
        sequence.updateBlendParameter(axis, value)
    }

    @Synchronized
    fun frameSurfaces(
        sequenceIndex: Int,
        frame: Float,
        forceLooping: Boolean = false
    ): List<StudioSurface> = renderFrame(sequenceIndex, frame, forceLooping)

    @Synchronized
    fun frameSurfacesInto(
        sequenceIndex: Int,
        frame: Float,
        forceLooping: Boolean,
        destination: MutableList<StudioSurface>
    ) {
        renderFrame(sequenceIndex, frame, forceLooping, destination)
    }

    @Synchronized
    fun textureUvLines(textureIndex: Int): FloatArray {
        if (textureIndex !in textures.indices) return FloatArray(0)
        val skinFamily = skinFamilies.getOrNull(skinFamilySelection) ?: return FloatArray(0)
        val selectedMeshes = meshes.filter { mesh ->
            bodyModelSelections.getOrNull(mesh.bodyPartIndex) == mesh.modelIndex &&
                skinFamily.getOrNull(mesh.skinReference) == textureIndex
        }
        val edgeCoordinateCount = selectedMeshes.sumOf { it.vertices.size / 18 * 12 }
        val coordinates = FloatArray(edgeCoordinateCount)
        var target = 0
        selectedMeshes.forEach { mesh ->
            var source = 0
            while (source < mesh.vertices.size) {
                for (edge in UV_TRIANGLE_EDGES) {
                    val vertexOffset = source + edge * 6
                    coordinates[target++] = mesh.vertices[vertexOffset + 3]
                    coordinates[target++] = mesh.vertices[vertexOffset + 4]
                }
                source += 18
            }
        }
        return coordinates
    }

    @Synchronized
    fun boneLineVertices(
        sequenceIndex: Int,
        frame: Float,
        forceLooping: Boolean = false
    ): FloatArray {
        val transforms = boneTransforms(sequences.getOrNull(sequenceIndex), frame, forceLooping)
        val segmentCount = bones.count { it.parent in bones.indices }
        val vertices = FloatArray(segmentCount * 2 * 8)
        var target = 0
        for (childIndex in bones.indices) {
            val parentIndex = bones[childIndex].parent
            if (parentIndex !in bones.indices) continue
            for (boneIndex in intArrayOf(parentIndex, childIndex)) {
                val transform = transforms[boneIndex]
                vertices[target] = transform[0]
                vertices[target + 1] = transform[1]
                vertices[target + 2] = transform[2]
                vertices[target + 5] = 1f
                target += 8
            }
        }
        return vertices
    }

    @Synchronized
    fun boneJointVertices(
        sequenceIndex: Int,
        frame: Float,
        forceLooping: Boolean = false
    ): FloatArray {
        val transforms = boneTransforms(sequences.getOrNull(sequenceIndex), frame, forceLooping)
        val vertices = FloatArray(bones.size * 8)
        for (boneIndex in bones.indices) {
            val transform = transforms[boneIndex]
            val target = boneIndex * 8
            vertices[target] = transform[0]
            vertices[target + 1] = transform[1]
            vertices[target + 2] = transform[2]
            vertices[target + 5] = 1f
        }
        return vertices
    }

    @Synchronized
    fun hitboxLineVertices(
        sequenceIndex: Int,
        frame: Float,
        forceLooping: Boolean = false
    ): FloatArray {
        val transforms = boneTransforms(sequences.getOrNull(sequenceIndex), frame, forceLooping)
        val vertices = FloatArray(hitboxes.size * HITBOX_EDGES.size * 2 * 8)
        var target = 0
        hitboxes.forEach { hitbox ->
            val corners = Array(8) { corner ->
                floatArrayOf(
                    if (corner and 1 == 0) hitbox.minimum[0] else hitbox.maximum[0],
                    if (corner and 2 == 0) hitbox.minimum[1] else hitbox.maximum[1],
                    if (corner and 4 == 0) hitbox.minimum[2] else hitbox.maximum[2]
                )
            }
            HITBOX_EDGES.forEach { corner ->
                transform(
                    transforms, hitbox.boneIndex,
                    corners[corner][0], corners[corner][1], corners[corner][2],
                    vertices, target
                )
                target += 8
            }
        }
        return vertices
    }

    @Synchronized
    fun attachmentPointVertices(
        sequenceIndex: Int,
        frame: Float,
        forceLooping: Boolean = false
    ): FloatArray {
        val transforms = boneTransforms(sequences.getOrNull(sequenceIndex), frame, forceLooping)
        val vertices = FloatArray(attachments.size * 8)
        attachments.forEachIndexed { index, attachment ->
            val target = index * 8
            transform(
                transforms,
                attachment.boneIndex,
                attachment.origin[0],
                attachment.origin[1],
                attachment.origin[2],
                vertices,
                target
            )
            vertices[target + 5] = 1f
        }
        return vertices
    }

    @Synchronized
    fun attachmentAxisVertices(
        sequenceIndex: Int,
        frame: Float,
        forceLooping: Boolean = false
    ): FloatArray {
        val transforms = boneTransforms(sequences.getOrNull(sequenceIndex), frame, forceLooping)
        val vertices = FloatArray(attachments.size * 3 * 2 * 8)
        var target = 0
        attachments.forEach { attachment ->
            val origin = attachment.origin
            repeat(3) { axis ->
                val vectorOffset = axis * 3
                val vector = floatArrayOf(
                    attachment.vectors[vectorOffset],
                    attachment.vectors[vectorOffset + 1],
                    attachment.vectors[vectorOffset + 2]
                )
                val length = sqrt(
                    vector[0].toDouble() * vector[0] +
                        vector[1].toDouble() * vector[1] +
                        vector[2].toDouble() * vector[2]
                )
                val scale = if (length > 0.00001) {
                    (ATTACHMENT_AXIS_LENGTH.toDouble() / length).toFloat()
                } else {
                    0f
                }
                transform(
                    transforms,
                    attachment.boneIndex,
                    origin[0],
                    origin[1],
                    origin[2],
                    vertices,
                    target
                )
                vertices[target + 5] = 1f
                target += 8
                transform(
                    transforms,
                    attachment.boneIndex,
                    origin[0] + vector[0] * scale,
                    origin[1] + vector[1] * scale,
                    origin[2] + vector[2] * scale,
                    vertices,
                    target
                )
                vertices[target + 5] = 1f
                target += 8
            }
        }
        return vertices
    }

    @Synchronized
    fun updateSequence(index: Int, name: String, fps: Float) {
        val sequence = sequences.getOrNull(index) ?: throw IOException("Sequence selection is invalid.")
        val encodedName = name.toByteArray(Charsets.US_ASCII)
        if (encodedName.isEmpty() || encodedName.size > 31 || name.any { it.code !in 32..126 }) {
            throw IOException("Sequence names must contain 1 to 31 ASCII characters.")
        }
        if (!fps.isFinite() || fps !in 0.1f..240f) {
            throw IOException("Sequence FPS must be between 0.1 and 240.")
        }
        mainBytes.fill(0.toByte(), sequence.headerOffset, sequence.headerOffset + 32)
        encodedName.copyInto(mainBytes, sequence.headerOffset)
        ByteBuffer.wrap(mainBytes).order(ByteOrder.LITTLE_ENDIAN).putFloat(sequence.headerOffset + 32, fps)
        sequence.name = name
        sequence.fps = fps
        mainModified = true
    }

    @Synchronized
    fun updateHitbox(
        index: Int,
        boneIndex: Int,
        group: Int,
        minimum: FloatArray,
        maximum: FloatArray
    ) {
        val hitbox = hitboxes.getOrNull(index) ?: throw IOException("Hitbox selection is invalid.")
        if (boneIndex !in bones.indices || group !in 0..255 ||
            minimum.size != 3 || maximum.size != 3 ||
            minimum.any { !it.isFinite() || abs(it) > 100_000f } ||
            maximum.any { !it.isFinite() || abs(it) > 100_000f } ||
            (0..2).any { minimum[it] > maximum[it] }
        ) {
            throw IOException("Hitbox values are invalid.")
        }
        val buffer = ByteBuffer.wrap(mainBytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(hitbox.headerOffset, boneIndex)
        buffer.putInt(hitbox.headerOffset + 4, group)
        for (axis in 0..2) {
            buffer.putFloat(hitbox.headerOffset + 8 + axis * 4, minimum[axis])
            buffer.putFloat(hitbox.headerOffset + 20 + axis * 4, maximum[axis])
        }
        hitbox.boneIndex = boneIndex
        hitbox.group = group
        minimum.copyInto(hitbox.minimum)
        maximum.copyInto(hitbox.maximum)
        mainModified = true
    }

    @Synchronized
    fun updateAttachment(
        index: Int,
        type: Int,
        boneIndex: Int,
        origin: FloatArray,
        vectors: FloatArray
    ) {
        val attachment = attachments.getOrNull(index)
            ?: throw IOException("Attachment selection is invalid.")
        if (type !in 0..255 || boneIndex !in bones.indices ||
            origin.size != 3 || origin.any { !it.isFinite() || abs(it) > 100_000f } ||
            vectors.size != 9 || vectors.any { !it.isFinite() || abs(it) > 100_000f }
        ) {
            throw IOException("Attachment values are invalid.")
        }
        val buffer = ByteBuffer.wrap(mainBytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(attachment.headerOffset, type)
        buffer.putInt(attachment.headerOffset + 4, boneIndex)
        for (axis in 0..2) {
            buffer.putFloat(attachment.headerOffset + 8 + axis * 4, origin[axis])
        }
        for (component in 0..8) {
            buffer.putFloat(attachment.headerOffset + 20 + component * 4, vectors[component])
        }
        attachment.type = type
        attachment.boneIndex = boneIndex
        origin.copyInto(attachment.origin)
        vectors.copyInto(attachment.vectors)
        mainModified = true
    }

    @Synchronized
    fun updateTexture(index: Int, pixels: IntArray) {
        val texture = textures.getOrNull(index) ?: throw IOException("Texture selection is invalid.")
        val encoded = encodeTexture(texture, pixels)
        encoded.palette.copyInto(texture.palette)
        val output = textureData(texture)
        encoded.palette.copyInto(output, texture.paletteOffset)
        encoded.pixelIndices.copyInto(output, texture.pixelOffset)
        texture.rgba = encoded.rgba
        if (texture.sourceExternal) externalTexturesModified = true else mainModified = true
    }

    @Synchronized
    fun updateTextureFlags(index: Int, flags: Int) {
        val texture = textures.getOrNull(index) ?: throw IOException("Texture selection is invalid.")
        val output = textureData(texture)
        ByteBuffer.wrap(output).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(texture.headerOffset + 64, flags)
        val pixelIndices = ByteArray(texture.width * texture.height) {
            output[texture.pixelOffset + it]
        }
        texture.flags = flags
        texture.rgba = decodePixels(pixelIndices, texture.palette, flags)
        if (texture.sourceExternal) externalTexturesModified = true else mainModified = true
    }

    private fun encodeTexture(texture: StudioTexture, pixels: IntArray): EncodedTexture {
        if (pixels.size != texture.width * texture.height) {
            throw IOException("Imported image dimensions do not match the selected texture.")
        }
        val masked = texture.flags and StudioTextureFlags.MASKED != 0
        val colors = quantizePalette(pixels, if (masked) 255 else 256, masked)
        val palette = texture.palette.copyOf()
        val fallback = colors.firstOrNull() ?: PaletteColor(0, 0, 0, 1)
        for (index in 0 until 256) {
            if (masked && index == 255) continue
            val color = colors.getOrNull(index) ?: fallback
            val offset = index * 3
            palette[offset] = color.red.toByte()
            palette[offset + 1] = color.green.toByte()
            palette[offset + 2] = color.blue.toByte()
        }
        val lookup = createPaletteLookup(palette, masked)
        val pixelIndices = ByteArray(pixels.size)
        pixels.forEachIndexed { index, color ->
            val red = color ushr 16 and 0xff
            val green = color ushr 8 and 0xff
            val blue = color and 0xff
            val lookupIndex = ((red shr 3) shl 10) or ((green shr 3) shl 5) or (blue shr 3)
            val isTransparent = masked && (color ushr 24) < 128
            pixelIndices[index] = (if (isTransparent) 255 else lookup[lookupIndex]).toByte()
        }
        return EncodedTexture(
            palette,
            pixelIndices,
            decodePixels(pixelIndices, palette, texture.flags)
        )
    }

    private fun quantizePalette(
        pixels: IntArray,
        maximumColors: Int,
        masked: Boolean
    ): List<PaletteColor> {
        val bins = 32 * 32 * 32
        val counts = LongArray(bins)
        val redTotals = LongArray(bins)
        val greenTotals = LongArray(bins)
        val blueTotals = LongArray(bins)
        pixels.forEach { color ->
            if (masked && (color ushr 24) < 128) return@forEach
            val red = color ushr 16 and 0xff
            val green = color ushr 8 and 0xff
            val blue = color and 0xff
            val bin = ((red shr 3) shl 10) or ((green shr 3) shl 5) or (blue shr 3)
            counts[bin]++
            redTotals[bin] += red
            greenTotals[bin] += green
            blueTotals[bin] += blue
        }
        val colors = counts.indices.mapNotNull { bin ->
            val count = counts[bin]
            if (count == 0L) {
                null
            } else {
                PaletteColor(
                    (redTotals[bin] / count).toInt(),
                    (greenTotals[bin] / count).toInt(),
                    (blueTotals[bin] / count).toInt(),
                    count
                )
            }
        }
        if (colors.isEmpty()) return listOf(PaletteColor(0, 0, 0, 1))

        val boxes = mutableListOf(colors)
        while (boxes.size < maximumColors) {
            val selectedIndex = boxes.indices
                .filter { boxes[it].size > 1 }
                .maxByOrNull { box ->
                    val points = boxes[box]
                    val redRange = points.maxOf { it.red } - points.minOf { it.red }
                    val greenRange = points.maxOf { it.green } - points.minOf { it.green }
                    val blueRange = points.maxOf { it.blue } - points.minOf { it.blue }
                    maxOf(redRange, greenRange, blueRange).toLong() *
                        points.sumOf { it.count }
                } ?: break
            val selected = boxes.removeAt(selectedIndex)
            val redRange = selected.maxOf { it.red } - selected.minOf { it.red }
            val greenRange = selected.maxOf { it.green } - selected.minOf { it.green }
            val blueRange = selected.maxOf { it.blue } - selected.minOf { it.blue }
            val channel = when (maxOf(redRange, greenRange, blueRange)) {
                redRange -> 0
                greenRange -> 1
                else -> 2
            }
            val sorted = selected.sortedBy {
                when (channel) {
                    0 -> it.red
                    1 -> it.green
                    else -> it.blue
                }
            }
            val halfWeight = (sorted.sumOf { it.count } + 1) / 2
            var splitIndex = 0
            var accumulated = 0L
            while (splitIndex < sorted.lastIndex - 1) {
                accumulated += sorted[splitIndex].count
                if (accumulated >= halfWeight) break
                splitIndex++
            }
            boxes.add(sorted.subList(0, splitIndex + 1))
            boxes.add(sorted.subList(splitIndex + 1, sorted.size))
        }

        return boxes.map { box ->
            val weight = box.sumOf { it.count }
            PaletteColor(
                (box.sumOf { it.red.toLong() * it.count } / weight).toInt(),
                (box.sumOf { it.green.toLong() * it.count } / weight).toInt(),
                (box.sumOf { it.blue.toLong() * it.count } / weight).toInt(),
                weight
            )
        }
    }

    @Synchronized
    fun applyTextureOverlay(
        index: Int,
        overlayPixels: IntArray,
        overlayWidth: Int,
        overlayHeight: Int,
        centerX: Float,
        centerY: Float,
        scale: Float,
        rotationDegrees: Float
    ) {
        updateTexture(
            index,
            composeTextureOverlay(
                index,
                overlayPixels,
                overlayWidth,
                overlayHeight,
                centerX,
                centerY,
                scale,
                rotationDegrees
            )
        )
    }

    @Synchronized
    fun previewTextureOverlay(
        index: Int,
        overlayPixels: IntArray,
        overlayWidth: Int,
        overlayHeight: Int,
        centerX: Float,
        centerY: Float,
        scale: Float,
        rotationDegrees: Float
    ): ByteArray {
        val texture = textures.getOrNull(index) ?: throw IOException("Texture selection is invalid.")
        val colors = composeTextureOverlay(
            index,
            overlayPixels,
            overlayWidth,
            overlayHeight,
            centerX,
            centerY,
            scale,
            rotationDegrees
        )
        return encodeTexture(texture, colors).rgba
    }

    private fun composeTextureOverlay(
        index: Int,
        overlayPixels: IntArray,
        overlayWidth: Int,
        overlayHeight: Int,
        centerX: Float,
        centerY: Float,
        scale: Float,
        rotationDegrees: Float
    ): IntArray {
        val texture = textures.getOrNull(index) ?: throw IOException("Texture selection is invalid.")
        if (overlayWidth <= 0 || overlayHeight <= 0 ||
            overlayPixels.size.toLong() != overlayWidth.toLong() * overlayHeight
        ) {
            throw IOException("The overlay image dimensions are invalid.")
        }
        if (!centerX.isFinite() || !centerY.isFinite() || !scale.isFinite() ||
            scale !in 0.01f..32f || !rotationDegrees.isFinite()
        ) {
            throw IOException("The overlay transform contains an invalid value.")
        }

        val output = IntArray(texture.width * texture.height) { pixel ->
            val source = pixel * 4
            ((texture.rgba[source + 3].toInt() and 0xff) shl 24) or
                ((texture.rgba[source].toInt() and 0xff) shl 16) or
                ((texture.rgba[source + 1].toInt() and 0xff) shl 8) or
                (texture.rgba[source + 2].toInt() and 0xff)
        }
        val radians = Math.toRadians(rotationDegrees.toDouble())
        val cosine = cos(radians)
        val sine = sin(radians)
        val halfWidth = overlayWidth * scale * 0.5
        val halfHeight = overlayHeight * scale * 0.5
        val extentX = abs(cosine) * halfWidth + abs(sine) * halfHeight
        val extentY = abs(sine) * halfWidth + abs(cosine) * halfHeight
        val left = floor(centerX - extentX).toInt().coerceAtLeast(0)
        val top = floor(centerY - extentY).toInt().coerceAtLeast(0)
        val right = ceil(centerX + extentX).toInt().coerceAtMost(texture.width)
        val bottom = ceil(centerY + extentY).toInt().coerceAtMost(texture.height)
        for (y in top until bottom) {
            for (x in left until right) {
                val dx = x + 0.5 - centerX
                val dy = y + 0.5 - centerY
                val sourceX = (cosine * dx + sine * dy) / scale + overlayWidth * 0.5
                val sourceY = (-sine * dx + cosine * dy) / scale + overlayHeight * 0.5
                if (sourceX < 0.0 || sourceY < 0.0 ||
                    sourceX >= overlayWidth || sourceY >= overlayHeight
                ) {
                    continue
                }
                val overlayColor = overlayPixels[
                    sourceY.toInt() * overlayWidth + sourceX.toInt()
                ]
                val alpha = overlayColor ushr 24 and 0xff
                if (alpha == 0) continue
                val target = y * texture.width + x
                output[target] = blend(output[target], overlayColor)
            }
        }
        return output
    }

    @Synchronized
    fun updateBone(
        index: Int,
        position: FloatArray,
        rotationDegrees: FloatArray
    ) {
        val bone = bones.getOrNull(index) ?: throw IOException("Bone selection is invalid.")
        if (position.size != 3 || rotationDegrees.size != 3 ||
            position.any { !it.isFinite() || abs(it) > 100_000f } ||
            rotationDegrees.any { !it.isFinite() || abs(it) > 36_000f }
        ) {
            throw IOException("Bone coordinates or rotations are invalid.")
        }
        val buffer = ByteBuffer.wrap(mainBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (axis in 0..2) {
            bone.values[axis] = position[axis]
            bone.values[axis + 3] = Math.toRadians(rotationDegrees[axis].toDouble()).toFloat()
            buffer.putFloat(bone.headerOffset + 64 + axis * 4, bone.values[axis])
            buffer.putFloat(bone.headerOffset + 64 + (axis + 3) * 4, bone.values[axis + 3])
        }
        val bounds = calculateBounds(renderFrame(0, 0f))
        center = bounds.first
        radius = bounds.second
        mainModified = true
    }

    @Synchronized
    fun markMainSaved() {
        mainModified = false
    }

    @Synchronized
    fun markExternalTexturesSaved() {
        externalTexturesModified = false
    }

    @Synchronized
    fun markRecoveredStateModified(main: Boolean, externalTextures: Boolean) {
        mainModified = main
        externalTexturesModified = externalTextures
    }

    fun sourceBytesForTexture(texture: StudioTexture): ByteArray =
        if (texture.sourceExternal) {
            externalTextureBytes ?: throw IOException("External texture data has not been loaded.")
        } else {
            mainBytes
        }

    private fun textureData(texture: StudioTexture): ByteArray = sourceBytesForTexture(texture)

    private fun blend(destination: Int, source: Int): Int {
        val sourceAlpha = source ushr 24 and 0xff
        val destinationAlpha = destination ushr 24 and 0xff
        val inverseAlpha = 255 - sourceAlpha
        val alpha = sourceAlpha + (destinationAlpha * inverseAlpha + 127) / 255
        if (alpha == 0) return 0
        fun channel(shift: Int): Int {
            val sourceChannel = source ushr shift and 0xff
            val destinationChannel = destination ushr shift and 0xff
            val destinationWeight = (destinationAlpha * inverseAlpha + 127) / 255
            return (sourceChannel * sourceAlpha + destinationChannel * destinationWeight + alpha / 2) / alpha
        }
        return (alpha shl 24) or
            (channel(16) shl 16) or
            (channel(8) shl 8) or
            channel(0)
    }

    private fun createPaletteLookup(palette: ByteArray, masked: Boolean): IntArray {
        val colorCount = (palette.size / 3).let { if (masked && it > 255) it - 1 else it }
        val lookup = IntArray(32 * 32 * 32)
        for (red in 0 until 32) {
            for (green in 0 until 32) {
                for (blue in 0 until 32) {
                    val targetRed = (red shl 3) + 4
                    val targetGreen = (green shl 3) + 4
                    val targetBlue = (blue shl 3) + 4
                    var bestIndex = 0
                    var bestDistance = Int.MAX_VALUE
                    for (color in 0 until colorCount) {
                        val offset = color * 3
                        val dr = targetRed - (palette[offset].toInt() and 0xff)
                        val dg = targetGreen - (palette[offset + 1].toInt() and 0xff)
                        val db = targetBlue - (palette[offset + 2].toInt() and 0xff)
                        val distance = dr * dr + dg * dg + db * db
                        if (distance < bestDistance) {
                            bestDistance = distance
                            bestIndex = color
                        }
                    }
                    lookup[(red shl 10) or (green shl 5) or blue] = bestIndex
                }
            }
        }
        return lookup
    }

    private fun decodePixels(
        pixelIndices: ByteArray,
        palette: ByteArray,
        flags: Int
    ): ByteArray {
        val rgba = ByteArray(pixelIndices.size * 4)
        val masked = flags and StudioTextureFlags.MASKED != 0
        pixelIndices.forEachIndexed { index, value ->
            val paletteIndex = value.toInt() and 0xff
            val source = paletteIndex * 3
            val target = index * 4
            rgba[target] = palette[source]
            rgba[target + 1] = palette[source + 1]
            rgba[target + 2] = palette[source + 2]
            rgba[target + 3] = if (masked && paletteIndex == 255) 0.toByte() else 0xff.toByte()
        }
        return rgba
    }

    private fun renderFrame(
        sequenceIndex: Int,
        frame: Float,
        forceLooping: Boolean = false,
        reusableSurfaces: MutableList<StudioSurface>? = null
    ): List<StudioSurface> {
        val sequence = sequences.getOrNull(sequenceIndex)
        val transforms = boneTransforms(sequence, frame, forceLooping)
        val surfaces = reusableSurfaces ?: mutableListOf()
        var surfaceIndex = 0
        for (mesh in meshes) {
            if (bodyModelSelections.getOrNull(mesh.bodyPartIndex) != mesh.modelIndex) continue
            val outputSize = mesh.vertices.size / 6 * 8
            val surface = surfaces.getOrNull(surfaceIndex)
            val output = surface?.vertices?.takeIf { it.size == outputSize } ?: FloatArray(outputSize)
            val textureIndex = skinFamilies.getOrNull(skinFamilySelection)
                ?.getOrNull(mesh.skinReference) ?: -1
            val texture = textures.getOrNull(textureIndex)
            var sourceIndex = 0
            var targetIndex = 0
            while (sourceIndex < mesh.vertices.size) {
                val triangleStart = targetIndex
                repeat(3) {
                    val boneIndex = mesh.vertices[sourceIndex + 5].toInt()
                    transform(
                        transforms,
                        boneIndex,
                        mesh.vertices[sourceIndex],
                        mesh.vertices[sourceIndex + 1],
                        mesh.vertices[sourceIndex + 2],
                        output,
                        targetIndex
                    )
                    output[targetIndex + 6] = if (texture != null) {
                        mesh.vertices[sourceIndex + 3] / texture.width
                    } else {
                        0f
                    }
                    output[targetIndex + 7] = if (texture != null) {
                        mesh.vertices[sourceIndex + 4] / texture.height
                    } else {
                        0f
                    }
                    targetIndex += 8
                    sourceIndex += 6
                }
                val abx = output[triangleStart + 8] - output[triangleStart]
                val aby = output[triangleStart + 9] - output[triangleStart + 1]
                val abz = output[triangleStart + 10] - output[triangleStart + 2]
                val acx = output[triangleStart + 16] - output[triangleStart]
                val acy = output[triangleStart + 17] - output[triangleStart + 1]
                val acz = output[triangleStart + 18] - output[triangleStart + 2]
                val nx = aby * acz - abz * acy
                val ny = abz * acx - abx * acz
                val nz = abx * acy - aby * acx
                val normalLength = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(0.00001f)
                for (vertex in 0..2) {
                    val normal = triangleStart + vertex * 8 + 3
                    output[normal] = nx / normalLength
                    output[normal + 1] = ny / normalLength
                    output[normal + 2] = nz / normalLength
                }
            }
            if (surface == null) {
                surfaces.add(StudioSurface(textureIndex, output))
            } else {
                surface.textureIndex = textureIndex
                surface.vertices = output
            }
            surfaceIndex++
        }
        while (surfaces.size > surfaceIndex) surfaces.removeAt(surfaces.lastIndex)
        return surfaces
    }

    private fun selectedMeshes(): List<StudioMesh> =
        meshes.filter { mesh ->
            bodyModelSelections.getOrNull(mesh.bodyPartIndex) == mesh.modelIndex
        }

    private fun boneTransforms(
        sequence: StudioSequence?,
        frame: Float,
        forceLooping: Boolean
    ): Array<FloatArray> {
        val transforms = Array(bones.size) { FloatArray(7) }
        val states = ByteArray(bones.size)
        val sequenceLoops = ((sequence?.flags ?: 0) and STUDIO_LOOPING) != 0
        val looping = forceLooping || sequenceLoops
        val smoothForcedLoop = forceLooping && !sequenceLoops
        val frameCount = sequence?.frameCount ?: 1

        fun build(index: Int) {
            if (states[index].toInt() == 2) return
            if (states[index].toInt() == 1) throw IOException("The model contains a cyclic bone hierarchy.")
            states[index] = 1
            val bone = bones[index]
            val parent = bone.parent
            if (parent < -1 || parent >= bones.size || parent == index) {
                throw IOException("The model contains an invalid bone parent.")
            }
            if (parent >= 0) build(parent)

            val values = bone.values.copyOf()
            if (sequence != null) {
                for (axis in 0..5) {
                    values[axis] += sequence.sampleChannel(
                        index,
                        axis,
                        frame,
                        frameCount,
                        looping,
                        bone.scales[axis],
                        angular = axis >= 3,
                        smoothLoop = smoothForcedLoop
                    )
                }
            }
            val halfX = values[3] * 0.5f
            val halfY = values[4] * 0.5f
            val halfZ = values[5] * 0.5f
            val sx = kotlin.math.sin(halfX)
            val cx = kotlin.math.cos(halfX)
            val sy = kotlin.math.sin(halfY)
            val cy = kotlin.math.cos(halfY)
            val sz = kotlin.math.sin(halfZ)
            val cz = kotlin.math.cos(halfZ)
            val local = floatArrayOf(
                sx * cy * cz - cx * sy * sz,
                cx * sy * cz + sx * cy * sz,
                cx * cy * sz - sx * sy * cz,
                cx * cy * cz + sx * sy * sz
            )
            if (parent >= 0) {
                val p = transforms[parent]
                val rotated = rotate(p[3], p[4], p[5], p[6], values[0], values[1], values[2])
                val combined = multiplyQuaternion(
                    p[3], p[4], p[5], p[6],
                    local[0], local[1], local[2], local[3]
                )
                transforms[index][0] = p[0] + rotated[0]
                transforms[index][1] = p[1] + rotated[1]
                transforms[index][2] = p[2] + rotated[2]
                for (component in 0..3) transforms[index][component + 3] = combined[component]
            } else {
                transforms[index][0] = values[0]
                transforms[index][1] = values[1]
                transforms[index][2] = values[2]
                for (component in 0..3) transforms[index][component + 3] = local[component]
            }
            states[index] = 2.toByte()
        }

        for (index in bones.indices) build(index)
        return transforms
    }

    private fun transform(
        transforms: Array<FloatArray>,
        boneIndex: Int,
        x: Float,
        y: Float,
        z: Float,
        output: FloatArray,
        outputOffset: Int
    ) {
        if (transforms.isEmpty()) {
            output[outputOffset] = x
            output[outputOffset + 1] = y
            output[outputOffset + 2] = z
            return
        }
        if (boneIndex !in transforms.indices) throw IOException("A vertex refers to a missing bone.")
        val bone = transforms[boneIndex]
        val tx = 2f * (bone[4] * z - bone[5] * y)
        val ty = 2f * (bone[5] * x - bone[3] * z)
        val tz = 2f * (bone[3] * y - bone[4] * x)
        output[outputOffset] = bone[0] + x + bone[6] * tx + bone[4] * tz - bone[5] * ty
        output[outputOffset + 1] = bone[1] + y + bone[6] * ty + bone[5] * tx - bone[3] * tz
        output[outputOffset + 2] = bone[2] + z + bone[6] * tz + bone[3] * ty - bone[4] * tx
    }

    private fun rotate(qx: Float, qy: Float, qz: Float, qw: Float, x: Float, y: Float, z: Float): FloatArray {
        val tx = 2f * (qy * z - qz * y)
        val ty = 2f * (qz * x - qx * z)
        val tz = 2f * (qx * y - qy * x)
        return floatArrayOf(
            x + qw * tx + qy * tz - qz * ty,
            y + qw * ty + qz * tx - qx * tz,
            z + qw * tz + qx * ty - qy * tx
        )
    }

    private fun multiplyQuaternion(
        ax: Float,
        ay: Float,
        az: Float,
        aw: Float,
        bx: Float,
        by: Float,
        bz: Float,
        bw: Float
    ): FloatArray = floatArrayOf(
        aw * bx + ax * bw + ay * bz - az * by,
        aw * by - ax * bz + ay * bw + az * bx,
        aw * bz + ax * by - ay * bx + az * bw,
        aw * bw - ax * bx - ay * by - az * bz
    )

    private fun calculateBounds(surfaces: List<StudioSurface>): Pair<FloatArray, Float> {
        if (surfaces.isEmpty()) return floatArrayOf(0f, 0f, 0f) to 1f
        val minimum = floatArrayOf(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
        val maximum = floatArrayOf(Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY)
        surfaces.forEach { surface ->
            for (index in surface.vertices.indices step 8) {
                for (axis in 0..2) {
                    minimum[axis] = min(minimum[axis], surface.vertices[index + axis])
                    maximum[axis] = max(maximum[axis], surface.vertices[index + axis])
                }
            }
        }
        val center = FloatArray(3) { (minimum[it] + maximum[it]) * 0.5f }
        val radius = sqrt((0..2).sumOf { axis ->
            val halfExtent = (maximum[axis] - minimum[axis]) * 0.5
            halfExtent * halfExtent
        }).toFloat().coerceAtLeast(0.01f)
        return center to radius
    }

    private companion object {
        const val STUDIO_LOOPING = 1
        const val ATTACHMENT_AXIS_LENGTH = 8f
        val UV_TRIANGLE_EDGES = intArrayOf(0, 1, 1, 2, 2, 0)
        val HITBOX_EDGES = intArrayOf(
            0, 1, 1, 3, 3, 2, 2, 0,
            4, 5, 5, 7, 7, 6, 6, 4,
            0, 4, 1, 5, 2, 6, 3, 7
        )
    }
}
