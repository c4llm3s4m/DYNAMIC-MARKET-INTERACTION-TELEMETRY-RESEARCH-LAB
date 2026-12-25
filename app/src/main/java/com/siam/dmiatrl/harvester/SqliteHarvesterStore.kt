package com.siam.dmiatrl.harvester

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.rule.RuleDirection
import com.siam.dmiatrl.telemetry.ObservationSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStream
import java.io.OutputStreamWriter

/**
 * WAL-mode SQLite store with **strictly isolated tables** for:
 * - `harvest_sessions`
 * - `rule_triggered_events` (NEVER pruned by independent harvest retention)
 * - `independent_harvest_obs` (retention-pruned independently; never touches Scanner imports or rule events)
 */
class SqliteHarvesterStore(private val context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    companion object {
        private const val DB_NAME = "dmiatrl_harvester.db"
        private const val DB_VERSION = 2
        private const val TABLE_SESSIONS = "harvest_sessions"
        private const val TABLE_RULE_EVENTS = "rule_triggered_events"
        private const val TABLE_INDEPENDENT = "independent_harvest_obs"
        private const val TABLE_OUTCOMES = "tracked_outcomes"
        private const val TABLE_OUTCOME_POINTS = "outcome_scan_points"
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_SESSIONS (
                session_id TEXT NOT NULL PRIMARY KEY,
                mode TEXT NOT NULL,
                status TEXT NOT NULL,
                updated_at_ms INTEGER NOT NULL,
                payload_json TEXT NOT NULL
            ) WITHOUT ROWID
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_RULE_EVENTS (
                event_id TEXT NOT NULL PRIMARY KEY,
                rule_id TEXT,
                rule_revision INTEGER,
                direction TEXT,
                source_type TEXT NOT NULL,
                symbol TEXT NOT NULL,
                timeframe TEXT NOT NULL,
                trigger_ts_ms INTEGER NOT NULL,
                recording_status TEXT NOT NULL,
                payload_json TEXT NOT NULL
            ) WITHOUT ROWID
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_re_sym_tf_ts ON $TABLE_RULE_EVENTS (symbol, timeframe, trigger_ts_ms)"
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_INDEPENDENT (
                event_id TEXT NOT NULL PRIMARY KEY,
                symbol TEXT NOT NULL,
                timeframe TEXT NOT NULL,
                trigger_ts_ms INTEGER NOT NULL,
                recording_status TEXT NOT NULL,
                payload_json TEXT NOT NULL
            ) WITHOUT ROWID
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_ih_sym_tf_ts ON $TABLE_INDEPENDENT (symbol, timeframe, trigger_ts_ms)"
        )
        createOutcomeTables(db)
    }

    private fun createOutcomeTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_OUTCOMES (
                outcome_id TEXT NOT NULL PRIMARY KEY,
                rule_id TEXT NOT NULL,
                symbol TEXT NOT NULL,
                status TEXT NOT NULL,
                triggered_at_ms INTEGER NOT NULL,
                expires_at_ms INTEGER NOT NULL,
                payload_json TEXT NOT NULL
            ) WITHOUT ROWID
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_out_status_ts ON $TABLE_OUTCOMES (status, triggered_at_ms)"
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_OUTCOME_POINTS (
                outcome_id TEXT NOT NULL,
                step_offset INTEGER NOT NULL,
                timestamp_ms INTEGER NOT NULL,
                payload_json TEXT NOT NULL,
                PRIMARY KEY (outcome_id, step_offset)
            ) WITHOUT ROWID
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
        createOutcomeTables(db)
    }

    /**
     * Marks any orphaned `RUNNING` sessions and `COLLECTING_POST` recordings as `INTERRUPTED`
     * after app restart or process death.
     */
    suspend fun recoverInterruptedOnStartup(nowMs: Long = System.currentTimeMillis()): Int =
        withContext(Dispatchers.IO) {
            var count = 0
            val db = writableDatabase
            val sessions = ArrayList<HarvestSessionState>()
            db.rawQuery(
                "SELECT payload_json FROM $TABLE_SESSIONS WHERE status = ?",
                arrayOf(HarvestSessionStatus.RUNNING.name)
            ).use { c ->
                while (c.moveToNext()) {
                    runCatching { json.decodeFromString<HarvestSessionState>(c.getString(0)) }
                        .getOrNull()?.let(sessions::add)
                }
            }
            for (s in sessions) {
                val fixed = s.copy(
                    status = HarvestSessionStatus.INTERRUPTED,
                    updatedAtMs = nowMs,
                    interruptedReason = "App process stopped before session ended"
                )
                upsertSession(fixed)
                count++
            }
            // Mark incomplete post-trigger recordings as INTERRUPTED
            val events = ArrayList<RecordedTelemetryEvent>()
            db.rawQuery(
                "SELECT payload_json FROM $TABLE_RULE_EVENTS WHERE recording_status = ?",
                arrayOf(RecordingStatus.COLLECTING_POST.name)
            ).use { c ->
                while (c.moveToNext()) {
                    runCatching { json.decodeFromString<RecordedTelemetryEvent>(c.getString(0)) }
                        .getOrNull()?.let(events::add)
                }
            }
            for (e in events) {
                upsertRuleEvent(e.copy(recordingStatus = RecordingStatus.INTERRUPTED))
            }
            // Mark orphaned PENDING outcomes honestly as INTERRUPTED without losing partial scan points.
            val pendingOutcomes = ArrayList<TrackedOutcome>()
            db.rawQuery(
                "SELECT payload_json FROM $TABLE_OUTCOMES WHERE status = ?",
                arrayOf(OutcomeStatus.PENDING.name)
            ).use { c ->
                while (c.moveToNext()) {
                    runCatching { json.decodeFromString<TrackedOutcome>(c.getString(0)) }
                        .getOrNull()?.let(pendingOutcomes::add)
                }
            }
            for (o in pendingOutcomes) {
                upsertOutcomeHeader(
                    o.copy(
                        status = OutcomeStatus.INTERRUPTED,
                        resolvedAtMs = nowMs,
                        exitPrice = o.currentPrice
                    )
                )
            }
            count
        }

    suspend fun upsertSession(session: HarvestSessionState) = withContext(Dispatchers.IO) {
        val stmt = writableDatabase.compileStatement(
            "INSERT OR REPLACE INTO $TABLE_SESSIONS (session_id, mode, status, updated_at_ms, payload_json) VALUES (?, ?, ?, ?, ?)"
        )
        stmt.bindString(1, session.sessionId)
        stmt.bindString(2, session.mode.name)
        stmt.bindString(3, session.status.name)
        stmt.bindLong(4, session.updatedAtMs)
        stmt.bindString(5, json.encodeToString(session))
        stmt.executeInsert()
        stmt.close()
    }

    suspend fun listSessions(): List<HarvestSessionState> = withContext(Dispatchers.IO) {
        val out = ArrayList<HarvestSessionState>()
        readableDatabase.rawQuery(
            "SELECT payload_json FROM $TABLE_SESSIONS ORDER BY updated_at_ms DESC LIMIT 50",
            null
        ).use { c ->
            while (c.moveToNext()) {
                runCatching { json.decodeFromString<HarvestSessionState>(c.getString(0)) }
                    .getOrNull()?.let(out::add)
            }
        }
        out
    }

    suspend fun upsertRuleEvent(event: RecordedTelemetryEvent) = withContext(Dispatchers.IO) {
        val stmt = writableDatabase.compileStatement(
            """
            INSERT OR REPLACE INTO $TABLE_RULE_EVENTS (
                event_id, rule_id, rule_revision, direction, source_type,
                symbol, timeframe, trigger_ts_ms, recording_status, payload_json
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent()
        )
        stmt.bindString(1, event.eventId)
        if (event.ruleId != null) stmt.bindString(2, event.ruleId) else stmt.bindNull(2)
        if (event.ruleRevision != null) stmt.bindLong(3, event.ruleRevision.toLong()) else stmt.bindNull(3)
        if (event.direction != null) stmt.bindString(4, event.direction.name) else stmt.bindNull(4)
        stmt.bindString(5, event.sourceType.name)
        stmt.bindString(6, event.symbol)
        stmt.bindString(7, event.timeframe.apiValue)
        stmt.bindLong(8, event.triggerTimestampMs)
        stmt.bindString(9, event.recordingStatus.name)
        stmt.bindString(10, json.encodeToString(event))
        stmt.executeInsert()
        stmt.close()
    }

    suspend fun upsertIndependentObs(event: RecordedTelemetryEvent) = withContext(Dispatchers.IO) {
        val stmt = writableDatabase.compileStatement(
            """
            INSERT OR IGNORE INTO $TABLE_INDEPENDENT (
                event_id, symbol, timeframe, trigger_ts_ms, recording_status, payload_json
            ) VALUES (?, ?, ?, ?, ?, ?)
            """.trimIndent()
        )
        stmt.bindString(1, event.eventId)
        stmt.bindString(2, event.symbol)
        stmt.bindString(3, event.timeframe.apiValue)
        stmt.bindLong(4, event.triggerTimestampMs)
        stmt.bindString(5, event.recordingStatus.name)
        stmt.bindString(6, json.encodeToString(event))
        stmt.executeInsert()
        stmt.close()
    }

    suspend fun listRuleEvents(
        symbol: String? = null,
        timeframe: Timeframe? = null,
        ruleId: String? = null,
        direction: RuleDirection? = null,
        sourceType: ObservationSourceType? = null,
        recordingStatus: RecordingStatus? = null,
        startMs: Long? = null,
        endMs: Long? = null,
        limit: Int = 250
    ): List<RecordedTelemetryEvent> = withContext(Dispatchers.IO) {
        val clauses = ArrayList<String>()
        val args = ArrayList<String>()
        if (!symbol.isNullOrBlank()) { clauses.add("symbol = ?"); args.add(symbol.trim().uppercase()) }
        if (timeframe != null) { clauses.add("timeframe = ?"); args.add(timeframe.apiValue) }
        if (!ruleId.isNullOrBlank()) { clauses.add("rule_id = ?"); args.add(ruleId) }
        if (direction != null) { clauses.add("direction = ?"); args.add(direction.name) }
        if (sourceType != null) { clauses.add("source_type = ?"); args.add(sourceType.name) }
        if (recordingStatus != null) { clauses.add("recording_status = ?"); args.add(recordingStatus.name) }
        if (startMs != null) { clauses.add("trigger_ts_ms >= ?"); args.add(startMs.toString()) }
        if (endMs != null) { clauses.add("trigger_ts_ms <= ?"); args.add(endMs.toString()) }
        val where = if (clauses.isEmpty()) "" else "WHERE " + clauses.joinToString(" AND ")
        args.add(limit.coerceIn(1, 1_000).toString())
        val out = ArrayList<RecordedTelemetryEvent>()
        readableDatabase.rawQuery(
            "SELECT payload_json FROM $TABLE_RULE_EVENTS $where ORDER BY trigger_ts_ms DESC LIMIT ?",
            args.toTypedArray()
        ).use { c ->
            while (c.moveToNext()) {
                runCatching { json.decodeFromString<RecordedTelemetryEvent>(c.getString(0)) }
                    .getOrNull()?.let(out::add)
            }
        }
        out
    }

    suspend fun listIndependentObs(
        symbol: String? = null,
        timeframe: Timeframe? = null,
        startMs: Long? = null,
        endMs: Long? = null,
        limit: Int = 250
    ): List<RecordedTelemetryEvent> = withContext(Dispatchers.IO) {
        val clauses = ArrayList<String>()
        val args = ArrayList<String>()
        if (!symbol.isNullOrBlank()) { clauses.add("symbol = ?"); args.add(symbol.trim().uppercase()) }
        if (timeframe != null) { clauses.add("timeframe = ?"); args.add(timeframe.apiValue) }
        if (startMs != null) { clauses.add("trigger_ts_ms >= ?"); args.add(startMs.toString()) }
        if (endMs != null) { clauses.add("trigger_ts_ms <= ?"); args.add(endMs.toString()) }
        val where = if (clauses.isEmpty()) "" else "WHERE " + clauses.joinToString(" AND ")
        args.add(limit.coerceIn(1, 1_000).toString())
        val out = ArrayList<RecordedTelemetryEvent>()
        readableDatabase.rawQuery(
            "SELECT payload_json FROM $TABLE_INDEPENDENT $where ORDER BY trigger_ts_ms DESC LIMIT ?",
            args.toTypedArray()
        ).use { c ->
            while (c.moveToNext()) {
                runCatching { json.decodeFromString<RecordedTelemetryEvent>(c.getString(0)) }
                    .getOrNull()?.let(out::add)
            }
        }
        out
    }

    suspend fun getStorageStats(): HarvesterStorageStats = withContext(Dispatchers.IO) {
        val reCnt = readableDatabase.rawQuery("SELECT COUNT(*) FROM $TABLE_RULE_EVENTS", null)
            .use { if (it.moveToFirst()) it.getInt(0) else 0 }
        val ihCnt = readableDatabase.rawQuery("SELECT COUNT(*) FROM $TABLE_INDEPENDENT", null)
            .use { if (it.moveToFirst()) it.getInt(0) else 0 }
        val sCnt = readableDatabase.rawQuery("SELECT COUNT(*) FROM $TABLE_SESSIONS", null)
            .use { if (it.moveToFirst()) it.getInt(0) else 0 }
        val dbFile: File = context.getDatabasePath(DB_NAME)
        val usable = dbFile.parentFile?.usableSpace ?: Long.MAX_VALUE
        HarvesterStorageStats(
            ruleEventCount = reCnt,
            independentObsCount = ihCnt,
            sessionCount = sCnt,
            dbSizeBytes = if (dbFile.exists()) dbFile.length() else 0L,
            usableSpaceBytes = usable
        )
    }

    sealed interface AppendResult {
        data object Written : AppendResult
        data class DiskLow(val usableMb: Long, val requiredMb: Long) : AppendResult
    }

    /**
     * Checks free disk space BEFORE writing to `independent_harvest_obs`.
     * Never blocks or drops `rule_triggered_events`.
     */
    suspend fun upsertIndependentObsGuarded(
        event: RecordedTelemetryEvent,
        minFreeSpaceMb: Long = HarvestSessionConfig.DEFAULT_MIN_FREE_SPACE_MB
    ): AppendResult = withContext(Dispatchers.IO) {
        val dbFile: File = context.getDatabasePath(DB_NAME)
        val usableBytes = dbFile.parentFile?.usableSpace ?: Long.MAX_VALUE
        val requiredBytes = minFreeSpaceMb.coerceAtLeast(50L) * 1_048_576L
        if (usableBytes < requiredBytes) {
            return@withContext AppendResult.DiskLow(
                usableMb = usableBytes / 1_048_576L,
                requiredMb = minFreeSpaceMb
            )
        }
        upsertIndependentObs(event)
        AppendResult.Written
    }

    /**
     * Retention pruning STRICTLY targets `independent_harvest_obs` — never touches
     * `rule_triggered_events`, `dmiatrl_rules.db`, or `dmiatrl_telemetry.db`.
     * Runs a non-blocking `PRAGMA wal_checkpoint(PASSIVE)` (avoids blocking exclusive `VACUUM`).
     */
    suspend fun pruneIndependentOlderThan(cutoffMs: Long): Int = withContext(Dispatchers.IO) {
        val deleted = writableDatabase.delete(TABLE_INDEPENDENT, "trigger_ts_ms < ?", arrayOf(cutoffMs.toString()))
        if (deleted > 0) {
            runCatching { writableDatabase.rawQuery("PRAGMA wal_checkpoint(PASSIVE)", null).close() }
        }
        deleted
    }

    /** Streaming RFC-4180 CSV export strictly for **ML Harvest** (`independent_harvest_obs`). */
    suspend fun exportMlHarvestCsv(out: OutputStream): Int = withContext(Dispatchers.IO) {
        exportTableCsv(out, listOf(TABLE_INDEPENDENT))
    }

    /** Streaming JSON export strictly for **ML Harvest** (`independent_harvest_obs`). */
    suspend fun exportMlHarvestJson(out: OutputStream): Int = withContext(Dispatchers.IO) {
        exportTableJson(out, listOf(TABLE_INDEPENDENT), arrayKey = "mlHarvestObservations")
    }

    /** Streaming RFC-4180 CSV export with schemaVersion & SHA-256 headerFingerprint. */
    suspend fun exportEventsCsv(out: OutputStream): Int = withContext(Dispatchers.IO) {
        exportTableCsv(out, listOf(TABLE_RULE_EVENTS, TABLE_INDEPENDENT))
    }

    /** Streaming JSON export wrapped with `exportSchemaVersion` and `headerFingerprint`. */
    suspend fun exportEventsJson(out: OutputStream): Int = withContext(Dispatchers.IO) {
        exportTableJson(out, listOf(TABLE_RULE_EVENTS, TABLE_INDEPENDENT), arrayKey = "events")
    }

    private fun exportTableCsv(out: OutputStream, tables: List<String>): Int {
        var rows = 0
        BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8)).use { w ->
            w.write(ExportSchemaMetadata.EXPORT_COLUMNS.joinToString(",") { it.first })
            w.write("\n")
            for (table in tables) {
                readableDatabase.rawQuery(
                    "SELECT payload_json FROM $table ORDER BY trigger_ts_ms ASC",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        val rawJson = c.getString(0)
                        val e = runCatching { json.decodeFromString<RecordedTelemetryEvent>(rawJson) }.getOrNull() ?: continue
                        w.write(
                            listOf(
                                ExportSchemaMetadata.EXPORT_SCHEMA_VERSION.toString(),
                                ExportSchemaMetadata.HEADER_FINGERPRINT,
                                e.eventId,
                                e.sourceType.label,
                                e.ruleId.orEmpty(),
                                ExportSchemaMetadata.formatCsvInt(e.ruleRevision),
                                e.direction?.label.orEmpty(),
                                e.symbol,
                                e.timeframe.apiValue,
                                ExportSchemaMetadata.formatCsvLong(e.triggerTimestampMs),
                                ExportSchemaMetadata.formatCsvLong(e.capturedAtMs),
                                ExportSchemaMetadata.formatCsvLong(e.barOpenTimeMs),
                                ExportSchemaMetadata.formatCsvLong(e.barCloseTimeMs),
                                e.isClosedBar.toString(),
                                ExportSchemaMetadata.formatCsvDouble(e.barElapsedRatio),
                                e.configTag,
                                e.availability.label,
                                e.recordingStatus.label,
                                e.missingFields.joinToString("|"),
                                rawJson
                            ).joinToString(",") { ExportSchemaMetadata.csvEscape(it) }
                        )
                        w.write("\n")
                        rows++
                    }
                }
            }
            w.flush()
        }
        return rows
    }

    private fun exportTableJson(out: OutputStream, tables: List<String>, arrayKey: String): Int {
        var rows = 0
        BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8)).use { w ->
            w.write("{\n")
            w.write("  \"exportSchemaVersion\": ${ExportSchemaMetadata.EXPORT_SCHEMA_VERSION},\n")
            w.write("  \"headerFingerprint\": \"${ExportSchemaMetadata.HEADER_FINGERPRINT}\",\n")
            w.write("  \"$arrayKey\": [\n")
            for (table in tables) {
                readableDatabase.rawQuery(
                    "SELECT payload_json FROM $table ORDER BY trigger_ts_ms ASC",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        val rawJson = c.getString(0)
                        if (rows > 0) w.write(",\n")
                        w.write("    ")
                        w.write(rawJson)
                        rows++
                    }
                }
            }
            w.write("\n  ]\n}\n")
            w.flush()
        }
        return rows
    }

    // ==================== FORWARD OUTCOME TRACKER (ISOLATED TABLES) ====================

    suspend fun upsertOutcomeHeader(outcome: TrackedOutcome) = withContext(Dispatchers.IO) {
        val headerOnly = outcome.copy(scanPoints = emptyList())
        val stmt = writableDatabase.compileStatement(
            "INSERT OR REPLACE INTO $TABLE_OUTCOMES (outcome_id, rule_id, symbol, status, triggered_at_ms, expires_at_ms, payload_json) VALUES (?, ?, ?, ?, ?, ?, ?)"
        )
        stmt.bindString(1, outcome.outcomeId)
        stmt.bindString(2, outcome.ruleId)
        stmt.bindString(3, outcome.symbol)
        stmt.bindString(4, outcome.status.name)
        stmt.bindLong(5, outcome.triggeredAtMs)
        stmt.bindLong(6, outcome.expiresAtMs)
        stmt.bindString(7, json.encodeToString(headerOnly))
        stmt.executeInsert()
        stmt.close()
    }

    suspend fun upsertOutcomeScanPoint(pt: OutcomeScanPoint) = withContext(Dispatchers.IO) {
        val stmt = writableDatabase.compileStatement(
            "INSERT OR REPLACE INTO $TABLE_OUTCOME_POINTS (outcome_id, step_offset, timestamp_ms, payload_json) VALUES (?, ?, ?, ?)"
        )
        stmt.bindString(1, pt.outcomeId)
        stmt.bindLong(2, pt.stepOffset.toLong())
        stmt.bindLong(3, pt.timestampMs)
        stmt.bindString(4, json.encodeToString(pt))
        stmt.executeInsert()
        stmt.close()
    }

    suspend fun listOutcomes(
        status: OutcomeStatus? = null,
        symbolQuery: String? = null,
        limit: Int = 200
    ): List<TrackedOutcome> = withContext(Dispatchers.IO) {
        val clauses = ArrayList<String>()
        val args = ArrayList<String>()
        if (status != null) { clauses.add("status = ?"); args.add(status.name) }
        if (!symbolQuery.isNullOrBlank()) {
            clauses.add("symbol LIKE ?")
            args.add("%${symbolQuery.trim().uppercase()}%")
        }
        val where = if (clauses.isEmpty()) "" else "WHERE " + clauses.joinToString(" AND ")
        args.add(limit.coerceIn(1, 500).toString())
        val headers = ArrayList<TrackedOutcome>()
        readableDatabase.rawQuery(
            "SELECT payload_json FROM $TABLE_OUTCOMES $where ORDER BY triggered_at_ms DESC LIMIT ?",
            args.toTypedArray()
        ).use { c ->
            while (c.moveToNext()) {
                runCatching { json.decodeFromString<TrackedOutcome>(c.getString(0)) }
                    .getOrNull()?.let(headers::add)
            }
        }
        if (headers.isEmpty()) return@withContext emptyList()
        headers.map { o ->
            val pts = ArrayList<OutcomeScanPoint>()
            readableDatabase.rawQuery(
                "SELECT payload_json FROM $TABLE_OUTCOME_POINTS WHERE outcome_id = ? ORDER BY step_offset ASC",
                arrayOf(o.outcomeId)
            ).use { pc ->
                while (pc.moveToNext()) {
                    runCatching { json.decodeFromString<OutcomeScanPoint>(pc.getString(0)) }
                        .getOrNull()?.let(pts::add)
                }
            }
            o.copy(scanPoints = pts)
        }
    }

    /**
     * Deletes ONLY `RESOLVED` and `INTERRUPTED` outcomes (and their scan points).
     * NEVER touches `PENDING` outcomes or `independent_harvest_obs`.
     */
    suspend fun clearResolvedAndInterruptedOutcomes(): Int = withContext(Dispatchers.IO) {
        val db = writableDatabase
        val ids = ArrayList<String>()
        db.rawQuery(
            "SELECT outcome_id FROM $TABLE_OUTCOMES WHERE status IN (?, ?)",
            arrayOf(OutcomeStatus.RESOLVED.name, OutcomeStatus.INTERRUPTED.name)
        ).use { c ->
            while (c.moveToNext()) ids.add(c.getString(0))
        }
        if (ids.isEmpty()) return@withContext 0
        db.beginTransactionNonExclusive()
        try {
            for (id in ids) {
                db.delete(TABLE_OUTCOME_POINTS, "outcome_id = ?", arrayOf(id))
                db.delete(TABLE_OUTCOMES, "outcome_id = ?", arrayOf(id))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        ids.size
    }

    suspend fun exportOutcomesCsv(out: OutputStream): Int = withContext(Dispatchers.IO) {
        val list = listOutcomes(limit = 500)
        BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8)).use { w ->
            OutcomeTrajectoryFormatter.writeCsvTo(list, w)
            w.flush()
        }
        list.size
    }

    /** Streaming JSON export of tracked outcome trajectories with schema metadata & provenance. */
    suspend fun exportTrajectoriesJson(out: OutputStream): Int = withContext(Dispatchers.IO) {
        var count = 0
        BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8)).use { w ->
            w.write("{\n")
            w.write("  \"exportSchemaVersion\": ${ExportSchemaMetadata.EXPORT_SCHEMA_VERSION},\n")
            w.write("  \"headerFingerprint\": \"${ExportSchemaMetadata.HEADER_FINGERPRINT}\",\n")
            w.write("  \"missingValueEncoding\": \"null_or_empty\",\n")
            w.write("  \"outcomes\": [\n")
            readableDatabase.rawQuery(
                "SELECT outcome_id, payload_json FROM $TABLE_OUTCOMES ORDER BY triggered_at_ms DESC LIMIT 500",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val outcomeId = c.getString(0)
                    val header = runCatching { json.decodeFromString<TrackedOutcome>(c.getString(1)) }.getOrNull() ?: continue
                    val pts = ArrayList<OutcomeScanPoint>()
                    readableDatabase.rawQuery(
                        "SELECT payload_json FROM $TABLE_OUTCOME_POINTS WHERE outcome_id = ? ORDER BY step_offset ASC",
                        arrayOf(outcomeId)
                    ).use { pc ->
                        while (pc.moveToNext()) {
                            runCatching { json.decodeFromString<OutcomeScanPoint>(pc.getString(0)) }
                                .getOrNull()?.let(pts::add)
                        }
                    }
                    if (count > 0) w.write(",\n")
                    w.write("    ")
                    w.write(json.encodeToString(header.copy(scanPoints = pts)))
                    count++
                }
            }
            w.write("\n  ]\n}\n")
            w.flush()
        }
        count
    }

    /** Streaming JSON export of a single recorded event trajectory (`t-N .. t0 .. t+N`). */
    suspend fun exportEventTrajectoryJson(event: RecordedTelemetryEvent, out: OutputStream): Int =
        withContext(Dispatchers.IO) {
            BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8)).use { w ->
                w.write("{\n")
                w.write("  \"exportSchemaVersion\": ${ExportSchemaMetadata.EXPORT_SCHEMA_VERSION},\n")
                w.write("  \"headerFingerprint\": \"${ExportSchemaMetadata.HEADER_FINGERPRINT}\",\n")
                w.write("  \"exportType\": \"EVENT_TRAJECTORY\",\n")
                w.write("  \"event\": ")
                w.write(json.encodeToString(event))
                w.write("\n}\n")
                w.flush()
            }
            event.preTriggerPoints.size + 1 + event.postTriggerPoints.size
        }
}
