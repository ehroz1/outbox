package com.ehroz.keyboard.core.dict

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Arrays

/**
 * Чтение и запись бинарного формата KBD1:
 *   - 4 байта magic: "KBD1"
 *   - u8 версия (1)
 *   - u32 количество записей (big-endian)
 *   - записи, отсортированные по UTF-8 байтам слова:
 *       - u8 длина в байтах
 *       - N байт UTF-8
 *       - u8 частота (1..255, log-шкала)
 */
object DictionaryReader {
    private const val MAGIC_0 = 'K'.code
    private const val MAGIC_1 = 'B'.code
    private const val MAGIC_2 = 'D'.code
    private const val MAGIC_3 = '1'.code
    private const val VERSION = 1

    fun read(input: InputStream): StaticTrie {
        val dis = DataInputStream(if (input is BufferedInputStream) input else BufferedInputStream(input, 32 * 1024))
        val m0 = dis.readUnsignedByte()
        val m1 = dis.readUnsignedByte()
        val m2 = dis.readUnsignedByte()
        val m3 = dis.readUnsignedByte()
        if (m0 != MAGIC_0 || m1 != MAGIC_1 || m2 != MAGIC_2 || m3 != MAGIC_3) {
            throw IllegalArgumentException("Invalid KBD1 magic")
        }
        val version = dis.readUnsignedByte()
        if (version != VERSION) {
            throw IllegalArgumentException("Unsupported KBD1 version: $version")
        }
        val count = dis.readInt()
        if (count < 0 || count > 2_000_000) {
            throw IllegalArgumentException("Invalid KBD1 word count: $count")
        }
        if (count == 0) return StaticTrie.EMPTY

        // Предварительная оценка узлов: ~2.8–3.2 узла на слово для кириллицы/латиницы.
        var cap = (count * 3).coerceAtLeast(64)
        var label = CharArray(cap)
        var firstChild = IntArray(cap) { -1 }
        var nextSibling = IntArray(cap) { -1 }
        var freq = ByteArray(cap)
        var nodeCount = 1 // 0 = корень

        // Для быстрого добавления отсортированных слов держим стек последнего пути + последнего потомка.
        val byteBuf = ByteArray(256)
        val charBuf = CharArray(256)
        val pathNodes = IntArray(256)
        val lastChildOf = IntArray(cap) { -1 }

        var lastChild = lastChildOf

        fun grow() {
            val oldCap = cap
            val newCap = oldCap + (oldCap ushr 1) + 64
            label = label.copyOf(newCap)
            firstChild = firstChild.copyOf(newCap).also { Arrays.fill(it, oldCap, newCap, -1) }
            nextSibling = nextSibling.copyOf(newCap).also { Arrays.fill(it, oldCap, newCap, -1) }
            lastChild = lastChild.copyOf(newCap).also { Arrays.fill(it, oldCap, newCap, -1) }
            freq = freq.copyOf(newCap)
            cap = newCap
        }

        var prevLen = 0
        var prevChars = CharArray(0)
        var validWords = 0

        for (wIdx in 0 until count) {
            val byteLen = dis.readUnsignedByte()
            dis.readFully(byteBuf, 0, byteLen)
            val f = dis.readUnsignedByte()
            val cLen = decodeUtf8(byteBuf, byteLen, charBuf)
            if (cLen == 0) continue

            // Общий префикс с предыдущим словом (быстрый путь для отсортированного KBD1)
            var prefix = 0
            val maxPrefix = if (cLen < prevLen) cLen else prevLen
            while (prefix < maxPrefix && charBuf[prefix] == prevChars[prefix]) {
                prefix++
            }
            var node = if (prefix == 0) 0 else pathNodes[prefix - 1]
            for (i in prefix until cLen) {
                val ch = charBuf[i]
                // Сначала проверяем последнего потомка (работает за O(1) при строгой сортировке).
                var child = lastChild[node]
                if (child == -1 || label[child] != ch) {
                    // Fallback: линейный поиск среди детей (если порядок не совпал).
                    var scan = firstChild[node]
                    while (scan != -1 && label[scan] != ch) {
                        scan = nextSibling[scan]
                    }
                    child = scan
                }
                if (child == -1) {
                    if (nodeCount >= cap) grow()
                    child = nodeCount++
                    label[child] = ch
                    val lc = lastChild[node]
                    if (lc == -1) {
                        firstChild[node] = child
                    } else {
                        nextSibling[lc] = child
                    }
                    lastChild[node] = child
                }
                pathNodes[i] = child
                node = child
            }
            if ((freq[node].toInt() and 0xFF) < f) {
                if ((freq[node].toInt() and 0xFF) == 0) validWords++
                freq[node] = f.toByte()
            }
            if (prevChars.size < cLen) {
                prevChars = CharArray(cLen)
            }
            System.arraycopy(charBuf, 0, prevChars, 0, cLen)
            prevLen = cLen
        }

        return StaticTrie(
            size = nodeCount,
            label = label.copyOf(nodeCount),
            firstChild = firstChild.copyOf(nodeCount),
            nextSibling = nextSibling.copyOf(nodeCount),
            freq = freq.copyOf(nodeCount),
            wordCount = validWords,
        )
    }

    /** Запись списка (слово, частота 1..255) в формат KBD1 (используется в тестах). */
    fun write(words: Map<String, Int>, output: OutputStream) {
        val encoded = words.entries
            .mapNotNull { (w, f) ->
                val b = w.lowercase().toByteArray(Charsets.UTF_8)
                if (b.isEmpty() || b.size > 255) null else b to f.coerceIn(1, 255)
            }
            .sortedWith { a, b -> compareUnsignedBytes(a.first, b.first) }

        val dos = DataOutputStream(output)
        dos.writeByte(MAGIC_0)
        dos.writeByte(MAGIC_1)
        dos.writeByte(MAGIC_2)
        dos.writeByte(MAGIC_3)
        dos.writeByte(VERSION)
        dos.writeInt(encoded.size)
        for ((b, f) in encoded) {
            dos.writeByte(b.size)
            dos.write(b)
            dos.writeByte(f)
        }
        dos.flush()
    }

    private fun compareUnsignedBytes(a: ByteArray, b: ByteArray): Int {
        val min = minOf(a.size, b.size)
        for (i in 0 until min) {
            val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (d != 0) return d
        }
        return a.size - b.size
    }

    private fun decodeUtf8(bytes: ByteArray, len: Int, out: CharArray): Int {
        var i = 0
        var o = 0
        while (i < len && o < out.size) {
            val b0 = bytes[i].toInt() and 0xFF
            when {
                b0 < 0x80 -> {
                    out[o++] = b0.toChar().lowercaseChar()
                    i++
                }
                b0 and 0xE0 == 0xC0 && i + 1 < len -> {
                    val b1 = bytes[i + 1].toInt() and 0x3F
                    val cp = ((b0 and 0x1F) shl 6) or b1
                    out[o++] = cp.toChar().lowercaseChar()
                    i += 2
                }
                b0 and 0xF0 == 0xE0 && i + 2 < len -> {
                    val b1 = bytes[i + 1].toInt() and 0x3F
                    val b2 = bytes[i + 2].toInt() and 0x3F
                    val cp = ((b0 and 0x0F) shl 12) or (b1 shl 6) or b2
                    out[o++] = cp.toChar().lowercaseChar()
                    i += 3
                }
                else -> {
                    // Пропускаем некорректные или 4-байтовые символы (эмодзи не входят в .dict).
                    i++
                }
            }
        }
        return o
    }
}
