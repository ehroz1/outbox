package com.ehroz.keyboard.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KbdServiceSmokeTest {

    @Test
    fun createAndStartWithTextPasswordAndEmail() {
        val controller = Robolectric.buildService(KbdService::class.java).create()
        val service = controller.get()
        val view = service.onCreateInputView()
        assertNotNull(view)
        assertTrue(view is KeyboardView)

        // Обычный текст
        val normalInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
        }
        service.onStartInputView(normalInfo, false)
        val pNormal = service.currentPolicyForTest()
        assertTrue(pNormal.suggestionsAllowed)
        assertTrue(pNormal.learningAllowed)

        // Пароль
        val pwdInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        service.onStartInputView(pwdInfo, false)
        val pPwd = service.currentPolicyForTest()
        assertTrue(pPwd.isPassword)
        assertFalse(pPwd.suggestionsAllowed)
        assertFalse(pPwd.learningAllowed)
        assertFalse(pPwd.autoCorrectAllowedForField)

        // Email
        val emailInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }
        service.onStartInputView(emailInfo, false)
        val pEmail = service.currentPolicyForTest()
        assertTrue(pEmail.isEmail)
        assertFalse(pEmail.suggestionsAllowed)
        assertFalse(pEmail.learningAllowed)
        assertFalse(pEmail.autoCorrectAllowedForField)

        controller.destroy()
    }
}
