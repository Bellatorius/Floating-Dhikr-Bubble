package com.dhikr.bubble

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.dhikr.bubble.data.Bar
import com.google.android.material.color.MaterialColors

/** Minimal bar chart: one bar per [Bar], value on top, label underneath. */
class BarChartView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val d = resources.displayMetrics.density
    private var bars: List<Bar> = emptyList()
    var barColor: Int = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)
        set(v) { field = v; invalidate() }

    /** Show only every n-th label when there are many bars. */
    var labelEvery: Int = 1

    private val onSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface)
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; textSize = 10.5f * d
        color = ColorUtils.setAlphaComponent(onSurface, 150)
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; textSize = 10.5f * d; color = onSurface
        isFakeBoldText = true
    }
    private val rect = RectF()

    fun setBars(list: List<Bar>, every: Int = 1) {
        bars = list; labelEvery = every.coerceAtLeast(1)
        contentDescription = list.joinToString { "${it.label}: ${it.value}" }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (bars.isEmpty()) return
        val labelH = 18f * d
        val valueH = 16f * d
        val top = valueH
        val bottom = height - labelH
        val chartH = (bottom - top).coerceAtLeast(1f)
        val slot = width.toFloat() / bars.size
        val barW = (slot * 0.62f).coerceAtMost(28f * d)
        val max = bars.maxOf { it.value }.coerceAtLeast(1)
        val radius = 4f * d
        barPaint.color = barColor
        emptyPaint.color = ColorUtils.setAlphaComponent(barColor, 40)
        val showAllValues = slot >= 22f * d

        bars.forEachIndexed { i, b ->
            val cx = slot * i + slot / 2
            val h = if (b.value == 0) 2f * d else (chartH * b.value / max).coerceAtLeast(3f * d)
            rect.set(cx - barW / 2, bottom - h, cx + barW / 2, bottom)
            canvas.drawRoundRect(rect, radius, radius, if (b.value == 0) emptyPaint else barPaint)
            if (b.value > 0 && (showAllValues || b.value == max)) {
                canvas.drawText(compact(b.value), cx, bottom - h - 4f * d, valuePaint)
            }
            if (i % labelEvery == 0 || i == bars.lastIndex) {
                canvas.drawText(b.label, cx, height - 4f * d, labelPaint)
            }
        }
    }

    private fun compact(v: Int): String = when {
        v >= 1_000_000 -> String.format("%.1fM", v / 1_000_000.0)
        v >= 10_000 -> "${v / 1000}k"
        v >= 1_000 -> String.format("%.1fk", v / 1000.0)
        else -> v.toString()
    }
}
