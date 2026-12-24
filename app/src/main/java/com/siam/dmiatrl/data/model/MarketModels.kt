package com.siam.dmiatrl.data.model

import kotlinx.serialization.Serializable

@Serializable
enum class Timeframe(
    val apiValue: String,
    val label: String,
    val durationMs: Long
) {
    M1("1m", "1m", 60_000L),
    M5("5m", "5m", 300_000L),
    M15("15m", "15m", 900_000L),
    M30("30m", "30m", 1_800_000L),
    H1("1h", "1h", 3_600_000L),
    H4("4h", "4h", 14_400_000L),
    D1("1d", "1D", 86_400_000L);

    companion object {
        val DEFAULT: Timeframe = M15

        fun fromApi(value: String?): Timeframe {
            val normalized = value?.trim()?.lowercase() ?: return DEFAULT
            return entries.firstOrNull { it.apiValue.equals(normalized, ignoreCase = true) } ?: DEFAULT
        }
    }
}

@Serializable
data class MarketSymbol(
    val symbol: String,
    val baseAsset: String,
    val quoteAsset: String = "USDT",
    val contractType: String = "PERPETUAL",
    val pricePrecision: Int = 2,
    val quantityPrecision: Int = 3,
    val tickSize: Double = 0.01
) {
    val marketBadge: String
        get() = "$quoteAsset PERP"

    companion object {
        const val DEFAULT_SYMBOL = "BTCUSDT"

        /**
         * Metadata-only fallback list used strictly for symbol selection when
         * exchangeInfo has never been fetched yet. Contains no price data.
         */
        val SEED_METADATA = listOf(
            MarketSymbol("BTCUSDT", "BTC", tickSize = 0.1, pricePrecision = 1, quantityPrecision = 3),
            MarketSymbol("ETHUSDT", "ETH", tickSize = 0.01, pricePrecision = 2, quantityPrecision = 3),
            MarketSymbol("SOLUSDT", "SOL", tickSize = 0.01, pricePrecision = 2, quantityPrecision = 0),
            MarketSymbol("BNBUSDT", "BNB", tickSize = 0.01, pricePrecision = 2, quantityPrecision = 2),
            MarketSymbol("XRPUSDT", "XRP", tickSize = 0.0001, pricePrecision = 4, quantityPrecision = 1),
            MarketSymbol("DOGEUSDT", "DOGE", tickSize = 0.00001, pricePrecision = 5, quantityPrecision = 0),
            MarketSymbol("AVAXUSDT", "AVAX", tickSize = 0.001, pricePrecision = 3, quantityPrecision = 0),
            MarketSymbol("LINKUSDT", "LINK", tickSize = 0.001, pricePrecision = 3, quantityPrecision = 2)
        )
    }
}

data class Candle(
    val openTimeMs: Long,
    val closeTimeMs: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val quoteVolume: Double = 0.0,
    val trades: Long = 0L,
    val isClosed: Boolean,
    val takerBuyBaseVolume: Double = 0.0
) {
    val takerSellBaseVolume: Double
        get() = (volume - takerBuyBaseVolume).coerceAtLeast(0.0)

    val volumeDelta: Double
        get() = takerBuyBaseVolume - takerSellBaseVolume

    val timeSeconds: Long
        get() = openTimeMs / 1000L

    val isBullish: Boolean
        get() = close >= open

    val changePct: Double
        get() = if (open > 0.0 && open.isFinite() && close.isFinite()) {
            ((close - open) / open) * 100.0
        } else {
            0.0
        }

    fun isValid(): Boolean =
        openTimeMs > 0L &&
            closeTimeMs >= openTimeMs &&
            open.isFinite() && open > 0.0 &&
            high.isFinite() && high > 0.0 &&
            low.isFinite() && low > 0.0 &&
            close.isFinite() && close > 0.0 &&
            volume.isFinite() && volume >= 0.0 &&
            high >= maxOf(open, close, low) &&
            low <= minOf(open, close, high)
}

data class GapRange(
    val afterOpenTimeMs: Long,
    val beforeOpenTimeMs: Long,
    val missingBars: Int
)

enum class ConnectionState(val label: String) {
    CONNECTING("Connecting"),
    SYNCING("Syncing"),
    LIVE("Live"),
    RECONNECTING("Reconnecting"),
    STALE("Stale"),
    RATE_LIMITED("Rate limited"),
    OFFLINE("Offline"),
    ERROR("Error")
}

data class DataFreshness(
    val connectionState: ConnectionState = ConnectionState.CONNECTING,
    val lastUpdateMs: Long = 0L,
    val sourceLabel: String = "Binance USD-M",
    val errorMessage: String? = null,
    val usedWeight1m: Int = 0,
    val rateLimit1m: Int = 2400,
    val hasCachedFallback: Boolean = false
)

data class MarketWindowState(
    val symbol: String = MarketSymbol.DEFAULT_SYMBOL,
    val timeframe: Timeframe = Timeframe.DEFAULT,
    val closedCandles: List<Candle> = emptyList(),
    val formingCandle: Candle? = null,
    val gaps: List<GapRange> = emptyList(),
    val hasMoreHistory: Boolean = true,
    val isLoadingInitial: Boolean = false,
    val isLoadingOlder: Boolean = false,
    val revision: Long = 0L
) {
    val latestCandle: Candle?
        get() = formingCandle ?: closedCandles.lastOrNull()

    val totalVisibleBars: Int
        get() = closedCandles.size + if (formingCandle != null) 1 else 0

    fun allCandlesAscending(): List<Candle> {
        val forming = formingCandle ?: return closedCandles
        if (closedCandles.isEmpty()) return listOf(forming)
        return if (forming.openTimeMs > closedCandles.last().openTimeMs) {
            closedCandles + forming
        } else {
            closedCandles
        }
    }

    fun findCandleByOpenTime(openTimeMs: Long): Candle? {
        val forming = formingCandle
        if (forming != null && forming.openTimeMs == openTimeMs) return forming
        return closedCandles.binarySearchBy(openTimeMs) { it.openTimeMs }
            .takeIf { it >= 0 }
            ?.let { closedCandles[it] }
    }

    fun findCandleByTimeSeconds(timeSeconds: Long): Candle? =
        findCandleByOpenTime(timeSeconds * 1000L)

    fun countGapsInRange(startOpenTimeMs: Long, endOpenTimeMs: Long): Int {
        val lo = minOf(startOpenTimeMs, endOpenTimeMs)
        val hi = maxOf(startOpenTimeMs, endOpenTimeMs)
        return gaps.count { gap ->
            gap.afterOpenTimeMs < hi && gap.beforeOpenTimeMs > lo
        }
    }

    fun countBarsInRange(startOpenTimeMs: Long, endOpenTimeMs: Long): Int {
        val lo = minOf(startOpenTimeMs, endOpenTimeMs)
        val hi = maxOf(startOpenTimeMs, endOpenTimeMs)
        var count = 0
        for (candle in closedCandles) {
            if (candle.openTimeMs in lo..hi) count++
        }
        val forming = formingCandle
        if (forming != null && forming.openTimeMs in lo..hi &&
            (closedCandles.isEmpty() || forming.openTimeMs > closedCandles.last().openTimeMs)
        ) {
            count++
        }
        return count
    }
}
