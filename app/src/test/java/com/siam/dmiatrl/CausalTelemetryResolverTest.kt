package com.siam.dmiatrl

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.OiSample
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.RatioSample
import com.siam.dmiatrl.engine.CausalTelemetryResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CausalTelemetryResolverTest {

    @Test
    fun historicalEvaluationHasZeroLookAheadBiasAndOmitsLiveFunding() {
        val barMs = Timeframe.M15.durationMs
        val base = 1_700_000_000_000L

        val baseCandles = (0 until 15).map { i ->
            val open = base + i * barMs
            Candle(
                openTimeMs = open,
                closeTimeMs = open + barMs - 1L,
                open = 100.0 + i,
                high = 102.0 + i,
                low = 99.0 + i,
                close = 101.0 + i,
                volume = 1_000.0,
                takerBuyBaseVolume = 600.0,
                isClosed = true
            )
        }
        val baseOi = (0 until 15).map { i ->
            OiSample("BTCUSDT", "15m", base + i * barMs + barMs - 1L, 10_000.0 + i * 200.0)
        }
        val baseRatios = (0 until 15).map { i ->
            RatioSample(base + i * barMs + barMs - 1L, 1.2 + i * 0.02, 0.55, 0.45)
        }

        val targetOpen = baseCandles[10].openTimeMs
        val evalWithoutFuture = CausalTelemetryResolver.evaluateAtCandle(
            symbol = "BTCUSDT",
            timeframe = Timeframe.M15,
            targetOpenTimeMs = targetOpen,
            candles = baseCandles.take(11),
            oiHist = baseOi.take(11),
            topPositions = baseRatios.take(11),
            globalLongShort = baseRatios.take(11)
        )
        assertNotNull(evalWithoutFuture)

        // Append massive future spike candles, OI flush, and extreme whale reversal AFTER bar 10
        val wildFutureCandles = baseCandles + (15 until 25).map { i ->
            val open = base + i * barMs
            Candle(open, open + barMs - 1L, 500.0, 999.0, 10.0, 20.0, 999_999.0, takerBuyBaseVolume = 10.0, isClosed = true)
        }
        val wildFutureOi = baseOi + (15 until 25).map { i ->
            OiSample("BTCUSDT", "15m", base + i * barMs + barMs - 1L, 100.0)
        }
        val wildFutureRatios = baseRatios + (15 until 25).map { i ->
            RatioSample(base + i * barMs + barMs - 1L, 0.1, 0.09, 0.91)
        }

        val evalWithFuture = CausalTelemetryResolver.evaluateAtCandle(
            symbol = "BTCUSDT",
            timeframe = Timeframe.M15,
            targetOpenTimeMs = targetOpen,
            candles = wildFutureCandles,
            oiHist = wildFutureOi,
            topPositions = wildFutureRatios,
            globalLongShort = wildFutureRatios
        )
        assertNotNull(evalWithFuture)

        // Strict causality: outputs MUST be bit-identical despite wild future data!
        assertEquals(evalWithoutFuture!!.confirmedStage, evalWithFuture!!.confirmedStage)
        assertEquals(evalWithoutFuture.card8.structuralDirectionScore, evalWithFuture.card8.structuralDirectionScore)
        assertEquals(evalWithoutFuture.card8.tacticalDirectionScore, evalWithFuture.card8.tacticalDirectionScore)
        assertEquals(evalWithoutFuture.card8.inventoryScore, evalWithFuture.card8.inventoryScore)
        assertEquals(evalWithoutFuture.card8.crowdingRiskScore, evalWithFuture.card8.crowdingRiskScore)
        assertEquals(evalWithoutFuture.card8.tradeabilityScore, evalWithFuture.card8.tradeabilityScore)
        assertEquals(evalWithoutFuture.card7.activeRegime, evalWithFuture.card7.activeRegime)
        assertEquals(evalWithoutFuture.card6.activeRegime, evalWithFuture.card6.activeRegime)

        // Live-only REST fields MUST be omitted (null) on causal historical snapshots!
        assertNull(evalWithFuture.card12.takerBuySellRatio)
        assertNull(evalWithFuture.card12.topAccountRatio)
    }

    @Test
    fun missingTargetBarReturnsNullSafely() {
        assertNull(
            CausalTelemetryResolver.evaluateAtCandle(
                symbol = "BTCUSDT",
                timeframe = Timeframe.M15,
                targetOpenTimeMs = 999L,
                candles = emptyList(),
                oiHist = emptyList(),
                topPositions = emptyList(),
                globalLongShort = emptyList()
            )
        )
    }
}
