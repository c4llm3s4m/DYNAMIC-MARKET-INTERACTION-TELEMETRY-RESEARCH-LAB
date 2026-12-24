package com.siam.dmiatrl

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.indicator.rit.RawIntensityBarOutput
import com.siam.dmiatrl.indicator.tsi.TsiBarOutput
import com.siam.dmiatrl.indicator.tsi.TsiStatusTier
import com.siam.dmiatrl.telemetry.IndicatorTelemetryResolver
import com.siam.dmiatrl.telemetry.ObservationSourceType
import com.siam.dmiatrl.telemetry.TelemetryAvailability
import com.siam.dmiatrl.telemetry.TelemetryFieldCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IndicatorTelemetryResolverTest {

    @Test
    fun namespacesTsiAndRit_excludesRavv_andOmitsUnavailableValues() {
        val ts = 1_700_000_000_000L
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

        val resolved = IndicatorTelemetryResolver.resolveAt("btcusdt", Timeframe.M15, ts, tsi, rit)
        assertEquals("BTCUSDT", resolved.symbol)
        assertFalse(resolved.numericValues.containsKey("dmiatrl.tsi.tsi"))
        assertEquals("UNAVAILABLE", resolved.enumValues["dmiatrl.tsi.status"])
        assertEquals(true, resolved.booleanValues["dmiatrl.rit.isSpike"])
        assertEquals("SPIKE", resolved.enumValues["dmiatrl.rit.signal"])
        assertEquals(TelemetryFieldCatalog.TSI_METHODOLOGY, resolved.methodologyTags["dmiatrl.tsi."])
        assertEquals(TelemetryFieldCatalog.RIT_METHODOLOGY, resolved.methodologyTags["dmiatrl.rit."])
        // RAVV MUST never appear in telemetry catalog or resolved snapshots
        assertTrue(resolved.numericValues.keys.none { it.startsWith("dmiatrl.ravv.") })
        assertTrue(TelemetryFieldCatalog.allFields.none { it.id.startsWith("dmiatrl.ravv.") })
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
        val resolved = IndicatorTelemetryResolver.resolveAt("BTCUSDT", Timeframe.M15, 1_700_000_000_000L, null, rit)
        assertTrue(resolved.isEmpty)
    }

    @Test
    fun buildChartSnapshot_distinguishesSourceTypes_tracksMissing_andDeduplicatesProperly() {
        val ts = 1_700_000_000_000L
        val closedCandle = Candle(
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
            tsiBar = null,
            ritBar = rit,
            capturedAtMs = ts + 5_000L,
            oiStatusLabel = "1m unsupported"
        )
        val closedSnap2 = IndicatorTelemetryResolver.buildChartSnapshot(
            symbol = "BTCUSDT",
            timeframe = Timeframe.M15,
            candle = closedCandle,
            tsiBar = null,
            ritBar = rit,
            capturedAtMs = ts + 99_000L,
            oiStatusLabel = "1m unsupported"
        )
        val liveSnap = IndicatorTelemetryResolver.buildChartSnapshot(
            symbol = "BTCUSDT",
            timeframe = Timeframe.M15,
            candle = liveCandle,
            tsiBar = null,
            ritBar = rit.copy(isClosed = false),
            capturedAtMs = ts + 10_000L
        )
        val rangeSnap = IndicatorTelemetryResolver.buildChartSnapshot(
            symbol = "BTCUSDT",
            timeframe = Timeframe.M15,
            candle = closedCandle,
            tsiBar = null,
            ritBar = rit,
            selectionType = "RANGE",
            rangeStartMs = ts - 900_000L,
            rangeEndMs = ts,
            hasGaps = true,
            gapCount = 1
        )

        assertEquals(ObservationSourceType.DMIATRL_HISTORICAL_RECONSTRUCTION, closedSnap1.sourceType)
        assertEquals(ObservationSourceType.DMIATRL_LIVE_CAPTURE, liveSnap.sourceType)
        assertEquals(closedSnap1.snapshotId, closedSnap2.snapshotId)
        assertTrue(closedSnap1.snapshotId != liveSnap.snapshotId)
        assertTrue(rangeSnap.hasGaps)
        assertEquals(1, rangeSnap.gapCount)
        assertTrue(rangeSnap.snapshotId != closedSnap1.snapshotId)
        assertEquals(TelemetryAvailability.PARTIAL, closedSnap1.coverageStatus)
        assertTrue(closedSnap1.missingFields.any { it.contains("OI") })
        assertTrue(closedSnap1.missingFields.any { it.contains("TSI") })
        assertTrue(closedSnap1.missingFields.none { it.contains("RAVV") })
        assertEquals(2.1, closedSnap1.indicatorSnapshot.getNumeric("dmiatrl.rit.rawMovePct")!!, 1e-9)
        assertNull(closedSnap1.indicatorSnapshot.getNumeric("dmiatrl.tsi.tsi"))
    }
}
