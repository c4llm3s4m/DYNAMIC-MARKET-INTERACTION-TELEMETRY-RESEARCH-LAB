package com.siam.dmiatrl.engine

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.Timeframe
import kotlin.math.abs

/**
 * VALT Volatility & Dead-Market Gating engine.
 * Pure, deterministic, fully driven by [ValtConfig].
 */
object ValtEngine {

    fun rawMovePct(candle: Candle, mode: ValtMoveMode): Double {
        if (candle.close <= 0.0 || !candle.close.isFinite()) return 0.0
        val move = when (mode) {
            ValtMoveMode.BODY_ONLY -> abs(candle.close - candle.open)
            ValtMoveMode.FULL_CANDLE -> candle.high - candle.low
        }
        return ((move / candle.close) * 100.0).coerceAtLeast(0.0)
    }

    fun evaluate(
        candles: List<Candle>,
        timeframe: Timeframe,
        config: ValtConfig = ValtConfig()
    ): ValtVolatilityState {
        val spec = config.forTimeframe(timeframe)
        val period = config.period.coerceAtLeast(1)
        if (candles.isEmpty()) {
            return ValtVolatilityState(
                moveMode = config.moveMode,
                period = period,
                targetVolPct = spec.minTargetVolPct,
                highIntensityPct = spec.highIntensityPct,
                isDeadMarket = true
            )
        }
        val base = if (candles.size < period) candles else candles.dropLast(1)
        val window = base.takeLast(period)
        val yardstick = if (window.isEmpty()) 0.0 else window.map { rawMovePct(it, config.moveMode) }.average()
        val safeTarget = spec.minTargetVolPct.coerceIn(0.25, 100.0)
        val scale = (yardstick / safeTarget).coerceIn(0.0, 1.0)
        val latestMove = rawMovePct(candles.last(), config.moveMode)
        val ratio = if (yardstick > 0.0) latestMove / yardstick else 0.0
        return ValtVolatilityState(
            moveMode = config.moveMode,
            period = period,
            targetVolPct = safeTarget,
            highIntensityPct = spec.highIntensityPct,
            rawIntensityYardstick = yardstick,
            volScaleFactor = scale,
            latestRawMovePct = latestMove,
            intensityRatio = ratio,
            isDeadMarket = scale < 1.0,
            isHighIntensity = yardstick >= spec.highIntensityPct
        )
    }
}
