package com.dhikr.bubble.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDate

data class Dhikr(
    val id: Long,
    val name: String,
    val color: Int,
    val target: Int,
    val createdAt: Long,
    /** What the floating bubble shows: [SHOW_NAME], [SHOW_COUNT], [SHOW_EMPTY] or [SHOW_SYMBOL]. */
    val show: String = SHOW_NAME,
    val symbol: String = DEFAULT_SYMBOL,
) {
    companion object {
        const val SHOW_NAME = "name"
        const val SHOW_COUNT = "count"
        const val SHOW_EMPTY = "empty"
        const val SHOW_SYMBOL = "symbol"
        const val DEFAULT_SYMBOL = "۞" // Rub el Hizb
    }
}

data class DhikrSummary(val dhikr: Dhikr, val total: Int, val today: Int)

/** One part of a routine: count [count] of [dhikrId]. */
data class Step(val dhikrId: Long, val count: Int)

/** A saved sequence of dhikr counted down one after another, e.g. 33 · 33 · 34. */
data class Routine(val id: Long, val name: String, val steps: List<Step>) {
    companion object {
        fun encode(steps: List<Step>) = steps.joinToString(";") { "${it.dhikrId}:${it.count}" }
        fun decode(s: String): List<Step> = s.split(';').mapNotNull { part ->
            val bits = part.split(':')
            val id = bits.getOrNull(0)?.toLongOrNull()
            val n = bits.getOrNull(1)?.toIntOrNull()
            if (id != null && n != null && n >= 0) Step(id, n) else null
        }
    }
}

data class Session(
    val id: Long,
    val dhikrId: Long,
    val startedAt: Long,
    val endedAt: Long?,
    val count: Int,
)

/** Plain SQLite storage: bubbles (dhikr), sessions, and one row per tap (click). */
class Db private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "dhikr.db", null, 6) {

    companion object {
        @Volatile private var instance: Db? = null
        fun get(ctx: Context): Db = instance ?: synchronized(this) {
            instance ?: Db(ctx.applicationContext).also { instance = it }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE dhikr (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, " +
                "color INTEGER NOT NULL, target INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL, " +
                "show TEXT NOT NULL DEFAULT 'name', symbol TEXT NOT NULL DEFAULT '${Dhikr.DEFAULT_SYMBOL}')"
        )
        db.execSQL(
            "CREATE TABLE session (id INTEGER PRIMARY KEY AUTOINCREMENT, dhikr_id INTEGER NOT NULL, " +
                "started_at INTEGER NOT NULL, ended_at INTEGER, count INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE click (id INTEGER PRIMARY KEY AUTOINCREMENT, session_id INTEGER NOT NULL, " +
                "dhikr_id INTEGER NOT NULL, ts INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX idx_click_dhikr_ts ON click(dhikr_id, ts)")
        db.execSQL("CREATE INDEX idx_click_session ON click(session_id)")
        db.execSQL("CREATE INDEX idx_session_dhikr ON session(dhikr_id)")
        createRoutineTable(db)
        seed(db)
    }

    /** Adds the built-in adhkar and routines that are not there yet (matched by name). */
    private fun seed(db: SQLiteDatabase) {
        val ids = HashMap<String, Long>()
        db.rawQuery("SELECT id, name FROM dhikr", null).use { c ->
            while (c.moveToNext()) ids[c.getString(1)] = c.getLong(0)
        }
        val now = System.currentTimeMillis()
        Adhkar.ALL.forEachIndexed { i, t ->
            if (t.text !in ids) {
                ids[t.text] = db.insert("dhikr", null, ContentValues().apply {
                    put("name", t.text)
                    put("color", com.dhikr.bubble.PALETTE[i % com.dhikr.bubble.PALETTE.size])
                    put("target", t.count)
                    put("created_at", now + i)
                    put("show", Adhkar.showFor(t.text))
                    put("symbol", Dhikr.DEFAULT_SYMBOL)
                })
            }
        }
        val routineNames = HashSet<String>()
        db.rawQuery("SELECT name FROM routine", null).use { c -> while (c.moveToNext()) routineNames += c.getString(0) }
        Adhkar.ROUTINES.forEachIndexed { i, (name, steps) ->
            if (name !in routineNames) {
                val encoded = Routine.encode(steps.mapNotNull { t -> ids[t.text]?.let { Step(it, t.count) } })
                db.insert("routine", null, ContentValues().apply {
                    put("name", name); put("steps", encoded); put("created_at", now + i)
                })
            }
        }
    }

    private fun createRoutineTable(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS routine (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, " +
                "steps TEXT NOT NULL, created_at INTEGER NOT NULL)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE dhikr ADD COLUMN show TEXT NOT NULL DEFAULT 'name'")
            db.execSQL("ALTER TABLE dhikr ADD COLUMN symbol TEXT NOT NULL DEFAULT '${Dhikr.DEFAULT_SYMBOL}'")
        }
        if (oldVersion < 4) {
            // The Allah word and its ligature (which phones draw as the word) were removed
            // from the symbol choices; move any bubble using them to the default.
            db.execSQL(
                "UPDATE dhikr SET symbol = ? WHERE symbol IN (?, ?)",
                arrayOf<Any>(Dhikr.DEFAULT_SYMBOL, "الله", "ﷲ")
            )
        }
        if (oldVersion < 5) createRoutineTable(db)
        if (oldVersion < 6) seed(db)
    }

    /** Removes a session that has no taps (an ignored reminder). */
    fun deleteSessionIfEmpty(id: Long) {
        writableDatabase.delete("session", "id = ? AND count = 0", arrayOf(id.toString()))
    }

    // ---------- routines ----------

    fun routines(): List<Routine> {
        val out = ArrayList<Routine>()
        readableDatabase.rawQuery("SELECT id, name, steps FROM routine ORDER BY created_at", null).use { c ->
            while (c.moveToNext()) out += Routine(c.getLong(0), c.getString(1), Routine.decode(c.getString(2)))
        }
        return out
    }

    fun routine(id: Long): Routine? =
        readableDatabase.rawQuery("SELECT id, name, steps FROM routine WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) Routine(c.getLong(0), c.getString(1), Routine.decode(c.getString(2))) else null
        }

    fun saveRoutine(r: Routine): Long {
        val v = ContentValues().apply { put("name", r.name); put("steps", Routine.encode(r.steps)) }
        return if (r.id > 0) {
            writableDatabase.update("routine", v, "id = ?", arrayOf(r.id.toString())); r.id
        } else {
            writableDatabase.insert("routine", null, v.apply { put("created_at", System.currentTimeMillis()) })
        }
    }

    fun deleteRoutine(id: Long) {
        writableDatabase.delete("routine", "id = ?", arrayOf(id.toString()))
    }

    /** Finds a bubble by exact name, or creates it. */
    fun findOrCreateDhikr(name: String, color: Int): Long {
        readableDatabase.rawQuery("SELECT id FROM dhikr WHERE name = ? LIMIT 1", arrayOf(name)).use { c ->
            if (c.moveToFirst()) return c.getLong(0)
        }
        return addDhikr(Dhikr(0, name, color, 0, 0))
    }

    private val dhikrCols = "d.id, d.name, d.color, d.target, d.created_at, d.show, d.symbol"

    private fun readDhikr(c: android.database.Cursor) = Dhikr(
        c.getLong(0), c.getString(1), c.getInt(2), c.getInt(3), c.getLong(4), c.getString(5), c.getString(6)
    )

    // ---------- dhikr ----------

    fun summaries(startOfToday: Long): List<DhikrSummary> {
        val out = ArrayList<DhikrSummary>()
        readableDatabase.rawQuery(
            "SELECT $dhikrCols, " +
                "(SELECT COUNT(*) FROM click c WHERE c.dhikr_id = d.id), " +
                "(SELECT COUNT(*) FROM click c WHERE c.dhikr_id = d.id AND c.ts >= ?) " +
                "FROM dhikr d ORDER BY d.created_at",
            arrayOf(startOfToday.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out += DhikrSummary(
                    readDhikr(c), c.getInt(7), c.getInt(8)
                )
            }
        }
        return out
    }

    fun dhikr(id: Long): Dhikr? =
        readableDatabase.rawQuery(
            "SELECT $dhikrCols FROM dhikr d WHERE d.id = ?", arrayOf(id.toString())
        ).use { c -> if (c.moveToFirst()) readDhikr(c) else null }

    private fun values(d: Dhikr) = ContentValues().apply {
        put("name", d.name); put("color", d.color); put("target", d.target)
        put("show", d.show); put("symbol", d.symbol)
    }

    fun addDhikr(d: Dhikr): Long =
        writableDatabase.insert("dhikr", null, values(d).apply { put("created_at", System.currentTimeMillis()) })

    fun updateDhikr(d: Dhikr) {
        writableDatabase.update("dhikr", values(d), "id = ?", arrayOf(d.id.toString()))
    }

    fun deleteDhikr(id: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val a = arrayOf(id.toString())
            db.delete("click", "dhikr_id = ?", a)
            db.delete("session", "dhikr_id = ?", a)
            db.delete("dhikr", "id = ?", a)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---------- sessions ----------

    private fun readSession(c: android.database.Cursor) = Session(
        c.getLong(0), c.getLong(1), c.getLong(2), if (c.isNull(3)) null else c.getLong(3), c.getInt(4)
    )

    fun activeSession(): Session? =
        readableDatabase.rawQuery(
            "SELECT id, dhikr_id, started_at, ended_at, count FROM session WHERE ended_at IS NULL ORDER BY id DESC LIMIT 1",
            null
        ).use { c -> if (c.moveToFirst()) readSession(c) else null }

    fun session(id: Long): Session? =
        readableDatabase.rawQuery(
            "SELECT id, dhikr_id, started_at, ended_at, count FROM session WHERE id = ?", arrayOf(id.toString())
        ).use { c -> if (c.moveToFirst()) readSession(c) else null }

    /** Ends any running session and starts a new one for [dhikrId]. */
    fun startSession(dhikrId: Long): Session {
        val now = System.currentTimeMillis()
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("UPDATE session SET ended_at = ? WHERE ended_at IS NULL", arrayOf<Any>(now))
            val id = db.insert("session", null, ContentValues().apply {
                put("dhikr_id", dhikrId); put("started_at", now); put("count", 0)
            })
            db.setTransactionSuccessful()
            return Session(id, dhikrId, now, null, 0)
        } finally {
            db.endTransaction()
        }
    }

    fun endSession(id: Long) {
        writableDatabase.execSQL(
            "UPDATE session SET ended_at = ? WHERE id = ? AND ended_at IS NULL",
            arrayOf<Any>(System.currentTimeMillis(), id)
        )
    }

    fun sessions(dhikrId: Long, limit: Int = 200): List<Session> {
        val out = ArrayList<Session>()
        readableDatabase.rawQuery(
            "SELECT id, dhikr_id, started_at, ended_at, count FROM session WHERE dhikr_id = ? ORDER BY started_at DESC LIMIT $limit",
            arrayOf(dhikrId.toString())
        ).use { c -> while (c.moveToNext()) out += readSession(c) }
        return out
    }

    fun sessionStats(dhikrId: Long): Pair<Int, Int> =
        readableDatabase.rawQuery(
            "SELECT COUNT(*), COALESCE(MAX(count), 0) FROM session WHERE dhikr_id = ? AND count > 0",
            arrayOf(dhikrId.toString())
        ).use { c -> if (c.moveToFirst()) c.getInt(0) to c.getInt(1) else 0 to 0 }

    fun deleteSession(id: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("click", "session_id = ?", arrayOf(id.toString()))
            db.delete("session", "id = ?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---------- clicks ----------

    fun addClick(sessionId: Long, dhikrId: Long, ts: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insert("click", null, ContentValues().apply {
                put("session_id", sessionId); put("dhikr_id", dhikrId); put("ts", ts)
            })
            db.execSQL("UPDATE session SET count = count + 1 WHERE id = ?", arrayOf<Any>(sessionId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Removes the most recent tap of a session (undo). Returns true if one was removed. */
    /**
     * Saves a finished session in one go (a poke bubble), without touching the session that
     * may be running in the main bubble. [taps] are the tap times.
     */
    fun addFinishedSession(dhikrId: Long, taps: List<Long>) {
        if (taps.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            val sid = db.insert("session", null, ContentValues().apply {
                put("dhikr_id", dhikrId); put("started_at", taps.first()); put("ended_at", taps.last())
                put("count", taps.size)
            })
            taps.forEach { ts ->
                db.insert("click", null, ContentValues().apply {
                    put("session_id", sid); put("dhikr_id", dhikrId); put("ts", ts)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun undoClick(sessionId: Long): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val n = db.delete(
                "click", "id = (SELECT MAX(id) FROM click WHERE session_id = ?)", arrayOf(sessionId.toString())
            )
            if (n > 0) db.execSQL("UPDATE session SET count = MAX(count - 1, 0) WHERE id = ?", arrayOf<Any>(sessionId))
            db.setTransactionSuccessful()
            return n > 0
        } finally {
            db.endTransaction()
        }
    }

    /** Taps per local calendar day for one bubble. */
    fun dailyCounts(dhikrId: Long): Map<LocalDate, Int> {
        val out = HashMap<LocalDate, Int>()
        readableDatabase.rawQuery(
            "SELECT strftime('%Y-%m-%d', ts / 1000, 'unixepoch', 'localtime') AS d, COUNT(*) FROM click " +
                "WHERE dhikr_id = ? GROUP BY d",
            arrayOf(dhikrId.toString())
        ).use { c -> while (c.moveToNext()) out[LocalDate.parse(c.getString(0))] = c.getInt(1) }
        return out
    }

    /** Taps per hour of day (0..23) for one bubble. */
    fun hourlyCounts(dhikrId: Long): IntArray {
        val out = IntArray(24)
        readableDatabase.rawQuery(
            "SELECT CAST(strftime('%H', ts / 1000, 'unixepoch', 'localtime') AS INTEGER) AS h, COUNT(*) FROM click " +
                "WHERE dhikr_id = ? GROUP BY h",
            arrayOf(dhikrId.toString())
        ).use { c -> while (c.moveToNext()) out[c.getInt(0).coerceIn(0, 23)] = c.getInt(1) }
        return out
    }
}
