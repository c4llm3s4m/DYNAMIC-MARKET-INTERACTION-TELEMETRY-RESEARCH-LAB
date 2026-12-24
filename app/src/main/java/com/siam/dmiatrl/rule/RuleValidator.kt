package com.siam.dmiatrl.rule

import com.siam.dmiatrl.telemetry.ConditionOperator
import com.siam.dmiatrl.telemetry.IndicatorBarSnapshot
import com.siam.dmiatrl.telemetry.TelemetryFieldCatalog
import com.siam.dmiatrl.telemetry.TelemetryFieldType
import com.siam.dmiatrl.telemetry.TelemetrySnapshot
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

/**
 * Strict validator and pure exact/similarity condition matcher for [ResearchRule].
 *
 * Guarantees:
 * - Never coerces missing/null/NaN telemetry values to `0.0`.
 * - Never infers direction or scores implicitly.
 * - Rejects unknown, unsupported, or type-mismatched fields with actionable errors.
 * - Requires explicit positive tolerance for `APPROX_EQ` / `SIMILARITY` matching.
 */
object RuleValidator {

    private const val DOUBLE_EPS = 1e-9

    fun validate(rule: ResearchRule): RuleValidationResult {
        val issues = ArrayList<RuleValidationIssue>()

        if (rule.schemaVersion != ResearchRule.CURRENT_SCHEMA_VERSION) {
            issues.add(
                RuleValidationIssue(
                    "schemaVersion",
                    "Unsupported rule schemaVersion=${rule.schemaVersion} (expected ${ResearchRule.CURRENT_SCHEMA_VERSION})"
                )
            )
        }
        if (rule.id.isBlank()) {
            issues.add(RuleValidationIssue("id", "Rule id must not be blank"))
        }
        if (rule.name.isBlank()) {
            issues.add(RuleValidationIssue("name", "Rule name must not be blank"))
        }
        if (rule.revision < 1) {
            issues.add(RuleValidationIssue("revision", "Rule revision must be >= 1"))
        }

        val seenConditionIds = HashSet<String>()
        rule.groups.forEachIndexed { gIdx, group ->
            group.conditions.forEachIndexed { cIdx, cond ->
                val path = "groups[$gIdx].conditions[$cIdx]"
                if (cond.id.isBlank()) {
                    issues.add(RuleValidationIssue("$path.id", "Condition id must not be blank"))
                } else if (!seenConditionIds.add(cond.id)) {
                    issues.add(RuleValidationIssue("$path.id", "Duplicate condition id '${cond.id}'"))
                }

                val fieldDef = TelemetryFieldCatalog.findById(cond.fieldId)
                if (fieldDef == null) {
                    issues.add(RuleValidationIssue("$path.fieldId", "Unknown field '${cond.fieldId}'"))
                    return@forEachIndexed
                }
                if (!fieldDef.supported) {
                    issues.add(
                        RuleValidationIssue(
                            "$path.fieldId",
                            "Unsupported field '${cond.fieldId}': ${fieldDef.unsupportedReason ?: "not available in CSV v4"}"
                        )
                    )
                    return@forEachIndexed
                }
                if (cond.type != fieldDef.type) {
                    issues.add(
                        RuleValidationIssue(
                            "$path.type",
                            "Field '${cond.fieldId}' expects type ${fieldDef.type}, got ${cond.type}"
                        )
                    )
                }
                if (cond.operator !in fieldDef.supportedOperators) {
                    issues.add(
                        RuleValidationIssue(
                            "$path.operator",
                            "Operator ${cond.operator} is not supported for ${fieldDef.type} field '${cond.fieldId}'"
                        )
                    )
                }

                when (fieldDef.type) {
                    TelemetryFieldType.NUMBER -> validateNumericCondition(path, cond, issues)
                    TelemetryFieldType.ENUM -> validateEnumCondition(path, cond, fieldDef.enumValues, issues)
                    TelemetryFieldType.BOOLEAN -> validateBooleanCondition(path, cond, issues)
                }
            }
        }

        return RuleValidationResult(issues)
    }

    private fun validateNumericCondition(
        path: String,
        cond: RuleCondition,
        issues: MutableList<RuleValidationIssue>
    ) {
        when (cond.operator) {
            ConditionOperator.BETWEEN -> {
                val lo = cond.minValue
                val hi = cond.maxValue
                if (lo == null || !lo.isFinite()) {
                    issues.add(RuleValidationIssue("$path.minValue", "BETWEEN requires a finite minValue"))
                }
                if (hi == null || !hi.isFinite()) {
                    issues.add(RuleValidationIssue("$path.maxValue", "BETWEEN requires a finite maxValue"))
                }
                if (lo != null && hi != null && lo.isFinite() && hi.isFinite() && lo > hi) {
                    issues.add(RuleValidationIssue(path, "minValue ($lo) must be <= maxValue ($hi)"))
                }
            }
            ConditionOperator.APPROX_EQ -> {
                val v = cond.numericValue
                if (v == null || !v.isFinite()) {
                    issues.add(RuleValidationIssue("$path.numericValue", "APPROX_EQ requires a finite numericValue"))
                }
                val tol = cond.tolerance
                if (tol == null || !tol.value.isFinite() || tol.value <= 0.0) {
                    issues.add(RuleValidationIssue("$path.tolerance", "APPROX_EQ requires explicit positive tolerance"))
                }
            }
            else -> {
                val v = cond.numericValue
                if (v == null || !v.isFinite()) {
                    issues.add(RuleValidationIssue("$path.numericValue", "${cond.operator} requires a finite numericValue"))
                }
                if (cond.matchMode == MatchMode.SIMILARITY) {
                    val tol = cond.tolerance
                    if (tol == null || !tol.value.isFinite() || tol.value <= 0.0) {
                        issues.add(
                            RuleValidationIssue("$path.tolerance", "SIMILARITY mode requires explicit positive tolerance")
                        )
                    }
                }
            }
        }
    }

    private fun validateEnumCondition(
        path: String,
        cond: RuleCondition,
        validLiterals: List<String>,
        issues: MutableList<RuleValidationIssue>
    ) {
        val v = cond.enumValue
        if (v.isNullOrBlank()) {
            issues.add(RuleValidationIssue("$path.enumValue", "Enum condition requires non-empty enumValue"))
        } else if (validLiterals.isNotEmpty() && v !in validLiterals) {
            issues.add(
                RuleValidationIssue(
                    "$path.enumValue",
                    "Invalid literal '$v' for '${cond.fieldId}'. Valid: ${validLiterals.joinToString(" | ")}"
                )
            )
        }
        if (cond.matchMode == MatchMode.SIMILARITY) {
            issues.add(
                RuleValidationIssue(
                    "$path.matchMode",
                    "Enum fields match exactly; SIMILARITY mode is not supported for '${cond.fieldId}'"
                )
            )
        }
    }

    private fun validateBooleanCondition(
        path: String,
        cond: RuleCondition,
        issues: MutableList<RuleValidationIssue>
    ) {
        if (cond.booleanValue == null) {
            issues.add(RuleValidationIssue("$path.booleanValue", "Boolean condition requires booleanValue (true/false)"))
        }
        if (cond.matchMode == MatchMode.SIMILARITY) {
            issues.add(
                RuleValidationIssue(
                    "$path.matchMode",
                    "Boolean fields match exactly; SIMILARITY mode is not supported for '${cond.fieldId}'"
                )
            )
        }
    }

    /**
     * Pure deterministic matcher used strictly by unit tests and optional preview checks.
     * Missing values ALWAYS return `false` (never coerced to `0.0`).
     */
    fun evaluateCondition(
        cond: RuleCondition,
        snapshot: TelemetrySnapshot?,
        indicatorSnapshot: IndicatorBarSnapshot? = null
    ): Boolean {
        if (!cond.enabled) return true
        return when (cond.type) {
            TelemetryFieldType.NUMBER -> {
                val actual = indicatorSnapshot?.numericValues?.get(cond.fieldId)?.takeIf { it.isFinite() }
                    ?: snapshot?.getNumeric(cond.fieldId)
                    ?: return false
                when (cond.operator) {
                    ConditionOperator.GT -> cond.numericValue?.let { actual > it } ?: false
                    ConditionOperator.GTE -> cond.numericValue?.let { actual >= it } ?: false
                    ConditionOperator.LT -> cond.numericValue?.let { actual < it } ?: false
                    ConditionOperator.LTE -> cond.numericValue?.let { actual <= it } ?: false
                    ConditionOperator.EQ -> cond.numericValue?.let { target ->
                        if (cond.matchMode == MatchMode.SIMILARITY && cond.tolerance != null) {
                            withinTolerance(actual, target, cond.tolerance)
                        } else {
                            abs(actual - target) <= DOUBLE_EPS
                        }
                    } ?: false
                    ConditionOperator.NEQ -> cond.numericValue?.let { abs(actual - it) > DOUBLE_EPS } ?: false
                    ConditionOperator.BETWEEN -> {
                        val lo = cond.minValue ?: return false
                        val hi = cond.maxValue ?: return false
                        actual in lo..hi
                    }
                    ConditionOperator.APPROX_EQ -> {
                        val target = cond.numericValue ?: return false
                        val tol = cond.tolerance ?: return false
                        withinTolerance(actual, target, tol)
                    }
                }
            }
            TelemetryFieldType.ENUM -> {
                val actual = indicatorSnapshot?.enumValues?.get(cond.fieldId)
                    ?: snapshot?.getEnum(cond.fieldId)
                    ?: return false
                val target = cond.enumValue ?: return false
                when (cond.operator) {
                    ConditionOperator.EQ -> actual == target
                    ConditionOperator.NEQ -> actual != target
                    else -> false
                }
            }
            TelemetryFieldType.BOOLEAN -> {
                val actual = indicatorSnapshot?.booleanValues?.get(cond.fieldId)
                    ?: snapshot?.getBoolean(cond.fieldId)
                    ?: return false
                val target = cond.booleanValue ?: return false
                actual == target
            }
        }
    }

    private fun withinTolerance(actual: Double, target: Double, tol: ToleranceSpec): Boolean {
        if (!actual.isFinite() || !target.isFinite() || !tol.value.isFinite() || tol.value <= 0.0) return false
        return when (tol.mode) {
            ToleranceMode.ABSOLUTE -> abs(actual - target) <= tol.value + DOUBLE_EPS
            ToleranceMode.PERCENT -> {
                val allowed = abs(target) * (tol.value / 100.0)
                abs(actual - target) <= allowed + DOUBLE_EPS
            }
        }
    }
}
