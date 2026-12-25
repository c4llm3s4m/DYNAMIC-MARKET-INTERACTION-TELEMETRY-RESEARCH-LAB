package com.siam.dmiatrl.rule

import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.harvester.OutcomeScanPoint
import com.siam.dmiatrl.harvester.RecordedTelemetryEvent
import com.siam.dmiatrl.harvester.TrackedOutcome
import com.siam.dmiatrl.telemetry.ConditionOperator
import com.siam.dmiatrl.telemetry.ObservationSourceType
import com.siam.dmiatrl.telemetry.TelemetryAvailability
import com.siam.dmiatrl.telemetry.TelemetryFieldCatalog
import com.siam.dmiatrl.telemetry.TelemetryFieldType
import java.util.UUID

/**
 * Exact telemetry snapshot for ONE individual trajectory or history row (`t-N`, `t0`, or `t+N`).
 *
 * Guarantees:
 * - Never substitutes `t0` telemetry for another row.
 * - Never pulls current live market data to fill missing historical fields.
 * - Preserves exact provenance (`eventId`, `observationId`, `timestampMs`, `relativeStepLabel`,
 *   `sourceType`, `availability`).
 */
data class TrajectoryRowObservation(
    val eventId: String,
    val observationId: String? = null,
    val symbol: String,
    val timeframe: Timeframe,
    val timestampMs: Long,
    val barOpenTimeMs: Long,
    val stepOffset: Int,
    val relativeStepLabel: String,
    val isClosed: Boolean,
    val sourceType: ObservationSourceType,
    val availability: TelemetryAvailability,
    val numericValues: Map<String, Double> = emptyMap(),
    val enumValues: Map<String, String> = emptyMap(),
    val booleanValues: Map<String, Boolean> = emptyMap(),
    val missingFieldIds: Set<String> = emptySet()
) {
    fun hasAvailableValue(fieldId: String): Boolean = when {
        numericValues[fieldId]?.isFinite() == true -> true
        !enumValues[fieldId].isNullOrBlank() -> true
        booleanValues.containsKey(fieldId) -> true
        else -> false
    }

    fun rawDisplayValue(fieldId: String): String? = when {
        numericValues[fieldId]?.isFinite() == true -> numericValues[fieldId]!!.toString()
        !enumValues[fieldId].isNullOrBlank() -> enumValues[fieldId]
        booleanValues.containsKey(fieldId) -> booleanValues[fieldId].toString()
        else -> null
    }
}

data class InspectedFieldItem(
    val fieldId: String,
    val label: String,
    val group: String,
    val type: TelemetryFieldType?,
    val unit: String,
    val actualValueDisplay: String?,
    val isAvailable: Boolean,
    val isRuleCompatible: Boolean,
    val incompatibleReason: String? = null
)

object TrajectoryRowSelector {

    fun stepLabel(offset: Int): String = when {
        offset == 0 -> "t0"
        offset > 0 -> "t+$offset"
        else -> "t$offset"
    }

    /**
     * Extracts exact telemetry for `stepOffset` (`-N`, `0`, or `+N`) from a [RecordedTelemetryEvent].
     * Strictly NEVER falls back to `t0` if the requested pre/post point is absent.
     */
    fun fromRecordedEventRow(
        event: RecordedTelemetryEvent,
        stepOffset: Int
    ): TrajectoryRowObservation? {
        return when {
            stepOffset == 0 -> {
                val missing = event.missingFields.toSet()
                TrajectoryRowObservation(
                    eventId = event.eventId,
                    observationId = event.eventId,
                    symbol = event.symbol,
                    timeframe = event.timeframe,
                    timestampMs = event.triggerTimestampMs,
                    barOpenTimeMs = event.barOpenTimeMs,
                    stepOffset = 0,
                    relativeStepLabel = "t0",
                    isClosed = event.isClosedBar,
                    sourceType = event.sourceType,
                    availability = event.availability,
                    numericValues = event.numericValues,
                    enumValues = event.enumValues,
                    booleanValues = event.booleanValues,
                    missingFieldIds = missing
                )
            }
            stepOffset < 0 -> {
                val idx = event.preTriggerPoints.size + stepOffset
                if (idx !in event.preTriggerPoints.indices) return null
                val pt = event.preTriggerPoints[idx]
                val nums = LinkedHashMap<String, Double>()
                nums.putAll(pt.numericValues.filterValues { it.isFinite() })
                if (pt.price.isFinite() && pt.price > 0.0) nums.putIfAbsent("scanner.livePrice", pt.price)
                val avail = when {
                    nums.isEmpty() && pt.enumValues.isEmpty() && pt.booleanValues.isEmpty() -> TelemetryAvailability.NO_DATA
                    pt.missingFields.isNotEmpty() || pt.enumValues.isEmpty() -> TelemetryAvailability.PARTIAL
                    else -> TelemetryAvailability.AVAILABLE
                }
                TrajectoryRowObservation(
                    eventId = event.eventId,
                    observationId = "${event.eventId}:${stepLabel(stepOffset)}",
                    symbol = event.symbol,
                    timeframe = event.timeframe,
                    timestampMs = pt.timestampMs,
                    barOpenTimeMs = pt.barOpenTimeMs,
                    stepOffset = stepOffset,
                    relativeStepLabel = stepLabel(stepOffset),
                    isClosed = pt.isClosed,
                    sourceType = event.sourceType,
                    availability = avail,
                    numericValues = nums,
                    enumValues = pt.enumValues,
                    booleanValues = pt.booleanValues,
                    missingFieldIds = pt.missingFields.toSet()
                )
            }
            else -> {
                val idx = stepOffset - 1
                if (idx !in event.postTriggerPoints.indices) return null
                val pt = event.postTriggerPoints[idx]
                val nums = LinkedHashMap<String, Double>()
                nums.putAll(pt.numericValues.filterValues { it.isFinite() })
                if (pt.price.isFinite() && pt.price > 0.0) nums.putIfAbsent("scanner.livePrice", pt.price)
                val avail = when {
                    nums.isEmpty() && pt.enumValues.isEmpty() && pt.booleanValues.isEmpty() -> TelemetryAvailability.NO_DATA
                    pt.missingFields.isNotEmpty() || pt.enumValues.isEmpty() -> TelemetryAvailability.PARTIAL
                    else -> TelemetryAvailability.AVAILABLE
                }
                TrajectoryRowObservation(
                    eventId = event.eventId,
                    observationId = "${event.eventId}:${stepLabel(stepOffset)}",
                    symbol = event.symbol,
                    timeframe = event.timeframe,
                    timestampMs = pt.timestampMs,
                    barOpenTimeMs = pt.barOpenTimeMs,
                    stepOffset = stepOffset,
                    relativeStepLabel = stepLabel(stepOffset),
                    isClosed = pt.isClosed,
                    sourceType = event.sourceType,
                    availability = avail,
                    numericValues = nums,
                    enumValues = pt.enumValues,
                    booleanValues = pt.booleanValues,
                    missingFieldIds = pt.missingFields.toSet()
                )
            }
        }
    }

    /**
     * Extracts exact telemetry strictly from one [OutcomeScanPoint] (`t-N`, `t0`, or `t+N`).
     */
    fun fromOutcomeScanPoint(
        outcome: TrackedOutcome,
        point: OutcomeScanPoint
    ): TrajectoryRowObservation {
        val nums = LinkedHashMap<String, Double>()
        nums.putAll(point.numericValues.filterValues { it.isFinite() })
        if (point.price.isFinite() && point.price > 0.0) nums["scanner.livePrice"] = point.price
        point.structuralScore?.takeIf { it.isFinite() }?.let { nums["scanner.structuralDirectionScore"] = it }
        point.tacticalScore?.takeIf { it.isFinite() }?.let { nums["scanner.tacticalDirectionScore"] = it }
        point.inventoryScore?.takeIf { it.isFinite() }?.let { nums["scanner.inventoryScore"] = it }
        point.crowdingRiskScore?.takeIf { it.isFinite() }?.let { nums["scanner.crowdingRiskScore"] = it }
        point.tradeabilityScore?.takeIf { it.isFinite() }?.let { nums["scanner.tradeabilityScore"] = it }
        point.oiDeltaPct?.takeIf { it.isFinite() }?.let { nums["scanner.oiDeltaPercent"] = it }
        point.flowDeltaPct?.takeIf { it.isFinite() }?.let { nums["scanner.ofDeltaPct"] = it }

        val enums = LinkedHashMap<String, String>()
        point.confirmedStage?.takeIf { it.isNotBlank() }?.let { enums["scanner.confirmedStage"] = it }
        point.oiRegime?.takeIf { it.isNotBlank() }?.let { enums["scanner.oiActiveRegime"] = it }
        point.flowRegime?.takeIf { it.isNotBlank() }?.let { enums["scanner.ofActiveRegime"] = it }
        point.consensusLabel?.takeIf { it.isNotBlank() }?.let { enums["scanner.consensusState"] = it }
        point.tradeabilityTier?.takeIf { it.isNotBlank() }?.let { enums["scanner.tradeabilityTier"] = it }

        val avail = when {
            nums.isEmpty() && enums.isEmpty() -> TelemetryAvailability.NO_DATA
            enums.isEmpty() -> TelemetryAvailability.PARTIAL
            else -> TelemetryAvailability.AVAILABLE
        }
        val step = stepLabel(point.stepOffset)
        return TrajectoryRowObservation(
            eventId = outcome.eventId,
            observationId = "${outcome.outcomeId}:$step",
            symbol = outcome.symbol,
            timeframe = outcome.timeframe,
            timestampMs = point.timestampMs,
            barOpenTimeMs = point.barOpenTimeMs,
            stepOffset = point.stepOffset,
            relativeStepLabel = step,
            isClosed = point.isClosed,
            sourceType = ObservationSourceType.RULE_TRIGGERED_CAPTURE,
            availability = avail,
            numericValues = nums,
            enumValues = enums
        )
    }

    /**
     * Lists ALL catalog measurements plus any extra recorded keys on [obs], marking each field's
     * actual value, unit, availability, and rule-compatibility truthfully.
     */
    fun buildInspectedFields(obs: TrajectoryRowObservation): List<InspectedFieldItem> {
        val items = ArrayList<InspectedFieldItem>(TelemetryFieldCatalog.allFields.size + 4)
        val seenIds = HashSet<String>()

        for (def in TelemetryFieldCatalog.allFields) {
            seenIds.add(def.id)
            val valStr = obs.rawDisplayValue(def.id)
            val available = valStr != null
            val invalidEnumLiteral = def.type == TelemetryFieldType.ENUM &&
                available &&
                def.enumValues.isNotEmpty() &&
                valStr !in def.enumValues
            val incompatibleReason = when {
                def.id.startsWith("dmiatrl.") -> "Chart indicator (excluded from Rule Studio)"
                !def.supported -> def.unsupportedReason ?: "Unsupported field"
                !available -> "Unavailable on this row"
                invalidEnumLiteral -> "Enum literal '$valStr' not in allowed catalog values"
                else -> null
            }
            items.add(
                InspectedFieldItem(
                    fieldId = def.id,
                    label = def.label,
                    group = def.group,
                    type = def.type,
                    unit = def.unit,
                    actualValueDisplay = valStr,
                    isAvailable = available,
                    isRuleCompatible = def.supported && !def.id.startsWith("dmiatrl.") && available && !invalidEnumLiteral,
                    incompatibleReason = incompatibleReason
                )
            )
        }

        // Surface any extra recorded keys not in TelemetryFieldCatalog as inspect-only (never executable).
        val extraKeys = (obs.numericValues.keys + obs.enumValues.keys + obs.booleanValues.keys)
            .filter { it !in seenIds }
            .sorted()
        for (k in extraKeys) {
            val isInd = k.startsWith("dmiatrl.")
            items.add(
                InspectedFieldItem(
                    fieldId = k,
                    label = k.substringAfterLast('.'),
                    group = if (isInd) "Chart Indicators (Inspect Only)" else "Other Recorded Fields (Inspect Only)",
                    type = when {
                        obs.numericValues.containsKey(k) -> TelemetryFieldType.NUMBER
                        obs.booleanValues.containsKey(k) -> TelemetryFieldType.BOOLEAN
                        else -> TelemetryFieldType.ENUM
                    },
                    unit = "",
                    actualValueDisplay = obs.rawDisplayValue(k),
                    isAvailable = obs.hasAvailableValue(k),
                    isRuleCompatible = false,
                    incompatibleReason = if (isInd) "Chart indicator (excluded from Rule Studio)" else "Not in supported rule catalog"
                )
            )
        }

        return items
    }

    /**
     * Returns the exact set of available, rule-compatible field IDs on a row.
     * Excludes missing, unsupported, and inspect-only (`dmiatrl.*` or non-catalog) measurements.
     */
    fun compatibleFieldIds(fields: List<InspectedFieldItem>): Set<String> =
        fields.filter { it.isRuleCompatible }.mapTo(LinkedHashSet()) { it.fieldId }

    /**
     * Builds a NEW **disabled** (`enabled = false`) [ResearchRule] draft strictly from the
     * **user-selected** fields in [selectedFieldIds] and the exact telemetry of [obs].
     *
     * - Zero predefined/forced field list (caller passes the exact selected IDs).
     * - Unsupported, indicator (`dmiatrl.*`), or unavailable fields are strictly skipped.
     * - Direction is strictly caller-supplied (never inferred from event or future outcome).
     */
    fun buildDraftRuleFromObservation(
        obs: TrajectoryRowObservation,
        selectedFieldIds: Set<String>,
        direction: RuleDirection = RuleDirection.NEUTRAL,
        customName: String? = null
    ): ResearchRule {
        val conditions = ArrayList<RuleCondition>()

        for (fieldId in selectedFieldIds) {
            if (fieldId.startsWith("dmiatrl.")) continue
            val def = TelemetryFieldCatalog.findById(fieldId) ?: continue
            if (!def.supported) continue
            when (def.type) {
                TelemetryFieldType.NUMBER -> {
                    val v = obs.numericValues[fieldId]?.takeIf { it.isFinite() } ?: continue
                    conditions.add(
                        RuleCondition(
                            fieldId = fieldId,
                            type = TelemetryFieldType.NUMBER,
                            operator = ConditionOperator.GTE,
                            numericValue = v,
                            matchMode = MatchMode.EXACT,
                            referenceValueRaw = v.toString()
                        )
                    )
                }
                TelemetryFieldType.ENUM -> {
                    val v = obs.enumValues[fieldId]?.takeIf { it.isNotBlank() } ?: continue
                    conditions.add(
                        RuleCondition(
                            fieldId = fieldId,
                            type = TelemetryFieldType.ENUM,
                            operator = ConditionOperator.EQ,
                            enumValue = v,
                            matchMode = MatchMode.EXACT,
                            referenceValueRaw = v
                        )
                    )
                }
                TelemetryFieldType.BOOLEAN -> {
                    val v = obs.booleanValues[fieldId] ?: continue
                    conditions.add(
                        RuleCondition(
                            fieldId = fieldId,
                            type = TelemetryFieldType.BOOLEAN,
                            operator = ConditionOperator.EQ,
                            booleanValue = v,
                            matchMode = MatchMode.EXACT,
                            referenceValueRaw = v.toString()
                        )
                    )
                }
            }
        }

        val obsIdList = listOfNotNull(obs.observationId ?: obs.eventId)
        return ResearchRule(
            id = UUID.randomUUID().toString(),
            name = customName?.takeIf { it.isNotBlank() }
                ?: "Rule · ${obs.symbol} ${obs.timeframe.label} (${obs.relativeStepLabel})",
            revision = 1,
            enabled = false,
            direction = direction,
            symbolScope = obs.symbol,
            timeframeScope = obs.timeframe,
            rootLogic = RuleLogicOp.AND,
            groups = listOf(RuleConditionGroup(id = "grp-1", logic = RuleLogicOp.AND, conditions = conditions)),
            provenance = RuleAnchorProvenance(
                selectionType = "TRAJECTORY_ROW",
                symbol = obs.symbol,
                timeframe = obs.timeframe,
                anchorStartMs = obs.barOpenTimeMs,
                anchorEndMs = obs.timestampMs,
                anchorPrice = obs.numericValues["scanner.livePrice"],
                referenceTimestampMs = obs.timestampMs,
                selectedObservationIds = obsIdList,
                telemetryAvailability = obs.availability,
                sourceSummary = "${obs.sourceType.label} · ${obs.relativeStepLabel}",
                sourceEventId = obs.eventId,
                relativeStepLabel = obs.relativeStepLabel,
                sourceClassification = obs.sourceType.label
            ),
            notes = "Created from ${obs.relativeStepLabel} of ${obs.eventId}."
        )
    }
}
