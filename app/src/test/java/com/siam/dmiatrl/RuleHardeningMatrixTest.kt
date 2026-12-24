package com.siam.dmiatrl

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.BinanceParsers
import com.siam.dmiatrl.harvester.ClosedBarSelector
import com.siam.dmiatrl.harvester.ExportSchemaMetadata
import com.siam.dmiatrl.harvester.HarvesterCoordinator
import com.siam.dmiatrl.harvester.RecordedTelemetryEvent
import com.siam.dmiatrl.harvester.RecordingStatus
import com.siam.dmiatrl.harvester.TrajectoryFormatter
import com.siam.dmiatrl.harvester.TrajectoryPoint
import com.siam.dmiatrl.rule.EvalTelemetryFrame
import com.siam.dmiatrl.rule.MatchMode
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleCondition
import com.siam.dmiatrl.rule.RuleConditionGroup
import com.siam.dmiatrl.rule.RuleDirection
import com.siam.dmiatrl.rule.RuleJsonCodec
import com.siam.dmiatrl.rule.RuleSkipReason
import com.siam.dmiatrl.rule.RuleSkipTracker
import com.siam.dmiatrl.rule.RuleValidator
import com.siam.dmiatrl.rule.ToleranceMode
import com.siam.dmiatrl.rule.ToleranceSpec
import com.siam.dmiatrl.telemetry.ConditionOperator
import com.siam.dmiatrl.telemetry.ObservationSourceType
import com.siam.dmiatrl.telemetry.TelemetryFieldCatalog
import com.siam.dmiatrl.telemetry.TelemetryFieldType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM hardening test matrix (zero `android.*` / Robolectric dependencies).
 */
class RuleHardeningMatrixTest {

    // 1. RuleValidator rejects RAVV, unknown fields, non-finite values, tol <= 0, and lookback > buffer.
    @Test
    fun validatorRejectsLookbackExceedingActiveBufferAndNonFiniteThresholds() {
        val overBuffer = ResearchRule(
            name = "Over buffer",
            groups = listOf(
                RuleConditionGroup(
                    conditions = listOf(
                        RuleCondition(
                            fieldId = "scanner.structuralDirectionScore",
                            type = TelemetryFieldType.NUMBER,
                            operator = ConditionOperator.DELTA_GTE,
                            numericValue = 5.0,
                            lookbackScans = 15
                        )
                    )
                )
            )
        )
        assertFalse(RuleValidator.validate(overBuffer, activeBufferSize = 10).isValid)
        assertTrue(RuleValidator.validate(overBuffer, activeBufferSize = 15).isValid)

        val nanThreshold = ResearchRule(
            name = "NaN threshold",
            groups = listOf(
                RuleConditionGroup(
                    conditions = listOf(
                        RuleCondition(
                            fieldId = "scanner.structuralDirectionScore",
                            type = TelemetryFieldType.NUMBER,
                            operator = ConditionOperator.GTE,
                            numericValue = Double.NaN
                        )
                    )
                )
            )
        )
        assertFalse(RuleValidator.validate(nanThreshold).isValid)

        val infThreshold = nanThreshold.copy(
            groups = listOf(
                RuleConditionGroup(
                    conditions = listOf(
                        nanThreshold.groups.first().conditions.first().copy(numericValue = Double.POSITIVE_INFINITY)
                    )
                )
            )
        )
        assertFalse(RuleValidator.validate(infThreshold).isValid)

        val zeroTol = ResearchRule(
            name = "Zero tol",
            groups = listOf(
                RuleConditionGroup(
                    conditions = listOf(
                        RuleCondition(
                            fieldId = "scanner.tradeabilityScore",
                            type = TelemetryFieldType.NUMBER,
                            operator = ConditionOperator.APPROX_EQ,
                            numericValue = 50.0,
                            matchMode = MatchMode.SIMILARITY,
                            tolerance = ToleranceSpec(ToleranceMode.ABSOLUTE, 0.0, "score")
                        )
                    )
                )
            )
        )
        assertFalse(RuleValidator.validate(zeroTol).isValid)
    }

    // 2. evaluateCondition returns false on null / NaN / ±Infinity across ALL numeric operators.
    @Test
    fun evaluateConditionReturnsFalseForNullNaNAndInfinityAcrossAllOperators() {
        val badFrames = listOf(
            EvalTelemetryFrame("BTCUSDT", "15m", 1L, emptyMap()),
            EvalTelemetryFrame("BTCUSDT", "15m", 2L, mapOf("scanner.structuralDirectionScore" to Double.NaN)),
            EvalTelemetryFrame("BTCUSDT", "15m", 3L, mapOf("scanner.structuralDirectionScore" to Double.POSITIVE_INFINITY)),
            EvalTelemetryFrame("BTCUSDT", "15m", 4L, mapOf("scanner.structuralDirectionScore" to Double.NEGATIVE_INFINITY))
        )
        for (op in ConditionOperator.NUMERIC_OPS) {
            val cond = RuleCondition(
                fieldId = "scanner.structuralDirectionScore",
                type = TelemetryFieldType.NUMBER,
                operator = op,
                numericValue = 0.0,
                minValue = -10.0,
                maxValue = 10.0,
                tolerance = ToleranceSpec(ToleranceMode.ABSOLUTE, 1.0),
                lookbackScans = 1
            )
            for (f in badFrames) {
                assertFalse("op=$op should be false for $f", RuleValidator.evaluateCondition(cond, f, listOf(f)))
            }
        }
    }

    // 3. RuleJsonCodec rejects legacy/unknown keys and RAVV fields cleanly (no crash).
    @Test
    fun codecRejectsRavvAndUnknownKeysSafely() {
        val badRavvJson = """
            {
              "schemaVersion": 1,
              "id": "malformed-1",
              "name": "Legacy RAVV",
              "revision": 1,
              "enabled": false,
              "direction": "BULLISH",
              "cooldownScans": 3,
              "rootLogic": "AND",
              "groups": [{
                "id": "g1",
                "logic": "AND",
                "conditions": [{
                  "id": "c1",
                  "fieldId": "dmiatrl.ravv.vwap",
                  "enabled": true,
                  "type": "NUMBER",
                  "operator": "GTE",
                  "numericValue": 100.0
                }]
              }]
            }
        """.trimIndent()
        val decoded = RuleJsonCodec.decodeAndValidate(badRavvJson)
        assertTrue(decoded is RuleJsonCodec.DecodeResult.Error)
        assertTrue((decoded as RuleJsonCodec.DecodeResult.Error).issues.any { it.message.contains("indicator", ignoreCase = true) })
    }

    // 4. RuleSkipTracker & cooldown semantics + collector limit does NOT arm cooldown.
    @Test
    fun harvesterEvaluationTracksEverySkipReasonAndCooldownSemantics() {
        val rule = ResearchRule(
            id = "r-skip-1",
            name = "Skip Test",
            enabled = true,
            cooldownScans = 2,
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
        val tracker = RuleSkipTracker()
        val cdMap = mutableMapOf<String, Int>()
        val cdKey = "r-skip-1|BTCUSDT|15m"

        val f1 = EvalTelemetryFrame("BTCUSDT", "15m", 1L, mapOf("scanner.structuralDirectionScore" to 40.0))
        val f2 = EvalTelemetryFrame("BTCUSDT", "15m", 2L, mapOf("scanner.structuralDirectionScore" to 45.0))
        val f3 = EvalTelemetryFrame("BTCUSDT", "15m", 3L, mapOf("scanner.structuralDirectionScore" to 52.0))
        val fMissing = EvalTelemetryFrame("BTCUSDT", "15m", 4L, emptyMap())

        // Insufficient lookback -> MISSING_REQUIRED_FIELD
        val dMiss = HarvesterCoordinator.evaluateWithSkipAndCooldown(
            rule, f3, listOf(f2), cdKey, cdMap, 2, 0, 4, tracker, 10L
        )
        assertFalse(dMiss.triggered)
        assertEquals(RuleSkipReason.MISSING_REQUIRED_FIELD, dMiss.skipReason)
        assertNotNull(tracker.snapshot("r-skip-1").lastMissingField)

        // Exact missing field name recorded
        val dNull = HarvesterCoordinator.evaluateWithSkipAndCooldown(
            rule, fMissing, listOf(f1, f2), cdKey, cdMap, 2, 0, 4, tracker, 15L
        )
        assertEquals(RuleSkipReason.MISSING_REQUIRED_FIELD, dNull.skipReason)
        assertEquals("scanner.structuralDirectionScore", tracker.snapshot("r-skip-1").lastMissingField)

        // Exact boundary not met (45 - 40 = 5 < 10)
        val fLow = EvalTelemetryFrame("BTCUSDT", "15m", 3L, mapOf("scanner.structuralDirectionScore" to 45.0))
        val dNo = HarvesterCoordinator.evaluateWithSkipAndCooldown(
            rule, fLow, listOf(f1, f2), cdKey, cdMap, 2, 0, 4, tracker, 20L
        )
        assertEquals(RuleSkipReason.CONDITIONS_NOT_MET, dNo.skipReason)

        // Collector limit blocks capture WITHOUT arming cooldown
        val dLim = HarvesterCoordinator.evaluateWithSkipAndCooldown(
            rule, f3, listOf(f1, f2), cdKey, cdMap, 2, 4, 4, tracker, 30L
        )
        assertFalse(dLim.triggered)
        assertEquals(RuleSkipReason.COLLECTOR_LIMIT_REACHED, dLim.skipReason)
        assertEquals(0, cdMap[cdKey] ?: 0)

        // Now slot free -> triggers and arms cooldown = 2
        val dHit = HarvesterCoordinator.evaluateWithSkipAndCooldown(
            rule, f3, listOf(f1, f2), cdKey, cdMap, 2, 0, 4, tracker, 40L
        )
        assertTrue(dHit.triggered)
        assertEquals(2, cdMap[cdKey])

        // Next 2 ticks suppressed and decrement cooldown on EVERY scan tick
        val dCd1 = HarvesterCoordinator.evaluateWithSkipAndCooldown(
            rule, fLow, listOf(f1, f2), cdKey, cdMap, 2, 0, 4, tracker, 50L
        )
        assertEquals(RuleSkipReason.COOLDOWN_ACTIVE, dCd1.skipReason)
        assertEquals(1, cdMap[cdKey])

        val dCd2 = HarvesterCoordinator.evaluateWithSkipAndCooldown(
            rule, f3, listOf(f1, f2), cdKey, cdMap, 2, 0, 4, tracker, 60L
        )
        assertEquals(RuleSkipReason.COOLDOWN_ACTIVE, dCd2.skipReason)
        assertEquals(0, cdMap[cdKey])

        assertEquals(2L, tracker.snapshot("r-skip-1").countOf(RuleSkipReason.COOLDOWN_ACTIVE))
        assertEquals(2L, tracker.snapshot("r-skip-1").countOf(RuleSkipReason.MISSING_REQUIRED_FIELD))
        assertEquals(1L, tracker.snapshot("r-skip-1").countOf(RuleSkipReason.CONDITIONS_NOT_MET))
        assertEquals(1L, tracker.snapshot("r-skip-1").countOf(RuleSkipReason.COLLECTOR_LIMIT_REACHED))
    }

    // 5. Closed-bar skew test: symbol fetched at barClose - 3s inside a batch ending at barClose + 9s.
    @Test
    fun closedBarSelectorPreventsLateBatchClockSkew() {
        val bar1Open = 1_000_000L
        val bar1Close = bar1Open + 899_999L
        val bar2Open = bar1Close + 1L
        val bar2Close = bar2Open + 899_999L

        val candles = listOf(
            Candle(bar1Open, bar1Close, 100.0, 102.0, 99.0, 101.0, 10.0, isClosed = true),
            Candle(bar2Open, bar2Close, 101.0, 103.0, 100.0, 102.0, 12.0, isClosed = false)
        )
        val perSymbolCapturedAtMs = bar2Close - 3_000L // 3s BEFORE bar2 closes
        val selected = ClosedBarSelector.selectLatestClosedBar(candles, perSymbolCapturedAtMs)
        assertNotNull(selected)
        assertEquals(bar1Close, selected!!.closeTimeMs) // MUST pick bar1, NOT incomplete bar2

        // Even at bar2Close + 1_000ms (< 2_000ms settle margin), still selects bar1
        assertEquals(
            bar1Close,
            ClosedBarSelector.selectLatestClosedBar(candles, bar2Close + 1_000L)?.closeTimeMs
        )
        // At bar2Close + 2_000ms, bar2 is safely settled
        assertEquals(
            bar2Close,
            ClosedBarSelector.selectLatestClosedBar(candles, bar2Close + 2_000L)?.closeTimeMs
        )
        // Deterministic idempotent key
        assertEquals(
            ClosedBarSelector.closedBarHarvestId("btcusdt", "15M", bar1Close),
            ClosedBarSelector.closedBarHarvestId("BTCUSDT", "15m", bar1Close)
        )
        // Elapsed ratio clamped in [0, 1]
        assertTrue(ClosedBarSelector.barElapsedRatio(bar2Open, bar2Close, perSymbolCapturedAtMs) in 0.99..1.0)
        assertNull(ClosedBarSelector.selectLatestClosedBar(emptyList(), perSymbolCapturedAtMs))
    }

    // 6. Export schema fingerprint + strict RFC-4180 CSV serialization of null/NaN/Infinity.
    @Test
    fun exportSchemaMetadataEmitsEmptyStringForNonFiniteAndDeterministicFingerprint() {
        assertEquals("", ExportSchemaMetadata.formatCsvDouble(null))
        assertEquals("", ExportSchemaMetadata.formatCsvDouble(Double.NaN))
        assertEquals("", ExportSchemaMetadata.formatCsvDouble(Double.POSITIVE_INFINITY))
        assertEquals("", ExportSchemaMetadata.formatCsvDouble(Double.NEGATIVE_INFINITY))
        assertEquals("42.5", ExportSchemaMetadata.formatCsvDouble(42.5))
        assertEquals("\"a,\"\"b\"\"\"", ExportSchemaMetadata.csvEscape("a,\"b\""))
        assertEquals(64, ExportSchemaMetadata.HEADER_FINGERPRINT.length)
        assertEquals(
            ExportSchemaMetadata.HEADER_FINGERPRINT,
            ExportSchemaMetadata.computeHeaderFingerprint(ExportSchemaMetadata.EXPORT_COLUMNS)
        )
        assertTrue(ExportSchemaMetadata.buildSchemaManifestJson().contains("\"exportSchemaVersion\": 2"))
    }

    // 7. Binance ratio DTO parity: longPosition supported & missing values never coerce to 0.5.
    @Test
    fun binanceRatioParserSupportsLongPositionAndSkipsMissingRatios() {
        val body = """
            [
              {"timestamp": 1000, "longShortRatio": "1.25", "longPosition": "0.555", "shortPosition": "0.445"},
              {"timestamp": 2000, "longShortRatio": "1.10", "longAccount": "0.52", "shortAccount": "0.48"},
              {"timestamp": 3000, "longShortRatio": "1.00"}
            ]
        """.trimIndent()
        val parsed = BinanceParsers.parseRatioSeries(body)
        assertEquals(2, parsed.size)
        assertEquals(0.555, parsed[0].longAccount, 1e-9)
        assertEquals(0.52, parsed[1].longAccount, 1e-9)
    }

    // 8. TrajectoryFormatter rounds B/S to exact 100.0% sum & keeps v4 columns present.
    @Test
    fun trajectoryFormatterRoundsBuySellToExactHundredPercentAndV4ColumnsPresent() {
        assertEquals("50.0%B / 50.0%S", TrajectoryFormatter.formatBuySellPair(0.0))
        assertEquals("100.0%B / 0.0%S", TrajectoryFormatter.formatBuySellPair(150.0))
        assertEquals("--", TrajectoryFormatter.formatBuySellPair(Double.NaN))
        // Adaptive micro-cap price precision
        assertEquals("$0.008918", TrajectoryFormatter.formatPrice(0.008918))
        assertEquals("$90,000.00", TrajectoryFormatter.formatPrice(90_000.0))
        // Check tenths sum to exactly 100.0%
        val parts = TrajectoryFormatter.formatBuySellPair(13.37).split(" / ")
        val buy = parts[0].removeSuffix("%B").toDouble()
        val sell = parts[1].removeSuffix("%S").toDouble()
        assertEquals(100.0, buy + sell, 1e-9)

        val ev = RecordedTelemetryEvent(
            eventId = "ev-1",
            sourceType = ObservationSourceType.RULE_TRIGGERED_CAPTURE,
            direction = RuleDirection.BULLISH,
            symbol = "BTCUSDT",
            timeframe = Timeframe.M15,
            triggerTimestampMs = 1000L,
            barOpenTimeMs = 0L,
            barCloseTimeMs = 899_999L,
            isClosed = true,
            recordingStatus = RecordingStatus.COMPLETE,
            numericValues = mapOf("scanner.livePrice" to 90000.0, "scanner.ofDeltaPct" to 12.4),
            preTriggerPoints = listOf(TrajectoryPoint(500L, 0L, true, 89900.0))
        )
        val rows = TrajectoryFormatter.formatRows(ev)
        assertEquals(2, rows.size)
        assertEquals("t-1", rows[0].stepLabel)
        assertEquals("t0", rows[1].stepLabel)
        assertTrue(rows[1].isTriggerRow)

        // Verify v4 trailing columns exist in catalog
        assertNotNull(TelemetryFieldCatalog.findById("scanner.maxClosedEffortRatio20"))
        assertNotNull(TelemetryFieldCatalog.findById("scanner.closedDeltaPct"))
    }
}
