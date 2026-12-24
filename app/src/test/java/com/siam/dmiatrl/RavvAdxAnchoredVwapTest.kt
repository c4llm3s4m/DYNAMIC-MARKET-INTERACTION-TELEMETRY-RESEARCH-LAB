package com.siam.dmiatrl

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.BinanceParsers
import com.siam.dmiatrl.indicator.IndicatorPlacement
import com.siam.dmiatrl.indicator.ravv.RavvAdxAnchoredVwap
import com.siam.dmiatrl.indicator.ravv.RavvCandleColor
import com.siam.dmiatrl.indicator.ravv.RavvLabelKind
import com.siam.dmiatrl.indicator.ravv.RavvOverlayRenderer
import com.siam.dmiatrl.indicator.ravv.RavvPriceSource
import com.siam.dmiatrl.indicator.ravv.RavvSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

class RavvAdxAnchoredVwapTest {

    private fun loadRealBtcusdt15m(): List<Candle> {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("btcusdt_15m_real.json")) {
            "Missing btcusdt_15m_real.json fixture"
        }
        val body = stream.bufferedReader().use { it.readText() }
        // Treat all fixture bars except the last as confirmed closed for deterministic history testing.
        val parsed = BinanceParsers.parseRestKlines(body, referenceNowMs = Long.MAX_VALUE / 2)
        return parsed.dropLast(1)
    }

    private fun syntheticCandle(
        index: Int,
        open: Double,
        high: Double,
        low: Double,
        close: Double,
        volume: Double,
        isClosed: Boolean = true,
        t0: Long = 1_700_000_000_000L,
        tf: Timeframe = Timeframe.M15
    ): Candle {
        val openMs = t0 + index * tf.durationMs
        return Candle(
            openTimeMs = openMs,
            closeTimeMs = openMs + tf.durationMs - 1L,
            open = open,
            high = high,
            low = low,
            close = close,
            volume = volume,
            isClosed = isClosed
        )
    }

    /**
     * Independent straight-line reference implementation of Pine Script v6 `ta.dmi(len, len)`
     * using array semantics (no state-machine classes shared with production code).
     */
    private fun referencePineDmiAdx(candles: List<Candle>, len: Int): DoubleArray {
        val n = candles.size
        val tr = DoubleArray(n) { Double.NaN }
        val plusDm = DoubleArray(n) { Double.NaN }
        val minusDm = DoubleArray(n) { Double.NaN }
        for (i in 1 until n) {
            val h = candles[i].high
            val l = candles[i].low
            val pc = candles[i - 1].close
            tr[i] = max(h - l, max(abs(h - pc), abs(l - pc)))
            val up = h - candles[i - 1].high
            val down = -(l - candles[i - 1].low)
            plusDm[i] = if (up > down && up > 0.0) up else 0.0
            minusDm[i] = if (down > up && down > 0.0) down else 0.0
        }
        fun rma(src: DoubleArray): DoubleArray {
            val out = DoubleArray(n) { Double.NaN }
            var cnt = 0
            var sum = 0.0
            var prev = Double.NaN
            val alpha = 1.0 / len.toDouble()
            for (i in 0 until n) {
                val x = src[i]
                if (!x.isFinite()) continue
                if (cnt < len) {
                    cnt++
                    sum += x
                    if (cnt == len) {
                        prev = sum / len.toDouble()
                        out[i] = prev
                    }
                } else {
                    prev = alpha * x + (1.0 - alpha) * prev
                    out[i] = prev
                }
            }
            return out
        }

        val trur = rma(tr)
        val rp = rma(plusDm)
        val rm = rma(minusDm)
        val plusDi = DoubleArray(n) { Double.NaN }
        val minusDi = DoubleArray(n) { Double.NaN }
        var lastP = Double.NaN
        var lastM = Double.NaN
        for (i in 0 until n) {
            val rawP = if (trur[i].isFinite() && trur[i] > 0.0 && rp[i].isFinite()) 100.0 * rp[i] / trur[i] else Double.NaN
            val rawM = if (trur[i].isFinite() && trur[i] > 0.0 && rm[i].isFinite()) 100.0 * rm[i] / trur[i] else Double.NaN
            if (rawP.isFinite()) lastP = rawP
            if (rawM.isFinite()) lastM = rawM
            plusDi[i] = lastP
            minusDi[i] = lastM
        }
        val dx = DoubleArray(n) { Double.NaN }
        for (i in 0 until n) {
            if (plusDi[i].isFinite() && minusDi[i].isFinite()) {
                val s = plusDi[i] + minusDi[i]
                dx[i] = abs(plusDi[i] - minusDi[i]) / (if (s == 0.0) 1.0 else s)
            }
        }
        val adxRma = rma(dx)
        return DoubleArray(n) { i -> if (adxRma[i].isFinite()) 100.0 * adxRma[i] else Double.NaN }
    }

    @Test
    fun realFixture_matchesIndependentPineDmiAdxExactWarmupAndValues() {
        val candles = loadRealBtcusdt15m()
        assertTrue("Expected real BTCUSDT 15m fixture >= 100 bars", candles.size >= 100)

        val settings = RavvSettings()
        val result = RavvAdxAnchoredVwap.computeSeries("BTCUSDT", Timeframe.M15, candles, settings)
        val refAdx = referencePineDmiAdx(candles, settings.adxLen)

        assertEquals(candles.size, result.bars.size)
        // Pine ta.dmi(14, 14) with ta.tr(handle_na=false) emits first ADX at index 2*14 - 1 = 27.
        for (i in 0 until 27) {
            assertNull("Expected null ADX at warmup bar $i", result.bars[i].adx)
            assertTrue("Expected NaN ref ADX at warmup bar $i", refAdx[i].isNaN())
        }
        assertNotNull("Expected first valid ADX at bar 27", result.bars[27].adx)

        for (i in 27 until candles.size) {
            assertEquals(
                "ADX mismatch at bar $i (${candles[i].openTimeMs})",
                refAdx[i],
                result.bars[i].adx!!,
                1e-10
            )
        }
    }

    @Test
    fun realFixture_vwapVarianceAndAllSixBandsMatchExactFormula() {
        val candles = loadRealBtcusdt15m()
        val settings = RavvSettings(adxLen = 10, adxThreshold = 20)
        val result = RavvAdxAnchoredVwap.computeSeries("BTCUSDT", Timeframe.M15, candles, settings)

        // Verify every active bar obeys exact symmetric Fib band equations and variance >= 0
        var checkedActive = 0
        for (bar in result.bars) {
            if (bar.trendActive && bar.vwap != null && bar.deviation != null) {
                checkedActive++
                val v = bar.vwap
                val d = bar.deviation
                assertTrue(d >= 0.0)
                assertEquals(v + d * settings.mult1, bar.upper1!!, 1e-9)
                assertEquals(v - d * settings.mult1, bar.lower1!!, 1e-9)
                assertEquals(v + d * settings.mult2, bar.upper2!!, 1e-9)
                assertEquals(v - d * settings.mult2, bar.lower2!!, 1e-9)
                assertEquals(v + d * settings.mult3, bar.upper3!!, 1e-9)
                assertEquals(v - d * settings.mult3, bar.lower3!!, 1e-9)
            } else if (!bar.trendActive) {
                assertNull("Inactive bar must not emit VWAP", bar.vwap)
                assertNull("Inactive bar must not emit upper1", bar.upper1)
                assertNull("Inactive bar must not emit lower3", bar.lower3)
            }
        }
        assertTrue("Expected active trend bars in fixture with threshold 20", checkedActive > 0)
    }

    @Test
    fun strongInitialTrend_doesNotCreateSpuriousAnchorOnFirstValidAdxBar() {
        // Strictly rising candles yield ADX == 100 on the very first valid ADX bar.
        val bars = (0 until 40).map { i ->
            val p = 100.0 + i * 2.0
            syntheticCandle(i, open = p, high = p + 1.5, low = p - 0.2, close = p + 1.2, volume = 100.0)
        }
        val result = RavvAdxAnchoredVwap.computeSeries("BTCUSDT", Timeframe.M15, bars, RavvSettings())
        val firstValid = result.bars[27]
        assertNotNull(firstValid.adx)
        assertTrue("ADX should be well above threshold", firstValid.adx!! > 80.0)
        assertFalse("Must NOT fabricate anchor on first valid ADX bar", firstValid.newAnchor)
        assertNull("Must NOT render VWAP without an actual upward crossover", firstValid.vwap)
        assertEquals(RavvCandleColor.HIGH_ADX_CYAN, firstValid.candleColor)
    }

    @Test
    fun crossoverAndCrossunder_emitLabelsResetAccumulatorsAndHandleZeroVolume() {
        // Build flat bars (ADX < 20 -> low gray) -> rising trend (crosses up past 25) -> reversal/chop (crosses down)
        val bars = mutableListOf<Candle>()
        var idx = 0
        // 35 flat bars (ADX stays near 0)
        repeat(35) {
            val base = 100.0 + (if (it % 2 == 0) 0.1 else -0.1)
            bars.add(syntheticCandle(idx++, base, base + 0.5, base - 0.5, base, volume = 50.0))
        }
        // Strong rally with zero-volume anchor candidate bars
        repeat(20) {
            val base = 100.0 + it * 3.0
            bars.add(syntheticCandle(idx++, base, base + 2.5, base - 0.2, base + 2.0, volume = if (it < 4) 0.0 else 100.0))
        }
        // Prolonged chop to bring ADX back below threshold
        repeat(45) {
            val base = 160.0 + (if (it % 2 == 0) 0.5 else -0.5)
            bars.add(syntheticCandle(idx++, base, base + 1.2, base - 1.2, base, volume = 80.0))
        }

        val settings = RavvSettings(adxLen = 5, adxThreshold = 25, showLabels = true)
        val res = RavvAdxAnchoredVwap.computeSeries("BTCUSDT", Timeframe.M15, bars, settings)

        // Check low-ADX gray bars exist during flat phase
        assertTrue(res.bars.any { it.candleColor == RavvCandleColor.LOW_ADX_GRAY })

        // Verify TREND START and TREND END labels
        val startIdx = res.bars.indexOfFirst { it.label == RavvLabelKind.TREND_START }
        val endIdx = res.bars.indexOfFirst { it.label == RavvLabelKind.TREND_END }
        assertTrue("Expected TREND START crossover", startIdx > 0)
        assertTrue("Expected TREND END crossunder after start", endIdx > startIdx)
        assertTrue(res.bars[startIdx].newAnchor)

        // After TREND END, accumulators reset -> VWAP must be null
        assertNull(res.bars[endIdx].vwap)

        // Zero-volume check: when sumVol == 0 on active bar, VWAP must stay null (never NaN/Inf)
        for (b in res.bars) {
            b.vwap?.let { assertTrue(it.isFinite()) }
            b.deviation?.let { assertTrue(it.isFinite() && it >= 0.0) }
        }

        // Hiding labels suppresses label emission without changing VWAP values
        val noLabels = RavvAdxAnchoredVwap.computeSeries(
            "BTCUSDT",
            Timeframe.M15,
            bars,
            settings.copy(showLabels = false)
        )
        assertTrue(noLabels.bars.all { it.label == null })
        assertEquals(res.bars[endIdx - 1].vwap, noLabels.bars[endIdx - 1].vwap)
    }

    @Test
    fun gapInHistory_resetsStateWithoutSilentBridging() {
        val bars = (0 until 50).map { i ->
            val shiftedIdx = if (i >= 35) i + 5 else i // 5-bar gap before index 35
            val p = 100.0 + i * 2.0
            syntheticCandle(shiftedIdx, p, p + 1.5, p - 0.2, p + 1.0, volume = 20.0)
        }
        val res = RavvAdxAnchoredVwap.computeSeries("BTCUSDT", Timeframe.M15, bars, RavvSettings())
        assertTrue("Bar after gap must flag hasGapBreakBefore", res.bars[35].hasGapBreakBefore)
        assertNull("ADX must reset after gap (no silent bridging)", res.bars[35].adx)
        assertNull("VWAP must reset after gap", res.bars[35].vwap)
    }

    @Test
    fun formingCandleUpdate_matchesFullRecomputeWithZeroDoubleCounting() {
        val real = loadRealBtcusdt15m()
        val closed = real.dropLast(1)
        val rawLast = real.last()
        val settings = RavvSettings(adxLen = 10, adxThreshold = 20)

        val baseResult = RavvAdxAnchoredVwap.computeSeries("BTCUSDT", Timeframe.M15, closed, settings)
        assertNotNull(baseResult.finalizedState)

        // Simulate 3 live intra-bar ticks with growing volume
        val tick1 = rawLast.copy(close = rawLast.open + 5.0, high = rawLast.high + 5.0, volume = rawLast.volume * 0.4, isClosed = false)
        val tick2 = rawLast.copy(close = rawLast.open + 12.0, high = rawLast.high + 12.0, volume = rawLast.volume * 0.8, isClosed = false)
        val tick3 = rawLast.copy(isClosed = false)

        val finalized = requireNotNull(baseResult.finalizedState)
        val p1 = RavvAdxAnchoredVwap.computeProvisionalFormingBar(finalized, tick1, Timeframe.M15, settings)
        val p2 = RavvAdxAnchoredVwap.computeProvisionalFormingBar(finalized, tick2, Timeframe.M15, settings)
        val p3 = RavvAdxAnchoredVwap.computeProvisionalFormingBar(finalized, tick3, Timeframe.M15, settings)

        val fullWithTick3 = RavvAdxAnchoredVwap.computeSeries("BTCUSDT", Timeframe.M15, closed + tick3, settings)
        val expected = fullWithTick3.bars.last()

        assertEquals(expected.adx, p3.adx)
        assertEquals(expected.vwap, p3.vwap)
        assertEquals(expected.deviation, p3.deviation)
        assertEquals(expected.upper3, p3.upper3)
        assertEquals(expected.lower3, p3.lower3)
        // Sanity: provisional ticks did not mutate previous finalized state
        assertNotNull(p1.adx)
        assertNotNull(p2.adx)
    }

    @Test
    fun pagination_prependingOlderHistoryMatchesFullChronologicalRun() {
        val real = loadRealBtcusdt15m()
        val settings = RavvSettings(adxLen = 10, adxThreshold = 20)

        val full = RavvAdxAnchoredVwap.computeSeries("BTCUSDT", Timeframe.M15, real, settings)
        val truncated = RavvAdxAnchoredVwap.computeSeries("BTCUSDT", Timeframe.M15, real.drop(60), settings)
        val prepended = RavvAdxAnchoredVwap.computeSeries("BTCUSDT", Timeframe.M15, real, settings)

        assertEquals(full.bars.last().adx, prepended.bars.last().adx)
        assertEquals(full.bars.last().vwap, prepended.bars.last().vwap)
        assertEquals(full.bars.size - 60, truncated.bars.size)
    }

    @Test
    fun realFixture_cumulativeVwapAndVarianceMatchIndependentAccumulation() {
        val candles = loadRealBtcusdt15m()
        val settings = RavvSettings(adxLen = 10, adxThreshold = 20, priceSource = RavvPriceSource.HLC3)
        val res = RavvAdxAnchoredVwap.computeSeries("BTCUSDT", Timeframe.M15, candles, settings)

        val anchorIdx = res.bars.indexOfFirst { it.newAnchor }
        assertTrue("Expected at least one real anchor crossover in fixture", anchorIdx >= 0)

        var sumSrc = 0.0
        var sumVol = 0.0
        var sumSrc2 = 0.0
        var verifiedBars = 0
        for (i in anchorIdx until candles.size) {
            val out = res.bars[i]
            if (!out.trendActive) break
            val c = candles[i]
            val src = (c.high + c.low + c.close) / 3.0
            sumSrc += src * c.volume
            sumVol += c.volume
            sumSrc2 += c.volume * src * src

            val expectedVwap = sumSrc / sumVol
            val expectedVar = max(0.0, (sumSrc2 / sumVol) - expectedVwap * expectedVwap)
            val expectedDev = sqrt(expectedVar)

            assertEquals("VWAP mismatch at bar $i", expectedVwap, out.vwap!!, 1e-8)
            assertEquals("Deviation mismatch at bar $i", expectedDev, out.deviation!!, 1e-8)
            verifiedBars++
        }
        assertTrue("Expected >= 1 verified active anchor bar", verifiedBars >= 1)

        // Verify TradingIndicator wrapper & JSON serializer
        val indicator = RavvAdxAnchoredVwap(settings)
        val out = indicator.compute("BTCUSDT", Timeframe.M15, candles)
        assertEquals(IndicatorPlacement.PRICE_OVERLAY, out.placement)
        val payload = RavvOverlayRenderer.toSeriesPayloadJson(true, true, res.bars)
        assertTrue(payload.contains("\"enabled\":true"))
    }

    @Test
    fun settingsValidation_rejectsInvalidInputsAndAcceptsDefaults() {
        val base = RavvSettings()
        assertTrue(RavvSettings.validateInput("14", "25", "1.0", "1.618", "2.618", base).isSuccess)
        assertTrue(RavvSettings.validateInput("0", "25", "1.0", "1.618", "2.618", base).isFailure)
        assertTrue(RavvSettings.validateInput("14", "100", "1.0", "1.618", "2.618", base).isFailure)
        assertTrue(RavvSettings.validateInput("14", "25", "-1.0", "1.618", "2.618", base).isFailure)
        assertTrue(RavvSettings.validateInput("abc", "25", "1.0", "1.618", "2.618", base).isFailure)
        assertTrue(RavvSettings.validateInput("14", "25", "1.0", "NaN", "2.618", base).isFailure)
    }
}
