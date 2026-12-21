package com.karthik.unicorn

// check:allow p c

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.Spannable
import android.text.Spanned
import android.text.TextPaint
import android.text.style.LeadingMarginSpan
import android.text.style.MetricAffectingSpan
import android.text.style.ReplacementSpan
import android.text.style.UpdateLayout

/** Colours, sizes and faces a note is drawn with. One is made each time the look changes. */
class NoteLook(
    val ink: Int, val mute: Int, val line: Int, val accent: Int, val onAccent: Int, val code: Int,
    /** Text size and one dp, in pixels; how wide the text column is. */
    val em: Float, val dp: Float, val wide: Int,
    val bold: Typeface, val title: Typeface, val mono: Typeface,
)

/** Every span NoteDress puts on a note, so it can tell its own from the keyboard's. */
interface NoteSpan {
    val key: String
    val look: NoteLook
}

private class InkSpan(
    override val key: String, override val look: NoteLook,
    private val face: Typeface? = null, private val scale: Float = 1f, private val color: Int = 0, private val strike: Boolean = false, private val lean: Boolean = false,
) : MetricAffectingSpan(), NoteSpan {
    override fun updateMeasureState(p: TextPaint) {
        if (face != null) p.typeface = face
        if (scale != 1f) p.textSize = p.textSize * scale
        if (lean) p.textSkewX = -0.2f
    }

    override fun updateDrawState(p: TextPaint) {
        updateMeasureState(p)
        if (color != 0) p.color = color
        if (strike) p.isStrikeThruText = true
    }
}

/** Takes the marks out of sight. The characters stay in the text. */
private class GoneSpan(override val key: String, override val look: NoteLook) : ReplacementSpan(), NoteSpan {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int = 0
    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {}
}

/** A tick box in place of "- [ ] ". `grow` runs from 0 to 1 after a tap. */
class BoxSpan(override val key: String, override val look: NoteLook, private val done: Boolean) : ReplacementSpan(), NoteSpan {
    var grow = 1f

    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int = width(look)

    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val s = look.em * 1.12f
        val fm = paint.fontMetrics
        val mid = y + (fm.ascent + fm.descent) / 2f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val w = look.dp * 1.8f
        val r = s * 0.28f
        val box = RectF(x + w / 2f, mid - s / 2f, x + w / 2f + s, mid + s / 2f)
        if (!done || grow < 1f) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = w
            p.color = look.mute
            canvas.drawRoundRect(box, r, r, p)
        }
        if (!done) return
        val g = grow.coerceIn(0f, 1f)
        val fill = 0.55f + 0.45f * g
        p.style = Paint.Style.FILL
        p.color = look.accent
        p.alpha = (255 * (g * 2f).coerceAtMost(1f)).toInt()
        val cx = box.centerX()
        val half = s / 2f * fill + w / 2f
        canvas.drawRoundRect(RectF(cx - half, mid - half, cx + half, mid + half), r * fill, r * fill, p)
        val tick = Path()
        tick.moveTo(cx - s * 0.25f, mid + s * 0.02f)
        tick.lineTo(cx - s * 0.06f, mid + s * 0.21f)
        tick.lineTo(cx + s * 0.27f, mid - s * 0.19f)
        p.style = Paint.Style.STROKE
        p.strokeWidth = look.dp * 2.1f
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.color = look.onAccent
        if (g >= 1f) canvas.drawPath(tick, p) else {
            val m = PathMeasure(tick, false)
            val part = Path()
            m.getSegment(0f, m.length * ((g - 0.25f) / 0.75f).coerceIn(0f, 1f), part, true)
            canvas.drawPath(part, p)
        }
    }

    companion object { fun width(look: NoteLook): Int = (look.em * 1.72f + look.dp * 1.8f).toInt() }
}

/** A round dot in place of "-". */
private class DotSpan(override val key: String, override val look: NoteLook) : ReplacementSpan(), NoteSpan {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int = width(look)
    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = look.accent
        val fm = paint.fontMetrics
        canvas.drawCircle(x + look.em * 0.32f, y + (fm.ascent + fm.descent) / 2f + look.dp * 0.5f, look.em * 0.155f, p)
    }

    companion object { fun width(look: NoteLook): Int = (look.em * 0.72f).toInt() }
}

/** A line across the page in place of "---". */
private class RuleSpan(override val key: String, override val look: NoteLook) : ReplacementSpan(), NoteSpan {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int = (look.em * 2f).toInt()
    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = look.line
        p.strokeWidth = look.dp * 1.5f
        val fm = paint.fontMetrics
        val mid = y + (fm.ascent + fm.descent) / 2f
        canvas.drawLine(x, mid, x + look.wide, mid, p)
    }
}

/** The second line of a list item starts under the first letter, not under the dot. */
private class HangSpan(override val key: String, override val look: NoteLook, private val px: Int) : LeadingMarginSpan, UpdateLayout, NoteSpan {
    override fun getLeadingMargin(first: Boolean): Int = if (first) 0 else px
    override fun drawLeadingMargin(c: Canvas?, p: Paint?, x: Int, dir: Int, top: Int, baseline: Int, bottom: Int, text: CharSequence?, start: Int, end: Int, first: Boolean, layout: Layout?) {}
}

/** The bar beside a quote. */
private class BarSpan(override val key: String, override val look: NoteLook) : LeadingMarginSpan, UpdateLayout, NoteSpan {
    override fun getLeadingMargin(first: Boolean): Int = (look.em * 0.95f).toInt()
    override fun drawLeadingMargin(c: Canvas?, p: Paint?, x: Int, dir: Int, top: Int, baseline: Int, bottom: Int, text: CharSequence?, start: Int, end: Int, first: Boolean, layout: Layout?) {
        if (c == null) return
        val b = Paint()
        b.color = look.accent
        val w = look.dp * 3f
        c.drawRect(minOf(x.toFloat(), x + dir * w), top.toFloat(), maxOf(x.toFloat(), x + dir * w), bottom.toFloat(), b)
    }
}

/** Dresses notes: headings, ticks, dots and bold on top of the plain text that is saved. */
object NoteDress {
    /** Longer texts keep plain colours: laying out this many sizes would slow typing down. */
    const val MAX = 60_000
    private const val FLAGS = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE

    private class Want(val s: Int, val e: Int, val key: String, val para: Boolean, val make: () -> NoteSpan)

    fun strip(t: Spannable) {
        for (s in t.getSpans(0, t.length, NoteSpan::class.java)) t.removeSpan(s)
    }

    /**
     * Makes the spans on the whole lines from `from` to `to` match the text. Only what changed is touched, because each
     * span that comes or goes lays its paragraph out again. `cursor`: the marks on its line are shown (-1: none are).
     */
    fun dress(t: Spannable, from: Int, to: Int, cursor: Int, titled: Boolean, fenced: Boolean, look: NoteLook, paint: Paint) {
        val a = lineStart(t, from)
        val b = lineEnd(t, to)
        val curA = if (cursor < 0) -1 else lineStart(t, cursor)
        val curB = if (cursor < 0) -1 else lineEnd(t, cursor)
        val runs = NoteInk.runs(t, a, b, if (titled) NoteInk.titleAt(t) else -1, fenced)
        val want = ArrayList<Want>(runs.size + 4)
        var headEnd = -1
        var item: InkRun? = null
        fun hang(px: Int) {
            val i = item ?: return
            val gap = if (i.level == 0) 0f else paint.measureText(t.subSequence(i.start, i.start + i.level).toString().replace("\t", "    "))
            val w = (gap + px).toInt()
            want.add(Want(i.start, i.end, "i$w", true) { HangSpan("i$w", look, w) })
            item = null
        }
        for (r in runs) {
            val shown = r.start in curA..curB && curA >= 0
            when (r.ink) {
                Ink.HEAD1, Ink.HEAD2, Ink.HEAD3 -> {
                    headEnd = r.end
                    val k = if (r.ink == Ink.HEAD1) "h1" else if (r.ink == Ink.HEAD2) "h2" else "h3"
                    val scale = if (r.ink == Ink.HEAD1) 1.5f else if (r.ink == Ink.HEAD2) 1.25f else 1.1f
                    want.add(Want(r.start, r.end, k, false) { InkSpan(k, look, face = look.title, scale = scale) })
                }
                Ink.BOLD -> if (r.start >= headEnd) want.add(Want(r.start, r.end, "b", false) { InkSpan("b", look, face = look.bold) })
                Ink.ITALIC -> want.add(Want(r.start, r.end, "t", false) { InkSpan("t", look, lean = true) })
                Ink.STRIKE -> want.add(Want(r.start, r.end, "s", false) { InkSpan("s", look, strike = true) })
                Ink.CODE -> want.add(Want(r.start, r.end, "c", false) { InkSpan("c", look, face = look.mono, scale = 0.92f, color = look.code) })
                Ink.LINK -> want.add(Want(r.start, r.end, "l", false) { InkSpan("l", look, color = look.accent) })
                Ink.MARK -> if (shown) want.add(Want(r.start, r.end, "M", false) { InkSpan("M", look, color = look.mute) }) else want.add(Want(r.start, r.end, "m", false) { GoneSpan("m", look) })
                Ink.QUOTE -> {
                    want.add(Want(r.start, r.end, "q", true) { BarSpan("q", look) })
                    want.add(Want(r.start, r.end, "Q", false) { InkSpan("Q", look, color = look.mute) })
                }
                Ink.RULE -> if (shown) want.add(Want(r.start, r.end, "M", false) { InkSpan("M", look, color = look.mute) }) else want.add(Want(r.start, r.end, "r", false) { RuleSpan("r", look) })
                Ink.ITEM -> item = r
                Ink.BOX, Ink.BOX_DONE -> {
                    val done = r.ink == Ink.BOX_DONE
                    hang(BoxSpan.width(look))
                    val k = if (done) "x1" else "x0"
                    want.add(Want(r.start, r.end, k, false) { BoxSpan(k, look, done) })
                }
                Ink.DONE -> want.add(Want(r.start, r.end, "d", false) { InkSpan("d", look, color = look.mute, strike = true) })
                Ink.DOT -> {
                    hang(DotSpan.width(look) + paint.measureText(" ").toInt())
                    want.add(Want(r.start, r.end, "o", false) { DotSpan("o", look) })
                }
                Ink.NUMBER -> {
                    hang(paint.measureText(t.subSequence(r.start, r.end).toString() + " ").toInt())
                    want.add(Want(r.start, r.end, "n", false) { InkSpan("n", look, color = look.accent) })
                }
            }
        }
        val have = HashMap<String, NoteSpan>()
        for (s in t.getSpans(a, b, NoteSpan::class.java)) {
            val old = if (s.look === look) have.put(t.getSpanStart(s).toString() + "," + t.getSpanEnd(s) + "," + s.key, s) else s
            if (old != null) t.removeSpan(old)
        }
        val add = ArrayList<Want>()
        for (w in want) if (have.remove(w.s.toString() + "," + w.e + "," + w.key) == null) add.add(w)
        for (s in have.values) {
            // The same thing one letter longer: move it instead of making a new one.
            val i = add.indexOfFirst { it.key == s.key }
            if (i >= 0) { val w = add.removeAt(i); t.setSpan(s, w.s, w.e, FLAGS) } else t.removeSpan(s)
        }
        for (w in add) if (w.para) t.setSpan(w.make(), w.s, w.e, FLAGS)
        for (w in add) if (!w.para) t.setSpan(w.make(), w.s, w.e, FLAGS)
    }

    fun lineStart(t: CharSequence, i: Int): Int { var k = i.coerceIn(0, t.length); while (k > 0 && t[k - 1] != '\n') k--; return k }
    fun lineEnd(t: CharSequence, i: Int): Int { var k = i.coerceIn(0, t.length); while (k < t.length && t[k] != '\n') k++; return k }
}
