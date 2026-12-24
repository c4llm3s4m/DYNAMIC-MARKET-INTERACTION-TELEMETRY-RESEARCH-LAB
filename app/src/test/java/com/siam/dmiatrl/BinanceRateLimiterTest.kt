package com.siam.dmiatrl

import com.siam.dmiatrl.data.network.BinanceRateLimiter
import com.siam.dmiatrl.data.network.LimiterState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BinanceRateLimiterTest {

    @Test
    fun weightThresholds_transitionCorrectly() {
        var now = 1_700_000_000_000L
        val limiter = BinanceRateLimiter(clockMs = { now })

        limiter.onHttpResponse(200, usedWeightHeader = 500, retryAfterSeconds = null)
        assertEquals(LimiterState.NORMAL, limiter.snapshot.value.state)

        limiter.onHttpResponse(200, usedWeightHeader = 1_850, retryAfterSeconds = null)
        assertEquals(LimiterState.SOFT_PACING, limiter.snapshot.value.state)

        limiter.onHttpResponse(200, usedWeightHeader = 2_100, retryAfterSeconds = null)
        assertEquals(LimiterState.GLOBAL_PAUSE, limiter.snapshot.value.state)
        assertTrue(limiter.isPaused())

        // Advance past minute rollover boundary
        now = limiter.snapshot.value.pauseUntilMs + 10L
        assertFalse(limiter.isPaused())
        assertEquals(LimiterState.NORMAL, limiter.snapshot.value.state)
    }

    @Test
    fun http429_respectsRetryAfterHeader() {
        var now = 1_700_000_000_000L
        val limiter = BinanceRateLimiter(clockMs = { now })

        limiter.onHttpResponse(429, usedWeightHeader = 2_400, retryAfterSeconds = 30L)
        assertEquals(LimiterState.BACKOFF, limiter.snapshot.value.state)
        assertEquals(now + 30_000L, limiter.snapshot.value.pauseUntilMs)
        assertTrue(limiter.isPaused())

        now += 31_000L
        assertFalse(limiter.isPaused())
    }
}
