package com.wh1tesh1t.hlwst.render

import android.graphics.Color
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import com.wh1tesh1t.hlwst.model.StudioModel
import com.wh1tesh1t.hlwst.model.StudioSurface
import com.wh1tesh1t.hlwst.model.StudioTextureFlags
import kotlin.math.abs
import kotlin.math.max

internal data class TexturePreviewOverride(val textureIndex: Int, val rgba: ByteArray)

internal class StudioModelRenderer : GLSurfaceView.Renderer {
    @Volatile
    var model: StudioModel? = null

    @Volatile
    var rotationX = -15f

    @Volatile
    var rotationY = 25f

    @Volatile
    var zoom = 1f

    @Volatile
    var sequenceIndex = 0

    @Volatile
    var frame = 0f

    @Volatile
    var animationPlaying = false

    @Volatile
    var showBones = false

    @Volatile
    var showWireframeOverlay = false

    @Volatile
    var showHitboxes = false

    @Volatile
    var showAttachments = false

    @Volatile
    var weaponOriginView = false

    @Volatile
    var fieldOfView = 65f

    @Volatile
    var modelRevision = 0

    @Volatile
    var backgroundColor = Color.rgb(16, 20, 28)

    @Volatile
    var wireframeColor = Color.RED

    @Volatile
    var boneLineColor = Color.rgb(255, 184, 46)

    @Volatile
    var hitboxColor = Color.rgb(255, 91, 91)

    @Volatile
    var attachmentColor = Color.rgb(90, 235, 160)

    @Volatile
    var attachmentMarkerCoordinates = FloatArray(0)
        private set

    @Volatile
    var texturePreviewOverride: TexturePreviewOverride? = null

    @Volatile
    var texturePreviewRevision = 0

    private var program = 0
    private var positionAttribute = 0
    private var normalAttribute = 0
    private var uvAttribute = 0
    private var matrixUniform = 0
    private var modelViewUniform = 0
    private var textureUniform = 0
    private var hasTextureUniform = 0
    private var fullbrightUniform = 0
    private var chromeUniform = 0
    private var boneLinesUniform = 0
    private var wireframeOverlayUniform = 0
    private var overlayColorUniform = 0
    private var buffers = emptyList<SurfaceBuffer>()
    private var textures = IntArray(0)
    private var boneLineBuffer = 0
    private var boneJointBuffer = 0
    private var hitboxBuffer = 0
    private var attachmentBuffer = 0
    private val dynamicUploadBuffers = mutableMapOf<Int, FloatBuffer>()
    private val dynamicBufferSizes = mutableMapOf<Int, Int>()
    private var wireframeSequenceIndex = -1
    private var wireframeFrame = Float.NaN
    private var wireframeLooping = false
    private var uploadedModel: StudioModel? = null
    private var uploadedRevision = -1
    private var uploadedTexturePreviewRevision = -1
    private val renderedSurfaces = mutableListOf<StudioSurface>()
    private var renderedSequenceIndex = -1
    private var renderedFrame = Float.NaN
    private var renderedAnimationPlaying = false
    private var viewportWidth = 1
    private var viewportHeight = 1
    private var projectedFieldOfView = Float.NaN
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val viewModel = FloatArray(16)
    private val mvp = FloatArray(16)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        uploadedModel = null
        buffers = emptyList()
        textures = IntArray(0)
        uploadedTexturePreviewRevision = -1
        boneLineBuffer = 0
        boneJointBuffer = 0
        hitboxBuffer = 0
        attachmentBuffer = 0
        dynamicUploadBuffers.clear()
        dynamicBufferSizes.clear()
        wireframeSequenceIndex = -1
        wireframeFrame = Float.NaN
        wireframeLooping = false
        GLES20.glClearColor(0.055f, 0.065f, 0.085f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        positionAttribute = GLES20.glGetAttribLocation(program, "aPosition")
        normalAttribute = GLES20.glGetAttribLocation(program, "aNormal")
        uvAttribute = GLES20.glGetAttribLocation(program, "aUv")
        matrixUniform = GLES20.glGetUniformLocation(program, "uMvp")
        modelViewUniform = GLES20.glGetUniformLocation(program, "uModelView")
        textureUniform = GLES20.glGetUniformLocation(program, "uTexture")
        hasTextureUniform = GLES20.glGetUniformLocation(program, "uHasTexture")
        fullbrightUniform = GLES20.glGetUniformLocation(program, "uFullbright")
        chromeUniform = GLES20.glGetUniformLocation(program, "uChromeTexture")
        boneLinesUniform = GLES20.glGetUniformLocation(program, "uBoneLines")
        wireframeOverlayUniform = GLES20.glGetUniformLocation(program, "uWireframeOverlay")
        overlayColorUniform = GLES20.glGetUniformLocation(program, "uOverlayColor")
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        viewportWidth = width
        viewportHeight = max(height, 1)
        updateProjection()
    }

    override fun onDrawFrame(gl: GL10?) {
        val clearColor = backgroundColor
        GLES20.glClearColor(
            Color.red(clearColor) / 255f,
            Color.green(clearColor) / 255f,
            Color.blue(clearColor) / 255f,
            1f
        )
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        if (projectedFieldOfView != fieldOfView) updateProjection()
        val current = model ?: run {
            attachmentMarkerCoordinates = FloatArray(0)
            return
        }
        val currentRevision = modelRevision
        val currentSequenceIndex = sequenceIndex
        val currentFrame = frame
        val currentAnimationPlaying = animationPlaying
        val currentTexturePreviewRevision = texturePreviewRevision
        val currentTexturePreviewOverride = texturePreviewOverride
        if (uploadedModel !== current || uploadedRevision != currentRevision) {
            uploadModel(
                current,
                currentRevision,
                currentSequenceIndex,
                currentFrame,
                currentAnimationPlaying,
                currentTexturePreviewRevision,
                currentTexturePreviewOverride
            )
        } else if (currentSequenceIndex != renderedSequenceIndex ||
            abs(currentFrame - renderedFrame) > 0.001f ||
            currentAnimationPlaying != renderedAnimationPlaying
        ) {
            updateGeometry(current, currentSequenceIndex, currentFrame, currentAnimationPlaying)
        }
        if (uploadedTexturePreviewRevision != currentTexturePreviewRevision) {
            updateTexturePreview(current, currentTexturePreviewOverride)
            uploadedTexturePreviewRevision = currentTexturePreviewRevision
        }

        if (weaponOriginView) {
            Matrix.setLookAtM(view, 0, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
        } else {
            Matrix.setLookAtM(view, 0, 0f, -3.2f, 0f, 0f, 0f, 0f, 0f, 0f, 1f)
        }
        Matrix.setIdentityM(modelMatrix, 0)
        val scale = if (weaponOriginView) 1f else zoom.coerceIn(0.2f, 5f) / current.radius
        Matrix.scaleM(modelMatrix, 0, scale, scale, scale)
        Matrix.rotateM(modelMatrix, 0, rotationX, 1f, 0f, 0f)
        Matrix.rotateM(modelMatrix, 0, rotationY, 0f, 0f, 1f)
        val offsetX = if (weaponOriginView) 0f else -current.center[0]
        val offsetY = if (weaponOriginView) 0f else -current.center[1]
        val offsetZ = if (weaponOriginView) 0f else -current.center[2]
        Matrix.translateM(modelMatrix, 0, offsetX, offsetY, offsetZ)
        Matrix.multiplyMM(viewModel, 0, view, 0, modelMatrix, 0)
        Matrix.multiplyMM(mvp, 0, projection, 0, viewModel, 0)
        val attachmentPoints = if (showAttachments) {
            current.attachmentPointVertices(currentSequenceIndex, currentFrame, currentAnimationPlaying)
        } else {
            FloatArray(0)
        }
        attachmentMarkerCoordinates = projectAttachmentMarkers(attachmentPoints)

        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(matrixUniform, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(modelViewUniform, 1, false, viewModel, 0)
        GLES20.glUniform1i(textureUniform, 0)
        buffers.forEach { surface ->
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, surface.bufferId)
            GLES20.glEnableVertexAttribArray(positionAttribute)
            GLES20.glVertexAttribPointer(positionAttribute, 3, GLES20.GL_FLOAT, false, STRIDE, 0)
            GLES20.glEnableVertexAttribArray(normalAttribute)
            GLES20.glVertexAttribPointer(normalAttribute, 3, GLES20.GL_FLOAT, false, STRIDE, 3 * Float.SIZE_BYTES)
            GLES20.glEnableVertexAttribArray(uvAttribute)
            GLES20.glVertexAttribPointer(uvAttribute, 2, GLES20.GL_FLOAT, false, STRIDE, 6 * Float.SIZE_BYTES)
            val texture = surface.textureIndex
            val textureFlags = current.textures.getOrNull(texture)?.flags ?: 0
            GLES20.glUniform1i(hasTextureUniform, if (texture in textures.indices) 1 else 0)
            GLES20.glUniform1i(
                chromeUniform,
                if (textureFlags and StudioTextureFlags.CHROME != 0) 1 else 0
            )
            GLES20.glUniform1i(
                fullbrightUniform,
                if (textureFlags and StudioTextureFlags.FULLBRIGHT != 0) 1 else 0
            )
            if (textureFlags and StudioTextureFlags.ADDITIVE != 0) {
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
                GLES20.glDepthMask(false)
            } else {
                GLES20.glDisable(GLES20.GL_BLEND)
                GLES20.glDepthMask(true)
            }
            if (texture in textures.indices) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[texture])
            }
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, surface.vertexCount)
        }
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDepthMask(true)
        if (showWireframeOverlay) {
            ensureWireframeBuffers(currentSequenceIndex, currentFrame, currentAnimationPlaying)
            drawWireframeOverlay()
        }
        drawBoneLines(current, currentSequenceIndex, currentFrame, currentAnimationPlaying)
        if (showHitboxes) {
            hitboxBuffer = drawOverlayVertices(
                current.hitboxLineVertices(currentSequenceIndex, currentFrame, currentAnimationPlaying),
                hitboxColor,
                GLES20.GL_LINES,
                hitboxBuffer,
                2f
            )
        }
        if (showAttachments) {
            attachmentBuffer = drawOverlayVertices(
                current.attachmentAxisVertices(currentSequenceIndex, currentFrame, currentAnimationPlaying),
                attachmentColor,
                GLES20.GL_LINES,
                attachmentBuffer,
                2f
            )
            attachmentBuffer = drawOverlayVertices(
                attachmentPoints,
                attachmentColor,
                GLES20.GL_POINTS,
                attachmentBuffer
            )
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private fun projectAttachmentMarkers(vertices: FloatArray): FloatArray =
        FloatArray(vertices.size / STRIDE * 2) { component ->
            val vertexOffset = component / 2 * STRIDE
            val x = vertices[vertexOffset]
            val y = vertices[vertexOffset + 1]
            val z = vertices[vertexOffset + 2]
            val clipX = mvp[0] * x + mvp[4] * y + mvp[8] * z + mvp[12]
            val clipY = mvp[1] * x + mvp[5] * y + mvp[9] * z + mvp[13]
            val clipW = mvp[3] * x + mvp[7] * y + mvp[11] * z + mvp[15]
            if (clipW <= 0f) {
                Float.NaN
            } else if (component % 2 == 0) {
                (clipX / clipW + 1f) * viewportWidth * 0.5f
            } else {
                (1f - clipY / clipW) * viewportHeight * 0.5f
            }
        }

    private fun updateProjection() {
        val horizontalFov = fieldOfView.coerceIn(10f, 179f)
        val aspect = max(viewportWidth, 1).toFloat() / max(viewportHeight, 1)
        val verticalFov = Math.toDegrees(
            2.0 * kotlin.math.atan(
                kotlin.math.tan(Math.toRadians(horizontalFov.toDouble() * 0.5)) / aspect
            )
        ).toFloat().coerceIn(1f, 179f)
        Matrix.perspectiveM(projection, 0, verticalFov, aspect, 0.01f, 100f)
        projectedFieldOfView = fieldOfView
    }

    private fun drawBoneLines(
        value: StudioModel,
        selectedSequenceIndex: Int,
        animationFrame: Float,
        looping: Boolean
    ) {
        if (!showBones) return
        val lines = value.boneLineVertices(selectedSequenceIndex, animationFrame, looping)
        val joints = value.boneJointVertices(selectedSequenceIndex, animationFrame, looping)
        if (lines.isEmpty() && joints.isEmpty()) return
        GLES20.glUniform1i(boneLinesUniform, 1)
        GLES20.glUniform1i(hasTextureUniform, 0)
        setOverlayColor(boneLineColor)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        if (lines.isNotEmpty()) {
            if (boneLineBuffer == 0) {
                val buffer = IntArray(1)
                GLES20.glGenBuffers(1, buffer, 0)
                boneLineBuffer = buffer[0]
            }
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, boneLineBuffer)
            uploadDynamicBuffer(boneLineBuffer, lines)
            setOverlayVertexAttributes()
            GLES20.glLineWidth(2f)
            GLES20.glDrawArrays(GLES20.GL_LINES, 0, lines.size / COMPONENTS)
        }
        if (joints.isNotEmpty()) {
            if (boneJointBuffer == 0) {
                val buffer = IntArray(1)
                GLES20.glGenBuffers(1, buffer, 0)
                boneJointBuffer = buffer[0]
            }
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, boneJointBuffer)
            uploadDynamicBuffer(boneJointBuffer, joints)
            setOverlayVertexAttributes()
            GLES20.glDrawArrays(GLES20.GL_POINTS, 0, joints.size / COMPONENTS)
        }
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glUniform1i(boneLinesUniform, 0)
    }

    private fun drawOverlayVertices(
        vertices: FloatArray,
        color: Int,
        mode: Int,
        existingBuffer: Int,
        lineWidth: Float = 1f
    ): Int {
        if (vertices.isEmpty()) return existingBuffer
        val bufferId = if (existingBuffer == 0) {
            IntArray(1).also { GLES20.glGenBuffers(1, it, 0) }[0]
        } else {
            existingBuffer
        }
        GLES20.glUniform1i(boneLinesUniform, 1)
        GLES20.glUniform1i(hasTextureUniform, 0)
        setOverlayColor(color)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, bufferId)
        uploadDynamicBuffer(bufferId, vertices)
        setOverlayVertexAttributes()
        if (mode == GLES20.GL_LINES) GLES20.glLineWidth(lineWidth)
        GLES20.glDrawArrays(mode, 0, vertices.size / COMPONENTS)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glUniform1i(boneLinesUniform, 0)
        return bufferId
    }

    private fun setOverlayVertexAttributes() {
        GLES20.glEnableVertexAttribArray(positionAttribute)
        GLES20.glVertexAttribPointer(positionAttribute, 3, GLES20.GL_FLOAT, false, STRIDE, 0)
        GLES20.glEnableVertexAttribArray(normalAttribute)
        GLES20.glVertexAttribPointer(normalAttribute, 3, GLES20.GL_FLOAT, false, STRIDE, 3 * Float.SIZE_BYTES)
        GLES20.glEnableVertexAttribArray(uvAttribute)
        GLES20.glVertexAttribPointer(uvAttribute, 2, GLES20.GL_FLOAT, false, STRIDE, 6 * Float.SIZE_BYTES)
    }

    private fun uploadModel(
        value: StudioModel,
        revision: Int,
        selectedSequenceIndex: Int,
        animationFrame: Float,
        looping: Boolean,
        previewRevision: Int,
        previewOverride: TexturePreviewOverride?
    ) {
        synchronized(value) {
            buffers.forEach {
                GLES20.glDeleteBuffers(1, intArrayOf(it.bufferId), 0)
                if (it.wireframeBufferId != 0) {
                    GLES20.glDeleteBuffers(1, intArrayOf(it.wireframeBufferId), 0)
                }
            }
            value.frameSurfacesInto(selectedSequenceIndex, animationFrame, looping, renderedSurfaces)
            val surfaces = renderedSurfaces
            buffers = surfaces.map { surface ->
                val bufferId = IntArray(1)
                GLES20.glGenBuffers(1, bufferId, 0)
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, bufferId[0])
                val vertexBuffer = directFloatBuffer(surface.vertices)
                GLES20.glBufferData(
                    GLES20.GL_ARRAY_BUFFER,
                    surface.vertices.size * Float.SIZE_BYTES,
                    vertexBuffer,
                    GLES20.GL_DYNAMIC_DRAW
                )
                SurfaceBuffer(
                    bufferId = bufferId[0],
                    vertexCount = surface.vertices.size / COMPONENTS,
                    textureIndex = surface.textureIndex,
                    vertexUploadBuffer = vertexBuffer
                )
            }
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            uploadTextures(value, previewOverride)
            uploadedTexturePreviewRevision = previewRevision
            uploadedModel = value
            uploadedRevision = revision
            renderedSequenceIndex = selectedSequenceIndex
            renderedFrame = animationFrame
            renderedAnimationPlaying = looping
        }
    }

    private fun uploadTextures(
        value: StudioModel,
        previewOverride: TexturePreviewOverride? = texturePreviewOverride
    ) {
        if (textures.isNotEmpty()) GLES20.glDeleteTextures(textures.size, textures, 0)
        textures = IntArray(value.textures.size)
        if (textures.isNotEmpty()) {
            GLES20.glGenTextures(textures.size, textures, 0)
            value.textures.forEachIndexed { index, texture ->
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[index])
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                val rgba = if (previewOverride?.textureIndex == index) {
                    previewOverride.rgba
                } else {
                    texture.rgba
                }
                if (rgba.size != texture.rgba.size) {
                    throw IllegalStateException("The texture preview has an invalid pixel buffer.")
                }
                val pixels = ByteBuffer.allocateDirect(rgba.size).order(ByteOrder.nativeOrder())
                pixels.put(rgba).position(0)
                GLES20.glTexImage2D(
                    GLES20.GL_TEXTURE_2D,
                    0,
                    GLES20.GL_RGBA,
                    texture.width,
                    texture.height,
                    0,
                    GLES20.GL_RGBA,
                    GLES20.GL_UNSIGNED_BYTE,
                    pixels
                )
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
    }

    private fun updateTexturePreview(value: StudioModel, override: TexturePreviewOverride?) {
        if (override == null) {
            uploadTextures(value, null)
            return
        }
        val texture = value.textures.getOrNull(override.textureIndex)
            ?: throw IllegalStateException("The texture preview refers to a missing texture.")
        if (override.rgba.size != texture.rgba.size ||
            override.textureIndex !in textures.indices
        ) {
            throw IllegalStateException("The texture preview has an invalid texture buffer.")
        }
        val pixels = ByteBuffer.allocateDirect(override.rgba.size).order(ByteOrder.nativeOrder())
            .put(override.rgba)
            .apply { position(0) }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[override.textureIndex])
        GLES20.glTexSubImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            0,
            0,
            texture.width,
            texture.height,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            pixels
        )
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    private fun updateGeometry(
        value: StudioModel,
        selectedSequenceIndex: Int,
        animationFrame: Float,
        looping: Boolean
    ) {
        value.frameSurfacesInto(selectedSequenceIndex, animationFrame, looping, renderedSurfaces)
        val surfaces = renderedSurfaces
        if (surfaces.size != buffers.size) {
            throw IllegalStateException("The selected animation changed the model mesh layout.")
        }
        surfaces.forEachIndexed { index, surface ->
            val buffer = buffers[index]
            if (surface.vertices.size / COMPONENTS != buffer.vertexCount) {
                throw IllegalStateException("The selected animation changed the mesh vertex count.")
            }
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer.bufferId)
            val vertices = buffer.vertexUploadBuffer
            fillFloatBuffer(vertices, surface.vertices)
            GLES20.glBufferSubData(
                GLES20.GL_ARRAY_BUFFER,
                0,
                vertices.remaining() * Float.SIZE_BYTES,
                vertices
            )
            if (showWireframeOverlay && buffer.wireframeBufferId != 0) {
                val wireframeVertices = buffer.wireframeUploadBuffer
                    ?: throw IllegalStateException("The wireframe upload buffer is unavailable.")
                writeWireframeVertices(surface.vertices, wireframeVertices)
                if (wireframeVertices.remaining() / COMPONENTS != buffer.wireframeVertexCount) {
                    throw IllegalStateException("The selected animation changed the wireframe mesh layout.")
                }
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer.wireframeBufferId)
                GLES20.glBufferSubData(
                    GLES20.GL_ARRAY_BUFFER,
                    0,
                    wireframeVertices.remaining() * Float.SIZE_BYTES,
                    wireframeVertices
                )
            }
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        if (showWireframeOverlay) {
            wireframeSequenceIndex = selectedSequenceIndex
            wireframeFrame = animationFrame
            wireframeLooping = looping
        }
        renderedSequenceIndex = selectedSequenceIndex
        renderedFrame = animationFrame
        renderedAnimationPlaying = looping
    }

    private fun ensureWireframeBuffers(
        selectedSequenceIndex: Int,
        animationFrame: Float,
        looping: Boolean
    ) {
        val needsUpdate = buffers.any { it.wireframeBufferId == 0 } ||
            wireframeSequenceIndex != selectedSequenceIndex ||
            abs(wireframeFrame - animationFrame) > 0.001f ||
            wireframeLooping != looping
        if (!needsUpdate) return
        val surfaces = renderedSurfaces
        if (surfaces.size != buffers.size) {
            throw IllegalStateException("The selected animation changed the model mesh layout.")
        }
        surfaces.forEachIndexed { index, surface ->
            val buffer = buffers[index]
            if (surface.vertices.size / COMPONENTS != buffer.vertexCount) {
                throw IllegalStateException("The selected animation changed the model mesh vertex count.")
            }
            val wireframeVertexCount = surface.vertices.size / (COMPONENTS * 3) * WIRE_EDGES.size
            val wireframeFloatCount = wireframeVertexCount * COMPONENTS
            val vertices = buffer.wireframeUploadBuffer
                ?: allocateDirectFloatBuffer(wireframeFloatCount).also {
                    buffer.wireframeUploadBuffer = it
                }
            writeWireframeVertices(surface.vertices, vertices)
            if (buffer.wireframeBufferId == 0) {
                val bufferId = IntArray(1)
                GLES20.glGenBuffers(1, bufferId, 0)
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, bufferId[0])
                GLES20.glBufferData(
                    GLES20.GL_ARRAY_BUFFER,
                    vertices.remaining() * Float.SIZE_BYTES,
                    vertices,
                    GLES20.GL_DYNAMIC_DRAW
                )
                buffer.wireframeBufferId = bufferId[0]
            } else {
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer.wireframeBufferId)
                GLES20.glBufferSubData(
                    GLES20.GL_ARRAY_BUFFER,
                    0,
                    vertices.remaining() * Float.SIZE_BYTES,
                    vertices
                )
            }
            buffer.wireframeVertexCount = wireframeVertexCount
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        wireframeSequenceIndex = selectedSequenceIndex
        wireframeFrame = animationFrame
        wireframeLooping = looping
    }

    private fun drawWireframeOverlay() {
        GLES20.glUniform1i(wireframeOverlayUniform, 1)
        GLES20.glUniform1i(hasTextureUniform, 0)
        setOverlayColor(wireframeColor)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glDepthMask(false)
        GLES20.glLineWidth(1f)
        buffers.forEach { surface ->
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, surface.wireframeBufferId)
            setOverlayVertexAttributes()
            GLES20.glDrawArrays(GLES20.GL_LINES, 0, surface.wireframeVertexCount)
        }
        GLES20.glDepthMask(true)
        GLES20.glDepthFunc(GLES20.GL_LESS)
        GLES20.glUniform1i(wireframeOverlayUniform, 0)
    }

    private fun setOverlayColor(color: Int) {
        GLES20.glUniform4f(
            overlayColorUniform,
            Color.red(color) / 255f,
            Color.green(color) / 255f,
            Color.blue(color) / 255f,
            1f
        )
    }

    private fun writeWireframeVertices(vertices: FloatArray, output: FloatBuffer) {
        val triangleSize = COMPONENTS * 3
        if (vertices.size % triangleSize != 0) {
            throw IllegalStateException("The model contains an incomplete triangle.")
        }
        output.clear()
        var source = 0
        while (source < vertices.size) {
            for (edgeVertex in WIRE_EDGES) {
                output.put(vertices, source + edgeVertex * COMPONENTS, COMPONENTS)
            }
            source += triangleSize
        }
        output.flip()
    }

    private fun fillFloatBuffer(buffer: FloatBuffer, values: FloatArray) {
        buffer.clear()
        buffer.put(values)
        buffer.flip()
    }

    private fun uploadDynamicBuffer(bufferId: Int, values: FloatArray) {
        var buffer = dynamicUploadBuffers[bufferId]
        if (buffer == null || buffer.capacity() < values.size) {
            buffer = allocateDirectFloatBuffer(values.size)
            dynamicUploadBuffers[bufferId] = buffer
        }
        fillFloatBuffer(buffer, values)
        val byteCount = values.size * Float.SIZE_BYTES
        if ((dynamicBufferSizes[bufferId] ?: 0) < byteCount) {
            GLES20.glBufferData(
                GLES20.GL_ARRAY_BUFFER,
                byteCount,
                buffer,
                GLES20.GL_DYNAMIC_DRAW
            )
            dynamicBufferSizes[bufferId] = byteCount
        } else {
            GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, byteCount, buffer)
        }
    }

    private fun allocateDirectFloatBuffer(floatCount: Int): FloatBuffer =
        ByteBuffer.allocateDirect(floatCount * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()

    private fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val vertex = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fragment = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val result = GLES20.glCreateProgram()
        GLES20.glAttachShader(result, vertex)
        GLES20.glAttachShader(result, fragment)
        GLES20.glLinkProgram(result)
        val status = IntArray(1)
        GLES20.glGetProgramiv(result, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val message = GLES20.glGetProgramInfoLog(result)
            GLES20.glDeleteProgram(result)
            throw IllegalStateException("Could not link the model viewer shaders: $message")
        }
        GLES20.glDeleteShader(vertex)
        GLES20.glDeleteShader(fragment)
        return result
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val message = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw IllegalStateException("Could not compile the model viewer shader: $message")
        }
        return shader
    }

    private fun directFloatBuffer(values: FloatArray): FloatBuffer =
        allocateDirectFloatBuffer(values.size).apply {
            put(values)
            flip()
        }

    private data class SurfaceBuffer(
        val bufferId: Int,
        val vertexCount: Int,
        val textureIndex: Int,
        val vertexUploadBuffer: FloatBuffer,
        var wireframeBufferId: Int = 0,
        var wireframeVertexCount: Int = 0,
        var wireframeUploadBuffer: FloatBuffer? = null
    )

    private companion object {
        const val COMPONENTS = 8
        const val STRIDE = COMPONENTS * Float.SIZE_BYTES
        val WIRE_EDGES = intArrayOf(0, 1, 1, 2, 2, 0)
        const val VERTEX_SHADER = """
            attribute vec3 aPosition;
            attribute vec3 aNormal;
            attribute vec2 aUv;
            uniform mat4 uMvp;
            uniform mat4 uModelView;
            uniform int uChromeTexture;
            varying vec2 vUv;
            varying float vLight;
            void main() {
                gl_Position = uMvp * vec4(aPosition, 1.0);
                gl_PointSize = 5.0;
                if (uChromeTexture == 1) {
                    vec3 viewPosition = (uModelView * vec4(aPosition, 1.0)).xyz;
                    vec3 viewNormal = normalize(mat3(uModelView) * aNormal);
                    vec3 reflection = reflect(normalize(viewPosition), viewNormal);
                    vUv = reflection.xy * 0.5 + 0.5;
                } else {
                    vUv = aUv;
                }
                vLight = 0.35 + 0.65 * max(dot(normalize(aNormal), normalize(vec3(0.3, 0.7, 0.8))), 0.0);
            }
        """
        const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform sampler2D uTexture;
            uniform int uHasTexture;
            uniform int uBoneLines;
            uniform int uWireframeOverlay;
            uniform vec4 uOverlayColor;
            uniform int uFullbright;
            varying vec2 vUv;
            varying float vLight;
            void main() {
                if (uBoneLines == 1) {
                    gl_FragColor = uOverlayColor;
                } else if (uWireframeOverlay == 1) {
                    gl_FragColor = uOverlayColor;
                } else {
                    vec4 baseColor = uHasTexture == 1 ? texture2D(uTexture, vUv) : vec4(0.78, 0.82, 0.9, 1.0);
                    if (baseColor.a < 0.1) discard;
                    gl_FragColor = vec4(baseColor.rgb * (uFullbright == 1 ? 1.0 : vLight), baseColor.a);
                }
            }
        """
    }
}
