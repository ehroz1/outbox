package com.ehroz.keyboard.ime

import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.text.TextPaint
import android.text.TextUtils
import com.ehroz.keyboard.core.autocorrect.EditorPolicy
import com.ehroz.keyboard.core.dict.StaticTrie
import com.ehroz.keyboard.core.dict.UserDictionary
import com.ehroz.keyboard.core.geometry.ProximityMap
import com.ehroz.keyboard.core.input.SuggestSlot
import com.ehroz.keyboard.core.suggest.SuggestResult
import com.ehroz.keyboard.core.suggest.Suggester
import com.ehroz.keyboard.core.suggest.TextFitter

/**
 * Фоновый поток расчёта подсказок (kbd-suggest) с собственным TextPaint для обрезки подписей.
 * Главный поток не считает подсказки и не измеряет ширину текста для них.
 */
class SuggestThread(
    private val userDict: UserDictionary,
    private val perf: PerfMonitor,
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
    private val onResult: (SuggestResult) -> Unit,
) {
    private val thread = HandlerThread("kbd-suggest", Thread.NORM_PRIORITY - 1).apply { start() }
    private val handler = Handler(thread.looper)
    private val suggester = Suggester()

    // TextPaint живёт ТОЛЬКО в фоновом потоке kbd-suggest.
    private val fitPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val fitBoldPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
    }
    private val fitter = TextFitter { text, maxWidthPx, isBold ->
        val p = if (isBold) fitBoldPaint else fitPaint
        TextUtils.ellipsize(text, p, maxWidthPx, TextUtils.TruncateAt.END).toString()
    }

    @Volatile var trie: StaticTrie = StaticTrie.EMPTY
    @Volatile var proximity: ProximityMap? = null
    @Volatile var editorPolicy: EditorPolicy = EditorPolicy()
    @Volatile var autoCorrectEnabled: Boolean = true
    @Volatile var slotWidthPx: Float = 0f
    @Volatile var textSizePx: Float = 42f
        set(value) {
            field = value
            fitPaint.textSize = value
            fitBoldPaint.textSize = value
        }
    @Volatile var sessionCancelledSnapshot: Set<String> = emptySet()

    fun attachSlots(slots: Array<SuggestSlot>) {
        for (i in slots.indices) {
            val slot = slots[i]
            slot.runnable = Runnable {
                if (slot.cancelled) return@Runnable
                val qNs = perf.markSuggestQueued()
                val res = suggester.suggest(
                    seq = slot.seq,
                    typedChars = slot.chars,
                    typedLen = slot.len,
                    trie = trie,
                    userDict = userDict,
                    proximity = proximity,
                    editorPolicy = editorPolicy,
                    autoCorrectEnabled = autoCorrectEnabled,
                    atSentenceStart = slot.atSentenceStart,
                    sessionCancelledPairs = sessionCancelledSnapshot,
                    textFitter = fitter,
                    slotWidthPx = slotWidthPx,
                )
                if (slot.cancelled) return@Runnable
                mainHandler.post {
                    onResult(res)
                    perf.recordSuggestApplied(qNs)
                }
            }
        }
    }

    fun dispatch(slot: SuggestSlot) {
        val r = slot.runnable ?: return
        handler.removeCallbacks(r)
        handler.post(r)
    }

    fun quit() {
        thread.quitSafely()
    }
}
