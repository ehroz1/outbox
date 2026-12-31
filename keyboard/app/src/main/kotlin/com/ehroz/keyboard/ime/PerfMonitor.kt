package com.ehroz.keyboard.ime

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.os.Trace
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.util.Arrays

/**
 * Кольцевой буфер примитивных значений IntArray без аллокаций на горячем пути.
 */
class MetricRing(val capacity: Int = 256) {
    private val values = IntArray(capacity)
    private var head = 0
    var count = 0
        private set

    fun record(msValue: Int) {
        values[head] = msValue.coerceAtLeast(0)
        head = (head + 1) % capacity
        if (count < capacity) count++
    }

    fun snapshot(): Stats {
        if (count == 0) return Stats(0, 0, 0, 0)
        val sorted = IntArray(count)
        System.arraycopy(values, 0, sorted, 0, count)
        Arrays.sort(sorted)
        val p50 = sorted[(count - 1) * 50 / 100]
        val p95 = sorted[(count - 1) * 95 / 100]
        val max = sorted[count - 1]
        return Stats(count, p50, p95, max)
    }

    data class Stats(val n: Int, val p50: Int, val p95: Int, val max: Int)
}

/**
 * Сборщик метрик производительности. Хранит ТОЛЬКО числа — никакой текст или координаты не логируются.
 */
class PerfMonitor(context: Context) {
    private val appContext = context.applicationContext
    private val statsFile = AtomicFile(File(appContext.filesDir, "perf_stats.txt"))

    val coldStartMs = MetricRing(32)
    val warmShowMs = MetricRing(256)
    val keyDownDrawMs = MetricRing(256)
    val keyUpCommitMs = MetricRing(256)
    val suggestMs = MetricRing(256)

    @Volatile var logcatEnabled: Boolean = false
    @Volatile private var coldStartRecorded = false
    @Volatile private var imeStartedProcess = false
    private var pendingShowStartUptime = 0L
    private var pendingShowIsWarm = false
    private var pendingKeyEventTimeMs = 0L
    private var eventsSinceFlush = 0
    private var suggestStartNs = 0L
    private var showTraceActive = false
    private var keyTraceActive = false
    private var suggestTraceActive = false

    fun markProcessStartedForIme() {
        imeStartedProcess = true
    }

    fun beginShowTrace() {
        val now = SystemClock.uptimeMillis()
        pendingShowStartUptime = now
        pendingShowIsWarm = coldStartRecorded
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (showTraceActive) {
                Trace.endAsyncSection(TRACE_SHOW, 1)
            }
            Trace.beginAsyncSection(TRACE_SHOW, 1)
            showTraceActive = true
        }
    }

    fun onFirstDrawAfterShow() {
        val start = pendingShowStartUptime
        if (start == 0L) return
        pendingShowStartUptime = 0L
        val now = SystemClock.uptimeMillis()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && showTraceActive) {
            Trace.endAsyncSection(TRACE_SHOW, 1)
            showTraceActive = false
        }
        if (!coldStartRecorded) {
            coldStartRecorded = true
            if (imeStartedProcess) {
                val procStart = Process.getStartUptimeMillis()
                val cold = (now - procStart).toInt().coerceIn(0, 60_000)
                coldStartMs.record(cold)
                if (logcatEnabled) Log.i(TAG, "cold_start_ms=$cold")
            }
            val firstWarm = (now - start).toInt().coerceIn(0, 60_000)
            warmShowMs.record(firstWarm)
            if (logcatEnabled) Log.i(TAG, "first_show_ms=$firstWarm")
        } else if (pendingShowIsWarm) {
            val warm = (now - start).toInt().coerceIn(0, 60_000)
            warmShowMs.record(warm)
            if (logcatEnabled) Log.i(TAG, "warm_show_ms=$warm")
        }
        eventsSinceFlush++
    }

    fun markKeyDownEvent(eventTimeMs: Long) {
        pendingKeyEventTimeMs = eventTimeMs
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (keyTraceActive) {
                Trace.endAsyncSection(TRACE_KEY, 2)
            }
            Trace.beginAsyncSection(TRACE_KEY, 2)
            keyTraceActive = true
        }
    }

    fun onKeyDownDrawComplete() {
        val t = pendingKeyEventTimeMs
        if (t == 0L) return
        pendingKeyEventTimeMs = 0L
        val dt = (SystemClock.uptimeMillis() - t).toInt().coerceIn(0, 5_000)
        keyDownDrawMs.record(dt)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && keyTraceActive) {
            Trace.endAsyncSection(TRACE_KEY, 2)
            keyTraceActive = false
        }
        if (logcatEnabled) Log.i(TAG, "key_down_draw_ms=$dt")
        eventsSinceFlush++
    }

    fun recordKeyUpCommit(durationMs: Int) {
        keyUpCommitMs.record(durationMs)
        if (logcatEnabled) Log.i(TAG, "key_up_commit_ms=$durationMs")
        eventsSinceFlush++
    }

    fun markSuggestQueued(): Long {
        val ns = System.nanoTime()
        suggestStartNs = ns
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (suggestTraceActive) {
                Trace.endAsyncSection(TRACE_SUGGEST, 3)
            }
            Trace.beginAsyncSection(TRACE_SUGGEST, 3)
            suggestTraceActive = true
        }
        return ns
    }

    fun recordSuggestApplied(queuedNs: Long) {
        if (queuedNs == 0L) return
        val dtMs = ((System.nanoTime() - queuedNs) / 1_000_000L).toInt().coerceIn(0, 10_000)
        suggestMs.record(dtMs)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && suggestTraceActive) {
            Trace.endAsyncSection(TRACE_SUGGEST, 3)
            suggestTraceActive = false
        }
        if (logcatEnabled) Log.i(TAG, "suggest_ms=$dtMs")
        eventsSinceFlush++
    }

    fun shouldFlush(): Boolean = eventsSinceFlush >= FLUSH_EVERY

    fun flushToDisk() {
        eventsSinceFlush = 0
        val report = formatReport(includePss = false)
        val fos = try {
            statsFile.startWrite()
        } catch (_: Throwable) {
            return
        }
        try {
            fos.write(report.toByteArray(Charsets.UTF_8))
            fos.flush()
            statsFile.finishWrite(fos)
        } catch (_: Throwable) {
            statsFile.failWrite(fos)
        }
    }

    fun readPssMb(): Float {
        return try {
            val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return -1f
            val info = am.getProcessMemoryInfo(intArrayOf(Process.myPid()))
            if (info.isEmpty()) -1f else info[0].totalPss / 1024f
        } catch (_: Throwable) {
            -1f
        }
    }

    fun formatReport(includePss: Boolean = true): String {
        val cs = coldStartMs.snapshot()
        val ws = warmShowMs.snapshot()
        val kd = keyDownDrawMs.snapshot()
        val ku = keyUpCommitMs.snapshot()
        val sg = suggestMs.snapshot()
        val sb = StringBuilder(256)
        sb.appendLine("Диагностика скорости (мс, только числа)")
        sb.appendLine("Холодный старт: n=${cs.n} p50=${cs.p50} p95=${cs.p95} max=${cs.max} (цель ≤400)")
        sb.appendLine("Повторное открытие: n=${ws.n} p50=${ws.p50} p95=${ws.p95} max=${ws.max} (цель ≤100)")
        sb.appendLine("Нажатие→кадр: n=${kd.n} p50=${kd.p50} p95=${kd.p95} max=${kd.max} (цель ≤16)")
        sb.appendLine("Отпускание→commit: n=${ku.n} p50=${ku.p50} p95=${ku.p95} max=${ku.max}")
        sb.appendLine("Подсказки: n=${sg.n} p50=${sg.p50} p95=${sg.p95} max=${sg.max} (цель ≤50)")
        if (includePss) {
            val pss = readPssMb()
            if (pss >= 0f) {
                sb.appendLine("Память (PSS): %.1f МБ (цель ≤80)".format(pss))
            }
        }
        return sb.toString()
    }

    companion object {
        const val TAG = "KbdPerf"
        const val TRACE_SHOW = "kbd:show"
        const val TRACE_KEY = "kbd:key"
        const val TRACE_SUGGEST = "kbd:suggest"
        const val FLUSH_EVERY = 32

        fun readSavedReport(context: Context): String {
            return try {
                val f = File(context.applicationContext.filesDir, "perf_stats.txt")
                if (!f.exists()) "Данных пока нет. Откройте клавиатуру и введите несколько слов."
                else f.readText(Charsets.UTF_8)
            } catch (_: Throwable) {
                "Не удалось прочитать статистику."
            }
        }
    }
}
