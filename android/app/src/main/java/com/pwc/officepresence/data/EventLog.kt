package com.pwc.officepresence.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class StoredEvent(
    val id: String,
    val type: String,
    val recordedAtIso: String,
    val lat: Double?,
    val lng: Double?,
    val accuracy: Double?,
    val wifiSsid: String?,
    val wifiBssid: String?,
    val simulated: Boolean,
    val officeId: String?,
    val mock: Boolean,
)

class EventLog(context: Context) : SQLiteOpenHelper(context, "events.db", null, 4) {
    private val appContext = context.applicationContext

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE events(
              id TEXT PRIMARY KEY,
              type TEXT NOT NULL,
              recorded_at TEXT NOT NULL,
              lat REAL,
              lng REAL,
              accuracy REAL,
              wifi_ssid TEXT,
              wifi_bssid TEXT,
              simulated INTEGER NOT NULL DEFAULT 0,
              uploaded INTEGER NOT NULL DEFAULT 0,
              office_id TEXT,
              points_at_match INTEGER,
              mock INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE events ADD COLUMN office_id TEXT")
        if (oldVersion < 3) db.execSQL("ALTER TABLE events ADD COLUMN points_at_match INTEGER")
        if (oldVersion < 4) db.execSQL("ALTER TABLE events ADD COLUMN mock INTEGER NOT NULL DEFAULT 0")
    }

    /** Office weight this phone already has, kept with the event for the offline estimate. */
    private fun officePoints(officeId: String?): Int? {
        if (officeId.isNullOrBlank()) return null
        return try {
            AppPrefs(appContext).offices().firstOrNull { it.id == officeId }?.pointsPerVisitDay
        } catch (_: Exception) {
            null
        }
    }

    fun add(
        type: String,
        recordedAtIso: String,
        lat: Double? = null,
        lng: Double? = null,
        accuracy: Double? = null,
        wifiSsid: String? = null,
        wifiBssid: String? = null,
        simulated: Boolean = false,
        officeId: String? = null,
        pointsAtMatch: Int? = officePoints(officeId),
        mock: Boolean = false,
    ): String {
        val id = UUID.randomUUID().toString()
        writableDatabase.execSQL(
            "INSERT INTO events(id,type,recorded_at,lat,lng,accuracy,wifi_ssid,wifi_bssid,simulated,uploaded,office_id,points_at_match,mock) VALUES(?,?,?,?,?,?,?,?,?,0,?,?,?)",
            arrayOf(id, type, recordedAtIso, lat, lng, accuracy, wifiSsid, wifiBssid, if (simulated) 1 else 0, officeId, pointsAtMatch, if (mock) 1 else 0),
        )
        return id
    }

    /** Local events since [sinceIso] for the offline estimate. The server result always wins. */
    fun localEvents(sinceIso: String): List<com.pwc.officepresence.presence.PresenceEventInput> {
        val out = mutableListOf<com.pwc.officepresence.presence.PresenceEventInput>()
        readableDatabase.rawQuery(
            "SELECT type,recorded_at,lat,lng,accuracy,simulated,office_id,points_at_match FROM events WHERE recorded_at >= ? ORDER BY recorded_at ASC",
            arrayOf(sinceIso),
        ).use { c ->
            while (c.moveToNext()) {
                out += com.pwc.officepresence.presence.PresenceEventInput(
                    type = c.getString(0),
                    at = c.getString(1),
                    lat = if (c.isNull(2)) null else c.getDouble(2),
                    lng = if (c.isNull(3)) null else c.getDouble(3),
                    accuracyMeters = if (c.isNull(4)) null else c.getDouble(4),
                    simulated = c.getInt(5) == 1,
                    officeLocationId = if (c.isNull(6)) null else c.getString(6),
                    pointsAtMatch = if (c.isNull(7)) null else c.getInt(7),
                )
            }
        }
        return out
    }

    fun pendingBatch(limit: Int = 50): JSONArray = ingestArray(pendingStored(limit))

    fun pendingStored(limit: Int = 50): List<StoredEvent> = queryStored(
        "SELECT $EVENT_COLUMNS FROM events WHERE uploaded=0 ORDER BY recorded_at ASC LIMIT ?",
        arrayOf(limit.toString()),
    )

    /** Uploaded and queued events since [sinceIso], oldest first, for short-visit cleanup. */
    fun recentSince(sinceIso: String, limit: Int = 2000): List<StoredEvent> = queryStored(
        "SELECT $EVENT_COLUMNS FROM events WHERE recorded_at >= ? ORDER BY recorded_at ASC LIMIT ?",
        arrayOf(sinceIso, limit.toString()),
    )

    fun ingestArray(events: List<StoredEvent>): JSONArray {
        val arr = JSONArray()
        for (event in events) {
            val o = JSONObject()
            o.put("clientEventId", event.id)
            o.put("type", event.type)
            o.put("at", event.recordedAtIso)
            if (event.lat != null) o.put("lat", event.lat)
            if (event.lng != null) o.put("lng", event.lng)
            if (event.accuracy != null) o.put("accuracyMeters", event.accuracy)
            if (event.wifiSsid != null) o.put("wifiSsid", event.wifiSsid)
            if (event.wifiBssid != null) o.put("wifiBssid", event.wifiBssid)
            o.put("simulated", event.simulated)
            if (event.officeId != null) o.put("officeLocationId", event.officeId)
            o.put("mock", event.mock)
            arr.put(o)
        }
        return arr
    }

    private fun queryStored(sql: String, args: Array<String>): List<StoredEvent> {
        val out = mutableListOf<StoredEvent>()
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                out += StoredEvent(
                    id = c.getString(0),
                    type = c.getString(1),
                    recordedAtIso = c.getString(2),
                    lat = if (c.isNull(3)) null else c.getDouble(3),
                    lng = if (c.isNull(4)) null else c.getDouble(4),
                    accuracy = if (c.isNull(5)) null else c.getDouble(5),
                    wifiSsid = if (c.isNull(6)) null else c.getString(6),
                    wifiBssid = if (c.isNull(7)) null else c.getString(7),
                    simulated = c.getInt(8) == 1,
                    officeId = if (c.isNull(9)) null else c.getString(9),
                    mock = c.getInt(10) == 1,
                )
            }
        }
        return out
    }

    fun pendingCount(): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM events WHERE uploaded=0", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }

    fun markUploaded(ids: List<String>) {
        if (ids.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (id in ids) db.execSQL("UPDATE events SET uploaded=1 WHERE id=?", arrayOf(id))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun clearAll() {
        writableDatabase.execSQL("DELETE FROM events")
    }

    fun clearQueue() {
        writableDatabase.execSQL("DELETE FROM events WHERE uploaded=0")
    }

    companion object {
        private const val EVENT_COLUMNS =
            "id,type,recorded_at,lat,lng,accuracy,wifi_ssid,wifi_bssid,simulated,office_id,mock"
    }

    fun recent(limit: Int = 30): List<String> {
        val out = mutableListOf<String>()
        readableDatabase.rawQuery(
            "SELECT type,recorded_at,simulated,uploaded,mock FROM events ORDER BY recorded_at DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val sim = (if (c.getInt(2) == 1) " sim" else "") + (if (c.getInt(4) == 1) " mock" else "")
                val up = if (c.getInt(3) == 1) " sent" else " queued"
                out += "${c.getString(1).take(19).replace('T', ' ')} ${c.getString(0)}$sim$up"
            }
        }
        return out
    }
}
