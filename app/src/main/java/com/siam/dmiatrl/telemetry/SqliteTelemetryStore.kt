package com.siam.dmiatrl.telemetry

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.siam.dmiatrl.chart.selection.ChartSelection
import com.siam.dmiatrl.data.model.Timeframe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * WAL-mode SQLite store for imported historical PerpRadarScanner telemetry snapshots.
 *
 * Uses `observation_id` as primary key (`WITHOUT ROWID`) so re-imports deduplicate
 * idempotently while distinct captures of the same bar are preserved.
 */
class SqliteTelemetryStore(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    companion object {
        private const val DB_NAME = "dmiatrl_telemetry.db"
        private const val DB_VERSION = 2
        private const val TABLE = "telemetry_snapshots"
        private const val IDX_LOOKUP = "idx_telemetry_sym_tf_open_cap"
        private const val TABLE_CHART = "chart_indicator_snapshots"
        private const val IDX_CHART_LOOKUP = "idx_chart_snap_sym_tf_open"
        const val STALE_CAPTURE_LAG_MS = 10L * 60_000L
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE (
                observation_id TEXT NOT NULL PRIMARY KEY,
                symbol TEXT NOT NULL,
                timeframe TEXT NOT NULL,
                bar_open_time_ms INTEGER NOT NULL,
                bar_close_time_ms INTEGER NOT NULL,
                captured_at_ms INTEGER NOT NULL,
                capture_lag_ms INTEGER NOT NULL,
                schema_version INTEGER NOT NULL,
                source_name TEXT NOT NULL,
                availability TEXT NOT NULL,
                payload_json TEXT NOT NULL
            ) WITHOUT ROWID
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS $IDX_LOOKUP
            ON $TABLE (symbol, timeframe, bar_open_time_ms, captured_at_ms)
            """.trimIndent()
        )
        createChartSnapshotTable(db)
    }

    private fun createChartSnapshotTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_CHART (
                snapshot_id TEXT NOT NULL PRIMARY KEY,
                symbol TEXT NOT NULL,
                timeframe TEXT NOT NULL,
                bar_open_time_ms INTEGER NOT NULL,
                captured_at_ms INTEGER NOT NULL,
                is_closed INTEGER NOT NULL,
                payload_json TEXT NOT NULL
            ) WITHOUT ROWID
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS $IDX_CHART_LOOKUP
            ON $TABLE_CHART (symbol, timeframe, bar_open_time_ms)
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Non-destructive additive migration preserves existing imported Scanner rows.
        if (oldVersion < 2) {
            createChartSnapshotTable(db)
        }
    }

    /**
     * Inserts saved chart observations using `INSERT OR IGNORE` so repeated saves of
     * the exact same observation never duplicate, while distinct capture types or
     * methodologies remain preserved separately.
     * Returns `(insertedCount, duplicateCount)`.
     */
    suspend fun insertChartSnapshots(snapshots: List<SavedChartSnapshot>): Pair<Int, Int> =
        withContext(Dispatchers.IO) {
            if (snapshots.isEmpty()) return@withContext 0 to 0
            var inserted = 0
            var duplicates = 0
            val db = writableDatabase
            db.beginTransactionNonExclusive()
            try {
                val stmt = db.compileStatement(
                    """
                    INSERT OR IGNORE INTO $TABLE_CHART (
                        snapshot_id, symbol, timeframe, bar_open_time_ms,
                        captured_at_ms, is_closed, payload_json
                    ) VALUES (?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent()
                )
                for (snap in snapshots) {
                    val encoded = json.encodeToString(snap)
                    stmt.clearBindings()
                    stmt.bindString(1, snap.snapshotId)
                    stmt.bindString(2, snap.symbol)
                    stmt.bindString(3, snap.timeframe.apiValue)
                    stmt.bindLong(4, snap.barOpenTimeMs)
                    stmt.bindLong(5, snap.capturedAtMs)
                    stmt.bindLong(6, if (snap.isClosed) 1L else 0L)
                    stmt.bindString(7, encoded)
                    val rowId = stmt.executeInsert()
                    if (rowId == -1L) duplicates++ else inserted++
                }
                stmt.close()
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            inserted to duplicates
        }

    suspend fun listChartSnapshots(
        symbol: String? = null,
        timeframe: Timeframe? = null,
        startOpenMs: Long? = null,
        endOpenMs: Long? = null,
        limit: Int = 300
    ): List<SavedChartSnapshot> = withContext(Dispatchers.IO) {
        val clauses = ArrayList<String>(4)
        val args = ArrayList<String>(5)
        if (!symbol.isNullOrBlank()) {
            clauses.add("symbol = ?")
            args.add(symbol.trim().uppercase())
        }
        if (timeframe != null) {
            clauses.add("timeframe = ?")
            args.add(timeframe.apiValue)
        }
        if (startOpenMs != null) {
            clauses.add("bar_open_time_ms >= ?")
            args.add(startOpenMs.toString())
        }
        if (endOpenMs != null) {
            clauses.add("bar_open_time_ms <= ?")
            args.add(endOpenMs.toString())
        }
        val where = if (clauses.isEmpty()) "" else "WHERE " + clauses.joinToString(" AND ")
        val safeLimit = limit.coerceIn(1, 2_000)
        args.add(safeLimit.toString())

        val rows = ArrayList<SavedChartSnapshot>()
        readableDatabase.rawQuery(
            """
            SELECT payload_json FROM $TABLE_CHART
            $where
            ORDER BY bar_open_time_ms DESC, captured_at_ms DESC
            LIMIT ?
            """.trimIndent(),
            args.toTypedArray()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                runCatching { json.decodeFromString<SavedChartSnapshot>(cursor.getString(0)) }
                    .getOrNull()?.let(rows::add)
            }
        }
        rows.reverse()
        rows
    }

    suspend fun countChartSnapshots(): Int = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM $TABLE_CHART", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    suspend fun deleteChartSnapshot(snapshotId: String): Boolean = withContext(Dispatchers.IO) {
        writableDatabase.delete(TABLE_CHART, "snapshot_id = ?", arrayOf(snapshotId)) > 0
    }

    /**
     * Inserts a batch of snapshots using `INSERT OR IGNORE`.
     * Returns `(insertedCount, duplicateCount)`.
     */
    suspend fun insertBatch(snapshots: List<TelemetrySnapshot>): Pair<Int, Int> =
        withContext(Dispatchers.IO) {
            if (snapshots.isEmpty()) return@withContext 0 to 0
            var inserted = 0
            var duplicates = 0
            val db = writableDatabase
            db.beginTransactionNonExclusive()
            try {
                val stmt = db.compileStatement(
                    """
                    INSERT OR IGNORE INTO $TABLE (
                        observation_id, symbol, timeframe,
                        bar_open_time_ms, bar_close_time_ms, captured_at_ms, capture_lag_ms,
                        schema_version, source_name, availability, payload_json
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent()
                )
                for (snap in snapshots) {
                    val encoded = json.encodeToString(snap)
                    stmt.clearBindings()
                    stmt.bindString(1, snap.observationId)
                    stmt.bindString(2, snap.symbol)
                    stmt.bindString(3, snap.timeframe.apiValue)
                    stmt.bindLong(4, snap.barOpenTimeMs)
                    stmt.bindLong(5, snap.barCloseTimeMs)
                    stmt.bindLong(6, snap.capturedAtMs)
                    stmt.bindLong(7, snap.captureLagMs)
                    stmt.bindLong(8, snap.schemaVersion.toLong())
                    stmt.bindString(9, snap.sourceName)
                    stmt.bindString(10, snap.availability.name)
                    stmt.bindString(11, encoded)
                    val rowId = stmt.executeInsert()
                    if (rowId == -1L) duplicates++ else inserted++
                }
                stmt.close()
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            inserted to duplicates
        }

    suspend fun countAll(): Int = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM $TABLE", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    suspend fun queryForCandle(
        symbol: String,
        timeframe: Timeframe,
        barOpenTimeMs: Long
    ): List<TelemetrySnapshot> = withContext(Dispatchers.IO) {
        val safeSym = symbol.trim().uppercase()
        val rows = ArrayList<TelemetrySnapshot>()
        readableDatabase.rawQuery(
            """
            SELECT payload_json FROM $TABLE
            WHERE symbol = ? AND timeframe = ? AND bar_open_time_ms = ?
            ORDER BY captured_at_ms ASC
            """.trimIndent(),
            arrayOf(safeSym, timeframe.apiValue, barOpenTimeMs.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                runCatching { json.decodeFromString<TelemetrySnapshot>(cursor.getString(0)) }
                    .getOrNull()?.let(rows::add)
            }
        }
        rows
    }

    suspend fun listHistory(
        symbol: String? = null,
        timeframe: Timeframe? = null,
        startOpenMs: Long? = null,
        endOpenMs: Long? = null,
        limit: Int = 300
    ): List<TelemetrySnapshot> = withContext(Dispatchers.IO) {
        val clauses = ArrayList<String>(4)
        val args = ArrayList<String>(5)
        if (!symbol.isNullOrBlank()) {
            clauses.add("symbol = ?")
            args.add(symbol.trim().uppercase())
        }
        if (timeframe != null) {
            clauses.add("timeframe = ?")
            args.add(timeframe.apiValue)
        }
        if (startOpenMs != null) {
            clauses.add("bar_open_time_ms >= ?")
            args.add(startOpenMs.toString())
        }
        if (endOpenMs != null) {
            clauses.add("bar_open_time_ms <= ?")
            args.add(endOpenMs.toString())
        }
        val where = if (clauses.isEmpty()) "" else "WHERE " + clauses.joinToString(" AND ")
        val safeLimit = limit.coerceIn(1, 2_000)
        args.add(safeLimit.toString())

        val rows = ArrayList<TelemetrySnapshot>()
        readableDatabase.rawQuery(
            """
            SELECT payload_json FROM $TABLE
            $where
            ORDER BY bar_open_time_ms DESC, captured_at_ms DESC
            LIMIT ?
            """.trimIndent(),
            args.toTypedArray()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                runCatching { json.decodeFromString<TelemetrySnapshot>(cursor.getString(0)) }
                    .getOrNull()?.let(rows::add)
            }
        }
        rows.reverse() // chronological ascending order for inspection
        rows
    }

    suspend fun deleteAll(): Int = withContext(Dispatchers.IO) {
        writableDatabase.delete(TABLE, null, null)
    }

    /**
     * Resolves chart-to-telemetry alignment honestly following causal timing rules:
     * - `CANDLE`: exact `(symbol, timeframe, openTimeMs)` lookup; marks STALE if lag exceeds threshold.
     * - `RANGE`: chronological observations inside `[startTimestampMs, endTimestampMs]`, preserving gaps.
     * - `PRICE`: treated strictly as a price anchor; only looks up telemetry if `referenceTimestampMs` exists.
     */
    suspend fun resolveAlignment(
        selection: ChartSelection,
        indicatorSnapshot: IndicatorBarSnapshot?
    ): TelemetryAlignmentResult = when (selection) {
        is ChartSelection.CandleSelection -> {
            val snaps = queryForCandle(selection.symbol, selection.timeframe, selection.openTimeMs)
            val availability = resolveAvailability(snaps, hasGaps = false)
            val msg = when {
                snaps.isEmpty() && indicatorSnapshot != null && !indicatorSnapshot.isEmpty ->
                    "No imported Scanner telemetry for this candle; DMIATRL indicator values available."
                snaps.isEmpty() ->
                    "No imported Scanner telemetry matches ${selection.symbol} ${selection.timeframe.label} at this candle."
                availability == TelemetryAvailability.STALE ->
                    "${snaps.size} capture(s) found — high capture lag (>${STALE_CAPTURE_LAG_MS / 60_000L}m after bar close)."
                availability == TelemetryAvailability.PARTIAL ->
                    "${snaps.size} capture(s) found with missing required field(s)."
                else ->
                    "${snaps.size} capture(s) matched exact candle bar. Capture-time values reflect snapshot time, not candle open."
            }
            TelemetryAlignmentResult(
                availability = availability,
                snapshots = snaps,
                indicatorSnapshot = indicatorSnapshot,
                message = msg
            )
        }

        is ChartSelection.RangeSelection -> {
            val snaps = listHistory(
                symbol = selection.symbol,
                timeframe = selection.timeframe,
                startOpenMs = selection.startTimestampMs,
                endOpenMs = selection.endTimestampMs,
                limit = 1_000
            )
            val availability = resolveAvailability(snaps, hasGaps = selection.hasGaps)
            val msg = when {
                snaps.isEmpty() ->
                    "No imported Scanner telemetry inside selected ${selection.barCount}-bar range."
                selection.hasGaps ->
                    "${snaps.size} observation(s) in range (${selection.gapCount} chart gap(s) preserved, not interpolated)."
                else ->
                    "${snaps.size} chronological observation(s) matched inside selected range."
            }
            TelemetryAlignmentResult(
                availability = availability,
                snapshots = snaps,
                indicatorSnapshot = null,
                message = msg,
                hasGaps = selection.hasGaps,
                gapCount = selection.gapCount
            )
        }

        is ChartSelection.PriceSelection -> {
            val refMs = selection.referenceTimestampMs
            if (refMs == null) {
                TelemetryAlignmentResult(
                    availability = TelemetryAvailability.NO_DATA,
                    snapshots = emptyList(),
                    indicatorSnapshot = null,
                    message = "Price line is a price anchor only (no candle timestamp attached). Select a candle or range to look up telemetry.",
                    isPriceOnlyWithoutAnchor = true
                )
            } else {
                val snaps = queryForCandle(selection.symbol, selection.timeframe, refMs)
                val availability = resolveAvailability(snaps, hasGaps = false)
                TelemetryAlignmentResult(
                    availability = availability,
                    snapshots = snaps,
                    indicatorSnapshot = indicatorSnapshot,
                    message = if (snaps.isEmpty()) {
                        "Price anchor references a candle with no imported Scanner telemetry."
                    } else {
                        "Explicit lookup at referenced candle timestamp (${snaps.size} capture(s)). Price line itself is not a telemetry snapshot."
                    }
                )
            }
        }
    }

    private fun resolveAvailability(
        snaps: List<TelemetrySnapshot>,
        hasGaps: Boolean
    ): TelemetryAvailability {
        if (snaps.isEmpty()) return TelemetryAvailability.NO_DATA
        if (snaps.any { it.captureLagMs > STALE_CAPTURE_LAG_MS }) return TelemetryAvailability.STALE
        if (hasGaps || snaps.any { it.availability == TelemetryAvailability.PARTIAL }) {
            return TelemetryAvailability.PARTIAL
        }
        return TelemetryAvailability.AVAILABLE
    }
}
