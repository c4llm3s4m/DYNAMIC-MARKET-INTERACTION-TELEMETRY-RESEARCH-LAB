package com.siam.dmiatrl.rule

import com.siam.dmiatrl.chart.selection.ChartSelection
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.telemetry.ConditionOperator
import com.siam.dmiatrl.telemetry.TelemetryAvailability
import com.siam.dmiatrl.telemetry.TelemetryFieldType
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * User-declared research hypothesis direction (NOT an established prediction or trade signal).
 */
@Serializable
enum class RuleDirection(val label: String) {
    BULLISH("BULLISH"),
    BEARISH("BEARISH"),
    NEUTRAL("NEUTRAL")
}

@Serializable
enum class RuleLogicOp(val label: String) {
    AND("ALL (AND)"),
    OR("ANY (OR)")
}

@Serializable
enum class MatchMode(val label: String) {
    EXACT("Exact"),
    SIMILARITY("Similarity")
}

@Serializable
enum class ToleranceMode(val label: String) {
    ABSOLUTE("± abs"),
    PERCENT("± %")
}

@Serializable
data class ToleranceSpec(
    val mode: ToleranceMode = ToleranceMode.ABSOLUTE,
    val value: Double,
    val unit: String = ""
)

/**
 * A single typed condition inside a [RuleConditionGroup].
 * Field IDs are strictly namespaced (`scanner.*`, `dmiatrl.ravv.*`, `dmiatrl.tsi.*`, `dmiatrl.rit.*`).
 */
@Serializable
data class RuleCondition(
    val id: String = UUID.randomUUID().toString().take(8),
    val fieldId: String,
    val enabled: Boolean = true,
    val type: TelemetryFieldType,
    val operator: ConditionOperator,
    val numericValue: Double? = null,
    val minValue: Double? = null,
    val maxValue: Double? = null,
    val enumValue: String? = null,
    val booleanValue: Boolean? = null,
    val matchMode: MatchMode = MatchMode.EXACT,
    val tolerance: ToleranceSpec? = null,
    val referenceValueRaw: String? = null
)

@Serializable
data class RuleConditionGroup(
    val id: String = UUID.randomUUID().toString().take(8),
    val logic: RuleLogicOp = RuleLogicOp.AND,
    val conditions: List<RuleCondition> = emptyList()
)

/**
 * Source chart observation and imported telemetry provenance attached to a rule draft.
 */
@Serializable
data class RuleAnchorProvenance(
    val selectionType: String,
    val symbol: String,
    val timeframe: Timeframe,
    val anchorStartMs: Long? = null,
    val anchorEndMs: Long? = null,
    val anchorPrice: Double? = null,
    val referenceTimestampMs: Long? = null,
    val selectedObservationIds: List<String> = emptyList(),
    val telemetryAvailability: TelemetryAvailability = TelemetryAvailability.NO_DATA,
    val sourceSummary: String = ""
) {
    companion object {
        fun fromSelection(
            selection: ChartSelection,
            observationIds: List<String>,
            availability: TelemetryAvailability,
            sourceSummary: String = ""
        ): RuleAnchorProvenance = when (selection) {
            is ChartSelection.CandleSelection -> RuleAnchorProvenance(
                selectionType = "CANDLE",
                symbol = selection.symbol,
                timeframe = selection.timeframe,
                anchorStartMs = selection.openTimeMs,
                anchorEndMs = selection.closeTimeMs,
                anchorPrice = selection.close,
                selectedObservationIds = observationIds,
                telemetryAvailability = availability,
                sourceSummary = sourceSummary
            )
            is ChartSelection.RangeSelection -> RuleAnchorProvenance(
                selectionType = "RANGE",
                symbol = selection.symbol,
                timeframe = selection.timeframe,
                anchorStartMs = selection.startTimestampMs,
                anchorEndMs = selection.endTimestampMs,
                anchorPrice = selection.endPrice,
                selectedObservationIds = observationIds,
                telemetryAvailability = availability,
                sourceSummary = sourceSummary
            )
            is ChartSelection.PriceSelection -> RuleAnchorProvenance(
                selectionType = "PRICE",
                symbol = selection.symbol,
                timeframe = selection.timeframe,
                anchorStartMs = selection.referenceTimestampMs,
                anchorEndMs = selection.referenceTimestampMs,
                anchorPrice = selection.price,
                referenceTimestampMs = selection.referenceTimestampMs,
                selectedObservationIds = observationIds,
                telemetryAvailability = availability,
                sourceSummary = sourceSummary
            )
        }
    }
}

/**
 * Canonical versioned Research Rule shared identically by:
 * - JSON Rule Editor
 * - Visual Condition Builder
 * - Historical Telemetry Selection
 */
@Serializable
data class ResearchRule(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Untitled Rule",
    val revision: Int = 1,
    val direction: RuleDirection = RuleDirection.NEUTRAL,
    val symbolScope: String? = null,
    val timeframeScope: Timeframe? = null,
    val rootLogic: RuleLogicOp = RuleLogicOp.AND,
    val groups: List<RuleConditionGroup> = listOf(RuleConditionGroup(id = "grp-1", logic = RuleLogicOp.AND)),
    val provenance: RuleAnchorProvenance? = null,
    val notes: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val activeConditionCount: Int
        get() = groups.sumOf { g -> g.conditions.count { it.enabled } }

    val totalConditionCount: Int
        get() = groups.sumOf { it.conditions.size }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

data class SavedRuleRecord(
    val id: String,
    val name: String,
    val revision: Int,
    val updatedAtMs: Long,
    val rule: ResearchRule?,
    val parseError: String? = null
) {
    val isMalformed: Boolean get() = rule == null || parseError != null
}
