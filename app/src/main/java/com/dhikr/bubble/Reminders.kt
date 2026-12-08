package com.dhikr.bubble

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import com.dhikr.bubble.data.Db
import com.dhikr.bubble.data.Step
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random

/**
 * Random reminders: at random times inside the active hours the bubble pops up with a dhikr
 * to say 1 or 3 times (counting down). If it is ignored it goes away by itself.
 */
object Reminders {
    const val ACTION_REMIND = "com.dhikr.bubble.REMIND"

    private fun pending(ctx: Context, flags: Int): PendingIntent? = PendingIntent.getBroadcast(
        ctx, 42, Intent(ctx, ReminderReceiver::class.java).setAction(ACTION_REMIND),
        flags or PendingIntent.FLAG_IMMUTABLE
    )

    /** Schedules the next reminder (or cancels it when reminders are off). */
    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        pending(ctx, PendingIntent.FLAG_NO_CREATE)?.let { am.cancel(it); it.cancel() }
        if (!Prefs.remindOn(ctx)) return
        val at = nextTime(ctx, ZonedDateTime.now())
        Prefs.setRemindNext(ctx, at)
        val pi = pending(ctx, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        // An exact alarm is what lets the bubble service start from the background.
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    /** Schedules only if nothing is scheduled yet (e.g. on app open). */
    fun ensureScheduled(ctx: Context) {
        if (!Prefs.remindOn(ctx)) return
        val missing = pending(ctx, PendingIntent.FLAG_NO_CREATE) == null
        if (missing || Prefs.remindNext(ctx) < System.currentTimeMillis()) schedule(ctx)
    }

    private fun inWindow(hour: Int, from: Int, to: Int): Boolean = when {
        from == to -> true
        from < to -> hour in from until to
        else -> hour >= from || hour < to // overnight, e.g. 20 → 6
    }

    fun nextTime(ctx: Context, now: ZonedDateTime): Long {
        val avg = Prefs.remindEvery(ctx).coerceAtLeast(5)
        val minutes = Random.nextLong((avg * 0.5).toLong(), (avg * 1.5).toLong() + 1)
        var t = now.plusMinutes(minutes)
        val from = Prefs.remindFrom(ctx)
        val to = Prefs.remindTo(ctx)
        if (!inWindow(t.hour, from, to)) {
            var start = t.withHour(from).withMinute(0).withSecond(0).withNano(0)
            if (!start.isAfter(t)) start = start.plusDays(1)
            t = start.plusMinutes(Random.nextLong(0, 31))
        }
        return t.toInstant().toEpochMilli()
    }

    /**
     * Shows a reminder bubble now. If a reminder bubble is still waiting (the phone wasn't used),
     * this one is stacked on it, so after 2 hours away with a 30-minute reminder there are 4 to
     * say. If another session is running, it waits until that ends. Returns false if it can't.
     */
    fun fire(ctx: Context): Boolean {
        val db = Db.get(ctx)
        if (!Settings.canDrawOverlays(ctx)) return false
        val chosen = Prefs.remindDhikrs(ctx)
        val all = db.summaries(0).map { it.dhikr }
        val pool = all.filter { chosen.isEmpty() || it.id in chosen }.ifEmpty { all }
        val d = pool.randomOrNull() ?: return false
        val step = Step(d.id, Prefs.remindTimes(ctx).coerceAtLeast(1))
        return try {
            when {
                BubbleState.running && BubbleState.reminder -> BubbleService.stack(ctx, step)
                BubbleState.running || db.activeSession() != null -> Prefs.addPendingReminder(ctx, step)
                else -> BubbleService.startReminder(ctx, listOf(step))
            }
            true
        } catch (e: Exception) {
            // Android refused to start the bubble from the background: keep it for later.
            Prefs.addPendingReminder(ctx, step)
            false
        }
    }

    fun describeNext(ctx: Context): Instant? =
        Prefs.remindNext(ctx).takeIf { Prefs.remindOn(ctx) && it > 0 }?.let { Instant.ofEpochMilli(it) }

    val zone: ZoneId get() = ZoneId.systemDefault()
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Reminders.ACTION_REMIND -> {
                Reminders.fire(context)
                Reminders.schedule(context)
            }
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                Reminders.schedule(context)
                // The update stopped a running bubble; try to put it back.
                if (Db.get(context).activeSession() != null && Settings.canDrawOverlays(context)) {
                    try { BubbleService.resume(context) } catch (_: Exception) {}
                }
            }
            Intent.ACTION_BOOT_COMPLETED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> Reminders.schedule(context)
        }
    }
}
