package com.xiaoan.v2

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class TimelineSegment(
    val eventId: String,
    val sessionId: String,
    val startedAt: String,
    val startMs: Long,
    val endMs: Long,
    val topic: String,
    val intent: String,
    val priority: String,
    val outcome: String,
    val summary: String,
    val note: String,
    val source: String,
    val createdAt: Long,
    val lines: List<TranscriptLine>
)

class ElderDb(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "xiaoan_v2.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE segments(" +
                "event_id TEXT PRIMARY KEY, session_id TEXT, started_at TEXT, " +
                "start_ms INTEGER, end_ms INTEGER, topic TEXT, intent TEXT, priority TEXT, " +
                "outcome TEXT, summary TEXT, note TEXT, source TEXT, created_at INTEGER)"
        )
        db.execSQL(
            "CREATE TABLE lines(" +
                "event_id TEXT, line_index INTEGER, start_ms INTEGER, end_ms INTEGER, text TEXT, " +
                "PRIMARY KEY(event_id, line_index))"
        )
        db.execSQL(
            "CREATE TABLE reminder_links(" +
                "reminder_id TEXT PRIMARY KEY, event_id TEXT, topic TEXT, status TEXT, created_at INTEGER)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1: initial A20 schema
    }

    fun insertNewSegment(
        eventId: String,
        sessionId: String,
        startedAt: String,
        startMs: Long,
        endMs: Long,
        topic: String,
        intent: String,
        priority: String,
        outcome: String,
        summary: String,
        note: String,
        source: String,
        lines: List<TranscriptLine>
    ) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("event_id", eventId)
                put("session_id", sessionId)
                put("started_at", startedAt)
                put("start_ms", startMs)
                put("end_ms", endMs)
                put("topic", topic)
                put("intent", intent)
                put("priority", priority)
                put("outcome", outcome)
                put("summary", summary)
                put("note", note)
                put("source", source)
                put("created_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("segments", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            db.delete("lines", "event_id=?", arrayOf(eventId))
            lines.forEachIndexed { i, l ->
                val lcv = ContentValues().apply {
                    put("event_id", eventId)
                    put("line_index", i)
                    put("start_ms", l.startMs)
                    put("end_ms", l.endMs)
                    put("text", l.text)
                }
                db.insertWithOnConflict("lines", null, lcv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun insertFailureSegment(
        eventId: String,
        sessionId: String,
        startedAt: String,
        startMs: Long,
        endMs: Long,
        note: String,
        source: String = "real"
    ) {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("event_id", eventId)
            put("session_id", sessionId)
            put("started_at", startedAt)
            put("start_ms", startMs)
            put("end_ms", endMs)
            put("topic", "OTHER")
            put("intent", "UNKNOWN")
            put("priority", "NORMAL")
            put("outcome", "model_failed")
            put("summary", "")
            put("note", note)
            put("source", source)
            put("created_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("segments", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        db.delete("lines", "event_id=?", arrayOf(eventId))
    }

    fun updateOutcome(eventId: String, outcome: String, note: String) {
        val cv = ContentValues().apply {
            put("outcome", outcome)
            put("note", note)
        }
        writableDatabase.update("segments", cv, "event_id=?", arrayOf(eventId))
    }

    fun updateOutcomeAndSummary(eventId: String, outcome: String, summary: String, note: String) {
        val cv = ContentValues().apply {
            put("outcome", outcome)
            put("summary", summary)
            put("note", note)
        }
        writableDatabase.update("segments", cv, "event_id=?", arrayOf(eventId))
    }

    fun upsertLink(reminderId: String, eventId: String, topic: String, status: String = "ACTIVE") {
        val cv = ContentValues().apply {
            put("reminder_id", reminderId)
            put("event_id", eventId)
            put("topic", topic)
            put("status", status)
            put("created_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("reminder_links", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun updateLinkStatus(reminderId: String, status: String) {
        val cv = ContentValues().apply { put("status", status) }
        writableDatabase.update("reminder_links", cv, "reminder_id=?", arrayOf(reminderId))
    }

    fun activeLinks(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        readableDatabase.rawQuery(
            "SELECT reminder_id, topic FROM reminder_links WHERE status='ACTIVE' ORDER BY created_at ASC",
            null
        ).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = c.getString(1)
        }
        return out
    }

    fun recentSegments(limit: Int = 30): List<TimelineSegment> {
        val out = ArrayList<TimelineSegment>()
        readableDatabase.rawQuery(
            "SELECT event_id, session_id, started_at, start_ms, end_ms, topic, intent, priority, " +
                "outcome, summary, note, source, created_at FROM segments ORDER BY created_at DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val eventId = c.getString(0)
                out.add(
                    TimelineSegment(
                        eventId = eventId,
                        sessionId = c.getString(1),
                        startedAt = c.getString(2),
                        startMs = c.getLong(3),
                        endMs = c.getLong(4),
                        topic = c.getString(5),
                        intent = c.getString(6),
                        priority = c.getString(7),
                        outcome = c.getString(8),
                        summary = c.getString(9),
                        note = c.getString(10),
                        source = c.getString(11),
                        createdAt = c.getLong(12),
                        lines = linesFor(eventId)
                    )
                )
            }
        }
        return out
    }

    fun sessionSegments(sessionId: String): List<TimelineSegment> {
        val out = ArrayList<TimelineSegment>()
        readableDatabase.rawQuery(
            "SELECT event_id, session_id, started_at, start_ms, end_ms, topic, intent, priority, " +
                "outcome, summary, note, source, created_at FROM segments WHERE session_id=? ORDER BY created_at ASC",
            arrayOf(sessionId)
        ).use { c ->
            while (c.moveToNext()) {
                val eventId = c.getString(0)
                out.add(
                    TimelineSegment(
                        eventId = eventId,
                        sessionId = c.getString(1),
                        startedAt = c.getString(2),
                        startMs = c.getLong(3),
                        endMs = c.getLong(4),
                        topic = c.getString(5),
                        intent = c.getString(6),
                        priority = c.getString(7),
                        outcome = c.getString(8),
                        summary = c.getString(9),
                        note = c.getString(10),
                        source = c.getString(11),
                        createdAt = c.getLong(12),
                        lines = linesFor(eventId)
                    )
                )
            }
        }
        return out
    }

    fun countSegments(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM segments", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    private fun linesFor(eventId: String): List<TranscriptLine> {
        val lines = ArrayList<TranscriptLine>()
        readableDatabase.rawQuery(
            "SELECT start_ms, end_ms, text FROM lines WHERE event_id=? ORDER BY line_index ASC",
            arrayOf(eventId)
        ).use { c ->
            while (c.moveToNext()) lines.add(TranscriptLine(c.getLong(0), c.getLong(1), c.getString(2)))
        }
        return lines
    }
}
