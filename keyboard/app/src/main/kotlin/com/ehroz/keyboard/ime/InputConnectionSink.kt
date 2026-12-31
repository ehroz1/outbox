package com.ehroz.keyboard.ime

import android.text.TextUtils
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.ehroz.keyboard.core.input.InputSink
import com.ehroz.keyboard.core.layout.EnterAction

/**
 * Реализация InputSink поверх android.view.inputmethod.InputConnection.
 */
class InputConnectionSink(
    private val icProvider: () -> InputConnection?,
    private val inputTypeProvider: () -> Int,
) : InputSink {

    override fun setComposing(text: CharSequence) {
        icProvider()?.setComposingText(text, 1)
    }

    override fun commit(text: CharSequence) {
        icProvider()?.commitText(text, 1)
    }

    override fun finishComposing() {
        icProvider()?.finishComposingText()
    }

    override fun deleteBefore(count: Int) {
        if (count <= 0) return
        val ic = icProvider() ?: return
        ic.deleteSurroundingText(count, 0)
    }

    override fun textBefore(count: Int): CharSequence {
        if (count <= 0) return ""
        return icProvider()?.getTextBeforeCursor(count, 0) ?: ""
    }

    override fun capsMode(): Int {
        val ic = icProvider() ?: return 0
        val type = inputTypeProvider()
        val req = type and (
            EditorInfo.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                EditorInfo.TYPE_TEXT_FLAG_CAP_WORDS or
                EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES
            )
        if (req == 0) return 0
        return ic.getCursorCapsMode(req)
    }

    override fun performEditorAction(action: EnterAction): Boolean {
        val ic = icProvider() ?: return false
        val code = when (action) {
            EnterAction.DONE -> EditorInfo.IME_ACTION_DONE
            EnterAction.GO -> EditorInfo.IME_ACTION_GO
            EnterAction.SEARCH -> EditorInfo.IME_ACTION_SEARCH
            EnterAction.SEND -> EditorInfo.IME_ACTION_SEND
            EnterAction.NEXT -> EditorInfo.IME_ACTION_NEXT
            EnterAction.NEWLINE -> return false
        }
        return ic.performEditorAction(code)
    }

    override fun sendEnterKey() {
        val ic = icProvider() ?: return
        ic.commitText("\n", 1)
    }

    override fun moveCursor(delta: Int) {
        if (delta == 0) return
        val ic = icProvider() ?: return
        val keyCode = if (delta > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        val steps = if (delta > 0) delta else -delta
        for (i in 0 until steps) {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }

    override fun beginBatch() {
        icProvider()?.beginBatchEdit()
    }

    override fun endBatch() {
        icProvider()?.endBatchEdit()
    }

    fun sendDpad(keyCode: Int) {
        val ic = icProvider() ?: return
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    fun selectAll() {
        icProvider()?.performContextMenuAction(android.R.id.selectAll)
    }

    fun copy() {
        icProvider()?.performContextMenuAction(android.R.id.copy)
    }

    fun cut() {
        icProvider()?.performContextMenuAction(android.R.id.cut)
    }

    fun paste() {
        icProvider()?.performContextMenuAction(android.R.id.paste)
    }

    companion object {
        @Suppress("unused")
        fun isTextEmpty(cs: CharSequence?): Boolean = TextUtils.isEmpty(cs)
    }
}
