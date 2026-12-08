package com.openpin.archive

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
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
    version = 2,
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

        internal fun build(context: Context, name: String = "openpin.db"): OpenPinDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                OpenPinDatabase::class.java,
                name,
            )
                .addMigrations(MIGRATION_1_2)
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        // Android's platform SQLite provides FTS4, not FTS5.
                        db.execSQL(ArchiveSql.CREATE_FTS)
                    }
                })
                .build()

        /**
         * Adds the app-private WAV path for sessions fetched from the pin's
         * offline ring. Existing databases migrate in place; no row is lost.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN audioPath TEXT")
            }
        }
    }
}
