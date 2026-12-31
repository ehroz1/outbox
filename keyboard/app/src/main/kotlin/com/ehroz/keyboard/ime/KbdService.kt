package com.ehroz.keyboard.ime

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.StrictMode
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import com.ehroz.keyboard.BuildConfig
import com.ehroz.keyboard.core.autocorrect.EditorPolicy
import com.ehroz.keyboard.core.dict.DictionaryReader
import com.ehroz.keyboard.core.dict.StaticTrie
import com.ehroz.keyboard.core.dict.UserDictionary
import com.ehroz.keyboard.core.geometry.ProximityMap
import com.ehroz.keyboard.core.input.InputController
import com.ehroz.keyboard.core.layout.EnterAction
import com.ehroz.keyboard.core.layout.KeyboardLayout
import com.ehroz.keyboard.core.layout.Lang
import com.ehroz.keyboard.core.layout.LayoutMode
import com.ehroz.keyboard.data.Prefs
import com.ehroz.keyboard.data.UserDictStore
import com.ehroz.keyboard.settings.SettingsActivity
import java.util.EnumMap

/**
 * Системный метод ввода (IME).
 * Порядок старта: тема + раскладка → первый кадр → в фоне (kbd-io) словарь активного языка и личный словарь.
 */
class KbdService : InputMethodService() {

    private lateinit var prefs: Prefs
    private lateinit var perf: PerfMonitor
    private lateinit var userDict: UserDictionary
    private lateinit var userDictStore: UserDictStore
    private lateinit var sink: InputConnectionSink
    private lateinit var controller: InputController
    private lateinit var suggestThread: SuggestThread
    private lateinit var ioThread: HandlerThread
    private lateinit var ioHandler: Handler
    private val mainHandler = Handler(Looper.getMainLooper())

    private var keyboardView: KeyboardView? = null
    private var currentInputType: Int = 0
    private var dictsLoadScheduled = false
    private var userDictLoaded = false
    private val tries = EnumMap<Lang, StaticTrie>(Lang::class.java)
    private val loadingLangs = HashSet<Lang>()
    private var lastComposingEnd = -1

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        val kv = keyboardView ?: return@OnSharedPreferenceChangeListener
        kv.reloadPrefs()
        suggestThread.autoCorrectEnabled = prefs.autoCorrect
        if (key == Prefs.KEY_ACTIVE_LANG) {
            ensureDictLoaded(prefs.activeLang)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .detectNetwork()
                    .penaltyLog()
                    .build()
            )
        }
        prefs = Prefs(this)
        perf = PerfMonitor(this).apply {
            markProcessStartedForIme()
            logcatEnabled = prefs.logcatPerf
        }
        userDict = UserDictionary()
        userDictStore = UserDictStore(this)
        ioThread = HandlerThread("kbd-io", Thread.MIN_PRIORITY + 1).apply { start() }
        ioHandler = Handler(ioThread.looper)

        sink = InputConnectionSink(
            icProvider = { currentInputConnection },
            inputTypeProvider = { currentInputType },
        )
        controller = InputController(sink, userDict).apply {
            autoCorrectEnabled = prefs.autoCorrect
            suggestionsEnabled = prefs.suggestions
            autoCapEnabled = prefs.autoCap
            doubleSpacePeriodEnabled = prefs.doubleSpacePeriod
            learningEnabled = prefs.learningEnabled
            onStateChanged = {
                keyboardView?.invalidate()
            }
        }
        suggestThread = SuggestThread(
            userDict = userDict,
            perf = perf,
            mainHandler = mainHandler,
            onResult = { result ->
                controller.applySuggestResult(result)
            },
        )
        suggestThread.attachSlots(controller.suggestSlots)
        suggestThread.autoCorrectEnabled = prefs.autoCorrect
        controller.suggestDispatcher = com.ehroz.keyboard.core.input.SuggestDispatcher { slot ->
            val kv = keyboardView
            if (kv != null) {
                suggestThread.slotWidthPx = kv.getStripSlotWidthPx()
                suggestThread.textSizePx = kv.getStripTextSizePx()
            }
            suggestThread.dispatch(slot)
        }
        prefs.registerListener(prefListener)
    }

    override fun onCreateInputView(): View {
        val kv = KeyboardView(
            context = this,
            controller = controller,
            prefs = prefs,
            perf = perf,
            sink = sink,
            callbacks = object : KeyboardView.Callbacks {
                override fun onLangChanged(lang: Lang) {
                    applyLoadedTrieOrLoad(lang)
                }

                override fun onShowSystemImePicker() {
                    val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    imm?.showInputMethodPicker()
                }

                override fun onOpenSettings(sectionId: String?) {
                    val intent = Intent(this@KbdService, SettingsActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        if (sectionId != null) putExtra(SettingsActivity.EXTRA_SECTION, sectionId)
                    }
                    startActivity(intent)
                }

                override fun onHideKeyboard() {
                    requestHideSelf(0)
                }

                override fun onThemeChanged() {
                    // Тема уже обновлена во view и сохранена в prefs.
                }

                override fun onLayoutChanged(layout: KeyboardLayout) {
                    // ProximityMap создаётся один раз при смене раскладки, не на каждый кадр.
                    suggestThread.proximity = ProximityMap(layout)
                }
            },
        )
        keyboardView = kv
        suggestThread.proximity = ProximityMap(kv.getCurrentLayout())
        suggestThread.textSizePx = kv.getStripTextSizePx()

        // Грузим словарь и личный словарь ТОЛЬКО после первого кадра.
        if (!dictsLoadScheduled) {
            dictsLoadScheduled = true
            kv.post {
                val active = prefs.activeLang
                ensureDictLoaded(active)
                loadUserDictAsync()
            }
        }
        return kv
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        perf.beginShowTrace()
        currentInputType = info?.inputType ?: 0
        val policy = parseEditorPolicy(info)
        val enterAction = parseEnterAction(info, policy.multiLine)
        val mode = parseLayoutMode(info)

        controller.startInput(policy, enterAction)
        suggestThread.editorPolicy = policy
        lastComposingEnd = -1

        val kv = keyboardView
        if (kv != null) {
            kv.reloadPrefs()
            kv.setEditorMode(mode)
            kv.invalidate()
        }
        applyLoadedTrieOrLoad(prefs.activeLang)
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        // Если курсор перемещён вне нашего текущего составного слова — сбрасываем его.
        if (controller.hasComposingWord()) {
            if (candidatesEnd != -1 && newSelEnd != candidatesEnd) {
                controller.onExternalSelectionChange()
            } else if (candidatesStart == -1 && candidatesEnd == -1 && lastComposingEnd != -1) {
                controller.onExternalSelectionChange()
            }
        }
        lastComposingEnd = candidatesEnd
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        keyboardView?.resetPanels()
        ioHandler.post {
            userDictStore.saveIfDirty(userDict)
            if (perf.shouldFlush()) {
                perf.flushToDisk()
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        keyboardView?.updateThemeFromPrefs()
        keyboardView?.requestLayout()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
        ) {
            val active = prefs.activeLang
            synchronized(tries) {
                val it = tries.entries.iterator()
                while (it.hasNext()) {
                    val entry = it.next()
                    if (entry.key != active) it.remove()
                }
            }
        }
    }

    override fun onDestroy() {
        prefs.unregisterListener(prefListener)
        ioHandler.post {
            userDictStore.saveIfDirty(userDict)
            perf.flushToDisk()
        }
        suggestThread.quit()
        ioThread.quitSafely()
        super.onDestroy()
    }

    /** Доступ для unit-тестов (Robolectric). */
    internal fun currentPolicyForTest(): EditorPolicy = controller.editorPolicy

    private fun applyLoadedTrieOrLoad(lang: Lang) {
        val loaded = synchronized(tries) { tries[lang] }
        if (loaded != null) {
            controller.activeTrie = loaded
            suggestThread.trie = loaded
        } else {
            controller.activeTrie = StaticTrie.EMPTY
            suggestThread.trie = StaticTrie.EMPTY
            ensureDictLoaded(lang)
        }
    }

    private fun ensureDictLoaded(lang: Lang) {
        synchronized(tries) {
            if (tries.containsKey(lang) || loadingLangs.contains(lang)) return
            loadingLangs.add(lang)
        }
        ioHandler.post {
            val trie = try {
                assets.open("dict/${lang.code}.dict").use { DictionaryReader.read(it) }
            } catch (_: Throwable) {
                StaticTrie.EMPTY
            }
            synchronized(tries) {
                loadingLangs.remove(lang)
                tries[lang] = trie
            }
            mainHandler.post {
                if (prefs.activeLang == lang) {
                    controller.activeTrie = trie
                    suggestThread.trie = trie
                }
            }
        }
    }

    private fun loadUserDictAsync() {
        if (userDictLoaded) return
        userDictLoaded = true
        ioHandler.post {
            userDictStore.loadInto(userDict)
        }
    }

    companion object {
        fun parseEditorPolicy(info: EditorInfo?): EditorPolicy {
            if (info == null) return EditorPolicy()
            val inputType = info.inputType
            val klass = inputType and InputType.TYPE_MASK_CLASS
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            val flags = inputType and InputType.TYPE_MASK_FLAGS

            val isPassword = (klass == InputType.TYPE_CLASS_TEXT && (
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                )) || (klass == InputType.TYPE_CLASS_NUMBER &&
                variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)

            val isEmail = klass == InputType.TYPE_CLASS_TEXT && (
                variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
                )
            val isUri = klass == InputType.TYPE_CLASS_TEXT && variation == InputType.TYPE_TEXT_VARIATION_URI
            val isPersonName = klass == InputType.TYPE_CLASS_TEXT && variation == InputType.TYPE_TEXT_VARIATION_PERSON_NAME
            val isFilter = klass == InputType.TYPE_CLASS_TEXT && variation == InputType.TYPE_TEXT_VARIATION_FILTER
            val isPostal = klass == InputType.TYPE_CLASS_TEXT && variation == InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS
            val noSuggestions = (flags and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0
            val multiLine = (flags and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
            val noPersonalized = (info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0

            val autoCapChars = (flags and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0
            val autoCapWords = (flags and InputType.TYPE_TEXT_FLAG_CAP_WORDS) != 0
            val autoCapSentences = (flags and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) != 0

            return EditorPolicy(
                isPassword = isPassword,
                isEmail = isEmail,
                isUri = isUri,
                isPersonName = isPersonName,
                isFilter = isFilter,
                isPostalAddress = isPostal,
                noSuggestions = noSuggestions,
                noPersonalizedLearning = noPersonalized,
                multiLine = multiLine,
                autoCapSentences = autoCapSentences,
                autoCapWords = autoCapWords,
                autoCapChars = autoCapChars,
            )
        }

        fun parseLayoutMode(info: EditorInfo?): LayoutMode {
            if (info == null) return LayoutMode.ALPHA
            return when (info.inputType and InputType.TYPE_MASK_CLASS) {
                InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_DATETIME -> LayoutMode.NUMBER
                InputType.TYPE_CLASS_PHONE -> LayoutMode.PHONE
                else -> LayoutMode.ALPHA
            }
        }

        fun parseEnterAction(info: EditorInfo?, multiLine: Boolean): EnterAction {
            if (info == null) return EnterAction.NEWLINE
            val opts = info.imeOptions
            if (multiLine || (opts and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0) {
                return EnterAction.NEWLINE
            }
            return when (opts and EditorInfo.IME_MASK_ACTION) {
                EditorInfo.IME_ACTION_GO -> EnterAction.GO
                EditorInfo.IME_ACTION_SEARCH -> EnterAction.SEARCH
                EditorInfo.IME_ACTION_SEND -> EnterAction.SEND
                EditorInfo.IME_ACTION_NEXT -> EnterAction.NEXT
                EditorInfo.IME_ACTION_DONE -> EnterAction.DONE
                else -> EnterAction.NEWLINE
            }
        }
    }
}
