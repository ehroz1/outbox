package com.ehroz.keyboard.ime

/**
 * Плоская палитра без теней и градиентов. Один акцентный цвет #2F62E0.
 * Контраст основного текста ≥ 14:1, на акценте белый текст ≈ 5.4:1 (WCAG AA ≥ 4.5:1).
 */
class KbdTheme(
    val isDark: Boolean,
    val background: Int,
    val keyBg: Int,
    val keyPressedBg: Int,
    val funcKeyBg: Int,
    val funcKeyPressedBg: Int,
    val text: Int,
    val secondaryText: Int,
    val accent: Int,
    val accentPressed: Int,
    val onAccent: Int,
    val divider: Int,
    val previewBg: Int,
    val popupBg: Int,
    val popupBorder: Int,
    val panelTileBg: Int,
) {
    companion object {
        val LIGHT = KbdTheme(
            isDark = false,
            background = 0xFFECEFF3.toInt(),
            keyBg = 0xFFFFFFFF.toInt(),
            keyPressedBg = 0xFFD9DFE8.toInt(),
            funcKeyBg = 0xFFD5DAE1.toInt(),
            funcKeyPressedBg = 0xFFBCC4D0.toInt(),
            text = 0xFF111111.toInt(),
            secondaryText = 0xFF4B5563.toInt(),
            accent = 0xFF2F62E0.toInt(),
            accentPressed = 0xFF244EB8.toInt(),
            onAccent = 0xFFFFFFFF.toInt(),
            divider = 0xFFD2D8E0.toInt(),
            previewBg = 0xFFFFFFFF.toInt(),
            popupBg = 0xFFFFFFFF.toInt(),
            popupBorder = 0xFFBCC4D0.toInt(),
            panelTileBg = 0xFFFFFFFF.toInt(),
        )

        val DARK = KbdTheme(
            isDark = true,
            background = 0xFF121417.toInt(),
            keyBg = 0xFF24272C.toInt(),
            keyPressedBg = 0xFF3A3F47.toInt(),
            funcKeyBg = 0xFF33373D.toInt(),
            funcKeyPressedBg = 0xFF474D56.toInt(),
            text = 0xFFF2F2F2.toInt(),
            secondaryText = 0xFFB5BDC8.toInt(),
            accent = 0xFF2F62E0.toInt(),
            accentPressed = 0xFF244EB8.toInt(),
            onAccent = 0xFFFFFFFF.toInt(),
            divider = 0xFF262A30.toInt(),
            previewBg = 0xFF33373D.toInt(),
            popupBg = 0xFF2B2F36.toInt(),
            popupBorder = 0xFF4A505A.toInt(),
            panelTileBg = 0xFF24272C.toInt(),
        )
    }
}
