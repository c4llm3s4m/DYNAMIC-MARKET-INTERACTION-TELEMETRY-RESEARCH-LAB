package com.siam.dmiatrl.data.cache

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.Timeframe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lightweight WAL-mode SQLite cache for closed OHLCV candles.
 *
 * Uses composite primary key `(symbol, timeframe, open_time_ms)` so duplicates are
 * impossible at the storage level and range queries run directly on the clustered index.
 */
class SqliteCandleCache(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION),
    CandleCacheStore {

    companion object {
        private const val DB_NAME = "dmiatrl_candles.db"
        private const val DB_VERSION = 2
        private const val TABLE = "closed_candles"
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
                timeframe TEXT NOT NULL,
                open_time_ms INTEGER NOT NULL,
                close_time_ms INTEGER NOT NULL,
                open REAL NOT NULL,
                high REAL NOT NULL,
                low REAL NOT NULL,
                close REAL NOT NULL,
                volume REAL NOT NULL,
                quote_volume REAL NOT NULL,
                trades INTEGER NOT NULL,
                taker_buy_base_vol REAL NOT NULL DEFAULT 0.0,
                PRIMARY KEY (symbol, timeframe, open_time_ms)
            ) WITHOUT ROWID
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching {
                db.execSQL("ALTER TABLE $TABLE ADD COLUMN taker_buy_base_vol REAL NOT NULL DEFAULT 0.0")
            }
        }
    }

    override suspend fun loadLatest(symbol: String, timeframe: Timeframe, limit: Int): List<Candle> =
        withContext(Dispatchers.IO) {
            val safeSym = symbol.trim().uppercase()
            val safeLimit = limit.coerceIn(1, 2_000)
            val rows = ArrayList<Candle>()
            readableDatabase.rawQuery(
                """
                SELECT open_time_ms, close_time_ms, open, high, low, close, volume, quote_volume, trades, taker_buy_base_vol
                FROM $TABLE
                WHERE symbol = ? AND timeframe = ?
                ORDER BY open_time_ms DESC
                LIMIT ?
                """.trimIndent(),
                arrayOf(safeSym, timeframe.apiValue, safeLimit.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    rows.add(
                        Candle(
                            openTimeMs = cursor.getLong(0),
                            closeTimeMs = cursor.getLong(1),
                            open = cursor.getDouble(2),
                            high = cursor.getDouble(3),
                            low = cursor.getDouble(4),
                            close = cursor.getDouble(5),
                            volume = cursor.getDouble(6),
                            quoteVolume = cursor.getDouble(7),
                            trades = cursor.getLong(8),
                            isClosed = true,
                            takerBuyBaseVolume = cursor.getDouble(9)
                        )
                    )
                }
            }
            rows.reverse()
            rows
        }

    override suspend fun loadBefore(
        symbol: String,
        timeframe: Timeframe,
        beforeOpenTimeMs: Long,
        limit: Int
    ): List<Candle> = withContext(Dispatchers.IO) {
        val safeSym = symbol.trim().uppercase()
        val safeLimit = limit.coerceIn(1, 2_000)
        val rows = ArrayList<Candle>()
        readableDatabase.rawQuery(
            """
            SELECT open_time_ms, close_time_ms, open, high, low, close, volume, quote_volume, trades, taker_buy_base_vol
            FROM $TABLE
            WHERE symbol = ? AND timeframe = ? AND open_time_ms < ?
            ORDER BY open_time_ms DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(safeSym, timeframe.apiValue, beforeOpenTimeMs.toString(), safeLimit.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                rows.add(
                    Candle(
                        openTimeMs = cursor.getLong(0),
                        closeTimeMs = cursor.getLong(1),
                        open = cursor.getDouble(2),
                        high = cursor.getDouble(3),
                        low = cursor.getDouble(4),
                        close = cursor.getDouble(5),
                        volume = cursor.getDouble(6),
                        quoteVolume = cursor.getDouble(7),
                        trades = cursor.getLong(8),
                        isClosed = true,
                        takerBuyBaseVolume = cursor.getDouble(9)
                    )
                )
            }
        }
        rows.reverse()
        rows
    }

    override suspend fun upsertClosedCandles(
        symbol: String,
        timeframe: Timeframe,
        candles: List<Candle>
    ) = withContext(Dispatchers.IO) {
        val closedOnly = candles.filter { it.isClosed && it.isValid() }
        if (closedOnly.isEmpty()) return@withContext
        val safeSym = symbol.trim().uppercase()
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val stmt = db.compileStatement(
                """
                INSERT OR REPLACE INTO $TABLE (
                    symbol, timeframe, open_time_ms, close_time_ms,
                    open, high, low, close, volume, quote_volume, trades, taker_buy_base_vol
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            for (c in closedOnly) {
                stmt.clearBindings()
                stmt.bindString(1, safeSym)
                stmt.bindString(2, timeframe.apiValue)
                stmt.bindLong(3, c.openTimeMs)
                stmt.bindLong(4, c.closeTimeMs)
                stmt.bindDouble(5, c.open)
                stmt.bindDouble(6, c.high)
                stmt.bindDouble(7, c.low)
                stmt.bindDouble(8, c.close)
                stmt.bindDouble(9, c.volume)
                stmt.bindDouble(10, c.quoteVolume)
                stmt.bindLong(11, c.trades)
                stmt.bindDouble(12, c.takerBuyBaseVolume)
                stmt.executeInsert()
            }
            stmt.close()
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override suspend fun countCandles(symbol: String, timeframe: Timeframe): Int =
        withContext(Dispatchers.IO) {
            readableDatabase.rawQuery(
                "SELECT COUNT(*) FROM $TABLE WHERE symbol = ? AND timeframe = ?",
                arrayOf(symbol.trim().uppercase(), timeframe.apiValue)
            ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        }

    override suspend fun pruneExcess(symbol: String, timeframe: Timeframe, keepLatest: Int) =
        withContext(Dispatchers.IO) {
            val safeSym = symbol.trim().uppercase()
            val safeKeep = keepLatest.coerceAtLeast(100)
            writableDatabase.execSQL(
                """
                DELETE FROM $TABLE
                WHERE symbol = ? AND timeframe = ? AND open_time_ms < (
                    SELECT open_time_ms FROM (
                        SELECT open_time_ms FROM $TABLE
                        WHERE symbol = ? AND timeframe = ?
                        ORDER BY open_time_ms DESC
                        LIMIT 1 OFFSET ?
                    )
                )
                """.trimIndent(),
                arrayOf<Any>(safeSym, timeframe.apiValue, safeSym, timeframe.apiValue, safeKeep - 1)
            )
        }
}
