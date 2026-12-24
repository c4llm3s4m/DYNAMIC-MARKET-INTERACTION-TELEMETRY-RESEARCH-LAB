package com.siam.dmiatrl.harvester

import com.siam.dmiatrl.data.model.Candle

/**
 * Pure-Kotlin helper preventing late-batch clock skew from falsely marking an incomplete
 * candle as closed. Always uses the **per-symbol** fetch completion timestamp (`symbolCapturedAtMs`),
 * never a shared batch-end timestamp.
 */
object ClosedBarSelector {

    const val CLOSE_SETTLE_MARGIN_MS: Long = 2_000L

    /**
     * Returns the latest candle whose `closeTimeMs <= symbolCapturedAtMs - settleMarginMs`.
     */
    fun selectLatestClosedBar(
        candles: List<Candle>,
        symbolCapturedAtMs: Long,
        settleMarginMs: Long = CLOSE_SETTLE_MARGIN_MS
    ): Candle? {
        if (candles.isEmpty() || symbolCapturedAtMs <= 0L) return null
        val cutoffMs = symbolCapturedAtMs - settleMarginMs.coerceAtLeast(0L)
        return candles
            .asSequence()
            .filter { it.closeTimeMs <= cutoffMs }
            .maxByOrNull { it.closeTimeMs }
    }

    fun isBarClosed(
        barCloseTimeMs: Long,
        symbolCapturedAtMs: Long,
        settleMarginMs: Long = CLOSE_SETTLE_MARGIN_MS
    ): Boolean {
        if (barCloseTimeMs <= 0L || symbolCapturedAtMs <= 0L) return false
        return barCloseTimeMs <= (symbolCapturedAtMs - settleMarginMs.coerceAtLeast(0L))
    }

    /**
     * Returns clamped `[0.0, 1.0]` progress ratio of an intra-bar snapshot.
     */
    fun barElapsedRatio(
        barOpenTimeMs: Long,
        barCloseTimeMs: Long,
        symbolCapturedAtMs: Long
    ): Double {
        val duration = barCloseTimeMs - barOpenTimeMs
        if (duration <= 0L || symbolCapturedAtMs <= 0L) return 0.0
        return ((symbolCapturedAtMs - barOpenTimeMs).toDouble() / duration.toDouble())
            .coerceIn(0.0, 1.0)
    }

    /**
     * Deterministic idempotent event key for closed-bar independent harvest rows.
     */
    fun closedBarHarvestId(symbol: String, timeframeApi: String, barCloseTimeMs: Long): String =
        "ih-closed-${symbol.trim().uppercase()}-${timeframeApi.trim().lowercase()}-$barCloseTimeMs"
}
