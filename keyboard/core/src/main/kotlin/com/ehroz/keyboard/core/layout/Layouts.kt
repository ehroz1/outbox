package com.ehroz.keyboard.core.layout

object KeyCodes {
    const val SHIFT = -1
    const val BACKSPACE = -5
    const val ENTER = -4
    const val SPACE = 32
    const val SYMBOLS = -2
    const val ALPHA = -3
    const val SYM_PAGE = -6
    const val LANG = -10
}

object Layouts {
    private val digitRow: Array<Key> = arrayOf(
        charKey('1'), charKey('2'), charKey('3'), charKey('4'), charKey('5'),
        charKey('6'), charKey('7'), charKey('8'), charKey('9'), charKey('0'),
    )

    private fun charKey(ch: Char, popup: String = "", weight: Float = 1f): Key {
        val s = ch.toString()
        val up = if (ch.isLetter()) ch.uppercase() else s
        return Key(code = ch.code, label = s, shiftLabel = up, popup = popup, weight = weight, type = KeyType.CHAR)
    }

    private fun ruPopup(ch: Char): String = when (ch) {
        'й' -> "1"
        'ц' -> "2"
        'у' -> "3"
        'к' -> "4"
        'е' -> "5ё"
        'н' -> "6"
        'г' -> "7"
        'ш' -> "8"
        'щ' -> "9"
        'з' -> "0"
        'ь' -> "ъ"
        else -> ""
    }

    private fun tgPopup(ch: Char): String = when (ch) {
        'й' -> "1"
        'ц' -> "2"
        'у' -> "3ӯ"
        'к' -> "4қ"
        'е' -> "5ё"
        'н' -> "6"
        'г' -> "7ғ"
        'ш' -> "8"
        'щ' -> "9"
        'з' -> "0"
        'и' -> "ӣ"
        'х' -> "ҳ"
        'ч' -> "ҷ"
        'ь' -> "ъ"
        else -> ""
    }

    private fun enPopup(ch: Char): String = when (ch) {
        'q' -> "1"
        'w' -> "2"
        'e' -> "3éèêë"
        'r' -> "4"
        't' -> "5"
        'y' -> "6"
        'u' -> "7úùûü"
        'i' -> "8íìîï"
        'o' -> "9óòôö"
        'p' -> "0"
        'a' -> "áàâä"
        's' -> "ß"
        'c' -> "ç"
        'n' -> "ñ"
        else -> ""
    }

    private fun bottomRow(
        switchToAlpha: Boolean,
        spaceLabel: String,
        showLangKey: Boolean,
    ): Array<Key> {
        val list = ArrayList<Key>(6)
        list.add(
            Key(
                code = if (switchToAlpha) KeyCodes.ALPHA else KeyCodes.SYMBOLS,
                label = if (switchToAlpha) "АБВ" else "?123",
                shiftLabel = if (switchToAlpha) "АБВ" else "?123",
                weight = 1.45f,
                type = if (switchToAlpha) KeyType.ALPHA else KeyType.SYMBOLS,
            )
        )
        if (showLangKey) {
            list.add(Key(code = KeyCodes.LANG, label = "", shiftLabel = "", weight = 1.0f, type = KeyType.LANG))
        }
        list.add(Key(code = ','.code, label = ",", shiftLabel = ",", weight = 0.9f, type = KeyType.COMMA))
        list.add(
            Key(
                code = KeyCodes.SPACE,
                label = spaceLabel,
                shiftLabel = spaceLabel,
                weight = if (showLangKey) 3.9f else 4.9f,
                type = KeyType.SPACE,
            )
        )
        list.add(
            Key(
                code = '.'.code,
                label = ".",
                shiftLabel = ".",
                popup = ",?!:;-'\"",
                weight = 0.9f,
                type = KeyType.PERIOD,
            )
        )
        list.add(Key(code = KeyCodes.ENTER, label = "", shiftLabel = "", weight = 1.5f, type = KeyType.ENTER))
        return list.toTypedArray()
    }

    private fun buildRu(showLangKey: Boolean, showNumberRow: Boolean): KeyboardLayout {
        val r1 = "йцукенгшщзх".map { charKey(it, ruPopup(it)) }.toTypedArray()
        val r2 = "фывапролджэ".map { charKey(it, ruPopup(it)) }.toTypedArray()
        val r3 = ArrayList<Key>(11).apply {
            add(Key(KeyCodes.SHIFT, "", "", weight = 1.5f, type = KeyType.SHIFT))
            for (c in "ячсмитьбю") add(charKey(c, ruPopup(c)))
            add(Key(KeyCodes.BACKSPACE, "", "", weight = 1.5f, type = KeyType.BACKSPACE))
        }.toTypedArray()
        val rows = ArrayList<Array<Key>>(5)
        if (showNumberRow) rows.add(digitRow)
        rows.add(r1)
        rows.add(r2)
        rows.add(r3)
        rows.add(bottomRow(false, Lang.RU.displayName, showLangKey))
        return KeyboardLayout(
            id = "ru_${if (showLangKey) 1 else 0}_${if (showNumberRow) 1 else 0}",
            rows = rows.toTypedArray(),
            baseCharRowIndex = if (showNumberRow) 1 else 0,
        )
    }

    private fun buildTg(showLangKey: Boolean, showNumberRow: Boolean): KeyboardLayout {
        // Дополнительный верхний ряд для 6 специфических таджикских букв: набор быстрее,
        // чем долгое нажатие. Высота ряда как у остальных.
        val rTg = "ғӣқӯҳҷ".map { charKey(it, "", weight = 1f) }.toTypedArray()
        val r1 = "йцукенгшщзх".map { charKey(it, tgPopup(it)) }.toTypedArray()
        val r2 = "фывапролджэ".map { charKey(it, tgPopup(it)) }.toTypedArray()
        val r3 = ArrayList<Key>(11).apply {
            add(Key(KeyCodes.SHIFT, "", "", weight = 1.5f, type = KeyType.SHIFT))
            for (c in "ячсмитьбю") add(charKey(c, tgPopup(c)))
            add(Key(KeyCodes.BACKSPACE, "", "", weight = 1.5f, type = KeyType.BACKSPACE))
        }.toTypedArray()
        val rows = ArrayList<Array<Key>>(6)
        if (showNumberRow) rows.add(digitRow)
        rows.add(rTg)
        rows.add(r1)
        rows.add(r2)
        rows.add(r3)
        rows.add(bottomRow(false, Lang.TG.displayName, showLangKey))
        return KeyboardLayout(
            id = "tg_${if (showLangKey) 1 else 0}_${if (showNumberRow) 1 else 0}",
            rows = rows.toTypedArray(),
            baseCharRowIndex = if (showNumberRow) 2 else 1,
            hasExtraTopRow = true,
        )
    }

    private fun buildEn(showLangKey: Boolean, showNumberRow: Boolean): KeyboardLayout {
        val r1 = "qwertyuiop".map { charKey(it, enPopup(it)) }.toTypedArray()
        val r2 = "asdfghjkl".map { charKey(it, enPopup(it)) }.toTypedArray()
        val r3 = ArrayList<Key>(9).apply {
            add(Key(KeyCodes.SHIFT, "", "", weight = 1.5f, type = KeyType.SHIFT))
            for (c in "zxcvbnm") add(charKey(c, enPopup(c)))
            add(Key(KeyCodes.BACKSPACE, "", "", weight = 1.5f, type = KeyType.BACKSPACE))
        }.toTypedArray()
        val rows = ArrayList<Array<Key>>(5)
        if (showNumberRow) rows.add(digitRow)
        rows.add(r1)
        rows.add(r2)
        rows.add(r3)
        rows.add(bottomRow(false, Lang.EN.displayName, showLangKey))
        return KeyboardLayout(
            id = "en_${if (showLangKey) 1 else 0}_${if (showNumberRow) 1 else 0}",
            rows = rows.toTypedArray(),
            baseCharRowIndex = if (showNumberRow) 1 else 0,
        )
    }

    private fun buildSymbols1(lang: Lang, showLangKey: Boolean): KeyboardLayout {
        val currency = if (lang == Lang.EN) '$' else '₽'
        val alphaLabel = if (lang == Lang.EN) "ABC" else "АБВ"
        val r1 = digitRow
        val r2 = arrayOf('@', '#', currency, '_', '&', '-', '+', '(', ')', '/')
            .map { charKey(it) }.toTypedArray()
        val r3 = arrayOf(
            Key(KeyCodes.SYM_PAGE, "=\\<", "=\\<", weight = 1.5f, type = KeyType.SYM_PAGE),
            charKey('*'), charKey('"'), charKey('\''), charKey(':'),
            charKey(';'), charKey('!'), charKey('?'),
            Key(KeyCodes.BACKSPACE, "", "", weight = 1.5f, type = KeyType.BACKSPACE),
        )
        val b = bottomRow(true, lang.displayName, showLangKey)
        b[0] = b[0].copy(label = alphaLabel, shiftLabel = alphaLabel)
        return KeyboardLayout(
            id = "sym1_${lang.code}_${if (showLangKey) 1 else 0}",
            rows = arrayOf(r1, r2, r3, b),
        )
    }

    private fun buildSymbols2(lang: Lang, showLangKey: Boolean): KeyboardLayout {
        val alphaLabel = if (lang == Lang.EN) "ABC" else "АБВ"
        val r1 = arrayOf('~', '`', '|', '•', '√', 'π', '÷', '×', '¶', '∆').map { charKey(it) }.toTypedArray()
        val r2 = arrayOf('£', '€', '$', '¥', '^', '°', '=', '{', '}', '\\').map { charKey(it) }.toTypedArray()
        val r3 = arrayOf(
            Key(KeyCodes.SYM_PAGE, "?123", "?123", weight = 1.5f, type = KeyType.SYM_PAGE),
            charKey('©'), charKey('®'), charKey('™'), charKey('✓'),
            charKey('['), charKey(']'), charKey('<'), charKey('>'),
            Key(KeyCodes.BACKSPACE, "", "", weight = 1.5f, type = KeyType.BACKSPACE),
        )
        val b = bottomRow(true, lang.displayName, showLangKey)
        b[0] = b[0].copy(label = alphaLabel, shiftLabel = alphaLabel)
        return KeyboardLayout(
            id = "sym2_${lang.code}_${if (showLangKey) 1 else 0}",
            rows = arrayOf(r1, r2, r3, b),
        )
    }

    private val numberLayout: KeyboardLayout = KeyboardLayout(
        id = "number",
        rows = arrayOf(
            arrayOf(charKey('1'), charKey('2'), charKey('3'), charKey('-')),
            arrayOf(charKey('4'), charKey('5'), charKey('6'), charKey(' ')),
            arrayOf(charKey('7'), charKey('8'), charKey('9'), Key(KeyCodes.BACKSPACE, "", "", weight = 1f, type = KeyType.BACKSPACE)),
            arrayOf(charKey('*'), charKey('0'), charKey('.'), Key(KeyCodes.ENTER, "", "", weight = 1f, type = KeyType.ENTER)),
        ),
    )

    private val phoneLayout: KeyboardLayout = KeyboardLayout(
        id = "phone",
        rows = arrayOf(
            arrayOf(charKey('1'), charKey('2'), charKey('3'), charKey('-')),
            arrayOf(charKey('4'), charKey('5'), charKey('6'), charKey('+')),
            arrayOf(charKey('7'), charKey('8'), charKey('9'), Key(KeyCodes.BACKSPACE, "", "", weight = 1f, type = KeyType.BACKSPACE)),
            arrayOf(charKey('*'), charKey('0', popup = "+"), charKey('#'), Key(KeyCodes.ENTER, "", "", weight = 1f, type = KeyType.ENTER)),
        ),
    )

    private val alphaCache = arrayOfNulls<KeyboardLayout>(12)
    private val sym1Cache = arrayOfNulls<KeyboardLayout>(6)
    private val sym2Cache = arrayOfNulls<KeyboardLayout>(6)

    fun get(
        lang: Lang,
        mode: LayoutMode,
        showLangKey: Boolean,
        showNumberRow: Boolean,
    ): KeyboardLayout = when (mode) {
        LayoutMode.NUMBER -> numberLayout
        LayoutMode.PHONE -> phoneLayout
        LayoutMode.SYMBOLS_1 -> {
            val idx = lang.ordinal * 2 + if (showLangKey) 1 else 0
            sym1Cache[idx] ?: buildSymbols1(lang, showLangKey).also { sym1Cache[idx] = it }
        }
        LayoutMode.SYMBOLS_2 -> {
            val idx = lang.ordinal * 2 + if (showLangKey) 1 else 0
            sym2Cache[idx] ?: buildSymbols2(lang, showLangKey).also { sym2Cache[idx] = it }
        }
        LayoutMode.ALPHA -> {
            val idx = (lang.ordinal * 4) + (if (showLangKey) 2 else 0) + (if (showNumberRow) 1 else 0)
            alphaCache[idx] ?: when (lang) {
                Lang.RU -> buildRu(showLangKey, showNumberRow)
                Lang.TG -> buildTg(showLangKey, showNumberRow)
                Lang.EN -> buildEn(showLangKey, showNumberRow)
            }.also { alphaCache[idx] = it }
        }
    }
}
