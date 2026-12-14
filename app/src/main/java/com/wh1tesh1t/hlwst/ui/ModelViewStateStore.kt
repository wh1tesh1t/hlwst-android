package com.wh1tesh1t.hlwst.ui

import android.content.SharedPreferences
import com.wh1tesh1t.hlwst.model.StudioModel
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal data class ModelViewState(
    val showHitboxes: Boolean,
    val showAttachments: Boolean,
    val skinFamilyIndex: Int,
    val bodyModelIndices: List<Int>,
    val blendParameters: List<List<Float>>,
    val sequenceIndex: Int,
    val frame: Float
)

internal class ModelViewStateStore(
    private val preferences: SharedPreferences,
    private val preferenceKey: (StudioModel) -> String?
) {
    fun write(
        model: StudioModel,
        showHitboxes: Boolean,
        showAttachments: Boolean,
        sequenceIndex: Int,
        frame: Float
    ) {
        val key = preferenceKey(model) ?: return
        val state = JSONObject()
            .put("showHitboxes", showHitboxes)
            .put("showAttachments", showAttachments)
            .put("skinFamily", model.selectedSkinFamilyIndex())
            .put(
                "bodyModels",
                JSONArray().also { values ->
                    model.bodyParts.indices.forEach { index ->
                        values.put(model.selectedBodyModelIndex(index))
                    }
                }
            )
            .put(
                "blendParameters",
                JSONArray().also { sequences ->
                    model.sequences.forEachIndexed { index, sequence ->
                        sequences.put(JSONArray().also { values ->
                            repeat(sequence.blendAxisCount) { axis ->
                                values.put(model.selectedBlendParameter(index, axis))
                            }
                        })
                    }
                }
            )
            .put("sequenceIndex", sequenceIndex)
            .put("frame", frame.toDouble())
        preferences.edit().putString(key, state.toString()).apply()
    }

    fun read(model: StudioModel): ModelViewState? {
        val key = preferenceKey(model) ?: return null
        val serialized = preferences.getString(key, null) ?: return null
        return try {
            val saved = JSONObject(serialized)
            val bodyModels = saved.getJSONArray("bodyModels")
            val blendParameters = saved.getJSONArray("blendParameters")
            if (bodyModels.length() != model.bodyParts.size ||
                blendParameters.length() != model.sequences.size
            ) {
                throw JSONException("Saved model view settings have invalid dimensions.")
            }
            val bodyModelIndices = List(bodyModels.length()) { index ->
                val selection = bodyModels.getInt(index)
                val modelNames = model.bodyParts[index].modelNames
                if (modelNames.isNotEmpty() && selection !in modelNames.indices) {
                    throw JSONException("Saved body group selection is invalid.")
                }
                selection
            }
            val sequenceBlends = List(blendParameters.length()) { sequenceIndex ->
                val parameters = blendParameters.getJSONArray(sequenceIndex)
                val sequence = model.sequences[sequenceIndex]
                if (parameters.length() != sequence.blendAxisCount) {
                    throw JSONException("Saved animation blend settings have invalid dimensions.")
                }
                List(parameters.length()) { axis ->
                    val value = parameters.getDouble(axis).toFloat()
                    val minimum = min(sequence.blendStarts[axis], sequence.blendEnds[axis])
                    val maximum = max(sequence.blendStarts[axis], sequence.blendEnds[axis])
                    if (!value.isFinite() || value !in minimum..maximum) {
                        throw JSONException("Saved animation blend value is invalid.")
                    }
                    value
                }
            }
            val skinFamily = saved.getInt("skinFamily")
            if (model.skinFamilyCount > 0 && skinFamily !in 0 until model.skinFamilyCount) {
                throw JSONException("Saved skin family selection is invalid.")
            }
            val sequenceIndex = saved.getInt("sequenceIndex")
            if (model.sequences.isNotEmpty() && sequenceIndex !in model.sequences.indices) {
                throw JSONException("Saved sequence selection is invalid.")
            }
            val frame = saved.getDouble("frame").toFloat()
            if (!frame.isFinite() || frame < 0f) {
                throw JSONException("Saved animation frame is invalid.")
            }
            ModelViewState(
                showHitboxes = saved.getBoolean("showHitboxes"),
                showAttachments = saved.getBoolean("showAttachments"),
                skinFamilyIndex = skinFamily,
                bodyModelIndices = bodyModelIndices,
                blendParameters = sequenceBlends,
                sequenceIndex = sequenceIndex,
                frame = frame
            )
        } catch (error: JSONException) {
            preferences.edit().remove(key).apply()
            throw IOException("Saved model view settings are invalid.", error)
        }
    }

    fun apply(model: StudioModel, state: ModelViewState) {
        if (model.skinFamilyCount > 0) model.updateSkinFamily(state.skinFamilyIndex)
        state.bodyModelIndices.forEachIndexed { index, selection ->
            if (model.bodyParts[index].modelNames.isNotEmpty()) {
                model.updateBodyModel(index, selection)
            }
        }
        state.blendParameters.forEachIndexed { sequenceIndex, parameters ->
            parameters.forEachIndexed { axis, value ->
                model.updateBlendParameter(sequenceIndex, axis, value)
            }
        }
    }

    fun remove(key: String) {
        preferences.edit().remove(key).apply()
    }
}
