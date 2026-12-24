package com.siam.dmiatrl.engine

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.OiSample
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.RatioSample

/**
 * Pure-Kotlin strictly **causal** historical telemetry evaluator for a selected chart candle.
 *
 * Guarantees ZERO look-ahead bias:
 * - Slices `candles` to `openTimeMs <= targetOpenTimeMs`.
 * - Slices `oiHist`, `topPositions`, and `globalLongShort` to `timestampMs <= target.closeTimeMs`.
 * - Passes `premiumIndex = null`, `takerBuySellRatio = null`, and `topAccountRatio = null` for
 *   historical bars so current live funding/basis/latest ratios are NEVER falsely stamped onto
 *   past candles.
 */
object CausalTelemetryResolver {

    fun evaluateAtCandle(
        symbol: String,
        timeframe: Timeframe,
        targetOpenTimeMs: Long,
        candles: List<Candle>,
        oiHist: List<OiSample>,
        topPositions: List<RatioSample>,
        globalLongShort: List<RatioSample>,
        config: TelemetryConfig = TelemetryConfig.DEFAULT
    ): FullTelemetryState? {
        if (candles.isEmpty()) return null
        val slicedCandles = candles.filter { it.openTimeMs <= targetOpenTimeMs }
        val target = slicedCandles.lastOrNull() ?: return null
        if (target.openTimeMs != targetOpenTimeMs) return null

        val cutoffMs = target.closeTimeMs
        val slicedOi = oiHist.filter { it.timestampMs <= cutoffMs }
        val slicedTopPos = topPositions.filter { it.timestampMs <= cutoffMs }
        val slicedGlobal = globalLongShort.filter { it.timestampMs <= cutoffMs }

        return FullTelemetryEvaluator.evaluate(
            symbol = symbol,
            timeframe = timeframe,
            candles = slicedCandles,
            oiHist = slicedOi,
            premiumIndex = null,
            topPositions = slicedTopPos,
            globalLongShort = slicedGlobal,
            takerBuySellRatio = null,
            topAccountRatio = null,
            livePrice = target.close,
            config = config,
            capturedAtMs = cutoffMs
        )
    }
}
