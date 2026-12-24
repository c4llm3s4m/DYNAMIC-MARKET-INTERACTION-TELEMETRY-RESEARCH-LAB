package com.siam.dmiatrl.indicator.rit

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.indicator.IndicatorDescriptor
import com.siam.dmiatrl.indicator.IndicatorOutput
import com.siam.dmiatrl.indicator.IndicatorPlacement
import com.siam.dmiatrl.indicator.IndicatorPoint
import com.siam.dmiatrl.indicator.TradingIndicator
import com.siam.dmiatrl.indicator.tsi.RollingSmaState

enum class RawIntensitySignal(val label: String) {
    SPIKE("SPIKE"),
    DROP("DROP"),
    BOTH("SPIKE / DROP"),
    NORMAL("NORMAL"),
    UNAVAILABLE("N/A")
}

data class RawIntensityBarOutput(
    val openTimeMs: Long,
    val isClosed: Boolean,
    val rawMovePct: Double?,
    val yardstickSma: Double?,
    val isRising: Boolean,
    val isSpike: Boolean,
    val isDrop: Boolean,
    val hasGapBreakBefore: Boolean = false
) {
    val signal: RawIntensitySignal
        get() = when {
            rawMovePct == null -> RawIntensitySignal.UNAVAILABLE
            isSpike && isDrop -> RawIntensitySignal.BOTH
            isSpike -> RawIntensitySignal.SPIKE
            isDrop -> RawIntensitySignal.DROP
            else -> RawIntensitySignal.NORMAL
        }
}

data class RawIntensitySeriesResult(
    val symbol: String,
    val timeframe: Timeframe,
    val settings: RawIntensitySettings,
    val bars: List<RawIntensityBarOutput>,
    val finalizedState: RawIntensityEngineState?
) {
    val latestBar: RawIntensityBarOutput?
        get() = bars.lastOrNull()
}

data class RawIntensityEngineState(
    val lastOpenTimeMs: Long = 0L,
    val prevRawMovePct: Double = Double.NaN,
    val yardstickSma: RollingSmaState
) {
    companion object {
        fun initial(valtPeriod: Int): RawIntensityEngineState = RawIntensityEngineState(
            yardstickSma = RollingSmaState(valtPeriod.coerceAtLeast(1))
        )
    }
}

/**
 * Authoritative deterministic Kotlin port of:
 * "Raw Intensity Tracker (VALT Style)" (Pine Script v6, MPL 2.0 © c4ll_m3_s4m).
 *
 * Formulas reproduced verbatim:
 * - `rawMovePct`: Body Only `|close - open| / close * 100`, Full Candle `(high - low) / close * 100`
 * - `rawIntensityYardstick = ta.sma(rawMovePct, valtPeriod)` (reusing [RollingSmaState])
 * - `isIntensityRising = rawMovePct > rawMovePct[1]`
 * - `isSpike = (rawMovePct >= highIntensityTarget) || (yardstick > 0 && rawMovePct >= yardstick * spikeMultiplier)`
 * - `isDrop  = (rawMovePct < minIntensityFloor) || (yardstick > 0 && rawMovePct <= yardstick * dropMultiplier)`
 *
 * Resets SMA and trajectory comparison cleanly across missing candle intervals (gaps)
 * so missing history is never silently bridged.
 */
class RawIntensityIndicator(
    private val settings: RawIntensitySettings = RawIntensitySettings()
) : TradingIndicator {

    override val descriptor: IndicatorDescriptor = INDICATOR_DESCRIPTOR

    override fun compute(
        symbol: String,
        timeframe: Timeframe,
        candles: List<Candle>
    ): IndicatorOutput {
        val result = computeSeries(symbol, timeframe, candles, settings)
        val series = linkedMapOf<String, List<IndicatorPoint>>(
            KEY_RAW_MOVE_PCT to result.bars.map { IndicatorPoint(it.openTimeMs, it.rawMovePct, KEY_RAW_MOVE_PCT) },
            KEY_YARDSTICK_SMA to result.bars.map { IndicatorPoint(it.openTimeMs, it.yardstickSma, KEY_YARDSTICK_SMA) }
        )
        return IndicatorOutput(
            indicatorId = INDICATOR_ID,
            placement = IndicatorPlacement.SEPARATE_PANEL,
            seriesPoints = series,
            isAvailable = result.bars.any { it.rawMovePct != null }
        )
    }

    companion object {
        const val INDICATOR_ID = "raw_intensity_valt_v1"
        const val KEY_RAW_MOVE_PCT = "rawMovePct"
        const val KEY_YARDSTICK_SMA = "yardstickSma"

        private const val GAP_TOLERANCE_MS = 1_000L

        val INDICATOR_DESCRIPTOR = IndicatorDescriptor(
            id = INDICATOR_ID,
            displayName = "Raw Intensity Tracker (VALT Style)",
            shortName = "RIT (VALT)",
            placement = IndicatorPlacement.SEPARATE_PANEL,
            defaultVisible = true,
            defaultCollapsed = false,
            description = "Candle-by-candle raw move intensity (%) with 20-SMA yardstick and spike/drop warning signals."
        )

        fun computeSeries(
            symbol: String,
            timeframe: Timeframe,
            candles: List<Candle>,
            rawSettings: RawIntensitySettings
        ): RawIntensitySeriesResult {
            val s = rawSettings.validated()
            if (candles.isEmpty()) {
                return RawIntensitySeriesResult(
                    symbol = symbol,
                    timeframe = timeframe,
                    settings = s,
                    bars = emptyList(),
                    finalizedState = null
                )
            }

            var state = RawIntensityEngineState.initial(s.valtPeriod)
            val outputs = ArrayList<RawIntensityBarOutput>(candles.size)
            var finalizedState: RawIntensityEngineState? = null

            for (candle in candles) {
                val (nextState, barOut) = stepBar(state, candle, timeframe, s)
                outputs.add(barOut)
                if (candle.isClosed) {
                    state = nextState
                    finalizedState = nextState
                } else {
                    state = nextState
                }
            }

            return RawIntensitySeriesResult(
                symbol = symbol,
                timeframe = timeframe,
                settings = s,
                bars = outputs,
                finalizedState = finalizedState
            )
        }

        /**
         * O(1) provisional evaluation of the active developing candle using the immutable
         * finalized state from the previous closed candle.
         */
        fun computeProvisionalFormingBar(
            finalizedState: RawIntensityEngineState,
            formingCandle: Candle,
            timeframe: Timeframe,
            rawSettings: RawIntensitySettings
        ): RawIntensityBarOutput =
            stepBar(finalizedState, formingCandle, timeframe, rawSettings.validated()).second

        fun stepBar(
            previous: RawIntensityEngineState,
            candle: Candle,
            timeframe: Timeframe,
            settings: RawIntensitySettings
        ): Pair<RawIntensityEngineState, RawIntensityBarOutput> {
            val hasGap = previous.lastOpenTimeMs > 0L &&
                (candle.openTimeMs - previous.lastOpenTimeMs) > (timeframe.durationMs + GAP_TOLERANCE_MS)
            val base = if (hasGap) RawIntensityEngineState.initial(settings.valtPeriod) else previous

            if (!candle.isValid()) {
                val invalidated = base.copy(
                    lastOpenTimeMs = candle.openTimeMs,
                    prevRawMovePct = Double.NaN,
                    yardstickSma = RollingSmaState(settings.valtPeriod.coerceAtLeast(1))
                )
                return invalidated to RawIntensityBarOutput(
                    openTimeMs = candle.openTimeMs,
                    isClosed = candle.isClosed,
                    rawMovePct = null,
                    yardstickSma = null,
                    isRising = false,
                    isSpike = false,
                    isDrop = false,
                    hasGapBreakBefore = hasGap
                )
            }

            val rawMovePct = settings.volSource.rawMovePct(candle)
            val (nextSma, yardstick) = base.yardstickSma.step(rawMovePct)

            val isRising = base.prevRawMovePct.isFinite() &&
                rawMovePct.isFinite() &&
                rawMovePct > base.prevRawMovePct

            val hasYardstick = yardstick.isFinite() && yardstick > 0.0
            val isSpike = rawMovePct.isFinite() && (
                rawMovePct >= settings.highIntensityTarget ||
                    (hasYardstick && rawMovePct >= yardstick * settings.spikeMultiplier)
                )
            val isDrop = rawMovePct.isFinite() && (
                rawMovePct < settings.minIntensityFloor ||
                    (hasYardstick && rawMovePct <= yardstick * settings.dropMultiplier)
                )

            val nextState = RawIntensityEngineState(
                lastOpenTimeMs = candle.openTimeMs,
                prevRawMovePct = rawMovePct,
                yardstickSma = nextSma
            )

            val out = RawIntensityBarOutput(
                openTimeMs = candle.openTimeMs,
                isClosed = candle.isClosed,
                rawMovePct = rawMovePct.takeIf { it.isFinite() },
                yardstickSma = yardstick.takeIf { it.isFinite() },
                isRising = isRising,
                isSpike = isSpike,
                isDrop = isDrop,
                hasGapBreakBefore = hasGap
            )

            return nextState to out
        }
    }
}
