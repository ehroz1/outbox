# Архитектура и разрешения клавиатуры «Тез» (рабочее название)

## 1. Модули
- **`:core`** (чистый Kotlin/JVM, без Android-зависимостей):
  - `layout/`: описания раскладок (`ru`, `tg`, `en`, символы 1/2, цифровая/телефонная).
  - `geometry/`: `KeyGeometry` (плоские `FloatArray` без аллокаций в `hitTest`, заготовленные `hitDx`/`hitDy` для будущей карты ошибок) и `ProximityMap` для штрафов Дамерау–Левенштейна.
  - `dict/`: `DictionaryReader` (бинарный формат `KBD1`), `StaticTrie` (плоские массивы `CharArray` / `IntArray` / `ByteArray` без объектов узлов), `UserDictionary` (личные/выученные слова, заблокированные пары отмен, TSV экспорт/импорт).
  - `suggest/`: `Suggester` (префикс + Дамерау–Левенштейн с учётом соседних клавиш, `е/ё`, пар `tg↔ru`, лимит узлов 200 000) и `TextFitter`.
  - `autocorrect/`: `AutoCorrectPolicy` (исключения: пароли, email, URL, имена, цифры, аббревиатуры, личный и основной словарь, блокировки, низкая уверенность).
  - `input/`: `InputController` и интерфейс `InputSink` (составное слово в переиспользуемом `StringBuilder`, Shift/CapsLock, двойной пробел, отмена автозамены по Backspace, обучение, свайп по пробелу, кольцо из 4 слотов для неблокирующей очереди подсказок).
  - Быстро тестируется на JVM (JUnit 4).

- **`:app`**:
  - `ime/`: `KbdService` (`InputMethodService`), `KeyboardView` (один `View` на `Canvas` — рисует строку подсказок, клавиши, превью, всплывающие символы долгого нажатия и панели меню/языка/правки), `InputConnectionSink`, `SuggestThread` (`HandlerThread`), `PerfMonitor` (кольцевые буферы, без логирования текста).
  - `settings/`: Compose (Material 3) — `SettingsActivity` (5 разделов + поиск) и мастер `OnboardingActivity` (3 экрана).
  - `data/`: `Prefs` (`SharedPreferences` для лёгких настроек), `UserDictStore` (`AtomicFile` TSV в фоновом потоке `kbd-io`).

- **`:benchmark`**: Macrobenchmark (`ImeShowBenchmark`) и генератор Baseline Profile (`BaselineProfileGenerator`). Запускается только на физическом Android-устройстве или эмуляторе с KVM.

- **Будущие модули с ленивой загрузкой**:
  - `:asr` (TinyASR через JNI, этап 2)
  - умный буфер (этап 4)
  - ИИ-клиенты и ключи через Android Keystore (этап 5)
  - мини-плагины в песочнице (этап 7)

## 2. Потоки и порядок старта
- **Главный поток (`main`)**: только обработка касаний, отрисовка `Canvas` и вызовы `InputConnection`. Без сети, диска и тяжёлых вычислений.
- **`kbd-suggest`**: фоновый `HandlerThread` для расчёта подсказок и автозамены. Ввод букв никогда не ждёт результата.
- **`kbd-io`**: фоновый поток для загрузки `.dict`, чтения/сохранения личного словаря и периодического сброса агрегатов `PerfMonitor`.

Порядок старта:
1. `KbdService.onCreate()`: только `Prefs` и тема.
2. `KbdService.onCreateInputView()`: один `KeyboardView` с раскладкой в коде → первый кадр.
3. После первого кадра (`post`): на `kbd-io` грузится `.dict` активного языка, затем личный словарь.
4. Остальные языки подгружаются по запросу при переключении; при `onTrimMemory` неактивные словари выгружаются.

## 3. Разрешения по этапам
В `AndroidManifest.xml` всегда включены только разрешения текущего этапа.

| Этап | Разрешения | Зачем и особенности |
|---|---|---|
| **1 (текущий)** | **Нет пользовательских разрешений** (нет даже `INTERNET`). У `KbdService` — системная защита `android.permission.BIND_INPUT_METHOD`. | Вибрация идёт через `View.performHapticFeedback` (без `VIBRATE`). Экспорт/импорт словаря через SAF (без доступа к памяти). |
| **2** | `RECORD_AUDIO` (runtime), `INTERNET`, `ACCESS_NETWORK_STATE` | Диктовка TinyASR (русский встроен, таджикский скачивается по кнопке). Диалог `RECORD_AUDIO` показывает прозрачная `Activity` при первом нажатии микрофона. |
| **5** | `INTERNET` | Только явный запрос к выбранному ИИ-провайдеру (Gemini, Groq, OpenAI, свой HTTPS). |
| **6** | Без новых опасных разрешений (`<queries>` с `MAIN/LAUNCHER` для иконки активного приложения) | `packageName` даёт `EditorInfo`. Без `QUERY_ALL_PACKAGES`. Режим «на ходу» по акселерометру без `ACTIVITY_RECOGNITION`. |
| **7** | `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, опционально `POST_NOTIFICATIONS` | Плавающая кнопка диктовки. Вставка текста идёт через `InputConnection` активного `KbdService` (без `AccessibilityService`). |

**Никогда не запрашиваются:** контакты, хранилище, геолокация, скриншоты. Чтение буфера обмена на Android 10+ доступно активной IME без разрешений.

`android:allowBackup="false"` — настройки и личный словарь не уходят в облачную резервную копию; для переноса предусмотрен экспорт.
