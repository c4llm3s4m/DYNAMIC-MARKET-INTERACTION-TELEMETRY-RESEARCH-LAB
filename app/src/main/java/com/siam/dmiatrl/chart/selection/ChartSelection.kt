package com.siam.dmiatrl.chart.selection

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.Timeframe
import kotlinx.serialization.Serializable

/**
 * Interactive chart tool mode controlling how taps on the candlestick chart are interpreted.
 */
@Serializable
enum class ChartToolMode(val label: String) {
    BROWSE("Crosshair"),
    CANDLE("Candle"),
    PRICE("Price"),
    RANGE("Range")
}

/**
 * Data quality status attached to any chart observation consumed by inspectors or Part 2 research.
 */
@Serializable
enum class ObservationDataStatus(val label: String) {
    AVAILABLE("Complete"),
    FORMING("Forming (live)"),
    HAS_GAPS("Contains data gaps"),
    PARTIAL("Partial / offline cache"),
    UNAVAILABLE("Unavailable")
}

/**
 * Typed, reusable chart selection contract consumed by Part 1's inspector and Part 2's
 * telemetry, rule-anchoring, S/R investigation, and directional-outcome modules.
 */
@Serializable
sealed interface ChartSelection {
    val symbol: String
    val timeframe: Timeframe
    val dataStatus: ObservationDataStatus

    /**
     * Exact selection of a single candlestick bar (`CANDLE_SELECTION`).
     */
    @Serializable
    data class CandleSelection(
        override val symbol: String,
        override val timeframe: Timeframe,
        val openTimeMs: Long,
        val closeTimeMs: Long,
        val open: Double,
        val high: Double,
        val low: Double,
        val close: Double,
        val volume: Double,
        val isClosed: Boolean,
        override val dataStatus: ObservationDataStatus = if (isClosed) {
            ObservationDataStatus.AVAILABLE
        } else {
            ObservationDataStatus.FORMING
        }
    ) : ChartSelection {
        fun refreshFrom(candle: Candle): CandleSelection = copy(
            closeTimeMs = candle.closeTimeMs,
            open = candle.open,
            high = candle.high,
            low = candle.low,
            close = candle.close,
            volume = candle.volume,
            isClosed = candle.isClosed,
            dataStatus = if (candle.isClosed) {
                ObservationDataStatus.AVAILABLE
            } else {
                ObservationDataStatus.FORMING
            }
        )
    }

    /**
     * User-selected horizontal price coordinate (`PRICE_SELECTION`).
     *
     * Intentionally distinct from a historical telemetry snapshot: it records only the
     * price level and selection timestamp/context supplied by the user.
     */
    @Serializable
    data class PriceSelection(
        override val symbol: String,
        override val timeframe: Timeframe,
        val price: Double,
        val selectedAtMs: Long,
        val referenceTimestampMs: Long? = null,
        val contextClosePrice: Double? = null,
        override val dataStatus: ObservationDataStatus = ObservationDataStatus.AVAILABLE
    ) : ChartSelection

    /**
     * User-selected time/candle range (`RANGE_SELECTION`).
     */
    @Serializable
    data class RangeSelection(
        override val symbol: String,
        override val timeframe: Timeframe,
        val startTimestampMs: Long,
        val endTimestampMs: Long,
        val startPrice: Double? = null,
        val endPrice: Double? = null,
        val barCount: Int = 0,
        val hasGaps: Boolean = false,
        val gapCount: Int = 0,
        override val dataStatus: ObservationDataStatus = if (hasGaps) {
            ObservationDataStatus.HAS_GAPS
        } else {
            ObservationDataStatus.AVAILABLE
        }
    ) : ChartSelection {
        val durationMs: Long
            get() = (endTimestampMs - startTimestampMs).coerceAtLeast(0L)

        val priceDelta: Double?
            get() {
                val s = startPrice ?: return null
                val e = endPrice ?: return null
                return if (s.isFinite() && e.isFinite()) e - s else null
            }

        val priceDeltaPct: Double?
            get() {
                val s = startPrice ?: return null
                val e = endPrice ?: return null
                return if (s.isFinite() && e.isFinite() && s > 0.0) ((e - s) / s) * 100.0 else null
            }
    }
}
