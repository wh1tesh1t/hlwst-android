package com.wh1tesh1t.hlwst.ui.components

import android.content.Context
import android.content.res.ColorStateList
import android.widget.CheckBox

internal class OverlayToggleControl(
    context: Context,
    title: String,
    checked: Boolean,
    textColor: Int,
    accentColor: Int,
    onCheckedChange: (Boolean) -> Unit
) : CheckBox(context) {
    init {
        text = title
        setTextColor(textColor)
        buttonTintList = ColorStateList.valueOf(accentColor)
        minHeight = (48 * resources.displayMetrics.density).toInt()
        isChecked = checked
        setOnCheckedChangeListener { _, isChecked -> onCheckedChange(isChecked) }
    }
}
