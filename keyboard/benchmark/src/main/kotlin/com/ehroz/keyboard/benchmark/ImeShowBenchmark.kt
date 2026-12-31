package com.ehroz.keyboard.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Macrobenchmark открытия клавиатуры по trace-секции kbd:show.
 * Запускается только на реальном устройстве или эмуляторе с KVM.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class ImeShowBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun showCold() = runShow(StartupMode.COLD)

    @Test
    fun showWarm() = runShow(StartupMode.WARM)

    private fun runShow(startupMode: StartupMode) {
        val pkg = "com.ehroz.keyboard"
        benchmarkRule.measureRepeated(
            packageName = pkg,
            metrics = listOf(TraceSectionMetric("kbd:show")),
            compilationMode = CompilationMode.Partial(),
            iterations = 5,
            startupMode = startupMode,
            setupBlock = {
                device.executeShellCommand("ime enable $pkg/.ime.KbdService")
                device.executeShellCommand("ime set $pkg/.ime.KbdService")
            },
        ) {
            startActivityAndWait()
            val field = device.wait(Until.findObject(By.clazz("android.widget.EditText")), 5_000)
            field?.click()
            device.waitForIdle()
        }
    }
}
