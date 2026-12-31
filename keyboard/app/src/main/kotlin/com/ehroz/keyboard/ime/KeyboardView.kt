package com.ehroz.keyboard.ime

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import androidx.core.content.ContextCompat
import com.ehroz.keyboard.R
import com.ehroz.keyboard.core.geometry.KeyGeometry
import com.ehroz.keyboard.core.input.InputController
import com.ehroz.keyboard.core.layout.EnterAction
import com.ehroz.keyboard.core.layout.Key
import com.ehroz.keyboard.core.layout.KeyCodes
import com.ehroz.keyboard.core.layout.KeyType
import com.ehroz.keyboard.core.layout.KeyboardLayout
import com.ehroz.keyboard.core.layout.Lang
import com.ehroz.keyboard.core.layout.LayoutMode
import com.ehroz.keyboard.core.layout.Layouts
import com.ehroz.keyboard.core.layout.ShiftState
import com.ehroz.keyboard.data.MenuAction
import com.ehroz.keyboard.data.Prefs
import com.ehroz.keyboard.data.ThemeMode
import kotlin.math.abs

/**
 * Единственный View клавиатуры, рисующий ВСЁ на Canvas:
 * - верхнюю тонкую строку (40dp) с иконками или 3 подсказками (в пароле — только замок);
 * - плоские клавиши без теней и градиентов;
 * - всплывающее превью клавиши и символы долгого нажатия (выбор скольжением);
 * - панели «Меню», «Язык» и «Правка» на месте клавиш без изменения высоты клавиатуры.
 *
 * Правило: в onDraw и onTouchEvent нет аллокаций, итераторов, лямбд и boxing.
 */
class KeyboardView(
    context: Context,
    private val controller: InputController,
    private val prefs: Prefs,
    private val perf: PerfMonitor,
    private val sink: InputConnectionSink,
    private val callbacks: Callbacks,
) : View(context) {

    interface Callbacks {
        fun onLangChanged(lang: Lang)
        fun onShowSystemImePicker()
        fun onOpenSettings(sectionId: String?)
        fun onHideKeyboard()
        fun onThemeChanged()
        fun onLayoutChanged(layout: KeyboardLayout)
    }

    enum class Panel { NONE, MENU, LANGUAGE, EDIT }

    private val density = context.resources.displayMetrics.density
    private val scaledDensity = context.resources.displayMetrics.scaledDensity
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    // Настройки в быстрых примитивных полях (без чтения SharedPreferences в onDraw/onTouch).
    private var theme: KbdTheme = KbdTheme.LIGHT
    private var currentLang: Lang = prefs.activeLang
    private var enabledLangs: Array<Lang> = prefs.enabledLangs.toTypedArray()
    private var layoutMode: LayoutMode = LayoutMode.ALPHA
    private var showNumberRow: Boolean = prefs.showNumberRow
    private var heightScale: Float = prefs.heightScale
    private var keyPreviewEnabled: Boolean = prefs.keyPreview
    private var noAnimations: Boolean = prefs.noAnimations
    private var hapticEnabled: Boolean = prefs.hapticEnabled
    private var soundEnabled: Boolean = prefs.soundEnabled
    private var pinnedActions: Array<MenuAction> = prefs.pinnedActions.toTypedArray()

    private var activePanel: Panel = Panel.NONE
    private var navBarBottomInsetPx: Int = 0
    private var isLandscape: Boolean = false
    private var stripHeightPx: Float = dp(40f)
    private var baseRowHeightPx: Float = dp(54f)
    private var keyGapXPx: Float = dp(4.5f)
    private var keyGapYPx: Float = dp(7f)
    private var sidePaddingPx: Float = dp(3f)
    private var keyRadiusPx: Float = dp(6f)
    private var spaceSwipeStepPx: Float = dp(12f)
    private var longPressSlopPx: Float = dp(10f)
    private var touchSlopSpacePx: Float = dp(8f)

    private var layout: KeyboardLayout = Layouts.get(currentLang, layoutMode, enabledLangs.size > 1, showNumberRow)
    private var geometry: KeyGeometry? = null
    private var keysAreaHeightPx: Float = 0f

    // Заранее созданные Paint и Rect/RectF.
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = sp(24f)
    }
    private val funcLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = sp(14f)
    }
    private val spaceLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = sp(13f)
    }
    private val stripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = sp(15f)
    }
    private val stripBoldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = sp(15f)
        typeface = Typeface.DEFAULT_BOLD
    }
    private val previewPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = sp(32f)
    }
    private val popupTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = sp(22f)
    }
    private val panelLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = sp(13f)
    }

    private val rect = RectF()
    private val previewRect = RectF()
    private val popupRect = RectF()
    private val iconRect = Rect()

    // Заранее загруженные векторные иконки.
    private val icShift = loadIcon(R.drawable.ic_shift)
    private val icShiftFilled = loadIcon(R.drawable.ic_shift_filled)
    private val icShiftLock = loadIcon(R.drawable.ic_shift_lock)
    private val icBackspace = loadIcon(R.drawable.ic_backspace)
    private val icEnter = loadIcon(R.drawable.ic_enter)
    private val icDone = loadIcon(R.drawable.ic_done)
    private val icSearch = loadIcon(R.drawable.ic_search)
    private val icSend = loadIcon(R.drawable.ic_send)
    private val icNext = loadIcon(R.drawable.ic_next)
    private val icLang = loadIcon(R.drawable.ic_lang)
    private val icMenu = loadIcon(R.drawable.ic_menu_grid)
    private val icBack = loadIcon(R.drawable.ic_back)
    private val icLock = loadIcon(R.drawable.ic_lock)
    private val icTheme = loadIcon(R.drawable.ic_theme)
    private val icEdit = loadIcon(R.drawable.ic_edit)
    private val icDict = loadIcon(R.drawable.ic_dict)
    private val icSettings = loadIcon(R.drawable.ic_settings)
    private val icHide = loadIcon(R.drawable.ic_hide)
    private val icArrowLeft = loadIcon(R.drawable.ic_arrow_left)
    private val icArrowRight = loadIcon(R.drawable.ic_arrow_right)
    private val icArrowUp = loadIcon(R.drawable.ic_arrow_up)
    private val icArrowDown = loadIcon(R.drawable.ic_arrow_down)
    private val icSelectAll = loadIcon(R.drawable.ic_select_all)
    private val icCopy = loadIcon(R.drawable.ic_copy)
    private val icCut = loadIcon(R.drawable.ic_cut)
    private val icPaste = loadIcon(R.drawable.ic_paste)

    // Массивы мультитача (без HashMap/boxing).
    private val maxPointers = 8
    private val pointerIds = IntArray(maxPointers) { -1 }
    private val pointerKeyIdx = IntArray(maxPointers) { -1 }
    private val pointerDownX = FloatArray(maxPointers)
    private val pointerDownY = FloatArray(maxPointers)
    private val pointerLastX = FloatArray(maxPointers)
    private val pointerSpaceSwiping = BooleanArray(maxPointers)
    private val pointerLongPressed = BooleanArray(maxPointers)
    private val pointerInStrip = BooleanArray(maxPointers)
    private val pointerInPanel = BooleanArray(maxPointers)
    private val pointerPanelSlot = IntArray(maxPointers) { -1 }

    // Состояние превью и всплывающих символов долгого нажатия.
    private var previewKeyIdx = -1
    private var previewAlpha = 0
    private var previewFadeEndMs = 0L
    private var popupActive = false
    private var popupPointerSlot = -1
    private var popupChars = ""
    private var popupSelectedIdx = 0
    private var popupAnchorX = 0f
    private var popupAnchorY = 0f
    private var popupCellW = dp(42f)
    private var popupCellH = dp(46f)

    // Состояние удержания Backspace и долгого нажатия.
    private var longPressSlot = -1
    private var backspacePointerSlot = -1
    private var backspaceRepeatCount = 0

    // Предустановленные таблицы для панелей (без аллокаций в onDraw).
    private val menuItems = arrayOf(
        MenuAction.LANGUAGE,
        MenuAction.THEME,
        MenuAction.EDIT,
        MenuAction.USER_DICT,
        MenuAction.SETTINGS,
        MenuAction.HIDE,
    )
    private val editLabels = arrayOf("←", "↑", "↓", "→", "Всё", "Копир.", "Вырез.", "Встав.")
    private val editIcons = arrayOf(icArrowLeft, icArrowUp, icArrowDown, icArrowRight, icSelectAll, icCopy, icCut, icPaste)
    private val langLabels = arrayOf("Русский", "Тоҷикӣ", "English")
    private val langValues = arrayOf(Lang.RU, Lang.TG, Lang.EN)

    private var lastDrawTriggerWasKeyDown = false

    // Заготовленные Runnable.
    private val longPressRunnable = Runnable { handleLongPress() }
    private val backspaceRepeatRunnable = object : Runnable {
        override fun run() {
            if (backspacePointerSlot >= 0) {
                controller.onBackspace()
                if (hapticEnabled && backspaceRepeatCount % 2 == 0) {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                backspaceRepeatCount++
                invalidate()
                mainHandler.postDelayed(this, BACKSPACE_REPEAT_MS)
            }
        }
    }
    private val hidePreviewRunnable = Runnable {
        previewKeyIdx = -1
        previewAlpha = 0
        invalidate()
    }

    init {
        isClickable = true
        isFocusable = false
        isHapticFeedbackEnabled = true
        updateThemeFromPrefs()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            isForceDarkAllowed = false
        }
    }

    fun getStripTextSizePx(): Float = stripPaint.textSize

    fun getStripSlotWidthPx(): Float {
        val w = width.toFloat().coerceAtLeast(dp(320f))
        return (w / 3f) - dp(12f)
    }

    fun reloadPrefs() {
        enabledLangs = prefs.enabledLangs.toTypedArray()
        currentLang = prefs.activeLang
        if (!enabledLangs.contains(currentLang)) currentLang = enabledLangs[0]
        showNumberRow = prefs.showNumberRow
        val newScale = prefs.heightScale
        val heightChanged = newScale != heightScale
        heightScale = newScale
        keyPreviewEnabled = prefs.keyPreview
        noAnimations = prefs.noAnimations
        hapticEnabled = prefs.hapticEnabled
        soundEnabled = prefs.soundEnabled
        pinnedActions = prefs.pinnedActions.toTypedArray()
        controller.autoCorrectEnabled = prefs.autoCorrect
        controller.suggestionsEnabled = prefs.suggestions
        controller.autoCapEnabled = prefs.autoCap
        controller.doubleSpacePeriodEnabled = prefs.doubleSpacePeriod
        controller.learningEnabled = prefs.learningEnabled
        perf.logcatEnabled = prefs.logcatPerf
        updateThemeFromPrefs()
        rebuildLayout(forceMeasure = heightChanged)
        invalidate()
    }

    fun updateThemeFromPrefs() {
        val mode = prefs.themeMode
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        theme = when (mode) {
            ThemeMode.LIGHT -> KbdTheme.LIGHT
            ThemeMode.DARK -> KbdTheme.DARK
            ThemeMode.SYSTEM -> if (night) KbdTheme.DARK else KbdTheme.LIGHT
        }
        invalidate()
    }

    fun setEditorMode(mode: LayoutMode) {
        layoutMode = mode
        activePanel = Panel.NONE
        popupActive = false
        rebuildLayout(forceMeasure = true)
        invalidate()
    }

    fun switchLanguage(lang: Lang) {
        currentLang = lang
        prefs.activeLang = lang
        if (layoutMode == LayoutMode.SYMBOLS_1 || layoutMode == LayoutMode.SYMBOLS_2) {
            layoutMode = LayoutMode.ALPHA
        }
        activePanel = Panel.NONE
        rebuildLayout(forceMeasure = true)
        callbacks.onLangChanged(lang)
        invalidate()
    }

    fun getCurrentLayout(): KeyboardLayout = layout

    fun resetPanels() {
        activePanel = Panel.NONE
        popupActive = false
        previewKeyIdx = -1
        clearAllPointers()
        invalidate()
    }

    private fun rebuildLayout(forceMeasure: Boolean) {
        val oldRows = layout.rowCount
        layout = Layouts.get(currentLang, layoutMode, enabledLangs.size > 1, showNumberRow)
        callbacks.onLayoutChanged(layout)
        val w = width.toFloat()
        if (w > 0f) {
            recomputeGeometry(w)
        }
        if (forceMeasure || layout.rowCount != oldRows) {
            requestLayout()
        }
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val bottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            insets.getInsets(WindowInsets.Type.navigationBars()).bottom
        } else {
            @Suppress("DEPRECATION")
            insets.systemWindowInsetBottom
        }
        if (bottom != navBarBottomInsetPx) {
            navBarBottomInsetPx = bottom
            requestLayout()
        }
        return insets
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val orientFactor = if (isLandscape) 0.75f else 1.0f
        baseRowHeightPx = dp(54f) * heightScale * orientFactor
        val keysH = baseRowHeightPx * layout.rowCount
        keysAreaHeightPx = keysH
        val totalH = (stripHeightPx + keysH + navBarBottomInsetPx).toInt()
        setMeasuredDimension(width, totalH)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0) recomputeGeometry(w.toFloat())
    }

    private fun recomputeGeometry(w: Float) {
        val keysH = if (keysAreaHeightPx > 0f) keysAreaHeightPx else baseRowHeightPx * layout.rowCount
        geometry = KeyGeometry(
            layout = layout,
            width = w,
            height = keysH,
            topOffset = stripHeightPx,
            keyGapX = keyGapXPx,
            keyGapY = keyGapYPx,
            sidePadding = sidePaddingPx,
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 1. Общий фон (включая отступ navigationBars снизу).
        fillPaint.color = theme.background
        canvas.drawRect(0f, 0f, w, h, fillPaint)

        // 2. Верхняя тонкая строка.
        drawTopStrip(canvas, w)

        // 3. Основная область: либо клавиши, либо одна открытая панель.
        when (activePanel) {
            Panel.NONE -> drawKeys(canvas)
            Panel.MENU -> drawMenuPanel(canvas, w)
            Panel.LANGUAGE -> drawLanguagePanel(canvas, w)
            Panel.EDIT -> drawEditPanel(canvas, w)
        }

        // 4. Превью нажатой клавиши (рисуется внутри View; для верхнего ряда перекрывает строку подсказок).
        if (activePanel == Panel.NONE && keyPreviewEnabled && !popupActive && previewKeyIdx >= 0) {
            drawKeyPreview(canvas, previewKeyIdx)
        }

        // 5. Всплывающие символы долгого нажатия.
        if (popupActive && popupChars.isNotEmpty()) {
            drawPopupStrip(canvas, w)
        }

        // Замеры PerfMonitor (только числа).
        perf.onFirstDrawAfterShow()
        if (lastDrawTriggerWasKeyDown) {
            lastDrawTriggerWasKeyDown = false
            perf.onKeyDownDrawComplete()
        }
    }

    private fun drawTopStrip(canvas: Canvas, w: Float) {
        val sh = stripHeightPx
        // Тонкий разделитель снизу строки.
        fillPaint.color = theme.divider
        canvas.drawRect(0f, sh - dp(1f), w, sh, fillPaint)

        // В поле пароля подсказок нет — только значок замка слева и иконка меню/назад справа.
        if (controller.editorPolicy.isPassword) {
            val iconSize = dp(20f)
            drawIconCentered(canvas, icLock, dp(22f), sh * 0.5f, iconSize, theme.secondaryText)
            drawRightStripIcon(canvas, w, sh)
            return
        }

        // Если открыта панель — слева название панели, справа «←».
        if (activePanel != Panel.NONE) {
            panelLabelPaint.color = theme.text
            val title = when (activePanel) {
                Panel.MENU -> "Меню"
                Panel.LANGUAGE -> "Язык ввода"
                Panel.EDIT -> "Правка"
                Panel.NONE -> ""
            }
            val ty = sh * 0.5f - (panelLabelPaint.descent() + panelLabelPaint.ascent()) * 0.5f
            canvas.drawText(title, w * 0.5f, ty, panelLabelPaint)
            drawRightStripIcon(canvas, w, sh)
            return
        }

        val res = controller.latestResult
        val showSuggestions = controller.suggestionsEnabled &&
            controller.editorPolicy.suggestionsAllowed &&
            controller.hasComposingWord() &&
            (res.suggestions[0].isNotEmpty() || res.suggestions[1].isNotEmpty() || res.suggestions[2].isNotEmpty())

        if (showSuggestions) {
            val slotW = w / 3f
            val baseY = sh * 0.5f - (stripPaint.descent() + stripPaint.ascent()) * 0.5f
            for (i in 0 until 3) {
                val label = res.displayLabels[i]
                if (label.isEmpty()) continue
                val cx = slotW * i + slotW * 0.5f
                val isBold = res.boldIndex == i
                val isQuoted = res.isQuotedTypedIndex == i
                val p = if (isBold) stripBoldPaint else stripPaint
                p.color = when {
                    isBold && res.autoCorrectTo != null -> theme.accent
                    isQuoted -> theme.secondaryText
                    else -> theme.text
                }
                canvas.drawText(label, cx, baseY, p)
                if (i < 2) {
                    fillPaint.color = theme.divider
                    canvas.drawRect(slotW * (i + 1) - 0.5f, sh * 0.25f, slotW * (i + 1) + 0.5f, sh * 0.75f, fillPaint)
                }
            }
        } else {
            // Пустое поле: до 2 закреплённых иконок + меню всегда справа (всего ≤ 3).
            val iconSize = dp(22f)
            val slotW = dp(48f)
            val pinnedCount = pinnedActions.size
            for (i in 0 until pinnedCount) {
                val cx = slotW * 0.5f + i * slotW
                drawIconCentered(canvas, iconForMenuAction(pinnedActions[i]), cx, sh * 0.5f, iconSize, theme.text)
            }
            drawRightStripIcon(canvas, w, sh)
        }
    }

    private fun drawRightStripIcon(canvas: Canvas, w: Float, sh: Float) {
        val icon = if (activePanel != Panel.NONE) icBack else icMenu
        drawIconCentered(canvas, icon, w - dp(24f), sh * 0.5f, dp(22f), theme.text)
    }

    private fun drawKeys(canvas: Canvas) {
        val geom = geometry ?: return
        val flat = layout.flatKeys
        val shift = controller.getShiftState()
        val enterAction = controller.enterAction
        val multiLine = controller.editorPolicy.multiLine
        val radius = keyRadiusPx
        val count = geom.keyCount

        for (i in 0 until count) {
            val k = flat[i]
            val l = geom.left[i]
            val t = geom.top[i]
            val r = geom.right[i]
            val b = geom.bottom[i]
            val cx = geom.centerX[i]
            val cy = geom.centerY[i]
            val pressed = isKeyPressed(i)

            val isAccent = (k.type == KeyType.ENTER) || (k.type == KeyType.SHIFT && shift != ShiftState.OFF)
            val isFunc = k.type != KeyType.CHAR && k.type != KeyType.SPACE && k.type != KeyType.COMMA && k.type != KeyType.PERIOD

            fillPaint.color = when {
                isAccent -> if (pressed) theme.accentPressed else theme.accent
                isFunc -> if (pressed) theme.funcKeyPressedBg else theme.funcKeyBg
                else -> if (pressed) theme.keyPressedBg else theme.keyBg
            }

            rect.set(l, t, r, b)
            canvas.drawRoundRect(rect, radius, radius, fillPaint)

            val fg = if (isAccent) theme.onAccent else theme.text
            when (k.type) {
                KeyType.CHAR -> {
                    val txt = if (shift == ShiftState.OFF) k.label else k.shiftLabel
                    letterPaint.color = fg
                    val ty = cy - (letterPaint.descent() + letterPaint.ascent()) * 0.5f
                    canvas.drawText(txt, cx, ty, letterPaint)
                }
                KeyType.COMMA, KeyType.PERIOD -> {
                    letterPaint.color = fg
                    val ty = cy - (letterPaint.descent() + letterPaint.ascent()) * 0.5f
                    canvas.drawText(k.label, cx, ty, letterPaint)
                }
                KeyType.SPACE -> {
                    spaceLabelPaint.color = theme.secondaryText
                    val ty = cy - (spaceLabelPaint.descent() + spaceLabelPaint.ascent()) * 0.5f
                    canvas.drawText(k.label, cx, ty, spaceLabelPaint)
                }
                KeyType.SYMBOLS, KeyType.ALPHA, KeyType.SYM_PAGE -> {
                    funcLabelPaint.color = fg
                    val ty = cy - (funcLabelPaint.descent() + funcLabelPaint.ascent()) * 0.5f
                    canvas.drawText(k.label, cx, ty, funcLabelPaint)
                }
                KeyType.SHIFT -> {
                    val icon = when (shift) {
                        ShiftState.OFF -> icShift
                        ShiftState.ONCE -> icShiftFilled
                        ShiftState.LOCK -> icShiftLock
                    }
                    drawIconCentered(canvas, icon, cx, cy, dp(22f), fg)
                }
                KeyType.BACKSPACE -> drawIconCentered(canvas, icBackspace, cx, cy, dp(22f), fg)
                KeyType.LANG -> drawIconCentered(canvas, icLang, cx, cy, dp(21f), fg)
                KeyType.ENTER -> {
                    val icon = if (multiLine) icEnter else when (enterAction) {
                        EnterAction.DONE -> icDone
                        EnterAction.SEARCH -> icSearch
                        EnterAction.SEND -> icSend
                        EnterAction.NEXT -> icNext
                        EnterAction.GO -> icNext
                        EnterAction.NEWLINE -> icEnter
                    }
                    drawIconCentered(canvas, icon, cx, cy, dp(22f), fg)
                }
            }
        }
    }

    private fun drawMenuPanel(canvas: Canvas, w: Float) {
        val top = stripHeightPx + dp(8f)
        val areaH = (keysAreaHeightPx - dp(16f)).coerceAtLeast(1f)
        val pad = dp(8f)
        val gap = dp(8f)
        val cols = 3
        val rows = 2
        val cellW = (w - pad * 2f - gap * (cols - 1)) / cols
        val cellH = (areaH - gap * (rows - 1)) / rows
        val radius = dp(8f)
        val iconSize = dp(28f)

        for (i in 0 until menuItems.size) {
            val action = menuItems[i]
            val c = i % cols
            val r = i / cols
            val l = pad + c * (cellW + gap)
            val t = top + r * (cellH + gap)
            rect.set(l, t, l + cellW, t + cellH)
            fillPaint.color = theme.panelTileBg
            canvas.drawRoundRect(rect, radius, radius, fillPaint)

            // Индикатор закрепления (маленькая точка в правом верхнем углу).
            if (isPinned(action)) {
                fillPaint.color = theme.accent
                canvas.drawCircle(l + cellW - dp(12f), t + dp(12f), dp(4f), fillPaint)
            }

            drawIconCentered(canvas, iconForMenuAction(action), l + cellW * 0.5f, t + cellH * 0.39f, iconSize, theme.text)
            panelLabelPaint.color = theme.text
            val ty = t + cellH * 0.72f - (panelLabelPaint.descent() + panelLabelPaint.ascent()) * 0.5f
            canvas.drawText(action.label, l + cellW * 0.5f, ty, panelLabelPaint)
        }
    }

    private fun drawLanguagePanel(canvas: Canvas, w: Float) {
        val top = stripHeightPx + dp(16f)
        val areaH = (keysAreaHeightPx - dp(32f)).coerceAtLeast(1f)
        val pad = dp(16f)
        val gap = dp(10f)
        val count = langValues.size
        val rowH = ((areaH - gap * (count - 1)) / count).coerceAtMost(dp(64f))
        val startY = top + (areaH - (rowH * count + gap * (count - 1))) * 0.5f
        val radius = dp(8f)

        for (i in 0 until count) {
            val lv = langValues[i]
            val isActive = lv == currentLang
            val isEnabled = isLangEnabled(lv)
            val t = startY + i * (rowH + gap)
            rect.set(pad, t, w - pad, t + rowH)
            fillPaint.color = if (isActive) theme.accent else theme.panelTileBg
            canvas.drawRoundRect(rect, radius, radius, fillPaint)
            letterPaint.color = when {
                isActive -> theme.onAccent
                isEnabled -> theme.text
                else -> theme.secondaryText
            }
            val ty = t + rowH * 0.5f - (letterPaint.descent() + letterPaint.ascent()) * 0.5f
            canvas.drawText(langLabels[i], w * 0.5f, ty, letterPaint)
        }
    }

    private fun drawEditPanel(canvas: Canvas, w: Float) {
        val top = stripHeightPx + dp(8f)
        val areaH = (keysAreaHeightPx - dp(16f)).coerceAtLeast(1f)
        val pad = dp(8f)
        val gap = dp(8f)
        val cols = 4
        val rows = 2
        val cellW = (w - pad * 2f - gap * (cols - 1)) / cols
        val cellH = (areaH - gap * (rows - 1)) / rows
        val radius = dp(8f)
        val iconSize = dp(24f)

        for (i in 0 until 8) {
            val c = i % cols
            val r = i / cols
            val l = pad + c * (cellW + gap)
            val t = top + r * (cellH + gap)
            rect.set(l, t, l + cellW, t + cellH)
            fillPaint.color = theme.panelTileBg
            canvas.drawRoundRect(rect, radius, radius, fillPaint)
            drawIconCentered(canvas, editIcons[i], l + cellW * 0.5f, t + cellH * 0.38f, iconSize, theme.text)
            panelLabelPaint.color = theme.text
            val ty = t + cellH * 0.72f - (panelLabelPaint.descent() + panelLabelPaint.ascent()) * 0.5f
            canvas.drawText(editLabels[i], l + cellW * 0.5f, ty, panelLabelPaint)
        }
    }

    private fun drawKeyPreview(canvas: Canvas, keyIdx: Int) {
        val geom = geometry ?: return
        if (keyIdx < 0 || keyIdx >= geom.keyCount) return
        val k = layout.flatKeys[keyIdx]
        if (k.type != KeyType.CHAR) return

        val kw = geom.right[keyIdx] - geom.left[keyIdx]
        val pw = kw * 1.35f
        val ph = dp(52f)
        val cx = geom.centerX[keyIdx]
        val l = (cx - pw * 0.5f).coerceIn(dp(2f), width - pw - dp(2f))
        val b = geom.top[keyIdx] - dp(4f)
        val t = (b - ph).coerceAtLeast(dp(2f))

        previewRect.set(l, t, l + pw, t + ph)
        fillPaint.color = theme.previewBg
        canvas.drawRoundRect(previewRect, dp(8f), dp(8f), fillPaint)
        strokePaint.color = theme.popupBorder
        canvas.drawRoundRect(previewRect, dp(8f), dp(8f), strokePaint)

        val txt = if (controller.getShiftState() == ShiftState.OFF) k.label else k.shiftLabel
        previewPaint.color = theme.text
        val ty = t + ph * 0.5f - (previewPaint.descent() + previewPaint.ascent()) * 0.5f
        canvas.drawText(txt, l + pw * 0.5f, ty, previewPaint)
    }

    private fun drawPopupStrip(canvas: Canvas, w: Float) {
        val n = popupChars.length
        val cw = popupCellW
        val ch = popupCellH
        val totalW = cw * n
        val l = (popupAnchorX - totalW * 0.5f).coerceIn(dp(4f), (w - totalW - dp(4f)).coerceAtLeast(dp(4f)))
        val t = (popupAnchorY - ch - dp(6f)).coerceAtLeast(dp(2f))
        popupRect.set(l, t, l + totalW, t + ch)

        fillPaint.color = theme.popupBg
        canvas.drawRoundRect(popupRect, dp(8f), dp(8f), fillPaint)
        strokePaint.color = theme.popupBorder
        canvas.drawRoundRect(popupRect, dp(8f), dp(8f), strokePaint)

        val shift = controller.getShiftState()
        for (i in 0 until n) {
            val cl = l + i * cw
            if (i == popupSelectedIdx) {
                rect.set(cl + dp(3f), t + dp(3f), cl + cw - dp(3f), t + ch - dp(3f))
                fillPaint.color = theme.accent
                canvas.drawRoundRect(rect, dp(6f), dp(6f), fillPaint)
            }
            val c = popupChars[i]
            val shown = if (shift != ShiftState.OFF && c.isLetter()) c.uppercaseChar() else c
            popupTextPaint.color = if (i == popupSelectedIdx) theme.onAccent else theme.text
            val ty = t + ch * 0.5f - (popupTextPaint.descent() + popupTextPaint.ascent()) * 0.5f
            val str = if (shown == 'ё') "ё" else if (shown == 'Ё') "Ё" else popupCharString(shown)
            canvas.drawText(str, cl + cw * 0.5f, ty, popupTextPaint)
        }
    }

    private val singleCharArr = CharArray(1)
    private fun popupCharString(c: Char): String {
        singleCharArr[0] = c
        return String(singleCharArr, 0, 1)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val actionIndex = event.actionIndex

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val pid = event.getPointerId(actionIndex)
                val x = event.getX(actionIndex)
                val y = event.getY(actionIndex)
                val slot = allocPointerSlot(pid)
                if (slot < 0) return true
                pointerDownX[slot] = x
                pointerDownY[slot] = y
                pointerLastX[slot] = x
                pointerSpaceSwiping[slot] = false
                pointerLongPressed[slot] = false
                pointerInStrip[slot] = y < stripHeightPx
                pointerInPanel[slot] = !pointerInStrip[slot] && activePanel != Panel.NONE
                pointerPanelSlot[slot] = -1
                pointerKeyIdx[slot] = -1

                if (pointerInStrip[slot]) {
                    return true
                }
                if (pointerInPanel[slot]) {
                    val ps = hitTestPanelSlot(x, y)
                    pointerPanelSlot[slot] = ps
                    if (activePanel == Panel.MENU && ps >= 0) {
                        scheduleLongPress(slot)
                    }
                    invalidate()
                    return true
                }

                val geom = geometry ?: return true
                val kIdx = geom.hitTest(x, y)
                pointerKeyIdx[slot] = kIdx
                if (kIdx >= 0) {
                    val k = layout.flatKeys[kIdx]
                    if (hapticEnabled) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    if (soundEnabled) playKeySound(k.type)

                    if (k.type == KeyType.BACKSPACE) {
                        controller.onBackspace()
                        backspacePointerSlot = slot
                        backspaceRepeatCount = 0
                        mainHandler.removeCallbacks(backspaceRepeatRunnable)
                        mainHandler.postDelayed(backspaceRepeatRunnable, BACKSPACE_INITIAL_DELAY_MS)
                    } else if (k.type == KeyType.SPACE) {
                        controller.onSpaceSwipeStart()
                    } else {
                        if (keyPreviewEnabled && k.type == KeyType.CHAR) {
                            mainHandler.removeCallbacks(hidePreviewRunnable)
                            previewKeyIdx = kIdx
                            previewAlpha = 255
                            previewFadeEndMs = if (noAnimations) 0L else SystemClock.uptimeMillis() + PREVIEW_ANIM_MS
                        }
                        if (k.popup.isNotEmpty() || k.type == KeyType.LANG) {
                            scheduleLongPress(slot)
                        }
                    }
                    perf.markKeyDownEvent(event.eventTime)
                    lastDrawTriggerWasKeyDown = true
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val pCount = event.pointerCount
                for (i in 0 until pCount) {
                    val pid = event.getPointerId(i)
                    val slot = findPointerSlot(pid)
                    if (slot < 0) continue
                    val x = event.getX(i)
                    val y = event.getY(i)

                    if (popupActive && slot == popupPointerSlot) {
                        updatePopupSelection(x)
                        invalidate()
                        continue
                    }
                    val kIdx = pointerKeyIdx[slot]
                    if (kIdx >= 0 && !pointerInStrip[slot] && !pointerInPanel[slot]) {
                        val k = layout.flatKeys[kIdx]
                        if (k.type == KeyType.SPACE) {
                            val totalDx = abs(x - pointerDownX[slot])
                            if (!pointerSpaceSwiping[slot] && totalDx >= touchSlopSpacePx) {
                                pointerSpaceSwiping[slot] = true
                            }
                            if (pointerSpaceSwiping[slot]) {
                                val dx = x - pointerLastX[slot]
                                pointerLastX[slot] = x
                                controller.onSpaceSwipeDelta(dx, spaceSwipeStepPx)
                            }
                        } else if (!popupActive && (abs(x - pointerDownX[slot]) > longPressSlopPx || abs(y - pointerDownY[slot]) > longPressSlopPx)) {
                            // Если палец сдвинулся с не-пробельной клавиши — отменяем долгое нажатие только при большом сдвиге.
                            val geom = geometry
                            if (geom != null) {
                                val movedIdx = geom.hitTest(x, y)
                                if (movedIdx != kIdx && movedIdx >= 0) {
                                    cancelLongPress(slot)
                                    pointerKeyIdx[slot] = movedIdx
                                    if (keyPreviewEnabled && layout.flatKeys[movedIdx].type == KeyType.CHAR) {
                                        previewKeyIdx = movedIdx
                                    }
                                    invalidate()
                                }
                            }
                        }
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val pid = event.getPointerId(actionIndex)
                val x = event.getX(actionIndex)
                val y = event.getY(actionIndex)
                val slot = findPointerSlot(pid)
                if (slot < 0) return true

                cancelLongPress(slot)

                if (slot == backspacePointerSlot) {
                    backspacePointerSlot = -1
                    mainHandler.removeCallbacks(backspaceRepeatRunnable)
                }

                if (popupActive && slot == popupPointerSlot) {
                    val idx = popupSelectedIdx
                    val hasChar = idx >= 0 && idx < popupChars.length
                    val chosen = if (hasChar) popupChars[idx] else '\u0000'
                    popupActive = false
                    popupPointerSlot = -1
                    if (hasChar) {
                        val t0 = SystemClock.uptimeMillis()
                        controller.onChar(chosen)
                        perf.recordKeyUpCommit((SystemClock.uptimeMillis() - t0).toInt())
                    }
                    freePointerSlot(slot)
                    invalidate()
                    return true
                }

                if (pointerInStrip[slot]) {
                    handleStripTap(x)
                    freePointerSlot(slot)
                    invalidate()
                    return true
                }

                if (pointerInPanel[slot]) {
                    if (!pointerLongPressed[slot]) {
                        val ps = hitTestPanelSlot(x, y)
                        if (ps == pointerPanelSlot[slot] && ps >= 0) {
                            handlePanelTap(ps)
                        }
                    }
                    freePointerSlot(slot)
                    invalidate()
                    return true
                }

                val kIdx = pointerKeyIdx[slot]
                if (kIdx >= 0 && !pointerLongPressed[slot]) {
                    val k = layout.flatKeys[kIdx]
                    if (k.type != KeyType.BACKSPACE) {
                        val t0 = SystemClock.uptimeMillis()
                        handleKeyRelease(k, pointerSpaceSwiping[slot])
                        perf.recordKeyUpCommit((SystemClock.uptimeMillis() - t0).toInt())
                    }
                }
                if (previewKeyIdx == kIdx) {
                    if (noAnimations) {
                        previewKeyIdx = -1
                    } else {
                        mainHandler.removeCallbacks(hidePreviewRunnable)
                        mainHandler.postDelayed(hidePreviewRunnable, PREVIEW_ANIM_MS)
                    }
                }
                freePointerSlot(slot)
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                clearAllPointers()
                invalidate()
                return true
            }
        }
        return true
    }

    private fun handleKeyRelease(k: Key, wasSpaceSwiping: Boolean) {
        when (k.type) {
            KeyType.SPACE -> if (!wasSpaceSwiping) controller.onSpace()
            KeyType.SHIFT -> controller.onShiftTap()
            KeyType.ENTER -> controller.onEnter()
            KeyType.SYMBOLS -> {
                layoutMode = LayoutMode.SYMBOLS_1
                rebuildLayout(forceMeasure = true)
            }
            KeyType.ALPHA -> {
                layoutMode = LayoutMode.ALPHA
                rebuildLayout(forceMeasure = true)
            }
            KeyType.SYM_PAGE -> {
                layoutMode = if (layoutMode == LayoutMode.SYMBOLS_1) LayoutMode.SYMBOLS_2 else LayoutMode.SYMBOLS_1
                rebuildLayout(forceMeasure = true)
            }
            KeyType.LANG -> {
                val next = prefs.nextLang()
                switchLanguage(next)
            }
            KeyType.COMMA -> controller.onChar(',')
            KeyType.PERIOD -> controller.onChar('.')
            KeyType.CHAR -> controller.onChar(k.code.toChar())
            KeyType.BACKSPACE -> Unit
        }
    }

    private fun handleStripTap(x: Float) {
        val w = width.toFloat()
        if (x >= w - dp(48f)) {
            // Кнопка меню или «←» при открытой панели.
            if (activePanel != Panel.NONE) {
                activePanel = Panel.NONE
            } else {
                activePanel = Panel.MENU
            }
            if (hapticEnabled) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            return
        }
        if (controller.editorPolicy.isPassword || activePanel != Panel.NONE) return

        val res = controller.latestResult
        val showSuggestions = controller.suggestionsEnabled &&
            controller.editorPolicy.suggestionsAllowed &&
            controller.hasComposingWord() &&
            (res.suggestions[0].isNotEmpty() || res.suggestions[1].isNotEmpty() || res.suggestions[2].isNotEmpty())

        if (showSuggestions) {
            val idx = ((x / w) * 3f).toInt().coerceIn(0, 2)
            controller.pickSuggestion(idx)
            if (hapticEnabled) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        } else {
            val slotW = dp(48f)
            val idx = (x / slotW).toInt()
            if (idx >= 0 && idx < pinnedActions.size) {
                executeMenuAction(pinnedActions[idx])
                if (hapticEnabled) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            }
        }
    }

    private fun handlePanelTap(slot: Int) {
        when (activePanel) {
            Panel.MENU -> {
                if (slot < menuItems.size) {
                    executeMenuAction(menuItems[slot])
                }
            }
            Panel.LANGUAGE -> {
                if (slot < langValues.size) {
                    val lv = langValues[slot]
                    if (!isLangEnabled(lv)) {
                        val updated = prefs.enabledLangs + lv
                        prefs.enabledLangs = updated
                        enabledLangs = updated.toTypedArray()
                    }
                    switchLanguage(lv)
                }
            }
            Panel.EDIT -> {
                when (slot) {
                    0 -> sink.sendDpad(KeyEvent.KEYCODE_DPAD_LEFT)
                    1 -> sink.sendDpad(KeyEvent.KEYCODE_DPAD_UP)
                    2 -> sink.sendDpad(KeyEvent.KEYCODE_DPAD_DOWN)
                    3 -> sink.sendDpad(KeyEvent.KEYCODE_DPAD_RIGHT)
                    4 -> sink.selectAll()
                    5 -> sink.copy()
                    6 -> sink.cut()
                    7 -> sink.paste()
                }
            }
            Panel.NONE -> Unit
        }
        if (hapticEnabled) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun executeMenuAction(action: MenuAction) {
        when (action) {
            MenuAction.LANGUAGE -> activePanel = Panel.LANGUAGE
            MenuAction.THEME -> {
                prefs.cycleTheme()
                updateThemeFromPrefs()
                callbacks.onThemeChanged()
                activePanel = Panel.NONE
            }
            MenuAction.EDIT -> activePanel = Panel.EDIT
            MenuAction.USER_DICT -> {
                activePanel = Panel.NONE
                callbacks.onOpenSettings("user_dict")
            }
            MenuAction.SETTINGS -> {
                activePanel = Panel.NONE
                callbacks.onOpenSettings(null)
            }
            MenuAction.HIDE -> {
                activePanel = Panel.NONE
                callbacks.onHideKeyboard()
            }
        }
    }

    private fun handleLongPress() {
        val slot = longPressSlot
        longPressSlot = -1
        if (slot < 0) return

        if (pointerInPanel[slot] && activePanel == Panel.MENU) {
            val ps = pointerPanelSlot[slot]
            if (ps >= 0 && ps < menuItems.size) {
                pointerLongPressed[slot] = true
                prefs.togglePinned(menuItems[ps])
                pinnedActions = prefs.pinnedActions.toTypedArray()
                if (hapticEnabled) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                invalidate()
            }
            return
        }

        val kIdx = pointerKeyIdx[slot]
        val geom = geometry ?: return
        if (kIdx < 0 || kIdx >= geom.keyCount) return
        val k = layout.flatKeys[kIdx]
        if (k.type == KeyType.LANG) {
            pointerLongPressed[slot] = true
            if (hapticEnabled) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            callbacks.onShowSystemImePicker()
            return
        }
        if (k.popup.isNotEmpty()) {
            pointerLongPressed[slot] = true
            popupActive = true
            popupPointerSlot = slot
            popupChars = k.popup
            popupSelectedIdx = 0
            popupAnchorX = geom.centerX[kIdx]
            popupAnchorY = geom.top[kIdx]
            previewKeyIdx = -1
            if (hapticEnabled) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            invalidate()
        }
    }

    private fun updatePopupSelection(x: Float) {
        val n = popupChars.length
        if (n <= 1) {
            popupSelectedIdx = 0
            return
        }
        val totalW = popupCellW * n
        val l = (popupAnchorX - totalW * 0.5f).coerceIn(dp(4f), (width - totalW - dp(4f)).coerceAtLeast(dp(4f)))
        popupSelectedIdx = ((x - l) / popupCellW).toInt().coerceIn(0, n - 1)
    }

    private fun hitTestPanelSlot(x: Float, y: Float): Int {
        val w = width.toFloat()
        val top = stripHeightPx + dp(8f)
        val areaH = (keysAreaHeightPx - dp(16f)).coerceAtLeast(1f)
        if (y < top || y > top + areaH) return -1
        return when (activePanel) {
            Panel.MENU -> {
                val c = ((x / w) * 3f).toInt().coerceIn(0, 2)
                val r = (((y - top) / areaH) * 2f).toInt().coerceIn(0, 1)
                r * 3 + c
            }
            Panel.EDIT -> {
                val c = ((x / w) * 4f).toInt().coerceIn(0, 3)
                val r = (((y - top) / areaH) * 2f).toInt().coerceIn(0, 1)
                r * 4 + c
            }
            Panel.LANGUAGE -> {
                val lTop = stripHeightPx + dp(16f)
                val lArea = (keysAreaHeightPx - dp(32f)).coerceAtLeast(1f)
                val count = langValues.size
                val gap = dp(10f)
                val rowH = ((lArea - gap * (count - 1)) / count).coerceAtMost(dp(64f))
                val startY = lTop + (lArea - (rowH * count + gap * (count - 1))) * 0.5f
                val idx = ((y - startY) / (rowH + gap)).toInt()
                if (idx in 0 until count) idx else -1
            }
            Panel.NONE -> -1
        }
    }

    private fun scheduleLongPress(slot: Int) {
        longPressSlot = slot
        mainHandler.removeCallbacks(longPressRunnable)
        mainHandler.postDelayed(longPressRunnable, LONG_PRESS_MS)
    }

    private fun cancelLongPress(slot: Int) {
        if (longPressSlot == slot) {
            longPressSlot = -1
            mainHandler.removeCallbacks(longPressRunnable)
        }
    }

    private fun clearAllPointers() {
        for (i in 0 until maxPointers) {
            pointerIds[i] = -1
            pointerKeyIdx[i] = -1
            pointerSpaceSwiping[i] = false
            pointerLongPressed[i] = false
            pointerInStrip[i] = false
            pointerInPanel[i] = false
            pointerPanelSlot[i] = -1
        }
        longPressSlot = -1
        backspacePointerSlot = -1
        popupActive = false
        popupPointerSlot = -1
        previewKeyIdx = -1
        mainHandler.removeCallbacks(longPressRunnable)
        mainHandler.removeCallbacks(backspaceRepeatRunnable)
        mainHandler.removeCallbacks(hidePreviewRunnable)
    }

    private fun allocPointerSlot(pid: Int): Int {
        for (i in 0 until maxPointers) {
            if (pointerIds[i] == -1) {
                pointerIds[i] = pid
                return i
            }
        }
        return -1
    }

    private fun findPointerSlot(pid: Int): Int {
        for (i in 0 until maxPointers) {
            if (pointerIds[i] == pid) return i
        }
        return -1
    }

    private fun freePointerSlot(slot: Int) {
        pointerIds[slot] = -1
        pointerKeyIdx[slot] = -1
        pointerSpaceSwiping[slot] = false
        pointerLongPressed[slot] = false
        pointerInStrip[slot] = false
        pointerInPanel[slot] = false
        pointerPanelSlot[slot] = -1
    }

    private fun isKeyPressed(keyIdx: Int): Boolean {
        for (i in 0 until maxPointers) {
            if (pointerIds[i] != -1 && !pointerInStrip[i] && !pointerInPanel[i] && pointerKeyIdx[i] == keyIdx) {
                return true
            }
        }
        return false
    }

    private fun isPinned(action: MenuAction): Boolean {
        for (i in 0 until pinnedActions.size) {
            if (pinnedActions[i] == action) return true
        }
        return false
    }

    private fun isLangEnabled(lang: Lang): Boolean {
        for (i in 0 until enabledLangs.size) {
            if (enabledLangs[i] == lang) return true
        }
        return false
    }

    private fun iconForMenuAction(action: MenuAction): Drawable = when (action) {
        MenuAction.LANGUAGE -> icLang
        MenuAction.THEME -> icTheme
        MenuAction.EDIT -> icEdit
        MenuAction.USER_DICT -> icDict
        MenuAction.SETTINGS -> icSettings
        MenuAction.HIDE -> icHide
    }

    private fun drawIconCentered(canvas: Canvas, d: Drawable, cx: Float, cy: Float, size: Float, tint: Int) {
        val half = (size * 0.5f).toInt()
        val icx = cx.toInt()
        val icy = cy.toInt()
        iconRect.set(icx - half, icy - half, icx + half, icy + half)
        d.bounds = iconRect
        d.setTint(tint)
        d.draw(canvas)
    }

    private fun playKeySound(type: KeyType) {
        val am = audioManager ?: return
        val fx = when (type) {
            KeyType.SPACE -> AudioManager.FX_KEYPRESS_SPACEBAR
            KeyType.BACKSPACE -> AudioManager.FX_KEYPRESS_DELETE
            KeyType.ENTER -> AudioManager.FX_KEYPRESS_RETURN
            else -> AudioManager.FX_KEYPRESS_STANDARD
        }
        am.playSoundEffect(fx, -1f)
    }

    private fun loadIcon(resId: Int): Drawable {
        return ContextCompat.getDrawable(context, resId)!!.mutate()
    }

    private fun dp(v: Float): Float = v * density
    private fun sp(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, context.resources.displayMetrics)

    companion object {
        const val LONG_PRESS_MS = 300L
        const val BACKSPACE_INITIAL_DELAY_MS = 400L
        const val BACKSPACE_REPEAT_MS = 55L
        const val PREVIEW_ANIM_MS = 60L
    }
}
