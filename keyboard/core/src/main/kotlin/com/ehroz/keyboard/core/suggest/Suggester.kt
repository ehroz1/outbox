package com.ehroz.keyboard.core.suggest

import com.ehroz.keyboard.core.autocorrect.AutoCorrectPolicy
import com.ehroz.keyboard.core.autocorrect.EditorPolicy
import com.ehroz.keyboard.core.dict.StaticTrie
import com.ehroz.keyboard.core.dict.UserDictionary
import com.ehroz.keyboard.core.geometry.ProximityMap

fun interface TextFitter {
    fun fit(text: String, maxWidthPx: Float, isBold: Boolean): String
}

/**
 * Результат расчёта подсказок для слова.
 * suggestions — всегда массив длины 3 (пустая строка = слот пуст).
 * displayLabels — заранее обрезанные под ширину слота подписи (вычисляются в фоновом потоке).
 */
class SuggestResult(
    val seq: Int,
    val typed: String,
    val suggestions: Array<String>,
    val displayLabels: Array<String>,
    val autoCorrectTo: String?,
    val autoCorrectConfidence: Float,
    val typedIsValid: Boolean,
    val boldIndex: Int,
    val isQuotedTypedIndex: Int,
) {
    companion object {
        val EMPTY = SuggestResult(
            seq = 0,
            typed = "",
            suggestions = arrayOf("", "", ""),
            displayLabels = arrayOf("", "", ""),
            autoCorrectTo = null,
            autoCorrectConfidence = 0f,
            typedIsValid = true,
            boldIndex = -1,
            isQuotedTypedIndex = -1,
        )
    }
}

/**
 * Поисковик подсказок и автоисправлений по компактному StaticTrie + UserDictionary.
 * Использует переиспользуемые массивы для DP — предназначен для одного фонового потока (kbd-suggest).
 */
class Suggester(
    private val nodeLimit: Int = 200_000,
    private val minAutoCorrectConfidence: Float = 0.55f,
) {
    private val maxWordLen = 32
    private val maxDepth = 36
    private val dp = Array(maxDepth + 1) { FloatArray(maxWordLen + 1) }
    private val wordBuf = CharArray(maxDepth + 1)
    private val queryBuf = CharArray(maxWordLen)
    private var queryLen = 0
    private var visitedNodes = 0
    private var currentMaxDist = 1f
    private var activeTrie: StaticTrie = StaticTrie.EMPTY
    private var activeProximity: ProximityMap? = null

    private val maxCandidates = 24
    private val candWords = arrayOfNulls<String>(maxCandidates)
    private val candScores = FloatArray(maxCandidates)
    private val candCosts = FloatArray(maxCandidates)
    private val candFreqs = IntArray(maxCandidates)
    private var candCount = 0

    // Префиксные дополнения
    private val maxPrefixCands = 12
    private val prefWords = arrayOfNulls<String>(maxPrefixCands)
    private val prefFreqs = IntArray(maxPrefixCands)
    private var prefCount = 0

    private val userMatches = ArrayList<UserDictionary.Entry>(16)

    fun suggest(
        seq: Int,
        typedChars: CharArray,
        typedLen: Int,
        trie: StaticTrie,
        userDict: UserDictionary,
        proximity: ProximityMap?,
        editorPolicy: EditorPolicy,
        autoCorrectEnabled: Boolean,
        atSentenceStart: Boolean,
        sessionCancelledPairs: Set<String>,
        textFitter: TextFitter? = null,
        slotWidthPx: Float = 0f,
    ): SuggestResult {
        if (typedLen <= 0 || !editorPolicy.suggestionsAllowed) {
            return SuggestResult(
                seq = seq,
                typed = "",
                suggestions = arrayOf("", "", ""),
                displayLabels = arrayOf("", "", ""),
                autoCorrectTo = null,
                autoCorrectConfidence = 0f,
                typedIsValid = true,
                boldIndex = -1,
                isQuotedTypedIndex = -1,
            )
        }

        val typed = String(typedChars, 0, typedLen)
        val qLen = minOf(typedLen, maxWordLen)
        for (i in 0 until qLen) queryBuf[i] = typedChars[i].lowercaseChar()
        queryLen = qLen
        val lower = String(queryBuf, 0, qLen)

        val mainFreq = trie.getFreq(lower, qLen)
        val userEntry = userDict.getEntry(lower)
        val typedIsValid = mainFreq > 0 || userEntry != null

        activeTrie = trie
        activeProximity = proximity
        candCount = 0
        prefCount = 0
        visitedNodes = 0

        // 1. Быстрые префиксные дополнения из основного словаря (exact prefix).
        collectPrefixFromTrie(trie, qLen)

        // 2. Поиск похожих слов (Дамерау–Левенштейн) по trie.
        if (qLen >= 2 && trie.size > 1) {
            // Сначала быстрый проход с порогом 1.0 (хватает для большинства опечаток: вставка/удаление/перестановка/замена).
            currentMaxDist = 1.05f
            initDpRoot()
            dfsFuzzy(0, 0)

            // Если длина > 4 и уверенного совпадения нет (и исходное слово невалидно), расширяем до 2.0.
            if (qLen > 4 && !typedIsValid && !hasStrongFuzzyMatch() && visitedNodes < nodeLimit) {
                currentMaxDist = 2.05f
                visitedNodes = 0
                initDpRoot()
                dfsFuzzy(0, 0)
            }
        }

        // 3. Добавляем совпадения из личного словаря (с бонусом).
        userMatches.clear()
        userDict.collectPrefixMatches(lower, 8, userMatches)
        for (i in userMatches.indices) {
            val e = userMatches[i]
            val cost = if (e.word == lower) 0f else 0.15f
            val score = scoreOf(e.freq + 40, cost)
            insertCandidate(e.word, score, cost, e.freq)
        }

        // 4. Добавляем префиксные дополнения, если это не само слово.
        for (i in 0 until prefCount) {
            val w = prefWords[i] ?: continue
            if (w == lower) continue
            val f = prefFreqs[i]
            // Чем длиннее хвост дописывания, тем чуть ниже бонус.
            val lenDiff = (w.length - qLen).coerceAtLeast(1)
            val pseudoCost = 0.35f + lenDiff * 0.08f
            insertCandidate(w, scoreOf(f, pseudoCost), pseudoCost, f)
        }

        // 5. Выбираем лучшего кандидата на автозамену (не равного введённому слову).
        var bestCorrLower: String? = null
        var bestCorrCost = Float.MAX_VALUE
        var bestCorrFreq = 0
        var bestCorrScore = Float.NEGATIVE_INFINITY
        for (i in 0 until candCount) {
            val w = candWords[i] ?: continue
            if (w == lower) continue
            // Для автозамены не используем длинные префиксные дописывания как исправление (только если невалидное слово и distance).
            if (candCosts[i] < 0f) continue
            // Различаем чистое дописывание по префиксу (w.startsWith(lower) && w.length - lower.length > 2)
            if (w.startsWith(lower) && w.length - lower.length > 2) continue
            if (candScores[i] > bestCorrScore) {
                bestCorrScore = candScores[i]
                bestCorrLower = w
                bestCorrCost = candCosts[i]
                bestCorrFreq = candFreqs[i]
            }
        }

        val confidence = if (bestCorrLower == null) 0f else computeConfidence(bestCorrCost, bestCorrFreq, typedIsValid)
        val bestCorrCased = if (bestCorrLower != null) applyCase(typed, bestCorrLower) else null

        val doAutoCorrect = AutoCorrectPolicy.shouldAutoCorrect(
            typed = typed,
            candidate = bestCorrCased,
            confidence = confidence,
            minConfidence = minAutoCorrectConfidence,
            atSentenceStart = atSentenceStart,
            editorPolicy = editorPolicy,
            autoCorrectEnabled = autoCorrectEnabled,
            mainTrie = trie,
            userDict = userDict,
            sessionCancelledPairs = sessionCancelledPairs,
        )

        // 6. Формируем тройку подсказок.
        val s0: String
        val s1: String
        val s2: String
        var boldIdx = -1
        var quotedIdx = -1

        val sortedCands = ArrayList<String>(6)
        // Простой selection sort индексов без тяжёлых аллокаций
        val used = BooleanArray(candCount)
        while (sortedCands.size < 4) {
            var bestIdx = -1
            var bs = Float.NEGATIVE_INFINITY
            for (i in 0 until candCount) {
                if (!used[i] && candScores[i] > bs) {
                    val w = candWords[i] ?: continue
                    if (w != lower) {
                        bs = candScores[i]
                        bestIdx = i
                    }
                }
            }
            if (bestIdx < 0) break
            used[bestIdx] = true
            val cased = applyCase(typed, candWords[bestIdx]!!)
            if (!sortedCands.contains(cased)) sortedCands.add(cased)
        }

        if (doAutoCorrect && bestCorrCased != null) {
            // Слева введённое слово в кавычках, в центре исправление жирным, справа ещё вариант.
            s0 = "«$typed»"
            s1 = bestCorrCased
            s2 = sortedCands.firstOrNull { it != bestCorrCased && !it.equals(typed, ignoreCase = false) } ?: ""
            boldIdx = 1
            quotedIdx = 0
        } else if (typedIsValid) {
            s0 = typed
            s1 = sortedCands.getOrNull(0) ?: ""
            s2 = sortedCands.getOrNull(1) ?: ""
            boldIdx = 0
        } else if (sortedCands.isNotEmpty()) {
            // Низкая уверенность или исключение — показываем введённое в кавычках слева, варианты справа.
            s0 = "«$typed»"
            s1 = sortedCands[0]
            s2 = sortedCands.getOrNull(1) ?: ""
            quotedIdx = 0
            boldIdx = -1
        } else {
            s0 = typed
            s1 = ""
            s2 = ""
            boldIdx = -1
        }

        val suggestions = arrayOf(s0, s1, s2)
        val display = if (textFitter != null && slotWidthPx > 0f) {
            arrayOf(
                if (s0.isEmpty()) "" else textFitter.fit(s0, slotWidthPx, boldIdx == 0),
                if (s1.isEmpty()) "" else textFitter.fit(s1, slotWidthPx, boldIdx == 1),
                if (s2.isEmpty()) "" else textFitter.fit(s2, slotWidthPx, boldIdx == 2),
            )
        } else {
            suggestions
        }

        return SuggestResult(
            seq = seq,
            typed = typed,
            suggestions = suggestions,
            displayLabels = display,
            autoCorrectTo = if (doAutoCorrect) bestCorrCased else null,
            autoCorrectConfidence = confidence,
            typedIsValid = typedIsValid,
            boldIndex = boldIdx,
            isQuotedTypedIndex = quotedIdx,
        )
    }

    private fun initDpRoot() {
        val row0 = dp[0]
        for (j in 0..queryLen) row0[j] = j.toFloat()
    }

    private fun hasStrongFuzzyMatch(): Boolean {
        for (i in 0 until candCount) {
            if (candCosts[i] <= 1.05f && candFreqs[i] >= 50) return true
        }
        return false
    }

    private fun dfsFuzzy(node: Int, depth: Int) {
        if (visitedNodes >= nodeLimit || depth >= maxDepth) return
        val trie = activeTrie
        val qLen = queryLen
        val maxD = currentMaxDist
        val prevRow = dp[depth]
        val prevPrevRow = if (depth > 0) dp[depth - 1] else null
        val curRow = dp[depth + 1]
        val nextDepth = depth + 1

        var child = trie.firstChild[node]
        while (child != -1) {
            if (++visitedNodes >= nodeLimit) return
            val ch = trie.label[child]
            wordBuf[depth] = ch

            // Инкрементальная строка Дамерау–Левенштейна.
            val insCost = prevRow[0] + 1f
            curRow[0] = insCost
            var minVal = insCost

            for (j in 1..qLen) {
                val qc = queryBuf[j - 1]
                val subCost = prevRow[j - 1] + charSubCost(ch, qc)
                val delCost = curRow[j - 1] + 1f
                val addCost = prevRow[j] + 1f
                var best = if (subCost < delCost) subCost else delCost
                if (addCost < best) best = addCost

                // Перестановка (Damerau): соседние символы поменяны местами.
                if (depth > 0 && j > 1 && prevPrevRow != null) {
                    val prevQc = queryBuf[j - 2]
                    val prevCh = wordBuf[depth - 1]
                    if (ch == prevQc && prevCh == qc) {
                        val trCost = prevPrevRow[j - 2] + 1f
                        if (trCost < best) best = trCost
                    }
                }
                curRow[j] = best
                if (best < minVal) minVal = best
            }

            if (minVal <= maxD) {
                val f = trie.freq[child].toInt() and 0xFF
                if (f > 0) {
                    val d = curRow[qLen]
                    if (d <= maxD) {
                        val score = scoreOf(f, d)
                        if (candCount < maxCandidates || score > minCandScore()) {
                            insertCandidate(String(wordBuf, 0, nextDepth), score, d, f)
                        }
                    }
                }
                // Продолжаем спуск, если в текущей строке есть значение <= maxD
                dfsFuzzy(child, nextDepth)
            }
            child = trie.nextSibling[child]
        }
    }

    private fun collectPrefixFromTrie(trie: StaticTrie, qLen: Int) {
        var node = 0
        for (i in 0 until qLen) {
            val ch = queryBuf[i]
            var child = trie.firstChild[node]
            while (child != -1 && trie.label[child] != ch) {
                child = trie.nextSibling[child]
            }
            if (child == -1) return
            wordBuf[i] = ch
            node = child
        }
        var pVisited = 0
        dfsPrefix(trie, node, qLen, 10, pVisitedCounter = intArrayOf(0))
        @Suppress("UNUSED_VARIABLE") val unused = pVisited
    }

    private fun dfsPrefix(trie: StaticTrie, node: Int, depth: Int, maxExtra: Int, pVisitedCounter: IntArray) {
        if (depth >= maxDepth || depth - queryLen >= maxExtra || pVisitedCounter[0] > 4000) return
        var child = trie.firstChild[node]
        while (child != -1) {
            if (++pVisitedCounter[0] > 4000) return
            wordBuf[depth] = trie.label[child]
            val f = trie.freq[child].toInt() and 0xFF
            if (f > 0 && depth + 1 > queryLen) {
                insertPrefix(String(wordBuf, 0, depth + 1), f)
            }
            dfsPrefix(trie, child, depth + 1, maxExtra, pVisitedCounter)
            child = trie.nextSibling[child]
        }
    }

    private fun insertPrefix(word: String, freq: Int) {
        for (i in 0 until prefCount) {
            if (prefWords[i] == word) {
                if (freq > prefFreqs[i]) prefFreqs[i] = freq
                return
            }
        }
        if (prefCount < maxPrefixCands) {
            prefWords[prefCount] = word
            prefFreqs[prefCount] = freq
            prefCount++
            return
        }
        var minIdx = 0
        var minF = prefFreqs[0]
        for (i in 1 until prefCount) {
            if (prefFreqs[i] < minF) {
                minF = prefFreqs[i]
                minIdx = i
            }
        }
        if (freq > minF) {
            prefWords[minIdx] = word
            prefFreqs[minIdx] = freq
        }
    }

    private fun insertCandidate(word: String, score: Float, cost: Float, freq: Int) {
        for (i in 0 until candCount) {
            if (candWords[i] == word) {
                if (score > candScores[i]) {
                    candScores[i] = score
                    candCosts[i] = cost
                    candFreqs[i] = freq
                }
                return
            }
        }
        if (candCount < maxCandidates) {
            candWords[candCount] = word
            candScores[candCount] = score
            candCosts[candCount] = cost
            candFreqs[candCount] = freq
            candCount++
            return
        }
        var minIdx = 0
        var minS = candScores[0]
        for (i in 1 until candCount) {
            if (candScores[i] < minS) {
                minS = candScores[i]
                minIdx = i
            }
        }
        if (score > minS) {
            candWords[minIdx] = word
            candScores[minIdx] = score
            candCosts[minIdx] = cost
            candFreqs[minIdx] = freq
        }
    }

    private fun minCandScore(): Float {
        if (candCount == 0) return Float.NEGATIVE_INFINITY
        var minS = candScores[0]
        for (i in 1 until candCount) {
            if (candScores[i] < minS) minS = candScores[i]
        }
        return minS
    }

    private fun charSubCost(a: Char, b: Char): Float {
        if (a == b) return 0f
        if ((a == 'е' && b == 'ё') || (a == 'ё' && b == 'е')) return 0f
        if (isTgRuPair(a, b)) return 0.2f
        val prox = activeProximity
        if (prox != null && prox.isAdjacent(a, b)) return 0.5f
        return 1.0f
    }

    private fun isTgRuPair(a: Char, b: Char): Boolean = when (a) {
        'ғ' -> b == 'г'
        'г' -> b == 'ғ'
        'ӣ' -> b == 'и'
        'и' -> b == 'ӣ'
        'қ' -> b == 'к'
        'к' -> b == 'қ'
        'ӯ' -> b == 'у'
        'у' -> b == 'ӯ'
        'ҳ' -> b == 'х'
        'х' -> b == 'ҳ'
        'ҷ' -> b == 'ч'
        'ч' -> b == 'ҷ'
        else -> false
    }

    private fun scoreOf(freq: Int, cost: Float): Float = freq * 0.14f - cost * 15f

    private fun computeConfidence(cost: Float, freq: Int, typedIsValid: Boolean): Float {
        if (typedIsValid) return 0f
        return when {
            cost <= 0.25f && freq >= 10 -> 0.95f
            cost <= 0.55f && freq >= 15 -> 0.85f
            cost <= 1.05f && freq >= 45 -> 0.72f
            cost <= 1.05f && freq >= 20 -> 0.60f
            cost <= 1.55f && freq >= 100 -> 0.58f
            cost <= 2.05f && freq >= 140 -> 0.56f
            else -> 0.35f
        }
    }

    companion object {
        fun applyCase(template: String, targetLower: String): String {
            if (template.isEmpty() || targetLower.isEmpty()) return targetLower
            if (template.length >= 2 && template.all { !it.isLetter() || it.isUpperCase() }) {
                return targetLower.uppercase()
            }
            if (template[0].isUpperCase()) {
                return targetLower[0].uppercaseChar() + targetLower.substring(1)
            }
            return targetLower
        }
    }
}
