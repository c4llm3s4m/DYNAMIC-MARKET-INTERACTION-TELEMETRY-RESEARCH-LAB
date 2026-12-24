package com.siam.dmiatrl.data.network

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Interceptor
import okhttp3.Response
import kotlin.math.min

enum class LimiterState {
    NORMAL,
    SOFT_PACING,
    GLOBAL_PAUSE,
    BACKOFF
}

data class RateLimitSnapshot(
    val usedWeight1m: Int = 0,
    val limit1m: Int = BinanceRateLimiter.LIMIT_1M,
    val state: LimiterState = LimiterState.NORMAL,
    val pauseUntilMs: Long = 0L,
    val lastHttpCode: Int = 0,
    val consecutiveErrors: Int = 0
)

class RateLimitException(
    val httpCode: Int,
    val retryAfterMs: Long,
    message: String
) : Exception(message)

/**
 * Tracks Binance USD-M Futures IP request weight headers (`X-MBX-USED-WEIGHT-1M`)
 * and enforces minute-aligned pacing and HTTP 429/418 backoff.
 */
class BinanceRateLimiter(
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val LIMIT_1M = 2_400
        const val SOFT_PACING_THRESHOLD = 1_800
        const val GLOBAL_PAUSE_THRESHOLD = 2_000
        const val SOFT_PACING_DELAY_MS = 180L
        const val ROLLOVER_SAFETY_BUFFER_MS = 1_500L
        const val BACKOFF_BASE_SECONDS = 15L
        const val BACKOFF_429_MAX_SECONDS = 120L
        const val BACKOFF_418_MAX_SECONDS = 300L
    }

    private val lock = Any()
    private val _snapshot = MutableStateFlow(RateLimitSnapshot())
    val snapshot: StateFlow<RateLimitSnapshot> = _snapshot.asStateFlow()

    val interceptor = Interceptor { chain ->
        val response: Response = chain.proceed(chain.request())
        val usedWeight = response.header("X-MBX-USED-WEIGHT-1M")?.toIntOrNull()
        val retryAfterSec = response.header("Retry-After")?.toLongOrNull()
        onHttpResponse(response.code, usedWeight, retryAfterSec)
        response
    }

    fun onHttpResponse(
        statusCode: Int,
        usedWeightHeader: Int?,
        retryAfterSeconds: Long?
    ) {
        val now = clockMs()
        synchronized(lock) {
            val current = _snapshot.value
            if (statusCode == 429 || statusCode == 418) {
                val nextErrors = current.consecutiveErrors + 1
                val backoffSeconds = if (retryAfterSeconds != null && retryAfterSeconds > 0L) {
                    val maxCap = if (statusCode == 418) BACKOFF_418_MAX_SECONDS else BACKOFF_429_MAX_SECONDS
                    min(retryAfterSeconds, maxCap)
                } else {
                    val shift = (nextErrors - 1).coerceIn(0, 5)
                    val exp = BACKOFF_BASE_SECONDS * (1L shl shift)
                    val cap = if (statusCode == 418) BACKOFF_418_MAX_SECONDS else BACKOFF_429_MAX_SECONDS
                    min(exp, cap)
                }
                val pauseUntil = now + (backoffSeconds * 1_000L)
                _snapshot.value = current.copy(
                    usedWeight1m = usedWeightHeader ?: current.usedWeight1m,
                    state = LimiterState.BACKOFF,
                    pauseUntilMs = maxOf(current.pauseUntilMs, pauseUntil),
                    lastHttpCode = statusCode,
                    consecutiveErrors = nextErrors
                )
                return
            }

            val updatedWeight = usedWeightHeader ?: current.usedWeight1m
            val effectiveWeight = if (current.pauseUntilMs > 0L && now >= current.pauseUntilMs) {
                usedWeightHeader ?: 0
            } else {
                updatedWeight
            }

            if (current.state == LimiterState.BACKOFF && now < current.pauseUntilMs) {
                _snapshot.value = current.copy(
                    usedWeight1m = effectiveWeight,
                    lastHttpCode = statusCode
                )
                return
            }

            val nextState = when {
                effectiveWeight >= GLOBAL_PAUSE_THRESHOLD -> LimiterState.GLOBAL_PAUSE
                effectiveWeight >= SOFT_PACING_THRESHOLD -> LimiterState.SOFT_PACING
                else -> LimiterState.NORMAL
            }
            val nextPauseUntil = if (nextState == LimiterState.GLOBAL_PAUSE) {
                computeMinuteRolloverMs(now)
            } else {
                0L
            }

            _snapshot.value = RateLimitSnapshot(
                usedWeight1m = effectiveWeight,
                limit1m = LIMIT_1M,
                state = nextState,
                pauseUntilMs = nextPauseUntil,
                lastHttpCode = statusCode,
                consecutiveErrors = 0
            )
        }
    }

    fun computeMinuteRolloverMs(nowMs: Long = clockMs()): Long =
        ((nowMs / 60_000L) + 1L) * 60_000L + ROLLOVER_SAFETY_BUFFER_MS

    fun isPaused(): Boolean {
        refreshIfElapsed()
        val snap = _snapshot.value
        return (snap.state == LimiterState.GLOBAL_PAUSE || snap.state == LimiterState.BACKOFF) &&
            clockMs() < snap.pauseUntilMs
    }

    private fun refreshIfElapsed() {
        val now = clockMs()
        synchronized(lock) {
            val current = _snapshot.value
            if ((current.state == LimiterState.GLOBAL_PAUSE || current.state == LimiterState.BACKOFF) &&
                now >= current.pauseUntilMs
            ) {
                _snapshot.value = current.copy(
                    usedWeight1m = if (current.state == LimiterState.GLOBAL_PAUSE) 0 else current.usedWeight1m,
                    state = if (current.state == LimiterState.GLOBAL_PAUSE) {
                        LimiterState.NORMAL
                    } else if (current.usedWeight1m >= SOFT_PACING_THRESHOLD) {
                        LimiterState.SOFT_PACING
                    } else {
                        LimiterState.NORMAL
                    },
                    pauseUntilMs = 0L
                )
            }
        }
    }

    suspend fun awaitGate() {
        while (true) {
            refreshIfElapsed()
            val snap = _snapshot.value
            val now = clockMs()
            if ((snap.state == LimiterState.GLOBAL_PAUSE || snap.state == LimiterState.BACKOFF) &&
                now < snap.pauseUntilMs
            ) {
                val waitMs = (snap.pauseUntilMs - now).coerceIn(100L, 1_000L)
                delay(waitMs)
            } else {
                if (snap.state == LimiterState.SOFT_PACING) {
                    delay(SOFT_PACING_DELAY_MS)
                }
                return
            }
        }
    }
}
