package com.dhikr.bubble.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale

data class Bar(val label: String, val value: Int)

/** All statistics for one bubble, computed from its per-day tap counts. */
class Stats(
    private val daily: Map<LocalDate, Int>,
    val sessionCount: Int,
    val bestSession: Int,
    private val today: LocalDate = LocalDate.now(),
    private val locale: Locale = Locale.getDefault(),
) {
    private val firstDow: DayOfWeek = WeekFields.of(locale).firstDayOfWeek
    private val weekStart: LocalDate = today.with(TemporalAdjusters.previousOrSame(firstDow))

    private fun sumBetween(fromInclusive: LocalDate, toInclusive: LocalDate): Int =
        daily.entries.sumOf { (d, n) -> if (!d.isBefore(fromInclusive) && !d.isAfter(toInclusive)) n else 0 }

    val total: Int = daily.values.sum()
    val todayCount: Int get() = daily[today] ?: 0
    val yesterdayCount: Int get() = daily[today.minusDays(1)] ?: 0
    val thisWeek: Int get() = sumBetween(weekStart, today)
    val lastWeek: Int get() = sumBetween(weekStart.minusWeeks(1), weekStart.minusDays(1))
    val thisMonth: Int get() = sumBetween(today.withDayOfMonth(1), today)
    val thisYear: Int get() = sumBetween(today.withDayOfYear(1), today)
    val activeDays: Int get() = daily.count { it.value > 0 }
    val avgPerSession: Int get() = if (sessionCount == 0) 0 else Math.round(total.toDouble() / sessionCount).toInt()
    val avgPerActiveDay: Int get() = if (activeDays == 0) 0 else Math.round(total.toDouble() / activeDays).toInt()
    val bestDay: Pair<LocalDate, Int>? get() = daily.maxByOrNull { it.value }?.toPair()

    /** Consecutive days with at least one tap, ending today (or yesterday if nothing yet today). */
    val currentStreak: Int
        get() {
            var d = if ((daily[today] ?: 0) > 0) today else today.minusDays(1)
            var n = 0
            while ((daily[d] ?: 0) > 0) { n++; d = d.minusDays(1) }
            return n
        }

    val longestStreak: Int
        get() {
            val days = daily.filter { it.value > 0 }.keys.sorted()
            var best = 0; var run = 0; var prev: LocalDate? = null
            for (d in days) {
                run = if (prev != null && prev.plusDays(1) == d) run + 1 else 1
                best = maxOf(best, run); prev = d
            }
            return best
        }

    fun lastDays(n: Int): List<Bar> = (n - 1 downTo 0).map { back ->
        val d = today.minusDays(back.toLong())
        val label = if (n <= 7) d.dayOfWeek.getDisplayName(TextStyle.SHORT, locale) else d.dayOfMonth.toString()
        Bar(label, daily[d] ?: 0)
    }

    fun lastWeeks(n: Int): List<Bar> {
        val fmt = DateTimeFormatter.ofPattern("d/M", locale)
        return (n - 1 downTo 0).map { back ->
            val start = weekStart.minusWeeks(back.toLong())
            Bar(start.format(fmt), sumBetween(start, start.plusDays(6)))
        }
    }

    fun lastMonths(n: Int): List<Bar> {
        val now = YearMonth.from(today)
        return (n - 1 downTo 0).map { back ->
            val ym = now.minusMonths(back.toLong())
            Bar(ym.month.getDisplayName(TextStyle.SHORT, locale), sumBetween(ym.atDay(1), ym.atEndOfMonth()))
        }
    }
}
