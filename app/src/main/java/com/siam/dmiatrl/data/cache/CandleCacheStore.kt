package com.siam.dmiatrl.data.cache

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.Timeframe

/**
 * Persistent local storage contract for confirmed closed OHLCV candles.
 * Forming candles are never persisted as final historical bars.
 */
interface CandleCacheStore {
    suspend fun loadLatest(symbol: String, timeframe: Timeframe, limit: Int): List<Candle>
    suspend fun loadBefore(symbol: String, timeframe: Timeframe, beforeOpenTimeMs: Long, limit: Int): List<Candle>
    suspend fun upsertClosedCandles(symbol: String, timeframe: Timeframe, candles: List<Candle>)
    suspend fun countCandles(symbol: String, timeframe: Timeframe): Int
    suspend fun pruneExcess(symbol: String, timeframe: Timeframe, keepLatest: Int = MAX_CACHED_PER_SERIES)

    companion object {
        const val MAX_CACHED_PER_SERIES = 5_000
    }
}
