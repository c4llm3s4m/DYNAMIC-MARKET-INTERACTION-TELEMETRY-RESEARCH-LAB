package com.siam.dmiatrl

import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.harvester.HarvestSessionConfig
import com.siam.dmiatrl.rule.EvalTelemetryFrame
import com.siam.dmiatrl.rule.MatchMode
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleCondition
import com.siam.dmiatrl.rule.RuleConditionGroup
import com.siam.dmiatrl.rule.RuleDirection
import com.siam.dmiatrl.rule.RuleJsonCodec
import com.siam.dmiatrl.rule.RuleLogicOp
import com.siam.dmiatrl.rule.RuleValidator
import com.siam.dmiatrl.rule.ToleranceMode
import com.siam.dmiatrl.rule.ToleranceSpec
import com.siam.dmiatrl.telemetry.ConditionOperator
import com.siam.dmiatrl.telemetry.TelemetryFieldCatalog
import com.siam.dmiatrl.telemetry.TelemetryFieldType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleHarvesterLogicTest {

    @Test
    fun allChartIndicatorFieldsAreStrictlyRejectedFromCatalogValidatorAndEvaluator() {
        assertTrue(TelemetryFieldCatalog.allFields.none { it.id.startsWith("dmiatrl.") })

        for (badField in listOf("dmiatrl.ravv.adx", "dmiatrl.tsi.tsi", "dmiatrl.rit.rawMovePct")) {
            val badRule = ResearchRule(
                name = "Illegal Indicator Rule",
                groups = listOf(
                    RuleConditionGroup(
                        conditions = listOf(
                            RuleCondition(
                                fieldId = badField,
                                type = TelemetryFieldType.NUMBER,
                                operator = ConditionOperator.GTE,
                                numericValue = 25.0
                            )
                        )
                    )
                )
            )
            val validation = RuleValidator.validate(badRule)
            assertFalse("$badField must be rejected", validation.isValid)
            assertTrue(validation.issues.any { it.message.contains("indicator", ignoreCase = true) })

            val frame = EvalTelemetryFrame(
                symbol = "BTCUSDT",
                timeframeApi = "15m",
                timestampMs = 1_000_000L,
                numericValues = mapOf(badField to 50.0)
            )
            assertFalse(RuleValidator.evaluateRule(badRule, frame))
        }
    }

    @Test
    fun ruleJsonRoundTripPreservesCanonicalStructureAndRejectsUnknownFields() {
        val rule = ResearchRule(
            id = "rule-rt-1",
            name = "Round Trip Check",
            revision = 2,
            enabled = false,
            direction = RuleDirection.BULLISH,
            symbolScope = "BTCUSDT",
            timeframeScope = Timeframe.M15,
            cooldownScans = 5,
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
                            operator = ConditionOperator.BETWEEN,
                            minValue = 55.0,
                            maxValue = 85.0
                        ),
                        RuleCondition(
                            id = "c2",
                            fieldId = "scanner.ofDeltaPct",
                            type = TelemetryFieldType.NUMBER,
                            operator = ConditionOperator.APPROX_EQ,
                            numericValue = 25.0,
                            matchMode = MatchMode.SIMILARITY,
                            tolerance = ToleranceSpec(ToleranceMode.ABSOLUTE, 5.0, "%")
                        ),
                        RuleCondition(
                            id = "c3",
                            fieldId = "scanner.confirmedStage",
                            type = TelemetryFieldType.ENUM,
                            operator = ConditionOperator.EQ,
                            enumValue = "EARLY BULL"
                        )
                    )
                )
            )
        )
        val encoded = RuleJsonCodec.encode(rule)
        val decoded = RuleJsonCodec.decodeAndValidate(encoded)
        assertTrue(decoded is RuleJsonCodec.DecodeResult.Ok)
        assertEquals(rule, (decoded as RuleJsonCodec.DecodeResult.Ok).rule)

        val unknownFieldJson = encoded.replace("\"schemaVersion\": 1", "\"schemaVersion\": 1,\n\"unexpected\": true")
        assertTrue(RuleJsonCodec.decodeAndValidate(unknownFieldJson) is RuleJsonCodec.DecodeResult.Error)
    }

    @Test
    fun missingValuesNeverMatchZeroAndEmptyGroupsEvaluateFalse() {
        val emptyRule = ResearchRule(name = "Empty", groups = listOf(RuleConditionGroup(conditions = emptyList())))
        val frame = EvalTelemetryFrame("BTCUSDT", "15m", 10_000L, numericValues = emptyMap())
        assertFalse(RuleValidator.evaluateRule(emptyRule, frame))

        val zeroRule = ResearchRule(
            name = "Zero check",
            groups = listOf(
                RuleConditionGroup(
                    conditions = listOf(
                        RuleCondition(
                            fieldId = "scanner.structuralDirectionScore",
                            type = TelemetryFieldType.NUMBER,
                            operator = ConditionOperator.EQ,
                            numericValue = 0.0
                        )
                    )
                )
            )
        )
        assertFalse(RuleValidator.evaluateRule(zeroRule, frame))

        val nanFrame = EvalTelemetryFrame(
            "BTCUSDT", "15m", 10_000L,
            numericValues = mapOf("scanner.structuralDirectionScore" to Double.NaN)
        )
        assertFalse(RuleValidator.evaluateRule(zeroRule, nanFrame))

        val actualZero = EvalTelemetryFrame(
            "BTCUSDT", "15m", 10_000L,
            numericValues = mapOf("scanner.structuralDirectionScore" to 0.0)
        )
        assertTrue(RuleValidator.evaluateRule(zeroRule, actualZero))
    }

    @Test
    fun lookbackDeltaAndSimilarityToleranceEvaluateDeterministically() {
        val deltaRule = ResearchRule(
            name = "Score Expansion",
            groups = listOf(
                RuleConditionGroup(
                    conditions = listOf(
                        RuleCondition(
                            fieldId = "scanner.structuralDirectionScore",
                            type = TelemetryFieldType.NUMBER,
                            operator = ConditionOperator.DELTA_GTE,
                            numericValue = 10.0,
                            lookbackScans = 2
                        )
                    )
                )
            )
        )
        assertTrue(RuleValidator.validate(deltaRule).isValid)

        val f1 = EvalTelemetryFrame("BTCUSDT", "15m", 1L, mapOf("scanner.structuralDirectionScore" to 40.0))
        val f2 = EvalTelemetryFrame("BTCUSDT", "15m", 2L, mapOf("scanner.structuralDirectionScore" to 44.0))
        val f3 = EvalTelemetryFrame("BTCUSDT", "15m", 3L, mapOf("scanner.structuralDirectionScore" to 52.0))

        // Insufficient lookback -> false
        assertFalse(RuleValidator.evaluateRule(deltaRule, f3, listOf(f2)))
        // f3 - f1 = 12 >= 10 -> true
        assertTrue(RuleValidator.evaluateRule(deltaRule, f3, listOf(f1, f2)))

        val simRule = ResearchRule(
            name = "Similarity Check",
            groups = listOf(
                RuleConditionGroup(
                    conditions = listOf(
                        RuleCondition(
                            fieldId = "scanner.tradeabilityScore",
                            type = TelemetryFieldType.NUMBER,
                            operator = ConditionOperator.APPROX_EQ,
                            numericValue = 50.0,
                            matchMode = MatchMode.SIMILARITY,
                            tolerance = ToleranceSpec(ToleranceMode.PERCENT, 10.0, "score")
                        )
                    )
                )
            )
        )
        assertTrue(RuleValidator.evaluateRule(simRule, EvalTelemetryFrame("BTCUSDT", "15m", 1L, mapOf("scanner.tradeabilityScore" to 54.5))))
        assertFalse(RuleValidator.evaluateRule(simRule, EvalTelemetryFrame("BTCUSDT", "15m", 1L, mapOf("scanner.tradeabilityScore" to 56.0))))
    }

    @Test
    fun harvestSessionConfigEnforcesStrictBoundsAndRulesDefaultDisabled() {
        val fresh = ResearchRule(name = "Fresh Rule")
        assertFalse(fresh.enabled)
        assertEquals("Draft", fresh.statusLabel)

        val excessive = HarvestSessionConfig(
            preTriggerPoints = 500,
            postTriggerPoints = 999,
            samplingIntervalMs = 100L,
            cooldownScans = -5,
            maxConcurrentRecordings = 50,
            maxRamBufferPoints = 1_000,
            retentionDays = 9_999
        ).bounded()

        assertEquals(30, excessive.preTriggerPoints)
        assertEquals(30, excessive.postTriggerPoints)
        assertEquals(5_000L, excessive.samplingIntervalMs)
        assertEquals(0, excessive.cooldownScans)
        assertEquals(8, excessive.maxConcurrentRecordings)
        assertEquals(60, excessive.maxRamBufferPoints)
        assertEquals(365, excessive.retentionDays)
    }

    @Test
    fun invalidEnumSimilarityAndMissingLookbackAreRejected() {
        val enumSim = ResearchRule(
            name = "Bad Enum Sim",
            groups = listOf(
                RuleConditionGroup(
                    conditions = listOf(
                        RuleCondition(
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
        assertFalse(RuleValidator.validate(enumSim).isValid)

        val badDelta = ResearchRule(
            name = "Bad Delta Lookback",
            groups = listOf(
                RuleConditionGroup(
                    conditions = listOf(
                        RuleCondition(
                            fieldId = "scanner.structuralDirectionScore",
                            type = TelemetryFieldType.NUMBER,
                            operator = ConditionOperator.DELTA_GTE,
                            numericValue = 5.0,
                            lookbackScans = 0
                        )
                    )
                )
            )
        )
        assertFalse(RuleValidator.validate(badDelta).isValid)
    }
}
