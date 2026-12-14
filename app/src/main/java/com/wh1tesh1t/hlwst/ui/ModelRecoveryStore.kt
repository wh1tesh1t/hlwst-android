package com.wh1tesh1t.hlwst.ui

import android.net.Uri
import android.util.AtomicFile
import com.wh1tesh1t.hlwst.model.StudioModel
import com.wh1tesh1t.hlwst.model.StudioModelReader
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal enum class ModelRecoveryFailure {
    FILE_TOO_LARGE,
    DATA_INVALID,
    MODEL_LENGTH_INVALID,
    TEXTURE_LENGTH_INVALID,
    TRAILING_DATA,
    FOLDER_CREATE_FAILED,
    FOLDER_UNAVAILABLE
}

internal class ModelRecoveryStore(
    private val directory: File,
    private val errorMessage: (ModelRecoveryFailure) -> String
) {
    fun fileFor(uri: Uri): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(uri.toString().toByteArray(Charsets.UTF_8))
        val hex = "0123456789abcdef"
        val fileName = buildString(digest.size * 2) {
            digest.forEach { byte ->
                val value = byte.toInt() and 0xff
                append(hex[value ushr 4])
                append(hex[value and 0x0f])
            }
        }
        return File(directory, "$fileName.snapshot")
    }

    fun read(uri: Uri): StudioModel? {
        val file = fileFor(uri)
        val backupFile = File("${file.path}.bak")
        if (!file.exists() && !backupFile.exists()) return null
        if (file.length() > MAX_FILE_BYTES || backupFile.length() > MAX_FILE_BYTES) {
            throw failure(ModelRecoveryFailure.FILE_TOO_LARGE)
        }
        val input = DataInputStream(BufferedInputStream(AtomicFile(file).openRead()))
        val snapshot = input.use { data ->
            if (data.readInt() != MAGIC || data.readInt() != VERSION) {
                throw failure(ModelRecoveryFailure.DATA_INVALID)
            }
            val sourceName = data.readUTF()
            val mainLength = data.readInt()
            if (mainLength !in 1..MAX_MODEL_BYTES) {
                throw failure(ModelRecoveryFailure.MODEL_LENGTH_INVALID)
            }
            val mainBytes = ByteArray(mainLength)
            data.readFully(mainBytes)
            val externalLength = data.readInt()
            if (externalLength < -1 || externalLength == 0 || externalLength > MAX_MODEL_BYTES) {
                throw failure(ModelRecoveryFailure.TEXTURE_LENGTH_INVALID)
            }
            val externalBytes = if (externalLength == -1) {
                null
            } else {
                ByteArray(externalLength).also { data.readFully(it) }
            }
            val mainModified = data.readBoolean()
            val externalTexturesModified = data.readBoolean()
            if (data.read() != -1) throw failure(ModelRecoveryFailure.TRAILING_DATA)
            ModelRecoverySnapshot(
                sourceName,
                mainBytes,
                externalBytes,
                mainModified,
                externalTexturesModified
            )
        }
        val model = StudioModelReader.read(snapshot.mainBytes, snapshot.sourceName)
        snapshot.externalTextureBytes?.let { bytes ->
            val companionName = "${File(snapshot.sourceName).nameWithoutExtension}T.mdl"
            StudioModelReader.attachCompanion(model, companionName, bytes)
        }
        model.markRecoveredStateModified(snapshot.mainModified, snapshot.externalTexturesModified)
        return model
    }

    fun write(model: StudioModel, uri: Uri) {
        val snapshot = synchronized(model) {
            ModelRecoverySnapshot(
                model.sourceName,
                model.mainBytes.copyOf(),
                model.externalTextureBytes?.copyOf(),
                model.mainModified,
                model.externalTexturesModified
            )
        }
        if (!directory.exists() && !directory.mkdirs()) {
            throw failure(ModelRecoveryFailure.FOLDER_CREATE_FAILED)
        }
        if (!directory.isDirectory) throw failure(ModelRecoveryFailure.FOLDER_UNAVAILABLE)
        val atomicFile = AtomicFile(fileFor(uri))
        val output = atomicFile.startWrite()
        try {
            val data = DataOutputStream(BufferedOutputStream(output))
            data.writeInt(MAGIC)
            data.writeInt(VERSION)
            data.writeUTF(snapshot.sourceName)
            data.writeInt(snapshot.mainBytes.size)
            data.write(snapshot.mainBytes)
            data.writeInt(snapshot.externalTextureBytes?.size ?: -1)
            snapshot.externalTextureBytes?.let { data.write(it) }
            data.writeBoolean(snapshot.mainModified)
            data.writeBoolean(snapshot.externalTexturesModified)
            data.flush()
            atomicFile.finishWrite(output)
        } catch (error: IOException) {
            atomicFile.failWrite(output)
            throw error
        }
    }

    fun delete(uri: Uri) {
        AtomicFile(fileFor(uri)).delete()
    }

    private fun failure(reason: ModelRecoveryFailure): IOException =
        IOException(errorMessage(reason))

    private data class ModelRecoverySnapshot(
        val sourceName: String,
        val mainBytes: ByteArray,
        val externalTextureBytes: ByteArray?,
        val mainModified: Boolean,
        val externalTexturesModified: Boolean
    )

    private companion object {
        const val MAGIC = 0x484C534D
        const val VERSION = 1
        const val MAX_MODEL_BYTES = 128 * 1024 * 1024
        const val MAX_FILE_BYTES = 268_439_552L
    }
}
