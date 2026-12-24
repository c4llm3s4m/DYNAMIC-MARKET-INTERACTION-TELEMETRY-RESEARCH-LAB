package com.siam.dmiatrl.harvester

import com.siam.dmiatrl.data.model.OiSample
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.PremiumIndexSample
import com.siam.dmiatrl.data.network.RatioSample

/**
 * Pure-Kotlin per-cycle cache preventing duplicate REST calls across multi-timeframe scans.
 *
 * - Keyed by `symbol` for `premiumIndex`.
 * - Keyed by `(symbol, clampedPeriod)` for futures positioning endpoints (clamping `1m` to `5m`,
 *   matching PerpRadarScanner so `1m` and `5m` reuse the exact same API response within a cycle).
 */
class ScanCycleCache {

    data class FuturesDataBundle(
        val oiHist: List<OiSample>,
        val topPositions: List<RatioSample>,
        val globalLongShort: List<RatioSample>,
        val takerBuySellRatio: Double?,
        val topAccountRatio: Double?
    )

    private val premiumBySymbol = HashMap<String, PremiumIndexSample?>()
    private val futuresBySymbolPeriod = HashMap<String, FuturesDataBundle>()

    var premiumHits: Int = 0
        private set
    var futuresHits: Int = 0
        private set

    fun normalizePeriod(timeframe: Timeframe): String =
        if (timeframe == Timeframe.M1) "5m" else timeframe.apiValue

    suspend fun getOrFetchPremium(
        symbol: String,
        fetcher: suspend () -> PremiumIndexSample?
    ): PremiumIndexSample? {
        val key = symbol.trim().uppercase()
        if (premiumBySymbol.containsKey(key)) {
            premiumHits++
            return premiumBySymbol[key]
        }
        val fetched = fetcher()
        premiumBySymbol[key] = fetched
        return fetched
    }

    suspend fun getOrFetchFuturesData(
        symbol: String,
        timeframe: Timeframe,
        fetcher: suspend (clampedPeriod: String) -> FuturesDataBundle
    ): FuturesDataBundle {
        val period = normalizePeriod(timeframe)
        val key = "${symbol.trim().uppercase()}|$period"
        futuresBySymbolPeriod[key]?.let {
            futuresHits++
            return it
        }
        val fetched = fetcher(period)
        futuresBySymbolPeriod[key] = fetched
        return fetched
    }

    fun clear() {
        premiumBySymbol.clear()
        futuresBySymbolPeriod.clear()
    }
}
