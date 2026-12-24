package com.siam.dmiatrl.indicator.tsi

import com.siam.dmiatrl.data.model.Candle
import kotlinx.serialization.Serializable
import kotlin.math.abs

@Serializable
enum class TsiVolSource(val label: String) {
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
 * Explicit separation between trustworthy research behavior and Pine reference parity.
 *
 * - [RESEARCH_SAFE]: Requires real aligned OI for current & prior bars. Marks OI-dependent
 *   TSI unavailable when OI is missing, stale, or misaligned (never falls back to price).
 * - [PINE_COMPAT]: Reference parity path reproducing `ta.change(nz(currentOI, close))`.
 */
@Serializable
enum class TsiCalculationMode(val label: String) {
    RESEARCH_SAFE("Research-Safe (Real OI)"),
    PINE_COMPAT("Pine Compat (Price Fallback)")
}

/**
 * Configurable parameters for "TSI" (Pine Script v6, MPL 2.0 © c4ll_m3_s4m).
 */
@Serializable
data class TsiSettings(
    val enabled: Boolean = true,
    val collapsed: Boolean = false,
    val targetVolPct: Double = DEFAULT_TARGET_VOL_PCT,
    val volSource: TsiVolSource = TsiVolSource.BODY_ONLY,
    val valtPeriod: Int = DEFAULT_VALT_PERIOD,
    val adxLen: Int = DEFAULT_ADX_LEN,
    val adxThreshold: Double = DEFAULT_ADX_THRESHOLD,
    val zoneAtrMult: Double = DEFAULT_ZONE_ATR_MULT,
    val oiLookback: Int = DEFAULT_OI_LOOKBACK,
    val mode: TsiCalculationMode = TsiCalculationMode.RESEARCH_SAFE
) {
    fun validated(): TsiSettings = copy(
        targetVolPct = if (targetVolPct.isFinite() && targetVolPct > 0.0) {
            targetVolPct.coerceIn(MIN_TARGET_VOL_PCT, MAX_TARGET_VOL_PCT)
        } else {
            DEFAULT_TARGET_VOL_PCT
        },
        valtPeriod = valtPeriod.coerceIn(MIN_PERIOD, MAX_PERIOD),
        adxLen = adxLen.coerceIn(MIN_PERIOD, MAX_ADX_LEN),
        adxThreshold = if (adxThreshold.isFinite()) {
            adxThreshold.coerceIn(1.0, 99.0)
        } else {
            DEFAULT_ADX_THRESHOLD
        },
        zoneAtrMult = if (zoneAtrMult.isFinite() && zoneAtrMult > 0.0) {
            zoneAtrMult.coerceIn(0.05, 20.0)
        } else {
            DEFAULT_ZONE_ATR_MULT
        },
        oiLookback = oiLookback.coerceIn(MIN_PERIOD, MAX_PERIOD)
    )

    companion object {
        const val DEFAULT_TARGET_VOL_PCT = 1.4
        const val DEFAULT_VALT_PERIOD = 20
        const val DEFAULT_ADX_LEN = 14
        const val DEFAULT_ADX_THRESHOLD = 20.0
        const val DEFAULT_ZONE_ATR_MULT = 1.5
        const val DEFAULT_OI_LOOKBACK = 20

        const val MIN_TARGET_VOL_PCT = 0.05
        const val MAX_TARGET_VOL_PCT = 100.0
        const val MIN_PERIOD = 1
        const val MAX_PERIOD = 200
        const val MAX_ADX_LEN = 100

        fun validateInput(
            targetVolText: String,
            valtPeriodText: String,
            adxLenText: String,
            adxThresholdText: String,
            zoneAtrMultText: String,
            oiLookbackText: String,
            base: TsiSettings
        ): Result<TsiSettings> {
            val tv = targetVolText.trim().toDoubleOrNull()
                ?.takeIf { it.isFinite() && it in MIN_TARGET_VOL_PCT..MAX_TARGET_VOL_PCT }
                ?: return Result.failure(IllegalArgumentException("Target volatility must be $MIN_TARGET_VOL_PCT–$MAX_TARGET_VOL_PCT%"))
            val vp = valtPeriodText.trim().toIntOrNull()
                ?.takeIf { it in MIN_PERIOD..MAX_PERIOD }
                ?: return Result.failure(IllegalArgumentException("VALT lookback must be $MIN_PERIOD–$MAX_PERIOD"))
            val al = adxLenText.trim().toIntOrNull()
                ?.takeIf { it in MIN_PERIOD..MAX_ADX_LEN }
                ?: return Result.failure(IllegalArgumentException("ADX length must be $MIN_PERIOD–$MAX_ADX_LEN"))
            val at = adxThresholdText.trim().toDoubleOrNull()
                ?.takeIf { it.isFinite() && it in 1.0..99.0 }
                ?: return Result.failure(IllegalArgumentException("ADX threshold must be 1–99"))
            val am = zoneAtrMultText.trim().toDoubleOrNull()
                ?.takeIf { it.isFinite() && it in 0.05..20.0 }
                ?: return Result.failure(IllegalArgumentException("ATR multiplier must be 0.05–20"))
            val ol = oiLookbackText.trim().toIntOrNull()
                ?.takeIf { it in MIN_PERIOD..MAX_PERIOD }
                ?: return Result.failure(IllegalArgumentException("OI delta lookback must be $MIN_PERIOD–$MAX_PERIOD"))

            return Result.success(
                base.copy(
                    targetVolPct = tv,
                    valtPeriod = vp,
                    adxLen = al,
                    adxThreshold = at,
                    zoneAtrMult = am,
                    oiLookback = ol
                )
            )
        }
    }
}
