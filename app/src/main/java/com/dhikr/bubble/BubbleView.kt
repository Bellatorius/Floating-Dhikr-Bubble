package com.dhikr.bubble

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import androidx.core.graphics.ColorUtils

/** The round floating bubble. Shows the name normally, the count while [flashCount] is active. */
class BubbleView(context: Context) : View(context) {

    var color: Int = Color.parseColor("#2E7D6B")
        set(v) { field = v; invalidate() }
    var label: String = ""
        set(v) { field = v; invalidate() }
    var count: Int = 0
        set(v) { field = v; invalidate() }
    var target: Int = 0
        set(v) { field = v; invalidate() }

    private var showingCount = false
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
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val oval = RectF()

    private val hideCount = Runnable { showingCount = false; invalidate() }

    fun flashCount(ms: Long = 2000) {
        showingCount = true
        invalidate()
        removeCallbacks(hideCount)
        postDelayed(hideCount, ms)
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

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val pad = 4f * density
        val r = minOf(width, height) / 2f - pad

        canvas.drawCircle(cx, cy + 1.5f * density, r, shadow)
        fill.color = if (showingCount) ColorUtils.blendARGB(color, Color.BLACK, 0.25f) else color
        canvas.drawCircle(cx, cy, r, fill)
        canvas.drawCircle(cx, cy, r - rim.strokeWidth / 2, rim)

        if (target > 0) {
            val inset = 5f * density
            oval.set(cx - r + inset, cy - r + inset, cx + r - inset, cy + r - inset)
            canvas.drawArc(oval, 0f, 360f, false, track)
            val done = count % target
            val sweep = if (count > 0 && done == 0) 360f else 360f * done / target
            if (sweep > 0) canvas.drawArc(oval, -90f, sweep, false, progress)
        }

        val maxWidth = r * 1.45f
        if (showingCount) {
            drawFitted(canvas, count.toString(), cx, cy, r * 0.85f, maxWidth)
        } else {
            drawFitted(canvas, label.ifBlank { "•" }, cx, cy, r * 0.62f, maxWidth)
        }
    }

    private fun drawFitted(canvas: Canvas, s: String, cx: Float, cy: Float, startSize: Float, maxWidth: Float) {
        var size = startSize
        text.textSize = size
        val min = 8f * density
        while (text.measureText(s) > maxWidth && size > min) {
            size -= 1f
            text.textSize = size
        }
        var shown = s
        if (text.measureText(shown) > maxWidth) {
            while (shown.length > 1 && text.measureText("$shown…") > maxWidth) shown = shown.dropLast(1)
            shown = "$shown…"
        }
        val fm = text.fontMetrics
        canvas.drawText(shown, cx, cy - (fm.ascent + fm.descent) / 2, text)
    }
}
