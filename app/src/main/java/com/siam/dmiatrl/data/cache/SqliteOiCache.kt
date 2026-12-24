package com.siam.dmiatrl.data.cache

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.siam.dmiatrl.data.model.OiSample
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Bounded WAL-mode SQLite cache for historical Binance Open Interest samples.
 * Stored separately from candle cache so existing candle storage stays untouched.
 */
class SqliteOiCache(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val DB_NAME = "dmiatrl_oi.db"
        private const val DB_VERSION = 1
        private const val TABLE = "oi_history"
        const val MAX_CACHED_PER_SERIES = 3_000
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE (
                symbol TEXT NOT NULL,
                period TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL,
                oi_contracts REAL NOT NULL,
                oi_value_usd REAL NOT NULL,
                PRIMARY KEY (symbol, period, timestamp_ms)
            ) WITHOUT ROWID
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS $TABLE")
        onCreate(db)
    }

    suspend fun loadLatest(symbol: String, period: String, limit: Int): List<OiSample> =
        withContext(Dispatchers.IO) {
            val safeSym = symbol.trim().uppercase()
            val safeLimit = limit.coerceIn(1, 2_000)
            val rows = ArrayList<OiSample>()
            readableDatabase.rawQuery(
                """
                SELECT timestamp_ms, oi_contracts, oi_value_usd
                FROM $TABLE
                WHERE symbol = ? AND period = ?
                ORDER BY timestamp_ms DESC
                LIMIT ?
                """.trimIndent(),
                arrayOf(safeSym, period, safeLimit.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    rows.add(
                        OiSample(
                            symbol = safeSym,
                            periodApi = period,
                            timestampMs = cursor.getLong(0),
                            openInterestContracts = cursor.getDouble(1),
                            openInterestValueUsd = cursor.getDouble(2)
                        )
                    )
                }
            }
            rows.reverse()
            rows
        }

    suspend fun loadBefore(
        symbol: String,
        period: String,
        beforeTimestampMs: Long,
        limit: Int
    ): List<OiSample> = withContext(Dispatchers.IO) {
        val safeSym = symbol.trim().uppercase()
        val safeLimit = limit.coerceIn(1, 2_000)
        val rows = ArrayList<OiSample>()
        readableDatabase.rawQuery(
            """
            SELECT timestamp_ms, oi_contracts, oi_value_usd
            FROM $TABLE
            WHERE symbol = ? AND period = ? AND timestamp_ms < ?
            ORDER BY timestamp_ms DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(safeSym, period, beforeTimestampMs.toString(), safeLimit.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                rows.add(
                    OiSample(
                        symbol = safeSym,
                        periodApi = period,
                        timestampMs = cursor.getLong(0),
                        openInterestContracts = cursor.getDouble(1),
                        openInterestValueUsd = cursor.getDouble(2)
                    )
                )
            }
        }
        rows.reverse()
        rows
    }

    suspend fun upsertSamples(symbol: String, period: String, samples: List<OiSample>) =
        withContext(Dispatchers.IO) {
            val valid = samples.filter { it.isValid() && !it.isLiveSnapshot }
            if (valid.isEmpty()) return@withContext
            val safeSym = symbol.trim().uppercase()
            val db = writableDatabase
            db.beginTransactionNonExclusive()
            try {
                val stmt = db.compileStatement(
                    """
                    INSERT OR REPLACE INTO $TABLE (
                        symbol, period, timestamp_ms, oi_contracts, oi_value_usd
                    ) VALUES (?, ?, ?, ?, ?)
                    """.trimIndent()
                )
                for (s in valid) {
                    stmt.clearBindings()
                    stmt.bindString(1, safeSym)
                    stmt.bindString(2, period)
                    stmt.bindLong(3, s.timestampMs)
                    stmt.bindDouble(4, s.openInterestContracts)
                    stmt.bindDouble(5, s.openInterestValueUsd)
                    stmt.executeInsert()
                }
                stmt.close()
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }

    suspend fun pruneExcess(symbol: String, period: String, keepLatest: Int = MAX_CACHED_PER_SERIES) =
        withContext(Dispatchers.IO) {
            val safeSym = symbol.trim().uppercase()
            val safeKeep = keepLatest.coerceAtLeast(100)
            writableDatabase.execSQL(
                """
                DELETE FROM $TABLE
                WHERE symbol = ? AND period = ? AND timestamp_ms < (
                    SELECT timestamp_ms FROM (
                        SELECT timestamp_ms FROM $TABLE
                        WHERE symbol = ? AND period = ?
                        ORDER BY timestamp_ms DESC
                        LIMIT 1 OFFSET ?
                    )
                )
                """.trimIndent(),
                arrayOf<Any>(safeSym, period, safeSym, period, safeKeep - 1)
            )
        }
}
