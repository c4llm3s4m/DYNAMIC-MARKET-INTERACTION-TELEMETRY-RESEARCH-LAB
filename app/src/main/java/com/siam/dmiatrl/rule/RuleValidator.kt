package com.siam.dmiatrl.rule

import com.siam.dmiatrl.telemetry.ConditionOperator
import com.siam.dmiatrl.telemetry.TelemetryFieldCatalog
import com.siam.dmiatrl.telemetry.TelemetryFieldType
import kotlin.math.abs

data class RuleValidationIssue(
    val path: String,
    val message: String
)

data class RuleValidationResult(
    val issues: List<RuleValidationIssue>
) {
    val isValid: Boolean get() = issues.isEmpty()
}

/** Flat typed snapshot passed into deterministic rule evaluation. */
data class EvalTelemetryFrame(
    val symbol: String,
    val timeframeApi: String,
    val timestampMs: Long,
    val numericValues: Map<String, Double> = emptyMap(),
    val enumValues: Map<String, String> = emptyMap(),
    val booleanValues: Map<String, Boolean> = emptyMap()
) {
    fun getNumeric(fieldId: String): Double? = numericValues[fieldId]?.takeIf { it.isFinite() }
    fun getEnum(fieldId: String): String? = enumValues[fieldId]
    fun getBoolean(fieldId: String): Boolean? = booleanValues[fieldId]
}

/**
 * Strict validator & deterministic evaluator for [ResearchRule].
 *
 * Guarantees:
 * - Strictly rejects all chart indicator fields (`dmiatrl.*`: RAVV, TSI, RIT) — Rule Studio uses Card 1–9 telemetry (`scanner.*`) only.
 * - Missing / null / NaN values ALWAYS evaluate `false` (never coerced to `0.0`).
 * - Empty groups evaluate `false`.
 * - Supports explicit temporal lookback (`lookbackScans`, `DELTA_GTE`, `DELTA_LTE`).
 * - Supports explicit unit-aware similarity tolerance (`APPROX_EQ`).
 */
object RuleValidator {

    private const val DOUBLE_EPS = 1e-9
    const val DEFAULT_MAX_RAM_BUFFER_POINTS = 30

    fun validate(
        rule: ResearchRule,
        activeBufferSize: Int = DEFAULT_MAX_RAM_BUFFER_POINTS
    ): RuleValidationResult {
        val issues = ArrayList<RuleValidationIssue>()
        if (rule.schemaVersion != ResearchRule.CURRENT_SCHEMA_VERSION) {
            issues.add(RuleValidationIssue("schemaVersion", "Unsupported schemaVersion=${rule.schemaVersion}"))
        }
        if (rule.id.isBlank()) issues.add(RuleValidationIssue("id", "Rule id must not be blank"))
        if (rule.name.isBlank()) issues.add(RuleValidationIssue("name", "Rule name must not be blank"))
        if (rule.revision < 1) issues.add(RuleValidationIssue("revision", "Rule revision must be >= 1"))
        if (rule.cooldownScans < 0) issues.add(RuleValidationIssue("cooldownScans", "cooldownScans must be >= 0"))

        val seenIds = HashSet<String>()
        rule.groups.forEachIndexed { gIdx, group ->
            group.conditions.forEachIndexed { cIdx, cond ->
                val path = "groups[$gIdx].conditions[$cIdx]"
                if (cond.id.isBlank()) {
                    issues.add(RuleValidationIssue("$path.id", "Condition id must not be blank"))
                } else if (!seenIds.add(cond.id)) {
                    issues.add(RuleValidationIssue("$path.id", "Duplicate condition id '${cond.id}'"))
                }
                if (cond.fieldId.startsWith("dmiatrl.")) {
                    issues.add(
                        RuleValidationIssue(
                            "$path.fieldId",
                            "Chart indicator fields (RAVV/TSI/RIT) are excluded from Rule Studio; use Card 1–9 telemetry (scanner.*) only."
                        )
                    )
                    return@forEachIndexed
                }
                val def = TelemetryFieldCatalog.findById(cond.fieldId)
                if (def == null) {
                    issues.add(RuleValidationIssue("$path.fieldId", "Unknown field '${cond.fieldId}'"))
                    return@forEachIndexed
                }
                if (!def.supported) {
                    issues.add(RuleValidationIssue("$path.fieldId", "Unsupported field '${cond.fieldId}': ${def.unsupportedReason}"))
                    return@forEachIndexed
                }
                if (cond.type != def.type) {
                    issues.add(RuleValidationIssue("$path.type", "Field '${cond.fieldId}' expects ${def.type}, got ${cond.type}"))
                }
                if (cond.operator !in def.supportedOperators) {
                    issues.add(RuleValidationIssue("$path.operator", "Operator ${cond.operator} not supported for ${def.type}"))
                }
                if (cond.lookbackScans < 0) {
                    issues.add(RuleValidationIssue("$path.lookbackScans", "lookbackScans must be >= 0"))
                } else if (cond.lookbackScans > activeBufferSize) {
                    issues.add(
                        RuleValidationIssue(
                            "$path.lookbackScans",
                            "lookbackScans (${cond.lookbackScans}) exceeds active ring buffer capacity ($activeBufferSize prior frames)"
                        )
                    )
                }
                when (def.type) {
                    TelemetryFieldType.NUMBER -> validateNumeric(path, cond, activeBufferSize, issues)
                    TelemetryFieldType.ENUM -> {
                        val v = cond.enumValue
                        if (v.isNullOrBlank()) {
                            issues.add(RuleValidationIssue("$path.enumValue", "Enum condition requires enumValue"))
                        } else if (def.enumValues.isNotEmpty() && v !in def.enumValues) {
                            issues.add(RuleValidationIssue("$path.enumValue", "Invalid literal '$v' for '${cond.fieldId}'"))
                        }
                        if (cond.matchMode == MatchMode.SIMILARITY) {
                            issues.add(RuleValidationIssue("$path.matchMode", "Enum fields match exactly; SIMILARITY not supported"))
                        }
                    }
                    TelemetryFieldType.BOOLEAN -> {
                        if (cond.booleanValue == null) {
                            issues.add(RuleValidationIssue("$path.booleanValue", "Boolean condition requires true/false"))
                        }
                        if (cond.matchMode == MatchMode.SIMILARITY) {
                            issues.add(RuleValidationIssue("$path.matchMode", "Boolean fields match exactly; SIMILARITY not supported"))
                        }
                    }
                }
            }
        }
        return RuleValidationResult(issues)
    }

    private fun validateNumeric(
        path: String,
        cond: RuleCondition,
        activeBufferSize: Int,
        issues: MutableList<RuleValidationIssue>
    ) {
        when (cond.operator) {
            ConditionOperator.BETWEEN -> {
                val lo = cond.minValue
                val hi = cond.maxValue
                if (lo == null || !lo.isFinite()) issues.add(RuleValidationIssue("$path.minValue", "Finite minValue required"))
                if (hi == null || !hi.isFinite()) issues.add(RuleValidationIssue("$path.maxValue", "Finite maxValue required"))
                if (lo != null && hi != null && lo.isFinite() && hi.isFinite() && lo > hi) {
                    issues.add(RuleValidationIssue(path, "minValue ($lo) must be <= maxValue ($hi)"))
                }
            }
            ConditionOperator.APPROX_EQ -> {
                if (cond.numericValue == null || !cond.numericValue.isFinite()) {
                    issues.add(RuleValidationIssue("$path.numericValue", "Finite numericValue required"))
                }
                val tol = cond.tolerance
                if (tol == null || !tol.value.isFinite() || tol.value <= 0.0) {
                    issues.add(RuleValidationIssue("$path.tolerance", "Explicit positive tolerance required"))
                }
            }
            ConditionOperator.DELTA_GTE, ConditionOperator.DELTA_LTE -> {
                if (cond.numericValue == null || !cond.numericValue.isFinite()) {
                    issues.add(RuleValidationIssue("$path.numericValue", "Finite delta threshold required"))
                }
                if (cond.lookbackScans < 1) {
                    issues.add(RuleValidationIssue("$path.lookbackScans", "${cond.operator} requires lookbackScans >= 1"))
                } else if (cond.lookbackScans > activeBufferSize) {
                    issues.add(
                        RuleValidationIssue(
                            "$path.lookbackScans",
                            "${cond.operator} lookbackScans (${cond.lookbackScans}) exceeds buffer capacity ($activeBufferSize)"
                        )
                    )
                }
            }
            else -> {
                if (cond.numericValue == null || !cond.numericValue.isFinite()) {
                    issues.add(RuleValidationIssue("$path.numericValue", "Finite numericValue required"))
                }
                if (cond.matchMode == MatchMode.SIMILARITY) {
                    val tol = cond.tolerance
                    if (tol == null || !tol.value.isFinite() || tol.value <= 0.0) {
                        issues.add(RuleValidationIssue("$path.tolerance", "SIMILARITY requires explicit positive tolerance"))
                    }
                }
            }
        }
    }

    /**
     * Evaluates the entire [ResearchRule] against `latest` (and optional chronological `history`
     * where the last element is the most recent prior frame for `lookbackScans`).
     * Missing/unavailable values NEVER match `0.0`.
     */
    fun evaluateRule(
        rule: ResearchRule,
        latest: EvalTelemetryFrame,
        priorHistory: List<EvalTelemetryFrame> = emptyList()
    ): Boolean {
        val nonEmptyGroups = rule.groups.filter { g -> g.conditions.any { it.enabled } }
        if (nonEmptyGroups.isEmpty()) return false
        val results = nonEmptyGroups.map { group ->
            val active = group.conditions.filter { it.enabled }
            when (group.logic) {
                RuleLogicOp.AND -> active.all { evaluateCondition(it, latest, priorHistory) }
                RuleLogicOp.OR -> active.any { evaluateCondition(it, latest, priorHistory) }
            }
        }
        return when (rule.rootLogic) {
            RuleLogicOp.AND -> results.all { it }
            RuleLogicOp.OR -> results.any { it }
        }
    }

    /**
     * Returns the first active condition field missing from `latest` (or from the required
     * `priorHistory` offset for `DELTA_*`), or `null` if every active input is present & finite.
     */
    fun firstMissingField(
        rule: ResearchRule,
        latest: EvalTelemetryFrame,
        priorHistory: List<EvalTelemetryFrame> = emptyList()
    ): String? {
        for (group in rule.groups) {
            for (cond in group.conditions) {
                if (!cond.enabled) continue
                when (cond.type) {
                    TelemetryFieldType.NUMBER -> {
                        if (cond.operator == ConditionOperator.DELTA_GTE || cond.operator == ConditionOperator.DELTA_LTE) {
                            if (cond.lookbackScans < 1 || priorHistory.size < cond.lookbackScans) {
                                return "${cond.fieldId} (lookback ${cond.lookbackScans})"
                            }
                            if (priorHistory[priorHistory.size - cond.lookbackScans].getNumeric(cond.fieldId) == null) {
                                return cond.fieldId
                            }
                        }
                        if (latest.getNumeric(cond.fieldId) == null) return cond.fieldId
                    }
                    TelemetryFieldType.ENUM -> if (latest.getEnum(cond.fieldId) == null) return cond.fieldId
                    TelemetryFieldType.BOOLEAN -> if (latest.getBoolean(cond.fieldId) == null) return cond.fieldId
                }
            }
        }
        return null
    }

    fun evaluateCondition(
        cond: RuleCondition,
        latest: EvalTelemetryFrame,
        priorHistory: List<EvalTelemetryFrame> = emptyList()
    ): Boolean {
        if (!cond.enabled) return true
        if (cond.fieldId.startsWith("dmiatrl.")) return false
        return when (cond.type) {
            TelemetryFieldType.NUMBER -> {
                if (cond.operator == ConditionOperator.DELTA_GTE || cond.operator == ConditionOperator.DELTA_LTE) {
                    if (cond.lookbackScans < 1 || priorHistory.size < cond.lookbackScans) return false
                    val prev = priorHistory[priorHistory.size - cond.lookbackScans].getNumeric(cond.fieldId) ?: return false
                    val cur = latest.getNumeric(cond.fieldId) ?: return false
                    val delta = cur - prev
                    if (!delta.isFinite()) return false
                    val threshold = cond.numericValue?.takeIf { it.isFinite() } ?: return false
                    return if (cond.operator == ConditionOperator.DELTA_GTE) delta >= threshold else delta <= threshold
                }
                val actual = latest.getNumeric(cond.fieldId) ?: return false
                when (cond.operator) {
                    ConditionOperator.GT -> cond.numericValue?.takeIf { it.isFinite() }?.let { actual > it } ?: false
                    ConditionOperator.GTE -> cond.numericValue?.takeIf { it.isFinite() }?.let { actual >= it } ?: false
                    ConditionOperator.LT -> cond.numericValue?.takeIf { it.isFinite() }?.let { actual < it } ?: false
                    ConditionOperator.LTE -> cond.numericValue?.takeIf { it.isFinite() }?.let { actual <= it } ?: false
                    ConditionOperator.EQ -> cond.numericValue?.takeIf { it.isFinite() }?.let { target ->
                        if (cond.matchMode == MatchMode.SIMILARITY && cond.tolerance != null) {
                            withinTolerance(actual, target, cond.tolerance)
                        } else {
                            abs(actual - target) <= DOUBLE_EPS
                        }
                    } ?: false
                    ConditionOperator.NEQ -> cond.numericValue?.takeIf { it.isFinite() }?.let { abs(actual - it) > DOUBLE_EPS } ?: false
                    ConditionOperator.BETWEEN -> {
                        val lo = cond.minValue?.takeIf { it.isFinite() } ?: return false
                        val hi = cond.maxValue?.takeIf { it.isFinite() } ?: return false
                        actual in lo..hi
                    }
                    ConditionOperator.APPROX_EQ -> {
                        val target = cond.numericValue?.takeIf { it.isFinite() } ?: return false
                        val tol = cond.tolerance ?: return false
                        withinTolerance(actual, target, tol)
                    }
                    else -> false
                }
            }
            TelemetryFieldType.ENUM -> {
                val actual = latest.getEnum(cond.fieldId) ?: return false
                val target = cond.enumValue ?: return false
                when (cond.operator) {
                    ConditionOperator.EQ -> actual == target
                    ConditionOperator.NEQ -> actual != target
                    else -> false
                }
            }
            TelemetryFieldType.BOOLEAN -> {
                val actual = latest.getBoolean(cond.fieldId) ?: return false
                val target = cond.booleanValue ?: return false
                actual == target
            }
        }
    }

    private fun withinTolerance(actual: Double, target: Double, tol: ToleranceSpec): Boolean {
        if (!actual.isFinite() || !target.isFinite() || !tol.value.isFinite() || tol.value <= 0.0) return false
        return when (tol.mode) {
            ToleranceMode.ABSOLUTE -> abs(actual - target) <= tol.value + DOUBLE_EPS
            ToleranceMode.PERCENT -> abs(actual - target) <= abs(target) * (tol.value / 100.0) + DOUBLE_EPS
        }
    }
}
