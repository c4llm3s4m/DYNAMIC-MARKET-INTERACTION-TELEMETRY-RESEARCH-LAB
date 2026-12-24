package com.siam.dmiatrl

import com.siam.dmiatrl.chart.selection.ChartSelectionValidator
import com.siam.dmiatrl.chart.selection.ObservationDataStatus
import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.GapRange
import com.siam.dmiatrl.data.model.MarketWindowState
import com.siam.dmiatrl.data.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartSelectionValidatorTest {

    private val t0 = 1_700_000_000_000L
    private val step = Timeframe.M15.durationMs

    private fun sampleWindow(): MarketWindowState = MarketWindowState(
        symbol = "BTCUSDT",
        timeframe = Timeframe.M15,
        closedCandles = listOf(
            Candle(t0, t0 + step - 1, 100.0, 105.0, 99.0, 103.0, 50.0, isClosed = true),
            Candle(t0 + step, t0 + 2 * step - 1, 103.0, 108.0, 102.0, 107.0, 60.0, isClosed = true),
            Candle(t0 + 3 * step, t0 + 4 * step - 1, 109.0, 112.0, 108.0, 110.0, 40.0, isClosed = true)
        ),
        formingCandle = Candle(t0 + 4 * step, t0 + 5 * step - 1, 110.0, 111.0, 109.5, 110.5, 12.0, isClosed = false),
        gaps = listOf(GapRange(afterOpenTimeMs = t0 + step, beforeOpenTimeMs = t0 + 3 * step, missingBars = 1))
    )

    @Test
    fun candleSelection_acceptsClosedAndForming_andRejectsMissing() {
        val window = sampleWindow()
        val closedRes = ChartSelectionValidator.buildCandleSelection(window, t0)
        assertTrue(closedRes is ChartSelectionValidator.ValidationResult.Valid)
        val closedSel = (closedRes as ChartSelectionValidator.ValidationResult.Valid).selection
        assertEquals(ObservationDataStatus.AVAILABLE, closedSel.dataStatus)
        assertTrue(closedSel.isClosed)

        val formingRes = ChartSelectionValidator.buildCandleSelection(window, t0 + 4 * step)
        assertTrue(formingRes is ChartSelectionValidator.ValidationResult.Valid)
        val formingSel = (formingRes as ChartSelectionValidator.ValidationResult.Valid).selection
        assertEquals(ObservationDataStatus.FORMING, formingSel.dataStatus)

        val missingRes = ChartSelectionValidator.buildCandleSelection(window, t0 + 2 * step)
        assertTrue(missingRes is ChartSelectionValidator.ValidationResult.Rejected)
    }

    @Test
    fun priceSelection_rejectsNonFiniteAndNegative() {
        val window = sampleWindow()
        assertTrue(
            ChartSelectionValidator.buildPriceSelection(window, Double.NaN, 123L)
                is ChartSelectionValidator.ValidationResult.Rejected
        )
        assertTrue(
            ChartSelectionValidator.buildPriceSelection(window, -5.0, 123L)
                is ChartSelectionValidator.ValidationResult.Rejected
        )
        val ok = ChartSelectionValidator.buildPriceSelection(window, 106.5, 123L, referenceTimestampMs = t0)
        assertTrue(ok is ChartSelectionValidator.ValidationResult.Valid)
    }

    @Test
    fun rangeSelection_normalizesOrderAndFlagsGaps() {
        val window = sampleWindow()
        val res = ChartSelectionValidator.buildRangeSelection(
            window = window,
            firstTimestampMs = t0 + 3 * step,
            secondTimestampMs = t0,
            firstPrice = 110.0,
            secondPrice = 103.0
        )
        assertTrue(res is ChartSelectionValidator.ValidationResult.Valid)
        val sel = (res as ChartSelectionValidator.ValidationResult.Valid).selection
        assertEquals(t0, sel.startTimestampMs)
        assertEquals(t0 + 3 * step, sel.endTimestampMs)
        assertEquals(3, sel.barCount)
        assertTrue(sel.hasGaps)
        assertEquals(1, sel.gapCount)
        assertEquals(ObservationDataStatus.HAS_GAPS, sel.dataStatus)
    }

    @Test
    fun validate_rejectsSymbolOrTimeframeMismatch() {
        val window = sampleWindow()
        val ok = (ChartSelectionValidator.buildCandleSelection(window, t0) as ChartSelectionValidator.ValidationResult.Valid).selection
        assertTrue(
            ChartSelectionValidator.validate(ok, "ETHUSDT", Timeframe.M15)
                is ChartSelectionValidator.ValidationResult.Rejected
        )
        assertTrue(
            ChartSelectionValidator.validate(ok, "BTCUSDT", Timeframe.H1)
                is ChartSelectionValidator.ValidationResult.Rejected
        )
    }
}
