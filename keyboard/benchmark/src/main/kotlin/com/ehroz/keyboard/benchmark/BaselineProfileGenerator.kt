package com.ehroz.keyboard.benchmark

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Генератор Baseline Profile. Запускается только на реальном устройстве или эмуляторе с KVM.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        val pkg = "com.ehroz.keyboard"
        rule.collect(packageName = pkg) {
            device.executeShellCommand("ime enable $pkg/.ime.KbdService")
            device.executeShellCommand("ime set $pkg/.ime.KbdService")
            startActivityAndWait()
            val field = device.wait(Until.findObject(By.clazz("android.widget.EditText")), 5_000)
            if (field != null) {
                field.click()
                device.waitForIdle()
                // Имитируем несколько нажатий по нижней области экрана (зона клавиш).
                val w = device.displayWidth
                val h = device.displayHeight
                device.click(w / 2, (h * 0.78f).toInt())
                device.click(w / 3, (h * 0.84f).toInt())
                device.click(w * 2 / 3, (h * 0.78f).toInt())
                device.click(w / 2, (h * 0.92f).toInt())
                device.waitForIdle()
            }
        }
    }
}
