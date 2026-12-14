package com.wh1tesh1t.hlwst.model

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object StudioModelReader {
    private data class ParsedBodyParts(
        val bodyParts: List<StudioBodyPart>,
        val meshes: List<StudioMesh>
    )

    private const val HEADER_SIZE = 244
    private const val LEGACY_HEADER_SIZE = 236
    private const val SEQUENCE_HEADER_SIZE = 76
    private const val SEQUENCE_GROUP_SIZE = 104
    private const val MAX_FILE_SIZE = 128 * 1024 * 1024
    private const val MAX_ARRAY_ITEMS = 100_000
    private const val MAX_BONES = 128
    private const val MAX_SEQUENCES = 2048
    private const val MAX_TEXTURES = 100
    private const val MAX_HITBOXES = 2048
    private const val MAX_ATTACHMENTS = 1024
    private const val MAX_BODY_PARTS = 32
    private const val MAX_MODELS_PER_BODY_PART = 32
    private const val MAX_MESHES = 256
    private const val MAX_SEQUENCE_FRAMES = 100_000
    private const val MAX_RENDERED_VERTICES = 200_000
    private const val MAX_SKIN_TABLE_ENTRIES = 1_000_000
    private const val STUDIO_VERSION = 10
    private const val LEGACY_STUDIO_VERSION = 9
    private const val STUDIO_NF_MASKED = 0x0040

    fun read(input: InputStream, sourceName: String): StudioModel =
        read(readBounded(input), sourceName)

    fun read(bytes: ByteArray, sourceName: String): StudioModel {
        if (bytes.size > MAX_FILE_SIZE) throw IOException("The model file is too large.")
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (data.limit() >= 4 && ascii(data, 0, 4) == "IDSQ") {
            throw IOException("This is an animation sequence companion file, not a main model.")
        }
        if (data.limit() < 8) throw IOException("The selected file is too small.")
        if (ascii(data, 0, 4) != "IDST") {
            throw IOException("The selected file has an invalid model signature.")
        }
        val version = data.getInt(4)
        val headerSize = when (version) {
            LEGACY_STUDIO_VERSION -> LEGACY_HEADER_SIZE
            STUDIO_VERSION -> HEADER_SIZE
            else -> throw IOException("Only GoldSrc Studio model versions 9 and 10 are supported.")
        }
        validateHeader(data, "IDST", headerSize, version)
        val declaredLength = checkedLength(data, headerSize)
        data.limit(declaredLength)
        if (ascii(data, 8, 64).isBlank()) {
            throw IOException("This is a texture companion file, not a main model.")
        }

        val boneCount = checkedCount(data.getInt(140), "bone", MAX_BONES)
        val boneOffset = data.getInt(144)
        val sequenceCount = checkedCount(data.getInt(164), "sequence", MAX_SEQUENCES)
        val sequenceOffset = data.getInt(168)
        val hitboxCount = checkedCount(data.getInt(156), "hitbox", MAX_HITBOXES)
        val hitboxOffset = data.getInt(160)
        val sequenceGroupCount = checkedCount(data.getInt(172), "sequence group", 16)
        val sequenceGroupOffset = data.getInt(176)
        val textureCount = checkedCount(data.getInt(180), "texture", MAX_TEXTURES)
        val textureOffset = data.getInt(184)
        val skinReferenceCount = checkedCount(data.getInt(192), "skin reference")
        val skinFamilyCount = checkedCount(data.getInt(196), "skin family")
        val skinOffset = data.getInt(200)
        val bodyPartCount = checkedCount(data.getInt(204), "body part", MAX_BODY_PARTS)
        val bodyPartOffset = data.getInt(208)
        val attachmentCount = checkedCount(data.getInt(212), "attachment", MAX_ATTACHMENTS)
        val attachmentOffset = data.getInt(216)

        val boneRecordSize = if (version == LEGACY_STUDIO_VERSION) 88 else 112
        val sequenceRecordSize = if (version == LEGACY_STUDIO_VERSION) 124 else 176
        requireTableRange(data.limit(), boneOffset, boneCount, boneRecordSize, "bone table", headerSize)
        requireTableRange(data.limit(), sequenceOffset, sequenceCount, sequenceRecordSize, "sequence table", headerSize)
        requireTableRange(data.limit(), hitboxOffset, hitboxCount, 32, "hitbox table", headerSize)
        requireTableRange(
            data.limit(),
            sequenceGroupOffset,
            sequenceGroupCount,
            SEQUENCE_GROUP_SIZE,
            "sequence groups",
            headerSize
        )
        if (textureOffset != 0) {
            requireTableRange(data.limit(), textureOffset, textureCount, 80, "texture table", headerSize)
        }
        requireTableRange(
            data.limit(),
            skinOffset,
            skinReferenceCount.toLong() * skinFamilyCount,
            2,
            "skin table",
            headerSize
        )
        requireTableRange(data.limit(), bodyPartOffset, bodyPartCount, 76, "body part table", headerSize)
        requireTableRange(data.limit(), attachmentOffset, attachmentCount, 56, "attachment table", headerSize)

        val bones = readBones(data, boneOffset, boneCount, version)
        val hitboxes = readHitboxes(data, hitboxOffset, hitboxCount, bones.size)
        val attachments = readAttachments(data, attachmentOffset, attachmentCount, bones.size)
        val groups = readSequenceGroups(data, sequenceGroupOffset, sequenceGroupCount)
        val textures = if (textureOffset == 0) {
            emptyList()
        } else {
            readTextures(data, textureCount, textureOffset, sourceExternal = false)
        }
        val skinFamilies = readSkinFamilies(data, skinOffset, skinReferenceCount, skinFamilyCount, textureCount)
        val parsedBodyParts = readMeshes(
            data,
            bodyPartCount,
            bodyPartOffset,
            skinFamilies,
            textureCount,
            bones.size
        )
        val externalTexturesExpected = textureCount > 0 && textureOffset == 0 ||
            textureCount == 0 && parsedBodyParts.meshes.any { it.skinReference >= 0 }
        val warnings = mutableListOf<String>()
        if (externalTexturesExpected) {
            warnings += "This model uses a separate T.mdl texture file. Load the companion to view or edit textures."
        }
        val sequences = readSequences(data, sequenceOffset, sequenceCount, bones, groups, warnings, version)

        return StudioModel(
            name = ascii(data, 8, 64).ifBlank { "GoldSrc model" },
            sourceName = sourceName,
            mainBytes = bytes,
            externalTextureBytes = null,
            bones = bones,
            sequences = sequences,
            textures = textures,
            skinFamilies = skinFamilies,
            bodyParts = parsedBodyParts.bodyParts,
            hitboxes = hitboxes,
            attachments = attachments,
            meshes = parsedBodyParts.meshes,
            sequenceGroups = groups,
            externalTexturesExpected = externalTexturesExpected,
            warnings = warnings
        )
    }

    fun attachCompanion(model: StudioModel, displayName: String, input: InputStream): String {
        return attachCompanion(model, displayName, readBounded(input))
    }

    fun attachCompanion(model: StudioModel, displayName: String, bytes: ByteArray): String {
        if (bytes.size > MAX_FILE_SIZE) throw IOException("The companion file is too large.")
        if (bytes.size < 8) throw IOException("The companion file is too small.")
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return synchronized(model) {
            when (ascii(data, 0, 4)) {
                "IDST" -> attachTextureFile(model, data, bytes, displayName)
                "IDSQ" -> attachSequenceFile(model, data, bytes, displayName)
                else -> throw IOException("The selected file is not a GoldSrc texture or sequence companion.")
            }
        }
    }

    private fun attachTextureFile(
        model: StudioModel,
        data: ByteBuffer,
        bytes: ByteArray,
        displayName: String
    ): String {
        validateHeader(data, "IDST", HEADER_SIZE)
        val length = checkedLength(data, HEADER_SIZE)
        data.limit(length)
        if (data.getInt(184) == 0) {
            throw IOException("The selected model does not contain embedded companion textures.")
        }
        val count = checkedCount(data.getInt(180), "texture", MAX_TEXTURES)
        if (count == 0) throw IOException("The selected model contains no textures.")
        val mainCount = ByteBuffer.wrap(model.mainBytes).order(ByteOrder.LITTLE_ENDIAN).getInt(180)
        val mainTextureOffset = ByteBuffer.wrap(model.mainBytes).order(ByteOrder.LITTLE_ENDIAN).getInt(184)
        if (mainTextureOffset != 0) {
            throw IOException("The main model already contains embedded textures.")
        }
        if (mainCount != count && !(mainCount == 0 && model.externalTexturesExpected)) {
            throw IOException("The companion texture count does not match the main model.")
        }
        requireTableRange(data.limit(), data.getInt(184), count, 80, "companion texture table")
        val companionSkinReferenceCount = checkedCount(data.getInt(192), "skin reference")
        val companionSkinFamilyCount = checkedCount(data.getInt(196), "skin family")
        val companionSkinOffset = data.getInt(200)
        requireTableRange(
            data.limit(),
            companionSkinOffset,
            companionSkinReferenceCount.toLong() * companionSkinFamilyCount,
            2,
            "companion skin table"
        )
        val companionSkinFamilies = readSkinFamilies(
            data,
            companionSkinOffset,
            companionSkinReferenceCount,
            companionSkinFamilyCount,
            count
        )
        val skinFamilies = if (model.skinFamilies.isNotEmpty()) {
            model.skinFamilies
        } else if (companionSkinFamilies.isNotEmpty()) {
            companionSkinFamilies
        } else {
            val skinReferenceCount = (model.meshes.maxOfOrNull { it.skinReference } ?: -1) + 1
            if (skinReferenceCount > count) {
                throw IOException("A mesh refers to a missing skin reference.")
            }
            listOf(IntArray(skinReferenceCount) { it })
        }
        val skinReferenceCount = skinFamilies.firstOrNull()?.size ?: 0
        if (model.meshes.any { it.skinReference !in 0 until skinReferenceCount }) {
            throw IOException("A mesh refers to a missing skin reference.")
        }
        model.textures = readTextures(data, count, data.getInt(184), sourceExternal = true)
        model.skinFamilies = skinFamilies
        model.externalTextureBytes = bytes
        model.warnings.removeAll { it.startsWith("This model uses a separate T.mdl") }
        val actual = File(displayName).name
        return "Loaded external textures from $actual."
    }

    private fun attachSequenceFile(
        model: StudioModel,
        data: ByteBuffer,
        bytes: ByteArray,
        displayName: String
    ): String {
        validateHeader(data, "IDSQ", SEQUENCE_HEADER_SIZE)
        data.limit(checkedLength(data, SEQUENCE_HEADER_SIZE))
        val selectedName = File(displayName).name
        val groupIndex = model.sequenceGroups.indexOfFirst { group ->
            group.name.isNotBlank() && File(group.name).name.equals(selectedName, ignoreCase = true)
        }
        if (groupIndex <= 0) {
            throw IOException("The companion does not match a missing sequence group in this model.")
        }
        val matching = model.sequences.filter {
            it.groupIndex == groupIndex && it.animationOffset != 0
        }
        if (matching.isEmpty()) throw IOException("This sequence group is not used by the model.")
        matching.forEach { sequence ->
            sequence.blendChannels = readAnimationChannels(
                data,
                sequence.animationOffset,
                model.bones.size,
                sequence.frameCount,
                sequence.blendCount
            )
        }
        model.loadedSequenceGroups += groupIndex
        val warning = "Animation data for external sequence group $groupIndex is not loaded."
        model.warnings.remove(warning)
        return "Loaded animation data from $selectedName."
    }

    private fun readSequences(
        data: ByteBuffer,
        tableOffset: Int,
        count: Int,
        bones: List<StudioBone>,
        groups: List<StudioSequenceGroup>,
        warnings: MutableList<String>,
        version: Int
    ): MutableList<StudioSequence> {
        val result = mutableListOf<StudioSequence>()
        repeat(count) { index ->
            val legacyVersion = version == LEGACY_STUDIO_VERSION
            val entry = tableOffset + index * (if (legacyVersion) 124 else 176)
            val frameCount = checkedCount(data.getInt(entry + 56), "sequence frame", MAX_SEQUENCE_FRAMES)
                .coerceAtLeast(1)
            val blendCountOffset = if (legacyVersion) 92 else 120
            val animationOffsetField = if (legacyVersion) 96 else 124
            val blendTypesOffset = if (legacyVersion) 100 else 128
            val blendStartsOffset = if (legacyVersion) 108 else 136
            val blendEndsOffset = if (legacyVersion) 116 else 144
            val blendCount = checkedCount(data.getInt(entry + blendCountOffset), "animation blend", 9)
            if (blendCount !in intArrayOf(0, 1, 2, 4, 9)) {
                throw IOException("The model contains an unsupported animation blend count.")
            }
            val animationOffset = data.getInt(entry + animationOffsetField)
            val groupIndex = if (legacyVersion) 0 else data.getInt(entry + 156)
            if (groupIndex < 0 || (groups.isNotEmpty() && groupIndex >= groups.size)) {
                throw IOException("Sequence ${index + 1} refers to an invalid sequence group.")
            }
            val fpsValue = data.getFloat(entry + 32)
            val fps = if (fpsValue.isFinite() && fpsValue in 0.1f..240f) fpsValue else 30f
            val blendTypes = IntArray(2) { data.getInt(entry + blendTypesOffset + it * 4) }
            val blendStarts = FloatArray(2) { data.getFloat(entry + blendStartsOffset + it * 4) }
            val blendEnds = FloatArray(2) { data.getFloat(entry + blendEndsOffset + it * 4) }
            if (blendStarts.any { !it.isFinite() || it !in -100_000f..100_000f } ||
                blendEnds.any { !it.isFinite() || it !in -100_000f..100_000f }
            ) {
                throw IOException("The model contains invalid animation blend parameters.")
            }
            val sequence = StudioSequence(
                name = ascii(data, entry, 32).ifBlank { "Sequence ${index + 1}" },
                fps = fps,
                frameCount = frameCount,
                flags = data.getInt(entry + 36),
                headerOffset = entry,
                groupIndex = groupIndex,
                animationOffset = animationOffset,
                blendCount = blendCount,
                blendChannels = emptyBlendChannels(bones.size, blendCount),
                blendTypes = blendTypes,
                blendStarts = blendStarts,
                blendEnds = blendEnds,
                blendValues = blendStarts.copyOf()
            )
            if (animationOffset != 0 && groups.isNotEmpty()) {
                if (groupIndex == 0) {
                    val groupDataOffset = groups[0].dataOffset
                    sequence.blendChannels = readAnimationChannels(
                        data,
                        checkedOffset(groupDataOffset, animationOffset),
                        bones.size,
                        frameCount,
                        blendCount
                    )
                } else {
                    val warning = "Animation data for external sequence group $groupIndex is not loaded."
                    if (warning !in warnings) warnings += warning
                }
            }
            result += sequence
        }
        return result
    }

    private fun readAnimationChannels(
        data: ByteBuffer,
        animationBase: Int,
        boneCount: Int,
        frameCount: Int,
        blendCount: Int
    ): List<Array<Array<StudioAnimationChannel?>>> {
        val effectiveBlendCount = maxOf(blendCount, 1)
        val blendRecords = effectiveBlendCount.toLong() * boneCount
        requireRange(data.limit(), animationBase, blendRecords, 12, "animation records")
        return List(effectiveBlendCount) { blendIndex ->
            Array(boneCount) { boneIndex ->
                val animation = animationBase + (blendIndex * boneCount + boneIndex) * 12
                Array<StudioAnimationChannel?>(6) { axis ->
                    val relativeOffset = data.getShort(animation + axis * 2).toInt() and 0xffff
                    if (relativeOffset == 0) {
                        null
                    } else {
                        val streamOffset = checkedOffset(animation, relativeOffset)
                        readAnimationChannel(data, streamOffset, frameCount)
                    }
                }
            }
        }
    }

    private fun emptyChannels(boneCount: Int): Array<Array<StudioAnimationChannel?>> =
        Array(boneCount) { arrayOfNulls(6) }

    private fun emptyBlendChannels(
        boneCount: Int,
        blendCount: Int
    ): List<Array<Array<StudioAnimationChannel?>>> =
        List(maxOf(blendCount, 1)) { emptyChannels(boneCount) }

    private fun readAnimationChannel(data: ByteBuffer, startOffset: Int, frameCount: Int): StudioAnimationChannel {
        val runs = mutableListOf<StudioRun>()
        var cursor = startOffset
        var firstFrame = 0
        while (firstFrame < frameCount) {
            requireRange(data.limit(), cursor, 1, 2, "compressed animation run")
            val valid = data.get(cursor).toInt() and 0xff
            val total = data.get(cursor + 1).toInt() and 0xff
            if (total == 0 || valid > total) {
                throw IOException("An animation contains an invalid run.")
            }
            requireRange(data.limit(), cursor + 2, valid, 2, "compressed animation values")
            val values = ShortArray(valid) { valueIndex ->
                data.getShort(cursor + 2 + valueIndex * 2)
            }
            runs += StudioRun(firstFrame, total, values)
            firstFrame += total
            cursor += 2 + valid * 2
        }
        return StudioAnimationChannel(runs)
    }

    private fun readBones(data: ByteBuffer, offset: Int, count: Int, version: Int): List<StudioBone> =
        List(count) { index ->
            val legacyVersion = version == LEGACY_STUDIO_VERSION
            val entry = offset + index * (if (legacyVersion) 88 else 112)
            val values = FloatArray(6) { data.getFloat(entry + 64 + it * 4) }
            val scales = if (legacyVersion) {
                FloatArray(6) { 1f }
            } else {
                FloatArray(6) { data.getFloat(entry + 88 + it * 4) }
            }
            if (values.any { !it.isFinite() } || scales.any { !it.isFinite() }) {
                throw IOException("The model contains invalid bone values.")
            }
            StudioBone(
                name = ascii(data, entry, 32),
                parent = data.getInt(entry + 32),
                values = values,
                scales = scales,
                headerOffset = entry
            )
        }

    private fun readHitboxes(
        data: ByteBuffer,
        offset: Int,
        count: Int,
        boneCount: Int
    ): List<StudioHitbox> = List(count) { index ->
        val entry = offset + index * 32
        val boneIndex = data.getInt(entry)
        val group = data.getInt(entry + 4)
        val minimum = FloatArray(3) { data.getFloat(entry + 8 + it * 4) }
        val maximum = FloatArray(3) { data.getFloat(entry + 20 + it * 4) }
        if (boneIndex !in 0 until boneCount ||
            minimum.any { !it.isFinite() } ||
            maximum.any { !it.isFinite() } ||
            (0..2).any { minimum[it] > maximum[it] }
        ) {
            throw IOException("The model contains invalid hitbox data.")
        }
        StudioHitbox(boneIndex, group, minimum, maximum, entry)
    }

    private fun readAttachments(
        data: ByteBuffer,
        offset: Int,
        count: Int,
        boneCount: Int
    ): List<StudioAttachment> = List(count) { index ->
        val entry = offset + index * 56
        val boneIndex = data.getInt(entry + 4)
        val origin = FloatArray(3) { data.getFloat(entry + 8 + it * 4) }
        val vectors = FloatArray(9) { data.getFloat(entry + 20 + it * 4) }
        if (boneIndex !in 0 until boneCount ||
            origin.any { !it.isFinite() } ||
            vectors.any { !it.isFinite() }
        ) {
            throw IOException("The model contains invalid attachment data.")
        }
        StudioAttachment(data.getInt(entry), boneIndex, origin, vectors, entry)
    }

    private fun readSequenceGroups(data: ByteBuffer, offset: Int, count: Int): List<StudioSequenceGroup> =
        List(count) { index ->
            val entry = offset + index * SEQUENCE_GROUP_SIZE
            StudioSequenceGroup(
                name = ascii(data, entry + 32, 64),
                dataOffset = data.getInt(entry + 100)
            )
        }

    private fun readSkinFamilies(
        data: ByteBuffer,
        offset: Int,
        referenceCount: Int,
        familyCount: Int,
        textureCount: Int
    ): List<IntArray> {
        val entryCount = referenceCount.toLong() * familyCount
        if (entryCount > MAX_SKIN_TABLE_ENTRIES) {
            throw IOException("The model contains too many skin table entries.")
        }
        if (referenceCount == 0 || familyCount == 0) return emptyList()
        return List(familyCount) { familyIndex ->
            IntArray(referenceCount) { referenceIndex ->
                val entryIndex = familyIndex * referenceCount + referenceIndex
                val texture = data.getShort(offset + entryIndex * 2).toInt() and 0xffff
                if (texture >= textureCount) {
                    throw IOException("The skin table references a missing texture.")
                }
                texture
            }
        }
    }

    private fun readTextures(
        data: ByteBuffer,
        count: Int,
        tableOffset: Int,
        sourceExternal: Boolean
    ): List<StudioTexture> {
        if (count == 0) return emptyList()
        requireTableRange(data.limit(), tableOffset, count, 80, "texture table")
        return List(count) { index ->
            val entry = tableOffset + index * 80
            val width = data.getInt(entry + 68)
            val height = data.getInt(entry + 72)
            val pixelOffset = data.getInt(entry + 76)
            if (width <= 0 || height <= 0 || width > 4096 || height > 4096) {
                throw IOException("Texture ${index + 1} has invalid dimensions.")
            }
            val pixelCount = width.toLong() * height
            if (pixelCount > 6_400_000L) throw IOException("Texture ${index + 1} is too large.")
            requireRange(data.limit(), pixelOffset, pixelCount, 1, "texture pixels")
            val paletteOffset = checkedOffset(pixelOffset, pixelCount.toInt())
            requireRange(data.limit(), paletteOffset, 256, 3, "texture palette")
            val palette = ByteArray(256 * 3) { data.get(paletteOffset + it) }
            val indices = ByteArray(pixelCount.toInt()) { data.get(pixelOffset + it) }
            val flags = data.getInt(entry + 64)
            StudioTexture(
                name = ascii(data, entry, 64).ifBlank { "Texture ${index + 1}" },
                width = width,
                height = height,
                flags = flags,
                headerOffset = entry,
                pixelOffset = pixelOffset,
                paletteOffset = paletteOffset,
                palette = palette,
                sourceExternal = sourceExternal,
                rgba = decodePixels(indices, palette, flags)
            )
        }
    }

    private fun readMeshes(
        data: ByteBuffer,
        bodyPartCount: Int,
        bodyPartOffset: Int,
        skinFamilies: List<IntArray>,
        textureCount: Int,
        boneCount: Int
    ): ParsedBodyParts {
        val bodyParts = mutableListOf<StudioBodyPart>()
        val meshes = mutableListOf<StudioMesh>()
        var totalVertices = 0
        repeat(bodyPartCount) { bodyIndex ->
            val bodyPart = bodyPartOffset + bodyIndex * 76
            val modelCount = checkedCount(data.getInt(bodyPart + 64), "submodel", MAX_MODELS_PER_BODY_PART)
            val modelOffset = data.getInt(bodyPart + 72)
            requireTableRange(data.limit(), modelOffset, modelCount, 112, "submodel table")
            val modelNames = mutableListOf<String>()
            repeat(modelCount) { modelIndex ->
                val model = modelOffset + modelIndex * 112
                modelNames += ascii(data, model, 64).ifBlank { "Model ${modelIndex + 1}" }
                val meshCount = checkedCount(data.getInt(model + 72), "mesh", MAX_MESHES)
                val meshOffset = data.getInt(model + 76)
                val vertexCount = checkedCount(data.getInt(model + 80), "vertex")
                val vertexBoneOffset = data.getInt(model + 84)
                val vertexOffset = data.getInt(model + 88)
                requireTableRange(data.limit(), meshOffset, meshCount, 20, "mesh table")
                requireTableRange(data.limit(), vertexBoneOffset, vertexCount, 1, "vertex bone table")
                requireTableRange(data.limit(), vertexOffset, vertexCount, 12, "vertex table")
                repeat(meshCount) { meshIndex ->
                    val mesh = meshOffset + meshIndex * 20
                    val commandOffset = data.getInt(mesh + 4)
                    val skinReference = data.getInt(mesh + 8)
                    if (skinFamilies.isNotEmpty() && skinReference !in skinFamilies.first().indices) {
                        throw IOException("A mesh refers to a missing skin reference.")
                    }
                    val vertices = readTriangleCommands(
                        data,
                        commandOffset,
                        vertexCount,
                        vertexOffset,
                        vertexBoneOffset,
                        boneCount,
                        MAX_RENDERED_VERTICES - totalVertices
                    )
                    totalVertices += vertices.size / 6
                    if (vertices.isNotEmpty()) {
                        meshes += StudioMesh(
                            bodyIndex,
                            modelIndex,
                            skinReference,
                            vertices
                        )
                    }
                }
            }
            bodyParts += StudioBodyPart(
                name = ascii(data, bodyPart, 64).ifBlank { "Body part ${bodyIndex + 1}" },
                base = data.getInt(bodyPart + 68),
                modelNames = modelNames
            )
        }
        return ParsedBodyParts(bodyParts, meshes)
    }

    private fun readTriangleCommands(
        data: ByteBuffer,
        startOffset: Int,
        vertexCount: Int,
        vertexOffset: Int,
        vertexBoneOffset: Int,
        boneCount: Int,
        remainingVertexLimit: Int
    ): FloatArray {
        if (startOffset < HEADER_SIZE || startOffset >= data.limit()) {
            throw IOException("A mesh contains an invalid triangle command offset.")
        }
        val output = ArrayList<Float>()
        var cursor = startOffset
        while (true) {
            requireRange(data.limit(), cursor, 1, 2, "triangle commands")
            val signedCount = data.getShort(cursor).toInt()
            cursor += 2
            if (signedCount == 0) break
            val count = kotlin.math.abs(signedCount)
            if (count < 3 || count > MAX_ARRAY_ITEMS) throw IOException("A mesh contains an invalid triangle command.")
            if ((count - 2) * 3 > remainingVertexLimit - output.size / 6) {
                throw IOException("The model contains too much geometry to display safely.")
            }
            requireRange(data.limit(), cursor, count, 8, "triangle command vertices")
            val points = ArrayList<FloatArray>(count)
            repeat(count) {
                val vertexIndex = data.getShort(cursor).toInt() and 0xffff
                val s = data.getShort(cursor + 4).toInt()
                val t = data.getShort(cursor + 6).toInt()
                cursor += 8
                if (vertexIndex >= vertexCount) throw IOException("A mesh refers to a missing vertex.")
                val position = vertexOffset + vertexIndex * 12
                val bone = if (boneCount == 0) 0 else data.get(vertexBoneOffset + vertexIndex).toInt() and 0xff
                if (bone >= boneCount && boneCount > 0) throw IOException("A vertex refers to a missing bone.")
                points += floatArrayOf(
                    data.getFloat(position),
                    data.getFloat(position + 4),
                    data.getFloat(position + 8),
                    s.toFloat(),
                    t.toFloat(),
                    bone.toFloat()
                )
            }
            if (signedCount > 0) {
                for (index in 2 until count) {
                    if (index % 2 == 0) {
                        appendVertex(output, points[index - 2])
                        appendVertex(output, points[index - 1])
                    } else {
                        appendVertex(output, points[index - 1])
                        appendVertex(output, points[index - 2])
                    }
                    appendVertex(output, points[index])
                }
            } else {
                for (index in 2 until count) {
                    appendVertex(output, points[0])
                    appendVertex(output, points[index - 1])
                    appendVertex(output, points[index])
                }
            }
        }
        return output.toFloatArray()
    }

    private fun decodePixels(indices: ByteArray, palette: ByteArray, flags: Int): ByteArray {
        val rgba = ByteArray(indices.size * 4)
        val masked = flags and STUDIO_NF_MASKED != 0
        indices.forEachIndexed { index, value ->
            val paletteIndex = value.toInt() and 0xff
            if (paletteIndex * 3 + 2 >= palette.size) throw IOException("A texture uses a missing palette color.")
            val source = paletteIndex * 3
            val target = index * 4
            rgba[target] = palette[source]
            rgba[target + 1] = palette[source + 1]
            rgba[target + 2] = palette[source + 2]
            rgba[target + 3] = if (masked && paletteIndex == 255) 0.toByte() else 0xff.toByte()
        }
        return rgba
    }

    private fun readBounded(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0) continue
            total += count
            if (total > MAX_FILE_SIZE) throw IOException("Model files larger than 128 MiB are not supported.")
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun validateHeader(
        data: ByteBuffer,
        expectedId: String,
        minSize: Int,
        expectedVersion: Int = STUDIO_VERSION
    ) {
        if (data.limit() < minSize) throw IOException("The selected file is too small.")
        if (ascii(data, 0, 4) != expectedId) throw IOException("The selected file has an invalid model signature.")
        if (data.getInt(4) != expectedVersion) {
            throw IOException("Only GoldSrc Studio model versions 9 and 10 are supported.")
        }
    }

    private fun checkedLength(data: ByteBuffer, minSize: Int): Int {
        val length = data.getInt(72)
        if (length < minSize || length > data.limit()) throw IOException("The file declares an invalid length.")
        return length
    }

    private fun checkedCount(value: Int, label: String, maximum: Int = MAX_ARRAY_ITEMS): Int {
        if (value < 0 || value > maximum) throw IOException("The model contains an invalid $label count.")
        return value
    }

    private fun requireTableRange(
        bufferSize: Int,
        offset: Int,
        count: Int,
        itemSize: Int,
        label: String,
        minimumOffset: Int = HEADER_SIZE
    ) {
        requireTableRange(bufferSize, offset, count.toLong(), itemSize, label, minimumOffset)
    }

    private fun requireTableRange(
        bufferSize: Int,
        offset: Int,
        count: Long,
        itemSize: Int,
        label: String,
        minimumOffset: Int = HEADER_SIZE
    ) {
        if (count > 0 && offset < minimumOffset) throw IOException("The model contains an invalid $label offset.")
        requireRange(bufferSize, offset, count, itemSize, label)
    }

    private fun requireRange(bufferSize: Int, offset: Int, count: Int, itemSize: Int, label: String) {
        requireRange(bufferSize, offset, count.toLong(), itemSize, label)
    }

    private fun requireRange(bufferSize: Int, offset: Int, count: Long, itemSize: Int, label: String) {
        if (offset < 0 || count < 0 || itemSize <= 0) throw IOException("The model contains an invalid $label range.")
        if (offset.toLong() + count * itemSize > bufferSize) throw IOException("The model contains truncated $label data.")
    }

    private fun checkedOffset(base: Int, offset: Int): Int {
        val result = base.toLong() + offset
        if (result < 0 || result > Int.MAX_VALUE) throw IOException("The model contains an invalid data offset.")
        return result.toInt()
    }

    private fun appendVertex(output: MutableList<Float>, vertex: FloatArray) {
        for (component in vertex) output.add(component)
    }

    private fun ascii(data: ByteBuffer, offset: Int, length: Int): String {
        if (offset < 0 || length < 0 || offset.toLong() + length > data.limit()) return ""
        val bytes = ByteArray(length) { data.get(offset + it) }
        val end = bytes.indexOf(0).let { if (it < 0) bytes.size else it }
        return String(bytes, 0, end, Charsets.US_ASCII).trim()
    }
}
