package com.dhikr.bubble

import android.content.Context
import android.os.Handler
import android.os.Looper

/** In-memory view of the running session, shared between the service and the screens. */
object BubbleState {
    var sessionId: Long = -1
        private set
    var dhikrId: Long = -1
        private set
    var count: Int = 0
        private set
    val running: Boolean get() = sessionId >= 0

    private val listeners = LinkedHashSet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun set(sessionId: Long, dhikrId: Long, count: Int) {
        this.sessionId = sessionId; this.dhikrId = dhikrId; this.count = count
        dispatch()
    }

    fun setCount(count: Int) { this.count = count; dispatch() }

    fun clear() { set(-1, -1, 0) }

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

    /** Bubble diameter in dp. */
    fun bubbleSize(ctx: Context) = p(ctx).getInt("size", 64)
    fun setBubbleSize(ctx: Context, v: Int) = p(ctx).edit().putInt("size", v).apply()

    fun bubbleX(ctx: Context) = p(ctx).getInt("x", -1)
    fun bubbleY(ctx: Context) = p(ctx).getInt("y", -1)
    fun setBubblePos(ctx: Context, x: Int, y: Int) = p(ctx).edit().putInt("x", x).putInt("y", y).apply()
}
