package com.ehroz.keyboard.core

import com.ehroz.keyboard.core.autocorrect.AutoCorrectPolicy
import com.ehroz.keyboard.core.autocorrect.EditorPolicy
import com.ehroz.keyboard.core.dict.DictionaryReader
import com.ehroz.keyboard.core.dict.StaticTrie
import com.ehroz.keyboard.core.dict.UserDictionary
import com.ehroz.keyboard.core.geometry.KeyGeometry
import com.ehroz.keyboard.core.geometry.ProximityMap
import com.ehroz.keyboard.core.input.InputController
import com.ehroz.keyboard.core.input.InputSink
import com.ehroz.keyboard.core.layout.EnterAction
import com.ehroz.keyboard.core.layout.KeyType
import com.ehroz.keyboard.core.layout.Lang
import com.ehroz.keyboard.core.layout.LayoutMode
import com.ehroz.keyboard.core.layout.Layouts
import com.ehroz.keyboard.core.suggest.SuggestResult
import com.ehroz.keyboard.core.suggest.Suggester
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.management.ManagementFactory

private class FakeSink : InputSink {
    val text = StringBuilder()
    var composingStart = -1
    var composingEnd = -1
    var nextCapsMode = 0
    var cursorMoves = 0

    override fun setComposing(text: CharSequence) {
        if (composingStart >= 0) {
            this.text.replace(composingStart, composingEnd, text.toString())
            composingEnd = composingStart + text.length
        } else {
            composingStart = this.text.length
            this.text.append(text)
            composingEnd = this.text.length
        }
    }

    override fun commit(text: CharSequence) {
        if (composingStart >= 0) {
            this.text.replace(composingStart, composingEnd, text.toString())
            composingStart = -1
            composingEnd = -1
        } else {
            this.text.append(text)
        }
    }

    override fun finishComposing() {
        composingStart = -1
        composingEnd = -1
    }

    override fun deleteBefore(count: Int) {
        val n = minOf(count, text.length)
        if (n > 0) text.setLength(text.length - n)
        composingStart = -1
        composingEnd = -1
    }

    override fun textBefore(count: Int): CharSequence {
        val start = (text.length - count).coerceAtLeast(0)
        return text.substring(start, text.length)
    }

    override fun capsMode(): Int = nextCapsMode
    override fun performEditorAction(action: EnterAction): Boolean = true
    override fun sendEnterKey() { text.append('\n') }
    override fun moveCursor(delta: Int) { cursorMoves += delta }
    override fun beginBatch() {}
    override fun endBatch() {}
}

class CoreTest {

    private fun assetDict(code: String): StaticTrie {
        val file = File("../app/src/main/assets/dict/$code.dict")
        assertTrue("Missing asset dict: ${file.absolutePath}", file.exists())
        return file.inputStream().use { DictionaryReader.read(it) }
    }

    @Test
    fun hitTestCentersEdgesAndRows() {
        val layout = Layouts.get(Lang.RU, LayoutMode.ALPHA, showLangKey = true, showNumberRow = false)
        val geom = KeyGeometry(layout, width = 1080f, height = 648f, topOffset = 120f, keyGapX = 12f, keyGapY = 18f, sidePadding = 8f)
        assertEquals(-1, geom.hitTest(500f, 50f)) // above strip
        assertEquals(-1, geom.hitTest(500f, 900f)) // below keyboard
        for (i in 0 until geom.keyCount) {
            val hit = geom.hitTest(geom.centerX[i], geom.centerY[i])
            assertEquals("Center miss at key $i (${layout.flatKeys[i].label})", i, hit)
        }
        // Check left/right edges inside row 0
        val leftHit = geom.hitTest(0f, geom.centerY[0])
        assertEquals(0, leftHit)
        val lastRow0 = geom.rowEnd[0] - 1
        val rightHit = geom.hitTest(1079f, geom.centerY[lastRow0])
        assertEquals(lastRow0, rightHit)
    }

    @Test
    fun zeroAllocHitTest() {
        val layout = Layouts.get(Lang.RU, LayoutMode.ALPHA, showLangKey = true, showNumberRow = false)
        val geom = KeyGeometry(layout, 1080f, 648f, 120f, 12f, 18f, 8f)
        val mx = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val tid = Thread.currentThread().id

        // Warmup
        var sinkVal = 0
        for (i in 0 until 10_000) {
            sinkVal += geom.hitTest((i * 37 % 1080).toFloat(), 130f + (i * 19 % 620).toFloat())
        }
        val before = mx.getThreadAllocatedBytes(tid)
        for (i in 0 until 10_000) {
            sinkVal += geom.hitTest((i * 37 % 1080).toFloat(), 130f + (i * 19 % 620).toFloat())
        }
        val after = mx.getThreadAllocatedBytes(tid)
        val delta = after - before
        println("zeroAllocHitTest: 10000 calls allocated $delta bytes (checksum=$sinkVal)")
        assertTrue("Expected <= 1024 bytes allocated, got $delta", delta <= 1024L)
    }

    @Test
    fun zeroAllocInputControllerWithNoAllocSink() {
        val sink = object : InputSink {
            var count = 0
            override fun setComposing(text: CharSequence) { count += text.length }
            override fun commit(text: CharSequence) { count += text.length }
            override fun finishComposing() {}
            override fun deleteBefore(count: Int) {}
            override fun textBefore(count: Int): CharSequence = ""
            override fun capsMode(): Int = 0
            override fun performEditorAction(action: EnterAction): Boolean = true
            override fun sendEnterKey() {}
            override fun moveCursor(delta: Int) {}
            override fun beginBatch() {}
            override fun endBatch() {}
        }
        val ud = UserDictionary()
        val ctrl = InputController(sink, ud)
        ctrl.startInput(EditorPolicy(), EnterAction.DONE)
        ctrl.suggestDispatcher = com.ehroz.keyboard.core.input.SuggestDispatcher { slot ->
            // no-op dispatcher: tests zero-alloc enqueue path
            if (slot.seq == -1) sink.count++
        }
        val mx = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val tid = Thread.currentThread().id

        // Warmup
        for (i in 0 until 2_000) {
            ctrl.onChar('а')
            if (i % 10 == 9) ctrl.onBackspace()
        }
        ctrl.startInput(EditorPolicy(), EnterAction.DONE)
        val before = mx.getThreadAllocatedBytes(tid)
        for (i in 0 until 10_000) {
            ctrl.onChar('а')
            if (i % 30 == 29) {
                for (j in 0 until 30) ctrl.onBackspace()
            }
        }
        val after = mx.getThreadAllocatedBytes(tid)
        val delta = after - before
        println("zeroAllocInputController: 10000 key events allocated $delta bytes (checksum=${sink.count})")
        assertTrue("Expected <= 1024 bytes allocated, got $delta", delta <= 1024L)
    }

    @Test
    fun dictRoundTripAndRealAssets() {
        val sample = mapOf("привет" to 200, "спасибо" to 190, "мир" to 150, "тоҷикистон" to 210, "hello" to 240)
        val baos = ByteArrayOutputStream()
        DictionaryReader.write(sample, baos)
        val trie = DictionaryReader.read(ByteArrayInputStream(baos.toByteArray()))
        assertEquals(sample.size, trie.wordCount)
        for ((w, f) in sample) {
            assertEquals("Freq mismatch for $w", f, trie.getFreq(w))
        }
        assertEquals(0, trie.getFreq("неизвестное"))

        val ru = assetDict("ru")
        val en = assetDict("en")
        val tg = assetDict("tg")
        assertTrue("ru wordCount=${ru.wordCount}", ru.wordCount > 40_000)
        assertTrue("en wordCount=${en.wordCount}", en.wordCount > 40_000)
        assertTrue("tg wordCount=${tg.wordCount}", tg.wordCount > 40_000)
        assertTrue(ru.contains("привет"))
        assertTrue(ru.contains("спасибо"))
        assertTrue(en.contains("the"))
        assertTrue(en.contains("receive"))
        assertTrue(tg.contains("тоҷикистон"))
        assertTrue(tg.contains("салом"))
    }

    @Test
    fun autocorrectFixesCommonTypos() {
        val suggester = Suggester()
        val ud = UserDictionary()
        val policy = EditorPolicy()

        val ru = assetDict("ru")
        val ruProx = ProximityMap(Layouts.get(Lang.RU, LayoutMode.ALPHA, false, false))
        assertEquals("привет", suggester.suggest(1, "привте".toCharArray(), 6, ru, ud, ruProx, policy, true, false, emptySet()).autoCorrectTo)
        assertEquals("спасибо", suggester.suggest(2, "спосибо".toCharArray(), 7, ru, ud, ruProx, policy, true, false, emptySet()).autoCorrectTo)

        val en = assetDict("en")
        val enProx = ProximityMap(Layouts.get(Lang.EN, LayoutMode.ALPHA, false, false))
        assertEquals("the", suggester.suggest(3, "teh".toCharArray(), 3, en, ud, enProx, policy, true, false, emptySet()).autoCorrectTo)
        assertEquals("receive", suggester.suggest(4, "recieve".toCharArray(), 7, en, ud, enProx, policy, true, false, emptySet()).autoCorrectTo)

        val tg = assetDict("tg")
        val tgProx = ProximityMap(Layouts.get(Lang.TG, LayoutMode.ALPHA, false, false))
        val tg1 = suggester.suggest(5, "киотб".toCharArray(), 5, tg, ud, tgProx, policy, true, false, emptySet())
        val tg2 = suggester.suggest(6, "дуашнбе".toCharArray(), 7, tg, ud, tgProx, policy, true, false, emptySet())
        assertEquals("китоб", tg1.autoCorrectTo)
        assertEquals("душанбе", tg2.autoCorrectTo)
    }

    @Test
    fun autocorrectExclusions() {
        val ru = assetDict("ru")
        val ud = UserDictionary()
        ud.addUserWord("привте")
        val normal = EditorPolicy()

        assertFalse(AutoCorrectPolicy.shouldAutoCorrect("test@mail.ru", "тест", 0.9f, 0.55f, false, normal, true, ru, UserDictionary(), emptySet()))
        assertFalse(AutoCorrectPolicy.shouldAutoCorrect("https://site.tj", "сайт", 0.9f, 0.55f, false, normal, true, ru, UserDictionary(), emptySet()))
        assertFalse(AutoCorrectPolicy.shouldAutoCorrect("user123", "user", 0.9f, 0.55f, false, normal, true, ru, UserDictionary(), emptySet()))
        assertFalse(AutoCorrectPolicy.shouldAutoCorrect("Иванов", "иван", 0.9f, 0.55f, false, normal, true, ru, UserDictionary(), emptySet()))
        assertFalse(AutoCorrectPolicy.shouldAutoCorrect("привте", "привет", 0.9f, 0.55f, false, normal, true, ru, ud, emptySet()))
        assertFalse(AutoCorrectPolicy.shouldAutoCorrect("привте", "привет", 0.9f, 0.55f, false, EditorPolicy(isPassword = true), true, ru, UserDictionary(), emptySet()))
        assertFalse(AutoCorrectPolicy.shouldAutoCorrect("НАТО", "надо", 0.9f, 0.55f, false, normal, true, ru, UserDictionary(), emptySet()))
    }

    @Test
    fun undoRestoresOriginalAndBlocksAfterTwoCancels() {
        val sink = FakeSink()
        val ud = UserDictionary()
        val ctrl = InputController(sink, ud)
        val ru = assetDict("ru")
        ctrl.activeTrie = ru
        val suggester = Suggester()
        val ruProx = ProximityMap(Layouts.get(Lang.RU, LayoutMode.ALPHA, false, false))
        ctrl.suggestDispatcher = com.ehroz.keyboard.core.input.SuggestDispatcher { slot ->
            val r = suggester.suggest(slot.seq, slot.chars, slot.len, ru, ud, ruProx, ctrl.editorPolicy, true, slot.atSentenceStart, emptySet())
            ctrl.applySuggestResult(r)
        }

        // 1-я отмена
        ctrl.startInput(EditorPolicy(), EnterAction.DONE)
        for (c in "привте") ctrl.onChar(c)
        ctrl.onSpace()
        assertEquals("привет ", sink.text.toString())
        ctrl.onBackspace()
        assertEquals("привте ", sink.text.toString())
        assertEquals(1, ud.getUndoCount("привте", "привет"))
        assertFalse(ud.isCorrectionBlocked("привте", "привет"))

        // В новой сессии снова исправляется (пока 1 отмена), отменяем второй раз — блокируется навсегда.
        sink.text.setLength(0)
        ctrl.startInput(EditorPolicy(), EnterAction.DONE, clearSessionCancellations = true)
        for (c in "привте") ctrl.onChar(c)
        ctrl.onSpace()
        assertEquals("привет ", sink.text.toString())
        ctrl.onBackspace()
        assertEquals("привте ", sink.text.toString())
        assertTrue(ud.isCorrectionBlocked("привте", "привет"))

        // 3-й раз уже НЕ исправляется даже в новой сессии.
        sink.text.setLength(0)
        ctrl.startInput(EditorPolicy(), EnterAction.DONE, clearSessionCancellations = true)
        for (c in "привте") ctrl.onChar(c)
        ctrl.onSpace()
        assertEquals("привте ", sink.text.toString())
    }

    @Test
    fun learningThresholdAndPasswordFlag() {
        val sink = FakeSink()
        val ud = UserDictionary()
        val ctrl = InputController(sink, ud)
        ctrl.activeTrie = StaticTrie.EMPTY

        // В пароле не учится
        ctrl.startInput(EditorPolicy(isPassword = true), EnterAction.DONE)
        repeat(3) {
            for (c in "secretword") ctrl.onChar(c)
            ctrl.onSpace()
        }
        assertFalse(ud.contains("secretword"))

        // При IME_FLAG_NO_PERSONALIZED_LEARNING не учится
        ctrl.startInput(EditorPolicy(noPersonalizedLearning = true), EnterAction.DONE)
        repeat(3) {
            for (c in "privatemsg") ctrl.onChar(c)
            ctrl.onSpace()
        }
        assertFalse(ud.contains("privatemsg"))

        // В обычном поле запоминается после 2 вводов
        ctrl.startInput(EditorPolicy(), EnterAction.DONE)
        for (c in "душанбинка") ctrl.onChar(c)
        ctrl.onSpace()
        assertFalse(ud.contains("душанбинка"))
        for (c in "душанбинка") ctrl.onChar(c)
        ctrl.onSpace()
        assertTrue(ud.contains("душанбинка"))
    }

    @Test
    fun userDictTsvRoundTripMerge() {
        val d1 = UserDictionary()
        d1.addUserWord("бародар")
        d1.recordUndo("привте", "привет")
        d1.recordUndo("привте", "привет")
        val tsv = d1.toTsv()
        assertTrue(tsv.startsWith(UserDictionary.TSV_HEADER))

        val d2 = UserDictionary()
        d2.addUserWord("саломат")
        val merged = d2.fromTsv(tsv)
        assertEquals(1, merged)
        assertTrue(d2.contains("саломат"))
        assertTrue(d2.contains("бародар"))
        assertTrue(d2.isCorrectionBlocked("привте", "привет"))
    }

    @Test
    fun staleSuggestResultIsIgnored() {
        val sink = FakeSink()
        val ud = UserDictionary()
        val ctrl = InputController(sink, ud)
        ctrl.startInput(EditorPolicy(), EnterAction.DONE)
        ctrl.onChar('п')
        ctrl.onChar('р')
        val stale = SuggestResult(
            seq = 1,
            typed = "п",
            suggestions = arrayOf("папа", "", ""),
            displayLabels = arrayOf("папа", "", ""),
            autoCorrectTo = "папа",
            autoCorrectConfidence = 0.99f,
            typedIsValid = false,
            boldIndex = 0,
            isQuotedTypedIndex = -1,
        )
        assertFalse(ctrl.applySuggestResult(stale))
        assertEquals("", ctrl.latestResult.typed)
    }

    @Test
    fun tgLayoutHasExtraTopRow() {
        val tg = Layouts.get(Lang.TG, LayoutMode.ALPHA, showLangKey = true, showNumberRow = false)
        assertTrue(tg.hasExtraTopRow)
        assertEquals(5, tg.rowCount)
        assertEquals("ғӣқӯҳҷ", tg.rows[0].joinToString("") { it.label })
        assertNotNull(tg.flatKeys.firstOrNull { it.type == KeyType.LANG })
    }
}
