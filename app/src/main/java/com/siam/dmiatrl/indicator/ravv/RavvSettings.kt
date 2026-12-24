package com.siam.dmiatrl.indicator.ravv

import com.siam.dmiatrl.data.model.Candle
import kotlinx.serialization.Serializable

/**
 * Price source options matching standard TradingView Pine Script `input.source(...)` values.
 */
@Serializable
enum class RavvPriceSource(val label: String) {
    HLC3("HLC3"),
    CLOSE("Close"),
    OPEN("Open"),
    HIGH("High"),
    LOW("Low"),
    HL2("HL2"),
    OHLC4("OHLC4"),
    HLCC4("HLCC4");

    fun extract(candle: Candle): Double = when (this) {
        HLC3 -> (candle.high + candle.low + candle.close) / 3.0
        CLOSE -> candle.close
        OPEN -> candle.open
        HIGH -> candle.high
        LOW -> candle.low
        HL2 -> (candle.high + candle.low) / 2.0
        OHLC4 -> (candle.open + candle.high + candle.low + candle.close) / 4.0
        HLCC4 -> (candle.high + candle.low + candle.close + candle.close) / 4.0
    }
}

/**
 * Configurable parameters for "RAVV: ADX-Anchored VWAP Matrix V1.2".
 * Defaults match the authoritative Pine Script v6 source verbatim.
 */
@Serializable
data class RavvSettings(
    val enabled: Boolean = true,
    val adxLen: Int = DEFAULT_ADX_LEN,
    val adxThreshold: Int = DEFAULT_ADX_THRESHOLD,
    val showLabels: Boolean = DEFAULT_SHOW_LABELS,
    val priceSource: RavvPriceSource = RavvPriceSource.HLC3,
    val mult1: Double = DEFAULT_MULT_1,
    val mult2: Double = DEFAULT_MULT_2,
    val mult3: Double = DEFAULT_MULT_3
) {
    fun validated(): RavvSettings = copy(
        adxLen = adxLen.coerceIn(MIN_ADX_LEN, MAX_ADX_LEN),
        adxThreshold = adxThreshold.coerceIn(MIN_ADX_THRESHOLD, MAX_ADX_THRESHOLD),
        mult1 = if (mult1.isFinite() && mult1 > 0.0) mult1.coerceAtMost(MAX_MULT) else DEFAULT_MULT_1,
        mult2 = if (mult2.isFinite() && mult2 > 0.0) mult2.coerceAtMost(MAX_MULT) else DEFAULT_MULT_2,
        mult3 = if (mult3.isFinite() && mult3 > 0.0) mult3.coerceAtMost(MAX_MULT) else DEFAULT_MULT_3
    )

    companion object {
        const val DEFAULT_ADX_LEN = 14
        const val DEFAULT_ADX_THRESHOLD = 25
        const val DEFAULT_SHOW_LABELS = true
        const val DEFAULT_MULT_1 = 1.0
        const val DEFAULT_MULT_2 = 1.618
        const val DEFAULT_MULT_3 = 2.618

        const val MIN_ADX_LEN = 1
        const val MAX_ADX_LEN = 100
        const val MIN_ADX_THRESHOLD = 1
        const val MAX_ADX_THRESHOLD = 99
        const val MAX_MULT = 20.0

        // Exact Pine Script v6 barcolor thresholds
        const val ADX_HIGH_COLOR_THRESHOLD = 40.0
        const val ADX_LOW_COLOR_THRESHOLD = 20.0

        fun validateInput(
            adxLenText: String,
            adxThresholdText: String,
            mult1Text: String,
            mult2Text: String,
            mult3Text: String,
            base: RavvSettings
        ): Result<RavvSettings> {
            val len = adxLenText.trim().toIntOrNull()
                ?: return Result.failure(IllegalArgumentException("ADX period must be an integer"))
            if (len !in MIN_ADX_LEN..MAX_ADX_LEN) {
                return Result.failure(IllegalArgumentException("ADX period must be $MIN_ADX_LEN–$MAX_ADX_LEN"))
            }
            val threshold = adxThresholdText.trim().toIntOrNull()
                ?: return Result.failure(IllegalArgumentException("ADX threshold must be an integer"))
            if (threshold !in MIN_ADX_THRESHOLD..MAX_ADX_THRESHOLD) {
                return Result.failure(IllegalArgumentException("ADX threshold must be $MIN_ADX_THRESHOLD–$MAX_ADX_THRESHOLD"))
            }
            val m1 = parsePositiveMult(mult1Text, "Inner multiplier")
                ?: return Result.failure(IllegalArgumentException("Inner multiplier must be > 0 and ≤ $MAX_MULT"))
            val m2 = parsePositiveMult(mult2Text, "Mid multiplier")
                ?: return Result.failure(IllegalArgumentException("Mid multiplier must be > 0 and ≤ $MAX_MULT"))
            val m3 = parsePositiveMult(mult3Text, "Extreme multiplier")
                ?: return Result.failure(IllegalArgumentException("Extreme multiplier must be > 0 and ≤ $MAX_MULT"))

            return Result.success(
                base.copy(
                    adxLen = len,
                    adxThreshold = threshold,
                    mult1 = m1,
                    mult2 = m2,
                    mult3 = m3
                )
            )
        }

        private fun parsePositiveMult(text: String, @Suppress("UNUSED_PARAMETER") name: String): Double? {
            val parsed = text.trim().toDoubleOrNull() ?: return null
            return if (parsed.isFinite() && parsed > 0.0 && parsed <= MAX_MULT) parsed else null
        }
    }
}
