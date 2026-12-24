package com.siam.dmiatrl

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.OiAvailabilityStatus
import com.siam.dmiatrl.data.model.OiSample
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.BinanceOiPaginator
import com.siam.dmiatrl.indicator.tsi.TsiCalculationMode
import com.siam.dmiatrl.indicator.tsi.TsiIndicator
import com.siam.dmiatrl.indicator.tsi.TsiSettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BinanceOiPaginatorTest {

    private fun sample(ts: Long, oi: Double = 1000.0) = OiSample(
        symbol = "BTCUSDT",
        periodApi = "15m",
        timestampMs = ts,
        openInterestContracts = oi
    )

    @Test
    fun fetchBackwardToTarget_paginatesUsingEndTimeMinusOne() = runTest {
        val step = 900_000L // 15m
        val nowMs = 1_800_000_000_000L
        val oldestTarget = nowMs - 800 * step

        val allSamples = (0 until 1_200).map { i ->
            sample(nowMs - (1_199 - i) * step, oi = 1000.0 + i)
        }
        val requestedEndTimes = mutableListOf<Long?>()

        val result = BinanceOiPaginator.fetchBackwardToTarget(
            oldestNeededMs = oldestTarget,
            nowMs = nowMs,
            maxPages = 4
        ) { limit, endTimeMs ->
            requestedEndTimes.add(endTimeMs)
            val eligible = if (endTimeMs == null) allSamples else allSamples.filter { it.timestampMs <= endTimeMs }
            eligible.takeLast(limit)
        }

        assertEquals(2, result.pagesFetched)
        assertNull(requestedEndTimes[0])
        assertEquals(allSamples[1_200 - 500].timestampMs - 1L, requestedEndTimes[1])
        assertEquals(1_000, result.samples.size)
        assertFalse(result.predates30dRetention)
        assertTrue(result.samples.first().timestampMs <= oldestTarget)
    }

    @Test
    fun fetchBackwardToTarget_stopsAt30dRetentionCutoffAndFlagsPredates() = runTest {
        val nowMs = 1_800_000_000_000L
        val cutoffMs = OiSample.retentionCutoffMs(nowMs)
        val step = 3_600_000L // 1h (720 bars in 30d)
        val oldestTarget = cutoffMs - 10L * 86_400_000L // 40d ago (predates 30d retention)

        val allSamples = (0 until 1_000).map { i ->
            sample(nowMs - (999 - i) * step, oi = 500.0 + i)
        }
        val endTimes = mutableListOf<Long?>()

        val result = BinanceOiPaginator.fetchBackwardToTarget(
            oldestNeededMs = oldestTarget,
            nowMs = nowMs,
            maxPages = 5
        ) { limit, endTimeMs ->
            endTimes.add(endTimeMs)
            val eligible = if (endTimeMs == null) allSamples else allSamples.filter { it.timestampMs <= endTimeMs }
            eligible.takeLast(limit)
        }

        assertTrue(result.predates30dRetention)
        assertTrue(result.hitRetentionBoundary)
        // Every retained sample must be >= 30d cutoff
        assertTrue(result.samples.all { it.timestampMs >= cutoffMs })
        // Stopped once retention boundary was crossed (no page fetched strictly before cutoff)
        assertTrue(endTimes.filterNotNull().all { it >= cutoffMs })
    }

    @Test
    fun fetchBackwardToTarget_stopsEarlyOnShortPage() = runTest {
        val nowMs = 1_800_000_000_000L
        val res = BinanceOiPaginator.fetchBackwardToTarget(
            oldestNeededMs = nowMs - 10L * 86_400_000L,
            nowMs = nowMs,
            maxPages = 4
        ) { _, _ ->
            listOf(sample(nowMs - 900_000L), sample(nowMs))
        }
        assertEquals(1, res.pagesFetched)
        assertTrue(res.hitRetentionBoundary)
        assertEquals(2, res.samples.size)
        assertFalse(res.predates30dRetention)
    }

    @Test
    fun tsiComputeSeries_flagsPredates30dRetentionInResearchSafeMode() {
        val nowMs = 1_800_000_000_000L
        val oldStart = OiSample.retentionCutoffMs(nowMs) - 2L * 86_400_000L
        val step = Timeframe.H1.durationMs
        val candles = (0 until 5).map { i ->
            val openMs = oldStart + i * step
            Candle(openMs, openMs + step - 1L, 100.0, 101.0, 99.0, 100.5, 10.0, isClosed = true)
        }
        val res = TsiIndicator.computeSeries(
            symbol = "BTCUSDT",
            timeframe = Timeframe.H1,
            candles = candles,
            rawSettings = TsiSettings(mode = TsiCalculationMode.RESEARCH_SAFE),
            oiByOpenTimeMs = emptyMap(),
            oiStatus = OiAvailabilityStatus.UNAVAILABLE,
            oiMessage = "No OI history",
            nowMs = nowMs
        )
        assertTrue(res.predates30dRetention)
        assertTrue(res.oiStatusMessage?.contains("predates 30d retention", ignoreCase = true) == true)
        assertTrue(res.bars.all { it.tsi == null })
    }
}
