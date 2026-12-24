package com.siam.dmiatrl.engine

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.OiSample
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.PremiumIndexSample
import com.siam.dmiatrl.data.network.RatioSample
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Card 8 — V5/V5.1 Flow Consensus Engine + Stage Hysteresis + Warning Flags +
 * CLEAN/A+ Evaluators + [FullTelemetryEvaluator] orchestrating **all Cards 1–9 + VALT**.
 */
object FlowConsensusEngine {

    fun evaluate(
        candles: List<Candle>,
        smpeState: Card3SmpeState,
        oiState: Card6OiFlowRegimeState,
        ofState: Card7OrderFlowRegimeState,
        whalePosRatio: Double,
        globalLsRatio: Double,
        config: ConsensusConfig = ConsensusConfig()
    ): Card8FlowConsensusState {
        val flowBuying = ofState.deltaPct >= config.flowDeltaTriggerPct
        val flowSelling = ofState.deltaPct <= -config.flowDeltaTriggerPct
        val invInc = smpeState.longCapitalDeltaPct >= config.inventoryDeltaTriggerPct
        val invDec = smpeState.longCapitalDeltaPct <= -config.inventoryDeltaTriggerPct
        val isStandoff = smpeState.longCapitalDeltaPct >= config.standoffDeltaMinPct &&
            smpeState.shortCapitalDeltaPct >= config.standoffDeltaMinPct

        val (invFlowLabel, invFlowBias) = when {
            flowSelling && invInc -> "PROFIT TAKING INSIDE BULLISH CAMPAIGN" to "BULLISH"
            flowBuying && invDec -> "BUYING INTO DISTRIBUTION" to "BEARISH"
            flowBuying && invInc -> "CONFIRMED EXPANSION" to "STRONG BULLISH"
            flowSelling && invDec -> "CONFIRMED DISTRIBUTION" to "STRONG BEARISH"
            else -> "ALIGNED / BALANCED" to "NEUTRAL"
        }

        // Structural score
        val smpeRegPts = when (smpeState.regimeLabel) {
            "SPONSORED_RALLY" -> config.smpeSponsoredPts
            "ACCUMULATION" -> config.smpeAccumPts
            "DISTRIBUTION" -> config.smpeDistPts
            "ABANDONMENT" -> config.smpeAbandonPts
            else -> 0
        }
        val smpeDomPts = when {
            smpeState.capitalRatio > 5.0 -> 25
            smpeState.capitalRatio >= 3.0 -> 20
            smpeState.capitalRatio >= 1.5 -> 15
            smpeState.capitalRatio >= 1.0 -> 5
            else -> -15
        }
        val w50 = candles.takeLast(50)
        val cvdPts = if (w50.size >= 2) {
            val last = w50.last().volumeDelta
            val first = w50.first().volumeDelta
            when {
                last > first -> config.cvdTrendPts
                last < first -> -config.cvdTrendPts
                else -> 0
            }
        } else 0
        val whalePts = when {
            whalePosRatio > 1.50 -> 15
            whalePosRatio >= 1.10 -> 10
            whalePosRatio >= 0.90 -> 0
            else -> -15
        }
        val rawStruct = 50 + smpeRegPts + smpeDomPts + cvdPts + whalePts

        // Flow score & tactical score
        val isNetBuy = ofState.netDelta >= 0.0
        val flowRegPts = when (ofState.activeRegime) {
            "EXPANSIVE BUYING" -> config.flowExpansivePts
            "THIN-ASK DRIFT" -> config.flowThinPts
            "THIN-BID DROP" -> -config.flowThinPts
            "EXPANSIVE SELLING" -> -config.flowExpansivePts
            else -> 0
        }
        val eff = ofState.flowEfficiency
        val flowEffPts = when {
            eff > config.flowEffHighCutoff -> if (isNetBuy) config.flowEffHighPts else -config.flowEffHighPts
            eff >= config.flowEffMidCutoff -> if (isNetBuy) config.flowEffMidPts else -config.flowEffMidPts
            eff >= config.flowEffLowCutoff -> 0
            else -> if (isNetBuy) -config.flowEffMidPts else config.flowEffMidPts
        }
        val dirEffPts = when (ofState.directionalEfficiencyBias) {
            "BULLISH ALIGNED" -> config.dirEffAlignPts
            "BEARISH ALIGNED" -> -config.dirEffAlignPts
            "DIVERGENT / ABSORBED" -> if (isNetBuy) -10 else 10
            else -> 0
        }
        val persPts = if (ofState.persistenceLabel.contains("ESTABLISHED")) {
            if (isNetBuy) config.persistencePts else -config.persistencePts
        } else 0
        val momPts = when {
            ofState.momentumLabel.contains("STRENGTHENING") -> if (isNetBuy) config.momentumPts else -config.momentumPts
            ofState.momentumLabel.contains("WEAKENING") || ofState.momentumLabel.contains("EXHAUSTING") ->
                if (isNetBuy) -config.momentumPts else config.momentumPts
            else -> 0
        }
        val flowScore = (50 + flowRegPts + flowEffPts + dirEffPts + persPts + momPts).coerceIn(0, 100)
        val flowLabel = when {
            flowScore >= 65 -> "CONFIRMED BUYING"
            flowScore >= 55 -> "MILD BUYING"
            flowScore >= 45 -> "NEUTRAL FLOW"
            flowScore >= 36 -> "MILD SELLING"
            else -> "CONFIRMED SELLING"
        }

        val flowDevPts = (((flowScore - 50) / 50.0) * 30.0).roundToInt()
        val oiRegPts = when (oiState.activeRegime) {
            "NEW LONGS" -> 15
            "NEW SHORTS" -> -15
            else -> when (oiState.oiRegime20) {
                "NEW LONG EXPANSION" -> 15
                "SHORT COVERING RALLY" -> 5
                "LONG LIQUIDATION CASCADE" -> -15
                "NEW SHORT EXPANSION" -> -15
                else -> 0
            }
        }
        val rawTact = (50 + flowDevPts + oiRegPts + momPts).coerceIn(0, 100)

        // V5.1 counter-flow decay
        val counterBars = countCounterFlowBars(candles, rawStruct, config.flowDeltaTriggerPct)
        val decayPts = (counterBars * config.counterFlowDecayPerBar).coerceAtMost(config.counterFlowDecayMax)
        val finalStruct = when {
            rawStruct > 55 && rawTact < 45 -> (rawStruct - decayPts).coerceIn(0, 100)
            rawStruct < 45 && rawTact > 55 -> (rawStruct + decayPts).coerceIn(0, 100)
            else -> rawStruct.coerceIn(0, 100)
        }

        // Inventory score
        val capSpread = smpeState.longCapitalDeltaPct - smpeState.shortCapitalDeltaPct
        val capDeltaPts = when {
            capSpread >= config.inventoryDeltaTriggerPct -> 20
            capSpread <= -config.inventoryDeltaTriggerPct -> -20
            else -> ((capSpread / config.inventoryDeltaTriggerPct.coerceAtLeast(0.01)) * 20.0).roundToInt()
        }
        val oi20Pts = when (oiState.oiRegime20) {
            "NEW LONG EXPANSION" -> 15
            "SHORT COVERING RALLY" -> 5
            "LONG LIQUIDATION CASCADE" -> -15
            "NEW SHORT EXPANSION" -> -15
            else -> 0
        }
        val whaleAlignPts = when {
            whalePosRatio > 1.50 -> 20
            whalePosRatio >= 1.15 -> 10
            whalePosRatio >= 0.85 -> 0
            else -> -20
        }
        val invScore = (50 + capDeltaPts + oi20Pts + whaleAlignPts).coerceIn(0, 100)
        val invLabel = when {
            isStandoff -> "LEVERAGED STANDOFF"
            invScore >= 65 -> "ACCUMULATION"
            invScore >= 55 -> "MILD ACCUMULATION"
            invScore >= 45 -> "BALANCED"
            invScore >= 36 -> "MILD DISTRIBUTION"
            else -> "DISTRIBUTION"
        }

        // Crowding risk
        val crowdSide = if (oiState.fundingRatePct >= 0.0) "LONG" else "SHORT"
        val absF = abs(oiState.fundingRatePct)
        val fundMagPts = when {
            absF >= config.crowdingFund95 -> 95
            absF >= config.crowdingFund75 -> 75
            absF >= config.crowdingFund50 -> 50
            absF >= config.crowdingFund30 -> 30
            absF >= config.crowdingFund10 -> 10
            else -> 0
        }
        val basisAligned = (crowdSide == "LONG" && oiState.markIndexBasisPct > 0.0) ||
            (crowdSide == "SHORT" && oiState.markIndexBasisPct < 0.0)
        val absB = abs(oiState.markIndexBasisPct)
        val basisPts = if (basisAligned) {
            when {
                absB >= 0.80 -> 35
                absB >= 0.40 -> 20
                absB >= 0.20 -> 10
                else -> 0
            }
        } else 0
        val skewPts = if ((crowdSide == "LONG" && globalLsRatio >= config.crowdingGlobalLsHigh) ||
            (crowdSide == "SHORT" && globalLsRatio <= config.crowdingGlobalLsLow)
        ) 20 else 0
        val oiDivPts = if (oiState.activeRegime in setOf("SHORT EXIT", "LONG EXIT") || oiState.leverageScore >= 60) 20 else 0
        val crowdScore = (fundMagPts + basisPts + skewPts + oiDivPts).coerceIn(0, 100)
        val crowdLabel = when {
            crowdScore >= 75 -> "EXTREME"
            crowdScore >= 60 -> "HIGH"
            crowdScore >= 40 -> "ELEVATED"
            else -> "LOW"
        }

        // V5.1 Tradeability
        val dirEdge = ((abs(finalStruct - 50) + abs(rawTact - 50) + abs(invScore - 50)) / 3.0) * 2.0
        val alignedWithCrowd = (finalStruct > 50 && crowdSide == "LONG") || (finalStruct < 50 && crowdSide == "SHORT")
        val deduction = if (alignedWithCrowd) config.tradeabilityAlignedDeduction * crowdScore else config.tradeabilityUnalignedDeduction * crowdScore
        val floor = if (abs(finalStruct - 50) >= config.structuralFloorDelta) config.structuralFloorPts else 0
        val tradeScore = (dirEdge - deduction + floor).roundToInt().coerceIn(0, 100)
        val tradeTier = when {
            tradeScore >= 81 -> "PREMIUM"
            tradeScore >= 61 -> "GOOD"
            tradeScore >= 41 -> "CHOPPY"
            tradeScore >= 21 -> "VERY POOR"
            else -> "DO NOT TOUCH"
        }
        val conviction = when (tradeTier) {
            "PREMIUM", "GOOD" -> "HIGH"
            "CHOPPY" -> "MEDIUM"
            else -> "LOW"
        }
        val totalConf = ((abs(finalStruct - 50) + abs(rawTact - 50) + abs(invScore - 50)) * 1.25).toInt().coerceIn(0, 100)
        val confLabel = when {
            totalConf >= 75 -> "HIGH"
            totalConf >= 45 -> "MEDIUM"
            else -> "LOW"
        }

        // Master campaignStage precedence
        val stage = when {
            finalStruct > config.earlyBullStructMin && rawTact >= config.earlyBullTactMin && crowdScore < config.earlyBullCrowdMax -> "EARLY BULL"
            finalStruct > config.estBullStructMin && rawTact >= 50 && crowdScore in config.earlyBullCrowdMax..config.lateBullCrowdMin -> "ESTABLISHED BULL"
            finalStruct > config.estBullStructMin && rawTact >= 50 && crowdScore > config.lateBullCrowdMin -> "LATE-STAGE BULL"
            finalStruct > config.estBullStructMin && rawTact < 50 && crowdScore > config.exhaustBullCrowdMin -> "BULL EXHAUSTION"
            finalStruct in 45..65 && invScore < 45 -> "DISTRIBUTION"
            finalStruct < 45 && rawTact <= 45 && crowdScore < config.lateBullCrowdMin -> "EARLY / ESTABLISHED BEAR"
            finalStruct < 45 && crowdScore >= config.lateBullCrowdMin -> "LATE-STAGE BEAR / SQUEEZE RISK"
            else -> "RANGEBOUND / ROTATION"
        }

        // Intent precedence
        val oiR = oiState.activeRegime
        val ofR = ofState.activeRegime
        val exitC = oiState.exitClassification
        val initIntent = when {
            ofR in setOf("THIN-ASK DRIFT", "EXPANSIVE BUYING") &&
                oiR == "SHORT EXIT" && exitC.classification in setOf("SHORT SQUEEZE", "CAPITULATION") && exitC.confidencePct >= 60 -> "SHORT SQUEEZE"
            ofR in setOf("THIN-BID DROP", "EXPANSIVE SELLING") &&
                oiR == "LONG EXIT" && exitC.classification in setOf("LIQUIDATION CASCADE", "CAPITULATION") && exitC.confidencePct >= 60 -> "LONG LIQUIDATION"
            (ofR == "ASK ABSORPTION" && oiR == "NEW LONGS") || ofR == "LONG TRAP" -> "BULL TRAP FORMING"
            (ofR == "BID ABSORPTION" && oiR == "NEW SHORTS") || ofR == "SHORT TRAP" -> "BEAR TRAP FORMING"
            ofR == "EXPANSIVE BUYING" && oiR == "NEW LONGS" -> "INITIATIVE BUYING"
            ofR == "EXPANSIVE SELLING" && oiR == "NEW SHORTS" -> "INITIATIVE SHORTING"
            else -> "NEUTRAL AUCTION"
        }
        val intent = when {
            isStandoff && ofState.effortRatio >= config.standoffEffortMin -> "INVENTORY TRANSFER"
            rawStruct > 60 && rawTact < 45 && oiState.oiDeltaPercent <= 0.10 -> "PROFIT TAKING"
            rawStruct < 45 && rawTact > 55 && oiState.oiDeltaPercent < -0.10 -> "SHORT COVERING"
            initIntent == "NEUTRAL AUCTION" || oiR == "NEUTRAL" -> when {
                ofR in setOf("EXPANSIVE BUYING", "THIN-ASK DRIFT") && ofState.deltaPct >= config.flowDeltaTriggerPct -> "INITIATIVE BUYING (UNCONFIRMED)"
                ofR in setOf("EXPANSIVE SELLING", "THIN-BID DROP") && ofState.deltaPct <= -config.flowDeltaTriggerPct -> "INITIATIVE SHORTING (UNCONFIRMED)"
                else -> initIntent
            }
            else -> initIntent
        }

        // Consensus precedence
        val smpeOverride = smpeState.regimeLabel == "SPONSORED_RALLY" &&
            oiR in setOf("NEW LONGS", "SHORT EXIT") &&
            (ofR == "EXPANSIVE SELLING" || flowSelling) &&
            abs(ofState.deltaPct) < 25.0
        val qualLongExit = oiR == "LONG EXIT" && exitC.isApplicable && exitC.classification in setOf("LIQUIDATION CASCADE", "CAPITULATION") && exitC.confidencePct >= 60
        val qualShortExit = oiR == "SHORT EXIT" && exitC.isApplicable && exitC.classification in setOf("SHORT SQUEEZE", "CAPITULATION") && exitC.confidencePct >= 60
        val consensus = when {
            smpeOverride -> "SMART MONEY DOMINANCE"
            ofR == "LONG TRAP" -> "LONG TRAP"
            ofR == "SHORT TRAP" -> "SHORT TRAP"
            ofR == "BID ABSORPTION" && oiR == "NEW SHORTS" -> "BULLISH ABSORPTION TRAP"
            ofR == "ASK ABSORPTION" && (oiR == "NEW LONGS" || smpeState.regimeLabel == "DISTRIBUTION") -> "BEARISH DISTRIBUTION WALL"
            oiR == "NEW LONGS" && flowBuying -> "STRONG BULLISH CONTINUATION"
            oiR == "NEW SHORTS" && flowSelling -> "STRONG BEARISH CONTINUATION"
            oiR == "NEW SHORTS" && flowBuying -> "SHORT TRAP"
            oiR == "NEW LONGS" && flowSelling -> "LONG TRAP"
            qualLongExit && flowSelling -> "LONG LIQUIDATION CASCADE"
            oiR == "LONG EXIT" && flowBuying -> "CAPITULATION REVERSAL"
            qualShortExit && flowBuying -> "SHORT SQUEEZE"
            oiR == "NEW LONGS" && ofR == "BALANCED FLOW" && ofState.priceDeltaPct < 0.0 -> "DISTRIBUTION"
            oiR == "NEW SHORTS" && ofR == "BALANCED FLOW" && ofState.priceDeltaPct > 0.0 -> "ACCUMULATION"
            else -> "NEUTRAL"
        }

        fun dirLabel(score: Int) = when {
            score > 70 -> "STRONG BULLISH"
            score > 55 -> "BULLISH"
            score >= 45 -> "BALANCED"
            score >= 30 -> "BEARISH"
            else -> "STRONG BEARISH"
        }

        return Card8FlowConsensusState(
            invVsFlowLabel = invFlowLabel,
            invVsFlowBias = invFlowBias,
            isLeveragedStandoff = isStandoff,
            rawStructuralScore = rawStruct,
            structuralDirectionScore = finalStruct,
            structuralDirectionLabel = dirLabel(finalStruct),
            flowScore = flowScore,
            flowLabel = flowLabel,
            rawTacticalScore = rawTact,
            tacticalDirectionScore = rawTact,
            tacticalDirectionLabel = dirLabel(rawTact),
            inventoryScore = invScore,
            inventoryLabel = invLabel,
            crowdingSide = crowdSide,
            crowdingRiskScore = crowdScore,
            crowdingRiskLabel = crowdLabel,
            tradeabilityScore = tradeScore,
            tradeabilityTier = tradeTier,
            campaignStage = stage,
            intentState = intent,
            consensusState = consensus,
            totalConfidence = totalConf,
            confidenceLabel = confLabel,
            tradeConviction = conviction,
            breakdown = Card8Breakdown(
                smpeRegimePts = smpeRegPts,
                smpeDomPts = smpeDomPts,
                cvdTrendPts = cvdPts,
                whalePosPts = whalePts,
                counterFlowBars = counterBars,
                decayPts = decayPts,
                flowRegimePts = flowRegPts,
                flowEffPts = flowEffPts,
                dirEffBiasPts = dirEffPts,
                persistencePts = persPts,
                momentumPts = momPts,
                rawFlowScore = flowScore,
                flowDevPts = flowDevPts,
                oiRegimePts = oiRegPts,
                capDeltaPts = capDeltaPts,
                oi20RegimePts = oi20Pts,
                whaleAlignPts = whaleAlignPts,
                fundingMagPts = fundMagPts,
                basisAlignPts = basisPts,
                skewAlignPts = skewPts,
                oiDivergencePts = oiDivPts,
                globalLsRatio = globalLsRatio,
                directionalEdge = dirEdge,
                isAlignedWithCrowding = alignedWithCrowd,
                crowdingDeduction = deduction,
                structuralFloor = floor
            )
        )
    }

    private fun countCounterFlowBars(candles: List<Candle>, rawStruct: Int, trigger: Double): Int {
        val closed = if (candles.size > 1) candles.dropLast(1).takeLast(12) else return 0
        var count = 0
        for (i in closed.indices.reversed()) {
            val dp = OrderFlowWyckoffEngine.boundedNetDeltaPct(closed[i].takerBuyBaseVolume, closed[i].takerSellBaseVolume)
            val isCounter = when {
                rawStruct > 55 -> dp <= -trigger
                rawStruct < 45 -> dp >= trigger
                else -> false
            }
            if (isCounter) count++ else break
        }
        return count
    }
}

/**
 * Orchestrates **all Cards 1–9 + VALT + Warning Flags + CLEAN/A+ Evaluators** from one
 * tunable [TelemetryConfig].
 */
object FullTelemetryEvaluator {

    fun evaluate(
        symbol: String,
        timeframe: Timeframe,
        candles: List<Candle>,
        oiHist: List<OiSample>,
        premiumIndex: PremiumIndexSample?,
        topPositions: List<RatioSample>,
        globalLongShort: List<RatioSample>,
        takerBuySellRatio: Double?,
        topAccountRatio: Double?,
        livePrice: Double,
        config: TelemetryConfig = TelemetryConfig.DEFAULT,
        capturedAtMs: Long = System.currentTimeMillis()
    ): FullTelemetryState {
        val periodUsed = if (timeframe == Timeframe.M1) "5m" else timeframe.apiValue
        val whaleRatio = topPositions.lastOrNull()?.ratio ?: 1.0
        val globalLs = globalLongShort.lastOrNull()?.ratio ?: 1.0

        val card12 = Card12PositioningState(
            takerBuySellRatio = takerBuySellRatio,
            topAccountRatio = topAccountRatio,
            globalLongShortRatio = globalLongShort.lastOrNull()?.ratio,
            topPositionRatio = topPositions.lastOrNull()?.ratio,
            futuresDataPeriodUsed = periodUsed,
            is1mClampedTo5m = timeframe == Timeframe.M1
        )
        val valt = ValtEngine.evaluate(candles, timeframe, config.valt)
        val (card7, card9) = OrderFlowWyckoffEngine.evaluate(candles, timeframe, livePrice, config.wyckoff)
        val card3 = SmpeEngine.evaluate(topPositions, oiHist, livePrice, config.smpe)
        val (card45, card6) = OiFlowRegimeEngine.evaluate(
            candles = candles,
            oiHist = oiHist,
            premiumIndex = premiumIndex,
            timeframe = timeframe,
            smpeState = card3,
            ofState = card7,
            cvdDelta = card9.cvdWindowDeltaBase,
            config = config.oiFlow,
            wyckoffConfig = config.wyckoff
        )
        val card8 = FlowConsensusEngine.evaluate(
            candles = candles,
            smpeState = card3,
            oiState = card6,
            ofState = card7,
            whalePosRatio = whaleRatio,
            globalLsRatio = globalLs,
            config = config.consensus
        )

        val bearSub = if (card8.campaignStage != "EARLY / ESTABLISHED BEAR") {
            BearSubStage.NONE
        } else if (card8.crowdingRiskScore < config.consensus.earlyBullCrowdMax) {
            BearSubStage.EARLY_BEAR
        } else {
            BearSubStage.ESTABLISHED_BEAR
        }

        val flags = LinkedHashSet<WarningFlag>()
        if (valt.isDeadMarket) flags.add(WarningFlag.DEAD_MARKET)
        if (card8.tradeabilityScore <= config.evaluator.lowTradeabilityMax) flags.add(WarningFlag.LOW_TRADEABILITY)
        if (card8.consensusState == "LONG TRAP" || card8.intentState == "BULL TRAP FORMING" ||
            card7.activeRegime == "LONG TRAP" || (card6.activeRegime == "NEW LONGS" && card7.deltaPct <= -3.0)
        ) flags.add(WarningFlag.LONG_TRAP)
        if (card8.campaignStage in setOf("LATE-STAGE BEAR / SQUEEZE RISK", "LATE-STAGE BULL") ||
            card8.consensusState in setOf("SHORT SQUEEZE", "CAPITULATION REVERSAL") ||
            (card8.consensusState == "SHORT TRAP" && card8.campaignStage != "EARLY BULL") ||
            card8.intentState == "SHORT SQUEEZE" ||
            (card6.exitClassification.isApplicable && card6.exitClassification.classification == "SHORT SQUEEZE")
        ) flags.add(WarningFlag.SQUEEZE_RISK)
        if (card8.isLeveragedStandoff) flags.add(WarningFlag.LEVERAGED_STANDOFF)

        val ec = config.evaluator
        val valtGate = !valt.isDeadMarket && valt.volScaleFactor >= 1.0
        val cleanBull = card8.campaignStage == "EARLY BULL" &&
            (card6.activeRegime == "NEW LONGS" || card6.oiRegime20 == "NEW LONG EXPANSION") &&
            card6.activeRegime != "SHORT EXIT" && card6.oiRegime20 != "SHORT COVERING RALLY" &&
            card7.activeRegime in setOf("EXPANSIVE BUYING", "THIN-ASK DRIFT", "BID ABSORPTION", "SHORT TRAP") &&
            card8.tradeabilityScore >= ec.cleanTradeabilityMin &&
            !card8.isLeveragedStandoff &&
            WarningFlag.LONG_TRAP !in flags && WarningFlag.SQUEEZE_RISK !in flags &&
            card8.inventoryScore >= 50 &&
            card8.invVsFlowBias !in setOf("BEARISH", "STRONG BEARISH") &&
            valtGate

        val cleanBear = card8.campaignStage == "EARLY / ESTABLISHED BEAR" && bearSub == BearSubStage.EARLY_BEAR &&
            (card6.activeRegime == "NEW SHORTS" || card6.oiRegime20 == "NEW SHORT EXPANSION") &&
            card6.activeRegime != "LONG EXIT" && card6.oiRegime20 != "LONG LIQUIDATION CASCADE" &&
            card7.activeRegime in setOf("EXPANSIVE SELLING", "THIN-BID DROP", "ASK ABSORPTION", "LONG TRAP") &&
            card8.tradeabilityScore >= ec.cleanTradeabilityMin &&
            !card8.isLeveragedStandoff &&
            WarningFlag.SQUEEZE_RISK !in flags &&
            card8.consensusState != "SHORT TRAP" && card7.activeRegime != "SHORT TRAP" &&
            card8.inventoryScore <= 50 &&
            card8.invVsFlowBias !in setOf("BULLISH", "STRONG BULLISH") &&
            valtGate

        // Enforce A+ ⊆ CLEAN tier hierarchy invariant
        val aPlusLong = cleanBull &&
            card8.structuralDirectionScore >= ec.aPlusStructLongMin &&
            card8.tacticalDirectionScore >= ec.aPlusTactLongMin &&
            card8.inventoryScore >= ec.aPlusInvLongMin &&
            card8.tradeabilityScore >= ec.aPlusTradeMin &&
            card8.crowdingRiskScore <= ec.aPlusCrowdMax &&
            ((card6.activeRegime == "NEW LONGS" && card6.oiDelta20Pct >= ec.aPlusMinOi20Pct) ||
                (card6.oiRegime20 == "NEW LONG EXPANSION" && card6.activeRegime in setOf("NEW LONGS", "NEUTRAL") &&
                    card6.oiDelta20Pct >= ec.aPlusMinOi20Pct * 2.0 && card8.inventoryScore >= 90 && card8.tradeabilityScore >= 90)) &&
            card7.activeRegime in setOf("THIN-ASK DRIFT", "EXPANSIVE BUYING", "SHORT TRAP") &&
            valt.rawIntensityYardstick >= ec.aPlusMinYardstickPct &&
            valt.latestRawMovePct <= ec.aPlusMaxLatestMovePct

        val aPlusShort = cleanBear &&
            card8.structuralDirectionScore <= ec.aPlusStructShortMax &&
            card8.tacticalDirectionScore <= ec.aPlusTactShortMax &&
            card8.inventoryScore <= ec.aPlusInvShortMax &&
            card8.tradeabilityScore >= ec.aPlusTradeMin &&
            card8.crowdingRiskScore <= ec.aPlusCrowdMax &&
            ((card6.activeRegime == "NEW SHORTS" && card6.oiDelta20Pct >= ec.aPlusMinOi20Pct) ||
                (card6.oiRegime20 == "NEW SHORT EXPANSION" && card6.activeRegime in setOf("NEW SHORTS", "NEUTRAL") &&
                    card6.oiDelta20Pct >= ec.aPlusMinOi20Pct * 2.0 && card8.inventoryScore <= 10 && card8.tradeabilityScore >= 90)) &&
            card7.activeRegime in setOf("THIN-BID DROP", "EXPANSIVE SELLING", "LONG TRAP") &&
            valt.rawIntensityYardstick >= ec.aPlusMinYardstickPct &&
            valt.latestRawMovePct <= ec.aPlusMaxLatestMovePct

        val s = card8.structuralDirectionScore
        val t = card8.tacticalDirectionScore
        val c = card8.crowdingRiskScore
        val nearEarlyBull = card8.campaignStage != "EARLY BULL" && c < 45 && card8.tradeabilityScore >= 41 &&
            WarningFlag.LONG_TRAP !in flags &&
            ((s in 50..55 && t >= 52) || (s > 55 && t in 48..54) || (s > 55 && t >= 55 && c in 40..44))

        val resolvedLivePx = when {
            livePrice.isFinite() && livePrice > 0.0 -> livePrice
            candles.lastOrNull()?.close?.let { it.isFinite() && it > 0.0 } == true -> candles.last().close
            else -> 0.0
        }
        return FullTelemetryState(
            symbol = symbol.trim().uppercase(),
            timeframe = timeframe,
            barOpenTimeMs = candles.lastOrNull()?.openTimeMs ?: 0L,
            capturedAtMs = capturedAtMs,
            configTag = config.tag(),
            livePrice = resolvedLivePx,
            card12 = card12,
            card3 = card3,
            card45 = card45,
            card6 = card6,
            card7 = card7,
            card8 = card8,
            card9 = card9,
            valt = valt,
            confirmedStage = card8.campaignStage,
            confirmedBearSubStage = bearSub,
            warningFlags = flags,
            isChoppy = card8.tradeabilityScore in 41..60,
            isCleanEarlyBull = cleanBull,
            isCleanEarlyBear = cleanBear,
            isAPlusLong = aPlusLong,
            isAPlusShort = aPlusShort,
            isNearEarlyBull = nearEarlyBull
        )
    }
}
