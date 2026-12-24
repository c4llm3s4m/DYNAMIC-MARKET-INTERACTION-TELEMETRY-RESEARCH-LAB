package com.siam.dmiatrl

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.OiSample
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.PremiumIndexSample
import com.siam.dmiatrl.data.network.RatioSample
import com.siam.dmiatrl.engine.FullTelemetryEvaluator
import com.siam.dmiatrl.engine.OiFlowRegimeEngine
import com.siam.dmiatrl.engine.OrderFlowWyckoffEngine
import com.siam.dmiatrl.engine.SmpeConfig
import com.siam.dmiatrl.engine.SmpeEngine
import com.siam.dmiatrl.engine.TelemetryConfig
import com.siam.dmiatrl.engine.ValtConfig
import com.siam.dmiatrl.engine.ValtEngine
import com.siam.dmiatrl.engine.ValtMoveMode
import com.siam.dmiatrl.engine.ValtTfSpec
import com.siam.dmiatrl.telemetry.TelemetryFieldCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CardEnginesTest {

    private fun makeCandles(count: Int, stepMs: Long = 900_000L, buyFrac: Double = 0.65): List<Candle> {
        var price = 100.0
        val out = ArrayList<Candle>(count)
        val t0 = 1_700_000_000_000L
        for (i in 0 until count) {
            val open = price
            val close = price + 0.8
            val high = close + 0.5
            val low = open - 0.3
            val vol = 100.0 + i * 2.0
            out.add(
                Candle(
                    openTimeMs = t0 + i * stepMs,
                    closeTimeMs = t0 + (i + 1) * stepMs - 1L,
                    open = open,
                    high = high,
                    low = low,
                    close = close,
                    volume = vol,
                    isClosed = i < count - 1,
                    takerBuyBaseVolume = vol * buyFrac
                )
            )
            price = close
        }
        return out
    }

    private fun makeOi(count: Int, stepMs: Long = 900_000L, deltaPerBar: Double = 10.0): List<OiSample> {
        val t0 = 1_700_000_000_000L
        return (0 until count).map { i ->
            OiSample(
                symbol = "BTCUSDT",
                periodApi = "15m",
                timestampMs = t0 + i * stepMs,
                openInterestContracts = 1_000.0 + i * deltaPerBar,
                openInterestValueUsd = (1_000.0 + i * deltaPerBar) * 100.0
            )
        }
    }

    @Test
    fun telemetryConfig_roundTripsJson_andFingerprintDetectsEdits() {
        val def = TelemetryConfig.DEFAULT
        val encoded = TelemetryConfig.codec.encodeToString(def)
        val decoded = TelemetryConfig.codec.decodeFromString<TelemetryConfig>(encoded)
        assertEquals(def, decoded)
        assertEquals(def.fingerprint(), decoded.fingerprint())

        val tweaked = def.copy(consensus = def.consensus.copy(flowDeltaTriggerPct = 5.0))
        assertNotEquals(def.fingerprint(), tweaked.fingerprint())
    }

    @Test
    fun smpeEngine_computesCapitalAndHonorsCustomConfig() {
        val tops = listOf(
            RatioSample(1_000L, ratio = 1.0, longAccount = 0.50, shortAccount = 0.50),
            RatioSample(2_000L, ratio = 2.0, longAccount = 0.67, shortAccount = 0.33)
        )
        val oi = listOf(
            OiSample("BTCUSDT", "15m", 1_000L, 1_000.0, 100_000.0),
            OiSample("BTCUSDT", "15m", 2_000L, 1_050.0, 105_000.0)
        )
        val defState = SmpeEngine.evaluate(tops, oi, 100.0, SmpeConfig())
        assertTrue(defState.available)
        assertEquals("BULL DOMINANCE", defState.dominanceLabel)
        assertTrue(defState.longCapitalDeltaPct > 0.0)

        val custom = SmpeEngine.evaluate(tops, oi, 100.0, SmpeConfig(domBullMax = 1.5, domStrongBullMax = 3.0))
        assertEquals("STRONG BULL DOMINANCE", custom.dominanceLabel)
    }

    @Test
    fun wyckoffAndValtEngines_computeRegimesAndRespectConfigOverrides() {
        val candles = makeCandles(30, buyFrac = 0.72)
        val (card7, card9) = OrderFlowWyckoffEngine.evaluate(candles, Timeframe.M15, candles.last().close)
        assertTrue(card7.available)
        assertEquals("EXPANSIVE BUYING", card7.activeRegime)
        assertTrue(card7.deltaPct > 40.0)
        assertEquals(100.0, card7.buySharePct + card7.sellSharePct, 1e-9)
        assertTrue(card9.runningCvdBase > 0.0)

        val valtDef = ValtEngine.evaluate(candles, Timeframe.M15, ValtConfig(moveMode = ValtMoveMode.FULL_CANDLE))
        assertTrue(valtDef.volScaleFactor in 0.0..1.0)

        val easyTarget = ValtConfig(
            moveMode = ValtMoveMode.BODY_ONLY,
            byTimeframe = mapOf("15m" to ValtTfSpec(minTargetVolPct = 0.3, highIntensityPct = 0.5))
        )
        val valtEasy = ValtEngine.evaluate(candles, Timeframe.M15, easyTarget)
        assertEquals(1.0, valtEasy.volScaleFactor, 1e-9)
        assertFalse(valtEasy.isDeadMarket)
    }

    @Test
    fun oiFlowEngine_computesLeverageAndRegime() {
        val candles = makeCandles(30, buyFrac = 0.65)
        val oi = makeOi(30, deltaPerBar = 15.0)
        val prem = PremiumIndexSample("BTCUSDT", markPrice = 124.2, indexPrice = 124.0, lastFundingRate = 0.0005, nextFundingTimeMs = 1_700_030_000_000L)
        val smpe = SmpeEngine.evaluate(
            listOf(RatioSample(1_700_000_000_000L, 1.4, 0.58, 0.42), RatioSample(1_700_020_000_000L, 1.6, 0.62, 0.38)),
            oi,
            candles.last().close
        )
        val (card7, card9) = OrderFlowWyckoffEngine.evaluate(candles, Timeframe.M15, candles.last().close)
        val (card45, card6) = OiFlowRegimeEngine.evaluate(candles, oi, prem, Timeframe.M15, smpe, card7, card9.cvdWindowDeltaBase)
        assertTrue(card6.available)
        assertEquals("NEW LONGS", card6.activeRegime)
        assertEquals("NEW LONG EXPANSION", card6.oiRegime20)
        assertTrue(card45.leverageScore > 0)
    }

    @Test
    fun fullEvaluator_enforcesAPlusSubsetClean_1mClamp_andCatalogCompatibility() {
        val candles = makeCandles(30, stepMs = 60_000L, buyFrac = 0.75)
        val oi = makeOi(30, stepMs = 60_000L, deltaPerBar = 20.0)
        val prem = PremiumIndexSample("BTCUSDT", 124.0, 124.0, 0.0001, 1_700_030_000_000L)
        val tops = listOf(RatioSample(1_700_000_000_000L, 1.5, 0.60, 0.40), RatioSample(1_700_001_500_000L, 2.1, 0.68, 0.32))
        val gls = listOf(RatioSample(1_700_001_500_000L, 1.1, 0.52, 0.48))

        val full = FullTelemetryEvaluator.evaluate(
            symbol = "BTCUSDT",
            timeframe = Timeframe.M1,
            candles = candles,
            oiHist = oi,
            premiumIndex = prem,
            topPositions = tops,
            globalLongShort = gls,
            takerBuySellRatio = 1.4,
            topAccountRatio = 1.3,
            livePrice = candles.last().close
        )
        assertTrue(full.card12.is1mClampedTo5m)
        assertEquals("5m", full.card12.futuresDataPeriodUsed)
        if (full.isAPlusLong) assertTrue(full.isCleanEarlyBull)
        if (full.isAPlusShort) assertTrue(full.isCleanEarlyBear)

        // Verify every exported field ID exists in TelemetryFieldCatalog
        val allExported = full.toNumericMap().keys + full.toEnumMap().keys + full.toBooleanMap().keys
        for (id in allExported) {
            assertTrue("Field '$id' missing from TelemetryFieldCatalog", TelemetryFieldCatalog.isSupportedField(id))
        }
    }
}
