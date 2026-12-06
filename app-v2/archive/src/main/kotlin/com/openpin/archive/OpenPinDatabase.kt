package com.openpin.archive

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.openpin.protocol.archive.ArchiveSql

@Database(
    entities = [
        SessionEntity::class,
        TranscriptSegmentEntity::class,
        SummaryEntity::class,
        NoteEntity::class,
        CommandEntity::class,
        AuditEntryEntity::class,
        DeviceEntity::class,
        SyncStateEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class OpenPinDatabase : RoomDatabase() {

    abstract fun sessionDao(): SessionDao
    abstract fun transcriptDao(): TranscriptDao
    abstract fun summaryDao(): SummaryDao
    abstract fun noteDao(): NoteDao
    abstract fun commandDao(): CommandDao
    abstract fun auditDao(): AuditDao
    abstract fun deviceDao(): DeviceDao
    abstract fun syncStateDao(): SyncStateDao

    companion object {

        @Volatile
        private var instance: OpenPinDatabase? = null

        fun get(context: Context): OpenPinDatabase =
            instance ?: synchronized(this) {
                instance ?: build(context).also { instance = it }
            }

        private fun build(context: Context): OpenPinDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                OpenPinDatabase::class.java,
                "openpin.db",
            )
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        // FTS5 is a virtual table, so it is created with raw
                        // SQL rather than as an entity.
                        db.execSQL(ArchiveSql.CREATE_FTS)
                    }
                })
                .build()
    }
}
