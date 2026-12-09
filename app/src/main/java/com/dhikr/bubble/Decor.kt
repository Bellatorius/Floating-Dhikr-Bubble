package com.dhikr.bubble

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat

/** A faint repeating eight-pointed star pattern for the emerald header. */
class PatternView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * d
        color = ContextCompat.getColor(ctx, R.color.on_header)
        alpha = 30
    }
    private val star = Path()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        // One star: two overlapping squares (the classic khatam), sized to the tile.
        val r = 9f * d
        star.reset()
        for (k in 0 until 2) {
            val a0 = Math.PI / 4 * k
            for (i in 0..4) {
                val a = a0 + Math.PI / 2 * i
                val x = (r * Math.cos(a)).toFloat()
                val y = (r * Math.sin(a)).toFloat()
                if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
            }
            star.close()
        }
    }

    override fun onDraw(c: Canvas) {
        val tile = 30f * d
        var row = 0
        var y = tile / 2
        while (y < height + tile) {
            var x = if (row % 2 == 0) tile / 2 else tile
            while (x < width + tile) {
                c.save(); c.translate(x, y); c.drawPath(star, paint); c.restore()
                x += tile
            }
            y += tile * 0.87f; row++
        }
    }
}

/** A gold progress ring with a number in the middle (the running session's count). */
class RingView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val d = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 5f * d
        color = ContextCompat.getColor(ctx, R.color.gold_track)
    }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 5f * d; strokeCap = Paint.Cap.ROUND
        color = ContextCompat.getColor(ctx, R.color.gold)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        color = ContextCompat.getColor(ctx, R.color.emerald)
    }
    private val box = RectF()

    /** 0..1, or a negative value for no arc (counting up). */
    var progress = -1f
        set(v) { field = v; invalidate() }
    var label = ""
        set(v) { field = v; invalidate() }
    /** Colour of the inner disc (the bubble's own colour); 0 = none. */
    var discColor = 0
        set(v) { field = v; invalidate() }

    override fun onDraw(c: Canvas) {
        val pad = arc.strokeWidth / 2 + d
        box.set(pad, pad, width - pad, height - pad)
        c.drawOval(box, track)
        if (progress >= 0f) c.drawArc(box, -90f, 360f * progress.coerceIn(0f, 1f), false, arc)
        if (discColor != 0) {
            fill.color = discColor
            val r = box.width() / 2 - arc.strokeWidth - 2 * d
            c.drawCircle(width / 2f, height / 2f, r, fill)
            text.color = 0xFFFFFFFF.toInt()
        }
        text.textSize = (if (label.length > 3) 0.26f else 0.34f) * width
        val y = height / 2f - (text.descent() + text.ascent()) / 2
        c.drawText(label, width / 2f, y, text)
    }
}
