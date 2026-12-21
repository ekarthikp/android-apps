@file:OptIn(ExperimentalFoundationApi::class)

package com.karthik.unicorn

// check:allow canFocus

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.Layout
import android.text.Spannable
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.TabStopSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ScrollView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnNextLayout
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.padding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * The document surface (docs/text-editor-design.md 5.6): a framework EditText inside a ScrollView, hosted with
 * AndroidView. EditText uses DynamicLayout, which re-lays out only the changed paragraph, so typing stays fast
 * up to 2 MB. Text is never put into a Bundle (isSaveEnabled = false) and never into rememberSaveable.
 */

enum class ReadingTheme { DEFAULT, SEPIA, HIGH_CONTRAST }

/** Colours are ARGB ints (Color.toArgb()). */
data class EditorStyle(
    val fontSp: Float, val wrap: Boolean, val numbers: Boolean, val mono: Boolean, val theme: ReadingTheme,
    val bg: Int, val fg: Int, val gutterBg: Int, val gutterFg: Int, val lineBg: Int, val matchBg: Int, val currentBg: Int,
    val darkSyntax: Boolean,
    val faces: EditorFaces, val accent: Int, val onAccent: Int,
)

/** Builds the style from the settings and the app theme colours (the table in 5.6). */
fun editorStyleOf(
    fontSp: Float, wrap: Boolean, numbers: Boolean, mono: Boolean, theme: ReadingTheme, dark: Boolean, accent: Color,
    background: Color, onBackground: Color, onSurfaceVariant: Color, surfaceContainerLow: Color, faces: EditorFaces,
): EditorStyle {
    val bg: Color
    val fg: Color
    val gutterFg: Color
    val gutterBg: Color
    val darkSyntax: Boolean
    when (theme) {
        ReadingTheme.DEFAULT -> {
            bg = background
            fg = onBackground
            gutterFg = onSurfaceVariant.copy(alpha = 0.6f)
            gutterBg = surfaceContainerLow
            darkSyntax = dark
        }
        ReadingTheme.SEPIA -> {
            bg = Color(0xFFF4ECD8)
            fg = Color(0xFF433422)
            gutterFg = Color(0xFF8B7B65)
            gutterBg = Color(0xFFECE2CB)
            darkSyntax = false
        }
        ReadingTheme.HIGH_CONTRAST -> {
            bg = if (dark) Color.Black else Color.White
            fg = if (dark) Color.White else Color.Black
            gutterFg = if (dark) Color(0xFFBDBDBD) else Color(0xFF424242)
            gutterBg = bg
            darkSyntax = dark
        }
    }
    val strong = Color(ColorMath.readable(argb(accent), 3.2, argb(bg)))
    return EditorStyle(
        fontSp = fontSp, wrap = wrap, numbers = numbers, mono = mono, theme = theme,
        bg = bg.toArgb(), fg = fg.toArgb(), gutterBg = gutterBg.toArgb(), gutterFg = gutterFg.toArgb(),
        lineBg = fg.copy(alpha = 0.06f).toArgb(), matchBg = accent.copy(alpha = 0.30f).toArgb(),
        currentBg = accent.copy(alpha = 0.65f).toArgb(), darkSyntax = darkSyntax,
        faces = faces, accent = strong.toArgb(), onAccent = ColorMath.inkOn(argb(strong)),
    )
}

/** View mode: every edit is replaced by what was there, so selection, copy and the handles keep working. */
private object ReadOnlyFilter : InputFilter {
    override fun filter(source: CharSequence?, start: Int, end: Int, dest: Spanned?, dstart: Int, dend: Int): CharSequence? =
        dest?.subSequence(dstart, dend)
}

/** The document EditText: draws the current line, the line-number gutter, and routes keys to the controller. */
class CodeEditText(ctx: Context) : EditText(ctx) {
    var controller: DocController? = null
    var onSel: ((Int, Int) -> Unit)? = null
    /** A plain tap while only reading (notes start editing this way). */
    var onReadTap: (() -> Unit)? = null
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var downBox = -1
    var showNumbers = true
    var gutterBg = 0
    var gutterFg = 0
    var currentLineBg = 0
    var gutterWidth = 0
    var gutterGap = 0f
    val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipRect = Rect()
    private val fillPaint = Paint()

    init {
        numberPaint.textAlign = Paint.Align.RIGHT
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        onSel?.invoke(selStart, selEnd)
    }

    override fun onDraw(canvas: Canvas) {
        val lay: Layout? = this.layout
        val s = this.selectionStart
        if (lay != null && s >= 0 && s == this.selectionEnd && currentLineBg != 0) {
            val line = lay.getLineForOffset(s)
            fillPaint.color = currentLineBg
            val top = (lay.getLineTop(line) + this.paddingTop).toFloat()
            val bottom = (lay.getLineBottom(line) + this.paddingTop).toFloat()
            canvas.drawRect(this.scrollX.toFloat(), top, (this.scrollX + this.width).toFloat(), bottom, fillPaint)
        }
        super.onDraw(canvas)
        if (showNumbers && lay != null && gutterWidth > 0) drawNumbers(canvas, lay)
    }

    /** Numbers only the visible layout lines. The first number comes from LineStarts: never count newlines from 0 here. */
    private fun drawNumbers(canvas: Canvas, lay: Layout) {
        canvas.getClipBounds(clipRect)
        val sx = this.scrollX.toFloat()
        fillPaint.color = gutterBg
        canvas.drawRect(sx, clipRect.top.toFloat(), sx + gutterWidth - gutterGap / 2f, clipRect.bottom.toFloat(), fillPaint)
        val txt: CharSequence = this.text ?: return
        val ls = controller?.doc?.lineStarts
        val first = lay.getLineForVertical((clipRect.top - this.paddingTop).coerceAtLeast(0))
        val last = lay.getLineForVertical((clipRect.bottom - this.paddingTop).coerceAtLeast(0))
        numberPaint.color = gutterFg
        val x = sx + gutterWidth - gutterGap
        var number = -1
        for (l in first..last) {
            val start = lay.getLineStart(l)
            if (start == 0 || (start <= txt.length && txt[start - 1] == '\n')) {
                number = if (number < 0) {
                    val base = try { ls?.lineOf(start) ?: -1 } catch (t: Throwable) { -1 }
                    if (base >= 0) base + 1 else countLinesBefore(txt, start) + 1
                } else number + 1
                canvas.drawText(number.toString(), x, (lay.getLineBaseline(l) + this.paddingTop).toFloat(), numberPaint)
            }
        }
    }

    /** Only when LineStarts is missing (should not happen): a bounded count. */
    private fun countLinesBefore(t: CharSequence, end: Int): Int {
        var n = 0
        val stop = end.coerceAtMost(t.length)
        for (i in 0 until stop) if (t[i] == '\n') n++
        return n
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val tap = onReadTap
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; downAt = event.eventTime; downBox = controller?.boxAt(event.x, event.y) ?: -1 }
            MotionEvent.ACTION_UP -> {
                val slop = 12f * this.resources.displayMetrics.density
                val c = controller
                if (c != null && downBox >= 0 && event.eventTime - downAt < 500 && abs(event.x - downX) < slop && abs(event.y - downY) < slop) {
                    // The cursor stays where it was and the keyboard stays away.
                    val stop = MotionEvent.obtain(event)
                    stop.action = MotionEvent.ACTION_CANCEL
                    super.onTouchEvent(stop)
                    stop.recycle()
                    c.toggleBox(downBox)
                    downBox = -1
                    return true
                }
                if (tap != null && event.eventTime - downAt < 250 && abs(event.x - downX) < slop && abs(event.y - downY) < slop && this.selectionStart == this.selectionEnd) {
                    val r = super.onTouchEvent(event)
                    this.post { tap() }
                    return r
                }
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean {
        val c = controller
        if (c != null && event.isCtrlPressed) {
            when (keyCode) {
                KeyEvent.KEYCODE_Z -> { if (event.isShiftPressed) c.redo() else c.undo(); return true }
                KeyEvent.KEYCODE_Y -> { c.redo(); return true }
                KeyEvent.KEYCODE_S -> { c.onSaveKey?.invoke(); return true }
                KeyEvent.KEYCODE_F -> { c.onFindKey?.invoke(); return true }
                KeyEvent.KEYCODE_G -> { c.onGotoKey?.invoke(); return true }
            }
        }
        return super.onKeyShortcut(keyCode, event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val c = controller
        if (keyCode == KeyEvent.KEYCODE_TAB && c != null && c.doc.editing && !event.isCtrlPressed && !event.isAltPressed) {
            c.tabKey(event.isShiftPressed)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onTextContextMenuItem(id: Int): Boolean {
        val c = controller ?: return super.onTextContextMenuItem(id)
        val editing = c.doc.editing
        if (!editing && (id == android.R.id.cut || id == android.R.id.paste || id == android.R.id.pasteAsPlainText || id == android.R.id.replaceText)) {
            return true
        }
        if (id == android.R.id.copy || id == android.R.id.cut) {
            val n = abs(this.selectionEnd - this.selectionStart)
            if (n > TextLimits.CLIP_MAX) {
                toast(this.context, "Too much to copy (over 200,000 characters). Use Share instead.")
                return true
            }
        }
        if (id == android.R.id.paste) return super.onTextContextMenuItem(android.R.id.pasteAsPlainText)
        if (id == android.R.id.undo) { c.undo(); return true }
        if (id == android.R.id.redo) { c.redo(); return true }
        return super.onTextContextMenuItem(id)
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val ic = super.onCreateInputConnection(outAttrs)
        outAttrs.imeOptions = outAttrs.imeOptions or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        return ic
    }
}

/** The vertical scroller around the EditText: no jump on focus, keeps the cursor above the keyboard, pinch zoom. */
class EditorScrollView(ctx: Context) : ScrollView(ctx) {
    var onKeyboardOpened: (() -> Unit)? = null
    var onScaleCommit: ((Float) -> Unit)? = null
    private var scaling = false
    private var factor = 1f
    private val scaleDetector: ScaleGestureDetector

    init {
        this.isFillViewport = true
        this.isVerticalScrollBarEnabled = false
        this.isSaveEnabled = false
        val host: ScrollView = this
        scaleDetector = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                val child = host.getChildAt(0) ?: return false
                scaling = true
                factor = 1f
                child.pivotX = detector.focusX + host.scrollX - child.left
                child.pivotY = detector.focusY + host.scrollY - child.top
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val child = host.getChildAt(0) ?: return false
                factor = (factor * detector.scaleFactor).coerceIn(0.4f, 3f)
                child.scaleX = factor
                child.scaleY = factor
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                val child = host.getChildAt(0)
                if (child != null) {
                    child.scaleX = 1f
                    child.scaleY = 1f
                }
                scaling = false
                val f = factor
                factor = 1f
                if (abs(f - 1f) > 0.02f) onScaleCommit?.invoke(f)
            }
        })
    }

    /** Without this, focusing the tall EditText scrolls to its top. */
    override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int =
        if (rect.height() > this.height) 0 else super.computeScrollDeltaToGetChildRectOnScreen(rect)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldh > 0 && h < oldh && this.getChildAt(0)?.hasFocus() == true) this.post { onKeyboardOpened?.invoke() }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(ev)
        if (scaling || ev.pointerCount >= 2) return true
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(ev)
        if (scaling || ev.pointerCount >= 2) return true
        return super.onTouchEvent(ev)
    }
}

/**
 * Drives the document views for one TextDoc: loading text, the undo watcher, find and replace, highlighting,
 * drafts. Holds the views only while they are attached; all lasting state is in the TextDoc.
 */
class DocController(val doc: TextDoc, val vm: TextEditorViewModel) {
    var et: CodeEditText? = null
        private set
    var sv: EditorScrollView? = null
        private set
    private val handler = Handler(Looper.getMainLooper())
    private var gen = -1
    private var loadingText = false
    private var watcherOn = false
    private var suppressRecord = false
    private var pendingHint: MergeHint? = null
    private var removed = ""
    private var selBefore = 0
    private var newlineAt = -1
    private var lastStyle: EditorStyle? = null
    private var charWidth = 8f
    private var tabSpan: TabStopSpan? = null
    private val hlSpans = ArrayList<ForegroundColorSpan>()
    private val matchSpans = ArrayList<BackgroundColorSpan>()
    private var draftPending = false
    private var selS = 0
    private var selE = 0

    var canUndo: Boolean by mutableStateOf(false)
        private set
    var canRedo: Boolean by mutableStateOf(false)
        private set
    var scrollFraction: Float by mutableFloatStateOf(0f)
        private set
    var tall: Boolean by mutableStateOf(false)
        private set
    /** The first line has scrolled out of sight. */
    var titleGone: Boolean by mutableStateOf(false)
        private set
    var hasSelection: Boolean by mutableStateOf(false)
        private set
    var selectedChars: Int by mutableIntStateOf(0)
        private set

    var findResult: FindResult? by mutableStateOf<FindResult?>(null)
        private set
    var currentMatch: Int by mutableIntStateOf(-1)
        private set
    var findError: String? by mutableStateOf<String?>(null)
        private set
    private var findQuery = ""
    private var findOpt = FindOptions()
    private var findJob: Job? = null
    private var findFrom = -1

    /** Notes look finished while they are written: big headings, tick boxes, bold. */
    var rich = false
        set(v) { if (field != v) { field = v; retext() } }
    /** The first line of a note is its title. */
    var titled = false
    /** Runs after a tick box was tapped. */
    var onTick: (() -> Unit)? = null
    private var noteLook: NoteLook? = null
    private var hasFence = false
    private var shownLine = -1
    private var eatAt = -1
    private var editFrom = 0
    private var editTo = 0
    private var popAt = -1

    var onSaveKey: (() -> Unit)? = null
    var onFindKey: (() -> Unit)? = null
    var onGotoKey: (() -> Unit)? = null

    private val draftRunnable = Runnable { flushDraftNow() }
    private val highlightRunnable = Runnable {
        applyHighlight()
        paintMatches()
    }
    private val cursorRunnable = Runnable { updateCursor() }

    // ---------------------------------------------------------------- views

    fun createViews(ctx: Context, style: EditorStyle): View {
        if (et != null) detach()
        val e = CodeEditText(ctx)
        e.isSaveEnabled = false
        e.background = null
        e.gravity = Gravity.TOP or Gravity.START
        e.inputType = inputTypeFor()
        spelled = spellingOn()
        e.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        e.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        if (Build.VERSION.SDK_INT >= 30) e.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        e.breakStrategy = Layout.BREAK_STRATEGY_SIMPLE
        e.hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
        e.setLineSpacing(0f, if (doc.prose) 1.32f else 1.25f)
        if (titled) e.hint = "Write something"
        e.onReadTap = { if (doc.prose && !doc.editing && doc.readOnlyReason == null && doc.draftOffer == null) vm.startEditing(doc) }
        e.controller = this
        e.onSel = { s, en -> onSelection(s, en) }
        val s = EditorScrollView(ctx)
        s.addView(e, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        s.onKeyboardOpened = { scrollCursorIntoView() }
        s.onScaleCommit = { f -> TextEditorPrefs.setFont(TextEditorPrefs.font * f) }
        s.setOnScrollChangeListener { _, _, y, _, _ -> onScrolled(y) }
        et = e
        sv = s
        lastStyle = null
        gen = -1
        applyStyle(style)
        setEditing(doc.editing)
        loadText()
        return s
    }

    private var spelled = false
    private fun spellingOn(): Boolean = doc.prose && TextEditorPrefs.spelling

    private fun inputTypeFor(): Int {
        val base = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        return if (spellingOn()) base or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        else base or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }

    private fun load(ctx: Context, res: Int, other: Typeface): Typeface = (if (res == 0) null else try { ctx.resources.getFont(res) } catch (t: Throwable) { null }) ?: other

    private fun faceOf(ctx: Context, style: EditorStyle): Typeface = load(ctx, style.faces.regular, if (style.mono) Typeface.MONOSPACE else Typeface.DEFAULT)

    private fun noteLookOf(e: CodeEditText, s: EditorStyle): NoteLook {
        val bold = load(e.context, s.faces.bold, Typeface.create(Typeface.DEFAULT, Typeface.BOLD))
        val mute = ColorMath.readable(ColorMath.mix(s.fg, s.bg, 0.42), 4.5, s.bg)
        return NoteLook(
            ink = s.fg, mute = mute, line = ColorMath.mix(s.bg, s.fg, 0.22), accent = s.accent, onAccent = s.onAccent,
            code = ColorMath.readable(ColorMath.mix(s.fg, s.accent, 0.55), 4.5, s.bg),
            em = e.textSize, dp = e.resources.displayMetrics.density, wide = (e.width - e.paddingLeft - e.paddingRight).let { if (it > 0) it else e.resources.displayMetrics.widthPixels },
            bold = bold, title = load(e.context, s.faces.title, bold), mono = load(e.context, Fonts.monoFiles.regular, Typeface.MONOSPACE),
        )
    }

    /** The cursor and the selection handles in the palette's colour. Phones before Android 10 keep the first one. */
    private fun tintCursor(e: CodeEditText, color: Int) {
        if (Build.VERSION.SDK_INT < 29) return
        try {
            val dp = e.resources.displayMetrics.density
            val bar = GradientDrawable()
            bar.setColor(color)
            bar.cornerRadius = dp
            bar.setSize((2f * dp).toInt().coerceAtLeast(2), 1)
            e.setTextCursorDrawable(bar)
            e.textSelectHandle?.mutate()?.let { h -> h.setTint(color); e.setTextSelectHandle(h) }
            e.textSelectHandleLeft?.mutate()?.let { h -> h.setTint(color); e.setTextSelectHandleLeft(h) }
            e.textSelectHandleRight?.mutate()?.let { h -> h.setTint(color); e.setTextSelectHandleRight(h) }
        } catch (t: Throwable) { }
    }

    /** Cheap: compares with the last applied style. Never calls setText. */
    fun applyStyle(style: EditorStyle) {
        val e = et ?: return
        if (spelled != spellingOn()) {
            spelled = spellingOn()
            e.setRawInputType(inputTypeFor())
            if (doc.editing) imm(e)?.restartInput(e)
        }
        val old = lastStyle
        if (old == style) return
        val metrics = old == null || old.fontSp != style.fontSp || old.wrap != style.wrap || old.mono != style.mono || old.faces != style.faces
        val keepLine = if (old != null && metrics && gen >= 0) firstVisibleLine() else -1
        lastStyle = style
        if (old == null || old.mono != style.mono || old.faces != style.faces) {
            e.typeface = faceOf(e.context, style)
            // In code, "->" and "==" must look like what was typed.
            e.fontFeatureSettings = if (style.mono) "'liga' 0, 'calt' 0" else null
        }
        if (old == null || old.fontSp != style.fontSp) e.setTextSize(TypedValue.COMPLEX_UNIT_SP, style.fontSp)
        if (old == null || old.wrap != style.wrap) e.setHorizontallyScrolling(!style.wrap)
        e.setTextColor(style.fg)
        e.setHintTextColor(style.gutterFg)
        e.highlightColor = style.matchBg
        if (old == null || old.accent != style.accent) tintCursor(e, style.accent)
        sv?.setBackgroundColor(style.bg)
        e.gutterBg = style.gutterBg
        e.gutterFg = style.gutterFg
        e.currentLineBg = if (doc.prose) 0 else style.lineBg
        e.showNumbers = style.numbers
        e.numberPaint.typeface = e.typeface
        e.numberPaint.textSize = e.textSize
        charWidth = e.paint.measureText("0").coerceAtLeast(1f)
        if (metrics && gen >= 0) swapTabStops()
        updateGutter()
        if (old != null && old.darkSyntax != style.darkSyntax) {
            for (sp in hlSpans) e.text?.removeSpan(sp)
            hlSpans.clear()
            scheduleHighlight(0)
        }
        if (old != null && (old.matchBg != style.matchBg || old.currentBg != style.currentBg)) paintMatches()
        noteLook = noteLookOf(e, style)
        if (old != null && richNow(e.text?.length ?: 0)) { retext(); return }
        e.invalidate()
        if (keepLine >= 0) e.doOnNextLayout { scrollToLine(keepLine) }
    }

    private fun tabWidthPx(): Int = (TextLimits.TAB_WIDTH * charWidth).toInt().coerceAtLeast(1)

    private fun swapTabStops() {
        val t = et?.text ?: return
        tabSpan?.let { t.removeSpan(it) }
        val span = TabStopSpan.Standard(tabWidthPx())
        t.setSpan(span, 0, t.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        tabSpan = span
    }

    /** setText behind the busy overlay, then the tab stops, then (only now) the watcher, then the position. */
    private fun loadText() {
        val e = et ?: return
        loadingText = true
        doc.busy = "Opening…"
        val myGen = doc.loadGen
        e.post { e.post { setTextNow(e, myGen) } }
    }

    private fun setTextNow(e: CodeEditText, myGen: Int) {
        if (et !== e) {
            loadingText = false
            if (doc.busy == "Opening…") doc.busy = null
            return
        }
        if (watcherOn) {
            e.removeTextChangedListener(watcher)
            watcherOn = false
        }
        val keep = if (gen >= 0) currentPos() else null
        val raw = doc.text ?: ""
        val nl = noteLook
        // SpannableString takes many spans quickly; the EditText copies it into its own editable text.
        val ssb: Spannable = if (nl != null && richNow(raw.length)) SpannableString(raw) else SpannableStringBuilder(raw)
        if (ssb is SpannableString && nl != null) try {
            hasFence = raw.contains("```")
            NoteDress.dress(ssb, 0, raw.length, if (doc.editing && keep != null) keep.cursor else -1, titled, false, nl, e.paint)
        } catch (t: Throwable) { }
        shownLine = -1
        val span = TabStopSpan.Standard(tabWidthPx())
        ssb.setSpan(span, 0, ssb.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        tabSpan = span
        hlSpans.clear()
        matchSpans.clear()
        // TextView.setText runs the InputFilters with an empty dest: ReadOnlyFilter would turn the text into "".
        // setEditing below puts the view-mode filter back.
        e.filters = arrayOf<InputFilter>()
        e.setText(ssb)
        e.addTextChangedListener(watcher)
        watcherOn = true
        gen = myGen
        doc.viewAttached = true
        loadingText = false
        updateGutter()
        updateUndoState()
        val m = keep ?: doc.restore
        if (m != null) restorePos(e, m)
        e.doOnNextLayout { updateScrollInfo() }
        setEditing(doc.editing)
        if (doc.busy == "Opening…") doc.busy = null
        scheduleHighlight(60)
        if (findQuery.isNotEmpty()) findRun(findQuery, findOpt, jump = false)
    }

    private fun richNow(length: Int): Boolean = rich && TextEditorPrefs.rich && doc.prose && length <= NoteDress.MAX

    /** Puts the text in again with fresh spans, after the look changed. Position and undo stay. */
    private fun retext() {
        val e = et ?: return
        if (gen < 0 || loadingText) return
        if (draftPending && doc.dirty) flushDraftNow()
        BaseInputConnection.removeComposingSpans(e.text)
        doc.text = e.text.toString()
        setTextNow(e, gen)
        if (doc.editing) imm(e)?.restartInput(e)
    }

    /** Off or on for all notes; the screen calls this after the setting changed. */
    fun formattingChanged() = retext()

    /** Styles the lines around an edit at once, so a heading is big from its first letter. */
    private fun dressNow(from: Int, to: Int) {
        val e = et ?: return
        val t = e.text ?: return
        val nl = noteLook ?: return
        if (!richNow(t.length)) return
        try {
            val a = NoteDress.lineStart(t, from)
            NoteDress.dress(t, a, to, revealAt(e), titled, hasFence && NoteInk.fencedAt(t, a), nl, e.paint)
        } catch (x: Throwable) { }
    }

    /** The marks (#, **) are shown on the line being edited. */
    private fun revealAt(e: CodeEditText): Int = if (doc.editing && e.selectionStart == e.selectionEnd) e.selectionStart else -1

    private fun reveal() {
        val e = et ?: return
        val ls = doc.lineStarts ?: return
        if (!richNow(e.text?.length ?: 0) || selS != selE) return
        val line = if (doc.editing && selS >= 0) (try { ls.lineOf(selS) } catch (t: Throwable) { -1 }) else -1
        if (line == shownLine) return
        val old = shownLine
        shownLine = line
        for (l in listOf(old, line)) if (l in 0 until ls.lineCount) { val at = try { ls.startOf(l) } catch (t: Throwable) { -1 }; if (at in 0..e.text.length) dressNow(at, at) }
    }

    /** The character inside the tick box under a touch, or -1. */
    fun boxAt(x: Float, y: Float): Int {
        val e = et ?: return -1
        val nl = noteLook ?: return -1
        val lay = e.layout ?: return -1
        val t = e.text ?: return -1
        if (!richNow(t.length)) return -1
        return try {
            val py = y.toInt() - e.paddingTop
            if (py < 0 || py > lay.height) return -1
            val at = lay.getLineStart(lay.getLineForVertical(py))
            if (at > 0 && t[at - 1] != '\n') return -1
            val box = NoteInk.boxAt(t, at)
            if (box < 0) return -1
            val span = t.getSpans(box, box + 1, BoxSpan::class.java).firstOrNull() ?: return -1
            val left = lay.getPrimaryHorizontal(t.getSpanStart(span)) + e.paddingLeft
            // Everything from the edge of the screen to the first letter.
            if (x <= left + BoxSpan.width(nl) + 2f * nl.dp) box else -1
        } catch (x2: Throwable) { -1 }
    }

    /** Ticks or unticks, also while only reading. */
    fun toggleBox(at: Int) {
        val e = et ?: return
        val t = e.text ?: return
        if (gen < 0 || loadingText || at !in 0 until t.length || (doc.readOnlyReason != null && !doc.editing) || doc.draftOffer != null) return
        val on = t[at] == ' '
        val reading = !doc.editing
        if (reading) { doc.ticking = true; e.filters = arrayOf<InputFilter>() }
        try {
            pendingHint = MergeHint.NEVER
            if (on && Motion.on) popAt = at
            BaseInputConnection.removeComposingSpans(t)
            t.replace(at, at + 1, if (on) "x" else " ")
        } catch (x: Throwable) { } finally {
            pendingHint = null
            if (reading) e.filters = arrayOf<InputFilter>(ReadOnlyFilter)
        }
        if (on) Buzz.ok(e) else Buzz.tick(e)
        onTick?.invoke()
    }

    /** The tick draws itself in. */
    private fun pop(e: CodeEditText) {
        val at = popAt
        popAt = -1
        if (at < 0 || at >= e.text.length) return
        val span = e.text.getSpans(at, at + 1, BoxSpan::class.java).firstOrNull() ?: return
        span.grow = 0f
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 260
        a.interpolator = DecelerateInterpolator(1.6f)
        a.addUpdateListener { v ->
            span.grow = v.animatedValue as? Float ?: 1f
            // The text view keeps a recording of each block of text and plays it back, so redrawing the view is not enough:
            // putting the span back where it is throws the recording away.
            val t = e.text
            val from = t.getSpanStart(span)
            if (from >= 0) t.setSpan(span, from, t.getSpanEnd(span), t.getSpanFlags(span)) else a.cancel()
        }
        a.start()
    }

    /** A load replaced the doc text (reload, other encoding): show it in place. */
    fun syncText() {
        if (et == null || loadingText) return
        if (gen != doc.loadGen) loadText()
    }

    private fun restorePos(e: CodeEditText, m: FileMemory) {
        val len = e.text?.length ?: 0
        try { e.setSelection(m.cursor.coerceIn(0, len)) } catch (t: Throwable) { }
        val line = (m.line - 1).coerceAtLeast(0)
        e.doOnNextLayout { scrollToLine(line) }
    }

    fun detach(view: View? = null) {
        val e = et ?: return
        if (view != null && view !== sv) return
        if (draftPending && doc.dirty) flushDraftNow()
        handler.removeCallbacksAndMessages(null)
        draftPending = false
        findJob?.cancel()
        if (gen >= 0) {
            val pos = currentPos()
            doc.restore = pos
            vm.rememberPos(doc, pos)
            if (gen == doc.loadGen) doc.text = e.text.toString()
        }
        doc.viewAttached = false
        if (watcherOn) {
            e.removeTextChangedListener(watcher)
            watcherOn = false
        }
        e.controller = null
        e.onSel = null
        sv?.onKeyboardOpened = null
        sv?.onScaleCommit = null
        et = null
        sv = null
        gen = -1
        loadingText = false
        hlSpans.clear()
        matchSpans.clear()
        if (doc.busy == "Opening…") doc.busy = null
    }

    fun setEditing(b: Boolean) {
        val e = et ?: return
        if (b) {
            e.filters = arrayOf<InputFilter>()
            e.showSoftInputOnFocus = true
            e.isCursorVisible = true
            e.requestFocus()
            if (gen >= 0 && !cursorOnScreen()) {
                try { e.setSelection(offsetAtTop().coerceIn(0, e.text.length)) } catch (t: Throwable) { }
            }
            e.post { imm(e)?.showSoftInput(e, InputMethodManager.SHOW_IMPLICIT) }
        } else {
            e.filters = arrayOf<InputFilter>(ReadOnlyFilter)
            e.showSoftInputOnFocus = false
            e.isCursorVisible = false
            imm(e)?.hideSoftInputFromWindow(e.windowToken, 0)
        }
        handler.removeCallbacks(cursorRunnable)
        handler.post(cursorRunnable)
    }

    private fun imm(v: View): InputMethodManager? =
        v.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager

    // ---------------------------------------------------------------- watcher, undo

    private val watcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
            if (s == null) return
            removed = if (count > 0) s.subSequence(start, start + count).toString() else ""
            selBefore = et?.selectionStart ?: start
        }

        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            if (s == null) return
            val inserted = if (count > 0) s.subSequence(start, start + count).toString() else ""
            newlineAt = -1
            eatAt = -1
            editFrom = start
            editTo = start + count
            if (!(doc.editing || doc.ticking) || removed == inserted) return
            try { doc.lineStarts?.applyEdit(start, removed, inserted) } catch (t: Throwable) { doc.lineStarts = LineStarts.of(s) }
            if (!suppressRecord) {
                val composing = s is Spannable && BaseInputConnection.getComposingSpanStart(s) >= 0
                val hint = pendingHint ?: if (inserted.length > 1 && removed.isEmpty() && !composing) MergeHint.NEVER else MergeHint.AUTO
                pendingHint = null
                doc.undo.record(TextEdit(start, removed, inserted, selBefore, start + inserted.length, System.currentTimeMillis()), hint)
                if (inserted == "\n" && removed.isEmpty() && hint != MergeHint.FORCE) newlineAt = start
                if (count == 0 && before == 1 && removed == " " && hint != MergeHint.FORCE && richNow(s.length)) eatAt = start
            }
            doc.revision = doc.undo.revision()
            updateUndoState()
            scheduleDraft()
            scheduleHighlight(150)
            updateGutter()
            findInvalidate()
        }

        override fun afterTextChanged(s: Editable?) {
            val at = newlineAt
            val eat = eatAt
            newlineAt = -1
            eatAt = -1
            if (s == null) return
            // One press of the delete key takes a whole tick box or dot away.
            val rest = if (eat >= 0 && !suppressRecord) NoteInk.leftover(s, eat) else null
            if (rest != null) {
                pendingHint = MergeHint.FORCE
                s.delete(rest.first, rest.last + 1)
                return
            }
            dressNow(editFrom.coerceAtMost(s.length), editTo.coerceAtMost(s.length))
            if (popAt >= 0) et?.let { pop(it) }
            if (at < 0 || suppressRecord) return
            if (doc.prose) {
                val r = try { NoteText.continueList(s, at) } catch (t: Throwable) { null }
                if (r != null && r.start in 0..r.end && r.end <= s.length) {
                    pendingHint = MergeHint.FORCE
                    s.replace(r.start, r.end, r.replacement)
                    try { et?.setSelection(r.selStart.coerceIn(0, s.length)) } catch (t: Throwable) { }
                    return
                }
            }
            val l = doc.lang
            val bracket = l == Syntax.Lang.CLIKE || l == Syntax.Lang.CSS || l == Syntax.Lang.JSON
            val ins = try { TextIndent.autoIndent(s, at, doc.indent, bracket) } catch (t: Throwable) { "" }
            if (ins.isNotEmpty() && at + 1 <= s.length) {
                pendingHint = MergeHint.FORCE
                s.insert(at + 1, ins)
            }
        }
    }

    private fun updateUndoState() {
        canUndo = doc.undo.canUndo()
        canRedo = doc.undo.canRedo()
    }

    fun undo() {
        val e = et ?: return
        if (!doc.editing) return
        val step = doc.undo.undo() ?: return
        val t = e.text
        val a = step.start.coerceIn(0, t.length)
        val b = (step.start + step.inserted.length).coerceIn(a, t.length)
        programmatic(e) { t.replace(a, b, step.removed) }
        try { e.setSelection(step.selBefore.coerceIn(0, t.length)) } catch (x: Throwable) { }
        doc.revision = doc.undo.revision()
        updateUndoState()
        scrollCursorIntoView()
    }

    fun redo() {
        val e = et ?: return
        if (!doc.editing) return
        val step = doc.undo.redo() ?: return
        val t = e.text
        val a = step.start.coerceIn(0, t.length)
        val b = (step.start + step.removed.length).coerceIn(a, t.length)
        programmatic(e) { t.replace(a, b, step.inserted) }
        try { e.setSelection(step.selAfter.coerceIn(0, t.length)) } catch (x: Throwable) { }
        doc.revision = doc.undo.revision()
        updateUndoState()
        scrollCursorIntoView()
    }

    /** An edit that must not be recorded (undo, redo): composing spans off before, the IME restarted after. */
    private fun programmatic(e: CodeEditText, block: () -> Unit) {
        BaseInputConnection.removeComposingSpans(e.text)
        suppressRecord = true
        try { block() } finally { suppressRecord = false }
        imm(e)?.restartInput(e)
    }

    /** The draft banner's Restore: replace the whole text with the draft as one undoable step. */
    fun applyRestored(text: String): Boolean {
        val e = et ?: return false
        if (gen < 0) return false
        doc.editing = true
        e.filters = arrayOf<InputFilter>()
        pendingHint = MergeHint.NEVER
        BaseInputConnection.removeComposingSpans(e.text)
        e.text.replace(0, e.text.length, text)
        val sp = tabSpan
        if (sp != null && e.text.getSpanStart(sp) < 0) swapTabStops()
        doc.metaDirty = true
        imm(e)?.restartInput(e)
        return true
    }

    /** On main, O(n). Only for save, draft, find, replace-all and preview: never per keystroke. */
    fun snapshot(): String = et?.text?.toString() ?: doc.text ?: ""

    /** Lines with wc -l semantics, for the subtitle. */
    fun lineTotal(): Int {
        val ls = doc.lineStarts ?: return doc.lineTotal
        val t = et?.text
        val len = t?.length ?: (doc.text?.length ?: 0)
        if (len == 0) return 0
        val last = if (t != null) t[len - 1] else (doc.text ?: " ")[len - 1]
        return ls.lineCount - (if (last == '\n') 1 else 0)
    }

    // ---------------------------------------------------------------- cursor, scrolling

    private fun onSelection(s: Int, en: Int) {
        selS = s
        selE = en
        handler.removeCallbacks(cursorRunnable)
        handler.post(cursorRunnable)
        et?.invalidate()
    }

    private fun updateCursor() {
        val s = selS
        val en = selE
        doc.cursor = s
        doc.selEnd = en
        hasSelection = s != en
        selectedChars = abs(en - s)
        val ls = doc.lineStarts ?: return
        if (s < 0) return
        try {
            val l = ls.lineOf(s)
            doc.lineOfCursor = l + 1
            doc.colOfCursor = s - ls.startOf(l) + 1
        } catch (t: Throwable) { }
        reveal()
    }

    fun collapseSelection() {
        val e = et ?: return
        try { e.setSelection(e.selectionEnd) } catch (t: Throwable) { }
    }

    fun selectAll() {
        val e = et ?: return
        e.requestFocus()
        e.selectAll()
    }

    private fun currentPos(): FileMemory {
        val e = et
        val cursor = e?.selectionStart?.coerceAtLeast(0) ?: 0
        return FileMemory(firstVisibleLine() + 1, cursor, (TextEditorPrefs.font * 10f).roundToInt(), TextEditorPrefs.wrap)
    }

    /** 0-based document line at the top of the screen. */
    fun firstVisibleLine(): Int {
        val ls = doc.lineStarts ?: return 0
        return try { ls.lineOf(offsetAtTop()) } catch (t: Throwable) { 0 }
    }

    private fun offsetAtTop(): Int {
        val e = et ?: return 0
        val s = sv ?: return 0
        val lay = e.layout ?: return 0
        return lay.getLineStart(lay.getLineForVertical((s.scrollY - e.paddingTop).coerceAtLeast(0)))
    }

    private fun cursorOnScreen(): Boolean {
        val e = et ?: return false
        val s = sv ?: return false
        val lay = e.layout ?: return false
        val off = e.selectionStart
        if (off < 0) return false
        val line = lay.getLineForOffset(off)
        val top = lay.getLineTop(line) + e.paddingTop
        return top >= s.scrollY && top <= s.scrollY + s.height
    }

    /** 0-based document line to the top of the screen. */
    fun scrollToLine(line: Int) {
        val ls = doc.lineStarts ?: return
        val l = line.coerceIn(0, maxOf(0, ls.lineCount - 1))
        val off = try { ls.startOf(l) } catch (t: Throwable) { 0 }
        val e = et ?: return
        val s = sv ?: return
        val lay = e.layout ?: return
        val y = lay.getLineTop(lay.getLineForOffset(off.coerceIn(0, e.text.length))) + e.paddingTop
        s.scrollTo(0, y)
    }

    fun scrollToOffset(off: Int, topThird: Boolean) {
        val e = et ?: return
        val s = sv ?: return
        val lay = e.layout
        if (lay == null) {
            e.doOnNextLayout { scrollToOffset(off, topThird) }
            return
        }
        val line = lay.getLineForOffset(off.coerceIn(0, e.text.length))
        val top = lay.getLineTop(line) + e.paddingTop
        val y = if (topThird) top - s.height / 3 else top
        s.scrollTo(0, y.coerceAtLeast(0))
        if (!lastStyleWrap()) {
            val x = lay.getPrimaryHorizontal(off.coerceIn(0, e.text.length)).toInt()
            val visible = x - e.scrollX
            if (visible < 0 || visible > e.width - e.paddingLeft - e.paddingRight) e.scrollTo(maxOf(0, x - e.width / 3), 0)
        }
    }

    private fun lastStyleWrap(): Boolean = lastStyle?.wrap ?: true

    fun scrollCursorIntoView() {
        val e = et ?: return
        val s = sv ?: return
        val lay = e.layout ?: return
        val off = e.selectionEnd
        if (off < 0) return
        val line = lay.getLineForOffset(off.coerceIn(0, e.text.length))
        val top = lay.getLineTop(line) + e.paddingTop
        val bottom = lay.getLineBottom(line) + e.paddingTop
        if (top < s.scrollY || bottom > s.scrollY + s.height) s.scrollTo(0, (bottom - (s.height * 0.7f).toInt()).coerceAtLeast(0))
    }

    fun goToLine(line: Int, col: Int) {
        val e = et ?: return
        val ls = doc.lineStarts ?: return
        val l = (line - 1).coerceIn(0, maxOf(0, ls.lineCount - 1))
        val len = e.text.length
        val start = try { ls.startOf(l) } catch (t: Throwable) { 0 }
        val lineEnd = if (l + 1 < ls.lineCount) (try { ls.startOf(l + 1) - 1 } catch (t: Throwable) { len }) else len
        val off = (start + col - 1).coerceIn(start.coerceAtMost(len), lineEnd.coerceIn(0, len))
        goToOffset(off)
    }

    fun goToOffset(off: Int) {
        val e = et ?: return
        val o = off.coerceIn(0, e.text.length)
        try { e.setSelection(o) } catch (t: Throwable) { }
        if (doc.editing) e.requestFocus()
        scrollToOffset(o, true)
    }

    fun goTop() {
        sv?.scrollTo(0, 0)
        val e = et ?: return
        if (doc.editing) try { e.setSelection(0) } catch (t: Throwable) { }
    }

    fun goEnd() {
        val e = et ?: return
        val s = sv ?: return
        s.scrollTo(0, maxOf(0, e.height - s.height))
        if (doc.editing) try { e.setSelection(e.text.length) } catch (t: Throwable) { }
    }

    private fun scrollRange(): Int {
        val s = sv ?: return 0
        val child = s.getChildAt(0) ?: return 0
        return maxOf(0, child.height - s.height)
    }

    fun scrollToFraction(f: Float) {
        val s = sv ?: return
        s.scrollTo(0, (f.coerceIn(0f, 1f) * scrollRange()).toInt())
    }

    /** 1-based document line at a scroll fraction, for the fast-scroller bubble. */
    fun lineAtFraction(f: Float): String {
        val e = et ?: return ""
        val lay = e.layout ?: return ""
        val ls = doc.lineStarts ?: return ""
        val y = (f.coerceIn(0f, 1f) * scrollRange()).toInt()
        val off = lay.getLineStart(lay.getLineForVertical((y - e.paddingTop).coerceAtLeast(0)))
        val line = try { ls.lineOf(off) + 1 } catch (t: Throwable) { 1 }
        return "%,d".format(line)
    }

    private fun onScrolled(y: Int) {
        val range = scrollRange()
        titleGone = y > (et?.textSize ?: 40f) * 1.6f
        scrollFraction = if (range <= 0) 0f else (y.toFloat() / range.toFloat()).coerceIn(0f, 1f)
        updateScrollInfo()
        scheduleHighlight(120)
    }

    private fun updateScrollInfo() {
        val s = sv ?: return
        tall = scrollRange() > 2 * s.height
    }

    // ---------------------------------------------------------------- extra keys

    fun insertSymbol(sym: String) {
        val e = et ?: return
        if (!doc.editing) return
        val a = minOf(e.selectionStart, e.selectionEnd).coerceAtLeast(0)
        val b = maxOf(e.selectionStart, e.selectionEnd).coerceAtLeast(0)
        e.text.replace(a, b, sym)
    }

    /** One undoable edit worked out by a pure function. */
    private fun applyEdit(r: LineEditResult) {
        val e = et ?: return
        if (r.end < r.start || r.start < 0 || r.end > e.text.length) return
        pendingHint = MergeHint.NEVER
        BaseInputConnection.removeComposingSpans(e.text)
        e.text.replace(r.start, r.end, r.replacement)
        try { e.setSelection(r.selStart.coerceIn(0, e.text.length), r.selEnd.coerceIn(0, e.text.length)) } catch (t: Throwable) { }
        imm(e)?.restartInput(e)
    }

    fun mark(kind: NoteMark) {
        val e = et ?: return
        if (!doc.editing) return
        applyEdit(try { NoteText.mark(e.text, e.selectionStart.coerceAtLeast(0), e.selectionEnd.coerceAtLeast(0), kind) } catch (t: Throwable) { return })
    }

    fun wrapWith(mark: String) {
        val e = et ?: return
        if (!doc.editing) return
        applyEdit(try { NoteText.wrap(e.text, e.selectionStart.coerceAtLeast(0), e.selectionEnd.coerceAtLeast(0), mark) } catch (t: Throwable) { return })
    }

    /** Runs a text tool on the selected lines, or on everything when nothing is selected. */
    fun runTool(tool: TextTool) {
        val e = et ?: return
        if (!doc.editing) return
        val all = e.text.toString()
        var a = minOf(e.selectionStart, e.selectionEnd).coerceAtLeast(0)
        var b = maxOf(e.selectionStart, e.selectionEnd).coerceAtLeast(0)
        val whole = a == b
        if (whole) { a = 0; b = all.length }
        val byLetter = tool == TextTool.UPPER || tool == TextTool.LOWER || tool == TextTool.TITLE || tool == TextTool.SENTENCE
        if (!whole && !byLetter) {
            while (a > 0 && all[a - 1] != '\n') a--
            while (b < all.length && all[b] != '\n') b++
        }
        val rev = doc.revision
        vm.viewModelScope.launch {
            val out = withContext(Dispatchers.Default) { try { NoteText.apply(tool, all.substring(a, b)) } catch (t: Throwable) { null } }
            if (out == null || et == null || doc.revision != rev) { toast(e.context, "The text changed, so nothing was done. Try again."); return@launch }
            if (out == all.substring(a, b)) { toast(e.context, "Nothing to change"); return@launch }
            applyEdit(LineEditResult(a, b, out, if (whole) 0 else a, if (whole) 0 else a + out.length))
        }
    }

    /** The selected text, or "" when nothing is selected. */
    fun selectedText(): String {
        val e = et ?: return ""
        val a = minOf(e.selectionStart, e.selectionEnd).coerceAtLeast(0)
        val b = maxOf(e.selectionStart, e.selectionEnd).coerceAtLeast(0)
        return if (a == b) "" else e.text.subSequence(a, b).toString()
    }

    /** The text from the first line on screen to the end. */
    fun textFromHere(): String {
        val e = et ?: return doc.text ?: ""
        return e.text.subSequence(offsetAtTop().coerceIn(0, e.text.length), e.text.length).toString()
    }

    fun moveCursor(keyCode: Int) {
        val e = et ?: return
        e.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        e.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    fun indent(outdent: Boolean) {
        val e = et ?: return
        if (!doc.editing) return
        val s = minOf(e.selectionStart, e.selectionEnd).coerceAtLeast(0)
        val en = maxOf(e.selectionStart, e.selectionEnd).coerceAtLeast(0)
        val r = try {
            if (outdent) TextIndent.outdentLines(e.text, s, en, doc.indent) else TextIndent.indentLines(e.text, s, en, doc.indent)
        } catch (t: Throwable) { null } ?: return
        if (r.end < r.start || r.end > e.text.length) return
        pendingHint = MergeHint.NEVER
        e.text.replace(r.start, r.end, r.replacement)
        try { e.setSelection(r.selStart.coerceIn(0, e.text.length), r.selEnd.coerceIn(0, e.text.length)) } catch (t: Throwable) { }
    }

    /** Tab: insert one indent unit, or indent the selected lines (Shift = outdent). */
    fun tabKey(outdent: Boolean) {
        val e = et ?: return
        if (!doc.editing) return
        val s = minOf(e.selectionStart, e.selectionEnd).coerceAtLeast(0)
        val en = maxOf(e.selectionStart, e.selectionEnd).coerceAtLeast(0)
        val multiLine = en > s && e.text.subSequence(s, en).contains('\n')
        if (outdent || multiLine) indent(outdent) else insertSymbol(doc.indent.unit)
    }

    // ---------------------------------------------------------------- highlighting

    private fun scheduleHighlight(delayMs: Long) {
        handler.removeCallbacks(highlightRunnable)
        handler.postDelayed(highlightRunnable, delayMs)
    }

    /** Colour-only spans for the visible range plus two screens each way. Never metric-affecting spans. */
    private fun applyHighlight() {
        val e = et ?: return
        val s = sv ?: return
        val lay = e.layout ?: return
        val t = e.text ?: return
        val dressed = richNow(t.length)
        val lang = doc.lang
        if (!dressed && lang == null) return
        val h = max(s.height, 1)
        val top = (s.scrollY - 2 * h - e.paddingTop).coerceAtLeast(0)
        val bottom = (s.scrollY + 3 * h - e.paddingTop).coerceAtLeast(0)
        var a = lay.getLineStart(lay.getLineForVertical(top))
        var b = lay.getLineEnd(lay.getLineForVertical(bottom))
        a = if (a <= 0) 0 else t.lastIndexOf('\n', a - 1) + 1
        b = b.coerceIn(a, t.length)
        if (b - a > 40_000) b = a + 40_000
        if (dressed) {
            hasFence = TextUtils.indexOf(t, "```") >= 0
            dressNow(a, b)
            return
        }
        if (lang == null) return
        val spans: List<HlSpan> = try { Syntax.spans(t.subSequence(a, b).toString(), lang) } catch (x: Throwable) { emptyList() }
        for (sp in hlSpans) t.removeSpan(sp)
        hlSpans.clear()
        val dark = lastStyle?.darkSyntax ?: true
        var n = 0
        for (sp in spans) {
            if (n >= 4000) break
            val fs = ForegroundColorSpan(Syntax.colorOf(sp.kind, dark).toArgb())
            val from = (a + sp.start).coerceIn(0, t.length)
            val to = (a + sp.end).coerceIn(from, t.length)
            if (to > from) {
                t.setSpan(fs, from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                hlSpans.add(fs)
                n++
            }
        }
    }

    // ---------------------------------------------------------------- find and replace

    fun findRun(query: String, opt: FindOptions, jump: Boolean = true) {
        findQuery = query
        findOpt = opt
        findJob?.cancel()
        if (query.isEmpty()) {
            findResult = null
            currentMatch = -1
            findError = null
            findFrom = -1
            paintMatches()
            return
        }
        findJob = vm.viewModelScope.launch {
            delay(250)
            val text = snapshot()
            val r = withContext(Dispatchers.Default) { try { TextSearch.findAll(text, query, opt) } catch (t: Throwable) { null } } ?: return@launch
            val err = r.error
            if (err != null && r.count == 0 && findResult != null && err == "Pattern too slow") {
                findError = err
                return@launch
            }
            findError = err
            findResult = r
            val e = et
            val from = if (findFrom >= 0) findFrom else if (e == null) 0 else if (doc.editing) e.selectionStart.coerceAtLeast(0) else offsetAtTop()
            val jumpNow = jump || findFrom >= 0
            findFrom = -1
            currentMatch = if (r.count == 0) -1 else {
                val k = textLowerBound(r.starts, r.count, from)
                if (k >= r.count) 0 else k
            }
            paintMatches()
            if (currentMatch >= 0 && jumpNow) {
                scrollToOffset(r.starts[currentMatch], true)
                scheduleHighlight(120)
            }
        }
    }

    private fun findInvalidate() {
        if (findQuery.isNotEmpty()) findRun(findQuery, findOpt, jump = false)
    }

    fun nextMatch(dir: Int) {
        val r = findResult ?: return
        if (r.count == 0) return
        currentMatch = (((if (currentMatch < 0) 0 else currentMatch + dir) % r.count) + r.count) % r.count
        paintMatches()
        scrollToOffset(r.starts[currentMatch], true)
        scheduleHighlight(120)
    }

    /** Closing find selects the current match (the selection is not drawn while the find field has focus). */
    fun closeFind() {
        val r = findResult
        val i = currentMatch
        findJob?.cancel()
        findQuery = ""
        findResult = null
        currentMatch = -1
        findError = null
        paintMatches()
        val e = et ?: return
        if (r != null && i >= 0 && i < r.count) {
            val len = e.text.length
            try { e.setSelection(r.starts[i].coerceIn(0, len), r.ends[i].coerceIn(0, len)) } catch (t: Throwable) { }
            e.requestFocus()
        }
    }

    /** Background spans for matches in the visible range plus one screen each way (at most 300). */
    private fun paintMatches() {
        val e = et ?: return
        val t = e.text ?: return
        for (sp in matchSpans) t.removeSpan(sp)
        matchSpans.clear()
        val r = findResult ?: return
        val st = lastStyle ?: return
        val s = sv ?: return
        val lay = e.layout ?: return
        if (r.count == 0) return
        val h = max(s.height, 1)
        val a = lay.getLineStart(lay.getLineForVertical((s.scrollY - h - e.paddingTop).coerceAtLeast(0)))
        val b = lay.getLineEnd(lay.getLineForVertical((s.scrollY + 2 * h - e.paddingTop).coerceAtLeast(0)))
        var i = (textLowerBound(r.starts, r.count, a) - 1).coerceAtLeast(0)
        var n = 0
        while (i < r.count && r.starts[i] < b && n < 300) {
            val ms = r.starts[i].coerceIn(0, t.length)
            val me = r.ends[i].coerceIn(ms, t.length)
            if (me > ms) {
                val sp = BackgroundColorSpan(if (i == currentMatch) st.currentBg else st.matchBg)
                t.setSpan(sp, ms, me, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                matchSpans.add(sp)
                n++
            }
            i++
        }
    }

    fun replaceCurrent(repl: String) {
        val e = et ?: return
        if (!doc.editing) return
        val r = findResult ?: return
        val i = currentMatch
        if (i < 0 || i >= r.count) return
        val t = e.text
        val start = r.starts[i]
        if (start > t.length) {
            findRun(findQuery, findOpt)
            return
        }
        val end = try { TextSearch.matchAt(t, start, findQuery, findOpt) } catch (x: Throwable) { -1 }
        val exp = if (end < 0) null else try { TextSearch.expandReplacement(t, start, findQuery, findOpt, repl) } catch (x: Throwable) { null }
        if (exp == null) {
            findRun(findQuery, findOpt)
            return
        }
        pendingHint = MergeHint.NEVER
        findFrom = start + exp.length
        BaseInputConnection.removeComposingSpans(t)
        t.replace(start, end, exp)
        imm(e)?.restartInput(e)
    }

    /** One Editable.replace for the whole span of matches, so it is one undo step. */
    fun replaceAll(repl: String) {
        if (et == null || !doc.editing || findQuery.isEmpty()) return
        val text = snapshot()
        val rev = doc.revision
        val q = findQuery
        val o = findOpt
        vm.viewModelScope.launch {
            val r = withContext(Dispatchers.Default) { try { TextSearch.replaceAll(text, q, o, repl) } catch (t: Throwable) { null } } ?: return@launch
            val err = r.error
            if (err != null) {
                findError = err
                return@launch
            }
            val ed = et ?: return@launch
            if (doc.revision != rev) {
                toast(ed.context, "The text changed while replacing. Try again.")
                return@launch
            }
            if (r.count == 0) {
                toast(ed.context, "Nothing to replace")
                return@launch
            }
            val t = ed.text
            if (r.from < 0 || r.to > t.length || r.to < r.from) return@launch
            pendingHint = MergeHint.NEVER
            BaseInputConnection.removeComposingSpans(t)
            t.replace(r.from, r.to, r.replacement)
            imm(ed)?.restartInput(ed)
            toast(ed.context, "Replaced " + r.count)
        }
    }

    // ---------------------------------------------------------------- drafts

    private fun scheduleDraft() {
        handler.removeCallbacks(draftRunnable)
        handler.postDelayed(draftRunnable, 2000)
        draftPending = true
    }

    /** Writes the draft when dirty; deletes it when clean (unless a draft is being offered). */
    fun flushDraftNow() {
        handler.removeCallbacks(draftRunnable)
        draftPending = false
        if (doc.dirty) vm.writeDraft(doc, snapshot())
        else if (doc.draftOffer == null && doc.phase == DocPhase.READY) vm.deleteDraftFile(doc)
    }

    // ---------------------------------------------------------------- gutter

    private fun updateGutter() {
        val e = et ?: return
        val st = lastStyle ?: return
        val dens = e.resources.displayMetrics.density
        val lines = doc.lineStarts?.lineCount ?: 1
        val digits = max(4, lines.toString().length)
        val gutter = if (st.numbers) (digits * charWidth + 16f * dens).toInt() else ((if (doc.prose) 20f else 12f) * dens).toInt()
        e.gutterWidth = if (st.numbers) gutter else 0
        e.gutterGap = 8f * dens
        if (e.paddingLeft != gutter) e.setPadding(gutter, (8f * dens).toInt(), ((if (doc.prose) 20f else 12f) * dens).toInt(), ((if (doc.prose) 40f else 8f) * dens).toInt())
    }
}

/** Hosts the document views. `update` is cheap and never calls setText. */
@Composable
fun CodeEditorHost(doc: TextDoc, controller: DocController, style: EditorStyle, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx -> controller.createViews(ctx, style) },
        modifier = modifier.fillMaxSize().testTag("text-doc").semantics { contentDescription = "Document" },
        onRelease = { v -> controller.detach(v) },
        update = { _ -> controller.applyStyle(style) },
    )
    LaunchedEffect(doc.editing) { controller.setEditing(doc.editing) }
    LaunchedEffect(doc.loadGen) { controller.syncText() }
}

private val EXTRA_SYMBOLS = listOf(
    "{", "}", "(", ")", "[", "]", "<", ">", "=", ";", ":", "\"", "'", "/", "\\", "|", "&", "!", "?", "#", "$", "%",
    "*", "+", "-", "_", "~", "@", "^",
)

/** Lists, headings and marks for notes. Icons, because these are not characters people know. */
@Composable
fun NoteKeysRow(controller: DocController) {
    val look = LocalLook.current
    Row(
        Modifier.fillMaxWidth().height(50.dp).background(look.panel).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconKey(Ic.Undo, "Undo", controller.canUndo) { controller.undo() }
        IconKey(Ic.Redo, "Redo", controller.canRedo) { controller.redo() }
        IconKey(Ic.Checklist, "Checkbox") { controller.mark(NoteMark.CHECK) }
        IconKey(Ic.Bullets, "Bullet list") { controller.mark(NoteMark.BULLET) }
        IconKey(Ic.Numbered, "Numbered list") { controller.mark(NoteMark.NUMBER) }
        IconKey(Ic.Heading, "Heading") { controller.mark(NoteMark.HEADING) }
        IconKey(Ic.Bold, "Bold") { controller.wrapWith("**") }
        IconKey(Ic.Italic, "Italic") { controller.wrapWith("*") }
        IconKey(Ic.Strike, "Strike through") { controller.wrapWith("~~") }
        IconKey(Ic.Quote, "Quote") { controller.mark(NoteMark.QUOTE) }
        IconKey(Ic.Code, "Code") { controller.wrapWith("`") }
        IconKey(Ic.Calendar, "Today's date") { controller.insertSymbol(SimpleDateFormat("d MMMM yyyy", Locale.getDefault()).format(Date())) }
        IconKey(Ic.ChevronLeft, "Cursor left") { controller.moveCursor(KeyEvent.KEYCODE_DPAD_LEFT) }
        IconKey(Ic.ChevronRight, "Cursor right") { controller.moveCursor(KeyEvent.KEYCODE_DPAD_RIGHT) }
    }
}

@Composable
private fun IconKey(icon: ImageVector, desc: String, enabled: Boolean = true, onClick: () -> Unit) {
    val look = LocalLook.current
    Box(
        Modifier.size(46.dp).focusProperties { canFocus = false }.press(look.chip, shrink = 0.9f, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = desc, tint = if (enabled) look.ink else look.line, modifier = Modifier.size(23.dp)) }
}

/** Edit mode only. The keys never take focus, so the EditText keeps it and the keyboard stays open. */
@Composable
fun ExtraKeysRow(controller: DocController) {
    val fg = MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth().height(44.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh).horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ExtraKey("⇥", "Tab", fg, onLong = { controller.indent(true) }) { controller.tabKey(false) }
        ExtraKey("↶", "Undo", fg.copy(alpha = if (controller.canUndo) 1f else 0.38f)) { controller.undo() }
        ExtraKey("↷", "Redo", fg.copy(alpha = if (controller.canRedo) 1f else 0.38f)) { controller.redo() }
        ExtraKey("◀", "Cursor left", fg) { controller.moveCursor(KeyEvent.KEYCODE_DPAD_LEFT) }
        ExtraKey("▶", "Cursor right", fg) { controller.moveCursor(KeyEvent.KEYCODE_DPAD_RIGHT) }
        ExtraKey("▲", "Cursor up", fg) { controller.moveCursor(KeyEvent.KEYCODE_DPAD_UP) }
        ExtraKey("▼", "Cursor down", fg) { controller.moveCursor(KeyEvent.KEYCODE_DPAD_DOWN) }
        for (s in EXTRA_SYMBOLS) ExtraKey(s, s, fg) { controller.insertSymbol(s) }
    }
}

@Composable
private fun ExtraKey(glyph: String, cd: String, color: Color, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .focusProperties { canFocus = false }
            .combinedClickable(onClick = onClick, onLongClick = onLong)
            .semantics { contentDescription = cd },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, color = color, fontSize = 18.sp, fontFamily = FontFamily.Monospace)
    }
}
