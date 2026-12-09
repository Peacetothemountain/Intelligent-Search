package com.pixel.intelligentsearch.core.data

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.pixel.intelligentsearch.core.util.storageContext

/**
 * Intelligent Search's own search history. Only queries run inside Intelligent Search are recorded
 * here, and the history is never exposed to other apps (GlobalSearchProvider does not serve it).
 */
@Database(entities = [HistoryEntity::class], version = IntelligentSearchDatabase.VERSION, exportSchema = true)
abstract class IntelligentSearchDatabase : RoomDatabase() {
    abstract fun historyDao(): HistoryDao

    companion object {
        private const val TAG = "IntelligentSearchDB"
        private const val KEY_DB_MIGRATED_TO_CE = "db_migrated_to_ce"
        const val DATABASE_NAME = "intelligent_search_database"

        /**
         * Schema version. Raise it only together with a new entry in [MIGRATIONS]: app updates
         * migrate history forward and never drop it (HistoryDatabaseMigrationTest enforces the chain).
         */
        const val VERSION = 2

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_search_history_timestamp` ON `search_history` (`timestamp`)")
            }
        }

        /** Connection settings applied every time the database opens. */
        internal val OPEN_PRAGMAS = listOf(
            "PRAGMA synchronous = NORMAL",
            "PRAGMA temp_store = MEMORY",
            "PRAGMA busy_timeout = 3000",
            "PRAGMA foreign_keys = ON"
        )

        /** Every upgrade step from version 1 to [VERSION], in order. */
        internal val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2)

        /**
         * Resolves the Credential Encrypted (CE) context for personal search history storage.
         * Search queries are strictly personal and must remain protected behind user authentication (PIN/Pattern/Biometrics).
         * If a legacy database exists in Device Protected (DE) storage from a previous version,
         * it is migrated to CE storage upon user unlock and deleted from DE storage.
         */
        private fun credentialStorageContext(context: Context): Context {
            // The Application context is credential-protected (the manifest doesn't set
            // defaultToDeviceProtectedStorage), even when the caller holds a DE context.
            val ceContext = context.applicationContext ?: context
            val isUnlocked = !ceContext.storageContext().isDeviceProtectedStorage

            if (isUnlocked && !ceContext.isDeviceProtectedStorage) {
                try {
                    val maintenance = ceContext.getSharedPreferences(
                        com.pixel.intelligentsearch.App.MAINTENANCE_PREFS,
                        Context.MODE_PRIVATE
                    )
                    if (!maintenance.getBoolean(KEY_DB_MIGRATED_TO_CE, false)) {
                        val deContext = ceContext.createDeviceProtectedStorageContext()
                        val deDbFile = deContext.getDatabasePath(DATABASE_NAME)
                        val ceDbFile = ceContext.getDatabasePath(DATABASE_NAME)

                        var migrated = true
                        if (deDbFile.exists() && !ceDbFile.exists()) {
                            val moved = ceContext.moveDatabaseFrom(deContext, DATABASE_NAME)
                            migrated = moved
                            Log.i(TAG, "Search history database migrated from DE to CE storage: $moved")
                        } else if (deDbFile.exists() && ceDbFile.exists()) {
                            deContext.deleteDatabase(DATABASE_NAME)
                            migrated = !deDbFile.exists()
                            Log.i(TAG, "Redundant pre-unlock DE search history database deleted")
                        }
                        if (migrated) {
                            maintenance.edit { putBoolean(KEY_DB_MIGRATED_TO_CE, true) }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed migrating database from DE to CE storage: ${e.message}")
                }
            }

            return ceContext
        }

        /** Builds the database; Hilt keeps the single instance (see DatabaseModule). */
        fun create(context: Context): IntelligentSearchDatabase = buildDatabase(credentialStorageContext(context))

        private fun buildDatabase(safeContext: Context): IntelligentSearchDatabase {
            return Room.databaseBuilder(
                safeContext,
                IntelligentSearchDatabase::class.java,
                DATABASE_NAME
            )
                .addMigrations(*MIGRATIONS)
                // No destructive fallback on upgrade: an update must never silently erase the user's
                // history. Downgrades (installing an older build over a newer one) can't be migrated,
                // so only that case starts a fresh database.
                .fallbackToDestructiveMigrationOnDowngrade(true)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addCallback(object : Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        super.onOpen(db)
                        // busy_timeout answers with a row, and execSQL throws on statements that return rows
                        // (9.1.1 crashed on open this way), so every pragma is stepped as a query. A cursor is
                        // lazy: closing it unread never runs the statement. Each runs on its own, so one
                        // refusal can't skip the rest.
                        for (pragma in OPEN_PRAGMAS) {
                            try {
                                db.query(pragma).use { it.moveToFirst() }
                            } catch (e: Exception) {
                                Log.w(TAG, "Database pragma refused: $pragma", e)
                            }
                        }
                    }
                })
                .build()
        }

    }
}
