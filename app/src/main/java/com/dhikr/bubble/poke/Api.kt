package com.dhikr.bubble.poke

import android.content.Context
import com.dhikr.bubble.BuildConfig
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class Person(val id: Long, val name: String, val phone: String, val blocked: Boolean = false)

/** A poke someone sent: say [text] [count] times. */
data class Poke(val id: Long, val text: String, val count: Int, val from: Person, val at: Long) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("text", text).put("count", count).put("at", at)
        .put("from", JSONObject().put("id", from.id).put("name", from.name).put("phone", from.phone))

    companion object {
        fun fromJson(o: JSONObject) = Poke(
            o.getLong("id"), o.getString("text"), o.optInt("count", 1).coerceAtLeast(1),
            o.getJSONObject("from").let { Person(it.getLong("id"), it.getString("name"), it.optString("phone")) },
            o.optLong("at", System.currentTimeMillis()),
        )
    }
}

/** An error from the server, with its code (e.g. "wrong_login", "not_on_app"). */
class ApiError(val code: String, val status: Int) : Exception(code)

/** The signed-in account, kept on the phone. */
object Account {
    private fun p(ctx: Context) = ctx.getSharedPreferences("account", Context.MODE_PRIVATE)

    fun token(ctx: Context): String? = p(ctx).getString("token", null)
    fun signedIn(ctx: Context) = token(ctx) != null
    fun me(ctx: Context): Person? {
        val pr = p(ctx)
        if (pr.getString("token", null) == null) return null
        return Person(pr.getLong("id", 0), pr.getString("name", "") ?: "", pr.getString("phone", "") ?: "")
    }

    fun save(ctx: Context, token: String, me: Person) = p(ctx).edit()
        .putString("token", token).putLong("id", me.id).putString("name", me.name).putString("phone", me.phone)
        .apply()

    fun clear(ctx: Context) = p(ctx).edit().clear().apply()
}

/**
 * Small blocking HTTP client for the poke server. Call it off the main thread.
 * The server address is set at build time (`pokeServer` in gradle.properties).
 */
object Api {
    val configured: Boolean get() = BuildConfig.POKE_SERVER.isNotBlank()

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
                // The account was signed out (or deleted) on the server.
                if (code == 401 && ctx != null && err == "signed_out") Account.clear(ctx)
                throw ApiError(err, code)
            }
            return json
        } finally {
            conn.disconnect()
        }
    }

    private fun person(o: JSONObject) =
        Person(o.getLong("id"), o.getString("name"), o.optString("phone"), o.optBoolean("blocked"))

    private fun signedIn(ctx: Context, r: JSONObject): Person {
        val me = person(r.getJSONObject("user"))
        Account.save(ctx, r.getString("token"), me)
        return me
    }

    fun signup(ctx: Context, phone: String, password: String, name: String): Person = signedIn(ctx,
        call(null, "POST", "/signup", JSONObject().put("phone", phone).put("password", password).put("name", name)))

    fun login(ctx: Context, phone: String, password: String): Person = signedIn(ctx,
        call(null, "POST", "/login", JSONObject().put("phone", phone).put("password", password)))

    fun logout(ctx: Context) {
        try { call(ctx, "POST", "/logout") } catch (_: Exception) {}
        Account.clear(ctx)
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

    fun addContact(ctx: Context, phone: String): Person =
        person(call(ctx, "POST", "/contacts", JSONObject().put("phone", phone)).getJSONObject("contact"))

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
