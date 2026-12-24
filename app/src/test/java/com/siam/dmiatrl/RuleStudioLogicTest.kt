package com.siam.dmiatrl

import com.siam.dmiatrl.chart.selection.ChartSelection
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.rule.MatchMode
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleAnchorProvenance
import com.siam.dmiatrl.rule.RuleCondition
import com.siam.dmiatrl.rule.RuleConditionGroup
import com.siam.dmiatrl.rule.RuleDirection
import com.siam.dmiatrl.rule.RuleJsonCodec
import com.siam.dmiatrl.rule.RuleLogicOp
import com.siam.dmiatrl.rule.RuleValidator
import com.siam.dmiatrl.rule.ToleranceMode
import com.siam.dmiatrl.rule.ToleranceSpec
import com.siam.dmiatrl.telemetry.ConditionOperator
import com.siam.dmiatrl.telemetry.TelemetryAvailability
import com.siam.dmiatrl.telemetry.TelemetryFieldType
import com.siam.dmiatrl.telemetry.TelemetrySnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleStudioLogicTest {

    private fun sampleSnapshot() = TelemetrySnapshot(
        observationId = "obs-1",
        symbol = "BTCUSDT",
        timeframe = Timeframe.M15,
        barOpenTimeMs = 1_700_000_000_000L,
        barCloseTimeMs = 1_700_000_899_999L,
        capturedAtMs = 1_700_000_905_000L,
        captureLagMs = 5_001L,
        schemaVersion = 4,
        calculatorTag = "V5-ClosedBar-Harvest-v1",
        sourceName = "fixture.csv",
        numericValues = mapOf(
            "scanner.structuralDirectionScore" to 78.0,
            "scanner.oiDeltaPercent" to 1.4
        ),
        enumValues = mapOf(
            "scanner.confirmedStage" to "EARLY BULL"
        ),
        booleanValues = mapOf(
            "scanner.isAPlusLongSignal" to false
        )
    )

    @Test
    fun jsonRoundTrip_preservesCanonicalRuleAndProvenance() {
        val anchor = RuleAnchorProvenance.fromSelection(
            selection = ChartSelection.CandleSelection(
                symbol = "BTCUSDT",
                timeframe = Timeframe.M15,
                openTimeMs = 1_700_000_000_000L,
                closeTimeMs = 1_700_000_899_999L,
                open = 100.0,
                high = 105.0,
                low = 99.0,
                close = 104.0,
                volume = 50.0,
                isClosed = true
            ),
            observationIds = listOf("obs-1"),
            availability = TelemetryAvailability.AVAILABLE,
            sourceSummary = "fixture.csv"
        )
        val rule = ResearchRule(
            id = "rule-1",
            name = "Early Bull Probe",
            direction = RuleDirection.BULLISH,
            symbolScope = "BTCUSDT",
            timeframeScope = Timeframe.M15,
            rootLogic = RuleLogicOp.AND,
            groups = listOf(
                RuleConditionGroup(
                    id = "g1",
                    logic = RuleLogicOp.AND,
                    conditions = listOf(
                        RuleCondition(
                            id = "c1",
                            fieldId = "scanner.structuralDirectionScore",
                            type = TelemetryFieldType.NUMBER,
                            operator = ConditionOperator.APPROX_EQ,
                            numericValue = 80.0,
                            matchMode = MatchMode.SIMILARITY,
                            tolerance = ToleranceSpec(ToleranceMode.ABSOLUTE, 5.0, "score")
                        ),
                        RuleCondition(
                            id = "c2",
                            fieldId = "scanner.confirmedStage",
                            type = TelemetryFieldType.ENUM,
                            operator = ConditionOperator.EQ,
                            enumValue = "EARLY BULL"
                        ),
                        RuleCondition(
                            id = "c3",
                            fieldId = "dmiatrl.tsi.tsi",
                            type = TelemetryFieldType.NUMBER,
                            operator = ConditionOperator.BETWEEN,
                            minValue = 60.0,
                            maxValue = 90.0
                        )
                    )
                )
            ),
            provenance = anchor,
            createdAtMs = 1000L,
            updatedAtMs = 2000L
        )
        val json = RuleJsonCodec.encode(rule)
        val decoded = RuleJsonCodec.decodeAndValidate(json)
        assertTrue(decoded is RuleJsonCodec.DecodeResult.Ok)
        assertEquals(rule, (decoded as RuleJsonCodec.DecodeResult.Ok).rule)
    }

    @Test
    fun strictCodec_rejectsUnknownKeys_andUnsupportedFields() {
        val withUnknownKey = """{"schemaVersion":1,"id":"r1","name":"Bad","bogusField":123}"""
        assertTrue(RuleJsonCodec.decodeAndValidate(withUnknownKey) is RuleJsonCodec.DecodeResult.Error)

        val unsupportedRule = ResearchRule(
            id = "r2",
            name = "DSL Only",
            groups = listOf(
                RuleConditionGroup(
                    id = "g1",
                    conditions = listOf(
                        RuleCondition(
                            id = "c1",
                            fieldId = "scanner.dslOnly.PAZ_BLEND_AB",
                            type = TelemetryFieldType.NUMBER,
                            operator = ConditionOperator.GTE,
                            numericValue = 0.2
                        )
                    )
                )
            )
        )
        val res = RuleValidator.validate(unsupportedRule)
        assertFalse(res.isValid)
        assertTrue(res.issues.any { it.message.contains("Unsupported field") })
    }

    @Test
    fun matcher_enforcesSimilarityTolerances_andMissingNeverMatchesZero() {
        val snap = sampleSnapshot()

        val absOk = RuleCondition(
            fieldId = "scanner.structuralDirectionScore",
            type = TelemetryFieldType.NUMBER,
            operator = ConditionOperator.APPROX_EQ,
            numericValue = 80.0,
            matchMode = MatchMode.SIMILARITY,
            tolerance = ToleranceSpec(ToleranceMode.ABSOLUTE, 2.0, "score")
        )
        assertTrue(RuleValidator.evaluateCondition(absOk, snap))

        val pctFail = RuleCondition(
            fieldId = "scanner.oiDeltaPercent",
            type = TelemetryFieldType.NUMBER,
            operator = ConditionOperator.APPROX_EQ,
            numericValue = 2.0,
            matchMode = MatchMode.SIMILARITY,
            tolerance = ToleranceSpec(ToleranceMode.PERCENT, 10.0, "%")
        )
        assertFalse(RuleValidator.evaluateCondition(pctFail, snap))

        // Missing value MUST NEVER match 0.0
        val missingZeroCheck = RuleCondition(
            fieldId = "scanner.closedDeltaPct",
            type = TelemetryFieldType.NUMBER,
            operator = ConditionOperator.EQ,
            numericValue = 0.0
        )
        assertFalse(RuleValidator.evaluateCondition(missingZeroCheck, snap))

        // Invalid enum similarity rejected
        val invalidEnumSim = ResearchRule(
            id = "r3",
            name = "Enum Sim",
            groups = listOf(
                RuleConditionGroup(
                    id = "g1",
                    conditions = listOf(
                        RuleCondition(
                            id = "c1",
                            fieldId = "scanner.confirmedStage",
                            type = TelemetryFieldType.ENUM,
                            operator = ConditionOperator.EQ,
                            enumValue = "EARLY BULL",
                            matchMode = MatchMode.SIMILARITY
                        )
                    )
                )
            )
        )
        assertFalse(RuleValidator.validate(invalidEnumSim).isValid)
    }
}
