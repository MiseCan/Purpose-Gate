package com.purposegate

import android.content.ContentValues
import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

/** Local row storage. JSON remains the portable backup format and each row preserves all fields. */
internal object HistoryRows {
    enum class Kind(val legacyKey: String) {
        ACTIVITY("daily_activity_records"), SCREEN("continuous_screen_use"), LEDGER("entries");

        val revisionKey get() = "${legacyKey}_revision"
    }

    private class Database(context: Context, name: String) : SQLiteOpenHelper(context, name, null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE records (kind TEXT NOT NULL, id TEXT NOT NULL, at INTEGER NOT NULL, " +
                "ends INTEGER NOT NULL, payload TEXT NOT NULL, UNIQUE(kind, id))")
            db.execSQL("CREATE INDEX records_by_time ON records (kind, at)")
            db.execSQL("CREATE TABLE migrated (kind TEXT PRIMARY KEY)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            error("No history database upgrade from $oldVersion to $newVersion")
        }
    }

    private var owner: Context? = null
    private lateinit var timelineDb: Database
    private lateinit var ledgerDb: Database
    private val migrated = mutableSetOf<Kind>()

    private fun preferences(context: Context, kind: Kind) =
        if (kind == Kind.LEDGER) PurposeGateStore.ledgerPrefs(context)
        else PurposeGateStore.backupPreferences(context)

    private fun database(context: Context, kind: Kind): SQLiteDatabase {
        val application = context.applicationContext
        if (owner !== application) {
            if (owner != null) {
                timelineDb.close()
                ledgerDb.close()
            }
            owner = application
            timelineDb = Database(application, "timeline_history.db")
            ledgerDb = Database(application, "ledger_history.db")
            migrated.clear()
        }
        val db = (if (kind == Kind.LEDGER) ledgerDb else timelineDb).writableDatabase
        if (kind !in migrated) {
            val prefs = preferences(context, kind)
            db.transaction {
                val done = db.rawQuery("SELECT 1 FROM migrated WHERE kind = ?", arrayOf(kind.name))
                    .use { it.moveToFirst() }
                if (!done) {
                    val previous = JSONArray(prefs.getString(kind.legacyKey, "[]"))
                    for (index in 0 until previous.length()) {
                        val row = previous.getJSONObject(index)
                        upsert(db, kind, row, onlyExisting = false)
                    }
                    val imported = DatabaseUtils.longForQuery(db,
                        "SELECT COUNT(*) FROM records WHERE kind = ?", arrayOf(kind.name))
                    check(imported == previous.length().toLong()) { "Incomplete migration of ${kind.name} history" }
                    db.execSQL("INSERT INTO migrated (kind) VALUES (?)", arrayOf(kind.name))
                }
            }
            // Unlink the old snapshot only after the verified database transaction succeeds.
            if (prefs.contains(kind.legacyKey)) prefs.edit().remove(kind.legacyKey).apply()
            migrated += kind
        }
        return db
    }

    fun rows(context: Context, kind: Kind): JSONArray = synchronized(PurposeGateStore) {
        val result = JSONArray()
        val order = if (kind == Kind.SCREEN) "at DESC" else "rowid"
        database(context, kind).query("records", arrayOf("payload"), "kind = ?", arrayOf(kind.name), null, null, order)
            .use { cursor -> while (cursor.moveToNext()) result.put(JSONObject(cursor.getString(0))) }
        result
    }

    fun row(context: Context, kind: Kind, id: String): JSONObject? = synchronized(PurposeGateStore) {
        database(context, kind).query("records", arrayOf("payload"), "kind = ? AND id = ?",
            arrayOf(kind.name, id), null, null, null)
            .use { if (it.moveToFirst()) JSONObject(it.getString(0)) else null }
    }

    fun put(
        context: Context, kind: Kind, row: JSONObject, onlyNew: Boolean = false, onlyExisting: Boolean = false
    ): Boolean = synchronized(PurposeGateStore) {
        val db = database(context, kind)
        val changed = db.transaction {
            if (onlyNew) insertNew(db, kind, row) else upsert(db, kind, row, onlyExisting)
        }
        if (changed) notify(context, kind)
        changed
    }

    fun putTimeline(
        context: Context, activities: List<Pair<JSONObject, Boolean>>, screens: List<Pair<JSONObject, Boolean>>
    ): Pair<List<Boolean>, List<Boolean>> = synchronized(PurposeGateStore) {
        if (activities.isNotEmpty()) database(context, Kind.ACTIVITY)
        if (screens.isNotEmpty()) database(context, Kind.SCREEN)
        if (activities.isEmpty() && screens.isEmpty()) return@synchronized emptyList<Boolean>() to emptyList()
        val db = timelineDb.writableDatabase
        val results = db.transaction {
            val activityResults = activities.map { (row, existing) -> upsert(db, Kind.ACTIVITY, row, existing) }
            val screenResults = screens.map { (row, existing) -> upsert(db, Kind.SCREEN, row, existing) }
            if (screenResults.any { it } && screens.any { !it.second }) {
                db.execSQL("DELETE FROM records WHERE kind = ? AND rowid IN " +
                    "(SELECT rowid FROM records WHERE kind = ? ORDER BY at DESC LIMIT -1 OFFSET 4000)",
                    arrayOf(Kind.SCREEN.name, Kind.SCREEN.name))
            }
            activityResults to screenResults
        }
        if (results.first.any { it }) notify(context, Kind.ACTIVITY)
        if (results.second.any { it }) notify(context, Kind.SCREEN)
        results
    }

    fun merge(context: Context, kind: Kind, rows: JSONArray) = synchronized(PurposeGateStore) {
        val db = database(context, kind)
        val changed = db.transaction {
            var changed = false
            for (index in 0 until rows.length()) {
                if (insertNew(db, kind, rows.getJSONObject(index))) changed = true
            }
            changed
        }
        if (changed) notify(context, kind)
    }

    fun updateLedger(context: Context, removed: Set<String>, changed: List<JSONObject>) = synchronized(PurposeGateStore) {
        if (removed.isEmpty() && changed.isEmpty()) return@synchronized
        val kind = Kind.LEDGER
        val db = database(context, kind)
        db.transaction {
            removed.forEach { db.delete("records", "kind = ? AND id = ?", arrayOf(kind.name, it)) }
            changed.forEach { upsert(db, kind, it, false) }
        }
        notify(context, kind)
    }

    fun clearActivity(context: Context, from: Long, until: Long) = synchronized(PurposeGateStore) {
        val kinds = listOf(Kind.ACTIVITY, Kind.SCREEN)
        kinds.forEach { database(context, it) }
        val db = timelineDb.writableDatabase
        db.transaction {
            kinds.forEach {
                db.delete("records", "kind = ? AND at < ? AND ends >= ?", arrayOf(it.name, until.toString(), from.toString()))
            }
        }
        kinds.forEach { notify(context, it) }
    }

    private fun notify(context: Context, kind: Kind) {
        val prefs = preferences(context, kind)
        prefs.edit().putLong(kind.revisionKey, prefs.getLong(kind.revisionKey, 0L) + 1L).apply()
    }

    private fun values(kind: Kind, row: JSONObject): ContentValues = ContentValues().apply {
        val at = row.getLong("at")
        put("kind", kind.name)
        put("id", row.getString("id"))
        put("at", at)
        put("ends", row.optLong("end", at))
        put("payload", row.toString())
    }

    private fun insertNew(db: SQLiteDatabase, kind: Kind, row: JSONObject): Boolean =
        db.insertWithOnConflict("records", null, values(kind, row), SQLiteDatabase.CONFLICT_IGNORE) != -1L

    private fun upsert(db: SQLiteDatabase, kind: Kind, row: JSONObject, onlyExisting: Boolean): Boolean {
        val values = values(kind, row)
        if (db.update("records", values, "kind = ? AND id = ?", arrayOf(kind.name, row.getString("id"))) > 0) return true
        if (onlyExisting) return false
        db.insertOrThrow("records", null, values)
        return true
    }

    private inline fun <T> SQLiteDatabase.transaction(block: () -> T): T {
        beginTransaction()
        try {
            val result = block()
            setTransactionSuccessful()
            return result
        } finally {
            endTransaction()
        }
    }
}
