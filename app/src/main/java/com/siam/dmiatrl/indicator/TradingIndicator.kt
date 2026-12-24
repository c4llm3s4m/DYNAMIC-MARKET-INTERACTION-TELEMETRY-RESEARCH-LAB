package com.siam.dmiatrl.indicator

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.Timeframe

/**
 * Contract for future custom trading indicators (expected ~4 custom indicators).
 *
 * Part 1 reserves this interface only. No indicator calculations or general
 * Pine Script interpreter are implemented until source scripts are provided and reviewed.
 */
interface TradingIndicator {
    val descriptor: IndicatorDescriptor

    fun compute(
        symbol: String,
        timeframe: Timeframe,
        candles: List<Candle>
    ): IndicatorOutput
}
