package com.ehroz.keyboard.core.layout

enum class KeyType {
    CHAR,
    SHIFT,
    BACKSPACE,
    SPACE,
    ENTER,
    SYMBOLS,
    LANG,
    COMMA,
    PERIOD,
    SYM_PAGE,
    ALPHA,
}

enum class Lang(val code: String, val displayName: String, val shortLabel: String) {
    RU("ru", "Русский", "RU"),
    TG("tg", "Тоҷикӣ", "TG"),
    EN("en", "English", "EN");

    companion object {
        fun fromCode(code: String): Lang = when (code) {
            "tg" -> TG
            "en" -> EN
            else -> RU
        }
    }
}

enum class LayoutMode {
    ALPHA,
    SYMBOLS_1,
    SYMBOLS_2,
    NUMBER,
    PHONE,
}

enum class EnterAction {
    NEWLINE,
    DONE,
    GO,
    SEARCH,
    SEND,
    NEXT,
}

enum class ShiftState {
    OFF,
    ONCE,
    LOCK,
}

data class Key(
    val code: Int,
    val label: String,
    val shiftLabel: String = label.uppercase(),
    val popup: String = "",
    val weight: Float = 1f,
    val type: KeyType = KeyType.CHAR,
)

class KeyboardLayout(
    val id: String,
    val rows: Array<Array<Key>>,
    val baseCharRowIndex: Int = 0,
    val hasExtraTopRow: Boolean = false,
) {
    val rowCount: Int = rows.size
    val totalKeys: Int = rows.sumOf { it.size }
    val rowStartIndex: IntArray
    val flatKeys: Array<Key>

    init {
        rowStartIndex = IntArray(rows.size)
        val flat = ArrayList<Key>(totalKeys)
        for (r in rows.indices) {
            rowStartIndex[r] = flat.size
            for (k in rows[r]) {
                flat.add(k)
            }
        }
        flatKeys = flat.toTypedArray()
    }
}
