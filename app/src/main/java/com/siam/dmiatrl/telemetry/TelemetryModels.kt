package com.siam.dmiatrl.telemetry

import com.siam.dmiatrl.data.model.Timeframe
import kotlinx.serialization.Serializable

/**
 * Causal timing class for every telemetry field.
 * Mirrors PerpRadarScanner ML Harvest schema v4 semantics strictly so capture-time
 * values are never treated as known at candle open.
 */
@Serializable
enum class TelemetryFieldTiming(val label: String) {
    CLOSED_BAR("Closed bar"),
    CAPTURE_SNAPSHOT("Capture snapshot"),
    PASSIVE_CONTEXT("Passive context"),
    INDICATOR_BAR("Chart indicator")
}

@Serializable
enum class TelemetryFieldType {
    NUMBER,
    ENUM,
    BOOLEAN
}

@Serializable
enum class TelemetryFieldNamespace(val prefix: String, val label: String) {
    SCANNER("scanner.", "Scanner / Cards 1–9"),
    TSI("dmiatrl.tsi.", "TSI V1"),
    RIT("dmiatrl.rit.", "RIT (VALT)")
}

@Serializable
enum class TelemetryAvailability(val label: String) {
    AVAILABLE("AVAILABLE"),
    PARTIAL("PARTIAL"),
    NO_DATA("NO DATA"),
    STALE("STALE")
}

@Serializable
enum class ConditionOperator(val symbol: String, val label: String) {
    GT(">", "Greater than"),
    GTE(">=", "At least"),
    LT("<", "Less than"),
    LTE("<=", "At most"),
    EQ("==", "Equals"),
    NEQ("!=", "Not equals"),
    BETWEEN("between", "Between [min, max]"),
    APPROX_EQ("≈", "Within tolerance"),
    DELTA_GTE("Δ>=", "Change >= (lookback)"),
    DELTA_LTE("Δ<=", "Change <= (lookback)");

    companion object {
        val NUMERIC_OPS = listOf(GT, GTE, LT, LTE, EQ, NEQ, BETWEEN, APPROX_EQ, DELTA_GTE, DELTA_LTE)
        val ENUM_OPS = listOf(EQ, NEQ)
        val BOOLEAN_OPS = listOf(EQ)
    }
}

/**
 * Metadata describing a single verified telemetry or research-indicator field.
 * NOTE: RAVV is cosmetic/visual only and is strictly excluded from telemetry & rules.
 */
data class TelemetryFieldDef(
    val id: String,
    val label: String,
    val group: String,
    val namespace: TelemetryFieldNamespace,
    val type: TelemetryFieldType,
    val timing: TelemetryFieldTiming,
    val unit: String = "",
    val csvColumn: String? = null,
    val minValue: Double? = null,
    val maxValue: Double? = null,
    val sliderStep: Double? = null,
    val isSliderSuitable: Boolean = false,
    val enumValues: List<String> = emptyList(),
    val nullable: Boolean = true,
    val supported: Boolean = true,
    val unsupportedReason: String? = null,
    val methodologyTag: String = "",
    val description: String = ""
) {
    val supportedOperators: List<ConditionOperator>
        get() = when (type) {
            TelemetryFieldType.NUMBER -> ConditionOperator.NUMERIC_OPS
            TelemetryFieldType.ENUM -> ConditionOperator.ENUM_OPS
            TelemetryFieldType.BOOLEAN -> ConditionOperator.BOOLEAN_OPS
        }
}

/**
 * Immutable historical telemetry snapshot imported from PerpRadarScanner ML Harvest CSV
 * (read-only) with exact timing provenance and explicit missing values.
 *
 * Distinct captures of the same candle bar are preserved via SHA-256 [observationId].
 */
@Serializable
data class TelemetrySnapshot(
    val observationId: String,
    val symbol: String,
    val timeframe: Timeframe,
    val barOpenTimeMs: Long,
    val barCloseTimeMs: Long,
    val capturedAtMs: Long,
    val captureLagMs: Long,
    val schemaVersion: Int,
    val calculatorTag: String,
    val sourceName: String,
    val sourceEntry: String? = null,
    val isWarmupComplete: Boolean? = null,
    val hasWsTick: Boolean? = null,
    val wsTickAgeMs: Long? = null,
    val hasFundingRate: Boolean? = null,
    val latestClosedIsLastCandle: Boolean? = null,
    val engineEvalIncludesOpenCandle: Boolean? = null,
    val futuresDataPeriodUsed: String? = null,
    val sourceUniverseReason: String? = null,
    val numericValues: Map<String, Double> = emptyMap(),
    val enumValues: Map<String, String> = emptyMap(),
    val booleanValues: Map<String, Boolean> = emptyMap(),
    val warningFlags: Set<String> = emptySet(),
    val availability: TelemetryAvailability = TelemetryAvailability.AVAILABLE,
    val missingFieldIds: Set<String> = emptySet()
) {
    fun getNumeric(fieldId: String): Double? =
        numericValues[fieldId]?.takeIf { it.isFinite() }

    fun getEnum(fieldId: String): String? = enumValues[fieldId]

    fun getBoolean(fieldId: String): Boolean? = booleanValues[fieldId]

    fun hasValue(fieldId: String): Boolean =
        numericValues.containsKey(fieldId) ||
            enumValues.containsKey(fieldId) ||
            booleanValues.containsKey(fieldId)

    /**
     * Format any field value truthfully without turning missing values into 0 or empty strings.
     */
    fun displayValue(fieldId: String): String? = when {
        numericValues.containsKey(fieldId) -> numericValues[fieldId]?.toString()
        enumValues.containsKey(fieldId) -> enumValues[fieldId]
        booleanValues.containsKey(fieldId) -> booleanValues[fieldId]?.toString()
        else -> null
    }
}

/**
 * Snapshot of verified DMIATRL research indicator values at a single exact candle `openTimeMs`.
 * Stored separately under `dmiatrl.tsi.*` and `dmiatrl.rit.*` (RAVV is cosmetic/visual only).
 */
@Serializable
data class IndicatorBarSnapshot(
    val symbol: String,
    val timeframe: Timeframe,
    val openTimeMs: Long,
    val isClosed: Boolean,
    val numericValues: Map<String, Double> = emptyMap(),
    val enumValues: Map<String, String> = emptyMap(),
    val booleanValues: Map<String, Boolean> = emptyMap(),
    val methodologyTags: Map<String, String> = emptyMap()
) {
    val isEmpty: Boolean
        get() = numericValues.isEmpty() && enumValues.isEmpty() && booleanValues.isEmpty()

    fun getNumeric(fieldId: String): Double? =
        numericValues[fieldId]?.takeIf { it.isFinite() }

    fun getEnum(fieldId: String): String? = enumValues[fieldId]

    fun getBoolean(fieldId: String): Boolean? = booleanValues[fieldId]

    fun hasValue(fieldId: String): Boolean =
        numericValues.containsKey(fieldId) ||
            enumValues.containsKey(fieldId) ||
            booleanValues.containsKey(fieldId)

    fun displayValue(fieldId: String): String? = when {
        numericValues.containsKey(fieldId) -> numericValues[fieldId]?.toString()
        enumValues.containsKey(fieldId) -> enumValues[fieldId]
        booleanValues.containsKey(fieldId) -> booleanValues[fieldId]?.toString()
        else -> null
    }
}

/**
 * Explicit provenance classification distinguishing how an observation was obtained.
 * Historical reconstructions are NEVER treated as contemporaneous live observations.
 */
@Serializable
enum class ObservationSourceType(val label: String) {
    DMIATRL_HISTORICAL_RECONSTRUCTION("DMIATRL_HISTORICAL_RECONSTRUCTION"),
    DMIATRL_LIVE_CAPTURE("DMIATRL_LIVE_CAPTURE"),
    SCANNER_IMPORTED_CAPTURE("SCANNER_IMPORTED_CAPTURE"),
    RULE_TRIGGERED_CAPTURE("RULE_TRIGGERED_CAPTURE"),
    INDEPENDENT_HARVEST("INDEPENDENT_HARVEST")
}

/**
 * Explicitly saved DMIATRL chart observation (candle or range bar) with exact source
 * classification, OI metadata, methodology identifiers, and missing-field coverage.
 */
@Serializable
data class SavedChartSnapshot(
    val snapshotId: String,
    val symbol: String,
    val timeframe: Timeframe,
    val barOpenTimeMs: Long,
    val barCloseTimeMs: Long,
    val capturedAtMs: Long,
    val isClosed: Boolean,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val indicatorSnapshot: IndicatorBarSnapshot,
    val sourceTag: String = if (isClosed) {
        ObservationSourceType.DMIATRL_HISTORICAL_RECONSTRUCTION.label
    } else {
        ObservationSourceType.DMIATRL_LIVE_CAPTURE.label
    },
    val sourceType: ObservationSourceType = if (isClosed) {
        ObservationSourceType.DMIATRL_HISTORICAL_RECONSTRUCTION
    } else {
        ObservationSourceType.DMIATRL_LIVE_CAPTURE
    },
    val selectionType: String = "CANDLE",
    val rangeStartMs: Long? = null,
    val rangeEndMs: Long? = null,
    val hasGaps: Boolean = false,
    val gapCount: Int = 0,
    val oiContracts: Double? = null,
    val oiSourceTimestampMs: Long? = null,
    val oiStatusLabel: String? = null,
    val oiSource: String? = null,
    val missingFields: List<String> = emptyList(),
    val coverageStatus: TelemetryAvailability = TelemetryAvailability.AVAILABLE
) {
    companion object {
        const val SOURCE_HISTORICAL_RECONSTRUCTION = "DMIATRL_HISTORICAL_RECONSTRUCTION"
        const val SOURCE_LIVE_CAPTURE = "DMIATRL_LIVE_CAPTURE"
        const val SOURCE_SCANNER_IMPORTED = "SCANNER_IMPORTED_CAPTURE"
    }
}

/**
 * Result of resolving telemetry for a [com.siam.dmiatrl.chart.selection.ChartSelection].
 */
data class TelemetryAlignmentResult(
    val availability: TelemetryAvailability,
    val snapshots: List<TelemetrySnapshot>,
    val indicatorSnapshot: IndicatorBarSnapshot?,
    val message: String,
    val isPriceOnlyWithoutAnchor: Boolean = false,
    val hasGaps: Boolean = false,
    val gapCount: Int = 0
)

/**
 * Incremental report emitted during and after CSV/ZIP import.
 */
data class TelemetryImportProgress(
    val isImporting: Boolean = false,
    val currentEntry: String = "",
    val processedRows: Int = 0,
    val acceptedRows: Int = 0,
    val duplicateRows: Int = 0,
    val rejectedRows: Int = 0
)

data class TelemetryImportSummary(
    val sourceName: String,
    val importedEntries: List<String>,
    val skippedEntries: List<String>,
    val acceptedRows: Int,
    val duplicateRows: Int,
    val rejectedRows: Int,
    val schemaVersionsSeen: Set<Int>,
    val errorSamples: List<String>,
    val isPartial: Boolean
) {
    val headline: String
        get() = buildString {
            append("Imported $acceptedRows row(s)")
            if (duplicateRows > 0) append(", $duplicateRows dup")
            if (rejectedRows > 0) append(", $rejectedRows rejected")
            if (isPartial) append(" (partial)")
        }
}
