package com.ehroz.keyboard.settings

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ehroz.keyboard.BuildConfig
import com.ehroz.keyboard.core.dict.UserDictionary
import com.ehroz.keyboard.core.layout.Lang
import com.ehroz.keyboard.data.Prefs
import com.ehroz.keyboard.data.ThemeMode
import com.ehroz.keyboard.data.UserDictStore
import com.ehroz.keyboard.ime.PerfMonitor
import java.util.concurrent.Executors
import kotlin.math.roundToInt

enum class SettingsSection(val id: String, val title: String, val subtitle: String) {
    LANGUAGES("languages", "Языки и раскладки", "Русский, таджикский, английский, ряд цифр"),
    TYPING("typing", "Ввод и автозамена", "Подсказки, обучение, личный словарь"),
    APPEARANCE("appearance", "Внешний вид", "Тема, высота, анимации, вибрация"),
    PRIVACY("privacy", "Приватность и данные", "Диагностика скорости, лицензии"),
    ABOUT("about", "О приложении", "Версия и состояние этапа"),
}

data class SettingEntry(
    val id: String,
    val section: SettingsSection,
    val title: String,
    val keywords: String,
)

private val SEARCH_INDEX = listOf(
    SettingEntry("langs", SettingsSection.LANGUAGES, "Языки ввода", "русский таджикский английский раскладка ru tg en"),
    SettingEntry("num_row", SettingsSection.LANGUAGES, "Ряд цифр", "цифры верхний ряд 123"),
    SettingEntry("autocorrect", SettingsSection.TYPING, "Автозамена", "исправление опечаток"),
    SettingEntry("suggestions", SettingsSection.TYPING, "Подсказки", "строка слова варианты"),
    SettingEntry("autocap", SettingsSection.TYPING, "Автозаглавные", "большая буква предложение"),
    SettingEntry("double_space", SettingsSection.TYPING, "Двойной пробел — точка", "точка пробел"),
    SettingEntry("learning", SettingsSection.TYPING, "Обучение новым словам", "запоминать словарь"),
    SettingEntry("user_dict", SettingsSection.TYPING, "Личный словарь", "слова экспорт импорт tsv очистить"),
    SettingEntry("theme", SettingsSection.APPEARANCE, "Тема", "светлая тёмная система цвет"),
    SettingEntry("height", SettingsSection.APPEARANCE, "Высота клавиш", "размер масштаб"),
    SettingEntry("preview", SettingsSection.APPEARANCE, "Превью клавиши", "всплывающая буква"),
    SettingEntry("no_anim", SettingsSection.APPEARANCE, "Без анимаций", "скорость эффекты"),
    SettingEntry("haptic", SettingsSection.APPEARANCE, "Вибрация", "отклик haptic"),
    SettingEntry("sound", SettingsSection.APPEARANCE, "Звук нажатий", "щелчок аудио"),
    SettingEntry("perf", SettingsSection.PRIVACY, "Диагностика скорости", "память pss замеры p50 p95 отчёт"),
    SettingEntry("logcat_perf", SettingsSection.PRIVACY, "Писать замеры в logcat", "kbdperf лог"),
    SettingEntry("licenses", SettingsSection.PRIVACY, "Лицензии", "apache gpl cc-by-sa"),
    SettingEntry("about_ver", SettingsSection.ABOUT, "Версия приложения", "о приложении этап"),
)

class SettingsActivity : ComponentActivity() {
    private lateinit var prefs: Prefs
    private lateinit var userDict: UserDictionary
    private lateinit var userDictStore: UserDictStore
    private val ioExec = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)

        // При первом запуске, если клавиатура ещё не включена — открываем мастер.
        if (!prefs.onboardingCompleted && !ImeStatus.isEnabled(this)) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }

        userDict = UserDictionary()
        userDictStore = UserDictStore(this)
        val initialSection = intent?.getStringExtra(EXTRA_SECTION)

        setContent {
            var themeMode by remember { mutableStateOf(prefs.themeMode) }
            TezTheme(themeMode) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    SettingsRoot(
                        prefs = prefs,
                        userDict = userDict,
                        userDictStore = userDictStore,
                        ioExec = ioExec,
                        initialExtra = initialSection,
                        themeMode = themeMode,
                        onThemeChanged = {
                            themeMode = it
                            prefs.themeMode = it
                        },
                        onOpenOnboarding = {
                            startActivity(Intent(this, OnboardingActivity::class.java))
                        },
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        ioExec.shutdown()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SECTION = "section"
    }
}

private enum class SubScreen { NONE, USER_DICT, PERF, LICENSES }

@Composable
private fun SettingsRoot(
    prefs: Prefs,
    userDict: UserDictionary,
    userDictStore: UserDictStore,
    ioExec: java.util.concurrent.ExecutorService,
    initialExtra: String?,
    themeMode: ThemeMode,
    onThemeChanged: (ThemeMode) -> Unit,
    onOpenOnboarding: () -> Unit,
) {
    var activeSection by remember {
        mutableStateOf(if (initialExtra == "user_dict") SettingsSection.TYPING else null)
    }
    var subScreen by remember {
        mutableStateOf(if (initialExtra == "user_dict") SubScreen.USER_DICT else SubScreen.NONE)
    }
    var highlightId by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var dictVersion by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        ioExec.execute {
            userDictStore.loadInto(userDict)
            dictVersion++
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(horizontal = 16.dp),
    ) {
        // Верхняя панель.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (activeSection != null || subScreen != SubScreen.NONE) {
                TextButton(
                    onClick = {
                        if (subScreen != SubScreen.NONE) subScreen = SubScreen.NONE
                        else {
                            activeSection = null
                            highlightId = null
                        }
                    },
                ) { Text("← Назад") }
            }
            Text(
                text = when {
                    subScreen == SubScreen.USER_DICT -> "Личный словарь"
                    subScreen == SubScreen.PERF -> "Диагностика скорости"
                    subScreen == SubScreen.LICENSES -> "Лицензии"
                    activeSection != null -> activeSection!!.title
                    else -> BuildConfig.APP_NAME
                },
                style = MaterialTheme.typography.titleLarge,
            )
        }

        if (subScreen != SubScreen.NONE) {
            when (subScreen) {
                SubScreen.USER_DICT -> UserDictScreen(userDict, userDictStore, ioExec, dictVersion) { dictVersion++ }
                SubScreen.PERF -> PerfScreen(prefs)
                SubScreen.LICENSES -> LicensesScreen()
                SubScreen.NONE -> Unit
            }
            return@Column
        }

        val sec = activeSection
        if (sec == null) {
            // Главный экран настроек: поиск + 5 разделов.
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Поиск по настройкам") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            val q = searchQuery.trim().lowercase()
            if (q.isNotEmpty()) {
                val results = SEARCH_INDEX.filter {
                    it.title.lowercase().contains(q) || it.keywords.lowercase().contains(q)
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(results) { entry ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    activeSection = entry.section
                                    highlightId = entry.id
                                    searchQuery = ""
                                    if (entry.id == "user_dict") subScreen = SubScreen.USER_DICT
                                    if (entry.id == "perf") subScreen = SubScreen.PERF
                                    if (entry.id == "licenses") subScreen = SubScreen.LICENSES
                                }
                                .padding(vertical = 12.dp),
                        ) {
                            Text(entry.title, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                entry.section.title,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        HorizontalDivider()
                    }
                    if (results.isEmpty()) {
                        item {
                            Text(
                                "Ничего не найдено",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 16.dp),
                            )
                        }
                    }
                }
            } else {
                val ctx = LocalContext.current
                val enabled = ImeStatus.isEnabled(ctx)
                val selected = ImeStatus.isSelected(ctx)
                if (!enabled || !selected) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (!enabled) "Клавиатура ещё не включена" else "Клавиатура не выбрана",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            TextButton(onClick = onOpenOnboarding) { Text("Настроить") }
                        }
                    }
                }
                LazyColumn {
                    items(SettingsSection.entries) { section ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    activeSection = section
                                    highlightId = null
                                }
                                .padding(vertical = 16.dp),
                        ) {
                            Text(section.title, style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                section.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        HorizontalDivider()
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (sec) {
                    SettingsSection.LANGUAGES -> LanguagesSection(prefs, highlightId)
                    SettingsSection.TYPING -> TypingSection(prefs, highlightId) { subScreen = SubScreen.USER_DICT }
                    SettingsSection.APPEARANCE -> AppearanceSection(prefs, themeMode, onThemeChanged, highlightId)
                    SettingsSection.PRIVACY -> PrivacySection(
                        prefs = prefs,
                        highlightId = highlightId,
                        onOpenPerf = { subScreen = SubScreen.PERF },
                        onOpenLicenses = { subScreen = SubScreen.LICENSES },
                    )
                    SettingsSection.ABOUT -> AboutSection(onOpenOnboarding)
                }
            }
        }
    }
}

@Composable
private fun LanguagesSection(prefs: Prefs, highlightId: String?) {
    var enabledLangs by remember { mutableStateOf(prefs.enabledLangs.toSet()) }
    var showNumberRow by remember { mutableStateOf(prefs.showNumberRow) }

    HighlightBox(highlightId == "langs") {
        Column {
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
            Text(
                "В таджикской раскладке добавлен верхний ряд для букв ғ ӣ қ ӯ ҳ ҷ.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    HorizontalDivider()
    SwitchRow("Ряд цифр", "Показывать постоянный ряд 1–0 сверху", showNumberRow, highlightId == "num_row") {
        showNumberRow = it
        prefs.showNumberRow = it
    }
}

@Composable
private fun TypingSection(prefs: Prefs, highlightId: String?, onOpenUserDict: () -> Unit) {
    var autoCorrect by remember { mutableStateOf(prefs.autoCorrect) }
    var suggestions by remember { mutableStateOf(prefs.suggestions) }
    var autoCap by remember { mutableStateOf(prefs.autoCap) }
    var doubleSpace by remember { mutableStateOf(prefs.doubleSpacePeriod) }
    var learning by remember { mutableStateOf(prefs.learningEnabled) }

    SwitchRow("Автозамена", "Не трогает имена, email, ссылки и личный словарь", autoCorrect, highlightId == "autocorrect") {
        autoCorrect = it; prefs.autoCorrect = it
    }
    SwitchRow("Подсказки", "Три варианта в верхней строке", suggestions, highlightId == "suggestions") {
        suggestions = it; prefs.suggestions = it
    }
    SwitchRow("Автозаглавные", "Заглавная буква в начале предложения", autoCap, highlightId == "autocap") {
        autoCap = it; prefs.autoCap = it
    }
    SwitchRow("Двойной пробел — точка", "Ставит «. » при быстром двойном нажатии", doubleSpace, highlightId == "double_space") {
        doubleSpace = it; prefs.doubleSpacePeriod = it
    }
    SwitchRow("Обучение новым словам", "Запоминает слово после двух вводов", learning, highlightId == "learning") {
        learning = it; prefs.learningEnabled = it
    }
    HorizontalDivider()
    HighlightBox(highlightId == "user_dict") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenUserDict)
                .padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("Личный словарь", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Список слов, добавление, экспорт и импорт TSV",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("→", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun AppearanceSection(
    prefs: Prefs,
    themeMode: ThemeMode,
    onThemeChanged: (ThemeMode) -> Unit,
    highlightId: String?,
) {
    var heightScale by remember { mutableFloatStateOf(prefs.heightScale) }
    var keyPreview by remember { mutableStateOf(prefs.keyPreview) }
    var noAnim by remember { mutableStateOf(prefs.noAnimations) }
    var haptic by remember { mutableStateOf(prefs.hapticEnabled) }
    var sound by remember { mutableStateOf(prefs.soundEnabled) }

    HighlightBox(highlightId == "theme") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Тема", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ThemeMode.SYSTEM to "Система", ThemeMode.LIGHT to "Светлая", ThemeMode.DARK to "Тёмная")
                    .forEach { (mode, label) ->
                        FilterChip(selected = themeMode == mode, onClick = { onThemeChanged(mode) }, label = { Text(label) })
                    }
            }
        }
    }
    HorizontalDivider()
    HighlightBox(highlightId == "height") {
        Column {
            Text("Высота клавиш: ${(heightScale * 100).roundToInt()}%", style = MaterialTheme.typography.titleMedium)
            Slider(
                value = heightScale,
                onValueChange = { heightScale = it; prefs.heightScale = it },
                valueRange = 0.8f..1.3f,
            )
        }
    }
    HorizontalDivider()
    SwitchRow("Превью клавиши", "Показывать крупную букву над нажатой клавишей", keyPreview, highlightId == "preview") {
        keyPreview = it; prefs.keyPreview = it
    }
    SwitchRow("Без анимаций", "Мгновенная реакция без задержек", noAnim, highlightId == "no_anim") {
        noAnim = it; prefs.noAnimations = it
    }
    SwitchRow("Вибрация", "Системный тактильный отклик (без разрешения VIBRATE)", haptic, highlightId == "haptic") {
        haptic = it; prefs.hapticEnabled = it
    }
    SwitchRow("Звук нажатий", "Системный щелчок клавиш", sound, highlightId == "sound") {
        sound = it; prefs.soundEnabled = it
    }
}

@Composable
private fun PrivacySection(
    prefs: Prefs,
    highlightId: String?,
    onOpenPerf: () -> Unit,
    onOpenLicenses: () -> Unit,
) {
    var logcatPerf by remember { mutableStateOf(prefs.logcatPerf) }

    Text(
        "Клавиатура работает полностью офлайн и без аккаунта. В манифесте нет разрешения INTERNET.\n\n" +
            "Набранный текст не логируется. На устройстве хранятся только настройки, личный словарь " +
            "(если включено обучение), пары отмен автозамены и числовые агрегаты скорости.",
        style = MaterialTheme.typography.bodyMedium,
    )
    HorizontalDivider()
    HighlightBox(highlightId == "perf") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenPerf)
                .padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("Диагностика скорости", style = MaterialTheme.typography.titleMedium)
                Text("p50 / p95 / max и память PSS", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("→")
        }
    }
    SwitchRow("Писать замеры в logcat", "Тег KbdPerf, только числа", logcatPerf, highlightId == "logcat_perf") {
        logcatPerf = it; prefs.logcatPerf = it
    }
    HorizontalDivider()
    HighlightBox(highlightId == "licenses") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenLicenses)
                .padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Лицензии", style = MaterialTheme.typography.titleMedium)
            Text("→")
        }
    }
}

@Composable
private fun AboutSection(onOpenOnboarding: () -> Unit) {
    Text(BuildConfig.APP_NAME, style = MaterialTheme.typography.headlineSmall)
    Text("Версия: ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
    Text("Пакет: ${BuildConfig.APPLICATION_ID}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(8.dp))
    Text(
        "Этап 1: лёгкое Canvas-ядро, раскладки ru/tg/en, автозамена с отменой, личный словарь, мастер настройки и диагностика скорости.",
        style = MaterialTheme.typography.bodyMedium,
    )
    Spacer(Modifier.height(12.dp))
    OutlinedButton(onClick = onOpenOnboarding) {
        Text("Открыть мастер первой настройки")
    }
}

@Composable
private fun UserDictScreen(
    userDict: UserDictionary,
    store: UserDictStore,
    ioExec: java.util.concurrent.ExecutorService,
    version: Int,
    onChanged: () -> Unit,
) {
    val ctx = LocalContext.current
    var newWord by remember { mutableStateOf("") }
    val words = remember(version) { userDict.allWords() }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/tab-separated-values")
    ) { uri ->
        if (uri != null) {
            val content = userDict.toTsv()
            ioExec.execute {
                try {
                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                } catch (_: Throwable) {
                }
            }
            Toast.makeText(ctx, "Словарь экспортирован", Toast.LENGTH_SHORT).show()
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            ioExec.execute {
                try {
                    val text = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
                    val merged = userDict.fromTsv(text)
                    store.save(userDict)
                    onChanged()
                    (ctx as? ComponentActivity)?.runOnUiThread {
                        Toast.makeText(ctx, "Импортировано слов: $merged", Toast.LENGTH_SHORT).show()
                    }
                } catch (_: Throwable) {
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = newWord,
                onValueChange = { newWord = it },
                label = { Text("Новое слово") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = {
                    if (userDict.addUserWord(newWord)) {
                        newWord = ""
                        ioExec.execute { store.save(userDict) }
                        onChanged()
                    }
                },
            ) { Text("Добавить") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { exportLauncher.launch("tez-userdict.tsv") }) { Text("Экспорт") }
            OutlinedButton(onClick = { importLauncher.launch(arrayOf("text/*", "*/*")) }) { Text("Импорт") }
            TextButton(
                onClick = {
                    userDict.clearLearned()
                    ioExec.execute { store.save(userDict) }
                    onChanged()
                },
            ) { Text("Очистить выученное") }
        }
        Text(
            "Слов: ${words.size}. Заблокированных пар автозамены: ${userDict.blockedCount()}.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider()
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(words, key = { it.word }) { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(entry.word, style = MaterialTheme.typography.bodyLarge)
                        val tag = if ((entry.flags and UserDictionary.FLAG_USER_ADDED) != 0) "добавлено" else "выучено"
                        Text(tag, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(
                        onClick = {
                            userDict.removeWord(entry.word)
                            ioExec.execute { store.save(userDict) }
                            onChanged()
                        },
                    ) { Text("Удалить") }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun PerfScreen(prefs: Prefs) {
    val ctx = LocalContext.current
    var report by remember { mutableStateOf(buildPerfReport(ctx)) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(report, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { report = buildPerfReport(ctx) }) { Text("Обновить") }
            Button(
                onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("KbdPerf", report))
                    Toast.makeText(ctx, "Отчёт скопирован", Toast.LENGTH_SHORT).show()
                },
            ) { Text("Скопировать отчёт") }
        }
        var logcat by remember { mutableStateOf(prefs.logcatPerf) }
        SwitchRow("Писать замеры в logcat", "Тег KbdPerf", logcat, false) {
            logcat = it; prefs.logcatPerf = it
        }
    }
}

private fun buildPerfReport(ctx: Context): String {
    val saved = PerfMonitor.readSavedReport(ctx)
    val pssLine = try {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = am?.getProcessMemoryInfo(intArrayOf(Process.myPid()))
        if (info != null && info.isNotEmpty()) "\nПамять процесса (PSS): %.1f МБ (цель ≤80)".format(info[0].totalPss / 1024f) else ""
    } catch (_: Throwable) {
        ""
    }
    return "$saved$pssLine"
}

@Composable
private fun LicensesScreen() {
    val ctx = LocalContext.current
    val text = remember {
        try {
            ctx.assets.open("LICENSES.md").use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (_: Throwable) {
            "Файл LICENSES.md не найден."
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    highlighted: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    HighlightBox(highlighted) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onCheckedChange(!checked) }
                .padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

@Composable
private fun HighlightBox(highlighted: Boolean, content: @Composable () -> Unit) {
    val bg = if (highlighted) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.background
    Surface(color = bg, modifier = Modifier.fillMaxWidth()) {
        content()
    }
}
