package com.dhikr.bubble.poke

import android.content.Context
import com.dhikr.bubble.BuildConfig
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Someone on the app. [code] is their friend code, e.g. K7P2QX. */
data class Person(val id: Long, val name: String, val code: String, val blocked: Boolean = false) {
    /** "K7P-2QX": easier to read out and type. */
    val prettyCode: String get() = pretty(code)

    companion object {
        fun pretty(code: String) = if (code.length == 6) code.substring(0, 3) + "-" + code.substring(3) else code
    }
}

/** A poke someone sent: say [text] [count] times. */
data class Poke(val id: Long, val text: String, val count: Int, val from: Person, val at: Long) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("text", text).put("count", count).put("at", at)
        .put("from", JSONObject().put("id", from.id).put("name", from.name).put("code", from.code))

    companion object {
        fun fromJson(o: JSONObject) = Poke(
            o.getLong("id"), o.getString("text"), o.optInt("count", 1).coerceAtLeast(1),
            o.getJSONObject("from").let { Person(it.getLong("id"), it.getString("name"), it.optString("code")) },
            o.optLong("at", System.currentTimeMillis()),
        )
    }
}

/** An error from the server, with its code (e.g. "no_such_code"). */
class ApiError(val code: String, val status: Int) : Exception(code)

/**
 * This phone's identity on the poke server: a name, a friend code and a token. There is no
 * sign-in; it is created the first time the Poke screen is opened.
 */
object Account {
    private fun p(ctx: Context) = ctx.getSharedPreferences("account", Context.MODE_PRIVATE)

    fun token(ctx: Context): String? = p(ctx).getString("token", null)
    fun registered(ctx: Context) = token(ctx) != null
    fun me(ctx: Context): Person? {
        val pr = p(ctx)
        if (pr.getString("token", null) == null) return null
        return Person(pr.getLong("id", 0), pr.getString("name", "") ?: "", pr.getString("code", "") ?: "")
    }

    fun save(ctx: Context, token: String?, me: Person) = p(ctx).edit().apply {
        if (token != null) putString("token", token)
        putLong("id", me.id).putString("name", me.name).putString("code", me.code)
        remove("phone") // from the phone + password version
    }.apply()

    fun clear(ctx: Context) = p(ctx).edit().clear().apply()
}

/**
 * Small blocking HTTP client for the poke server. Call it off the main thread.
 * The server address is set at build time (`pokeServer` in gradle.properties).
 */
object Api {
    val configured: Boolean get() = BuildConfig.POKE_SERVER.isNotBlank()

    /** What a friend's QR code holds: a link that also works in a phone's camera app. */
    fun friendLink(code: String) = BuildConfig.POKE_SERVER.trimEnd('/') + "/f/" + code

    /** A code from typed text or a scanned link: "k7p 2qx" or ".../f/K7P2QX" → "K7P2QX". */
    fun parseCode(raw: String): String {
        val t = raw.trim().substringAfterLast("/f/").uppercase()
        return t.filter { it.isLetterOrDigit() }
    }

    @Throws(IOException::class, ApiError::class)
    fun call(ctx: Context?, method: String, path: String, body: JSONObject? = null): JSONObject {
        if (!configured) throw ApiError("not_configured", 0)
        val conn = URL(BuildConfig.POKE_SERVER.trimEnd('/') + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("accept", "application/json")
            ctx?.let { Account.token(it) }?.let { conn.setRequestProperty("authorization", "Bearer $it") }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("content-type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "{}"
            val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
            if (code !in 200..299) {
                val err = json.optString("error", "http_$code")
                // This phone's identity is gone from the server (deleted): start again.
                if (code == 401 && ctx != null && err == "signed_out") Account.clear(ctx)
                throw ApiError(err, code)
            }
            return json
        } finally {
            conn.disconnect()
        }
    }

    private fun person(o: JSONObject) =
        Person(o.getLong("id"), o.getString("name"), o.optString("code"), o.optBoolean("blocked"))

    /** First use: get a friend code for [name]. */
    fun register(ctx: Context, name: String): Person {
        val r = call(null, "POST", "/register", JSONObject().put("name", name))
        val me = person(r.getJSONObject("user"))
        Account.save(ctx, r.getString("token"), me)
        return me
    }

    /** Refreshes name and code from the server (accounts from the sign-in version had no code). */
    fun me(ctx: Context): Person {
        val me = person(call(ctx, "GET", "/me").getJSONObject("user"))
        Account.save(ctx, null, me)
        return me
    }

    fun rename(ctx: Context, name: String): Person {
        val me = person(call(ctx, "POST", "/me", JSONObject().put("name", name)).getJSONObject("user"))
        Account.save(ctx, null, me)
        return me
    }

    fun deleteAccount(ctx: Context) {
        call(ctx, "DELETE", "/me")
        Account.clear(ctx)
    }

    fun setFcmToken(ctx: Context, token: String?) {
        call(ctx, "POST", "/me", JSONObject().put("fcm", token ?: JSONObject.NULL))
    }

    fun contacts(ctx: Context): List<Person> {
        val a = call(ctx, "GET", "/contacts").getJSONArray("contacts")
        return (0 until a.length()).map { person(a.getJSONObject(it)) }
    }

    fun addContact(ctx: Context, code: String): Person =
        person(call(ctx, "POST", "/contacts", JSONObject().put("code", parseCode(code))).getJSONObject("contact"))

    fun removeContact(ctx: Context, id: Long) { call(ctx, "DELETE", "/contacts/$id") }

    fun setBlocked(ctx: Context, id: Long, blocked: Boolean) {
        call(ctx, "POST", "/contacts/$id/block", JSONObject().put("blocked", blocked))
    }

    fun poke(ctx: Context, to: Long, text: String, count: Int) {
        call(ctx, "POST", "/pokes", JSONObject().put("to", to).put("text", text).put("count", count))
    }

    fun inbox(ctx: Context): List<Poke> {
        val a = call(ctx, "GET", "/pokes/inbox").getJSONArray("pokes")
        return (0 until a.length()).map { Poke.fromJson(a.getJSONObject(it)) }
    }

    fun ack(ctx: Context, id: Long) { call(ctx, "POST", "/pokes/$id/ack") }
    fun done(ctx: Context, id: Long) { call(ctx, "POST", "/pokes/$id/done") }

    /** Public Firebase settings for push, or null when the server has none. */
    fun firebaseConfig(): JSONObject? = call(null, "GET", "/config").takeIf { it.optBoolean("push") }
}
