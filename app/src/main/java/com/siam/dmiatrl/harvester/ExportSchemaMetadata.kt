package com.siam.dmiatrl.harvester

import java.security.MessageDigest

/**
 * Pure-Kotlin export schema versioning, SHA-256 header fingerprinting, and strict RFC-4180
 * CSV serialization utilities.
 *
 * Guarantees:
 * - `null`, `NaN`, and `±Infinity` serialize as `""` (empty string), never `"NaN"`/`"Infinity"`.
 * - Deterministic SHA-256 fingerprint over `name:type` joined by `|`.
 */
object ExportSchemaMetadata {

    const val EXPORT_SCHEMA_VERSION: Int = 2

    val EXPORT_COLUMNS: List<Pair<String, String>> = listOf(
        "exportSchemaVersion" to "int",
        "headerFingerprint" to "string",
        "eventId" to "string",
        "sourceType" to "string",
        "ruleId" to "string",
        "ruleRevision" to "int",
        "direction" to "string",
        "symbol" to "string",
        "timeframe" to "string",
        "triggerTsMs" to "long",
        "capturedAtMs" to "long",
        "barOpenTimeMs" to "long",
        "barCloseTimeMs" to "long",
        "isClosedBar" to "boolean",
        "barElapsedRatio" to "double",
        "configTag" to "string",
        "availability" to "string",
        "recordingStatus" to "string",
        "missingFields" to "string",
        "payloadJson" to "string"
    )

    val HEADER_FINGERPRINT: String by lazy { computeHeaderFingerprint(EXPORT_COLUMNS) }

    fun computeHeaderFingerprint(columns: List<Pair<String, String>>): String {
        val canonical = columns.joinToString("|") { "${it.first}:${it.second}" }
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                val h = (b.toInt() and 0xFF).toString(16)
                if (h.length == 1) append('0')
                append(h)
            }
        }
    }

    /** Formats finite numbers cleanly; emits `""` for `null`, `NaN`, or `±Infinity`. */
    fun formatCsvDouble(value: Double?): String =
        if (value == null || !value.isFinite()) "" else value.toString()

    fun formatCsvInt(value: Int?): String = value?.toString() ?: ""

    fun formatCsvLong(value: Long?): String = value?.toString() ?: ""

    fun csvEscape(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else value

    /** Companion `schema_v2.json` metadata string for ZIP bundles / audit trails. */
    fun buildSchemaManifestJson(): String {
        val colsJson = EXPORT_COLUMNS.joinToString(",\n") { (name, type) ->
            "    {\"name\": \"$name\", \"type\": \"$type\"}"
        }
        return """
            {
              "exportSchemaVersion": $EXPORT_SCHEMA_VERSION,
              "headerFingerprint": "$HEADER_FINGERPRINT",
              "missingValueEncoding": "empty_string",
              "columns": [
            $colsJson
              ]
            }
        """.trimIndent()
    }
}
