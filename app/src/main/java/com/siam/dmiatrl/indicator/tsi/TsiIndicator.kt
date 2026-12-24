package com.siam.dmiatrl.indicator.tsi

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.OiAvailabilityStatus
import com.siam.dmiatrl.data.model.OiSample
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.indicator.IndicatorDescriptor
import com.siam.dmiatrl.indicator.IndicatorOutput
import com.siam.dmiatrl.indicator.IndicatorPlacement
import com.siam.dmiatrl.indicator.IndicatorPoint
import com.siam.dmiatrl.indicator.TradingIndicator
import com.siam.dmiatrl.indicator.ravv.WilderRmaState
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class TsiStatusTier(val label: String) {
    STRONG_EXPANSION("STRONG EXPANSION"),
    MODERATE("MODERATE"),
    NEUTRAL_CHURN("NEUTRAL / CHURN"),
    DEAD_EXHAUSTION("DEAD / EXHAUSTION"),
    UNAVAILABLE("UNAVAILABLE");

    companion object {
        fun fromValue(tsi: Double?): TsiStatusTier = when {
            tsi == null || !tsi.isFinite() -> UNAVAILABLE
            tsi >= 80.0 -> STRONG_EXPANSION
            tsi >= 60.0 -> MODERATE
            tsi >= 40.0 -> NEUTRAL_CHURN
            else -> DEAD_EXHAUSTION
        }
    }
}

data class TsiBarOutput(
    val openTimeMs: Long,
    val isClosed: Boolean,
    val rawMovePct: Double?,
    val rawIntensityYardstick: Double?,
    val volScaleFactor: Double?,
    val intensityScore: Double?,
    val adx: Double?,
    val atr14: Double?,
    val vwapBaseline: Double?,
    val vwapUpper: Double?,
    val vwapScore: Double?,
    val alignedOiContracts: Double?,
    val oiSourceTimestampMs: Long?,
    val oiDelta: Double?,
    val upperScore: Double?,
    val retentionScore: Double?,
    val tsiRaw: Double?,
    val tsi: Double?,
    val status: TsiStatusTier,
    val usedPriceFallback: Boolean = false,
    val hasGapBreakBefore: Boolean = false
)

data class TsiSeriesResult(
    val symbol: String,
    val timeframe: Timeframe,
    val settings: TsiSettings,
    val oiStatus: OiAvailabilityStatus,
    val oiCoverageBars: Int,
    val totalBars: Int,
    val bars: List<TsiBarOutput>,
    val finalizedState: TsiEngineState?,
    val oiStatusMessage: String? = null,
    val predates30dRetention: Boolean = false
) {
    val latestBar: TsiBarOutput?
        get() = bars.lastOrNull()
}

/**
 * Immutable rolling SMA window matching Pine Script `ta.sma(source, length)`.
 * Produces `NaN` until `length` consecutive finite inputs are seen; resets on `NaN`.
 */
data class RollingSmaState(
    val length: Int,
    val values: List<Double> = emptyList(),
    val sum: Double = 0.0
) {
    fun step(input: Double): Pair<RollingSmaState, Double> {
        if (!input.isFinite() || length <= 0) {
            return RollingSmaState(length) to Double.NaN
        }
        val nextValues = if (values.size >= length) {
            values.subList(1, values.size) + input
        } else {
            values + input
        }
        val nextSum = if (values.size >= length) {
            sum - values.first() + input
        } else {
            sum + input
        }
        val sma = if (nextValues.size == length) {
            // Re-sum only occasionally? Exact rolling sum stays crisp for length <= 200
            nextValues.sum() / length.toDouble()
        } else {
            Double.NaN
        }
        return RollingSmaState(length, nextValues, nextSum) to sma
    }
}

/**
 * Immutable state snapshot enabling O(1) provisional evaluation of the forming candle
 * without double-counting volume or mutating closed-bar state.
 */
data class TsiEngineState(
    val lastOpenTimeMs: Long = 0L,
    val prevHigh: Double = Double.NaN,
    val prevLow: Double = Double.NaN,
    val prevClose: Double = Double.NaN,
    val rawMoveSma: RollingSmaState,
    val dmiTrRma: WilderRmaState,
    val plusDmRma: WilderRmaState,
    val minusDmRma: WilderRmaState,
    val adxRma: WilderRmaState,
    val lastValidPlusDi: Double = Double.NaN,
    val lastValidMinusDi: Double = Double.NaN,
    val prevAdx: Double = Double.NaN,
    val atr14Rma: WilderRmaState,
    val vwapSumSrcVol: Double = 0.0,
    val vwapSumVol: Double = 0.0,
    val vwapInitialized: Boolean = false,
    val prevOiInput: Double = Double.NaN,
    val upperBarSma: RollingSmaState,
    val lowerBarSma: RollingSmaState
) {
    companion object {
        const val ATR_PERIOD = 14

        fun initial(settings: TsiSettings): TsiEngineState {
            val adxLen = settings.adxLen.coerceAtLeast(1)
            return TsiEngineState(
                rawMoveSma = RollingSmaState(settings.valtPeriod.coerceAtLeast(1)),
                dmiTrRma = WilderRmaState(adxLen),
                plusDmRma = WilderRmaState(adxLen),
                minusDmRma = WilderRmaState(adxLen),
                adxRma = WilderRmaState(adxLen),
                atr14Rma = WilderRmaState(ATR_PERIOD),
                upperBarSma = RollingSmaState(settings.oiLookback.coerceAtLeast(1)),
                lowerBarSma = RollingSmaState(settings.oiLookback.coerceAtLeast(1))
            )
        }
    }
}

/**
 * Authoritative deterministic Kotlin port of:
 * "TSI" (Pine Script v6, MPL 2.0 © c4ll_m3_s4m).
 *
 * Explicitly separates:
 * - [TsiCalculationMode.RESEARCH_SAFE] (default): never substitutes price or stale data for missing OI.
 * - [TsiCalculationMode.PINE_COMPAT]: reference-only path reproducing `ta.change(nz(currentOI, close))`.
 *
 * Note: TSI's `vwapBaseline + atr14 * zoneAtrMult` is completely distinct from RAVV's
 * standard-deviation bands. Both indicators coexist independently.
 */
class TsiIndicator(
    private val settings: TsiSettings = TsiSettings(),
    private val oiByOpenTimeMs: Map<Long, OiSample> = emptyMap(),
    private val liveOiSample: OiSample? = null,
    private val oiStatus: OiAvailabilityStatus = OiAvailabilityStatus.UNAVAILABLE,
    private val oiMessage: String? = null
) : TradingIndicator {

    override val descriptor: IndicatorDescriptor = INDICATOR_DESCRIPTOR

    override fun compute(
        symbol: String,
        timeframe: Timeframe,
        candles: List<Candle>
    ): IndicatorOutput {
        val result = computeSeries(
            symbol = symbol,
            timeframe = timeframe,
            candles = candles,
            rawSettings = settings,
            oiByOpenTimeMs = oiByOpenTimeMs,
            liveOiSample = liveOiSample,
            oiStatus = oiStatus,
            oiMessage = oiMessage
        )
        val series = linkedMapOf<String, List<IndicatorPoint>>(
            KEY_TSI to result.bars.map { IndicatorPoint(it.openTimeMs, it.tsi, KEY_TSI) },
            KEY_RAW_MOVE_PCT to result.bars.map { IndicatorPoint(it.openTimeMs, it.rawMovePct, KEY_RAW_MOVE_PCT) },
            KEY_RAW_YARDSTICK to result.bars.map { IndicatorPoint(it.openTimeMs, it.rawIntensityYardstick, KEY_RAW_YARDSTICK) }
        )
        return IndicatorOutput(
            indicatorId = INDICATOR_ID,
            placement = IndicatorPlacement.SEPARATE_PANEL,
            seriesPoints = series,
            isAvailable = result.bars.any { it.tsi != null }
        )
    }

    companion object {
        const val INDICATOR_ID = "tsi_v1"
        const val KEY_TSI = "tsi"
        const val KEY_RAW_MOVE_PCT = "rawMovePct"
        const val KEY_RAW_YARDSTICK = "rawIntensityYardstick"

        private const val GAP_TOLERANCE_MS = 1_000L

        val INDICATOR_DESCRIPTOR = IndicatorDescriptor(
            id = INDICATOR_ID,
            displayName = "TSI (Trend Strength Index)",
            shortName = "TSI",
            placement = IndicatorPlacement.SEPARATE_PANEL,
            defaultVisible = true,
            defaultCollapsed = false,
            description = "Volatility-gated Trend Strength Index combining ADX-anchored VWAP/ATR, OI expansion/retention, and candle intensity."
        )

        /**
         * Matches a real OI sample to a candle using documented exact bar-boundary semantics.
         * Never interpolates or carries forward stale OI values.
         */
        fun resolveAlignedOi(
            candle: Candle,
            oiByOpenTimeMs: Map<Long, OiSample>,
            liveOiSample: OiSample?,
            nowMs: Long = System.currentTimeMillis()
        ): OiSample? {
            if (!candle.isClosed && liveOiSample != null && liveOiSample.isValid()) {
                val age = abs(nowMs - liveOiSample.timestampMs)
                if (age <= OiSample.LIVE_FRESHNESS_MAX_AGE_MS) {
                    return liveOiSample
                }
            }
            oiByOpenTimeMs[candle.openTimeMs]?.takeIf { it.isValid() }?.let { return it }
            // Check tolerance strictly within +/- 2s of the candle open boundary
            val tol = OiSample.BOUNDARY_MATCH_TOLERANCE_MS
            for ((ts, sample) in oiByOpenTimeMs) {
                if (abs(ts - candle.openTimeMs) <= tol && sample.isValid()) {
                    return sample
                }
            }
            return null
        }

        fun computeSeries(
            symbol: String,
            timeframe: Timeframe,
            candles: List<Candle>,
            rawSettings: TsiSettings,
            oiByOpenTimeMs: Map<Long, OiSample>,
            liveOiSample: OiSample? = null,
            oiStatus: OiAvailabilityStatus = OiAvailabilityStatus.UNAVAILABLE,
            oiMessage: String? = null,
            nowMs: Long = System.currentTimeMillis()
        ): TsiSeriesResult {
            val s = rawSettings.validated()
            if (candles.isEmpty()) {
                return TsiSeriesResult(
                    symbol = symbol,
                    timeframe = timeframe,
                    settings = s,
                    oiStatus = oiStatus,
                    oiCoverageBars = 0,
                    totalBars = 0,
                    bars = emptyList(),
                    finalizedState = null,
                    oiStatusMessage = oiMessage
                )
            }

            // Fast lookup sorted boundary fallback map is handled via O(1) exact key first.
            var state = TsiEngineState.initial(s)
            val outputs = ArrayList<TsiBarOutput>(candles.size)
            var finalizedState: TsiEngineState? = null
            var oiCoverageBars = 0

            val cadenceMismatch = OiSample.supportedBinancePeriod(timeframe) == null &&
                s.mode == TsiCalculationMode.RESEARCH_SAFE
            val predatesRetention = s.mode == TsiCalculationMode.RESEARCH_SAFE &&
                !cadenceMismatch &&
                candles.first().openTimeMs < OiSample.retentionCutoffMs(nowMs)

            for (candle in candles) {
                val alignedOi = if (cadenceMismatch) {
                    null
                } else {
                    resolveAlignedOi(candle, oiByOpenTimeMs, liveOiSample, nowMs)
                }
                if (alignedOi != null) oiCoverageBars++

                val (nextState, barOut) = stepBar(
                    previous = state,
                    candle = candle,
                    timeframe = timeframe,
                    settings = s,
                    alignedOi = alignedOi
                )
                outputs.add(barOut)
                if (candle.isClosed) {
                    state = nextState
                    finalizedState = nextState
                } else {
                    state = nextState
                }
            }

            val derivedOiStatus = when {
                s.mode == TsiCalculationMode.PINE_COMPAT -> oiStatus
                cadenceMismatch -> OiAvailabilityStatus.CADENCE_MISMATCH
                oiCoverageBars == 0 -> if (oiStatus == OiAvailabilityStatus.LOADING || oiStatus == OiAvailabilityStatus.OFFLINE) {
                    oiStatus
                } else {
                    OiAvailabilityStatus.UNAVAILABLE
                }
                oiCoverageBars < candles.size -> OiAvailabilityStatus.PARTIAL
                else -> OiAvailabilityStatus.AVAILABLE
            }

            val derivedMessage = when {
                cadenceMismatch -> "${timeframe.label} unsupported by Binance openInterestHist (min 5m)"
                predatesRetention -> {
                    val base = oiMessage?.takeIf { it.isNotBlank() } ?: "Binance openInterestHist (~30d retention)"
                    if (base.contains("30d", ignoreCase = true) && base.contains("predates", ignoreCase = true)) {
                        base
                    } else {
                        "$base · predates 30d retention"
                    }
                }
                else -> oiMessage
            }

            return TsiSeriesResult(
                symbol = symbol,
                timeframe = timeframe,
                settings = s,
                oiStatus = derivedOiStatus,
                oiCoverageBars = oiCoverageBars,
                totalBars = candles.size,
                bars = outputs,
                finalizedState = finalizedState,
                oiStatusMessage = derivedMessage,
                predates30dRetention = predatesRetention
            )
        }

        /**
         * O(1) provisional evaluation for the active developing candle using the immutable
         * finalized state committed at the previous closed candle.
         */
        fun computeProvisionalFormingBar(
            finalizedState: TsiEngineState,
            formingCandle: Candle,
            timeframe: Timeframe,
            rawSettings: TsiSettings,
            alignedOi: OiSample?
        ): TsiBarOutput {
            val s = rawSettings.validated()
            val cadenceBlocked = OiSample.supportedBinancePeriod(timeframe) == null &&
                s.mode == TsiCalculationMode.RESEARCH_SAFE
            return stepBar(
                previous = finalizedState,
                candle = formingCandle,
                timeframe = timeframe,
                settings = s,
                alignedOi = if (cadenceBlocked) null else alignedOi
            ).second
        }

        fun stepBar(
            previous: TsiEngineState,
            candle: Candle,
            timeframe: Timeframe,
            settings: TsiSettings,
            alignedOi: OiSample?
        ): Pair<TsiEngineState, TsiBarOutput> {
            val hasGap = previous.lastOpenTimeMs > 0L &&
                (candle.openTimeMs - previous.lastOpenTimeMs) > (timeframe.durationMs + GAP_TOLERANCE_MS)
            val base = if (hasGap) TsiEngineState.initial(settings) else previous

            if (!candle.isValid()) {
                val invalidated = base.copy(lastOpenTimeMs = candle.openTimeMs)
                return invalidated to unavailableBar(candle, hasGap)
            }

            // --- 1. RAW INTENSITY & VALT ENGINE ---
            val rawMovePct = settings.volSource.rawMovePct(candle)
            val (nextRawMoveSma, rawIntensityYardstick) = base.rawMoveSma.step(rawMovePct)
            val volScaleFactor = if (rawIntensityYardstick.isFinite() && settings.targetVolPct > 0.0) {
                min(rawIntensityYardstick / settings.targetVolPct, 1.0)
            } else {
                Double.NaN
            }
            val intensityScore = if (rawIntensityYardstick.isFinite() && rawMovePct.isFinite()) {
                val ratio = if (rawIntensityYardstick > 0.0) rawMovePct / rawIntensityYardstick else 0.0
                min(ratio * 50.0, 100.0)
            } else {
                Double.NaN
            }

            // --- 2. ADX-ANCHORED VWAP BASELINE (30% Weight) ---
            val hasPrevBar = base.prevClose.isFinite() && base.prevHigh.isFinite() && base.prevLow.isFinite()
            val dmiTr: Double
            val atrTr: Double
            val plusDm: Double
            val minusDm: Double
            if (!hasPrevBar) {
                // Pine ta.dmi uses ta.tr(handle_na=false); ta.atr uses ta.tr(handle_na=true).
                dmiTr = Double.NaN
                atrTr = candle.high - candle.low
                plusDm = Double.NaN
                minusDm = Double.NaN
            } else {
                val hl = candle.high - candle.low
                val hc = abs(candle.high - base.prevClose)
                val lc = abs(candle.low - base.prevClose)
                val trVal = max(hl, max(hc, lc))
                dmiTr = trVal
                atrTr = trVal
                val up = candle.high - base.prevHigh
                val down = -(candle.low - base.prevLow)
                plusDm = if (up > down && up > 0.0) up else 0.0
                minusDm = if (down > up && down > 0.0) down else 0.0
            }

            val (nextDmiTrRma, trur) = base.dmiTrRma.step(dmiTr)
            val (nextPlusRma, rmaPlus) = base.plusDmRma.step(plusDm)
            val (nextMinusRma, rmaMinus) = base.minusDmRma.step(minusDm)

            val rawPlusDi = if (trur.isFinite() && trur > 0.0 && rmaPlus.isFinite()) 100.0 * rmaPlus / trur else Double.NaN
            val rawMinusDi = if (trur.isFinite() && trur > 0.0 && rmaMinus.isFinite()) 100.0 * rmaMinus / trur else Double.NaN
            val plusDi = if (rawPlusDi.isFinite()) rawPlusDi else base.lastValidPlusDi
            val minusDi = if (rawMinusDi.isFinite()) rawMinusDi else base.lastValidMinusDi

            val dxInput = if (plusDi.isFinite() && minusDi.isFinite()) {
                val sum = plusDi + minusDi
                abs(plusDi - minusDi) / (if (sum == 0.0) 1.0 else sum)
            } else {
                Double.NaN
            }
            val (nextAdxRma, adxRatioRma) = base.adxRma.step(dxInput)
            val adx = if (adxRatioRma.isFinite()) 100.0 * adxRatioRma else Double.NaN

            val adxAnchorTrigger = base.prevAdx.isFinite() && adx.isFinite() &&
                base.prevAdx <= settings.adxThreshold && adx > settings.adxThreshold

            val (nextAtrRma, atr14) = base.atr14Rma.step(atrTr)

            val hlc3 = (candle.high + candle.low + candle.close) / 3.0
            val nextVwapSumSrcVol: Double
            val nextVwapSumVol: Double
            val nextVwapInit: Boolean
            if (adxAnchorTrigger || !base.vwapInitialized) {
                nextVwapSumSrcVol = hlc3 * candle.volume
                nextVwapSumVol = candle.volume
                nextVwapInit = true
            } else {
                nextVwapSumSrcVol = base.vwapSumSrcVol + (hlc3 * candle.volume)
                nextVwapSumVol = base.vwapSumVol + candle.volume
                nextVwapInit = true
            }
            val vwapBaseline = if (nextVwapSumVol > 0.0 && nextVwapSumSrcVol.isFinite()) {
                nextVwapSumSrcVol / nextVwapSumVol
            } else {
                Double.NaN
            }
            val vwapUpper = if (vwapBaseline.isFinite() && atr14.isFinite()) {
                vwapBaseline + (atr14 * settings.zoneAtrMult)
            } else {
                Double.NaN
            }
            val vwapScore = if (vwapBaseline.isFinite() && vwapUpper.isFinite()) {
                when {
                    candle.close > vwapUpper -> 100.0
                    candle.close > vwapBaseline -> 75.0
                    else -> 0.0
                }
            } else {
                Double.NaN
            }

            // --- 3. OI DELTA METRICS (50% Combined Weight) ---
            val hasRealOi = alignedOi != null && alignedOi.isValid()
            val usedFallback: Boolean
            val currentOiInput: Double
            if (hasRealOi) {
                currentOiInput = alignedOi.openInterestContracts
                usedFallback = false
            } else if (settings.mode == TsiCalculationMode.PINE_COMPAT) {
                // Exact original Pine fallback: nz(currentOI, close)
                currentOiInput = candle.close
                usedFallback = true
            } else {
                // Research-safe path: NEVER substitute price, zero, or stale OI.
                currentOiInput = Double.NaN
                usedFallback = false
            }

            val oiDelta = if (currentOiInput.isFinite() && base.prevOiInput.isFinite()) {
                currentOiInput - base.prevOiInput
            } else {
                Double.NaN
            }

            val upperBar = if (oiDelta.isFinite()) {
                if (oiDelta > 0.0) oiDelta else 0.0
            } else {
                Double.NaN
            }
            val lowerBar = if (oiDelta.isFinite()) {
                if (oiDelta < 0.0) abs(oiDelta) else 0.0
            } else {
                Double.NaN
            }

            val (nextUpperSma, upperMa) = base.upperBarSma.step(upperBar)
            val (nextLowerSma, lowerMa) = base.lowerBarSma.step(lowerBar)

            val upperScore = if (upperMa.isFinite() && upperBar.isFinite()) {
                if (upperMa > 0.0) min((upperBar / upperMa) * 50.0, 100.0) else 0.0
            } else {
                Double.NaN
            }

            val retentionScore = if (upperMa.isFinite() && lowerMa.isFinite()) {
                val sumUpper = upperMa * settings.oiLookback
                val sumLower = lowerMa * settings.oiLookback
                val total = sumUpper + sumLower
                if (total > 0.0) {
                    100.0 - min((sumLower / total) * 100.0, 100.0)
                } else {
                    50.0
                }
            } else {
                Double.NaN
            }

            // --- 4. FINAL WEIGHTED & VOLATILITY-GATED TSI (%) ---
            val canComputeTsi = vwapScore.isFinite() &&
                upperScore.isFinite() &&
                retentionScore.isFinite() &&
                intensityScore.isFinite() &&
                volScaleFactor.isFinite()

            val tsiRaw = if (canComputeTsi) {
                (vwapScore * 0.30) + (upperScore * 0.30) + (retentionScore * 0.20) + (intensityScore * 0.20)
            } else {
                Double.NaN
            }
            val tsi = if (tsiRaw.isFinite() && volScaleFactor.isFinite()) {
                tsiRaw * volScaleFactor
            } else {
                Double.NaN
            }

            val nextState = TsiEngineState(
                lastOpenTimeMs = candle.openTimeMs,
                prevHigh = candle.high,
                prevLow = candle.low,
                prevClose = candle.close,
                rawMoveSma = nextRawMoveSma,
                dmiTrRma = nextDmiTrRma,
                plusDmRma = nextPlusRma,
                minusDmRma = nextMinusRma,
                adxRma = nextAdxRma,
                lastValidPlusDi = plusDi,
                lastValidMinusDi = minusDi,
                prevAdx = adx,
                atr14Rma = nextAtrRma,
                vwapSumSrcVol = nextVwapSumSrcVol,
                vwapSumVol = nextVwapSumVol,
                vwapInitialized = nextVwapInit,
                prevOiInput = currentOiInput,
                upperBarSma = nextUpperSma,
                lowerBarSma = nextLowerSma
            )

            val out = TsiBarOutput(
                openTimeMs = candle.openTimeMs,
                isClosed = candle.isClosed,
                rawMovePct = rawMovePct.takeIf { it.isFinite() },
                rawIntensityYardstick = rawIntensityYardstick.takeIf { it.isFinite() },
                volScaleFactor = volScaleFactor.takeIf { it.isFinite() },
                intensityScore = intensityScore.takeIf { it.isFinite() },
                adx = adx.takeIf { it.isFinite() },
                atr14 = atr14.takeIf { it.isFinite() },
                vwapBaseline = vwapBaseline.takeIf { it.isFinite() },
                vwapUpper = vwapUpper.takeIf { it.isFinite() },
                vwapScore = vwapScore.takeIf { it.isFinite() },
                alignedOiContracts = alignedOi?.openInterestContracts?.takeIf { hasRealOi },
                oiSourceTimestampMs = alignedOi?.timestampMs?.takeIf { hasRealOi },
                oiDelta = oiDelta.takeIf { it.isFinite() },
                upperScore = upperScore.takeIf { it.isFinite() },
                retentionScore = retentionScore.takeIf { it.isFinite() },
                tsiRaw = tsiRaw.takeIf { it.isFinite() },
                tsi = tsi.takeIf { it.isFinite() },
                status = TsiStatusTier.fromValue(tsi.takeIf { it.isFinite() }),
                usedPriceFallback = usedFallback,
                hasGapBreakBefore = hasGap
            )

            return nextState to out
        }

        private fun unavailableBar(candle: Candle, hasGap: Boolean) = TsiBarOutput(
            openTimeMs = candle.openTimeMs,
            isClosed = candle.isClosed,
            rawMovePct = null,
            rawIntensityYardstick = null,
            volScaleFactor = null,
            intensityScore = null,
            adx = null,
            atr14 = null,
            vwapBaseline = null,
            vwapUpper = null,
            vwapScore = null,
            alignedOiContracts = null,
            oiSourceTimestampMs = null,
            oiDelta = null,
            upperScore = null,
            retentionScore = null,
            tsiRaw = null,
            tsi = null,
            status = TsiStatusTier.UNAVAILABLE,
            hasGapBreakBefore = hasGap
        )
    }
}
