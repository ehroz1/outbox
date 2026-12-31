package com.ehroz.keyboard.settings

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ehroz.keyboard.BuildConfig
import com.ehroz.keyboard.core.layout.Lang
import com.ehroz.keyboard.data.Prefs
import com.ehroz.keyboard.data.ThemeMode
import kotlin.math.roundToInt

/**
 * Первая настройка (ровно 3 экрана):
 * 1. Включите клавиатуру в настройках системы.
 * 2. Выберите клавиатуру и отметьте языки ввода.
 * 3. Попробуйте набрать текст, выберите тему и высоту.
 */
class OnboardingActivity : ComponentActivity() {
    private lateinit var prefs: Prefs
    private var imeEnabled by mutableStateOf(false)
    private var imeSelected by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        refreshStatus()
        setContent {
            var themeMode by remember { mutableStateOf(prefs.themeMode) }
            TezTheme(themeMode) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    OnboardingFlow(
                        appName = BuildConfig.APP_NAME,
                        prefs = prefs,
                        imeEnabled = imeEnabled,
                        imeSelected = imeSelected,
                        themeMode = themeMode,
                        onThemeChanged = {
                            themeMode = it
                            prefs.themeMode = it
                        },
                        onFinish = {
                            prefs.onboardingCompleted = true
                            startActivity(Intent(this, SettingsActivity::class.java))
                            finish()
                        },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshStatus()
    }

    private fun refreshStatus() {
        imeEnabled = ImeStatus.isEnabled(this)
        imeSelected = ImeStatus.isSelected(this)
    }
}

@Composable
private fun OnboardingFlow(
    appName: String,
    prefs: Prefs,
    imeEnabled: Boolean,
    imeSelected: Boolean,
    themeMode: ThemeMode,
    onThemeChanged: (ThemeMode) -> Unit,
    onFinish: () -> Unit,
) {
    val context = LocalContext.current
    var step by remember {
        mutableIntStateOf(
            when {
                !imeEnabled -> 0
                !imeSelected -> 1
                else -> 2
            }
        )
    }
    var enabledLangs by remember { mutableStateOf(prefs.enabledLangs.toSet()) }
    var heightScale by remember { mutableFloatStateOf(prefs.heightScale) }
    var sampleText by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Шаг ${step + 1} из 3",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )

        when (step) {
            0 -> {
                Text("Включите клавиатуру «$appName»", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Откройте системный список клавиатур и включите переключатель напротив «$appName». " +
                        "Эта сборка работает полностью офлайн и не запрашивает разрешение на интернет.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (imeEnabled) "Статус: включена" else "Статус: ещё не включена",
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (imeEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
                Button(
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Открыть настройки клавиатур")
                }
                Spacer(Modifier.weight(1f))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { step = 1 }) { Text("Далее") }
                }
            }

            1 -> {
                Text("Выберите «$appName» и языки", style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = if (imeSelected) "Клавиатура выбрана по умолчанию." else "Нажмите кнопку ниже и выберите «$appName».",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (imeSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = {
                        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                        imm?.showInputMethodPicker()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Выбрать клавиатуру")
                }
                Spacer(Modifier.height(8.dp))
                Text("Языки ввода", style = MaterialTheme.typography.titleMedium)
                Lang.entries.forEach { lang ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = enabledLangs.contains(lang),
                            onCheckedChange = { checked ->
                                val next = enabledLangs.toMutableSet()
                                if (checked) next.add(lang) else if (next.size > 1) next.remove(lang)
                                enabledLangs = next
                                prefs.enabledLangs = Lang.entries.filter { next.contains(it) }
                            },
                        )
                        Text(lang.displayName, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                Spacer(Modifier.weight(1f))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { step = 0 }) { Text("Назад") }
                    Button(onClick = { step = 2 }) { Text("Далее") }
                }
            }

            else -> {
                Text("Попробуйте клавиатуру", style = MaterialTheme.typography.headlineSmall)
                OutlinedTextField(
                    value = sampleText,
                    onValueChange = { sampleText = it },
                    label = { Text("Поле для проверки") },
                    placeholder = { Text("Наберите пару слов…") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Тема", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        ThemeMode.SYSTEM to "Система",
                        ThemeMode.LIGHT to "Светлая",
                        ThemeMode.DARK to "Тёмная",
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = themeMode == mode,
                            onClick = { onThemeChanged(mode) },
                            label = { Text(label) },
                        )
                    }
                }
                Text(
                    "Высота клавиш: ${(heightScale * 100).roundToInt()}%",
                    style = MaterialTheme.typography.titleMedium,
                )
                Slider(
                    value = heightScale,
                    onValueChange = {
                        heightScale = it
                        prefs.heightScale = it
                    },
                    valueRange = 0.8f..1.3f,
                )
                Spacer(Modifier.weight(1f))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    OutlinedButton(onClick = { step = 1 }) { Text("Назад") }
                    Button(onClick = onFinish) { Text("Готово") }
                }
            }
        }
    }
}
