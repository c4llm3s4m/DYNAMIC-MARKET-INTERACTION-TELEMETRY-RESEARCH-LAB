package com.siam.dmiatrl

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.OiAvailabilityStatus
import com.siam.dmiatrl.data.model.OiSample
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.BinanceParsers
import com.siam.dmiatrl.indicator.IndicatorPlacement
import com.siam.dmiatrl.indicator.tsi.TsiCalculationMode
import com.siam.dmiatrl.indicator.tsi.TsiIndicator
import com.siam.dmiatrl.indicator.tsi.TsiOverlayRenderer
import com.siam.dmiatrl.indicator.tsi.TsiSettings
import com.siam.dmiatrl.indicator.tsi.TsiStatusTier
import com.siam.dmiatrl.indicator.tsi.TsiVolSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class TsiIndicatorTest {

    private fun loadFixtureText(name: String): String {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream(name)) {
            "Missing fixture $name"
        }
        return stream.bufferedReader().use { it.readText() }
    }

    private fun loadAlignedFixtures(): Pair<List<Candle>, Map<Long, OiSample>> {
        val candles = BinanceParsers.parseRestKlines(
            loadFixtureText("btcusdt_15m_candles_tsi.json"),
            referenceNowMs = Long.MAX_VALUE / 2
        ).dropLast(1)
        val oiList = BinanceParsers.parseOpenInterestHist(
            loadFixtureText("btcusdt_15m_oi_tsi.json"),
            fallbackSymbol = "BTCUSDT",
            period = "15m"
        )
        return candles to oiList.associateBy { it.timestampMs }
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
     * Independent straight-line reference implementation of `tsi.txt` (Pine Script v6)
     * verifying our state machine without sharing production helper classes.
     */
    private fun referencePineTsi(
        candles: List<Candle>,
        oiMap: Map<Long, OiSample>,
        settings: TsiSettings
    ): DoubleArray {
        val n = candles.size
        val rawMove = DoubleArray(n) { i -> settings.volSource.rawMovePct(candles[i]) }
        fun sma(src: DoubleArray, len: Int): DoubleArray {
            val out = DoubleArray(n) { Double.NaN }
            for (i in 0 until n) {
                if (i + 1 < len) continue
                var s = 0.0
                var ok = true
                for (j in i - len + 1..i) {
                    if (!src[j].isFinite()) { ok = false; break }
                    s += src[j]
                }
                if (ok) out[i] = s / len.toDouble()
            }
            return out
        }
        fun rma(src: DoubleArray, len: Int): DoubleArray {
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
                    if (cnt == len) { prev = sum / len; out[i] = prev }
                } else {
                    prev = alpha * x + (1.0 - alpha) * prev
                    out[i] = prev
                }
            }
            return out
        }

        val yardstick = sma(rawMove, settings.valtPeriod)
        val dmiTr = DoubleArray(n) { Double.NaN }
        val atrTr = DoubleArray(n) { Double.NaN }
        val pDm = DoubleArray(n) { Double.NaN }
        val mDm = DoubleArray(n) { Double.NaN }
        atrTr[0] = candles[0].high - candles[0].low
        for (i in 1 until n) {
            val h = candles[i].high; val l = candles[i].low; val pc = candles[i - 1].close
            val tr = max(h - l, max(abs(h - pc), abs(l - pc)))
            dmiTr[i] = tr; atrTr[i] = tr
            val up = h - candles[i - 1].high
            val down = -(l - candles[i - 1].low)
            pDm[i] = if (up > down && up > 0.0) up else 0.0
            mDm[i] = if (down > up && down > 0.0) down else 0.0
        }
        val trur = rma(dmiTr, settings.adxLen)
        val rp = rma(pDm, settings.adxLen)
        val rm = rma(mDm, settings.adxLen)
        val pDi = DoubleArray(n) { Double.NaN }
        val mDi = DoubleArray(n) { Double.NaN }
        var lp = Double.NaN; var lm = Double.NaN
        for (i in 0 until n) {
            val rawP = if (trur[i].isFinite() && trur[i] > 0.0 && rp[i].isFinite()) 100.0 * rp[i] / trur[i] else Double.NaN
            val rawM = if (trur[i].isFinite() && trur[i] > 0.0 && rm[i].isFinite()) 100.0 * rm[i] / trur[i] else Double.NaN
            if (rawP.isFinite()) lp = rawP
            if (rawM.isFinite()) lm = rawM
            pDi[i] = lp; mDi[i] = lm
        }
        val dx = DoubleArray(n) { i ->
            if (pDi[i].isFinite() && mDi[i].isFinite()) {
                val s = pDi[i] + mDi[i]
                abs(pDi[i] - mDi[i]) / (if (s == 0.0) 1.0 else s)
            } else Double.NaN
        }
        val adxRma = rma(dx, settings.adxLen)
        val adx = DoubleArray(n) { i -> if (adxRma[i].isFinite()) 100.0 * adxRma[i] else Double.NaN }
        val atr = rma(atrTr, 14)

        val oiInput = DoubleArray(n) { i ->
            val real = oiMap[candles[i].openTimeMs]?.openInterestContracts
            if (real != null && real.isFinite() && real > 0.0) real
            else if (settings.mode == TsiCalculationMode.PINE_COMPAT) candles[i].close
            else Double.NaN
        }
        val oiDelta = DoubleArray(n) { i ->
            if (i > 0 && oiInput[i].isFinite() && oiInput[i - 1].isFinite()) oiInput[i] - oiInput[i - 1]
            else Double.NaN
        }
        val upperBar = DoubleArray(n) { i -> if (oiDelta[i].isFinite()) (if (oiDelta[i] > 0) oiDelta[i] else 0.0) else Double.NaN }
        val lowerBar = DoubleArray(n) { i -> if (oiDelta[i].isFinite()) (if (oiDelta[i] < 0) abs(oiDelta[i]) else 0.0) else Double.NaN }
        val uMa = sma(upperBar, settings.oiLookback)
        val lMa = sma(lowerBar, settings.oiLookback)

        var sumSrcVol = 0.0
        var sumVol = 0.0
        val out = DoubleArray(n) { Double.NaN }
        for (i in 0 until n) {
            val anchor = i > 0 && adx[i - 1].isFinite() && adx[i].isFinite() &&
                adx[i - 1] <= settings.adxThreshold && adx[i] > settings.adxThreshold
            val hlc3 = (candles[i].high + candles[i].low + candles[i].close) / 3.0
            if (i == 0 || anchor) {
                sumSrcVol = hlc3 * candles[i].volume
                sumVol = candles[i].volume
            } else {
                sumSrcVol += hlc3 * candles[i].volume
                sumVol += candles[i].volume
            }
            val vwap = if (sumVol > 0.0) sumSrcVol / sumVol else Double.NaN
            val vwapUpper = if (vwap.isFinite() && atr[i].isFinite()) vwap + atr[i] * settings.zoneAtrMult else Double.NaN
            val vwapScore = if (vwap.isFinite() && vwapUpper.isFinite()) {
                if (candles[i].close > vwapUpper) 100.0 else if (candles[i].close > vwap) 75.0 else 0.0
            } else Double.NaN

            val scale = if (yardstick[i].isFinite()) min(yardstick[i] / settings.targetVolPct, 1.0) else Double.NaN
            val intScore = if (yardstick[i].isFinite()) {
                min((if (yardstick[i] > 0) rawMove[i] / yardstick[i] else 0.0) * 50.0, 100.0)
            } else Double.NaN
            val uScore = if (uMa[i].isFinite() && upperBar[i].isFinite()) {
                if (uMa[i] > 0.0) min((upperBar[i] / uMa[i]) * 50.0, 100.0) else 0.0
            } else Double.NaN
            val retScore = if (uMa[i].isFinite() && lMa[i].isFinite()) {
                val su = uMa[i] * settings.oiLookback
                val sl = lMa[i] * settings.oiLookback
                if (su + sl > 0.0) 100.0 - min((sl / (su + sl)) * 100.0, 100.0) else 50.0
            } else Double.NaN

            if (vwapScore.isFinite() && uScore.isFinite() && retScore.isFinite() && intScore.isFinite() && scale.isFinite()) {
                val raw = (vwapScore * 0.30) + (uScore * 0.30) + (retScore * 0.20) + (intScore * 0.20)
                out[i] = raw * scale
            }
        }
        return out
    }

    @Test
    fun realAlignedFixtures_matchIndependentPineReferenceWithinTolerance() {
        val (candles, oiMap) = loadAlignedFixtures()
        assertTrue("Expected real candles >= 100", candles.size >= 100)
        assertTrue("Expected real OI samples >= 80", oiMap.size >= 80)

        val settings = TsiSettings(mode = TsiCalculationMode.RESEARCH_SAFE)
        val res = TsiIndicator.computeSeries("BTCUSDT", Timeframe.M15, candles, settings, oiMap)
        val ref = referencePineTsi(candles, oiMap, settings)

        assertTrue("Expected substantial real OI coverage", res.oiCoverageBars >= 80)
        var verifiedCount = 0
        for (i in candles.indices) {
            val expected = ref[i]
            val actual = res.bars[i].tsi
            if (expected.isNaN()) {
                assertNull("Expected unavailable TSI at bar $i", actual)
            } else {
                assertNotNull("Expected finite TSI at bar $i", actual)
                assertEquals("TSI mismatch at bar $i", expected, actual!!, 1e-9)
                verifiedCount++
            }
        }
        assertTrue("Expected verified non-null TSI bars", verifiedCount >= 50)
    }

    @Test
    fun volSource_bodyOnlyVsFullCandleFormulas() {
        val c = syntheticCandle(0, open = 100.0, high = 110.0, low = 95.0, close = 105.0, volume = 10.0)
        assertEquals((5.0 / 105.0) * 100.0, TsiVolSource.BODY_ONLY.rawMovePct(c), 1e-10)
        assertEquals((15.0 / 105.0) * 100.0, TsiVolSource.FULL_CANDLE.rawMovePct(c), 1e-10)
    }

    @Test
    fun researchSafeVsPineCompat_explicitDivergenceWhenOiMissing() {
        val candles = (0 until 50).map { i ->
            val p = 100.0 + i * 0.5
            syntheticCandle(i, open = p, high = p + 1.5, low = p - 0.5, close = p + 1.0, volume = 50.0)
        }
        val safeRes = TsiIndicator.computeSeries(
            "BTCUSDT", Timeframe.M15, candles,
            TsiSettings(mode = TsiCalculationMode.RESEARCH_SAFE),
            oiByOpenTimeMs = emptyMap()
        )
        assertEquals(OiAvailabilityStatus.UNAVAILABLE, safeRes.oiStatus)
        assertTrue("Research-safe must NOT emit TSI without real OI", safeRes.bars.all { it.tsi == null })
        assertTrue(safeRes.bars.all { !it.usedPriceFallback })

        val compatRes = TsiIndicator.computeSeries(
            "BTCUSDT", Timeframe.M15, candles,
            TsiSettings(mode = TsiCalculationMode.PINE_COMPAT),
            oiByOpenTimeMs = emptyMap()
        )
        assertTrue("Pine-compat fallback must emit values for parity reference", compatRes.bars.any { it.tsi != null })
        assertTrue(compatRes.bars.any { it.usedPriceFallback })
    }

    @Test
    fun timeframe1m_reportsCadenceMismatchInResearchSafeMode() {
        val candles = (0 until 40).map { i ->
            syntheticCandle(i, 100.0, 101.0, 99.0, 100.5, 10.0, tf = Timeframe.M1)
        }
        val oiMap = candles.associate {
            it.openTimeMs to OiSample("BTCUSDT", "5m", it.openTimeMs, 1000.0)
        }
        val res = TsiIndicator.computeSeries(
            "BTCUSDT", Timeframe.M1, candles,
            TsiSettings(mode = TsiCalculationMode.RESEARCH_SAFE),
            oiByOpenTimeMs = oiMap
        )
        assertEquals(OiAvailabilityStatus.CADENCE_MISMATCH, res.oiStatus)
        assertEquals(0, res.oiCoverageBars)
        assertTrue(res.bars.all { it.tsi == null })
    }

    @Test
    fun tierBoundariesAndColors_matchPineSpecExactly() {
        assertEquals(TsiStatusTier.STRONG_EXPANSION, TsiStatusTier.fromValue(80.0))
        assertEquals(TsiStatusTier.MODERATE, TsiStatusTier.fromValue(79.99))
        assertEquals(TsiStatusTier.MODERATE, TsiStatusTier.fromValue(60.0))
        assertEquals(TsiStatusTier.NEUTRAL_CHURN, TsiStatusTier.fromValue(59.99))
        assertEquals(TsiStatusTier.NEUTRAL_CHURN, TsiStatusTier.fromValue(40.0))
        assertEquals(TsiStatusTier.DEAD_EXHAUSTION, TsiStatusTier.fromValue(39.99))
        assertEquals(TsiStatusTier.UNAVAILABLE, TsiStatusTier.fromValue(null))

        assertEquals("#00E676", TsiOverlayRenderer.colorHexFor(80.0))
        assertEquals("#B2FF59", TsiOverlayRenderer.colorHexFor(60.0))
        assertEquals("#FFEB3B", TsiOverlayRenderer.colorHexFor(40.0))
        assertEquals("#FF5252", TsiOverlayRenderer.colorHexFor(25.0))
    }

    @Test
    fun formingCandleUpdate_matchesFullRecomputeWithoutDoubleCounting() {
        val (candles, oiMap) = loadAlignedFixtures()
        val closed = candles.dropLast(1)
        val forming = candles.last().copy(isClosed = false)
        val settings = TsiSettings()

        val base = TsiIndicator.computeSeries("BTCUSDT", Timeframe.M15, closed, settings, oiMap)
        val finalized = requireNotNull(base.finalizedState)
        val oiForForming = oiMap[forming.openTimeMs]

        val prov1 = TsiIndicator.computeProvisionalFormingBar(
            finalized, forming.copy(volume = forming.volume * 0.5), Timeframe.M15, settings, oiForForming
        )
        val provFinal = TsiIndicator.computeProvisionalFormingBar(
            finalized, forming, Timeframe.M15, settings, oiForForming
        )
        val full = TsiIndicator.computeSeries("BTCUSDT", Timeframe.M15, closed + forming, settings, oiMap)

        assertEquals(full.bars.last().tsi, provFinal.tsi)
        assertEquals(full.bars.last().rawMovePct, provFinal.rawMovePct)
        assertEquals(full.bars.last().vwapBaseline, provFinal.vwapBaseline)
        assertFalse(prov1.isClosed)
    }

    @Test
    fun gapInHistory_breaksStateWithoutSilentBridging() {
        val candles = (0 until 45).map { i ->
            val shifted = if (i >= 30) i + 4 else i
            syntheticCandle(shifted, 100.0 + i, 102.0 + i, 99.0 + i, 101.0 + i, 20.0)
        }
        val oiMap = candles.associate {
            it.openTimeMs to OiSample("BTCUSDT", "15m", it.openTimeMs, 10_000.0 + it.openTimeMs / 1_000_000.0)
        }
        val res = TsiIndicator.computeSeries("BTCUSDT", Timeframe.M15, candles, TsiSettings(), oiMap)
        assertTrue(res.bars[30].hasGapBreakBefore)
        assertNull("TSI must reset after gap", res.bars[30].tsi)
        assertNull("ADX must reset after gap", res.bars[30].adx)
    }

    @Test
    fun settingsValidationAndIndicatorContract() {
        val base = TsiSettings()
        assertTrue(TsiSettings.validateInput("1.4", "20", "14", "20", "1.5", "20", base).isSuccess)
        assertTrue(TsiSettings.validateInput("0", "20", "14", "20", "1.5", "20", base).isFailure)
        assertTrue(TsiSettings.validateInput("1.4", "0", "14", "20", "1.5", "20", base).isFailure)
        assertTrue(TsiSettings.validateInput("1.4", "20", "14", "120", "1.5", "20", base).isFailure)
        assertTrue(TsiSettings.validateInput("1.4", "20", "14", "20", "-1", "20", base).isFailure)
        assertTrue(TsiSettings.validateInput("1.4", "20", "14", "20", "1.5", "0", base).isFailure)

        val (candles, oiMap) = loadAlignedFixtures()
        val indicator = TsiIndicator(base, oiByOpenTimeMs = oiMap, oiStatus = OiAvailabilityStatus.AVAILABLE)
        val out = indicator.compute("BTCUSDT", Timeframe.M15, candles)
        assertEquals(IndicatorPlacement.SEPARATE_PANEL, out.placement)
        assertTrue(out.isAvailable)
    }
}
