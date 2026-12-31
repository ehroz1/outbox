package com.ehroz.keyboard.core.dict

import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Личный словарь и счётчики отмен автозамены.
 * Потокобезопасен через ReentrantReadWriteLock.
 */
class UserDictionary {
    data class Entry(
        val word: String,
        val freq: Int,
        val flags: Int,
        val lastUsed: Long,
    )

    private val lock = ReentrantReadWriteLock()
    private val entries = HashMap<String, Entry>()
    private val learnedPending = HashMap<String, Int>()
    private val blockedCorrections = HashMap<String, Int>()
    @Volatile var dirty: Boolean = false
        private set

    fun contains(word: String): Boolean = lock.read {
        entries.containsKey(word.lowercase())
    }

    fun getEntry(word: String): Entry? = lock.read {
        entries[word.lowercase()]
    }

    fun allWords(): List<Entry> = lock.read {
        entries.values.sortedWith(compareByDescending<Entry> { it.flags and FLAG_USER_ADDED }.thenBy { it.word })
    }

    fun addUserWord(rawWord: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val w = rawWord.trim().lowercase()
        if (w.isEmpty() || w.contains('\t') || w.contains('\n')) return false
        lock.write {
            val prev = entries[w]
            val freq = ((prev?.freq ?: 0) + 10).coerceAtLeast(150).coerceAtMost(255)
            entries[w] = Entry(w, freq, (prev?.flags ?: 0) or FLAG_USER_ADDED, nowMs)
            learnedPending.remove(w)
            dirty = true
        }
        return true
    }

    /**
     * Вызывается при вводе неизвестного слова. После [LEARN_THRESHOLD] вводов (по умолчанию 2)
     * слово попадает в словарь с флагом FLAG_LEARNED.
     */
    fun recordTypedWord(rawWord: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val w = rawWord.trim().lowercase()
        if (w.length < 2 || w.contains('\t') || w.contains('\n')) return false
        return lock.write {
            val prev = entries[w]
            if (prev != null) {
                entries[w] = prev.copy(freq = (prev.freq + 1).coerceAtMost(255), lastUsed = nowMs)
                dirty = true
                false
            } else {
                val count = (learnedPending[w] ?: 0) + 1
                if (count >= LEARN_THRESHOLD) {
                    learnedPending.remove(w)
                    entries[w] = Entry(w, 120, FLAG_LEARNED, nowMs)
                    dirty = true
                    true
                } else {
                    learnedPending[w] = count
                    false
                }
            }
        }
    }

    /** Пользователь явно выбрал введённое слово в кавычках — запоминаем сразу. */
    fun confirmTypedWord(rawWord: String, nowMs: Long = System.currentTimeMillis()) {
        val w = rawWord.trim().lowercase()
        if (w.length < 2 || w.contains('\t') || w.contains('\n')) return
        lock.write {
            val prev = entries[w]
            if (prev == null) {
                entries[w] = Entry(w, 140, FLAG_LEARNED, nowMs)
            } else {
                entries[w] = prev.copy(freq = (prev.freq + 5).coerceAtMost(255), flags = prev.flags or FLAG_LEARNED, lastUsed = nowMs)
            }
            learnedPending.remove(w)
            dirty = true
        }
    }

    fun removeWord(rawWord: String): Boolean = lock.write {
        val removed = entries.remove(rawWord.trim().lowercase()) != null
        if (removed) dirty = true
        removed
    }

    fun clearLearned() = lock.write {
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            val e = it.next().value
            if ((e.flags and FLAG_USER_ADDED) == 0 && (e.flags and FLAG_LEARNED) != 0) {
                it.remove()
                dirty = true
            }
        }
        learnedPending.clear()
    }

    fun recordUndo(orig: String, corr: String): Int = lock.write {
        val key = pairKey(orig, corr)
        val count = (blockedCorrections[key] ?: 0) + 1
        blockedCorrections[key] = count
        dirty = true
        count
    }

    fun isCorrectionBlocked(orig: String, corr: String): Boolean = lock.read {
        (blockedCorrections[pairKey(orig, corr)] ?: 0) >= BLOCK_THRESHOLD
    }

    fun getUndoCount(orig: String, corr: String): Int = lock.read {
        blockedCorrections[pairKey(orig, corr)] ?: 0
    }

    fun blockedCount(): Int = lock.read {
        blockedCorrections.values.count { it >= BLOCK_THRESHOLD }
    }

    /** Поиск пользовательских слов по префиксу (быстрый линейный проход — личный словарь невелик). */
    fun collectPrefixMatches(prefix: String, maxOut: Int, out: MutableList<Entry>) = lock.read {
        if (prefix.isEmpty() || entries.isEmpty()) return@read
        val p = prefix.lowercase()
        var added = 0
        for (e in entries.values) {
            if (e.word.startsWith(p)) {
                out.add(e)
                added++
                if (added >= maxOut) break
            }
        }
    }

    fun snapshotEntriesForSuggest(): List<Entry> = lock.read {
        if (entries.isEmpty()) emptyList() else ArrayList(entries.values)
    }

    fun toTsv(): String = lock.read {
        val sb = StringBuilder(entries.size * 32 + 64)
        sb.append(TSV_HEADER).append('\n')
        for (e in entries.values.sortedBy { it.word }) {
            sb.append("W\t")
                .append(e.word).append('\t')
                .append(e.freq).append('\t')
                .append(e.flags).append('\t')
                .append(e.lastUsed).append('\n')
        }
        for ((k, v) in blockedCorrections.entries.sortedBy { it.key }) {
            sb.append("B\t")
                .append(k).append('\t')
                .append(v).append('\n')
        }
        sb.toString()
    }

    /** Импорт сливает данные с текущим словарём. Возвращает количество добавленных/обновлённых слов. */
    fun fromTsv(tsv: String): Int {
        var merged = 0
        lock.write {
            val lines = tsv.lineSequence()
            for (rawLine in lines) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val parts = line.split('\t')
                when (parts[0]) {
                    "W" -> {
                        if (parts.size >= 2) {
                            val w = parts[1].trim().lowercase()
                            if (w.isNotEmpty()) {
                                val f = parts.getOrNull(2)?.toIntOrNull()?.coerceIn(1, 255) ?: 150
                                val flags = parts.getOrNull(3)?.toIntOrNull() ?: FLAG_USER_ADDED
                                val last = parts.getOrNull(4)?.toLongOrNull() ?: System.currentTimeMillis()
                                val prev = entries[w]
                                if (prev == null) {
                                    entries[w] = Entry(w, f, flags, last)
                                    merged++
                                } else {
                                    entries[w] = Entry(
                                        w,
                                        maxOf(prev.freq, f),
                                        prev.flags or flags,
                                        maxOf(prev.lastUsed, last),
                                    )
                                }
                            }
                        }
                    }
                    "B" -> {
                        if (parts.size >= 3) {
                            val key = parts[1]
                            val cnt = parts[2].toIntOrNull() ?: 0
                            if (key.contains('→') && cnt > 0) {
                                val prev = blockedCorrections[key] ?: 0
                                blockedCorrections[key] = maxOf(prev, cnt)
                            }
                        }
                    }
                    else -> {
                        // Упрощённый формат: одно слово на строку
                        val w = parts[0].lowercase()
                        if (w.isNotEmpty() && !w.contains(' ')) {
                            if (!entries.containsKey(w)) {
                                entries[w] = Entry(w, 150, FLAG_USER_ADDED, System.currentTimeMillis())
                                merged++
                            }
                        }
                    }
                }
            }
            if (merged > 0) dirty = true
        }
        return merged
    }

    fun markClean() {
        dirty = false
    }

    companion object {
        const val TSV_HEADER = "# kbd-userdict v1"
        const val FLAG_USER_ADDED = 1
        const val FLAG_LEARNED = 2
        const val LEARN_THRESHOLD = 2
        const val BLOCK_THRESHOLD = 2

        fun pairKey(orig: String, corr: String): String =
            "${orig.lowercase()}→${corr.lowercase()}"
    }
}
