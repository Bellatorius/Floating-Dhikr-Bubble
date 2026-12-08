package com.dhikr.bubble.poke

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import com.dhikr.bubble.R
import com.dhikr.bubble.withAppLocale
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/** Receiving pokes: from a push, or from the inbox when the app opens. */
object Pokes {
    private val io = Executors.newSingleThreadExecutor()
    private const val CHANNEL = "pokes"
    private const val TAG = "Pokes"

    private fun p(ctx: Context) = ctx.getSharedPreferences("pokes", Context.MODE_PRIVATE)

    /** Pokes received lately, newest first (for the Poke screen). */
    fun history(ctx: Context): List<Poke> {
        val a = JSONArray(p(ctx).getString("history", "[]"))
        return (0 until a.length()).mapNotNull { runCatching { Poke.fromJson(a.getJSONObject(it)) }.getOrNull() }
    }

    @Synchronized
    private fun remember(ctx: Context, poke: Poke): Boolean {
        val seen = (p(ctx).getString("seen", "") ?: "").split(',').filter { it.isNotEmpty() }
        if (poke.id.toString() in seen) return false
        val hist = listOf(poke) + history(ctx).filter { it.id != poke.id }
        p(ctx).edit()
            .putString("seen", (seen + poke.id.toString()).takeLast(300).joinToString(","))
            .putString("history", JSONArray(hist.take(30).map { it.toJson() }).toString())
            .apply()
        return true
    }

    /** Shows a poke (once, however many times it arrives) and tells the server it was shown. */
    fun receive(ctx: Context, poke: Poke) {
        val app = ctx.applicationContext
        if (!remember(app, poke)) return
        if (!PokeService.show(app, poke)) notifyPoke(app, poke)
        io.execute { runCatching { Api.ack(app, poke.id) } }
    }

    /** Fetches pokes whose push did not arrive. */
    fun sync(ctx: Context) {
        val app = ctx.applicationContext
        if (!Api.configured || !Account.registered(app)) return
        io.execute {
            try {
                Api.inbox(app).forEach { receive(app, it) }
            } catch (e: Exception) {
                Log.w(TAG, "inbox: $e")
            }
        }
    }

    private fun channel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, ctx.getString(R.string.poke_channel), NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
    }

    private fun notify(ctx: Context, id: Int, title: String, text: String) {
        val c = ctx.withAppLocale()
        channel(c)
        val open = PendingIntent.getActivity(
            c, 0, Intent(c, PokeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_bubble)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try { c.getSystemService(NotificationManager::class.java).notify(id, n) } catch (_: SecurityException) {}
    }

    /** Used when the bubble can't be shown (no "display over other apps" permission). */
    fun notifyPoke(ctx: Context, poke: Poke) {
        val c = ctx.withAppLocale()
        notify(c, 1000 + (poke.id % 100000).toInt(),
            c.getString(R.string.poked_by, isolate(poke.from.name)),
            c.getString(R.string.poke_say, poke.count, isolate(poke.text)))
    }

    /** Someone finished the dhikr this phone sent them. */
    fun notifyDone(ctx: Context, from: String, text: String, count: Int) {
        val c = ctx.withAppLocale()
        notify(c, 2000 + (System.currentTimeMillis() % 100000).toInt(),
            c.getString(R.string.poke_done_title, isolate(from)),
            c.getString(R.string.poke_done_text, isolate(text), count))
    }

    fun isolate(s: String) = "⁨$s⁩"
}

/**
 * Firebase Cloud Messaging, set up from the poke server's /config instead of a
 * google-services.json, so the app builds without Firebase files.
 */
object Push {
    private const val TAG = "Push"
    private val io = Executors.newSingleThreadExecutor()
    private fun p(ctx: Context) = ctx.getSharedPreferences("pokes", Context.MODE_PRIVATE)

    /** Starts Firebase from the settings saved last time. Called when the app starts. */
    fun initFromCache(ctx: Context): Boolean {
        if (FirebaseApp.getApps(ctx).isNotEmpty()) return true
        val raw = p(ctx).getString("fcm_config", null) ?: return false
        return try {
            val o = JSONObject(raw)
            FirebaseApp.initializeApp(ctx, FirebaseOptions.Builder()
                .setApiKey(o.getString("apiKey"))
                .setApplicationId(o.getString("appId"))
                .setGcmSenderId(o.getString("senderId"))
                .setProjectId(o.getString("projectId"))
                .build())
            true
        } catch (e: Exception) {
            Log.w(TAG, "init: $e"); false
        }
    }

    /** Gets the push settings from the server, starts Firebase and sends this phone's token. */
    fun register(ctx: Context) {
        val app = ctx.applicationContext
        if (!Api.configured || !Account.registered(app)) return
        io.execute {
            try {
                if (FirebaseApp.getApps(app).isEmpty()) {
                    val cfg = Api.firebaseConfig() ?: return@execute
                    p(app).edit().putString("fcm_config", cfg.toString()).apply()
                    if (!initFromCache(app)) return@execute
                }
                FirebaseMessaging.getInstance().token.addOnSuccessListener { t -> upload(app, t) }
            } catch (e: Exception) {
                Log.w(TAG, "register: $e")
            }
        }
    }

    fun upload(ctx: Context, token: String) {
        if (!Account.registered(ctx)) return
        io.execute { runCatching { Api.setFcmToken(ctx, token) }.onFailure { Log.w(TAG, "upload: $it") } }
    }

    /** Signing out: stop pushes to this phone. */
    fun unregister(ctx: Context) {
        if (FirebaseApp.getApps(ctx).isEmpty()) return
        runCatching { FirebaseMessaging.getInstance().deleteToken() }
    }
}

class DhikrMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) = Push.upload(applicationContext, token)

    override fun onMessageReceived(msg: RemoteMessage) {
        val d = msg.data
        val from = Person(d["from_id"]?.toLongOrNull() ?: 0, d["from_name"] ?: "?", d["from_code"] ?: "")
        val text = d["text"] ?: return
        val count = d["count"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        when (d["type"]) {
            "poke" -> {
                val id = d["id"]?.toLongOrNull() ?: return
                Pokes.receive(this, Poke(id, text, count, from, d["at"]?.toLongOrNull() ?: System.currentTimeMillis()))
            }
            "done" -> Pokes.notifyDone(this, from.name, text, count)
        }
    }
}
