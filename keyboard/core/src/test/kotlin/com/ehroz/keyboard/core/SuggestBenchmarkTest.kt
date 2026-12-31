package com.ehroz.keyboard.core

import com.ehroz.keyboard.core.autocorrect.EditorPolicy
import com.ehroz.keyboard.core.dict.DictionaryReader
import com.ehroz.keyboard.core.dict.UserDictionary
import com.ehroz.keyboard.core.geometry.ProximityMap
import com.ehroz.keyboard.core.layout.Lang
import com.ehroz.keyboard.core.layout.LayoutMode
import com.ehroz.keyboard.core.layout.Layouts
import com.ehroz.keyboard.core.suggest.Suggester
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Arrays
import java.util.Random

class SuggestBenchmarkTest {

    @Test
    fun benchmarkAllDictionaries() {
        val langs = listOf(Lang.RU to "абвгдеёжзийклмнопрстуфхцчшщъыьэюя", Lang.EN to "abcdefghijklmnopqrstuvwxyz", Lang.TG to "абвгдеёжзийклмнопрстуфхцчшщъыьэюяғӣқӯҳҷ")
        val suggester = Suggester()
        val ud = UserDictionary()
        val policy = EditorPolicy()
        val rng = Random(42)

        for ((lang, alphabet) in langs) {
            val file = File("../app/src/main/assets/dict/${lang.code}.dict")
            assertTrue("Missing ${file.path}", file.exists())

            val tLoad0 = System.nanoTime()
            val trie = file.inputStream().use { DictionaryReader.read(it) }
            val loadMs = (System.nanoTime() - tLoad0) / 1_000_000.0
            val estMb = trie.estimatedBytes() / (1024.0 * 1024.0)
            val prox = ProximityMap(Layouts.get(lang, LayoutMode.ALPHA, false, false))

            val seeds = when (lang) {
                Lang.RU -> listOf("привет", "спасибо", "хорошо", "сегодня", "работа", "человек", "время", "москва", "вопрос", "конечно", "понимаю", "думаю", "можно", "просто", "сейчас")
                Lang.EN -> listOf("hello", "thanks", "tomorrow", "people", "receive", "question", "working", "because", "always", "friend", "please", "before", "little", "number", "should")
                Lang.TG -> listOf("тоҷикистон", "душанбе", "салом", "китоб", "мактаб", "донишгоҳ", "фарҳанг", "забон", "зиндагинома", "барои", "давлат", "шаҳри", "ҷумҳурии", "марказ", "таърих")
            }

            // Warmup
            for (i in 0 until 100) {
                val q = mutate(seeds[i % seeds.size], alphabet, rng)
                suggester.suggest(i, q, q.size, trie, ud, prox, policy, true, false, emptySet())
            }

            val n = 2000
            val timesUs = LongArray(n)
            for (i in 0 until n) {
                val q = mutate(seeds[i % seeds.size], alphabet, rng)
                val t0 = System.nanoTime()
                suggester.suggest(i, q, q.size, trie, ud, prox, policy, true, false, emptySet())
                timesUs[i] = (System.nanoTime() - t0) / 1_000L
            }
            Arrays.sort(timesUs)
            val p50 = timesUs[(n - 1) * 50 / 100] / 1000.0
            val p95 = timesUs[(n - 1) * 95 / 100] / 1000.0
            val max = timesUs[n - 1] / 1000.0

            println(
                "[BENCH ${lang.code}] words=${trie.wordCount} nodes=${trie.size} " +
                    "estTrie=%.2fMB load=%.1fms | 2000 queries: p50=%.2fms p95=%.2fms max=%.2fms"
                        .format(estMb, loadMs, p50, p95, max)
            )
            assertTrue("${lang.code} p95=$p95 ms exceeded 50 ms target!", p95 < 50.0)
        }
    }

    private fun mutate(word: String, alphabet: String, rng: Random): CharArray {
        val sb = StringBuilder(word)
        when (rng.nextInt(4)) {
            0 -> if (sb.length >= 2) { // swap
                val i = rng.nextInt(sb.length - 1)
                val tmp = sb[i]; sb.setCharAt(i, sb[i + 1]); sb.setCharAt(i + 1, tmp)
            }
            1 -> { // substitute
                val i = rng.nextInt(sb.length)
                sb.setCharAt(i, alphabet[rng.nextInt(alphabet.length)])
            }
            2 -> if (sb.length > 3) { // delete
                sb.deleteCharAt(rng.nextInt(sb.length))
            }
            3 -> { // insert
                val i = rng.nextInt(sb.length + 1)
                sb.insert(i, alphabet[rng.nextInt(alphabet.length)])
            }
        }
        return sb.toString().toCharArray()
    }
}
