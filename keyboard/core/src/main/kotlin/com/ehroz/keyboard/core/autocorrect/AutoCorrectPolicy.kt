package com.ehroz.keyboard.core.autocorrect

import com.ehroz.keyboard.core.dict.StaticTrie
import com.ehroz.keyboard.core.dict.UserDictionary

/**
 * Политика поля ввода (заполняется из EditorInfo).
 */
data class EditorPolicy(
    val isPassword: Boolean = false,
    val isEmail: Boolean = false,
    val isUri: Boolean = false,
    val isPersonName: Boolean = false,
    val isFilter: Boolean = false,
    val isPostalAddress: Boolean = false,
    val noSuggestions: Boolean = false,
    val noPersonalizedLearning: Boolean = false,
    val multiLine: Boolean = false,
    val autoCapSentences: Boolean = false,
    val autoCapWords: Boolean = false,
    val autoCapChars: Boolean = false,
) {
    val suggestionsAllowed: Boolean
        get() = !isPassword && !noSuggestions && !isEmail && !isUri && !isFilter

    val learningAllowed: Boolean
        get() = !isPassword && !noPersonalizedLearning && !noSuggestions && !isEmail && !isUri

    val autoCorrectAllowedForField: Boolean
        get() = !isPassword &&
            !isEmail &&
            !isUri &&
            !isPersonName &&
            !isFilter &&
            !isPostalAddress &&
            !noSuggestions
}

/**
 * Правила решения: можно ли автоматически исправлять данное слово при нажатии пробела/разделителя.
 */
object AutoCorrectPolicy {
    fun shouldAutoCorrect(
        typed: String,
        candidate: String?,
        confidence: Float,
        minConfidence: Float,
        atSentenceStart: Boolean,
        editorPolicy: EditorPolicy,
        autoCorrectEnabled: Boolean,
        mainTrie: StaticTrie,
        userDict: UserDictionary,
        sessionCancelledPairs: Set<String>,
    ): Boolean {
        if (!autoCorrectEnabled || !editorPolicy.autoCorrectAllowedForField) return false
        if (candidate == null || candidate.isEmpty()) return false
        if (typed.length < 2) return false
        if (typed.equals(candidate, ignoreCase = true)) return false
        if (confidence < minConfidence) return false

        // Числа, email, логины, ссылки, домены.
        if (looksLikeIdentifierOrUrl(typed)) return false

        // ВСЕ ЗАГЛАВНЫЕ при длине >= 2 (аббревиатуры).
        if (isAllUpper(typed)) return false

        // Слово с заглавной не в начале предложения — вероятно, имя собственное.
        if (!atSentenceStart && typed[0].isUpperCase()) return false

        // Слово уже известно личному или основному словарю.
        if (userDict.contains(typed)) return false
        if (mainTrie.contains(typed)) return false

        // Пара заблокирована (>=2 отмен) или отменена в текущей сессии.
        if (userDict.isCorrectionBlocked(typed, candidate)) return false
        if (sessionCancelledPairs.contains(UserDictionary.pairKey(typed, candidate))) return false

        return true
    }

    fun looksLikeIdentifierOrUrl(word: String): Boolean {
        var hasLetter = false
        for (i in 0 until word.length) {
            val c = word[i]
            if (c.isDigit()) return true
            if (c == '@' || c == '_' || c == '.' || c == '/' || c == ':' || c == '\\' || c == '#') return true
            if (c.isLetter()) hasLetter = true
        }
        if (!hasLetter) return true
        val lower = word.lowercase()
        if (lower.startsWith("www") && lower.length > 3) return true
        if (lower.startsWith("http")) return true
        return false
    }

    private fun isAllUpper(word: String): Boolean {
        if (word.length < 2) return false
        var hasLetter = false
        for (i in 0 until word.length) {
            val c = word[i]
            if (c.isLetter()) {
                hasLetter = true
                if (!c.isUpperCase()) return false
            }
        }
        return hasLetter
    }
}
