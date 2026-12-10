package com.openpin.archive

import com.openpin.protocol.archive.ArchiveHit
import com.openpin.protocol.archive.ArchiveQuery
import com.openpin.protocol.archive.ArchiveRank
import com.openpin.protocol.archive.ArchiveSql

/** Raw FTS4 statements are shared with the JVM SQLite tests. */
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

    fun deleteByKind(kind: String) {
        db.openHelper.writableDatabase.execSQL(
            "DELETE FROM ${ArchiveSql.FTS_TABLE} WHERE kind = ?",
            arrayOf<Any?>(kind),
        )
    }

    fun search(match: String, limit: Int = 20, excludeChat: Boolean = false): List<ArchiveHit> {
        val out = ArrayList<ArchiveHit>()
        db.openHelper.readableDatabase.query(
            if (excludeChat) ArchiveSql.SEARCH_WITHOUT_CHAT else ArchiveSql.SEARCH,
            arrayOf<Any?>(match),
        ).use { c ->
            while (c.moveToNext()) {
                out += ArchiveHit(
                    kind = c.getString(c.getColumnIndexOrThrow("kind")),
                    refId = c.getString(c.getColumnIndexOrThrow("ref_id")),
                    sessionId = c.getString(c.getColumnIndexOrThrow("session_id")),
                    text = c.getString(c.getColumnIndexOrThrow("text")),
                    rank = ArchiveRank.score(c.getBlob(c.getColumnIndexOrThrow("mi"))),
                )
            }
        }
        return ArchiveQuery.rank(out, limit)
    }

    fun count(): Int =
        db.openHelper.readableDatabase.query(ArchiveSql.COUNT).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
}
