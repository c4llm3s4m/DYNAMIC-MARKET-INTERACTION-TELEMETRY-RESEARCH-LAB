package com.siam.dmiatrl

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.BinanceParsers
import com.siam.dmiatrl.indicator.IndicatorPlacement
import com.siam.dmiatrl.indicator.rit.RawIntensityIndicator
import com.siam.dmiatrl.indicator.rit.RawIntensityOverlayRenderer
import com.siam.dmiatrl.indicator.rit.RawIntensitySettings
import com.siam.dmiatrl.indicator.rit.RawIntensitySignal
import com.siam.dmiatrl.indicator.rit.RawIntensityVolSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RawIntensityIndicatorTest {

    private fun loadRealBtcusdt15m(): List<Candle> {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("btcusdt_15m_real.json")) {
            "Missing btcusdt_15m_real.json fixture"
        }
        val body = stream.bufferedReader().use { it.readText() }
        return BinanceParsers.parseRestKlines(body, referenceNowMs = Long.MAX_VALUE / 2).dropLast(1)
    }

    private fun bar(
        index: Int,
        open: Double,
        high: Double,
        low: Double,
        close: Double,
        volume: Double = 10.0,
        isClosed: Boolean = true,
        t0: Long = 1_700_000_000_000L,
        tf: Timeframe = Timeframe.M15
    ): Candle {
        val openMs = t0 + index * tf.durationMs
        return Candle(openMs, openMs + tf.durationMs - 1L, open, high, low, close, volume, isClosed = isClosed)
    }

    @Test
    fun volSource_defaultsToFullCandleAndMatchesBothFormulas() {
        assertEquals(RawIntensityVolSource.FULL_CANDLE, RawIntensitySettings().volSource)
        val c = bar(0, open = 100.0, high = 112.0, low = 97.0, close = 105.0)
        assertEquals((15.0 / 105.0) * 100.0, RawIntensityVolSource.FULL_CANDLE.rawMovePct(c), 1e-10)
        assertEquals((5.0 / 105.0) * 100.0, RawIntensityVolSource.BODY_ONLY.rawMovePct(c), 1e-10)
    }

    @Test
    fun realFixture_matchesIndependentReferenceWithinTolerance() {
        val candles = loadRealBtcusdt15m()
        val settings = RawIntensitySettings()
        val res = RawIntensityIndicator.computeSeries("BTCUSDT", Timeframe.M15, candles, settings)

        assertEquals(candles.size, res.bars.size)
        for (i in 0 until settings.valtPeriod - 1) {
            assertNull("Expected null yardstick SMA during warmup bar $i", res.bars[i].yardstickSma)
        }
        assertNotNull(res.bars[settings.valtPeriod - 1].yardstickSma)

        val moves = DoubleArray(candles.size) { i ->
            val c = candles[i]
            ((c.high - c.low) / c.close) * 100.0
        }
        for (i in candles.indices) {
            val b = res.bars[i]
            assertEquals("rawMovePct mismatch at $i", moves[i], b.rawMovePct!!, 1e-10)
            val expectedRising = i > 0 && moves[i] > moves[i - 1]
            assertEquals("isRising mismatch at $i", expectedRising, b.isRising)

            if (i >= settings.valtPeriod - 1) {
                var s = 0.0
                for (j in i - settings.valtPeriod + 1..i) s += moves[j]
                val expectedSma = s / settings.valtPeriod
                assertEquals("SMA mismatch at $i", expectedSma, b.yardstickSma!!, 1e-10)

                val expSpike = moves[i] >= settings.highIntensityTarget ||
                    (expectedSma > 0.0 && moves[i] >= expectedSma * settings.spikeMultiplier)
                val expDrop = moves[i] < settings.minIntensityFloor ||
                    (expectedSma > 0.0 && moves[i] <= expectedSma * settings.dropMultiplier)
                assertEquals("isSpike mismatch at $i", expSpike, b.isSpike)
                assertEquals("isDrop mismatch at $i", expDrop, b.isDrop)
            }
        }
    }

    @Test
    fun spikeAndDrop_thresholdBranchesAndSimultaneousSignals() {
        // Construct bars with flat 1.0% range (yardstick = 1.0), then test exact branches:
        val bars = mutableListOf<Candle>()
        // 5 bars with 1.0% full candle range: (101 - 100) / 100 * 100 = 1.0%
        repeat(5) { bars.add(bar(it, 100.0, 101.0, 100.0, 100.0)) }
        // Bar 5: 1.8% move (below 2.0 target, but >= avg * 1.8x -> SPIKE via multiplier branch!)
        bars.add(bar(5, 100.0, 101.8, 100.0, 100.0))
        // Bar 6: 0.4% move (<= avg * 0.5x and < 1.5 floor -> DROP)
        bars.add(bar(6, 100.0, 100.4, 100.0, 100.0))
        // Bar 7: 2.0% move (>= 2.0 target AND >= 1.5 floor -> SPIKE only)
        bars.add(bar(7, 100.0, 102.0, 100.0, 100.0))

        val settings = RawIntensitySettings(
            valtPeriod = 5,
            minIntensityFloor = 1.5,
            highIntensityTarget = 2.0,
            spikeMultiplier = 1.5,
            dropMultiplier = 0.5
        )
        val res = RawIntensityIndicator.computeSeries("BTCUSDT", Timeframe.M15, bars, settings)
        assertTrue(res.bars[5].isSpike)
        assertTrue(res.bars[6].isDrop)
        assertTrue(res.bars[7].isSpike)
        assertFalse(res.bars[7].isDrop)
        assertEquals(RawIntensitySignal.SPIKE, res.bars[7].signal)

        // Simultaneous spike + drop when minFloor > highTarget (matches independent Pine booleans)
        val overlapSettings = settings.copy(minIntensityFloor = 3.0, highIntensityTarget = 1.5)
        val overlap = RawIntensityIndicator.computeSeries("BTCUSDT", Timeframe.M15, bars, overlapSettings)
        assertTrue(overlap.bars[7].isSpike && overlap.bars[7].isDrop)
        assertEquals(RawIntensitySignal.BOTH, overlap.bars[7].signal)
    }

    @Test
    fun gapInHistory_resetsSmaAndTrajectoryWithoutBridging() {
        val bars = (0 until 15).map { i ->
            val shifted = if (i >= 10) i + 5 else i
            bar(shifted, 100.0, 101.0 + i * 0.1, 100.0, 100.0)
        }
        val settings = RawIntensitySettings(valtPeriod = 5)
        val res = RawIntensityIndicator.computeSeries("BTCUSDT", Timeframe.M15, bars, settings)
        assertTrue(res.bars[10].hasGapBreakBefore)
        assertNull("SMA must reset after gap", res.bars[10].yardstickSma)
        assertFalse("Trajectory rising must reset after gap", res.bars[10].isRising)
    }

    @Test
    fun invalidCandle_doesNotFabricateOutputs() {
        val valid = bar(0, 100.0, 102.0, 99.0, 100.0)
        val invalid = Candle(
            openTimeMs = valid.openTimeMs + Timeframe.M15.durationMs,
            closeTimeMs = valid.closeTimeMs + Timeframe.M15.durationMs,
            open = 0.0,
            high = 0.0,
            low = 0.0,
            close = 0.0,
            volume = 0.0,
            isClosed = true
        )
        val res = RawIntensityIndicator.computeSeries(
            "BTCUSDT", Timeframe.M15, listOf(valid, invalid), RawIntensitySettings(valtPeriod = 2)
        )
        assertNotNull(res.bars[0].rawMovePct)
        assertNull(res.bars[1].rawMovePct)
        assertNull(res.bars[1].yardstickSma)
        assertEquals(RawIntensitySignal.UNAVAILABLE, res.bars[1].signal)
    }

    @Test
    fun formingCandleUpdate_matchesFullRecomputeWithoutDoubleCounting() {
        val real = loadRealBtcusdt15m()
        val closed = real.dropLast(1)
        val forming = real.last().copy(isClosed = false)
        val settings = RawIntensitySettings()

        val base = RawIntensityIndicator.computeSeries("BTCUSDT", Timeframe.M15, closed, settings)
        val finalized = requireNotNull(base.finalizedState)
        val prov1 = RawIntensityIndicator.computeProvisionalFormingBar(
            finalized, forming.copy(high = forming.high + 50.0), Timeframe.M15, settings
        )
        val provFinal = RawIntensityIndicator.computeProvisionalFormingBar(
            finalized, forming, Timeframe.M15, settings
        )
        val full = RawIntensityIndicator.computeSeries("BTCUSDT", Timeframe.M15, closed + forming, settings)

        assertEquals(full.bars.last().rawMovePct!!, provFinal.rawMovePct!!, 1e-10)
        assertEquals(full.bars.last().yardstickSma!!, provFinal.yardstickSma!!, 1e-10)
        assertEquals(full.bars.last().isRising, provFinal.isRising)
        assertEquals(full.bars.last().isSpike, provFinal.isSpike)
        assertEquals(full.bars.last().isDrop, provFinal.isDrop)
        assertTrue(abs(prov1.rawMovePct!! - provFinal.rawMovePct!!) > 0.0)
    }

    @Test
    fun settingsValidationAndContract() {
        val base = RawIntensitySettings()
        assertTrue(RawIntensitySettings.validateInput("20", "1.5", "2.0", "1.8", "0.5", base).isSuccess)
        assertTrue(RawIntensitySettings.validateInput("0", "1.5", "2.0", "1.8", "0.5", base).isFailure)
        assertTrue(RawIntensitySettings.validateInput("20", "-0.1", "2.0", "1.8", "0.5", base).isFailure)
        assertTrue(RawIntensitySettings.validateInput("20", "1.5", "0", "1.8", "0.5", base).isFailure)
        assertTrue(RawIntensitySettings.validateInput("20", "1.5", "2.0", "0", "0.5", base).isFailure)
        assertTrue(RawIntensitySettings.validateInput("20", "1.5", "2.0", "1.8", "-1", base).isFailure)

        val candles = loadRealBtcusdt15m()
        val indicator = RawIntensityIndicator(base)
        val out = indicator.compute("BTCUSDT", Timeframe.M15, candles)
        assertEquals(IndicatorPlacement.SEPARATE_PANEL, out.placement)
        assertTrue(out.isAvailable)
        assertTrue(RawIntensityOverlayRenderer.toSeriesPayloadJson(true, false, base, emptyList()).contains("\"enabled\":true"))
    }
}
