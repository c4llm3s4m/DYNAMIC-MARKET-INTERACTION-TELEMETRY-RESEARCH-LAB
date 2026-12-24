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
    fun buildChartSnapshot_distinguishesSourceTypes_tracksMissing_andDeduplicatesProperly() {
        val ts = 1_700_000_000_000L
        val closedCandle = com.siam.dmiatrl.data.model.Candle(
            openTimeMs = ts,
            closeTimeMs = ts + 899_999L,
            open = 100.0,
            high = 106.0,
            low = 98.0,
            close = 104.0,
            volume = 42.0,
            isClosed = true
        )
        val liveCandle = closedCandle.copy(isClosed = false)
        val rit = RawIntensityBarOutput(
            openTimeMs = ts,
            isClosed = true,
            rawMovePct = 2.1,
            yardstickSma = 1.0,
            isRising = true,
            isSpike = true,
            isDrop = false
        )

        val closedSnap1 = IndicatorTelemetryResolver.buildChartSnapshot(
            symbol = "btcusdt",
            timeframe = Timeframe.M15,
            candle = closedCandle,
            ravvBar = null,
            tsiBar = null,
            ritBar = rit,
            capturedAtMs = ts + 5_000L,
            oiStatusLabel = "1m unsupported"
        )
        val closedSnap2 = IndicatorTelemetryResolver.buildChartSnapshot(
            symbol = "BTCUSDT",
            timeframe = Timeframe.M15,
            candle = closedCandle,
            ravvBar = null,
            tsiBar = null,
            ritBar = rit,
            capturedAtMs = ts + 99_000L,
            oiStatusLabel = "1m unsupported"
        )
        val liveSnap = IndicatorTelemetryResolver.buildChartSnapshot(
            symbol = "BTCUSDT",
            timeframe = Timeframe.M15,
            candle = liveCandle,
            ravvBar = null,
            tsiBar = null,
            ritBar = rit.copy(isClosed = false),
            capturedAtMs = ts + 10_000L
        )
        val rangeSnap = IndicatorTelemetryResolver.buildChartSnapshot(
            symbol = "BTCUSDT",
            timeframe = Timeframe.M15,
            candle = closedCandle,
            ravvBar = null,
            tsiBar = null,
            ritBar = rit,
            selectionType = "RANGE",
            rangeStartMs = ts - 900_000L,
            rangeEndMs = ts,
            hasGaps = true,
            gapCount = 1
        )

        assertEquals(
            com.siam.dmiatrl.telemetry.ObservationSourceType.DMIATRL_HISTORICAL_RECONSTRUCTION,
            closedSnap1.sourceType
        )
        assertEquals(
            com.siam.dmiatrl.telemetry.ObservationSourceType.DMIATRL_LIVE_CAPTURE,
            liveSnap.sourceType
        )
        // Repeated saves of the exact same closed observation deduplicate identically
        assertEquals(closedSnap1.snapshotId, closedSnap2.snapshotId)
        // Live capture vs closed reconstruction NEVER silently merge
        assertTrue(closedSnap1.snapshotId != liveSnap.snapshotId)
        // Range selection preserves gap metadata and separate identity
        assertTrue(rangeSnap.hasGaps)
        assertEquals(1, rangeSnap.gapCount)
        assertTrue(rangeSnap.snapshotId != closedSnap1.snapshotId)
        // Missing fields explicitly reported, never fabricated
        assertEquals(com.siam.dmiatrl.telemetry.TelemetryAvailability.PARTIAL, closedSnap1.coverageStatus)
        assertTrue(closedSnap1.missingFields.any { it.contains("OI") })
        assertTrue(closedSnap1.missingFields.any { it.contains("TSI") })
        assertEquals(2.1, closedSnap1.indicatorSnapshot.getNumeric("dmiatrl.rit.rawMovePct")!!, 1e-9)
        assertNull(closedSnap1.indicatorSnapshot.getNumeric("dmiatrl.tsi.tsi"))
    }
}
