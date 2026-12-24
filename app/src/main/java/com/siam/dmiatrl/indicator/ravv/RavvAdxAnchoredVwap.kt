package com.siam.dmiatrl.indicator.ravv

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.indicator.IndicatorDescriptor
import com.siam.dmiatrl.indicator.IndicatorOutput
import com.siam.dmiatrl.indicator.IndicatorPlacement
import com.siam.dmiatrl.indicator.IndicatorPoint
import com.siam.dmiatrl.indicator.TradingIndicator
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

enum class RavvLabelKind {
    TREND_START,
    TREND_END
}

enum class RavvCandleColor {
    HIGH_ADX_CYAN,
    LOW_ADX_GRAY
}

data class RavvBarOutput(
    val openTimeMs: Long,
    val high: Double,
    val isClosed: Boolean,
    val plusDi: Double?,
    val minusDi: Double?,
    val adx: Double?,
    val trendActive: Boolean,
    val newAnchor: Boolean,
    val label: RavvLabelKind?,
    val candleColor: RavvCandleColor?,
    val vwap: Double?,
    val deviation: Double?,
    val upper1: Double?,
    val upper2: Double?,
    val upper3: Double?,
    val lower1: Double?,
    val lower2: Double?,
    val lower3: Double?,
    val hasGapBreakBefore: Boolean = false
)

data class RavvSeriesResult(
    val symbol: String,
    val timeframe: Timeframe,
    val settings: RavvSettings,
    val bars: List<RavvBarOutput>,
    val finalizedCount: Int,
    val finalizedState: RavvEngineState?
) {
    val activeAnchorCount: Int
        get() = bars.count { it.newAnchor }
}

/**
 * Exact Pine Script v6 `ta.rma(source, length)` state machine.
 * Skips leading `NaN` values, seeds with the SMA of the first `length` valid values,
 * then applies Wilder smoothing: `rma = alpha * src + (1 - alpha) * prevRma`.
 */
data class WilderRmaState(
    val length: Int,
    val count: Int = 0,
    val seedSum: Double = 0.0,
    val value: Double = Double.NaN
) {
    fun step(input: Double): Pair<WilderRmaState, Double> {
        if (!input.isFinite()) {
            return this to Double.NaN
        }
        return if (count < length) {
            val nextCount = count + 1
            val nextSum = seedSum + input
            if (nextCount == length) {
                val seeded = nextSum / length.toDouble()
                WilderRmaState(length, nextCount, nextSum, seeded) to seeded
            } else {
                WilderRmaState(length, nextCount, nextSum, Double.NaN) to Double.NaN
            }
        } else {
            val alpha = 1.0 / length.toDouble()
            val next = alpha * input + (1.0 - alpha) * value
            WilderRmaState(length, count, seedSum, next) to next
        }
    }
}

/**
 * Immutable snapshot of the chronological RAVV V1.2 state machine after processing a bar.
 * Enables O(1) provisional evaluation of the forming candle without double-counting volume.
 */
data class RavvEngineState(
    val lastOpenTimeMs: Long = 0L,
    val prevHigh: Double = Double.NaN,
    val prevLow: Double = Double.NaN,
    val prevClose: Double = Double.NaN,
    val trRma: WilderRmaState,
    val plusDmRma: WilderRmaState,
    val minusDmRma: WilderRmaState,
    val adxRma: WilderRmaState,
    val lastValidPlusDi: Double = Double.NaN,
    val lastValidMinusDi: Double = Double.NaN,
    val prevAdx: Double = Double.NaN,
    val hasActiveAnchor: Boolean = false,
    val vwapSumSrc: Double = Double.NaN,
    val vwapSumVol: Double = Double.NaN,
    val vwapSumSrcSrc: Double = Double.NaN
) {
    companion object {
        fun initial(adxLen: Int): RavvEngineState {
            val safeLen = adxLen.coerceAtLeast(1)
            return RavvEngineState(
                trRma = WilderRmaState(safeLen),
                plusDmRma = WilderRmaState(safeLen),
                minusDmRma = WilderRmaState(safeLen),
                adxRma = WilderRmaState(safeLen)
            )
        }
    }
}

/**
 * Authoritative deterministic Kotlin port of:
 * "RAVV: ADX-Anchored VWAP Matrix V1.2" (Pine Script v6).
 *
 * Formulas reproduced verbatim:
 * - `[diplus, diminus, adxValue] = ta.dmi(adxLen, adxLen)`
 * - `trendActive = adxValue >= adxThreshold`
 * - `newAnchor = ta.crossover(adxValue, adxThreshold)`
 * - `adxVWAP = vwapSumVol > 0 ? vwapSumSrc / vwapSumVol : na`
 * - `variance = (vwapSumSrcSrc / vwapSumVol) - adxVWAP^2; dev = sqrt(max(0, variance))`
 * - Bands: `adxVWAP +/- dev * mult{1,2,3}`
 * - Candle coloring: `adx > 40` cyan, `adx < 20` gray (50% alpha), else default.
 * - Labels: `TREND START` on crossover, `TREND END` on crossunder.
 *
 * Explicit safety rules:
 * - Does NOT create an anchor simply because the first loaded bar with valid ADX is already
 *   above threshold (requires an actual upward crossover).
 * - Breaks accumulators and ADX continuity cleanly across missing candle intervals (gaps)
 *   so missing history is never silently bridged.
 */
class RavvAdxAnchoredVwap(
    private val settings: RavvSettings = RavvSettings()
) : TradingIndicator {

    override val descriptor: IndicatorDescriptor = INDICATOR_DESCRIPTOR

    override fun compute(
        symbol: String,
        timeframe: Timeframe,
        candles: List<Candle>
    ): IndicatorOutput {
        val result = computeSeries(symbol, timeframe, candles, settings)
        val series = linkedMapOf<String, List<IndicatorPoint>>(
            KEY_VWAP to result.bars.map { IndicatorPoint(it.openTimeMs, it.vwap, KEY_VWAP) },
            KEY_UPPER_1 to result.bars.map { IndicatorPoint(it.openTimeMs, it.upper1, KEY_UPPER_1) },
            KEY_UPPER_2 to result.bars.map { IndicatorPoint(it.openTimeMs, it.upper2, KEY_UPPER_2) },
            KEY_UPPER_3 to result.bars.map { IndicatorPoint(it.openTimeMs, it.upper3, KEY_UPPER_3) },
            KEY_LOWER_1 to result.bars.map { IndicatorPoint(it.openTimeMs, it.lower1, KEY_LOWER_1) },
            KEY_LOWER_2 to result.bars.map { IndicatorPoint(it.openTimeMs, it.lower2, KEY_LOWER_2) },
            KEY_LOWER_3 to result.bars.map { IndicatorPoint(it.openTimeMs, it.lower3, KEY_LOWER_3) },
            KEY_ADX to result.bars.map { IndicatorPoint(it.openTimeMs, it.adx, KEY_ADX) }
        )
        return IndicatorOutput(
            indicatorId = INDICATOR_ID,
            placement = IndicatorPlacement.PRICE_OVERLAY,
            seriesPoints = series,
            isAvailable = result.bars.any { it.adx != null }
        )
    }

    companion object {
        const val INDICATOR_ID = "ravv_adx_vwap_v1_2"
        const val KEY_VWAP = "vwap"
        const val KEY_UPPER_1 = "upper1"
        const val KEY_UPPER_2 = "upper2"
        const val KEY_UPPER_3 = "upper3"
        const val KEY_LOWER_1 = "lower1"
        const val KEY_LOWER_2 = "lower2"
        const val KEY_LOWER_3 = "lower3"
        const val KEY_ADX = "adx"

        private const val GAP_TOLERANCE_MS = 1_000L

        val INDICATOR_DESCRIPTOR = IndicatorDescriptor(
            id = INDICATOR_ID,
            displayName = "RAVV: ADX-Anchored VWAP Matrix V1.2",
            shortName = "RAVV V1.2",
            placement = IndicatorPlacement.PRICE_OVERLAY,
            defaultVisible = true,
            defaultCollapsed = false,
            description = "ADX-anchored VWAP with Fibonacci deviation bands, execution clouds, and ADX bar coloring."
        )

        /**
         * Processes a chronological list of candles (closed prefix + optional trailing forming candle).
         * Keeps finalized closed state separate so live forming-bar ticks can call [stepBar] in O(1).
         */
        fun computeSeries(
            symbol: String,
            timeframe: Timeframe,
            candles: List<Candle>,
            rawSettings: RavvSettings
        ): RavvSeriesResult {
            val s = rawSettings.validated()
            if (candles.isEmpty()) {
                return RavvSeriesResult(
                    symbol = symbol,
                    timeframe = timeframe,
                    settings = s,
                    bars = emptyList(),
                    finalizedCount = 0,
                    finalizedState = null
                )
            }

            var state = RavvEngineState.initial(s.adxLen)
            val outputs = ArrayList<RavvBarOutput>(candles.size)
            var finalizedState: RavvEngineState? = null
            var finalizedCount = 0

            for (candle in candles) {
                val (nextState, barOut) = stepBar(state, candle, timeframe, s)
                outputs.add(barOut)
                if (candle.isClosed) {
                    state = nextState
                    finalizedState = nextState
                    finalizedCount++
                } else {
                    // Provisional forming candle must never mutate finalized state.
                    state = nextState
                }
            }

            return RavvSeriesResult(
                symbol = symbol,
                timeframe = timeframe,
                settings = s,
                bars = outputs,
                finalizedCount = finalizedCount,
                finalizedState = finalizedState
            )
        }

        /**
         * Replaces strictly the trailing provisional forming bar using the saved [finalizedState].
         * Guarantees O(1) cost per live WebSocket tick and zero double-counting of volume.
         */
        fun computeProvisionalFormingBar(
            finalizedState: RavvEngineState,
            formingCandle: Candle,
            timeframe: Timeframe,
            rawSettings: RavvSettings
        ): RavvBarOutput {
            val s = rawSettings.validated()
            return stepBar(finalizedState, formingCandle, timeframe, s).second
        }

        /**
         * Advances the deterministic RAVV state machine by exactly one chronological candle.
         */
        fun stepBar(
            previous: RavvEngineState,
            candle: Candle,
            timeframe: Timeframe,
            settings: RavvSettings
        ): Pair<RavvEngineState, RavvBarOutput> {
            val hasGap = previous.lastOpenTimeMs > 0L &&
                (candle.openTimeMs - previous.lastOpenTimeMs) > (timeframe.durationMs + GAP_TOLERANCE_MS)

            // Never silently bridge missing candle history: reset DMI & anchor accumulators cleanly.
            val base = if (hasGap) RavvEngineState.initial(settings.adxLen) else previous

            if (!candle.isValid()) {
                val invalidated = base.copy(
                    lastOpenTimeMs = candle.openTimeMs,
                    hasActiveAnchor = false,
                    vwapSumSrc = Double.NaN,
                    vwapSumVol = Double.NaN,
                    vwapSumSrcSrc = Double.NaN
                )
                return invalidated to emptyBarOutput(candle, hasGap)
            }

            val hasPrevBar = base.prevClose.isFinite() && base.prevHigh.isFinite() && base.prevLow.isFinite()
            val tr: Double
            val plusDm: Double
            val minusDm: Double
            if (!hasPrevBar) {
                // Pine ta.dmi uses ta.tr (handle_na = false) and ta.change(), so bar 0 is na.
                tr = Double.NaN
                plusDm = Double.NaN
                minusDm = Double.NaN
            } else {
                val hl = candle.high - candle.low
                val hc = abs(candle.high - base.prevClose)
                val lc = abs(candle.low - base.prevClose)
                tr = max(hl, max(hc, lc))

                val up = candle.high - base.prevHigh
                val down = -(candle.low - base.prevLow) // equivalent to prevLow - candle.low
                plusDm = if (up > down && up > 0.0) up else 0.0
                minusDm = if (down > up && down > 0.0) down else 0.0
            }

            val (nextTrRma, trur) = base.trRma.step(tr)
            val (nextPlusDmRma, rmaPlus) = base.plusDmRma.step(plusDm)
            val (nextMinusDmRma, rmaMinus) = base.minusDmRma.step(minusDm)

            val rawPlusDi = if (trur.isFinite() && trur > 0.0 && rmaPlus.isFinite()) {
                100.0 * rmaPlus / trur
            } else {
                Double.NaN
            }
            val rawMinusDi = if (trur.isFinite() && trur > 0.0 && rmaMinus.isFinite()) {
                100.0 * rmaMinus / trur
            } else {
                Double.NaN
            }

            // Pine fixnan(...) carries forward last finite value
            val plusDi = if (rawPlusDi.isFinite()) rawPlusDi else base.lastValidPlusDi
            val minusDi = if (rawMinusDi.isFinite()) rawMinusDi else base.lastValidMinusDi

            val dxInput = if (plusDi.isFinite() && minusDi.isFinite()) {
                val sum = plusDi + minusDi
                abs(plusDi - minusDi) / (if (sum == 0.0) 1.0 else sum)
            } else {
                Double.NaN
            }

            val (nextAdxRma, adxRatioRma) = base.adxRma.step(dxInput)
            val adxValue = if (adxRatioRma.isFinite()) 100.0 * adxRatioRma else Double.NaN

            val hasAdx = adxValue.isFinite()
            val hasPrevAdx = base.prevAdx.isFinite()
            val threshold = settings.adxThreshold.toDouble()

            val trendActive = hasAdx && adxValue >= threshold
            // ta.crossover / ta.crossunder strictly require a valid prior ADX bar.
            val newAnchor = hasPrevAdx && hasAdx && base.prevAdx <= threshold && adxValue > threshold
            val trendEnd = hasPrevAdx && hasAdx && base.prevAdx >= threshold && adxValue < threshold

            val src = settings.priceSource.extract(candle)
            val vol = candle.volume
            val srcValid = src.isFinite() && vol.isFinite() && vol >= 0.0

            val nextHasAnchor: Boolean
            val nextSumSrc: Double
            val nextSumVol: Double
            val nextSumSrcSrc: Double

            when {
                newAnchor -> {
                    nextHasAnchor = true
                    if (srcValid) {
                        nextSumSrc = src * vol
                        nextSumVol = vol
                        nextSumSrcSrc = vol * src * src
                    } else {
                        nextSumSrc = Double.NaN
                        nextSumVol = Double.NaN
                        nextSumSrcSrc = Double.NaN
                    }
                }
                trendActive && base.hasActiveAnchor -> {
                    nextHasAnchor = true
                    if (srcValid && base.vwapSumVol.isFinite() && base.vwapSumSrc.isFinite() && base.vwapSumSrcSrc.isFinite()) {
                        nextSumSrc = base.vwapSumSrc + (src * vol)
                        nextSumVol = base.vwapSumVol + vol
                        nextSumSrcSrc = base.vwapSumSrcSrc + (vol * src * src)
                    } else {
                        nextSumSrc = base.vwapSumSrc
                        nextSumVol = base.vwapSumVol
                        nextSumSrcSrc = base.vwapSumSrcSrc
                    }
                }
                else -> {
                    // Inactive OR first valid ADX already >= threshold without a real upward crossover.
                    nextHasAnchor = false
                    nextSumSrc = Double.NaN
                    nextSumVol = Double.NaN
                    nextSumSrcSrc = Double.NaN
                }
            }

            val vwap = if (trendActive && nextHasAnchor && nextSumVol.isFinite() && nextSumVol > 0.0 && nextSumSrc.isFinite()) {
                nextSumSrc / nextSumVol
            } else {
                Double.NaN
            }

            val dev = if (vwap.isFinite() && nextSumSrcSrc.isFinite()) {
                val variance = (nextSumSrcSrc / nextSumVol) - (vwap * vwap)
                sqrt(max(0.0, variance))
            } else {
                Double.NaN
            }

            val candleColor = when {
                !hasAdx -> null
                adxValue > RavvSettings.ADX_HIGH_COLOR_THRESHOLD -> RavvCandleColor.HIGH_ADX_CYAN
                adxValue < RavvSettings.ADX_LOW_COLOR_THRESHOLD -> RavvCandleColor.LOW_ADX_GRAY
                else -> null
            }

            val label = when {
                !settings.showLabels -> null
                newAnchor -> RavvLabelKind.TREND_START
                trendEnd -> RavvLabelKind.TREND_END
                else -> null
            }

            val nextState = RavvEngineState(
                lastOpenTimeMs = candle.openTimeMs,
                prevHigh = candle.high,
                prevLow = candle.low,
                prevClose = candle.close,
                trRma = nextTrRma,
                plusDmRma = nextPlusDmRma,
                minusDmRma = nextMinusDmRma,
                adxRma = nextAdxRma,
                lastValidPlusDi = plusDi,
                lastValidMinusDi = minusDi,
                prevAdx = adxValue,
                hasActiveAnchor = nextHasAnchor,
                vwapSumSrc = nextSumSrc,
                vwapSumVol = nextSumVol,
                vwapSumSrcSrc = nextSumSrcSrc
            )

            val barOut = RavvBarOutput(
                openTimeMs = candle.openTimeMs,
                high = candle.high,
                isClosed = candle.isClosed,
                plusDi = plusDi.takeIf { it.isFinite() },
                minusDi = minusDi.takeIf { it.isFinite() },
                adx = adxValue.takeIf { it.isFinite() },
                trendActive = trendActive && nextHasAnchor,
                newAnchor = newAnchor,
                label = label,
                candleColor = candleColor,
                vwap = vwap.takeIf { it.isFinite() },
                deviation = dev.takeIf { it.isFinite() },
                upper1 = finiteOrNull(vwap, dev, settings.mult1, +1.0),
                upper2 = finiteOrNull(vwap, dev, settings.mult2, +1.0),
                upper3 = finiteOrNull(vwap, dev, settings.mult3, +1.0),
                lower1 = finiteOrNull(vwap, dev, settings.mult1, -1.0),
                lower2 = finiteOrNull(vwap, dev, settings.mult2, -1.0),
                lower3 = finiteOrNull(vwap, dev, settings.mult3, -1.0),
                hasGapBreakBefore = hasGap
            )

            return nextState to barOut
        }

        private fun finiteOrNull(vwap: Double, dev: Double, mult: Double, sign: Double): Double? {
            if (!vwap.isFinite() || !dev.isFinite()) return null
            val v = vwap + (sign * dev * mult)
            return if (v.isFinite()) v else null
        }

        private fun emptyBarOutput(candle: Candle, hasGap: Boolean) = RavvBarOutput(
            openTimeMs = candle.openTimeMs,
            high = candle.high,
            isClosed = candle.isClosed,
            plusDi = null,
            minusDi = null,
            adx = null,
            trendActive = false,
            newAnchor = false,
            label = null,
            candleColor = null,
            vwap = null,
            deviation = null,
            upper1 = null,
            upper2 = null,
            upper3 = null,
            lower1 = null,
            lower2 = null,
            lower3 = null,
            hasGapBreakBefore = hasGap
        )
    }
}
