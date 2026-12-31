package com.ehroz.keyboard.core.dict

/**
 * Компактный trie на плоских примитивных массивах (LCRS — left-child, right-sibling).
 * Никаких объектов узлов (List<Node>).
 *
 * Узел 0 — корень. Ребёнок i имеет символ label[i], первого потомка firstChild[i] (-1 если нет),
 * следующего брата nextSibling[i] (-1 если нет) и частоту freq[i] (unsigned byte 0..255; 0 = не конец слова).
 */
class StaticTrie(
    val size: Int,
    val label: CharArray,
    val firstChild: IntArray,
    val nextSibling: IntArray,
    val freq: ByteArray,
    val wordCount: Int,
) {
    /** Найти частоту слова (0, если нет). Ноль аллокаций. */
    fun getFreq(word: CharSequence, len: Int = word.length): Int {
        var node = 0
        for (i in 0 until len) {
            val ch = word[i].lowercaseChar()
            var child = firstChild[node]
            while (child != -1 && label[child] != ch) {
                child = nextSibling[child]
            }
            if (child == -1) return 0
            node = child
        }
        return freq[node].toInt() and 0xFF
    }

    fun contains(word: CharSequence, len: Int = word.length): Boolean = getFreq(word, len) > 0

    fun estimatedBytes(): Long {
        // CharArray (2) + IntArray (4) + IntArray (4) + ByteArray (1) = 11 bytes per node
        return size.toLong() * 11L + 64L
    }

    companion object {
        val EMPTY = StaticTrie(
            size = 1,
            label = charArrayOf('\u0000'),
            firstChild = intArrayOf(-1),
            nextSibling = intArrayOf(-1),
            freq = byteArrayOf(0),
            wordCount = 0,
        )
    }
}
