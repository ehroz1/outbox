package com.ehroz.keyboard.settings

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import com.ehroz.keyboard.ime.KbdService

object ImeStatus {
    fun componentId(context: Context): String {
        return ComponentName(context.packageName, KbdService::class.java.name).flattenToShortString()
    }

    fun isEnabled(context: Context): Boolean {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return false
        val pkg = context.packageName
        return imm.enabledInputMethodList.any { it.packageName == pkg }
    }

    fun isSelected(context: Context): Boolean {
        val current = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?: return false
        return current.startsWith("${context.packageName}/")
    }
}
