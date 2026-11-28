package com.dhikr.bubble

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
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.media.AudioAttributes
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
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
import com.dhikr.bubble.data.Db
import com.dhikr.bubble.data.Dhikr
import java.util.concurrent.Executors
import kotlin.math.hypot

/**
 * Foreground service that owns the floating bubble window.
 * Tap = +1, long press = show the session count, drag = move, drop on ✕ = end session.
 */
class BubbleService : Service() {

    companion object {
        private const val ACTION_START = "com.dhikr.bubble.START"
        private const val ACTION_STOP = "com.dhikr.bubble.STOP"
        private const val ACTION_UNDO = "com.dhikr.bubble.UNDO"
        private const val ACTION_REFRESH = "com.dhikr.bubble.REFRESH"
        private const val EXTRA_DHIKR = "dhikr"
        private const val CHANNEL = "bubble"
        private const val NOTIF_ID = 7

        fun start(ctx: Context, dhikrId: Long) {
            ctx.startForegroundService(
                Intent(ctx, BubbleService::class.java).setAction(ACTION_START).putExtra(EXTRA_DHIKR, dhikrId)
            )
        }

        fun stop(ctx: Context) {
            if (!BubbleState.running) return
            ctx.startService(Intent(ctx, BubbleService::class.java).setAction(ACTION_STOP))
        }

        /** Re-reads bubble look (name/colour/target/size) after an edit. */
        fun refresh(ctx: Context) {
            if (!BubbleState.running) return
            ctx.startService(Intent(ctx, BubbleService::class.java).setAction(ACTION_REFRESH))
        }
    }

    private lateinit var wm: WindowManager
    private lateinit var db: Db
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private var bubble: BubbleView? = null
    private var params: WindowManager.LayoutParams? = null
    private var closeTarget: TextView? = null
    private var closeParams: WindowManager.LayoutParams? = null

    private var dhikr: Dhikr? = null
    private var sessionId: Long = -1
    private var count = 0
    private var foreground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base.withAppLocale())
    }

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        db = Db.get(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { endSession(); return START_NOT_STICKY }
            ACTION_UNDO -> { undo(); return START_STICKY }
            ACTION_REFRESH -> { reloadDhikr(); return START_STICKY }
        }

        // Must promote to foreground quickly after startForegroundService().
        if (!goForeground()) { stopSelf(); return START_NOT_STICKY }

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.overlay_needed, Toast.LENGTH_LONG).show()
            shutdown(); return START_NOT_STICKY
        }

        val session = if (intent?.action == ACTION_START) {
            val id = intent!!.getLongExtra(EXTRA_DHIKR, -1)
            if (id < 0) { shutdown(); return START_NOT_STICKY }
            db.startSession(id)
        } else {
            // Restarted by the system: resume the session that was running.
            db.activeSession()
        }
        val d = session?.let { db.dhikr(it.dhikrId) }
        if (session == null || d == null) { shutdown(); return START_NOT_STICKY }

        dhikr = d
        sessionId = session.id
        count = session.count
        BubbleState.set(sessionId, d.id, count)
        showBubble()
        updateNotification()
        return START_STICKY
    }

    // ---------------- session actions ----------------

    private fun onTap() {
        val d = dhikr ?: return
        count++
        val sid = sessionId
        val ts = System.currentTimeMillis()
        io.execute { db.addClick(sid, d.id, ts) }
        BubbleState.setCount(count)

        val hitTarget = d.target > 0 && count % d.target == 0
        bubble?.apply { this.count = this@BubbleService.count; pulse(hitTarget) }
        if (hitTarget) {
            bubble?.flashCount(1500)
            vibrate(longArrayOf(0, 120, 80, 120))
        } else {
            vibrate(null)
        }
        scheduleNotificationUpdate()
    }

    /** Count stays visible for as long as the finger is held, then a moment longer. */
    private fun onLongPress() {
        bubble?.apply { this.count = this@BubbleService.count; startHold() }
        vibrate(longArrayOf(0, 50))
    }

    private fun undo() {
        if (sessionId < 0 || count <= 0) return
        count--
        val sid = sessionId
        io.execute { db.undoClick(sid) }
        BubbleState.setCount(count)
        bubble?.apply { this.count = this@BubbleService.count; flashCount(1500) }
        updateNotification()
    }

    private fun reloadDhikr() {
        val id = dhikr?.id ?: return
        val d = db.dhikr(id) ?: run { endSession(); return }
        dhikr = d
        val old = bubble
        if (old != null) {
            removeView(old); bubble = null
            showBubble()
        }
        updateNotification()
    }

    private fun endSession() {
        val sid = if (sessionId >= 0) sessionId else db.activeSession()?.id ?: -1
        val finalCount = count
        val name = dhikr?.name
        if (sid >= 0) db.endSession(sid)
        if (name != null) {
            Toast.makeText(this, getString(R.string.session_ended, name, finalCount), Toast.LENGTH_SHORT).show()
        }
        shutdown()
    }

    private fun shutdown() {
        hideCloseTarget()
        bubble?.let { removeView(it) }
        bubble = null
        sessionId = -1
        dhikr = null
        BubbleState.clear()
        if (foreground) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        foreground = false
        stopSelf()
    }

    override fun onDestroy() {
        hideCloseTarget()
        bubble?.let { removeView(it) }
        bubble = null
        main.removeCallbacksAndMessages(null)
        io.shutdown()
        super.onDestroy()
    }

    // ---------------- overlay windows ----------------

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

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        val d = dhikr ?: return
        bubble?.let {
            it.label = d.name; it.color = d.color; it.target = d.target; it.count = count
            it.show = d.show; it.symbol = d.symbol
            return
        }
        val size = dp(Prefs.bubbleSize(this))
        val (sw, sh) = screenSize()
        val p = overlayParams(size, size)
        val sx = Prefs.bubbleX(this)
        val sy = Prefs.bubbleY(this)
        p.x = if (sx >= 0) sx.coerceIn(0, sw - size) else sw - size
        p.y = if (sy >= 0) sy.coerceIn(0, sh - size) else sh / 3

        val v = BubbleView(this).apply {
            label = d.name; color = d.color; target = d.target; this.count = this@BubbleService.count
            show = d.show; symbol = d.symbol
            contentDescription = d.name
        }
        attachTouch(v, p)
        try {
            wm.addView(v, p)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.overlay_needed, Toast.LENGTH_LONG).show()
            shutdown(); return
        }
        bubble = v
        params = p
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTouch(v: BubbleView, p: WindowManager.LayoutParams) {
        val slop = ViewConfiguration.get(this).scaledTouchSlop * 1.5f
        // While holding (after the long press fired) a finger naturally drifts; need a
        // deliberate move before it turns into a drag.
        val holdSlop = dp(28).toFloat()
        val longPressMs = 450L
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        var dragging = false; var longPressed = false
        val longPress = Runnable { longPressed = true; onLongPress() }

        v.isLongClickable = false
        v.isHapticFeedbackEnabled = false
        v.setOnTouchListener { _, e ->
            try {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = p.x; startY = p.y
                    dragging = false; longPressed = false
                    main.postDelayed(longPress, longPressMs)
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
                    if (dragging) {
                        v.setDragging(false)
                        val overClose = isOverClose(p)
                        hideCloseTarget()
                        if (overClose) endSession() else snapToEdge(v, p)
                    } else if (longPressed) {
                        v.endHold()
                    } else {
                        onTap()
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

    private fun removeView(v: View) {
        try { wm.removeView(v) } catch (_: Exception) {}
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
        Prefs.setBubblePos(this, endX, p.y)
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
            alpha = 0f
        }
        val p = overlayParams(size, size, touchable = false).apply {
            x = (sw - size) / 2
            y = sh - size - dp(96)
        }
        try { wm.addView(tv, p) } catch (_: Exception) { return }
        tv.animate().alpha(1f).setDuration(150).start()
        closeTarget = tv
        closeParams = p
    }

    private fun highlightClose(on: Boolean) {
        val tv = closeTarget ?: return
        val s = if (on) 1.25f else 1f
        if (tv.scaleX != s) tv.animate().scaleX(s).scaleY(s).setDuration(100).start()
    }

    private fun isOverClose(p: WindowManager.LayoutParams): Boolean {
        val cp = closeParams ?: return false
        if (closeTarget == null) return false
        val bx = p.x + p.width / 2f; val by = p.y + p.height / 2f
        val cx = cp.x + cp.width / 2f; val cy = cp.y + cp.height / 2f
        return hypot(bx - cx, by - cy) < dp(72)
    }

    private fun hideCloseTarget() {
        closeTarget?.let { removeView(it) }
        closeTarget = null
        closeParams = null
    }

    // ---------------- feedback ----------------

    private val vibrator: Vibrator by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(VIBRATOR_SERVICE) as Vibrator
        }
    }

    /**
     * Vibrates for a tap (pattern == null) or with a pattern.
     * Uses the ALARM usage: Android silently drops "touch" vibrations from apps that are not on
     * screen, and when the phone's touch-vibration setting is off. Alarm vibrations always play.
     */
    private fun vibrate(pattern: LongArray?) {
        if (!Prefs.vibrate(this)) return
        val vib = vibrator
        if (!vib.hasVibrator()) return
        val strength = Prefs.vibrationStrength(this)
        val ms = longArrayOf(25, 45, 80)[strength]
        val amp = if (vib.hasAmplitudeControl()) intArrayOf(140, 210, 255)[strength] else VibrationEffect.DEFAULT_AMPLITUDE
        val effect = if (pattern == null) VibrationEffect.createOneShot(ms, amp)
        else VibrationEffect.createWaveform(pattern, -1)
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                vib.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
            } else {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                @Suppress("DEPRECATION")
                vib.vibrate(effect, attrs)
            }
        } catch (_: Exception) {
            try { vib.vibrate(effect) } catch (_: Exception) {}
        }
    }

    // ---------------- notification ----------------

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                }
            )
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, BubbleService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val undo = PendingIntent.getService(
            this, 2, Intent(this, BubbleService::class.java).setAction(ACTION_UNDO),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val d = dhikr
        val title = d?.name ?: getString(R.string.app_name)
        val text = if (d == null) getString(R.string.starting)
        else if (d.target > 0) getString(R.string.notif_count_target, count, d.target)
        else getString(R.string.notif_count, count)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_bubble)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.undo), undo)
            .addAction(0, getString(R.string.end_session), stop)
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

    private val notifUpdate = Runnable { updateNotification() }

    private fun scheduleNotificationUpdate() {
        main.removeCallbacks(notifUpdate)
        main.postDelayed(notifUpdate, 400)
    }

    private fun updateNotification() {
        if (!foreground) return
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
        } catch (_: SecurityException) {}
    }
}
