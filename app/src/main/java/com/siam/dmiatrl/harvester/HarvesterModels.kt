package com.siam.dmiatrl.harvester

import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleDirection
import com.siam.dmiatrl.rule.RuleValidator
import com.siam.dmiatrl.telemetry.ObservationSourceType
import com.siam.dmiatrl.telemetry.TelemetryAvailability
import kotlinx.serialization.Serializable

@Serializable
enum class HarvestSessionMode(val label: String) {
    CAPTURE_WHEN("Capture When"),
    INDEPENDENT_HARVEST("Independent Harvest")
}

@Serializable
enum class HarvestSessionStatus(val label: String) {
    RUNNING("RUNNING"),
    STOPPED("STOPPED"),
    INTERRUPTED("INTERRUPTED"),
    COMPLETED("COMPLETED")
}

@Serializable
enum class RecordingStatus(val label: String) {
    COMPLETE("COMPLETE"),
    COLLECTING_POST("COLLECTING"),
    INTERRUPTED("INTERRUPTED"),
    PARTIAL("PARTIAL")
}

/**
 * Bounded per-session harvesting limits. Keeps RAM and disk strictly bounded.
 */
@Serializable
data class HarvestSessionConfig(
    val preTriggerPoints: Int = 5,
    val postTriggerPoints: Int = 5,
    val samplingIntervalMs: Long = 15_000L,
    val cooldownScans: Int = 3,
    val maxConcurrentRecordings: Int = 4,
    val maxRamBufferPoints: Int = RuleValidator.DEFAULT_MAX_RAM_BUFFER_POINTS,
    val retentionDays: Int = 30,
    val minFreeSpaceMb: Long = DEFAULT_MIN_FREE_SPACE_MB
) {
    fun bounded(): HarvestSessionConfig = copy(
        preTriggerPoints = preTriggerPoints.coerceIn(0, 30),
        postTriggerPoints = postTriggerPoints.coerceIn(0, 30),
        samplingIntervalMs = samplingIntervalMs.coerceIn(5_000L, 3_600_000L),
        cooldownScans = cooldownScans.coerceIn(0, 100),
        maxConcurrentRecordings = maxConcurrentRecordings.coerceIn(1, 8),
        maxRamBufferPoints = maxRamBufferPoints.coerceIn(5, 60),
        retentionDays = retentionDays.coerceIn(1, 365),
        minFreeSpaceMb = minFreeSpaceMb.coerceIn(50L, 10_000L)
    )

    companion object {
        const val DEFAULT_MIN_FREE_SPACE_MB: Long = 500L
    }
}

@Serializable
data class CandleOhlcvSummary(
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val isClosed: Boolean
)

@Serializable
data class TrajectoryPoint(
    val timestampMs: Long,
    val barOpenTimeMs: Long,
    val isClosed: Boolean,
    val price: Double,
    val numericValues: Map<String, Double> = emptyMap(),
    val enumValues: Map<String, String> = emptyMap(),
    val booleanValues: Map<String, Boolean> = emptyMap(),
    val missingFields: List<String> = emptyList()
)

@Serializable
data class HarvestSessionState(
    val sessionId: String,
    val mode: HarvestSessionMode,
    val status: HarvestSessionStatus,
    val ruleId: String? = null,
    val ruleRevision: Int? = null,
    val ruleName: String? = null,
    val pinnedRule: ResearchRule? = null,
    val symbols: List<String>,
    val timeframes: List<Timeframe>,
    val config: HarvestSessionConfig,
    val startedAtMs: Long,
    val updatedAtMs: Long,
    val recordedCount: Int = 0,
    val interruptedReason: String? = null
)

/**
 * Single persisted observation for Capture Now, Capture When (rule-triggered),
 * or Independent Harvest. Strictly excludes RAVV (`dmiatrl.ravv.*`).
 */
@Serializable
data class RecordedTelemetryEvent(
    val eventId: String,
    val sessionId: String? = null,
    val sourceType: ObservationSourceType,
    val ruleId: String? = null,
    val ruleRevision: Int? = null,
    val ruleName: String? = null,
    val direction: RuleDirection? = null,
    val symbol: String,
    val timeframe: Timeframe,
    val triggerTimestampMs: Long,
    val capturedAtMs: Long = triggerTimestampMs,
    val barOpenTimeMs: Long,
    val barCloseTimeMs: Long,
    val isClosed: Boolean,
    val isClosedBar: Boolean = isClosed,
    val barElapsedRatio: Double? = null,
    val configTag: String = "",
    val availability: TelemetryAvailability = TelemetryAvailability.AVAILABLE,
    val recordingStatus: RecordingStatus = RecordingStatus.COMPLETE,
    val missingFields: List<String> = emptyList(),
    val numericValues: Map<String, Double> = emptyMap(),
    val enumValues: Map<String, String> = emptyMap(),
    val booleanValues: Map<String, Boolean> = emptyMap(),
    val preTriggerPoints: List<TrajectoryPoint> = emptyList(),
    val postTriggerPoints: List<TrajectoryPoint> = emptyList(),
    val targetPrePoints: Int = 0,
    val targetPostPoints: Int = 0,
    val samplingIntervalMs: Long = 0L,
    val selectionType: String? = null,
    val observationOhlcv: CandleOhlcvSummary? = null,
    val notes: String = ""
)

data class HarvesterStorageStats(
    val ruleEventCount: Int = 0,
    val independentObsCount: Int = 0,
    val sessionCount: Int = 0,
    val dbSizeBytes: Long = 0L,
    val usableSpaceBytes: Long = Long.MAX_VALUE
)
