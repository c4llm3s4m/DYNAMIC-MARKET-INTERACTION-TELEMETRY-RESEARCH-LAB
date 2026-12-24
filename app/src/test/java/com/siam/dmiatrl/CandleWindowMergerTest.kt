package com.siam.dmiatrl

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.CandleWindowMerger
import com.siam.dmiatrl.data.model.MarketWindowState
import com.siam.dmiatrl.data.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CandleWindowMergerTest {

    private fun bar(
        openTimeMs: Long,
        close: Double = 100.0,
        isClosed: Boolean = true,
        tf: Timeframe = Timeframe.M5
    ) = Candle(
        openTimeMs = openTimeMs,
        closeTimeMs = openTimeMs + tf.durationMs - 1L,
        open = close - 1.0,
        high = close + 2.0,
        low = close - 2.0,
        close = close,
        volume = 10.0,
        isClosed = isClosed
    )

    @Test
    fun merge_ordersAscendingAndDeduplicates() {
        val t0 = 1_700_000_000_000L
        val step = Timeframe.M5.durationMs
        val result = CandleWindowMerger.merge(
            existingClosed = listOf(bar(t0 + step, close = 101.0)),
            existingForming = null,
            incoming = listOf(
                bar(t0 + 2 * step, close = 103.0),
                bar(t0, close = 99.0),
                bar(t0 + step, close = 102.0) // duplicate with updated close
            ),
            timeframe = Timeframe.M5
        )
        assertEquals(3, result.closedCandles.size)
        assertEquals(t0, result.closedCandles[0].openTimeMs)
        assertEquals(102.0, result.closedCandles[1].close, 1e-9)
        assertEquals(t0 + 2 * step, result.closedCandles[2].openTimeMs)
        assertTrue(result.gaps.isEmpty())
    }

    @Test
    fun merge_separatesClosedFromFormingAndPromotesOnClose() {
        val t0 = 1_700_000_000_000L
        val step = Timeframe.M5.durationMs
        val forming = bar(t0 + step, close = 105.0, isClosed = false)
        val first = CandleWindowMerger.merge(
            existingClosed = listOf(bar(t0, close = 100.0)),
            existingForming = null,
            incoming = listOf(forming),
            timeframe = Timeframe.M5
        )
        assertEquals(1, first.closedCandles.size)
        assertNotNull(first.formingCandle)
        assertEquals(105.0, first.formingCandle!!.close, 1e-9)

        val closedNow = bar(t0 + step, close = 106.5, isClosed = true)
        val second = CandleWindowMerger.merge(
            existingClosed = first.closedCandles,
            existingForming = first.formingCandle,
            incoming = listOf(closedNow),
            timeframe = Timeframe.M5
        )
        assertEquals(2, second.closedCandles.size)
        assertNull(second.formingCandle)
        assertEquals(106.5, second.closedCandles.last().close, 1e-9)
    }

    @Test
    fun merge_detectsGapsWithoutInterpolating() {
        val t0 = 1_700_000_000_000L
        val step = Timeframe.M5.durationMs
        val result = CandleWindowMerger.merge(
            existingClosed = emptyList(),
            existingForming = null,
            incoming = listOf(
                bar(t0, close = 100.0),
                bar(t0 + 4 * step, close = 110.0) // 3 bars missing
            ),
            timeframe = Timeframe.M5
        )
        assertEquals(2, result.closedCandles.size) // NEVER fabricates missing bars
        assertEquals(1, result.gaps.size)
        assertEquals(3, result.gaps.first().missingBars)
        assertEquals(t0, result.gaps.first().afterOpenTimeMs)
        assertEquals(t0 + 4 * step, result.gaps.first().beforeOpenTimeMs)
    }

    @Test
    fun merge_boundsClosedWindowMemory() {
        val t0 = 1_700_000_000_000L
        val step = Timeframe.M5.durationMs
        val incoming = (0 until 50).map { bar(t0 + it * step, close = 100.0 + it) }
        val result = CandleWindowMerger.merge(
            existingClosed = emptyList(),
            existingForming = null,
            incoming = incoming,
            timeframe = Timeframe.M5,
            maxClosedBars = 20,
            keepNewestOnTrim = true
        )
        assertEquals(20, result.closedCandles.size)
        assertTrue(result.trimmedOldest)
        assertEquals(t0 + 30 * step, result.closedCandles.first().openTimeMs)
    }

    @Test
    fun applyLiveUpdate_updatesFormingCandleInPlace() {
        val t0 = 1_700_000_000_000L
        val step = Timeframe.M1.durationMs
        val initial = MarketWindowState(
            symbol = "BTCUSDT",
            timeframe = Timeframe.M1,
            closedCandles = listOf(bar(t0, close = 100.0, tf = Timeframe.M1)),
            formingCandle = bar(t0 + step, close = 101.0, isClosed = false, tf = Timeframe.M1),
            revision = 1L
        )
        val updated = CandleWindowMerger.applyLiveUpdate(
            initial,
            bar(t0 + step, close = 102.5, isClosed = false, tf = Timeframe.M1)
        )
        assertEquals(1, updated.closedCandles.size)
        assertEquals(102.5, updated.formingCandle!!.close, 1e-9)
        assertEquals(2L, updated.revision)
    }
}
