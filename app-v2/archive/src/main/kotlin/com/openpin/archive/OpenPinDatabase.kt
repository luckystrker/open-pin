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
        MeetingCardEntity::class,
        TaskEntity::class,
        MemoryEntity::class,
        DailyDigestEntity::class,
        ChatMessageEntity::class,
        McpCallEntity::class,
    ],
    version = 3,
    exportSchema = true,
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
    abstract fun meetingCardDao(): MeetingCardDao
    abstract fun taskDao(): TaskDao
    abstract fun memoryDao(): MemoryDao
    abstract fun dailyDigestDao(): DailyDigestDao
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun mcpCallDao(): McpCallDao

    companion object {

        @Volatile
        private var instance: OpenPinDatabase? = null

        fun get(context: Context): OpenPinDatabase =
            instance ?: synchronized(this) {
                instance ?: build(context).also { instance = it }
            }

        fun build(context: Context, name: String = "openpin.db"): OpenPinDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                OpenPinDatabase::class.java,
                name,
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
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

        /**
         * Additive v3 tables for recording cards, tasks, memory, digests,
         * assistant chat and the MCP audit log. No existing row is touched.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `meeting_cards` (" +
                        "`sessionId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                        "`tldr` TEXT NOT NULL, `keyPointsJson` TEXT NOT NULL, " +
                        "`decisionsJson` TEXT NOT NULL, `questionsJson` TEXT NOT NULL, " +
                        "`topicsJson` TEXT NOT NULL, `model` TEXT NOT NULL, " +
                        "`createdAtMs` INTEGER NOT NULL, PRIMARY KEY(`sessionId`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tasks` (" +
                        "`id` TEXT NOT NULL, `sessionId` TEXT, `text` TEXT NOT NULL, " +
                        "`owner` TEXT, `dueAtMs` INTEGER, `dueText` TEXT, " +
                        "`status` TEXT NOT NULL, `source` TEXT NOT NULL, " +
                        "`createdAtMs` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_sessionId` ON `tasks` (`sessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_status` ON `tasks` (`status`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `memories` (" +
                        "`id` TEXT NOT NULL, `text` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                        "`sourceSessionId` TEXT, `sourceQuote` TEXT, `status` TEXT NOT NULL, " +
                        "`remindAtMs` INTEGER, `createdAtMs` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_sourceSessionId` ON `memories` (`sourceSessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_status` ON `memories` (`status`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `daily_digests` (" +
                        "`dayKey` TEXT NOT NULL, `headline` TEXT NOT NULL, `summary` TEXT NOT NULL, " +
                        "`highlightsJson` TEXT NOT NULL, `openTasksJson` TEXT NOT NULL, " +
                        "`model` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL, PRIMARY KEY(`dayKey`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `chat_messages` (" +
                        "`id` TEXT NOT NULL, `role` TEXT NOT NULL, `text` TEXT NOT NULL, " +
                        "`citationsJson` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_createdAtMs` ON `chat_messages` (`createdAtMs`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `mcp_calls` (" +
                        "`id` TEXT NOT NULL, `clientName` TEXT, `tool` TEXT, " +
                        "`status` TEXT NOT NULL, `latencyMs` INTEGER NOT NULL, " +
                        "`detail` TEXT, `createdAtMs` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_mcp_calls_tool` ON `mcp_calls` (`tool`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_mcp_calls_createdAtMs` ON `mcp_calls` (`createdAtMs`)")
            }
        }
    }
}
