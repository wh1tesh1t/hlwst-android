package com.wh1tesh1t.hlwst.ui.components

import android.content.Context
import android.content.res.ColorStateList
import android.widget.CheckBox
import android.widget.LinearLayout
import android.view.ViewGroup
import com.wh1tesh1t.hlwst.R
import com.wh1tesh1t.hlwst.model.StudioTextureFlags

internal class TextureFlagsControl(
    context: Context,
    initialFlags: Int,
    private val textColor: Int,
    private val accentColor: Int,
    private val onFlagsChanged: (Int) -> Unit
) : LinearLayout(context) {
    private var flags = initialFlags
    private var updating = false
    private val chrome = createCheckBox(context.getString(R.string.chrome), StudioTextureFlags.CHROME)
    private val additive = createCheckBox(context.getString(R.string.additive), StudioTextureFlags.ADDITIVE)
    private val transparent = createCheckBox(context.getString(R.string.transparent), StudioTextureFlags.MASKED)
    private val fullbright = createCheckBox(context.getString(R.string.fullbright), StudioTextureFlags.FULLBRIGHT)

    init {
        orientation = VERTICAL
        addView(createRow(chrome, additive))
        addView(createRow(transparent, fullbright))
        setFlags(initialFlags)
    }

    fun setFlags(value: Int) {
        flags = value
        updating = true
        chrome.isChecked = value and StudioTextureFlags.CHROME != 0
        additive.isChecked = value and StudioTextureFlags.ADDITIVE != 0
        transparent.isChecked = value and StudioTextureFlags.MASKED != 0
        fullbright.isChecked = value and StudioTextureFlags.FULLBRIGHT != 0
        updating = false
    }

    fun setControlsEnabled(enabled: Boolean) {
        chrome.isEnabled = enabled
        additive.isEnabled = enabled
        transparent.isEnabled = enabled
        fullbright.isEnabled = enabled
    }

    private fun createCheckBox(label: String, flag: Int) =
        CheckBox(context).apply {
            text = label
            textSize = 14f
            setTextColor(textColor)
            buttonTintList = ColorStateList.valueOf(accentColor)
            setOnCheckedChangeListener { _, checked ->
                if (!updating) updateFlags(flag, checked)
            }
        }

    private fun createRow(first: CheckBox, second: CheckBox) =
        LinearLayout(context).apply {
            orientation = HORIZONTAL
            addView(
                first,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            addView(
                second,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
        }

    private fun updateFlags(flag: Int, checked: Boolean) {
        var updated = flags
        when (flag) {
            StudioTextureFlags.CHROME -> {
                if (checked) updated = updated and StudioTextureFlags.MASKED.inv()
                updated = if (checked) updated or flag else updated and flag.inv()
            }
            StudioTextureFlags.ADDITIVE -> {
                if (checked) updated = updated and StudioTextureFlags.MASKED.inv()
                updated = if (checked) updated or flag else updated and flag.inv()
            }
            StudioTextureFlags.MASKED -> {
                if (checked) {
                    updated = updated and
                        (StudioTextureFlags.CHROME or StudioTextureFlags.ADDITIVE).inv()
                }
                updated = if (checked) updated or flag else updated and flag.inv()
            }
            StudioTextureFlags.FULLBRIGHT ->
                updated = if (checked) updated or flag else updated and flag.inv()
        }
        setFlags(updated)
        onFlagsChanged(updated)
    }
}
