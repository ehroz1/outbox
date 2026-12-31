package com.ehroz.keyboard.core.geometry

import com.ehroz.keyboard.core.layout.KeyType
import com.ehroz.keyboard.core.layout.KeyboardLayout
import kotlin.math.hypot

/**
 * Геометрия клавиш на плоских FloatArray. Без аллокаций при hitTest.
 * Массивы hitDx/hitDy зарезервированы для карты ошибок (этап 3).
 */
class KeyGeometry(
    val layout: KeyboardLayout,
    val width: Float,
    val height: Float,
    val topOffset: Float,
    val keyGapX: Float,
    val keyGapY: Float,
    val sidePadding: Float,
) {
    val keyCount: Int = layout.totalKeys
    val rowCount: Int = layout.rowCount

    val left = FloatArray(keyCount)
    val top = FloatArray(keyCount)
    val right = FloatArray(keyCount)
    val bottom = FloatArray(keyCount)
    val centerX = FloatArray(keyCount)
    val centerY = FloatArray(keyCount)

    // Смещения хит-зон (нули на этапе 1; будут заполняться картой ошибок на этапе 3).
    val hitDx = FloatArray(keyCount)
    val hitDy = FloatArray(keyCount)

    val rowTop = FloatArray(rowCount)
    val rowBottom = FloatArray(rowCount)
    val rowStart = IntArray(rowCount)
    val rowEnd = IntArray(rowCount) // exclusive

    init {
        val usableW = (width - sidePadding * 2f).coerceAtLeast(1f)
        val rowH = (height / rowCount.coerceAtLeast(1)).coerceAtLeast(1f)
        var idx = 0
        for (r in 0 until rowCount) {
            val row = layout.rows[r]
            val rTop = topOffset + r * rowH
            val rBottom = rTop + rowH
            rowTop[r] = rTop
            rowBottom[r] = rBottom
            rowStart[r] = idx

            var totalWeight = 0f
            for (k in 0 until row.size) totalWeight += row[k].weight

            // Центрируем более узкие ряды (например, средний ряд EN).
            var rowWidthFrac = 1f
            if (layout.id.startsWith("en_") && r == layout.baseCharRowIndex + 1 && row.size == 9) {
                rowWidthFrac = 0.9f
            }
            val actualRowW = usableW * rowWidthFrac
            var x = sidePadding + (usableW - actualRowW) * 0.5f

            val halfGapX = keyGapX * 0.5f
            val halfGapY = keyGapY * 0.5f

            for (k in 0 until row.size) {
                val cellW = actualRowW * (row[k].weight / totalWeight)
                val l = x + halfGapX
                val rr = x + cellW - halfGapX
                val t = rTop + halfGapY
                val b = rBottom - halfGapY
                left[idx] = l
                right[idx] = rr
                top[idx] = t
                bottom[idx] = b
                centerX[idx] = (l + rr) * 0.5f
                centerY[idx] = (t + b) * 0.5f
                x += cellW
                idx++
            }
            rowEnd[r] = idx
        }
    }

    /**
     * Возвращает индекс клавиши в layout.flatKeys или -1, если касание вне области клавиш.
     * Ноль аллокаций.
     */
    fun hitTest(x: Float, y: Float): Int {
        if (rowCount == 0) return -1
        if (y < topOffset || y > topOffset + height) return -1
        var row = -1
        for (r in 0 until rowCount) {
            if (y >= rowTop[r] && y <= rowBottom[r]) {
                row = r
                break
            }
        }
        if (row < 0) {
            row = if (y < rowTop[0]) 0 else rowCount - 1
        }
        val start = rowStart[row]
        val end = rowEnd[row]
        // Сначала прямое попадание в прямоугольник с учётом смещения hitDx.
        for (i in start until end) {
            val l = left[i] + hitDx[i] - keyGapX * 0.5f
            val rr = right[i] + hitDx[i] + keyGapX * 0.5f
            if (x >= l && x <= rr) return i
        }
        // Если касание попало на боковой отступ, выбираем ближайший центр в ряду.
        var best = -1
        var bestDist = Float.MAX_VALUE
        for (i in start until end) {
            val dx = x - (centerX[i] + hitDx[i])
            val dy = y - (centerY[i] + hitDy[i])
            val d = dx * dx + dy * dy
            if (d < bestDist) {
                bestDist = d
                best = i
            }
        }
        return best
    }
}

/**
 * Карта близости клавиш для снижения стоимости опечатки по соседней клавише (0.5).
 */
class ProximityMap(layout: KeyboardLayout) {
    private val chars: CharArray
    private val xs: FloatArray
    private val ys: FloatArray
    private val adjacentThresholdSq: Float

    init {
        val tempC = ArrayList<Char>()
        val tempX = ArrayList<Float>()
        val tempY = ArrayList<Float>()

        val rowCount = layout.rowCount
        for (r in 0 until rowCount) {
            val row = layout.rows[r]
            var totalW = 0f
            for (k in row) totalW += k.weight
            var x = 0f
            val rowFrac = if (layout.id.startsWith("en_") && r == layout.baseCharRowIndex + 1 && row.size == 9) 0.9f else 1f
            x = (1f - rowFrac) * 0.5f
            val ny = (r + 0.5f) / rowCount.toFloat()
            for (k in row) {
                val cw = (k.weight / totalW) * rowFrac
                if (k.type == KeyType.CHAR && k.label.length == 1) {
                    val ch = k.label[0].lowercaseChar()
                    tempC.add(ch)
                    tempX.add(x + cw * 0.5f)
                    tempY.add(ny * 0.42f) // масштабируем по пропорциям клавиатуры ~1:0.42
                }
                x += cw
            }
        }
        chars = tempC.toCharArray()
        xs = tempX.toFloatArray()
        ys = tempY.toFloatArray()
        // Соседняя клавиша в ряду ~0.09..0.11, по диагонали ~0.135.
        val t = 0.145f
        adjacentThresholdSq = t * t
    }

    private fun indexOf(c: Char): Int {
        for (i in chars.indices) {
            if (chars[i] == c) return i
        }
        return -1
    }

    fun isAdjacent(a: Char, b: Char): Boolean {
        if (a == b) return false
        val ia = indexOf(a)
        val ib = indexOf(b)
        if (ia < 0 || ib < 0) return false
        val dx = xs[ia] - xs[ib]
        val dy = ys[ia] - ys[ib]
        return dx * dx + dy * dy <= adjacentThresholdSq
    }

    fun distance(a: Char, b: Char): Float {
        val ia = indexOf(a)
        val ib = indexOf(b)
        if (ia < 0 || ib < 0) return 1f
        return hypot(xs[ia] - xs[ib], ys[ia] - ys[ib])
    }
}
