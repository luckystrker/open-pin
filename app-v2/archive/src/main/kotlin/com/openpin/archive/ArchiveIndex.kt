package com.openpin.archive

import com.openpin.protocol.archive.ArchiveHit
import com.openpin.protocol.archive.ArchiveSql

/**
 * The full-text index.
 *
 * FTS5 is a virtual table, so Room cannot own it: the statements come from
 * [ArchiveSql] and are executed on the database handle directly. That is also
 * what makes them testable on a plain JVM SQLite - the unit test runs exactly
 * these strings.
 */
class ArchiveIndex(private val db: OpenPinDatabase) {

    fun insert(kind: String, refId: String, sessionId: String?, text: String) {
        db.openHelper.writableDatabase.execSQL(
            ArchiveSql.INSERT, arrayOf<Any?>(kind, refId, sessionId, text)
        )
    }

    fun deleteByRef(kind: String, refId: String) {
        db.openHelper.writableDatabase.execSQL(
            ArchiveSql.DELETE_BY_REF, arrayOf<Any?>(kind, refId)
        )
    }

    fun deleteBySession(sessionId: String) {
        db.openHelper.writableDatabase.execSQL(
            ArchiveSql.DELETE_BY_SESSION, arrayOf<Any?>(sessionId)
        )
    }

    fun search(match: String, limit: Int = 20): List<ArchiveHit> {
        val out = ArrayList<ArchiveHit>()
        db.openHelper.readableDatabase.query(
            ArchiveSql.SEARCH, arrayOf<Any?>(match, limit)
        ).use { c ->
            while (c.moveToNext()) {
                out += ArchiveHit(
                    kind = c.getString(c.getColumnIndexOrThrow("kind")),
                    refId = c.getString(c.getColumnIndexOrThrow("ref_id")),
                    sessionId = c.getString(c.getColumnIndexOrThrow("session_id")),
                    text = c.getString(c.getColumnIndexOrThrow("text")),
                    rank = c.getDouble(c.getColumnIndexOrThrow("rank")),
                )
            }
        }
        return out
    }

    fun count(): Int =
        db.openHelper.readableDatabase.query(ArchiveSql.COUNT).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
}
