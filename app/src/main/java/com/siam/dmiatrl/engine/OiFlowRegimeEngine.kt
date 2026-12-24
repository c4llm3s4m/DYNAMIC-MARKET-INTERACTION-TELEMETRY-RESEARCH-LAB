package com.siam.dmiatrl.engine

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.OiSample
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.PremiumIndexSample
import kotlin.math.abs
import kotlin.math.max

/**
 * Card 4–5 (Funding/Basis/Carry) & Card 6 (OI Flow Regime + Layer-2 Exit Classification).
 * Pure, deterministic, fully driven by [OiFlowConfig] & [WyckoffConfig].
 */
object OiFlowRegimeEngine {

    fun evaluate(
        candles: List<Candle>,
        oiHist: List<OiSample>,
        premiumIndex: PremiumIndexSample?,
        timeframe: Timeframe,
        smpeState: Card3SmpeState,
        ofState: Card7OrderFlowRegimeState,
        cvdDelta: Double,
        config: OiFlowConfig = OiFlowConfig(),
        wyckoffConfig: WyckoffConfig = WyckoffConfig()
    ): Pair<Card45CarryState, Card6OiFlowRegimeState> {
        val fundingRatePct = (premiumIndex?.lastFundingRate ?: 0.0) * 100.0
        val basisPct = if (premiumIndex != null && premiumIndex.indexPrice > 0.0) {
            ((premiumIndex.markPrice - premiumIndex.indexPrice) / premiumIndex.indexPrice) * 100.0
        } else 0.0

        val oi50 = oiHist.takeLast(50).map { it.openInterestContracts }
        val oiPct50 = if (oi50.size >= 2) {
            val minOi = oi50.minOrNull() ?: 0.0
            val maxOi = oi50.maxOrNull() ?: 0.0
            val cur = oi50.last()
            if (maxOi > minOi) (((cur - minOi) / (maxOi - minOi)) * 100.0).coerceIn(0.0, 100.0) else 50.0
        } else 50.0

        val absFund = abs(fundingRatePct)
        val fundPts = when {
            absFund >= config.fundTier4Pct -> 45
            absFund >= config.fundTier3Pct -> 35
            absFund >= config.fundTier2Pct -> 25
            absFund > config.fundTier1Pct -> 12
            else -> 0
        }
        val oiPts = when {
            oiPct50 >= 90.0 -> 35
            oiPct50 >= 75.0 -> 25
            oiPct50 >= 50.0 -> 15
            else -> 5
        }
        val absBasis = abs(basisPct)
        val basisPts = when {
            absBasis >= config.basisTier3Pct -> 20
            absBasis >= config.basisTier2Pct -> 12
            absBasis >= config.basisTier1Pct -> 6
            else -> 0
        }
        val levScore = (fundPts + oiPts + basisPts).coerceIn(0, 100)
        val levEnv = when {
            levScore < 20 -> "LOW"
            levScore < 40 -> "NORMAL"
            levScore < 60 -> "ELEVATED"
            levScore < 80 -> "CROWDED"
            else -> "MANIA"
        }

        val card45 = Card45CarryState(
            markPrice = premiumIndex?.markPrice,
            indexPrice = premiumIndex?.indexPrice,
            lastFundingRateRatio = premiumIndex?.lastFundingRate,
            fundingRatePct = if (premiumIndex != null) fundingRatePct else null,
            markIndexBasisPct = if (premiumIndex != null) basisPct else null,
            nextFundingTimeMs = premiumIndex?.nextFundingTimeMs?.takeIf { it > 0L },
            oiPercentile50 = oiPct50,
            leverageScore = levScore,
            leverageEnvironment = levEnv
        )

        val validOi = oiHist.filter { it.isValid() }.sortedBy { it.timestampMs }
        if (validOi.size < 2 || candles.isEmpty()) {
            return card45 to Card6OiFlowRegimeState(
                available = false,
                oiPercentile50 = oiPct50,
                fundingRatePct = fundingRatePct,
                markIndexBasisPct = basisPct,
                leverageScore = levScore,
                leverageEnvironment = levEnv
            )
        }

        val latestOi = validOi.last()
        val windowMs = timeframe.durationMs
        val anchorOi = validOi.lastOrNull { it.timestampMs <= latestOi.timestampMs - windowMs } ?: validOi.first()
        val anchorAgeMs = (latestOi.timestampMs - anchorOi.timestampMs).coerceAtLeast(0L)

        val latestCandle = candles.last()
        val anchorCandle = candles.minByOrNull { abs(it.closeTimeMs - anchorOi.timestampMs) } ?: candles.first()
        val priceDelta = latestCandle.close - anchorCandle.close
        val priceDeltaPct = if (anchorCandle.close > 0.0) (priceDelta / anchorCandle.close) * 100.0 else 0.0
        val oiDelta = latestOi.openInterestContracts - anchorOi.openInterestContracts
        val oiDeltaPct = if (anchorOi.openInterestContracts > 0.0) (oiDelta / anchorOi.openInterestContracts) * 100.0 else 0.0

        val hasWindow = anchorAgeMs >= (windowMs / 2L)
        val isFresh = anchorAgeMs <= (windowMs * 2.5).toLong()
        val passesFilter = hasWindow && isFresh &&
            abs(priceDeltaPct) >= config.minPriceDeltaFilterPct &&
            abs(oiDeltaPct) >= config.minOiDeltaFilterPct

        val activeRegime = when {
            !passesFilter -> "NEUTRAL"
            oiDelta > 0.0 && priceDelta > 0.0 -> "NEW LONGS"
            oiDelta > 0.0 && priceDelta < 0.0 -> "NEW SHORTS"
            oiDelta < 0.0 && priceDelta > 0.0 -> "SHORT EXIT"
            oiDelta < 0.0 && priceDelta < 0.0 -> "LONG EXIT"
            else -> "NEUTRAL"
        }
        val strength = when {
            !passesFilter -> "LOW"
            abs(oiDeltaPct) >= config.highStrengthOiPct -> "HIGH"
            else -> "MEDIUM"
        }
        val cvdConfirm = when {
            (activeRegime == "NEW LONGS" && cvdDelta > 0.0) || (activeRegime == "NEW SHORTS" && cvdDelta < 0.0) -> "CVD CONFIRMED"
            (activeRegime == "NEW LONGS" && cvdDelta < 0.0) || (activeRegime == "NEW SHORTS" && cvdDelta > 0.0) -> "DIVERGENCE"
            else -> "NEUTRAL"
        }

        val anchor20Oi = if (validOi.size >= 20) validOi[validOi.size - 20] else validOi.first()
        val oiDelta20Pct = if (anchor20Oi.openInterestContracts > 0.0) {
            ((latestOi.openInterestContracts - anchor20Oi.openInterestContracts) / anchor20Oi.openInterestContracts) * 100.0
        } else 0.0
        val anchor20Candle = if (candles.size >= 20) candles[candles.size - 20] else candles.first()
        val priceDelta20Pct = if (anchor20Candle.open > 0.0) {
            ((latestCandle.close - anchor20Candle.open) / anchor20Candle.open) * 100.0
        } else 0.0
        val oiRegime20 = when {
            priceDelta20Pct > 0.0 && oiDelta20Pct < -config.traj20OiThresholdPct -> "SHORT COVERING RALLY"
            priceDelta20Pct > 0.0 && oiDelta20Pct > config.traj20OiThresholdPct -> "NEW LONG EXPANSION"
            priceDelta20Pct < 0.0 && oiDelta20Pct > config.traj20OiThresholdPct -> "NEW SHORT EXPANSION"
            priceDelta20Pct < 0.0 && oiDelta20Pct < -config.traj20OiThresholdPct -> "LONG LIQUIDATION CASCADE"
            else -> "BALANCED OI TRAJECTORY"
        }

        val exitClass = if (activeRegime == "LONG EXIT" || activeRegime == "SHORT EXIT") {
            classifyExit(
                activeRegime = activeRegime,
                priceDeltaPct = priceDeltaPct,
                oiDeltaPct = oiDeltaPct,
                latestCandle = latestCandle,
                ofState = ofState,
                smpeState = smpeState,
                levEnv = levEnv,
                timeframe = timeframe,
                config = config,
                wyckoffConfig = wyckoffConfig
            )
        } else ExitClassificationState()

        return card45 to Card6OiFlowRegimeState(
            available = true,
            activeRegime = activeRegime,
            strengthLevel = strength,
            priceDelta = priceDelta,
            priceDeltaPct = priceDeltaPct,
            oiDelta = oiDelta,
            oiDeltaPercent = oiDeltaPct,
            cvdDelta = cvdDelta,
            cvdConfirmation = cvdConfirm,
            passesFilter = passesFilter,
            anchorAgeMs = anchorAgeMs,
            oiDelta20Pct = oiDelta20Pct,
            priceDelta20Pct = priceDelta20Pct,
            oiRegime20 = oiRegime20,
            oiPercentile50 = oiPct50,
            fundingRatePct = fundingRatePct,
            markIndexBasisPct = basisPct,
            leverageScore = levScore,
            leverageEnvironment = levEnv,
            exitClassification = exitClass
        )
    }

    private fun classifyExit(
        activeRegime: String,
        priceDeltaPct: Double,
        oiDeltaPct: Double,
        latestCandle: Candle,
        ofState: Card7OrderFlowRegimeState,
        smpeState: Card3SmpeState,
        levEnv: String,
        timeframe: Timeframe,
        config: OiFlowConfig,
        wyckoffConfig: WyckoffConfig
    ): ExitClassificationState {
        val tfMult = maxOf(wyckoffConfig.forTimeframe(timeframe).scaleFactor / 2.2, 0.75)
        val absP = abs(priceDeltaPct) / tfMult
        val absOi = abs(oiDeltaPct) / tfMult
        val denomVol = if (ofState.avg20Vol > 0.0) ofState.avg20Vol else max(latestCandle.volume, 1.0)
        val effortRatio = if (denomVol > 0.0) latestCandle.volume / denomVol else 1.0
        val deltaPct = if (latestCandle.volume > 0.0) (latestCandle.volumeDelta / latestCandle.volume) * 100.0 else 0.0

        val priceSev = when {
            absP >= config.exitPriceExtreme -> 25
            absP >= config.exitPriceHigh -> 18
            absP >= config.exitPriceMod -> 10
            else -> 3
        }
        val oiSev = when {
            absOi >= config.exitOiExtreme -> 25
            absOi >= config.exitOiHigh -> 18
            absOi >= config.exitOiMod -> 10
            else -> 4
        }
        val effSev = when {
            effortRatio >= config.exitEffortExtreme -> 25
            effortRatio >= config.exitEffortHigh -> 18
            effortRatio >= config.exitEffortMod -> 10
            else -> 0
        }
        val deltaSev = if (activeRegime == "LONG EXIT") {
            when {
                deltaPct <= -config.exitDeltaExtremePct -> 15
                abs(deltaPct) >= config.exitDeltaModPct -> 8
                else -> 0
            }
        } else {
            when {
                deltaPct >= config.exitDeltaExtremePct -> 15
                abs(deltaPct) >= config.exitDeltaModPct -> 8
                else -> 0
            }
        }
        val levBonus = when (levEnv) {
            "MANIA" -> 15
            "CROWDED" -> 10
            "ELEVATED" -> 5
            else -> 0
        }
        val d = if (activeRegime == "LONG EXIT") smpeState.longCapitalDeltaPct else smpeState.shortCapitalDeltaPct
        val smpeMit = when {
            d > 0.05 -> -10
            d >= -0.05 -> -5
            d <= -0.25 -> 10
            else -> 0
        }
        val violence = (priceSev + oiSev + effSev + deltaSev + levBonus + smpeMit).coerceIn(0, 100)
        val cls = when {
            absP >= config.exitPriceExtreme && absOi >= config.exitOiExtreme &&
                effortRatio >= config.exitEffortExtreme &&
                levEnv in setOf("CROWDED", "MANIA") && violence >= config.exitCapitulationViolenceMin -> "CAPITULATION"
            violence >= config.exitCascadeViolenceMin && effortRatio >= config.exitCascadeEffortMin ->
                if (activeRegime == "LONG EXIT") "LIQUIDATION CASCADE" else "SHORT SQUEEZE"
            violence >= config.exitDeleveragingViolenceMin -> "DELEVERAGING"
            else -> "PROFIT TAKING"
        }
        val conf = when (cls) {
            "CAPITULATION" -> (80 + ((violence - 80) * 0.8)).toInt().coerceIn(80, 98)
            "LIQUIDATION CASCADE", "SHORT SQUEEZE" -> (62 + ((violence - 55) * 0.75)).toInt().coerceIn(60, 95)
            "DELEVERAGING" -> (86 - (abs(violence - 42) * 1.8)).toInt().coerceIn(55, 90)
            else -> (92 - (violence * 1.1)).toInt().coerceIn(58, 95)
        }
        return ExitClassificationState(
            isApplicable = true,
            classification = cls,
            confidencePct = conf,
            violenceScore = violence,
            priceSeverity = priceSev,
            oiSeverity = oiSev,
            effortSeverity = effSev,
            deltaSeverity = deltaSev,
            leverageBonus = levBonus,
            smpeMitigation = smpeMit
        )
    }
}
