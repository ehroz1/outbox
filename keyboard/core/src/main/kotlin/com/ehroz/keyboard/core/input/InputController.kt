package com.ehroz.keyboard.core.input

import com.ehroz.keyboard.core.autocorrect.EditorPolicy
import com.ehroz.keyboard.core.dict.StaticTrie
import com.ehroz.keyboard.core.dict.UserDictionary
import com.ehroz.keyboard.core.layout.EnterAction
import com.ehroz.keyboard.core.layout.KeyCodes
import com.ehroz.keyboard.core.layout.ShiftState
import com.ehroz.keyboard.core.suggest.SuggestResult

/**
 * Абстракция над InputConnection для тестируемости :core на чистой JVM.
 */
interface InputSink {
    fun setComposing(text: CharSequence)
    fun commit(text: CharSequence)
    fun finishComposing()
    fun deleteBefore(count: Int)
    fun textBefore(count: Int): CharSequence
    fun capsMode(): Int
    fun performEditorAction(action: EnterAction): Boolean
    fun sendEnterKey()
    fun moveCursor(delta: Int)
    fun beginBatch()
    fun endBatch()
}

/**
 * Слот в кольце из 4 предварительно выделенных буферов для неблокирующей очереди подсказок.
 */
class SuggestSlot(val index: Int, maxLen: Int = 64) {
    val chars = CharArray(maxLen)
    var len: Int = 0
    var seq: Int = 0
    var atSentenceStart: Boolean = false
    @Volatile var cancelled: Boolean = false
    var runnable: Runnable? = null
}

/**
 * Интерфейс отправки задачи расчёта подсказок в фоновый поток.
 */
fun interface SuggestDispatcher {
    fun dispatch(slot: SuggestSlot)
}

/**
 * Основной контроллер ввода: составное слово, shift, двойной пробел, автозамена с отменой,
 * обучение, курсор свайпом по пробелу и неблокирующая очередь подсказок.
 */
class InputController(
    private val sink: InputSink,
    private val userDict: UserDictionary,
) {
    private val composing = StringBuilder(64)
    private var shiftState: ShiftState = ShiftState.OFF
    private var lastShiftTapMs: Long = 0L
    private var lastSpaceTapMs: Long = 0L
    private var doubleSpacePending: Boolean = false
    private var wordAtSentenceStart: Boolean = false

    // Состояние отмены автозамены (сбрасывается при любом другом вводе или сдвиге курсора).
    private var undoOrig: String? = null
    private var undoCorr: String? = null
    private var undoSep: String? = null
    private val sessionCancelledPairs = HashSet<String>()

    // Кэш состояния поля и настроек.
    var editorPolicy: EditorPolicy = EditorPolicy()
        private set
    var enterAction: EnterAction = EnterAction.NEWLINE
        private set
    var autoCorrectEnabled: Boolean = true
    var suggestionsEnabled: Boolean = true
    var autoCapEnabled: Boolean = true
    var doubleSpacePeriodEnabled: Boolean = true
    var learningEnabled: Boolean = true
    @Volatile var activeTrie: StaticTrie = StaticTrie.EMPTY

    // Очередь подсказок: кольцо из 4 слотов без аллокаций на горячем пути.
    val suggestSlots = Array(4) { SuggestSlot(it) }
    private var nextSlotIdx = 0
    @Volatile private var currentSeq = 0
    var latestResult: SuggestResult = SuggestResult.EMPTY
        private set
    var suggestDispatcher: SuggestDispatcher? = null
    var onStateChanged: (() -> Unit)? = null

    // Временный переиспользуемый буфер для одиночного символа (без String.valueOf на горячем пути).
    private val singleCharBuf = StringBuilder(2)
    private var spaceSwipeAccumPx: Float = 0f

    // Флаг, чтобы не звать IPC capsMode на каждую букву — только при начале нового слова.
    private var capsModeCheckedForWord: Boolean = false

    fun getShiftState(): ShiftState = shiftState

    fun hasComposingWord(): Boolean = composing.length > 0

    fun currentComposing(): CharSequence = composing

    fun startInput(policy: EditorPolicy, action: EnterAction, clearSessionCancellations: Boolean = true) {
        editorPolicy = policy
        enterAction = action
        composing.setLength(0)
        clearUndoState()
        latestResult = SuggestResult.EMPTY
        currentSeq++
        doubleSpacePending = false
        capsModeCheckedForWord = false
        if (clearSessionCancellations) sessionCancelledPairs.clear()
        refreshAutoShift()
    }

    fun onExternalSelectionChange() {
        if (composing.length > 0) {
            composing.setLength(0)
            currentSeq++
            latestResult = SuggestResult.EMPTY
            requestSuggest()
        }
        clearUndoState()
        capsModeCheckedForWord = false
        refreshAutoShift()
    }

    fun refreshAutoShift() {
        if (shiftState == ShiftState.LOCK) return
        if (autoCapEnabled && editorPolicy.autoCapChars) {
            shiftState = ShiftState.LOCK
        } else if (autoCapEnabled && (editorPolicy.autoCapSentences || editorPolicy.autoCapWords) && composing.length == 0) {
            val mode = sink.capsMode()
            shiftState = if (mode != 0) ShiftState.ONCE else ShiftState.OFF
        } else if (shiftState == ShiftState.ONCE && composing.length == 0) {
            shiftState = ShiftState.OFF
        }
    }

    fun onKey(code: Int, nowMs: Long = System.currentTimeMillis()) {
        when (code) {
            KeyCodes.SHIFT -> onShiftTap(nowMs)
            KeyCodes.BACKSPACE -> onBackspace()
            KeyCodes.SPACE -> onSpace(nowMs)
            KeyCodes.ENTER -> onEnter()
            else -> if (code > 0) onChar(code.toChar())
        }
    }

    fun onShiftTap(nowMs: Long = System.currentTimeMillis()) {
        val dt = nowMs - lastShiftTapMs
        lastShiftTapMs = nowMs
        shiftState = when (shiftState) {
            ShiftState.OFF -> ShiftState.ONCE
            ShiftState.ONCE -> if (dt in 1..DOUBLE_TAP_MS) ShiftState.LOCK else ShiftState.OFF
            ShiftState.LOCK -> ShiftState.OFF
        }
        onStateChanged?.invoke()
    }

    fun onChar(rawChar: Char) {
        doubleSpacePending = false
        clearUndoState()
        val ch = when (shiftState) {
            ShiftState.OFF -> rawChar
            ShiftState.ONCE -> {
                shiftState = ShiftState.OFF
                rawChar.uppercaseChar()
            }
            ShiftState.LOCK -> rawChar.uppercaseChar()
        }
        if (isWordChar(ch) && editorPolicy.suggestionsAllowed) {
            if (composing.length == 0) {
                wordAtSentenceStart = if (!capsModeCheckedForWord) {
                    capsModeCheckedForWord = true
                    ch.isUpperCase() && (editorPolicy.autoCapSentences && sink.capsMode() != 0)
                } else {
                    false
                }
            }
            composing.append(ch)
            sink.setComposing(composing)
            requestSuggest()
        } else {
            // Разделитель или символ (либо поле без подсказок, например пароль).
            if (composing.length > 0) {
                commitComposingWithOptionalAutoCorrect(sepString(ch))
            } else {
                singleCharBuf.setLength(0)
                singleCharBuf.append(ch)
                sink.commit(singleCharBuf)
            }
            capsModeCheckedForWord = false
            if (ch == '.' || ch == '!' || ch == '?' || ch == '\n') {
                refreshAutoShift()
            }
        }
    }

    fun onSpace(nowMs: Long = System.currentTimeMillis()) {
        if (composing.length > 0) {
            clearUndoState()
            commitComposingWithOptionalAutoCorrect(" ")
            doubleSpacePending = doubleSpacePeriodEnabled
            lastSpaceTapMs = nowMs
            capsModeCheckedForWord = false
            refreshAutoShift()
            return
        }
        clearUndoState()
        val dt = nowMs - lastSpaceTapMs
        if (doubleSpacePeriodEnabled && doubleSpacePending && dt in 1..DOUBLE_SPACE_MS) {
            val before = sink.textBefore(2)
            if (before.length == 2 && before[1] == ' ' && before[0].isLetterOrDigit()) {
                sink.beginBatch()
                sink.deleteBefore(1)
                sink.commit(". ")
                sink.endBatch()
                doubleSpacePending = false
                lastSpaceTapMs = 0L
                capsModeCheckedForWord = false
                refreshAutoShift()
                return
            }
        }
        singleCharBuf.setLength(0)
        singleCharBuf.append(' ')
        sink.commit(singleCharBuf)
        doubleSpacePending = doubleSpacePeriodEnabled
        lastSpaceTapMs = nowMs
        capsModeCheckedForWord = false
        refreshAutoShift()
    }

    fun onEnter() {
        doubleSpacePending = false
        clearUndoState()
        if (composing.length > 0) {
            commitComposingWithOptionalAutoCorrect("")
        }
        if (enterAction == EnterAction.NEWLINE || editorPolicy.multiLine) {
            sink.sendEnterKey()
        } else if (!sink.performEditorAction(enterAction)) {
            sink.sendEnterKey()
        }
        capsModeCheckedForWord = false
        refreshAutoShift()
    }

    fun onBackspace() {
        doubleSpacePending = false
        // 1. Если есть составное слово — удаляем последний символ без IPC.
        if (composing.length > 0) {
            clearUndoState()
            composing.setLength(composing.length - 1)
            if (composing.length > 0) {
                sink.setComposing(composing)
                requestSuggest()
            } else {
                sink.setComposing("")
                sink.finishComposing()
                currentSeq++
                latestResult = SuggestResult.EMPTY
                capsModeCheckedForWord = false
                refreshAutoShift()
                onStateChanged?.invoke()
            }
            return
        }

        // 2. Проверяем отмену автозамены (Backspace сразу после автозамены).
        val orig = undoOrig
        val corr = undoCorr
        val sep = undoSep
        if (orig != null && corr != null && sep != null) {
            val expectedLen = corr.length + sep.length
            val before = sink.textBefore(expectedLen)
            if (before.length == expectedLen && endsWith(before, corr, sep)) {
                sink.beginBatch()
                sink.deleteBefore(expectedLen)
                sink.commit(orig + sep)
                sink.endBatch()
                userDict.recordUndo(orig, corr)
                sessionCancelledPairs.add(UserDictionary.pairKey(orig, corr))
                clearUndoState()
                capsModeCheckedForWord = false
                onStateChanged?.invoke()
                return
            }
            clearUndoState()
        }

        // 3. Обычное удаление.
        sink.deleteBefore(1)
        capsModeCheckedForWord = false
        refreshAutoShift()
    }

    /** Выбор подсказки из верхней полосы (индекс 0..2). */
    fun pickSuggestion(index: Int) {
        val res = latestResult
        if (index < 0 || index >= 3) return
        val word = res.suggestions[index]
        if (word.isEmpty()) return

        clearUndoState()
        doubleSpacePending = false
        if (index == res.isQuotedTypedIndex && composing.length > 0) {
            // Пользователь явно подтвердил введённое слово — запоминаем его.
            val typed = composing.toString()
            if (learningEnabled && editorPolicy.learningAllowed) {
                userDict.confirmTypedWord(typed)
            }
            composing.setLength(0)
            sink.beginBatch()
            sink.commit("$typed ")
            sink.endBatch()
        } else {
            composing.setLength(0)
            sink.beginBatch()
            sink.commit("$word ")
            sink.endBatch()
        }
        currentSeq++
        latestResult = SuggestResult.EMPTY
        capsModeCheckedForWord = false
        refreshAutoShift()
        onStateChanged?.invoke()
    }

    /** Применение результата от фонового потока. Игнорируется, если seq устарел. */
    fun applySuggestResult(result: SuggestResult): Boolean {
        if (result.seq != currentSeq) return false
        latestResult = result
        onStateChanged?.invoke()
        return true
    }

    fun onSpaceSwipeStart() {
        spaceSwipeAccumPx = 0f
    }

    fun onSpaceSwipeDelta(dxPx: Float, stepPx: Float): Boolean {
        if (stepPx <= 0f) return false
        spaceSwipeAccumPx += dxPx
        var moved = false
        while (spaceSwipeAccumPx >= stepPx) {
            spaceSwipeAccumPx -= stepPx
            if (composing.length > 0) {
                sink.finishComposing()
                composing.setLength(0)
                currentSeq++
                latestResult = SuggestResult.EMPTY
            }
            clearUndoState()
            sink.moveCursor(1)
            moved = true
        }
        while (spaceSwipeAccumPx <= -stepPx) {
            spaceSwipeAccumPx += stepPx
            if (composing.length > 0) {
                sink.finishComposing()
                composing.setLength(0)
                currentSeq++
                latestResult = SuggestResult.EMPTY
            }
            clearUndoState()
            sink.moveCursor(-1)
            moved = true
        }
        return moved
    }

    fun commitTextDirect(text: CharSequence) {
        doubleSpacePending = false
        clearUndoState()
        if (composing.length > 0) {
            sink.finishComposing()
            composing.setLength(0)
            currentSeq++
            latestResult = SuggestResult.EMPTY
        }
        sink.commit(text)
        capsModeCheckedForWord = false
        refreshAutoShift()
    }

    private fun commitComposingWithOptionalAutoCorrect(sep: String) {
        val typed = composing.toString()
        val res = latestResult
        // Автозамена срабатывает ТОЛЬКО если готовый результат относится к текущему слову (seq совпадает).
        val corr = if (
            autoCorrectEnabled &&
            editorPolicy.autoCorrectAllowedForField &&
            res.seq == currentSeq &&
            res.typed == typed &&
            res.autoCorrectTo != null &&
            !sessionCancelledPairs.contains(UserDictionary.pairKey(typed, res.autoCorrectTo))
        ) {
            res.autoCorrectTo
        } else {
            null
        }

        composing.setLength(0)
        currentSeq++
        latestResult = SuggestResult.EMPTY

        if (corr != null) {
            sink.beginBatch()
            sink.commit(corr + sep)
            sink.endBatch()
            undoOrig = typed
            undoCorr = corr
            undoSep = sep
        } else {
            sink.beginBatch()
            if (sep.isEmpty()) sink.commit(typed) else sink.commit(typed + sep)
            sink.endBatch()
            clearUndoState()
            // Обучение: только если разрешено и слова ещё нет в основном словаре.
            if (learningEnabled && editorPolicy.learningAllowed && typed.length >= 2) {
                val lower = typed.lowercase()
                if (!activeTrie.contains(lower) && !looksSkippableForLearning(typed)) {
                    userDict.recordTypedWord(lower)
                }
            }
        }
        onStateChanged?.invoke()
    }

    private fun requestSuggest() {
        val seq = ++currentSeq
        if (!suggestionsEnabled || !editorPolicy.suggestionsAllowed || composing.length == 0) {
            latestResult = SuggestResult.EMPTY
            return
        }
        val dispatcher = suggestDispatcher ?: return
        val slot = suggestSlots[nextSlotIdx]
        nextSlotIdx = (nextSlotIdx + 1) and 3
        val len = minOf(composing.length, slot.chars.size)
        for (i in 0 until len) slot.chars[i] = composing[i]
        slot.len = len
        slot.seq = seq
        slot.atSentenceStart = wordAtSentenceStart
        slot.cancelled = false
        dispatcher.dispatch(slot)
    }

    private fun clearUndoState() {
        undoOrig = null
        undoCorr = null
        undoSep = null
    }

    private fun endsWith(text: CharSequence, corr: String, sep: String): Boolean {
        val cLen = corr.length
        for (i in 0 until cLen) {
            if (text[i] != corr[i]) return false
        }
        for (i in 0 until sep.length) {
            if (text[cLen + i] != sep[i]) return false
        }
        return true
    }

    private fun isWordChar(c: Char): Boolean {
        return c.isLetter() || c == '\''
    }

    private fun sepString(ch: Char): String = when (ch) {
        ' ' -> " "
        '.' -> "."
        ',' -> ","
        '!' -> "!"
        '?' -> "?"
        ';' -> ";"
        ':' -> ":"
        '-' -> "-"
        '(' -> "("
        ')' -> ")"
        '"' -> "\""
        '\'' -> "'"
        '\n' -> "\n"
        else -> ch.toString()
    }

    private fun looksSkippableForLearning(word: String): Boolean {
        for (i in 0 until word.length) {
            val c = word[i]
            if (c.isDigit() || c == '@' || c == '_' || c == '/' || c == ':') return true
        }
        return false
    }

    companion object {
        const val DOUBLE_TAP_MS = 350L
        const val DOUBLE_SPACE_MS = 500L
    }
}
