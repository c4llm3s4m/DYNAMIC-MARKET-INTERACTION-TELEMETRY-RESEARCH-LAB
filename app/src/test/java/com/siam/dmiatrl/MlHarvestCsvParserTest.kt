package com.siam.dmiatrl

import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.telemetry.MlHarvestCsvParser
import com.siam.dmiatrl.telemetry.TelemetryAvailability
import com.siam.dmiatrl.telemetry.TelemetryImportService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader

/**
 * Unit tests for PerpRadarScanner ML Harvest CSV parsing (test fixture data clearly
 * synthetic/minimal — not claimed as real device exports).
 */
class MlHarvestCsvParserTest {

    @Test
    fun parsesReorderedHeader_quotedFields_missingValues_andDerivedFlags() {
        // Deliberately reordered columns to prove header-name resolution (never fixed index).
        val csv = "warningFlags,closedDeltaPct,lastFundingRate,oiFundingRatePct,confirmedStage,ofActiveRegime,consensusState,structuralDirectionScore,capturedAtMs,barCloseTimeMs,barOpenTimeMs,timeframe,symbol,schemaVersion,isAPlusLongSignal,sourceUniverseReason\n" +
            "\"LONG_TRAP|SQUEEZE_RISK\",NaN,0.0001,0.01,\"EARLY / ESTABLISHED BEAR\",\"SHORT TRAP\",\"NEUTRAL\",72,1700001000000,1700000899999,1700000000000,15m,btcusdt,4,false,\"PRESET:\"\"HIGH_VOL\"\"\"\n"

        val parsed = mutableListOf<com.siam.dmiatrl.telemetry.TelemetrySnapshot>()
        val stats = MlHarvestCsvParser.parseStream(
            reader = StringReader(csv),
            sourceName = "fixture_bars_15m.csv",
            onBatch = { parsed.addAll(it) }
        )
        assertEquals(1, stats.accepted)
        assertEquals(0, stats.rejected)
        assertEquals(setOf(4), stats.schemaVersions)

        val snap = parsed.single()
        assertEquals("BTCUSDT", snap.symbol)
        assertEquals(Timeframe.M15, snap.timeframe)
        assertEquals(1700001000000L - 1700000899999L, snap.captureLagMs)
        // NaN MUST remain absent (never coerced to 0.0)
        assertNull(snap.getNumeric("scanner.closedDeltaPct"))
        assertTrue("scanner.closedDeltaPct" in snap.missingFieldIds)
        // Units preserved separately
        assertEquals(0.0001, snap.getNumeric("scanner.lastFundingRate")!!, 1e-12)
        assertEquals(0.01, snap.getNumeric("scanner.oiFundingRatePct")!!, 1e-12)
        // Exact enum literals & quotes preserved
        assertEquals("EARLY / ESTABLISHED BEAR", snap.getEnum("scanner.confirmedStage"))
        assertEquals("SHORT TRAP", snap.getEnum("scanner.ofActiveRegime"))
        assertEquals("PRESET:\"HIGH_VOL\"", snap.sourceUniverseReason)
        // Derived booleans from warningFlags + consensus/ofRegime
        assertEquals(true, snap.getBoolean("scanner.flag.LONG_TRAP"))
        assertEquals(true, snap.getBoolean("scanner.flag.SQUEEZE_RISK"))
        assertEquals(false, snap.getBoolean("scanner.flag.LOW_TRADEABILITY"))
        assertEquals(true, snap.getBoolean("scanner.derived.SHORT_TRAP"))
        // Partial fixture omits other non-nullable columns -> parser truthfully reports PARTIAL
        assertEquals(TelemetryAvailability.PARTIAL, snap.availability)
    }

    @Test
    fun rejectsUnrelatedCsvHeader_andUnsupportedSchemaVersion() {
        val unrelated = "date,price,note\n2026-01-01,100,hello\n"
        var headerError: String? = null
        MlHarvestCsvParser.parseStream(
            reader = StringReader(unrelated),
            sourceName = "bad.csv",
            onHeaderInvalid = { headerError = it },
            onBatch = {}
        )
        assertTrue(headerError?.contains("missing required") == true)

        val futureSchema = """
            schemaVersion,symbol,timeframe,barOpenTimeMs,barCloseTimeMs,capturedAtMs,confirmedStage
            99,BTCUSDT,15m,1700000000000,1700000899999,1700000905000,EARLY BULL
        """.trimIndent()
        val stats = MlHarvestCsvParser.parseStream(
            reader = StringReader(futureSchema),
            sourceName = "future_v99.csv",
            onBatch = {}
        )
        assertEquals(0, stats.accepted)
        assertEquals(1, stats.rejected)
        assertTrue(stats.errorSamples.first().contains("Unsupported schemaVersion=99"))
    }

    @Test
    fun observationId_deduplicatesIdenticalCapture_andPreservesDistinctCaptures() {
        val idA1 = MlHarvestCsvParser.computeObservationId("BTCUSDT", "15m", 1000L, 1899L, 2000L, "bars_15m.csv")
        val idA2 = MlHarvestCsvParser.computeObservationId("BTCUSDT", "15m", 1000L, 1899L, 2000L, "bars_15m.csv")
        val idB = MlHarvestCsvParser.computeObservationId("BTCUSDT", "15m", 1000L, 1899L, 5000L, "bars_15m.csv")
        assertEquals(idA1, idA2)
        assertNotEquals(idA1, idB)
    }

    @Test
    fun zipEntryFilter_acceptsOnlyBarsCsv_andSkipsSidecars() {
        assertTrue(TelemetryImportService.isSupportedZipEntry("spool/2026-12-24/bars_5m.csv"))
        assertTrue(TelemetryImportService.isSupportedZipEntry("bars_15m_s2.csv"))
        assertFalse(TelemetryImportService.isSupportedZipEntry("spool/2026-12-24/harvest_meta.jsonl"))
        assertFalse(TelemetryImportService.isSupportedZipEntry("spool/2026-12-24/schema_v4.json"))
        assertFalse(TelemetryImportService.isSupportedZipEntry("notes.txt"))
    }
}
