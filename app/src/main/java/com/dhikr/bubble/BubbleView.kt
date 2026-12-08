package com.dhikr.bubble

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import androidx.core.graphics.ColorUtils
import com.dhikr.bubble.data.Dhikr

/**
 * The round floating bubble.
 * Normally shows the name, the live count, nothing, or a symbol (see [show]).
 * While held (long press) it shows the session count.
 */
class BubbleView(context: Context) : View(context) {

    var color: Int = Color.parseColor("#2E7D6B")
        set(v) { field = v; invalidate() }
    var label: String = ""
        set(v) { field = v; cache = null; invalidate() }
    var count: Int = 0
        set(v) { field = v; invalidate() }
    var target: Int = 0
        set(v) { field = v; invalidate() }
    var show: String = Dhikr.SHOW_NAME
        set(v) { field = v; cache = null; invalidate() }
    var symbol: String = Dhikr.DEFAULT_SYMBOL
        set(v) { field = v; cache = null; invalidate() }
    /** Counting down from this number (0 = counting up). */
    var countdown: Int = 0
        set(v) { field = v; invalidate() }
    /** While counting down, show the number once this many (or fewer) are left. 0 = always. */
    var reveal: Int = 6
        set(v) { field = v; invalidate() }

    /**
     * A small mark in the top corner (a poke bubble shows a hand pointing at you). The circle
     * shrinks a little to make room for it.
     */
    var badge: String? = null
        set(v) { field = v; cache = null; invalidate() }
    /** Shown instead of the number while the bubble is held (a poke shows who sent it). */
    var holdText: String? = null
        set(v) { field = v; invalidate() }

    private val badgeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val badgeRim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 0, 0, 0) }

    private val leftToGo: Int get() = (countdown - count).coerceAtLeast(0)
    /** The number to show: what is left when counting down, otherwise the count. */
    private val number: Int get() = if (countdown > 0) leftToGo else count
    private val revealed: Boolean get() = countdown > 0 && (reveal <= 0 || leftToGo <= reveal)

    /** Text shown for a moment over everything else (the next dhikr in a routine). */
    private var announcement: String? = null
    private var done = false

    private var holding = false
    private var flashing = false
    private val showingCount get() = holding || flashing
    private val density = resources.displayMetrics.density

    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 0, 0, 0) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.argb(90, 255, 255, 255); strokeWidth = 1.5f * density
    }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3.5f * density; color = Color.argb(70, 255, 255, 255)
    }
    private val progress = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3.5f * density; color = Color.WHITE; strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD
    }
    private val oval = RectF()
    private val nf = java.text.NumberFormat.getIntegerInstance(resources.configuration.locales[0]).apply {
        isGroupingUsed = false
    }

    /** Layout of the label for the current size; rebuilt only when text or size changes. */
    private var cache: Pair<String, StaticLayout>? = null

    private val endFlash = Runnable { flashing = false; invalidate() }
    private val endAnnounce = Runnable { announcement = null; invalidate() }

    /** Briefly show [text] (e.g. the next dhikr's name) whatever the bubble normally shows. */
    fun announce(text: String, ms: Long = 2000) {
        announcement = text
        holding = false; flashing = false
        invalidate()
        removeCallbacks(endAnnounce)
        postDelayed(endAnnounce, ms)
    }

    /** The routine is finished: show a tick. */
    fun showDone() {
        done = true
        announcement = null; holding = false; flashing = false
        invalidate()
    }

    /** Show the count briefly (e.g. when a target is reached). */
    fun flashCount(ms: Long = 2000) {
        flashing = true
        invalidate()
        removeCallbacks(endFlash)
        postDelayed(endFlash, ms)
    }

    /** Show the count while the finger is down. */
    fun startHold() {
        holding = true
        invalidate()
    }

    /** Finger lifted: keep the count up for a moment so it can be read. */
    fun endHold() {
        if (!holding) return
        holding = false
        flashCount(1500)
    }

    fun pulse(strong: Boolean = false) {
        val s = if (strong) 0.78f else 0.9f
        animate().cancel()
        animate().scaleX(s).scaleY(s).setDuration(55).withEndAction {
            animate().scaleX(1f).scaleY(1f).setDuration(if (strong) 220 else 90).start()
        }.start()
    }

    fun setDragging(dragging: Boolean) {
        alpha = if (dragging) 0.85f else 1f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        cache = null
    }

    override fun onDraw(canvas: Canvas) {
        val pad = 4f * density
        val full = minOf(width, height) / 2f - pad
        val b = badge
        // With a badge, the circle moves to the bottom-left and the badge sits top-right.
        val r = if (b != null) full * 0.84f else full
        val cx = if (b != null) pad + r else width / 2f
        val cy = if (b != null) height - pad - r else height / 2f

        canvas.drawCircle(cx, cy + 1.5f * density, r, shadow)
        val dim = done || announcement != null || (showingCount && show != Dhikr.SHOW_COUNT && !revealed)
        fill.color = if (dim) ColorUtils.blendARGB(color, Color.BLACK, 0.25f) else color
        canvas.drawCircle(cx, cy, r, fill)
        canvas.drawCircle(cx, cy, r - rim.strokeWidth / 2, rim)

        var inner = r
        val ringOf = if (countdown > 0) countdown else target
        if (ringOf > 0) {
            val inset = 5f * density
            oval.set(cx - r + inset, cy - r + inset, cx + r - inset, cy + r - inset)
            canvas.drawArc(oval, 0f, 360f, false, track)
            val sweep = if (countdown > 0) {
                // ring empties as the count-down goes
                360f * leftToGo / countdown
            } else {
                val doneInRound = count % target
                if (count > 0 && doneInRound == 0) 360f else 360f * doneInRound / target
            }
            if (sweep > 0) canvas.drawArc(oval, -90f, sweep, false, progress)
            inner = r - inset - track.strokeWidth
        }

        val ann = announcement
        val hold = holdText
        when {
            done -> Unit
            hold != null && showingCount -> { drawWrapped(canvas, hold, cx, cy, inner); drawBadge(canvas, full, pad); return }
        }
        when {
            done -> drawSingleLine(canvas, "\u2713", cx, cy, inner * 1.1f, inner * 1.5f)
            ann != null -> drawWrapped(canvas, ann, cx, cy, inner)
            showingCount || revealed || show == Dhikr.SHOW_COUNT ->
                drawSingleLine(canvas, nf.format(number), cx, cy, inner * 0.95f, inner * 1.6f)
            show == Dhikr.SHOW_EMPTY -> Unit
            show == Dhikr.SHOW_SYMBOL -> drawSingleLine(canvas, symbol.ifBlank { Dhikr.DEFAULT_SYMBOL }, cx, cy, inner * 1.05f, inner * 1.5f)
            else -> drawWrapped(canvas, label.ifBlank { "•" }, cx, cy, inner)
        }
        drawBadge(canvas, full, pad)
    }

    private fun drawBadge(canvas: Canvas, full: Float, pad: Float) {
        val b = badge ?: return
        val br = full * 0.36f
        val bx = width - pad - br
        val by = pad + br
        canvas.drawCircle(bx, by + density, br, badgeRim)
        canvas.drawCircle(bx, by, br, badgeFill)
        // Dark text on the white badge (a number); emoji keep their own colours.
        val old = textPaint.color
        textPaint.color = ColorUtils.blendARGB(color, Color.BLACK, 0.35f)
        drawSingleLine(canvas, b, bx, by, br * 1.25f, br * 1.6f)
        textPaint.color = old
    }

    private fun drawSingleLine(canvas: Canvas, s: String, cx: Float, cy: Float, startSize: Float, maxWidth: Float) {
        var size = startSize
        textPaint.textSize = size
        textPaint.textAlign = Paint.Align.CENTER
        val min = 7f * density
        while (textPaint.measureText(s) > maxWidth && size > min) {
            size -= 1f
            textPaint.textSize = size
        }
        val fm = textPaint.fontMetrics
        canvas.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2, textPaint)
    }

    /**
     * Fits [s] inside the circle using as many lines as needed, picking the largest text size
     * at which every line fits within the circle's width at that height. Only truncates if the
     * text cannot fit even at the minimum size.
     */
    private fun drawWrapped(canvas: Canvas, s: String, cx: Float, cy: Float, r: Float) {
        val key = "$s|${width}x$height|$r"
        val layout = cache?.takeIf { it.first == key }?.second ?: fitLayout(s, r).also { cache = key to it }
        canvas.save()
        canvas.translate(cx - layout.width / 2f, cy - layout.height / 2f)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun build(s: String, width: Int, size: Float, maxLines: Int = Int.MAX_VALUE): StaticLayout {
        // A StaticLayout keeps the paint it was built with, so give it its own copy: the shared
        // paint is resized for the number, which made a saved name draw huge and overflow.
        val paint = TextPaint(textPaint).apply { textSize = size; textAlign = Paint.Align.LEFT }
        return StaticLayout.Builder.obtain(s, 0, s.length, paint, width.coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, 1f)
            .setIncludePad(false)
            .setMaxLines(maxLines)
            .setEllipsize(if (maxLines == Int.MAX_VALUE) null else TextUtils.TruncateAt.END)
            .build()
    }

    /** True if every line of [l] lies inside a circle of radius [r] centred on the layout. */
    private fun fitsCircle(l: StaticLayout, r: Float): Boolean {
        val h = l.height.toFloat()
        if (h > r * 1.9f) return false
        val top = -h / 2
        for (i in 0 until l.lineCount) {
            val lineTop = top + l.getLineTop(i)
            val lineBottom = top + l.getLineBottom(i)
            // the line's widest allowed half-width is at its edge farthest from the centre
            val yFar = maxOf(kotlin.math.abs(lineTop), kotlin.math.abs(lineBottom))
            if (yFar >= r) return false
            val halfAllowed = kotlin.math.sqrt(r * r - yFar * yFar)
            if (l.getLineWidth(i) / 2f > halfAllowed * 0.98f) return false
        }
        return true
    }

    private fun wordsFit(s: String, width: Float): Boolean =
        s.split(' ', '\n').all { it.isEmpty() || textPaint.measureText(it) <= width }

    private fun fitLayout(s: String, r: Float): StaticLayout {
        val maxW = (r * 1.9f).toInt()
        val minSize = 7f * density
        var size = r * 0.62f
        while (size >= minSize) {
            textPaint.textSize = size
            // Try narrower wrap widths too: a narrower block often fits a circle better.
            if (wordsFit(s, maxW.toFloat())) {
                var w = maxW
                while (w >= (r * 0.9f).toInt()) {
                    textPaint.textSize = size
                    if (!wordsFit(s, w.toFloat())) break // never split a word across lines
                    val l = build(s, w, size)
                    if (fitsCircle(l, r)) return l
                    w -= (4 * density).toInt().coerceAtLeast(1)
                }
            }
            size -= 0.5f * density
        }
        // Too long even at the smallest size: fill the circle and truncate the remainder.
        val lineH = minSize * 0.92f
        val lines = ((r * 1.5f) / lineH).toInt().coerceAtLeast(1)
        return build(s, (r * 1.4f).toInt(), minSize, lines)
    }
}
