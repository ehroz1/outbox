package com.ehroz.keyboard.data

import android.content.Context
import android.content.SharedPreferences
import com.ehroz.keyboard.core.layout.Lang

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK;

    companion object {
        fun fromString(s: String?): ThemeMode = when (s) {
            "LIGHT" -> LIGHT
            "DARK" -> DARK
            else -> SYSTEM
        }
    }
}

/**
 * Доступные действия панели меню, которые можно закреплять в верхней строке (до 2 + сама кнопка меню).
 */
enum class MenuAction(val id: String, val label: String) {
    LANGUAGE("lang", "Язык"),
    THEME("theme", "Тема"),
    EDIT("edit", "Правка"),
    USER_DICT("dict", "Словарь"),
    SETTINGS("settings", "Настройки"),
    HIDE("hide", "Скрыть");

    companion object {
        fun fromId(id: String): MenuAction? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Лёгкое хранилище настроек поверх SharedPreferences.
 * Не использует DataStore/Room, чтобы не замедлять холодный старт IME.
 */
class Prefs(context: Context) {
    val sp: SharedPreferences = context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    var activeLang: Lang
        get() = Lang.fromCode(sp.getString(KEY_ACTIVE_LANG, Lang.RU.code) ?: Lang.RU.code)
        set(value) = sp.edit().putString(KEY_ACTIVE_LANG, value.code).apply()

    var enabledLangs: List<Lang>
        get() {
            val raw = sp.getString(KEY_ENABLED_LANGS, "ru,tg,en") ?: "ru,tg,en"
            val list = raw.split(',').mapNotNull { code ->
                when (code.trim()) {
                    "ru" -> Lang.RU
                    "tg" -> Lang.TG
                    "en" -> Lang.EN
                    else -> null
                }
            }.distinct()
            return if (list.isEmpty()) listOf(Lang.RU) else list
        }
        set(value) {
            val clean = value.distinct().ifEmpty { listOf(Lang.RU) }
            sp.edit().putString(KEY_ENABLED_LANGS, clean.joinToString(",") { it.code }).apply()
            if (!clean.contains(activeLang)) {
                activeLang = clean.first()
            }
        }

    var themeMode: ThemeMode
        get() = ThemeMode.fromString(sp.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.name))
        set(value) = sp.edit().putString(KEY_THEME_MODE, value.name).apply()

    var heightScale: Float
        get() = sp.getFloat(KEY_HEIGHT_SCALE, 1.0f).coerceIn(0.8f, 1.3f)
        set(value) = sp.edit().putFloat(KEY_HEIGHT_SCALE, value.coerceIn(0.8f, 1.3f)).apply()

    var showNumberRow: Boolean
        get() = sp.getBoolean(KEY_NUMBER_ROW, false)
        set(value) = sp.edit().putBoolean(KEY_NUMBER_ROW, value).apply()

    var keyPreview: Boolean
        get() = sp.getBoolean(KEY_PREVIEW, true)
        set(value) = sp.edit().putBoolean(KEY_PREVIEW, value).apply()

    var noAnimations: Boolean
        get() = sp.getBoolean(KEY_NO_ANIM, false)
        set(value) = sp.edit().putBoolean(KEY_NO_ANIM, value).apply()

    var hapticEnabled: Boolean
        get() = sp.getBoolean(KEY_HAPTIC, true)
        set(value) = sp.edit().putBoolean(KEY_HAPTIC, value).apply()

    var soundEnabled: Boolean
        get() = sp.getBoolean(KEY_SOUND, false)
        set(value) = sp.edit().putBoolean(KEY_SOUND, value).apply()

    var autoCorrect: Boolean
        get() = sp.getBoolean(KEY_AUTO_CORRECT, true)
        set(value) = sp.edit().putBoolean(KEY_AUTO_CORRECT, value).apply()

    var suggestions: Boolean
        get() = sp.getBoolean(KEY_SUGGESTIONS, true)
        set(value) = sp.edit().putBoolean(KEY_SUGGESTIONS, value).apply()

    var autoCap: Boolean
        get() = sp.getBoolean(KEY_AUTO_CAP, true)
        set(value) = sp.edit().putBoolean(KEY_AUTO_CAP, value).apply()

    var doubleSpacePeriod: Boolean
        get() = sp.getBoolean(KEY_DOUBLE_SPACE, true)
        set(value) = sp.edit().putBoolean(KEY_DOUBLE_SPACE, value).apply()

    var learningEnabled: Boolean
        get() = sp.getBoolean(KEY_LEARNING, true)
        set(value) = sp.edit().putBoolean(KEY_LEARNING, value).apply()

    var logcatPerf: Boolean
        get() = sp.getBoolean(KEY_LOGCAT_PERF, false)
        set(value) = sp.edit().putBoolean(KEY_LOGCAT_PERF, value).apply()

    var onboardingCompleted: Boolean
        get() = sp.getBoolean(KEY_ONBOARDING_DONE, false)
        set(value) = sp.edit().putBoolean(KEY_ONBOARDING_DONE, value).apply()

    /** До 2 закреплённых иконок в верхней строке (кнопка меню всегда справа — всего до 3 иконок). */
    var pinnedActions: List<MenuAction>
        get() {
            val raw = sp.getString(KEY_PINNED_ACTIONS, "") ?: ""
            if (raw.isBlank()) return emptyList()
            return raw.split(',').mapNotNull { MenuAction.fromId(it.trim()) }.distinct().take(MAX_PINNED)
        }
        set(value) {
            val clean = value.distinct().take(MAX_PINNED)
            sp.edit().putString(KEY_PINNED_ACTIONS, clean.joinToString(",") { it.id }).apply()
        }

    fun togglePinned(action: MenuAction): Boolean {
        val current = pinnedActions.toMutableList()
        val added: Boolean
        if (current.contains(action)) {
            current.remove(action)
            added = false
        } else {
            if (current.size >= MAX_PINNED) {
                current.removeAt(0)
            }
            current.add(action)
            added = true
        }
        pinnedActions = current
        return added
    }

    fun nextLang(): Lang {
        val list = enabledLangs
        if (list.size <= 1) return list.first()
        val idx = list.indexOf(activeLang)
        val next = list[(idx + 1) % list.size]
        activeLang = next
        return next
    }

    fun cycleTheme(): ThemeMode {
        val next = when (themeMode) {
            ThemeMode.SYSTEM -> ThemeMode.LIGHT
            ThemeMode.LIGHT -> ThemeMode.DARK
            ThemeMode.DARK -> ThemeMode.SYSTEM
        }
        themeMode = next
        return next
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        sp.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        sp.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        const val FILE_NAME = "tez_prefs"
        const val MAX_PINNED = 2

        const val KEY_ACTIVE_LANG = "active_lang"
        const val KEY_ENABLED_LANGS = "enabled_langs"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_HEIGHT_SCALE = "height_scale"
        const val KEY_NUMBER_ROW = "number_row"
        const val KEY_PREVIEW = "key_preview"
        const val KEY_NO_ANIM = "no_animations"
        const val KEY_HAPTIC = "haptic"
        const val KEY_SOUND = "sound"
        const val KEY_AUTO_CORRECT = "auto_correct"
        const val KEY_SUGGESTIONS = "suggestions"
        const val KEY_AUTO_CAP = "auto_cap"
        const val KEY_DOUBLE_SPACE = "double_space"
        const val KEY_LEARNING = "learning"
        const val KEY_PINNED_ACTIONS = "pinned_actions"
        const val KEY_LOGCAT_PERF = "logcat_perf"
        const val KEY_ONBOARDING_DONE = "onboarding_done"
    }
}
