package com.siam.dmiatrl.indicator.rit

import com.siam.dmiatrl.data.model.Candle
import kotlinx.serialization.Serializable
import kotlin.math.abs

@Serializable
enum class RawIntensityVolSource(val label: String) {
    BODY_ONLY("Body Only"),
    FULL_CANDLE("Full Candle");

    fun rawMovePct(candle: Candle): Double {
        if (!candle.close.isFinite() || candle.close <= 0.0) return Double.NaN
        return when (this) {
            BODY_ONLY -> (abs(candle.close - candle.open) / candle.close) * 100.0
            FULL_CANDLE -> ((candle.high - candle.low) / candle.close) * 100.0
        }
    }
}

/**
 * Configurable parameters for "Raw Intensity Tracker (VALT Style)"
 * (Pine Script v6, MPL 2.0 © c4ll_m3_s4m).
 *
 * NOTE: Default `volSource` is [RawIntensityVolSource.FULL_CANDLE] per the authoritative
 * Pine source (distinct from TSI's "Body Only" default).
 */
@Serializable
data class RawIntensitySettings(
    val enabled: Boolean = true,
    val collapsed: Boolean = false,
    val volSource: RawIntensityVolSource = RawIntensityVolSource.FULL_CANDLE,
    val valtPeriod: Int = DEFAULT_VALT_PERIOD,
    val minIntensityFloor: Double = DEFAULT_MIN_INTENSITY_FLOOR,
    val highIntensityTarget: Double = DEFAULT_HIGH_INTENSITY_TARGET,
    val spikeMultiplier: Double = DEFAULT_SPIKE_MULTIPLIER,
    val dropMultiplier: Double = DEFAULT_DROP_MULTIPLIER
) {
    fun validated(): RawIntensitySettings = copy(
        valtPeriod = valtPeriod.coerceIn(MIN_PERIOD, MAX_PERIOD),
        minIntensityFloor = if (minIntensityFloor.isFinite()) {
            minIntensityFloor.coerceIn(0.0, MAX_PCT)
        } else {
            DEFAULT_MIN_INTENSITY_FLOOR
        },
        highIntensityTarget = if (highIntensityTarget.isFinite() && highIntensityTarget > 0.0) {
            highIntensityTarget.coerceIn(MIN_POSITIVE_PCT, MAX_PCT)
        } else {
            DEFAULT_HIGH_INTENSITY_TARGET
        },
        spikeMultiplier = if (spikeMultiplier.isFinite() && spikeMultiplier > 0.0) {
            spikeMultiplier.coerceIn(MIN_SPIKE_MULT, MAX_MULT)
        } else {
            DEFAULT_SPIKE_MULTIPLIER
        },
        dropMultiplier = if (dropMultiplier.isFinite()) {
            dropMultiplier.coerceIn(0.0, MAX_DROP_MULT)
        } else {
            DEFAULT_DROP_MULTIPLIER
        }
    )

    companion object {
        const val DEFAULT_VALT_PERIOD = 20
        const val DEFAULT_MIN_INTENSITY_FLOOR = 1.5
        const val DEFAULT_HIGH_INTENSITY_TARGET = 2.0
        const val DEFAULT_SPIKE_MULTIPLIER = 1.8
        const val DEFAULT_DROP_MULTIPLIER = 0.5

        const val MIN_PERIOD = 1
        const val MAX_PERIOD = 200
        const val MIN_POSITIVE_PCT = 0.05
        const val MAX_PCT = 100.0
        const val MIN_SPIKE_MULT = 0.1
        const val MAX_MULT = 20.0
        const val MAX_DROP_MULT = 10.0

        fun validateInput(
            valtPeriodText: String,
            minFloorText: String,
            highTargetText: String,
            spikeMultText: String,
            dropMultText: String,
            base: RawIntensitySettings
        ): Result<RawIntensitySettings> {
            val vp = valtPeriodText.trim().toIntOrNull()
                ?.takeIf { it in MIN_PERIOD..MAX_PERIOD }
                ?: return Result.failure(IllegalArgumentException("Yardstick lookback must be $MIN_PERIOD–$MAX_PERIOD"))
            val mf = minFloorText.trim().toDoubleOrNull()
                ?.takeIf { it.isFinite() && it in 0.0..MAX_PCT }
                ?: return Result.failure(IllegalArgumentException("Min execution floor must be 0–$MAX_PCT%"))
            val ht = highTargetText.trim().toDoubleOrNull()
                ?.takeIf { it.isFinite() && it in MIN_POSITIVE_PCT..MAX_PCT }
                ?: return Result.failure(IllegalArgumentException("High intensity target must be $MIN_POSITIVE_PCT–$MAX_PCT%"))
            val sm = spikeMultText.trim().toDoubleOrNull()
                ?.takeIf { it.isFinite() && it in MIN_SPIKE_MULT..MAX_MULT }
                ?: return Result.failure(IllegalArgumentException("Spike multiplier must be $MIN_SPIKE_MULT–$MAX_MULT"))
            val dm = dropMultText.trim().toDoubleOrNull()
                ?.takeIf { it.isFinite() && it in 0.0..MAX_DROP_MULT }
                ?: return Result.failure(IllegalArgumentException("Drop multiplier must be 0–$MAX_DROP_MULT"))

            return Result.success(
                base.copy(
                    valtPeriod = vp,
                    minIntensityFloor = mf,
                    highIntensityTarget = ht,
                    spikeMultiplier = sm,
                    dropMultiplier = dm
                )
            )
        }
    }
}
