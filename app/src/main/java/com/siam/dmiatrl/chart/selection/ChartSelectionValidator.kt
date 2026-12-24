package com.siam.dmiatrl.chart.selection

import com.siam.dmiatrl.data.model.MarketWindowState
import com.siam.dmiatrl.data.model.Timeframe

/**
 * Validates and constructs [ChartSelection] instances strictly against real loaded chart data.
 * Rejects invalid, non-finite, mismatched, or unavailable selections.
 */
object ChartSelectionValidator {

    sealed interface ValidationResult<out T : ChartSelection> {
        data class Valid<T : ChartSelection>(val selection: T) : ValidationResult<T>
        data class Rejected(val reason: String) : ValidationResult<Nothing>
    }

    fun buildCandleSelection(
        window: MarketWindowState,
        openTimeMs: Long
    ): ValidationResult<ChartSelection.CandleSelection> {
        if (openTimeMs <= 0L) {
            return ValidationResult.Rejected("Invalid candle timestamp")
        }
        val candle = window.findCandleByOpenTime(openTimeMs)
            ?: return ValidationResult.Rejected("No candle available at timestamp $openTimeMs")
        if (!candle.isValid()) {
            return ValidationResult.Rejected("Candle OHLCV data is invalid")
        }
        val selection = ChartSelection.CandleSelection(
            symbol = window.symbol,
            timeframe = window.timeframe,
            openTimeMs = candle.openTimeMs,
            closeTimeMs = candle.closeTimeMs,
            open = candle.open,
            high = candle.high,
            low = candle.low,
            close = candle.close,
            volume = candle.volume,
            isClosed = candle.isClosed
        )
        return validate(selection, window.symbol, window.timeframe)
    }

    fun buildPriceSelection(
        window: MarketWindowState,
        price: Double,
        selectedAtMs: Long,
        referenceTimestampMs: Long? = null
    ): ValidationResult<ChartSelection.PriceSelection> {
        if (!price.isFinite() || price <= 0.0) {
            return ValidationResult.Rejected("Selected price must be a finite positive number")
        }
        if (window.latestCandle == null) {
            return ValidationResult.Rejected("Cannot select a price before market data loads")
        }
        val refCandle = referenceTimestampMs?.let { window.findCandleByOpenTime(it) }
        val selection = ChartSelection.PriceSelection(
            symbol = window.symbol,
            timeframe = window.timeframe,
            price = price,
            selectedAtMs = selectedAtMs.coerceAtLeast(1L),
            referenceTimestampMs = refCandle?.openTimeMs,
            contextClosePrice = refCandle?.close ?: window.latestCandle?.close,
            dataStatus = if (refCandle != null && !refCandle.isClosed) {
                ObservationDataStatus.FORMING
            } else {
                ObservationDataStatus.AVAILABLE
            }
        )
        return validate(selection, window.symbol, window.timeframe)
    }

    fun buildRangeSelection(
        window: MarketWindowState,
        firstTimestampMs: Long,
        secondTimestampMs: Long,
        firstPrice: Double? = null,
        secondPrice: Double? = null
    ): ValidationResult<ChartSelection.RangeSelection> {
        if (firstTimestampMs <= 0L || secondTimestampMs <= 0L) {
            return ValidationResult.Rejected("Range timestamps must be positive")
        }
        val startMs: Long
        val endMs: Long
        val startPriceRaw: Double?
        val endPriceRaw: Double?
        if (firstTimestampMs <= secondTimestampMs) {
            startMs = firstTimestampMs
            endMs = secondTimestampMs
            startPriceRaw = firstPrice
            endPriceRaw = secondPrice
        } else {
            startMs = secondTimestampMs
            endMs = firstTimestampMs
            startPriceRaw = secondPrice
            endPriceRaw = firstPrice
        }

        val startCandle = window.findCandleByOpenTime(startMs)
        val endCandle = window.findCandleByOpenTime(endMs)
        val resolvedStartPrice = startPriceRaw?.takeIf { it.isFinite() && it > 0.0 } ?: startCandle?.close
        val resolvedEndPrice = endPriceRaw?.takeIf { it.isFinite() && it > 0.0 } ?: endCandle?.close
        val barCount = window.countBarsInRange(startMs, endMs)
        if (barCount <= 0) {
            return ValidationResult.Rejected("Selected range contains no loaded candles")
        }
        val gapCount = window.countGapsInRange(startMs, endMs)
        val hasGaps = gapCount > 0
        val status = when {
            hasGaps -> ObservationDataStatus.HAS_GAPS
            endCandle != null && !endCandle.isClosed -> ObservationDataStatus.FORMING
            else -> ObservationDataStatus.AVAILABLE
        }
        val selection = ChartSelection.RangeSelection(
            symbol = window.symbol,
            timeframe = window.timeframe,
            startTimestampMs = startMs,
            endTimestampMs = endMs,
            startPrice = resolvedStartPrice,
            endPrice = resolvedEndPrice,
            barCount = barCount,
            hasGaps = hasGaps,
            gapCount = gapCount,
            dataStatus = status
        )
        return validate(selection, window.symbol, window.timeframe)
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : ChartSelection> validate(
        selection: T,
        expectedSymbol: String,
        expectedTimeframe: Timeframe
    ): ValidationResult<T> {
        if (!selection.symbol.equals(expectedSymbol, ignoreCase = true)) {
            return ValidationResult.Rejected("Selection symbol mismatch")
        }
        if (selection.timeframe != expectedTimeframe) {
            return ValidationResult.Rejected("Selection timeframe mismatch")
        }
        return when (selection) {
            is ChartSelection.CandleSelection -> {
                val ok = selection.openTimeMs > 0L &&
                    selection.closeTimeMs >= selection.openTimeMs &&
                    selection.open.isFinite() && selection.open > 0.0 &&
                    selection.high.isFinite() && selection.high >= maxOf(selection.open, selection.close, selection.low) &&
                    selection.low.isFinite() && selection.low > 0.0 &&
                    selection.low <= minOf(selection.open, selection.close, selection.high) &&
                    selection.close.isFinite() && selection.close > 0.0 &&
                    selection.volume.isFinite() && selection.volume >= 0.0
                if (ok) ValidationResult.Valid(selection)
                else ValidationResult.Rejected("Candle selection failed OHLCV bounds check")
            }

            is ChartSelection.PriceSelection -> {
                if (selection.price.isFinite() && selection.price > 0.0 && selection.selectedAtMs > 0L) {
                    ValidationResult.Valid(selection)
                } else {
                    ValidationResult.Rejected("Price selection must be finite and positive")
                }
            }

            is ChartSelection.RangeSelection -> {
                val pricesValid = (selection.startPrice == null || (selection.startPrice.isFinite() && selection.startPrice > 0.0)) &&
                    (selection.endPrice == null || (selection.endPrice.isFinite() && selection.endPrice > 0.0))
                val ok = selection.startTimestampMs > 0L &&
                    selection.endTimestampMs >= selection.startTimestampMs &&
                    selection.barCount > 0 &&
                    pricesValid
                if (ok) ValidationResult.Valid(selection)
                else ValidationResult.Rejected("Range selection failed boundary checks")
            }
        }
    }
}
