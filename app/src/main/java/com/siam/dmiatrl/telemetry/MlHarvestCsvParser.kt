package com.siam.dmiatrl.telemetry

import com.siam.dmiatrl.data.model.Timeframe
import java.io.BufferedReader
import java.io.Reader
import java.security.MessageDigest

/**
 * Pure, streaming RFC-4180 CSV parser for PerpRadarScanner ML Harvest exports (`bars_*.csv`).
 *
 * Guarantees:
 * - Resolves every column strictly by **header name** (never by fixed index).
 * - Supports additive schema versions `1..4` (e.g. v2=185 cols, v3=186 cols, v4=187 cols).
 * - Preserves RFC-4180 quoting, escaped `""`, and embedded delimiters/newlines.
 * - Keeps missing/blank/`NaN`/`Infinity` values strictly absent (never coerced to `0.0`).
 * - Generates a deterministic SHA-256 `observationId` preserving distinct captures.
 */
object MlHarvestCsvParser {

    val SUPPORTED_SCHEMA_VERSIONS: Set<Int> = setOf(1, 2, 3, 4)

    private val REQUIRED_HEADER_COLUMNS = listOf(
        "schemaVersion",
        "symbol",
        "timeframe",
        "barOpenTimeMs",
        "barCloseTimeMs",
        "capturedAtMs"
    )

    sealed interface HeaderValidation {
        data class Valid(val columnIndex: Map<String, Int>, val columnCount: Int) : HeaderValidation
        data class Invalid(val reason: String) : HeaderValidation
    }

    sealed interface RowParseResult {
        data class Accepted(val snapshot: TelemetrySnapshot) : RowParseResult
        data class Rejected(val rowNumber: Int, val reason: String) : RowParseResult
    }

    data class StreamStats(
        val accepted: Int,
        val rejected: Int,
        val schemaVersions: Set<Int>,
        val errorSamples: List<String>
    )

    /**
     * Streams RFC-4180 logical CSV records one at a time without loading the file into memory.
     */
    fun streamCsvRecords(reader: Reader, onRecord: (List<String>) -> Unit) {
        val br = if (reader is BufferedReader) reader else BufferedReader(reader, 16 * 1024)
        val field = StringBuilder(64)
        val record = ArrayList<String>(192)
        var inQuotes = false
        var firstChar = true
        var pendingCr = false

        while (true) {
            val chInt = br.read()
            if (chInt == -1) {
                if (inQuotes) {
                    // Emit partial record so caller can report malformed row explicitly.
                    record.add(field.toString())
                    onRecord(record.toList())
                } else if (field.isNotEmpty() || record.isNotEmpty()) {
                    record.add(field.toString())
                    onRecord(record.toList())
                }
                break
            }
            val c = chInt.toChar()
            if (firstChar) {
                firstChar = false
                if (c == '\uFEFF') continue // strip UTF-8 BOM
            }
            if (pendingCr) {
                pendingCr = false
                if (c == '\n') continue
            }

            if (inQuotes) {
                if (c == '"') {
                    br.mark(1)
                    val next = br.read()
                    if (next == '"'.code) {
                        field.append('"')
                    } else {
                        inQuotes = false
                        if (next != -1) {
                            br.reset()
                        }
                    }
                } else {
                    field.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> {
                        record.add(field.toString())
                        field.setLength(0)
                    }
                    '\r' -> {
                        pendingCr = true
                        record.add(field.toString())
                        field.setLength(0)
                        if (record.size > 1 || record[0].isNotEmpty()) {
                            onRecord(record.toList())
                        }
                        record.clear()
                    }
                    '\n' -> {
                        record.add(field.toString())
                        field.setLength(0)
                        if (record.size > 1 || record[0].isNotEmpty()) {
                            onRecord(record.toList())
                        }
                        record.clear()
                    }
                    else -> field.append(c)
                }
            }
        }
    }

    fun validateHeader(headerColumns: List<String>): HeaderValidation {
        if (headerColumns.isEmpty()) {
            return HeaderValidation.Invalid("CSV file is empty (missing header row)")
        }
        val index = LinkedHashMap<String, Int>(headerColumns.size * 2)
        for (i in headerColumns.indices) {
            val col = headerColumns[i].trim()
            if (col.isNotEmpty() && !index.containsKey(col)) {
                index[col] = i
            }
        }
        val missing = REQUIRED_HEADER_COLUMNS.filter { !index.containsKey(it) }
        if (missing.isNotEmpty()) {
            return HeaderValidation.Invalid(
                "Incompatible CSV header: missing required column(s): ${missing.joinToString(", ")}"
            )
        }
        // Check that at least a few core Scanner telemetry columns exist so unrelated CSVs are rejected early.
        val hasCoreTelemetry = index.containsKey("confirmedStage") ||
            index.containsKey("structuralDirectionScore") ||
            index.containsKey("ofActiveRegime") ||
            index.containsKey("oiActiveRegime")
        if (!hasCoreTelemetry) {
            return HeaderValidation.Invalid(
                "Incompatible CSV header: no PerpRadarScanner telemetry columns found"
            )
        }
        return HeaderValidation.Valid(index, headerColumns.size)
    }

    fun parseRow(
        rowNumber: Int,
        columns: List<String>,
        headerIndex: Map<String, Int>,
        sourceName: String,
        sourceEntry: String? = null
    ): RowParseResult {
        fun raw(name: String): String? {
            val idx = headerIndex[name] ?: return null
            if (idx >= columns.size) return null
            val v = columns[idx].trim()
            return v.ifEmpty { null }
        }

        val schemaVersion = raw("schemaVersion")?.toIntOrNull()
            ?: return RowParseResult.Rejected(rowNumber, "Invalid or missing schemaVersion")
        if (schemaVersion !in SUPPORTED_SCHEMA_VERSIONS) {
            return RowParseResult.Rejected(
                rowNumber,
                "Unsupported schemaVersion=$schemaVersion (supported: ${SUPPORTED_SCHEMA_VERSIONS.sorted().joinToString(",")})"
            )
        }

        val symbol = raw("symbol")?.uppercase()
            ?: return RowParseResult.Rejected(rowNumber, "Missing symbol")
        val tfRaw = raw("timeframe")?.lowercase()
            ?: return RowParseResult.Rejected(rowNumber, "Missing timeframe")
        val timeframe = Timeframe.entries.firstOrNull { it.apiValue.equals(tfRaw, ignoreCase = true) }
            ?: return RowParseResult.Rejected(rowNumber, "Unsupported timeframe '$tfRaw'")

        val barOpenMs = raw("barOpenTimeMs")?.toLongOrNull()
            ?: return RowParseResult.Rejected(rowNumber, "Invalid barOpenTimeMs")
        val barCloseMs = raw("barCloseTimeMs")?.toLongOrNull()
            ?: return RowParseResult.Rejected(rowNumber, "Invalid barCloseTimeMs")
        val capturedAtMs = raw("capturedAtMs")?.toLongOrNull()
            ?: return RowParseResult.Rejected(rowNumber, "Invalid capturedAtMs")
        if (barOpenMs <= 0L || barCloseMs < barOpenMs || capturedAtMs <= 0L) {
            return RowParseResult.Rejected(rowNumber, "Non-positive or inverted timestamps")
        }

        val captureLagMs = raw("captureLagMs")?.toLongOrNull() ?: (capturedAtMs - barCloseMs)
        val numericValues = LinkedHashMap<String, Double>()
        val enumValues = LinkedHashMap<String, String>()
        val booleanValues = LinkedHashMap<String, Boolean>()
        val missingIds = LinkedHashSet<String>()

        for (def in TelemetryFieldCatalog.scannerCsvFields) {
            val colName = def.csvColumn ?: continue
            val text = raw(colName)
            if (text == null) {
                missingIds.add(def.id)
                continue
            }
            when (def.type) {
                TelemetryFieldType.NUMBER -> {
                    val d = parseFiniteDouble(text)
                    if (d != null) {
                        numericValues[def.id] = d
                    } else {
                        missingIds.add(def.id)
                    }
                }
                TelemetryFieldType.ENUM -> {
                    enumValues[def.id] = text
                }
                TelemetryFieldType.BOOLEAN -> {
                    val b = parseStrictBoolean(text)
                    if (b != null) {
                        booleanValues[def.id] = b
                    } else {
                        missingIds.add(def.id)
                    }
                }
            }
        }

        // Parse pipe-separated warningFlags and derive verified flag booleans.
        val warningFlagsRaw = raw("warningFlags")
        val warningFlags: Set<String> = if (warningFlagsRaw != null) {
            warningFlagsRaw.split('|').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        } else {
            emptySet()
        }
        if (headerIndex.containsKey("warningFlags")) {
            booleanValues["scanner.flag.LONG_TRAP"] = "LONG_TRAP" in warningFlags
            booleanValues["scanner.flag.SQUEEZE_RISK"] = "SQUEEZE_RISK" in warningFlags
            booleanValues["scanner.flag.LOW_TRADEABILITY"] = "LOW_TRADEABILITY" in warningFlags
        } else {
            missingIds.add("scanner.flag.LONG_TRAP")
            missingIds.add("scanner.flag.SQUEEZE_RISK")
            missingIds.add("scanner.flag.LOW_TRADEABILITY")
        }

        val consensus = enumValues["scanner.consensusState"]
        val ofRegime = enumValues["scanner.ofActiveRegime"]
        if (consensus != null || ofRegime != null) {
            booleanValues["scanner.derived.SHORT_TRAP"] =
                consensus == "SHORT TRAP" || ofRegime == "SHORT TRAP"
        } else {
            missingIds.add("scanner.derived.SHORT_TRAP")
        }

        val hasAnyMissing = missingIds.any { id ->
            val def = TelemetryFieldCatalog.findById(id)
            def != null && !def.nullable
        }
        val availability = when {
            numericValues.isEmpty() && enumValues.isEmpty() -> TelemetryAvailability.NO_DATA
            hasAnyMissing -> TelemetryAvailability.PARTIAL
            else -> TelemetryAvailability.AVAILABLE
        }

        val obsId = computeObservationId(
            symbol = symbol,
            timeframeApi = timeframe.apiValue,
            barOpenMs = barOpenMs,
            barCloseMs = barCloseMs,
            capturedAtMs = capturedAtMs,
            sourceFile = sourceEntry ?: sourceName
        )

        return RowParseResult.Accepted(
            TelemetrySnapshot(
                observationId = obsId,
                symbol = symbol,
                timeframe = timeframe,
                barOpenTimeMs = barOpenMs,
                barCloseTimeMs = barCloseMs,
                capturedAtMs = capturedAtMs,
                captureLagMs = captureLagMs,
                schemaVersion = schemaVersion,
                calculatorTag = TelemetryFieldCatalog.SCANNER_METHODOLOGY_V5,
                sourceName = sourceName,
                sourceEntry = sourceEntry,
                isWarmupComplete = raw("isWarmupComplete")?.let(::parseStrictBoolean),
                hasWsTick = raw("hasWsTick")?.let(::parseStrictBoolean),
                wsTickAgeMs = raw("wsTickAgeMs")?.toLongOrNull(),
                hasFundingRate = raw("hasFundingRate")?.let(::parseStrictBoolean),
                latestClosedIsLastCandle = raw("latestClosedIsLastCandle")?.let(::parseStrictBoolean),
                engineEvalIncludesOpenCandle = raw("engineEvalIncludesOpenCandle")?.let(::parseStrictBoolean),
                futuresDataPeriodUsed = raw("futuresDataPeriodUsed"),
                sourceUniverseReason = raw("sourceUniverseReason"),
                numericValues = numericValues,
                enumValues = enumValues,
                booleanValues = booleanValues,
                warningFlags = warningFlags,
                availability = availability,
                missingFieldIds = missingIds
            )
        )
    }

    /**
     * Convenience streaming entry point that parses an entire CSV stream in bounded memory.
     */
    fun parseStream(
        reader: Reader,
        sourceName: String,
        sourceEntry: String? = null,
        onHeaderInvalid: (String) -> Unit = {},
        onBatch: (List<TelemetrySnapshot>) -> Unit,
        batchSize: Int = 200,
        onProgress: ((processed: Int, accepted: Int, rejected: Int) -> Unit)? = null
    ): StreamStats {
        var headerIndex: Map<String, Int>? = null
        var headerFailed = false
        var rowNum = 0
        var accepted = 0
        var rejected = 0
        val schemas = LinkedHashSet<Int>()
        val errors = ArrayList<String>()
        val batch = ArrayList<TelemetrySnapshot>(batchSize)

        streamCsvRecords(reader) { cols ->
            if (headerFailed) return@streamCsvRecords
            if (headerIndex == null) {
                when (val h = validateHeader(cols)) {
                    is HeaderValidation.Valid -> headerIndex = h.columnIndex
                    is HeaderValidation.Invalid -> {
                        headerFailed = true
                        errors.add(h.reason)
                        onHeaderInvalid(h.reason)
                    }
                }
                return@streamCsvRecords
            }
            rowNum++
            val idx = headerIndex
            if (idx != null) when (val res = parseRow(rowNum, cols, idx, sourceName, sourceEntry)) {
                is RowParseResult.Accepted -> {
                    accepted++
                    schemas.add(res.snapshot.schemaVersion)
                    batch.add(res.snapshot)
                    if (batch.size >= batchSize) {
                        onBatch(batch.toList())
                        batch.clear()
                    }
                }
                is RowParseResult.Rejected -> {
                    rejected++
                    if (errors.size < 10) {
                        errors.add("Row ${res.rowNumber}: ${res.reason}")
                    }
                }
            }
            if (onProgress != null && rowNum % 50 == 0) {
                onProgress(rowNum, accepted, rejected)
            }
        }

        if (batch.isNotEmpty()) {
            onBatch(batch.toList())
            batch.clear()
        }
        onProgress?.invoke(rowNum, accepted, rejected)
        return StreamStats(accepted, rejected, schemas, errors)
    }

    /**
     * Deterministic observation identity preserving distinct captures of the same bar.
     */
    fun computeObservationId(
        symbol: String,
        timeframeApi: String,
        barOpenMs: Long,
        barCloseMs: Long,
        capturedAtMs: Long,
        sourceFile: String
    ): String {
        val rawKey = "$symbol|$timeframeApi|$barOpenMs|$barCloseMs|$capturedAtMs|$sourceFile"
        val digest = MessageDigest.getInstance("SHA-256").digest(rawKey.toByteArray(Charsets.UTF_8))
        return buildString(24) {
            for (i in 0 until 12) {
                append(((digest[i].toInt() and 0xFF) or 0x100).toString(16).substring(1))
            }
        }
    }

    private fun parseFiniteDouble(text: String): Double? {
        if (text.equals("NaN", ignoreCase = true) ||
            text.equals("Infinity", ignoreCase = true) ||
            text.equals("-Infinity", ignoreCase = true)
        ) return null
        val v = text.toDoubleOrNull() ?: return null
        return if (v.isFinite()) v else null
    }

    private fun parseStrictBoolean(text: String): Boolean? = when {
        text.equals("true", ignoreCase = true) -> true
        text.equals("false", ignoreCase = true) -> false
        else -> null
    }
}
