package com.dhikr.bubble.poke

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.dhikr.bubble.BubbleState
import com.dhikr.bubble.BubbleView
import com.dhikr.bubble.CrashLog
import com.dhikr.bubble.Haptics
import com.dhikr.bubble.PALETTE
import com.dhikr.bubble.Prefs
import com.dhikr.bubble.R
import com.dhikr.bubble.data.Db
import com.dhikr.bubble.data.Dhikr
import com.dhikr.bubble.withAppLocale
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import kotlin.math.hypot

/**
 * Shows pokes as their own floating bubble, next to the main bubble if one is running.
 * A poke bubble has a hand pointing at you in its corner. Tap = count down, hold = who sent
 * it, drag to ✕ = dismiss. Several pokes wait in a queue and come one after another.
 */
class PokeService : Service() {

    companion object {
        private const val ACTION_ADD = "com.dhikr.bubble.POKE_ADD"
        private const val ACTION_DISMISS = "com.dhikr.bubble.POKE_DISMISS"
        private const val EXTRA_POKE = "poke"
        private const val CHANNEL = "poke_bubble"
        private const val NOTIF_ID = 8
        private const val POKE_COLOR = 0xFFD0457A.toInt()

        /** Shows [poke] as a bubble. Returns false if it can't (then a notification is shown instead). */
        fun show(ctx: Context, poke: Poke): Boolean {
            if (!Settings.canDrawOverlays(ctx)) return false
            return try {
                ctx.startForegroundService(
                    Intent(ctx, PokeService::class.java).setAction(ACTION_ADD)
                        .putExtra(EXTRA_POKE, poke.toJson().toString())
                )
                true
            } catch (e: Exception) {
                false // Android refused to start it from the background
            }
        }

        /** A hand pointing at the viewer (🫵), or 👉 on phones whose font doesn't have it. */
        val hand: String by lazy { if (Paint().hasGlyph("🫵")) "🫵" else "👉" }
    }

    private lateinit var wm: WindowManager
    private lateinit var db: Db
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var foreground = false

    private val queue = mutableListOf<Poke>()
    private var current: Poke? = null
    private val taps = mutableListOf<Long>()
    private var finishing = false

    private var bubble: BubbleView? = null
    private var params: WindowManager.LayoutParams? = null
    private var closeTarget: TextView? = null
    private var closeParams: WindowManager.LayoutParams? = null
    private var toast: Toast? = null

    private val remaining: Int get() = ((current?.count ?: 0) - taps.size).coerceAtLeast(0)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base.withAppLocale())
    }

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        db = Db.get(this)
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.poke_bubble_channel), NotificationManager.IMPORTANCE_LOW)
                    .apply { setShowBadge(false) }
            )
        }
        queue += loadQueue()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!goForeground()) { stopSelf(); return START_NOT_STICKY }
        if (intent?.action == ACTION_DISMISS) { dismissCurrent(); return START_STICKY }
        if (!Settings.canDrawOverlays(this)) {
            (queue + listOfNotNull(intent?.getStringExtra(EXTRA_POKE)?.let { parse(it) }))
                .forEach { Pokes.notifyPoke(this, it) }
            queue.clear(); saveQueue(); shutdown()
            return START_NOT_STICKY
        }
        intent?.getStringExtra(EXTRA_POKE)?.let { parse(it) }?.let { p ->
            if (queue.none { it.id == p.id }) { queue += p; saveQueue() }
        }
        if (current == null) next() else updateNotification()
        return START_STICKY
    }

    private fun parse(s: String) = runCatching { Poke.fromJson(JSONObject(s)) }.getOrNull()

    private fun loadQueue(): List<Poke> {
        val raw = getSharedPreferences("pokes", MODE_PRIVATE).getString("queue", "[]") ?: "[]"
        val a = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        return (0 until a.length()).mapNotNull { runCatching { Poke.fromJson(a.getJSONObject(it)) }.getOrNull() }
    }

    private fun saveQueue() {
        getSharedPreferences("pokes", MODE_PRIVATE).edit()
            .putString("queue", JSONArray(queue.map { it.toJson() }).toString()).apply()
    }

    /** Shows the next waiting poke, or stops when there are none. */
    private fun next() {
        main.removeCallbacksAndMessages(null)
        removeBubble()
        val p = queue.firstOrNull()
        current = p
        taps.clear()
        finishing = false
        if (p == null) { shutdown(); return }
        showBubble(p)
        updateNotification()
        bubble?.announce(p.text, 3500)
        bubble?.pulse(true)
        Haptics.vibrate(this, longArrayOf(0, 70, 70, 70, 70, 160))
        say(getString(R.string.poke_arrived, isolate(p.from.name), p.count, isolate(p.text)))
    }

    private fun isolate(s: String) = Pokes.isolate(s)

    private fun say(text: String) {
        toast?.cancel()
        toast = Toast.makeText(this, text, Toast.LENGTH_LONG).also { it.show() }
    }

    private fun onTap() {
        val p = current ?: return
        if (finishing) return
        taps += System.currentTimeMillis()
        bubble?.count = taps.size
        if (taps.size >= p.count) { finish(p); return }
        bubble?.pulse(false)
        Haptics.vibrate(this, null)
        updateNotification()
    }

    private fun onLongPress() {
        val p = current ?: return
        if (finishing) return
        bubble?.startHold()
        Haptics.vibrate(this, longArrayOf(0, 50))
        say(getString(R.string.poke_hold, isolate(p.from.name), isolate(p.text), remaining))
    }

    /** Said them all: record it, tell the sender, and move on. */
    private fun finish(p: Poke) {
        finishing = true
        bubble?.showDone()
        bubble?.pulse(true)
        Haptics.vibrate(this, longArrayOf(0, 300, 120, 300))
        val done = taps.toList()
        val app = applicationContext
        io.execute {
            runCatching {
                // Counts in the statistics like any other dhikr.
                val id = db.findOrCreateDhikr(p.text, POKE_COLOR)
                db.addFinishedSession(id, done)
            }
            runCatching { Api.done(app, p.id) }
        }
        queue.removeAll { it.id == p.id }
        saveQueue()
        main.postDelayed({ next() }, 1500)
    }

    private fun dismissCurrent() {
        val p = current ?: run { next(); return }
        queue.removeAll { it.id == p.id }
        saveQueue()
        next()
    }

    private fun shutdown() {
        main.removeCallbacksAndMessages(null)
        hideCloseTarget()
        removeBubble()
        current = null
        if (foreground) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        foreground = false
        stopSelf()
    }

    override fun onDestroy() {
        hideCloseTarget()
        removeBubble()
        main.removeCallbacksAndMessages(null)
        io.shutdown()
        super.onDestroy()
    }

    // ---------------- window ----------------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun screenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            @Suppress("DEPRECATION")
            val m = android.util.DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }
            m.widthPixels to m.heightPixels
        }
    }

    private fun overlayParams(w: Int, h: Int, touchable: Boolean = true) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private fun showBubble(p: Poke) {
        val main = Prefs.bubbleSize(this)
        val size = dp((main * 1.2f).toInt())
        val (sw, sh) = screenSize()
        val lp = overlayParams(size, size)
        if (BubbleState.running) {
            // Next to the main bubble: same side, just below it (or above, near the bottom).
            val mx = Prefs.bubbleX(this).let { if (it < 0) sw else it }
            val my = Prefs.bubbleY(this).let { if (it < 0) sh / 3 else it }
            lp.x = if (mx + dp(main) / 2 < sw / 2) 0 else sw - size
            val below = my + dp(main) + dp(12)
            lp.y = if (below + size < sh - dp(48)) below else (my - size - dp(12)).coerceAtLeast(0)
        } else {
            lp.x = sw - size
            lp.y = sh / 5
        }
        val v = BubbleView(this).apply {
            label = p.text
            color = POKE_COLOR
            show = Dhikr.SHOW_NAME
            countdown = p.count
            reveal = Prefs.reveal(this@PokeService)
            badge = hand
            holdText = p.from.name
            contentDescription = getString(R.string.poked_by, p.from.name)
        }
        attachTouch(v, lp)
        try {
            wm.addView(v, lp)
        } catch (e: Exception) {
            Pokes.notifyPoke(this, p)
            queue.removeAll { it.id == p.id }; saveQueue()
            return
        }
        bubble = v
        params = lp
    }

    private fun removeBubble() {
        bubble?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        bubble = null
        params = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTouch(v: BubbleView, p: WindowManager.LayoutParams) {
        val slop = ViewConfiguration.get(this).scaledTouchSlop * 1.5f
        val holdSlop = dp(28).toFloat()
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        var dragging = false; var longPressed = false
        val longPress = Runnable { longPressed = true; onLongPress() }

        v.setOnTouchListener { _, e ->
            try {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = e.rawX; downY = e.rawY; startX = p.x; startY = p.y
                        dragging = false; longPressed = false
                        main.postDelayed(longPress, 450)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - downX; val dy = e.rawY - downY
                        if (!dragging && hypot(dx, dy) > (if (longPressed) holdSlop else slop)) {
                            if (longPressed) v.endHold()
                            dragging = true
                            main.removeCallbacks(longPress)
                            v.setDragging(true)
                            showCloseTarget()
                        }
                        if (dragging) {
                            p.x = (startX + dx).toInt(); p.y = (startY + dy).toInt()
                            safeUpdate(v, p)
                            highlightClose(isOverClose(p))
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        main.removeCallbacks(longPress)
                        when {
                            dragging -> {
                                v.setDragging(false)
                                val over = isOverClose(p)
                                hideCloseTarget()
                                if (over) dismissCurrent() else snapToEdge(v, p)
                            }
                            longPressed -> v.endHold()
                            else -> onTap()
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        main.removeCallbacks(longPress)
                        if (longPressed) v.endHold()
                        if (dragging) { v.setDragging(false); hideCloseTarget(); snapToEdge(v, p) }
                    }
                }
            } catch (t: Throwable) {
                CrashLog.record(this, t)
            }
            true
        }
    }

    private fun safeUpdate(v: View, p: WindowManager.LayoutParams) {
        try { if (v.isAttachedToWindow) wm.updateViewLayout(v, p) } catch (_: Exception) {}
    }

    private fun snapToEdge(v: View, p: WindowManager.LayoutParams) {
        val (sw, sh) = screenSize()
        val size = p.width
        p.y = p.y.coerceIn(0, sh - size)
        val endX = if (p.x + size / 2 < sw / 2) 0 else sw - size
        ValueAnimator.ofInt(p.x, endX).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener { p.x = it.animatedValue as Int; safeUpdate(v, p) }
            start()
        }
    }

    private fun showCloseTarget() {
        if (closeTarget != null) return
        val size = dp(64)
        val (sw, sh) = screenSize()
        val tv = TextView(this).apply {
            text = "✕"
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(170, 30, 30, 30))
                setStroke(dp(2), Color.argb(200, 255, 255, 255))
            }
        }
        val lp = overlayParams(size, size, touchable = false).apply {
            x = (sw - size) / 2
            y = sh - size - dp(96)
        }
        try { wm.addView(tv, lp) } catch (_: Exception) { return }
        closeTarget = tv
        closeParams = lp
    }

    private fun highlightClose(on: Boolean) {
        val tv = closeTarget ?: return
        val s = if (on) 1.25f else 1f
        if (tv.scaleX != s) tv.animate().scaleX(s).scaleY(s).setDuration(100).start()
    }

    private fun isOverClose(p: WindowManager.LayoutParams): Boolean {
        val cp = closeParams ?: return false
        val bx = p.x + p.width / 2f; val by = p.y + p.height / 2f
        val cx = cp.x + cp.width / 2f; val cy = cp.y + cp.height / 2f
        return hypot(bx - cx, by - cy) < dp(72)
    }

    private fun hideCloseTarget() {
        closeTarget?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        closeTarget = null
        closeParams = null
    }

    // ---------------- notification ----------------

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 10, Intent(this, PokeActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val dismiss = PendingIntent.getService(
            this, 11, Intent(this, PokeService::class.java).setAction(ACTION_DISMISS),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val p = current
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_bubble)
            .setContentTitle(p?.let { getString(R.string.poked_by, it.from.name) } ?: getString(R.string.app_name))
            .setContentText(p?.let { getString(R.string.poke_left, it.text, remaining) } ?: "")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.dismiss), dismiss)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun goForeground(): Boolean {
        if (foreground) return true
        return try {
            val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), type)
            foreground = true
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun updateNotification() {
        if (!foreground) return
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
        } catch (_: SecurityException) {}
    }
}
