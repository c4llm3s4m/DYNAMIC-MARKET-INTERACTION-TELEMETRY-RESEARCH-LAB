package com.siam.dmiatrl.data.model

import kotlinx.serialization.Serializable

/**
 * Unit reported by Binance USD-M Futures Open Interest endpoints.
 */
@Serializable
enum class OiUnit(val label: String) {
    BASE_CONTRACTS("Base contracts")
}

/**
 * Explicit status describing real historical OI availability for the active series.
 */
enum class OiAvailabilityStatus(val label: String) {
    AVAILABLE("OI Available"),
    PARTIAL("Partial OI coverage"),
    CADENCE_MISMATCH("OI cadence mismatch"),
    LOADING("Loading OI"),
    UNAVAILABLE("OI unavailable"),
    OFFLINE("Offline — cached OI only")
}

/**
 * A single real Open Interest sample aligned by exchange timestamp.
 */
data class OiSample(
    val symbol: String,
    val periodApi: String,
    val timestampMs: Long,
    val openInterestContracts: Double,
    val openInterestValueUsd: Double = 0.0,
    val isLiveSnapshot: Boolean = false,
    val source: String = BINANCE_OI_SOURCE,
    val unit: OiUnit = OiUnit.BASE_CONTRACTS
) {
    fun isValid(): Boolean =
        timestampMs > 0L &&
            openInterestContracts.isFinite() &&
            openInterestContracts > 0.0

    companion object {
        const val BINANCE_OI_SOURCE = "Binance USD-M Futures openInterestHist"
        const val BINANCE_LIVE_OI_SOURCE = "Binance USD-M Futures openInterest"
        const val BOUNDARY_MATCH_TOLERANCE_MS = 2_000L
        const val LIVE_FRESHNESS_MAX_AGE_MS = 120_000L
        const val MAX_PAGE_LIMIT = 500
        const val RETENTION_WINDOW_MS = 30L * 86_400_000L

        fun retentionCutoffMs(nowMs: Long = System.currentTimeMillis()): Long =
            nowMs - RETENTION_WINDOW_MS

        /**
         * Timeframes natively supported by Binance `/futures/data/openInterestHist`.
         * NOTE: `1m` is NOT supported by Binance; DMIATRL reports CADENCE_MISMATCH rather
         * than fabricating 1m OI or silently resampling from 5m.
         */
        fun supportedBinancePeriod(timeframe: Timeframe): String? = when (timeframe) {
            Timeframe.M1 -> null
            Timeframe.M5 -> "5m"
            Timeframe.M15 -> "15m"
            Timeframe.M30 -> "30m"
            Timeframe.H1 -> "1h"
            Timeframe.H4 -> "4h"
            Timeframe.D1 -> "1d"
        }
    }
}

data class OiCoverageState(
    val symbol: String = MarketSymbol.DEFAULT_SYMBOL,
    val timeframe: Timeframe = Timeframe.DEFAULT,
    val status: OiAvailabilityStatus = OiAvailabilityStatus.LOADING,
    val samples: List<OiSample> = emptyList(),
    val liveSample: OiSample? = null,
    val lastFetchedMs: Long = 0L,
    val message: String? = null,
    val source: String = OiSample.BINANCE_OI_SOURCE,
    val unit: OiUnit = OiUnit.BASE_CONTRACTS,
    val predates30dRetention: Boolean = false
) {
    /**
     * Exact bar-boundary lookup map (`openTimeMs -> OiSample`) using documented tolerance.
     * Never interpolates missing bars or substitutes price.
     */
    fun toAlignedMap(): Map<Long, OiSample> {
        val map = LinkedHashMap<Long, OiSample>(samples.size + 1)
        for (s in samples) {
            if (s.isValid()) {
                map[s.timestampMs] = s
            }
        }
        return map
    }
}
