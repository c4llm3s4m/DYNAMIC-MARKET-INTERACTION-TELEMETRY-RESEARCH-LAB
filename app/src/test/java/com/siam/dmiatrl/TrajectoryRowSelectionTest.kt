package com.siam.dmiatrl

import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.harvester.OutcomeScanPoint
import com.siam.dmiatrl.harvester.OutcomeStatus
import com.siam.dmiatrl.harvester.RecordedTelemetryEvent
import com.siam.dmiatrl.harvester.RecordingStatus
import com.siam.dmiatrl.harvester.TrackedOutcome
import com.siam.dmiatrl.harvester.TrajectoryPoint
import com.siam.dmiatrl.rule.EvalTelemetryFrame
import com.siam.dmiatrl.rule.RuleDirection
import com.siam.dmiatrl.rule.RuleJsonCodec
import com.siam.dmiatrl.rule.RuleValidator
import com.siam.dmiatrl.rule.TrajectoryRowSelector
import com.siam.dmiatrl.telemetry.ConditionOperator
import com.siam.dmiatrl.telemetry.ObservationSourceType
import com.siam.dmiatrl.telemetry.TelemetryAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrajectoryRowSelectionTest {

    private fun sampleEvent(): RecordedTelemetryEvent {
        val baseTs = 1_798_120_000_000L
        return RecordedTelemetryEvent(
            eventId = "ev-101",
            sourceType = ObservationSourceType.RULE_TRIGGERED_CAPTURE,
            ruleId = "r-orig",
            ruleRevision = 2,
            ruleName = "Orig Rule",
            direction = RuleDirection.BULLISH,
            symbol = "BTCUSDT",
            timeframe = Timeframe.M5,
            triggerTimestampMs = baseTs + 300_000L,
            capturedAtMs = baseTs + 300_000L,
            barOpenTimeMs = baseTs + 300_000L,
            barCloseTimeMs = baseTs + 599_999L,
            isClosed = false,
            isClosedBar = false,
            availability = TelemetryAvailability.PARTIAL,
            recordingStatus = RecordingStatus.COMPLETE,
            missingFields = listOf("scanner.oiFundingRatePct"),
            numericValues = mapOf(
                "scanner.livePrice" to 91_200.0,
                "scanner.structuralDirectionScore" to 88.0,
                "scanner.tacticalDirectionScore" to 72.0,
                "dmiatrl.ravv.vwap" to 90_500.0 // Inspect-only indicator — must never become condition
            ),
            enumValues = mapOf(
                "scanner.confirmedStage" to "EARLY BULL",
                "scanner.oiActiveRegime" to "NEW LONGS"
            ),
            booleanValues = mapOf(
                "scanner.isChoppy" to false,
                "scanner.isAPlusLongSignal" to true
            ),
            preTriggerPoints = listOf(
                TrajectoryPoint(
                    timestampMs = baseTs,
                    barOpenTimeMs = baseTs,
                    isClosed = true,
                    price = 90_100.0,
                    numericValues = mapOf("scanner.structuralDirectionScore" to 51.0)
                ),
                TrajectoryPoint(
                    timestampMs = baseTs + 100_000L,
                    barOpenTimeMs = baseTs,
                    isClosed = true,
                    price = 90_400.0,
                    numericValues = mapOf("scanner.structuralDirectionScore" to 63.0)
                ),
                TrajectoryPoint(
                    timestampMs = baseTs + 200_000L,
                    barOpenTimeMs = baseTs,
                    isClosed = true,
                    price = 90_800.0,
                    numericValues = mapOf("scanner.structuralDirectionScore" to 77.0)
                )
            ),
            postTriggerPoints = listOf(
                TrajectoryPoint(
                    timestampMs = baseTs + 400_000L,
                    barOpenTimeMs = baseTs + 300_000L,
                    isClosed = false,
                    price = 91_500.0,
                    numericValues = mapOf("scanner.structuralDirectionScore" to 91.0)
                ),
                TrajectoryPoint(
                    timestampMs = baseTs + 500_000L,
                    barOpenTimeMs = baseTs + 300_000L,
                    isClosed = false,
                    price = 91_900.0,
                    numericValues = mapOf("scanner.structuralDirectionScore" to 94.0)
                ),
                TrajectoryPoint(
                    timestampMs = baseTs + 600_000L,
                    barOpenTimeMs = baseTs + 600_000L,
                    isClosed = true,
                    price = 92_200.0,
                    numericValues = mapOf("scanner.structuralDirectionScore" to 96.0)
                )
            )
        )
    }

    private fun sampleOutcome(): TrackedOutcome {
        val t0 = 1_798_200_000_000L
        return TrackedOutcome(
            outcomeId = "out-42",
            eventId = "ev-42",
            ruleId = "r-42",
            ruleRevision = 3,
            ruleName = "Outcome Rule",
            direction = RuleDirection.BEARISH,
            symbol = "ETHUSDT",
            timeframe = Timeframe.M15,
            status = OutcomeStatus.RESOLVED,
            triggeredAtMs = t0,
            expiresAtMs = t0 + 3_600_000L,
            resolvedAtMs = t0 + 3_600_000L,
            entryPrice = 3_200.0,
            currentPrice = 3_150.0,
            exitPrice = 3_150.0,
            rawReturnPct = -1.56,
            directionalEdgePct = 1.56,
            mfePct = 2.10,
            maePct = -0.45,
            preCount = 1,
            postCount = 1,
            trackOutcomeMinutes = 60,
            scanPoints = listOf(
                OutcomeScanPoint(
                    outcomeId = "out-42",
                    stepOffset = -1,
                    timestampMs = t0 - 60_000L,
                    barOpenTimeMs = t0 - 60_000L,
                    isClosed = true,
                    price = 3_220.0,
                    structuralScore = 44.0,
                    confirmedStage = "CHURN"
                ),
                OutcomeScanPoint(
                    outcomeId = "out-42",
                    stepOffset = 0,
                    timestampMs = t0,
                    barOpenTimeMs = t0,
                    isClosed = false,
                    price = 3_200.0,
                    structuralScore = 25.0,
                    confirmedStage = "EARLY BEAR",
                    consensusLabel = "STRONG BEARISH CONTINUATION"
                ),
                OutcomeScanPoint(
                    outcomeId = "out-42",
                    stepOffset = 1,
                    timestampMs = t0 + 60_000L,
                    barOpenTimeMs = t0,
                    isClosed = false,
                    price = 3_180.0,
                    structuralScore = 18.0,
                    confirmedStage = "ESTABLISHED BEAR"
                )
            )
        )
    }

    @Test
    fun `1 - selecting t-3 retrieves t-3 telemetry not t0`() {
        val ev = sampleEvent()
        val obs = TrajectoryRowSelector.fromRecordedEventRow(ev, -3)
        assertNotNull(obs)
        assertEquals("t-3", obs!!.relativeStepLabel)
        assertEquals(90_100.0, obs.numericValues["scanner.livePrice"]!!, 1e-9)
        assertEquals(51.0, obs.numericValues["scanner.structuralDirectionScore"]!!, 1e-9)
        assertEquals(ev.preTriggerPoints[0].timestampMs, obs.timestampMs)
        assertTrue(obs.enumValues.isEmpty()) // Never pulls t0 enums into t-3!
    }

    @Test
    fun `2 - selecting t+3 retrieves t+3 telemetry not t0`() {
        val ev = sampleEvent()
        val obs = TrajectoryRowSelector.fromRecordedEventRow(ev, 3)
        assertNotNull(obs)
        assertEquals("t+3", obs!!.relativeStepLabel)
        assertEquals(92_200.0, obs.numericValues["scanner.livePrice"]!!, 1e-9)
        assertEquals(96.0, obs.numericValues["scanner.structuralDirectionScore"]!!, 1e-9)
        assertEquals(ev.postTriggerPoints[2].timestampMs, obs.timestampMs)
    }

    @Test
    fun `3 - missing fields remain unavailable without t0 or live fallback`() {
        val ev = sampleEvent()
        val obsPre = TrajectoryRowSelector.fromRecordedEventRow(ev, -2)!!
        val inspected = TrajectoryRowSelector.buildInspectedFields(obsPre)
        val funding = inspected.first { it.fieldId == "scanner.oiFundingRatePct" }
        assertFalse(funding.isAvailable)
        assertNull(funding.actualValueDisplay)
        assertFalse(funding.isRuleCompatible)

        val stage = inspected.first { it.fieldId == "scanner.confirmedStage" }
        assertFalse(stage.isAvailable) // Must NOT fall back to t0 "EARLY BULL"
        assertFalse(stage.isRuleCompatible)
    }

    @Test
    fun `4 - numeric conditions preserve selected exact values and start empty when nothing selected`() {
        val ev = sampleEvent()
        val obs = TrajectoryRowSelector.fromRecordedEventRow(ev, -3)!!
        val emptyDraft = TrajectoryRowSelector.buildDraftRuleFromObservation(obs, emptySet(), RuleDirection.NEUTRAL)
        assertEquals(0, emptyDraft.activeConditionCount)

        val draft = TrajectoryRowSelector.buildDraftRuleFromObservation(
            obs = obs,
            selectedFieldIds = setOf("scanner.structuralDirectionScore"),
            direction = RuleDirection.BULLISH
        )
        val cond = draft.groups.single().conditions.single()
        assertEquals("scanner.structuralDirectionScore", cond.fieldId)
        assertEquals(51.0, cond.numericValue!!, 1e-9)
        assertEquals("51.0", cond.referenceValueRaw)
    }

    @Test
    fun `5 - categorical conditions preserve exact values`() {
        val ev = sampleEvent()
        val obs = TrajectoryRowSelector.fromRecordedEventRow(ev, 0)!!
        val draft = TrajectoryRowSelector.buildDraftRuleFromObservation(
            obs = obs,
            selectedFieldIds = setOf("scanner.confirmedStage"),
            direction = RuleDirection.BULLISH
        )
        val cond = draft.groups.single().conditions.single()
        assertEquals(ConditionOperator.EQ, cond.operator)
        assertEquals("EARLY BULL", cond.enumValue)
        assertEquals("EARLY BULL", cond.referenceValueRaw)
    }

    @Test
    fun `6 - boolean conditions preserve exact values`() {
        val ev = sampleEvent()
        val obs = TrajectoryRowSelector.fromRecordedEventRow(ev, 0)!!
        val draft = TrajectoryRowSelector.buildDraftRuleFromObservation(
            obs = obs,
            selectedFieldIds = setOf("scanner.isChoppy", "scanner.isAPlusLongSignal"),
            direction = RuleDirection.NEUTRAL
        )
        val byField = draft.groups.single().conditions.associateBy { it.fieldId }
        assertEquals(false, byField["scanner.isChoppy"]!!.booleanValue)
        assertEquals(true, byField["scanner.isAPlusLongSignal"]!!.booleanValue)
    }

    @Test
    fun `7 - unsupported and dmiatrl indicator fields cannot become executable conditions`() {
        val ev = sampleEvent()
        val obs = TrajectoryRowSelector.fromRecordedEventRow(ev, 0)!!
        val inspected = TrajectoryRowSelector.buildInspectedFields(obs)
        val ravv = inspected.first { it.fieldId == "dmiatrl.ravv.vwap" }
        assertTrue(ravv.isAvailable)
        assertFalse(ravv.isRuleCompatible)

        val draft = TrajectoryRowSelector.buildDraftRuleFromObservation(
            obs = obs,
            selectedFieldIds = setOf("dmiatrl.ravv.vwap", "scanner.dslOnly.SR_RANGE_POS_50", "scanner.oiFundingRatePct"),
            direction = RuleDirection.NEUTRAL
        )
        assertEquals(0, draft.activeConditionCount)
    }

    @Test
    fun `8 - selected conditions and provenance survive strict JSON round trip`() {
        val ev = sampleEvent()
        val obs = TrajectoryRowSelector.fromRecordedEventRow(ev, -1)!!
        val draft = TrajectoryRowSelector.buildDraftRuleFromObservation(
            obs = obs,
            selectedFieldIds = setOf("scanner.structuralDirectionScore"),
            direction = RuleDirection.BEARISH
        )
        val encoded = RuleJsonCodec.encode(draft)
        val decoded = RuleJsonCodec.decodeAndValidate(encoded)
        assertTrue(decoded is RuleJsonCodec.DecodeResult.Ok)
        val reloaded = (decoded as RuleJsonCodec.DecodeResult.Ok).rule
        assertEquals(ev.eventId, reloaded.provenance?.sourceEventId)
        assertEquals("t-1", reloaded.provenance?.relativeStepLabel)
        assertEquals(obs.sourceType.label, reloaded.provenance?.sourceClassification)
        assertEquals(77.0, reloaded.groups.single().conditions.single().numericValue!!, 1e-9)
        assertEquals(RuleDirection.BEARISH, reloaded.direction)
        assertFalse(reloaded.enabled)
    }

    @Test
    fun `9 - BULLISH BEARISH and NEUTRAL directions stay user assigned without inference`() {
        val out = sampleOutcome() // BEARISH outcome
        val obs = TrajectoryRowSelector.fromOutcomeScanPoint(out, out.scanPoints[1])
        val neutralDraft = TrajectoryRowSelector.buildDraftRuleFromObservation(obs, setOf("scanner.structuralDirectionScore"))
        assertEquals(RuleDirection.NEUTRAL, neutralDraft.direction)
        val bullDraft = TrajectoryRowSelector.buildDraftRuleFromObservation(obs, setOf("scanner.structuralDirectionScore"), RuleDirection.BULLISH)
        assertEquals(RuleDirection.BULLISH, bullDraft.direction)
        val bearDraft = TrajectoryRowSelector.buildDraftRuleFromObservation(obs, setOf("scanner.structuralDirectionScore"), RuleDirection.BEARISH)
        assertEquals(RuleDirection.BEARISH, bearDraft.direction)
    }

    @Test
    fun `10 - draft rule stays disabled until explicitly enabled`() {
        val ev = sampleEvent()
        val obs = TrajectoryRowSelector.fromRecordedEventRow(ev, 0)!!
        val draft = TrajectoryRowSelector.buildDraftRuleFromObservation(
            obs = obs,
            selectedFieldIds = setOf("scanner.structuralDirectionScore"),
            direction = RuleDirection.BULLISH
        )
        assertFalse(draft.enabled)
    }

    @Test
    fun `11 - RuleValidator evaluateRule evaluates saved trajectory row conditions accurately`() {
        val ev = sampleEvent()
        val obs = TrajectoryRowSelector.fromRecordedEventRow(ev, 0)!!
        val draft = TrajectoryRowSelector.buildDraftRuleFromObservation(
            obs = obs,
            selectedFieldIds = setOf("scanner.structuralDirectionScore", "scanner.confirmedStage", "scanner.isChoppy"),
            direction = RuleDirection.BULLISH
        )
        val matchingFrame = EvalTelemetryFrame(
            symbol = "BTCUSDT",
            timeframeApi = "5m",
            timestampMs = 1L,
            numericValues = mapOf("scanner.structuralDirectionScore" to 90.0),
            enumValues = mapOf("scanner.confirmedStage" to "EARLY BULL"),
            booleanValues = mapOf("scanner.isChoppy" to false)
        )
        val nonMatchingFrame = matchingFrame.copy(
            numericValues = mapOf("scanner.structuralDirectionScore" to 50.0)
        )
        val missingFrame = EvalTelemetryFrame(symbol = "BTCUSDT", timeframeApi = "5m", timestampMs = 1L)

        assertTrue(RuleValidator.evaluateRule(draft, matchingFrame))
        assertFalse(RuleValidator.evaluateRule(draft, nonMatchingFrame))
        assertFalse(RuleValidator.evaluateRule(draft, missingFrame))
    }

    @Test
    fun `12 - outcome scan point maps consensusLabel to scanner consensusState and stays editable`() {
        val out = sampleOutcome()
        val obsT0 = TrajectoryRowSelector.fromOutcomeScanPoint(out, out.scanPoints[1])
        val draft = TrajectoryRowSelector.buildDraftRuleFromObservation(
            obs = obsT0,
            selectedFieldIds = setOf("scanner.consensusState"),
            direction = RuleDirection.BEARISH
        )
        val cond = draft.groups.single().conditions.single()
        assertEquals("scanner.consensusState", cond.fieldId)
        assertEquals("STRONG BEARISH CONTINUATION", cond.enumValue)
        assertTrue(RuleValidator.validate(draft).isValid)
    }

    @Test
    fun `13 - out of range stepOffset returns null instead of falling back to t0`() {
        val ev = sampleEvent()
        assertNull(TrajectoryRowSelector.fromRecordedEventRow(ev, -99))
        assertNull(TrajectoryRowSelector.fromRecordedEventRow(ev, 99))
        assertNull(TrajectoryRowSelector.fromRecordedEventRow(ev, -4))
        assertNull(TrajectoryRowSelector.fromRecordedEventRow(ev, 4))
    }

    @Test
    fun `14 - compatibleFieldIds auto-selects all available rule-compatible fields and excludes invalid`() {
        val ev = sampleEvent()
        val obs = TrajectoryRowSelector.fromRecordedEventRow(ev, 0)!!
        val inspected = TrajectoryRowSelector.buildInspectedFields(obs)
        val autoSelected = TrajectoryRowSelector.compatibleFieldIds(inspected)

        assertTrue("scanner.structuralDirectionScore" in autoSelected)
        assertTrue("scanner.tacticalDirectionScore" in autoSelected)
        assertTrue("scanner.confirmedStage" in autoSelected)
        assertTrue("scanner.oiActiveRegime" in autoSelected)
        assertTrue("scanner.isChoppy" in autoSelected)
        assertTrue("scanner.isAPlusLongSignal" in autoSelected)

        // Excluded: missing, unsupported, and inspect-only chart indicators
        assertFalse("scanner.oiFundingRatePct" in autoSelected)
        assertFalse("scanner.dslOnly.SR_RANGE_POS_50" in autoSelected)
        assertFalse("dmiatrl.ravv.vwap" in autoSelected)
    }

    @Test
    fun `15 - auto-selection draft contains exact selected conditions without silent loss`() {
        val ev = sampleEvent()
        val obs = TrajectoryRowSelector.fromRecordedEventRow(ev, 0)!!
        val inspected = TrajectoryRowSelector.buildInspectedFields(obs)
        val autoSelected = TrajectoryRowSelector.compatibleFieldIds(inspected)
        // Simulate user deselecting one field while keeping all others
        val afterDeselect = autoSelected - "scanner.tacticalDirectionScore"

        val draft = TrajectoryRowSelector.buildDraftRuleFromObservation(
            obs = obs,
            selectedFieldIds = afterDeselect,
            direction = RuleDirection.BULLISH
        )
        val builtIds = draft.groups.single().conditions.map { it.fieldId }.toSet()
        assertEquals(afterDeselect, builtIds)
        assertEquals(RuleDirection.BULLISH, draft.direction)
        assertFalse(draft.enabled)
        assertTrue(RuleValidator.validate(draft).isValid)

        val roundTrip = RuleJsonCodec.decodeAndValidate(RuleJsonCodec.encode(draft))
        assertTrue(roundTrip is RuleJsonCodec.DecodeResult.Ok)
        val reloaded = (roundTrip as RuleJsonCodec.DecodeResult.Ok).rule
        assertEquals(afterDeselect, reloaded.groups.single().conditions.map { it.fieldId }.toSet())
    }

    @Test
    fun `16 - capture now single-observation event keeps empty pre and post arrays`() {
        val baseTs = 1_798_120_000_000L
        val captureNow = RecordedTelemetryEvent(
            eventId = "now-1",
            sourceType = ObservationSourceType.DMIATRL_LIVE_CAPTURE,
            symbol = "BTCUSDT",
            timeframe = Timeframe.M5,
            triggerTimestampMs = baseTs,
            capturedAtMs = baseTs,
            barOpenTimeMs = baseTs,
            barCloseTimeMs = baseTs + 299_999L,
            isClosed = false,
            isClosedBar = false,
            numericValues = mapOf("scanner.livePrice" to 91_000.0, "scanner.structuralDirectionScore" to 75.0)
        )
        assertTrue(captureNow.preTriggerPoints.isEmpty())
        assertTrue(captureNow.postTriggerPoints.isEmpty())
        assertNull(TrajectoryRowSelector.fromRecordedEventRow(captureNow, -1))
        assertNull(TrajectoryRowSelector.fromRecordedEventRow(captureNow, 1))
        val t0 = TrajectoryRowSelector.fromRecordedEventRow(captureNow, 0)!!
        assertEquals(75.0, t0.numericValues["scanner.structuralDirectionScore"]!!, 1e-9)
    }

    @Test
    fun `17 - pre and post trajectory rows preserve enums booleans missing fields and real delta seconds`() {
        val baseTs = 1_798_120_000_000L
        val ev = RecordedTelemetryEvent(
            eventId = "ev-full-1",
            sourceType = ObservationSourceType.RULE_TRIGGERED_CAPTURE,
            symbol = "ETHUSDT",
            timeframe = Timeframe.M15,
            triggerTimestampMs = baseTs,
            capturedAtMs = baseTs,
            barOpenTimeMs = baseTs - 900_000L,
            barCloseTimeMs = baseTs - 1L,
            isClosed = true,
            isClosedBar = true,
            numericValues = mapOf("scanner.livePrice" to 3_200.0, "scanner.structuralDirectionScore" to 70.0),
            enumValues = mapOf("scanner.confirmedStage" to "EARLY BULL"),
            preTriggerPoints = listOf(
                TrajectoryPoint(
                    timestampMs = baseTs - 45_000L,
                    barOpenTimeMs = baseTs - 900_000L,
                    isClosed = false,
                    price = 3_180.0,
                    numericValues = mapOf("scanner.livePrice" to 3_180.0, "scanner.structuralDirectionScore" to 62.0),
                    enumValues = mapOf(
                        "scanner.confirmedStage" to "RANGEBOUND / ROTATION",
                        "scanner.oiActiveRegime" to "NEW LONGS",
                        "scanner.ofActiveRegime" to "ASK ABSORPTION"
                    ),
                    booleanValues = mapOf("scanner.isChoppy" to false),
                    missingFields = listOf("Card 3 SMPE")
                )
            ),
            postTriggerPoints = listOf(
                TrajectoryPoint(
                    timestampMs = baseTs + 30_000L,
                    barOpenTimeMs = baseTs,
                    isClosed = false,
                    price = 3_220.0,
                    numericValues = mapOf("scanner.livePrice" to 3_220.0, "scanner.structuralDirectionScore" to 76.0),
                    enumValues = mapOf("scanner.confirmedStage" to "ESTABLISHED BULL")
                )
            )
        )

        val formatted = com.siam.dmiatrl.harvester.TrajectoryFormatter.formatRows(ev)
        assertEquals(3, formatted.size)
        assertEquals("-45s", formatted[0].deltaStepLabel)
        assertEquals("PRE", formatted[0].roleLabel)
        assertEquals("RANGEBOUND / ROTATION", formatted[0].stageText)
        assertEquals("NEW LONGS / ASK ABSORPTION", formatted[0].oiFlowRegimeText)
        assertEquals("1 miss", formatted[0].flagsText)
        assertEquals("TRIG", formatted[1].deltaStepLabel)
        assertEquals("TRIGGER", formatted[1].roleLabel)
        assertEquals("+30s", formatted[2].deltaStepLabel)
        assertEquals("POST", formatted[2].roleLabel)
        assertEquals("ESTABLISHED BULL", formatted[2].stageText)

        val preObs = TrajectoryRowSelector.fromRecordedEventRow(ev, -1)!!
        assertEquals("RANGEBOUND / ROTATION", preObs.enumValues["scanner.confirmedStage"])
        assertEquals(false, preObs.booleanValues["scanner.isChoppy"])
        assertTrue("Card 3 SMPE" in preObs.missingFieldIds)

        val draft = TrajectoryRowSelector.buildDraftRuleFromObservation(
            obs = preObs,
            selectedFieldIds = setOf("scanner.structuralDirectionScore", "scanner.confirmedStage", "scanner.isChoppy"),
            direction = RuleDirection.BEARISH
        )
        assertFalse(draft.enabled)
        assertEquals(RuleDirection.BEARISH, draft.direction)
        val conds = draft.groups.single().conditions.associateBy { it.fieldId }
        assertEquals(62.0, conds["scanner.structuralDirectionScore"]!!.numericValue!!, 1e-9)
        assertEquals("RANGEBOUND / ROTATION", conds["scanner.confirmedStage"]!!.enumValue)
        assertEquals(false, conds["scanner.isChoppy"]!!.booleanValue)
        assertTrue(RuleValidator.validate(draft).isValid)
    }
}
