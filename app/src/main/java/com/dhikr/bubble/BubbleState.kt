package com.dhikr.bubble

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.dhikr.bubble.data.Routine
import com.dhikr.bubble.data.Step

/** In-memory view of the running session, shared between the service and the screens. */
object BubbleState {
    var sessionId: Long = -1
        private set
    var dhikrId: Long = -1
        private set
    /** Taps in the current session (for the current step of a routine). */
    var count: Int = 0
        private set
    /** Count-down target of the current step, or 0 when counting up. */
    var target: Int = 0
        private set
    /** 0-based step in the routine, and the number of steps (1 for a single dhikr). */
    var step: Int = 0
        private set
    var steps: Int = 1
        private set
    /** The running bubble was popped up by a random reminder. */
    var reminder: Boolean = false
    val running: Boolean get() = sessionId >= 0
    val countdown: Boolean get() = target > 0
    val remaining: Int get() = (target - count).coerceAtLeast(0)

    private val listeners = LinkedHashSet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun set(sessionId: Long, dhikrId: Long, count: Int, target: Int = 0, step: Int = 0, steps: Int = 1) {
        this.sessionId = sessionId; this.dhikrId = dhikrId; this.count = count
        this.target = target; this.step = step; this.steps = steps
        dispatch()
    }

    fun setCount(count: Int) { this.count = count; dispatch() }

    fun clear() { reminder = false; set(-1, -1, 0) }

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    private fun dispatch() {
        main.post { listeners.toList().forEach { it() } }
    }
}

object Prefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun vibrate(ctx: Context) = p(ctx).getBoolean("vibrate", true)
    fun setVibrate(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("vibrate", v).apply()

    /** 0 = light, 1 = medium, 2 = strong. */
    fun vibrationStrength(ctx: Context) = p(ctx).getInt("vibe_strength", 1).coerceIn(0, 2)
    fun setVibrationStrength(ctx: Context, v: Int) = p(ctx).edit().putInt("vibe_strength", v).apply()

    /** When counting down, the bubble shows the number once this many (or fewer) are left. 0 = always. */
    fun reveal(ctx: Context) = p(ctx).getInt("reveal", 6)
    fun setReveal(ctx: Context, v: Int) = p(ctx).edit().putInt("reveal", v).apply()

    fun language(ctx: Context): String = p(ctx).getString("lang", "") ?: ""
    fun setLanguage(ctx: Context, v: String) = p(ctx).edit().putString("lang", v).apply()

    fun lastCrash(ctx: Context): String? = p(ctx).getString("last_crash", null)
    fun setLastCrash(ctx: Context, v: String?) = p(ctx).edit().putString("last_crash", v).commit()

    /** Bubble diameter in dp. */
    fun bubbleSize(ctx: Context) = p(ctx).getInt("size", 64)
    fun setBubbleSize(ctx: Context, v: Int) = p(ctx).edit().putInt("size", v).apply()

    fun bubbleX(ctx: Context) = p(ctx).getInt("x", -1)
    fun bubbleY(ctx: Context) = p(ctx).getInt("y", -1)
    fun setBubblePos(ctx: Context, x: Int, y: Int) = p(ctx).edit().putInt("x", x).putInt("y", y).apply()

    // ---- random reminders ----
    fun remindOn(ctx: Context) = p(ctx).getBoolean("remind_on", false)
    fun setRemindOn(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("remind_on", v).apply()
    /** How many times to say the dhikr: 1 or 3. */
    fun remindTimes(ctx: Context) = p(ctx).getInt("remind_times", 3)
    fun setRemindTimes(ctx: Context, v: Int) = p(ctx).edit().putInt("remind_times", v).apply()
    /** Average minutes between reminders. */
    fun remindEvery(ctx: Context) = p(ctx).getInt("remind_every", 60)
    fun setRemindEvery(ctx: Context, v: Int) = p(ctx).edit().putInt("remind_every", v).apply()
    /** Active hours, 0..23; reminders only come between [remindFrom] and [remindTo]. */
    fun remindFrom(ctx: Context) = p(ctx).getInt("remind_from", 8)
    fun remindTo(ctx: Context) = p(ctx).getInt("remind_to", 22)
    fun setRemindHours(ctx: Context, from: Int, to: Int) =
        p(ctx).edit().putInt("remind_from", from).putInt("remind_to", to).apply()
    /** Bubble ids to pick from; empty = all bubbles. */
    fun remindDhikrs(ctx: Context): Set<Long> =
        (p(ctx).getString("remind_ids", "") ?: "").split(',').mapNotNull { it.toLongOrNull() }.toSet()
    fun setRemindDhikrs(ctx: Context, ids: Set<Long>) =
        p(ctx).edit().putString("remind_ids", ids.joinToString(",")).apply()
    fun remindNext(ctx: Context) = p(ctx).getLong("remind_next", 0)
    fun setRemindNext(ctx: Context, v: Long) = p(ctx).edit().putLong("remind_next", v).apply()

    /** The running routine, so it survives the service being restarted by the system. */
    fun saveRun(ctx: Context, steps: List<Step>, index: Int, name: String, reminder: Boolean = false) = p(ctx).edit()
        .putString("run_steps", Routine.encode(steps)).putInt("run_index", index).putString("run_name", name)
        .putBoolean("run_reminder", reminder).apply()
    fun runReminder(ctx: Context) = p(ctx).getBoolean("run_reminder", false)

    /** Reminders that came while another session was running; they pop up when it ends. */
    fun pendingReminders(ctx: Context): List<Step> = Routine.decode(p(ctx).getString("pending_reminders", "") ?: "")
    fun addPendingReminder(ctx: Context, step: Step) = p(ctx).edit()
        .putString("pending_reminders", Routine.encode(pendingReminders(ctx) + step)).apply()
    fun clearPendingReminders(ctx: Context) = p(ctx).edit().remove("pending_reminders").apply()
    fun runSteps(ctx: Context): List<Step> = Routine.decode(p(ctx).getString("run_steps", "") ?: "")
    fun runIndex(ctx: Context) = p(ctx).getInt("run_index", 0)
    fun runName(ctx: Context) = p(ctx).getString("run_name", "") ?: ""
    fun clearRun(ctx: Context) = p(ctx).edit().remove("run_steps").remove("run_index").remove("run_name")
        .remove("run_reminder").apply()
}
