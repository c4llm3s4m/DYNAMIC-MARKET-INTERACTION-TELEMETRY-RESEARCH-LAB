package com.siam.dmiatrl

import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.harvester.OutcomeMath
import com.siam.dmiatrl.harvester.OutcomeScanPoint
import com.siam.dmiatrl.harvester.OutcomeStatus
import com.siam.dmiatrl.harvester.OutcomeTrajectoryFormatter
import com.siam.dmiatrl.harvester.TrackedOutcome
import com.siam.dmiatrl.rule.RuleDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutcomeTrackingTest {

    @Test
    fun directionalEdgeAndNeutralExclusionFromSummaryStats() {
        val rawUp = OutcomeMath.computeRawReturnPct(100.0, 105.0)!!
        assertEquals(5.0, rawUp, 1e-9)
        assertEquals(5.0, OutcomeMath.computeDirectionalEdgePct(RuleDirection.BULLISH, rawUp)!!, 1e-9)
        assertEquals(-5.0, OutcomeMath.computeDirectionalEdgePct(RuleDirection.BEARISH, rawUp)!!, 1e-9)
        assertNull(OutcomeMath.computeDirectionalEdgePct(RuleDirection.NEUTRAL, rawUp))
        assertNull(OutcomeMath.computeRawReturnPct(0.0, 100.0))
        assertNull(OutcomeMath.computeRawReturnPct(100.0, Double.NaN))

        val outcomes = listOf(
            sampleOutcome("o1", RuleDirection.BULLISH, OutcomeStatus.RESOLVED, edge = 4.0),
            sampleOutcome("o2", RuleDirection.BEARISH, OutcomeStatus.RESOLVED, edge = -2.0),
            sampleOutcome("o3", RuleDirection.NEUTRAL, OutcomeStatus.RESOLVED, edge = null),
            sampleOutcome("o4", RuleDirection.BULLISH, OutcomeStatus.PENDING, edge = 10.0),
            sampleOutcome("o5", RuleDirection.BEARISH, OutcomeStatus.INTERRUPTED, edge = 8.0)
        )
        val summary = OutcomeMath.computeSummary(outcomes)
        assertEquals(5, summary.trackedCount)
        assertEquals(1, summary.pendingCount)
        assertEquals(3, summary.resolvedCount) // 3 resolved total (incl. NEUTRAL)
        assertEquals(1, summary.interruptedCount)
        // Win rate & avg edge use ONLY resolved directional outcomes (o1=+4, o2=-2) -> 50% win, +1.0% avg
        assertEquals(50.0, summary.winRatePct!!, 1e-9)
        assertEquals(1.0, summary.avgEdgePct!!, 1e-9)
    }

    @Test
    fun mfeAndMaeTrackDirectionalExcursionsMonotonically() {
        var mfe: Double? = null
        var mae: Double? = null
        for (edge in listOf(0.5, 2.3, -1.1, 1.4, -0.2)) {
            mfe = OutcomeMath.updatedMfe(mfe, edge)
            mae = OutcomeMath.updatedMae(mae, edge)
        }
        assertEquals(2.3, mfe!!, 1e-9)
        assertEquals(-1.1, mae!!, 1e-9)
        assertEquals(2.3, OutcomeMath.updatedMfe(mfe, Double.NaN)!!, 1e-9)
    }

    @Test
    fun tenColumnFormatterFallsBackToDoubleDashAndExportsCleanCsv() {
        val pts = listOf(
            OutcomeScanPoint(
                outcomeId = "o1",
                stepOffset = -1,
                timestampMs = 1_000L,
                barOpenTimeMs = 0L,
                isClosed = true,
                price = 90_000.0
            ),
            OutcomeScanPoint(
                outcomeId = "o1",
                stepOffset = 0,
                timestampMs = 6_000L,
                barOpenTimeMs = 0L,
                isClosed = false,
                price = 90_100.0,
                structuralScore = 72.0,
                tacticalScore = 64.0,
                inventoryScore = 58.0,
                crowdingRiskScore = 22.0,
                tradeabilityScore = 80.0,
                oiDeltaPct = 1.45,
                flowDeltaPct = 14.2,
                confirmedStage = "EARLY BULL",
                oiRegime = "NEW LONGS",
                flowRegime = "EXPANSIVE BUYING",
                consensusLabel = "STRONG BULLISH CONTINUATION",
                tradeabilityTier = "PREMIUM",
                exitFlag = null
            )
        )
        val rows = OutcomeTrajectoryFormatter.formatRows(pts)
        assertEquals(2, rows.size)
        assertEquals("t-1", rows[0].stepLabel)
        assertEquals("--/--/--/--/--", rows[0].scoresText)
        assertEquals("--", rows[0].stageText)
        assertEquals("t0", rows[1].stepLabel)
        assertTrue(rows[1].isTriggerRow)
        assertEquals("72/64/58/22/80", rows[1].scoresText)
        assertTrue(rows[1].buySellText.endsWith("%S"))

        val csv = OutcomeTrajectoryFormatter.buildCsv(
            listOf(sampleOutcome("o1", RuleDirection.BULLISH, OutcomeStatus.RESOLVED, edge = 2.0).copy(scanPoints = pts))
        )
        assertFalse(csv.contains("NaN"))
        assertFalse(csv.contains("Infinity"))
        assertTrue(csv.contains("EARLY BULL"))
    }

    @Test
    fun neutralPreservesRawExcursionsWhileExcludedFromWinRate() {
        val rawRet = OutcomeMath.computeRawReturnPct(100.0, 97.5)!!
        assertEquals(-2.5, rawRet, 1e-9)
        assertNull(OutcomeMath.computeDirectionalEdgePct(RuleDirection.NEUTRAL, rawRet))
        val exc = OutcomeMath.computeExcursionPct(RuleDirection.NEUTRAL, rawRet)!!
        assertEquals(-2.5, exc, 1e-9)
        assertEquals(1.5, OutcomeMath.updatedMfe(1.5, exc)!!, 1e-9)
        assertEquals(-2.5, OutcomeMath.updatedMae(-0.5, exc)!!, 1e-9)

        val buf = StringBuilder()
        OutcomeTrajectoryFormatter.writeCsvTo(
            listOf(sampleOutcome("n1", RuleDirection.NEUTRAL, OutcomeStatus.RESOLVED, edge = null).copy(missingFields = listOf("Card 3 SMPE"))),
            buf
        )
        val csv = buf.toString()
        assertTrue(csv.contains("missingFields"))
        assertTrue(csv.contains("isClosed"))
        assertTrue(csv.contains("Card 3 SMPE"))
    }

    private fun sampleOutcome(
        id: String,
        direction: RuleDirection,
        status: OutcomeStatus,
        edge: Double?
    ) = TrackedOutcome(
        outcomeId = id,
        eventId = "ev-$id",
        ruleId = "r1",
        ruleRevision = 1,
        ruleName = "Sample",
        direction = direction,
        symbol = "BTCUSDT",
        timeframe = Timeframe.M15,
        status = status,
        triggeredAtMs = 10_000L,
        expiresAtMs = 3_610_000L,
        trackOutcomeMinutes = 60,
        entryPrice = 100.0,
        currentPrice = 102.0,
        directionalEdgePct = edge
    )
}
