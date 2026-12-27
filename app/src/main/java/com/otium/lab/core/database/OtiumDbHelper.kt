package com.otium.lab.core.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import org.json.JSONArray

class OtiumDbHelper(private val context: Context) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    companion object {
        private const val TAG = "OtiumDbHelper"
        private const val LEGACY_PREFS_NAME = "otium_doc_store"
        private const val LEGACY_KEY_RECENT_DOCS = "recent_docs"
        private const val LEGACY_KEY_MIGRATION_DONE = "legacy_migration_done"

        const val DATABASE_NAME = "otium_core.db"
        const val DATABASE_VERSION = 4

        const val TABLE_DOCUMENTS = "documents"
        const val COL_DOC_URI = "uri_string"
        const val COL_DOC_TITLE = "title"
        const val COL_DOC_IS_SCANNED = "is_scanned"
        const val COL_DOC_TIMESTAMP = "timestamp"
        const val COL_DOC_LAST_PAGE = "last_page"
        const val COL_DOC_TOTAL_PAGES = "total_pages"
        const val COL_DOC_SCROLL_OFFSET = "scroll_offset"
        const val COL_DOC_FOLDER = "folder"
        const val COL_DOC_IS_PINNED = "is_pinned"

        @Volatile
        private var instance: OtiumDbHelper? = null

        fun getInstance(context: Context): OtiumDbHelper {
            val appCtx = context.applicationContext
            val current = instance
            if (current != null && current.context === appCtx) return current
            return synchronized(this) {
                val synced = instance
                if (synced != null && synced.context === appCtx) synced
                else OtiumDbHelper(appCtx).also { instance = it }
            }
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_DOCUMENTS (
                $COL_DOC_URI TEXT PRIMARY KEY,
                $COL_DOC_TITLE TEXT NOT NULL,
                $COL_DOC_IS_SCANNED INTEGER NOT NULL DEFAULT 0,
                $COL_DOC_TIMESTAMP INTEGER NOT NULL,
                $COL_DOC_LAST_PAGE INTEGER NOT NULL DEFAULT 1,
                $COL_DOC_TOTAL_PAGES INTEGER NOT NULL DEFAULT 0,
                $COL_DOC_SCROLL_OFFSET INTEGER NOT NULL DEFAULT 0,
                $COL_DOC_FOLDER TEXT NOT NULL DEFAULT '',
                $COL_DOC_IS_PINNED INTEGER NOT NULL DEFAULT 0
            );
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_docs_time ON $TABLE_DOCUMENTS ($COL_DOC_TIMESTAMP DESC);")
        migrateLegacyPreferences(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching {
                db.execSQL("ALTER TABLE $TABLE_DOCUMENTS ADD COLUMN $COL_DOC_FOLDER TEXT NOT NULL DEFAULT ''")
            }.onFailure { Log.w(TAG, "onUpgrade v2 failed: ${it.message}", it) }
        }
        if (oldVersion < 3) {
            runCatching {
                db.execSQL("DROP TABLE IF EXISTS highlights")
                db.execSQL("DROP INDEX IF EXISTS idx_hl_uri_page")
            }.onFailure { Log.w(TAG, "onUpgrade v3 failed: ${it.message}", it) }
        }
        if (oldVersion < 4) {
            runCatching {
                db.execSQL("ALTER TABLE $TABLE_DOCUMENTS ADD COLUMN $COL_DOC_IS_PINNED INTEGER NOT NULL DEFAULT 0")
            }.onFailure { Log.w(TAG, "onUpgrade v4 failed: ${it.message}", it) }
        }
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        migrateLegacyPreferences(db)
    }

    private fun migrateLegacyPreferences(db: SQLiteDatabase) {
        val docPrefs = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
        if (docPrefs.getBoolean(LEGACY_KEY_MIGRATION_DONE, false)) return

        val jsonStr = docPrefs.getString(LEGACY_KEY_RECENT_DOCS, null)
        if (jsonStr.isNullOrBlank()) {
            docPrefs.edit().putBoolean(LEGACY_KEY_MIGRATION_DONE, true).apply()
            return
        }

        runCatching {
            val arr = JSONArray(jsonStr)
            db.beginTransaction()
            try {
                db.compileStatement(
                    """
                    INSERT OR REPLACE INTO $TABLE_DOCUMENTS
                    ($COL_DOC_URI, $COL_DOC_TITLE, $COL_DOC_IS_SCANNED, $COL_DOC_TIMESTAMP, $COL_DOC_LAST_PAGE, $COL_DOC_TOTAL_PAGES, $COL_DOC_SCROLL_OFFSET)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent()
                ).use { stmt ->
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val uriStr = obj.optString("uri", "").trim()
                        if (uriStr.isEmpty()) continue
                        stmt.clearBindings()
                        stmt.bindString(1, uriStr)
                        stmt.bindString(2, obj.optString("title", "مستند PDF"))
                        stmt.bindLong(3, if (obj.optBoolean("isScanned", false)) 1L else 0L)
                        stmt.bindLong(4, obj.optLong("timestamp", System.currentTimeMillis()))
                        stmt.bindLong(5, obj.optLong("lastPage", 1L))
                        stmt.bindLong(6, obj.optLong("totalPages", 0L))
                        stmt.bindLong(7, obj.optLong("scrollOffset", 0L))
                        stmt.executeInsert()
                    }
                }
                db.setTransactionSuccessful()
                docPrefs.edit()
                    .remove(LEGACY_KEY_RECENT_DOCS)
                    .putBoolean(LEGACY_KEY_MIGRATION_DONE, true)
                    .apply()
            } finally {
                db.endTransaction()
            }
        }.onFailure {
            Log.w(TAG, "Legacy preferences migration failed: ${it.message}", it)
        }
    }
}
