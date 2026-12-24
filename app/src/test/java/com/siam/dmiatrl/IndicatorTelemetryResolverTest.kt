package com.siam.dmiatrl

import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.indicator.ravv.RavvBarOutput
import com.siam.dmiatrl.indicator.rit.RawIntensityBarOutput
import com.siam.dmiatrl.indicator.tsi.TsiBarOutput
import com.siam.dmiatrl.indicator.tsi.TsiStatusTier
import com.siam.dmiatrl.telemetry.IndicatorTelemetryResolver
import com.siam.dmiatrl.telemetry.TelemetryFieldCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IndicatorTelemetryResolverTest {

    @Test
    fun namespacesIndicatorOutputs_andOmitsUnavailableValues() {
        val ts = 1_700_000_000_000L
        val ravv = RavvBarOutput(
            openTimeMs = ts,
            high = 105.0,
            isClosed = true,
            plusDi = 28.0,
            minusDi = 14.0,
            adx = 31.5,
            trendActive = true,
            newAnchor = false,
            label = null,
            candleColor = null,
            vwap = 101.0,
            deviation = 1.5,
            upper1 = 102.5,
            upper2 = null,
            upper3 = null,
            lower1 = 99.5,
            lower2 = null,
            lower3 = null
        )
        val tsi = TsiBarOutput(
            openTimeMs = ts,
            isClosed = true,
            rawMovePct = 1.2,
            rawIntensityYardstick = 0.8,
            volScaleFactor = 0.57,
            intensityScore = 60.0,
            adx = 31.5,
            atr14 = 2.1,
            vwapBaseline = 101.0,
            vwapUpper = 104.15,
            vwapScore = 75.0,
            alignedOiContracts = null,
            oiSourceTimestampMs = null,
            oiDelta = null,
            upperScore = null,
            retentionScore = null,
            tsiRaw = null,
            tsi = null,
            status = TsiStatusTier.UNAVAILABLE
        )
        val rit = RawIntensityBarOutput(
            openTimeMs = ts,
            isClosed = true,
            rawMovePct = 1.8,
            yardstickSma = 0.9,
            isRising = true,
            isSpike = true,
            isDrop = false
        )

        val resolved = IndicatorTelemetryResolver.resolveAt("btcusdt", Timeframe.M15, ts, ravv, tsi, rit)
        assertEquals("BTCUSDT", resolved.symbol)
        assertEquals(31.5, resolved.numericValues["dmiatrl.ravv.adx"]!!, 1e-9)
        assertNull(resolved.numericValues["dmiatrl.ravv.upper2"])
        // Research-safe TSI missing OI stays strictly absent (never 0.0)
        assertFalse(resolved.numericValues.containsKey("dmiatrl.tsi.tsi"))
        assertEquals("UNAVAILABLE", resolved.enumValues["dmiatrl.tsi.status"])
        assertEquals(true, resolved.booleanValues["dmiatrl.rit.isSpike"])
        assertEquals("SPIKE", resolved.enumValues["dmiatrl.rit.signal"])
        assertEquals(TelemetryFieldCatalog.RAVV_METHODOLOGY, resolved.methodologyTags["dmiatrl.ravv."])
        assertEquals(TelemetryFieldCatalog.TSI_METHODOLOGY, resolved.methodologyTags["dmiatrl.tsi."])
        assertEquals(TelemetryFieldCatalog.RIT_METHODOLOGY, resolved.methodologyTags["dmiatrl.rit."])
    }

    @Test
    fun ignoresMismatchedTimestampBars() {
        val rit = RawIntensityBarOutput(
            openTimeMs = 1_700_000_900_000L,
            isClosed = true,
            rawMovePct = 1.8,
            yardstickSma = 0.9,
            isRising = true,
            isSpike = false,
            isDrop = false
        )
        val resolved = IndicatorTelemetryResolver.resolveAt("BTCUSDT", Timeframe.M15, 1_700_000_000_000L, null, null, rit)
        assertTrue(resolved.isEmpty)
    }

    @Test
    fun buildChartSnapshot_capturesOhlcvAndNamespacedIndicators_withStableId() {
        val ts = 1_700_000_000_000L
        val candle = com.siam.dmiatrl.data.model.Candle(
            openTimeMs = ts,
            closeTimeMs = ts + 899_999L,
            open = 100.0,
            high = 106.0,
            low = 98.0,
            close = 104.0,
            volume = 42.0,
            isClosed = true
        )
        val rit = RawIntensityBarOutput(
            openTimeMs = ts,
            isClosed = true,
            rawMovePct = 2.1,
            yardstickSma = 1.0,
            isRising = true,
            isSpike = true,
            isDrop = false
        )
        val snap = IndicatorTelemetryResolver.buildChartSnapshot(
            symbol = "btcusdt",
            timeframe = Timeframe.M15,
            candle = candle,
            ravvBar = null,
            tsiBar = null,
            ritBar = rit,
            capturedAtMs = ts + 5_000L
        )
        assertEquals("BTCUSDT|15m|$ts", snap.snapshotId)
        assertEquals("DMIATRL_CHART", snap.sourceTag)
        assertEquals(104.0, snap.close, 1e-9)
        assertEquals(2.1, snap.indicatorSnapshot.getNumeric("dmiatrl.rit.rawMovePct")!!, 1e-9)
        assertNull(snap.indicatorSnapshot.getNumeric("dmiatrl.tsi.tsi"))
        assertTrue(snap.isClosed)
    }
}
