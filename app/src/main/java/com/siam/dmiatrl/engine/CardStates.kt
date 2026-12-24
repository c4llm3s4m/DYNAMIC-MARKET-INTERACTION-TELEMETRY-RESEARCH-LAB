package com.siam.dmiatrl.engine

import com.siam.dmiatrl.data.model.Timeframe
import kotlinx.serialization.Serializable

@Serializable
enum class BearSubStage(val label: String) {
    NONE(""),
    EARLY_BEAR("EARLY BEAR"),
    ESTABLISHED_BEAR("ESTABLISHED BEAR")
}

@Serializable
enum class WarningFlag {
    DEAD_MARKET,
    LOW_TRADEABILITY,
    LONG_TRAP,
    SQUEEZE_RISK,
    LEVERAGED_STANDOFF
}

/** Card 1–2: Multi-tier positioning & taker buy/sell ratio (supplemental). */
@Serializable
data class Card12PositioningState(
    val takerBuySellRatio: Double? = null,
    val topAccountRatio: Double? = null,
    val globalLongShortRatio: Double? = null,
    val topPositionRatio: Double? = null,
    val futuresDataPeriodUsed: String = "5m",
    val is1mClampedTo5m: Boolean = false
)

/** Card 3: Smart Money Positioning Engine (SMPE). */
@Serializable
data class Card3SmpeState(
    val available: Boolean = false,
    val longAccountPct: Double = 0.0,
    val shortAccountPct: Double = 0.0,
    val totalNotionalOi: Double = 0.0,
    val longCapital: Double = 0.0,
    val shortCapital: Double = 0.0,
    val capitalRatio: Double = 0.0,
    val netInventory: Double = 0.0,
    val longCapitalDeltaPct: Double = 0.0,
    val shortCapitalDeltaPct: Double = 0.0,
    val inventoryMomentum: Double = 0.0,
    val positioningSpread: Double = 0.0,
    val smpePriceDeltaPct: Double = 0.0,
    val dominanceLabel: String = "BALANCED",
    val regimeLabel: String = "NEUTRAL"
)

/** Card 4–5: OI, Funding Rate, Mark/Index Basis, Carry Interaction. */
@Serializable
data class Card45CarryState(
    val markPrice: Double? = null,
    val indexPrice: Double? = null,
    val lastFundingRateRatio: Double? = null,
    val fundingRatePct: Double? = null,
    val markIndexBasisPct: Double? = null,
    val nextFundingTimeMs: Long? = null,
    val oiPercentile50: Double = 50.0,
    val leverageScore: Int = 0,
    val leverageEnvironment: String = "LOW"
)

@Serializable
data class ExitClassificationState(
    val isApplicable: Boolean = false,
    val classification: String = "NONE",
    val confidencePct: Int = 0,
    val violenceScore: Int = 0,
    val priceSeverity: Int = 0,
    val oiSeverity: Int = 0,
    val effortSeverity: Int = 0,
    val deltaSeverity: Int = 0,
    val leverageBonus: Int = 0,
    val smpeMitigation: Int = 0
)

/** Card 6: OI Flow Regime + Layer-2 Exit Classification. */
@Serializable
data class Card6OiFlowRegimeState(
    val available: Boolean = false,
    val activeRegime: String = "NEUTRAL",
    val strengthLevel: String = "LOW",
    val priceDelta: Double = 0.0,
    val priceDeltaPct: Double = 0.0,
    val oiDelta: Double = 0.0,
    val oiDeltaPercent: Double = 0.0,
    val cvdDelta: Double = 0.0,
    val cvdConfirmation: String = "NEUTRAL",
    val passesFilter: Boolean = false,
    val anchorAgeMs: Long = 0L,
    val oiDelta20Pct: Double = 0.0,
    val priceDelta20Pct: Double = 0.0,
    val oiRegime20: String = "BALANCED OI TRAJECTORY",
    val oiPercentile50: Double = 50.0,
    val fundingRatePct: Double = 0.0,
    val markIndexBasisPct: Double = 0.0,
    val leverageScore: Int = 0,
    val leverageEnvironment: String = "LOW",
    val exitClassification: ExitClassificationState = ExitClassificationState()
)

/** Card 7: Wyckoff Order Flow. */
@Serializable
data class Card7OrderFlowRegimeState(
    val available: Boolean = false,
    val activeRegime: String = "BALANCED FLOW",
    val buyVol: Double = 0.0,
    val sellVol: Double = 0.0,
    val totalVol: Double = 0.0,
    val avg20Vol: Double = 0.0,
    val netDelta: Double = 0.0,
    val deltaPct: Double = 0.0,
    val closedDeltaPct: Double? = null,
    val buySharePct: Double = 50.0,
    val sellSharePct: Double = 50.0,
    val priceDeltaPct: Double = 0.0,
    val effortRatio: Double = 1.0,
    val closedEffortRatio: Double? = null,
    val flowEfficiency: Double = 0.0,
    val flowEffLabel: String = "NORMAL_AUCTION",
    val directionalEfficiency: Double = 0.0,
    val directionalEfficiencyBias: String = "NEUTRAL",
    val effortVsResult: String = "NORMAL EFFORT / AUCTION",
    val effSlope: Double = 0.0,
    val volSlope: Double = 0.0,
    val persistenceCount: Int = 1,
    val currentRegimeAgeBars: Int = 0,
    val persistenceLabel: String = "INITIAL (1w)",
    val momentumLabel: String = "STABLE →",
    val convictionBullPct: Int = 50
)

@Serializable
data class Card8Breakdown(
    val smpeRegimePts: Int = 0,
    val smpeDomPts: Int = 0,
    val cvdTrendPts: Int = 0,
    val whalePosPts: Int = 0,
    val counterFlowBars: Int = 0,
    val decayPts: Int = 0,
    val flowRegimePts: Int = 0,
    val flowEffPts: Int = 0,
    val dirEffBiasPts: Int = 0,
    val persistencePts: Int = 0,
    val momentumPts: Int = 0,
    val rawFlowScore: Int = 50,
    val flowDevPts: Int = 0,
    val oiRegimePts: Int = 0,
    val capDeltaPts: Int = 0,
    val oi20RegimePts: Int = 0,
    val whaleAlignPts: Int = 0,
    val fundingMagPts: Int = 0,
    val basisAlignPts: Int = 0,
    val skewAlignPts: Int = 0,
    val oiDivergencePts: Int = 0,
    val globalLsRatio: Double = 1.0,
    val directionalEdge: Double = 0.0,
    val isAlignedWithCrowding: Boolean = false,
    val crowdingDeduction: Double = 0.0,
    val structuralFloor: Int = 0
)

/** Card 8: V5/V5.1 Flow Consensus & Scores. */
@Serializable
data class Card8FlowConsensusState(
    val invVsFlowLabel: String = "ALIGNED / BALANCED",
    val invVsFlowBias: String = "NEUTRAL",
    val isLeveragedStandoff: Boolean = false,
    val rawStructuralScore: Int = 50,
    val structuralDirectionScore: Int = 50,
    val structuralDirectionLabel: String = "BALANCED",
    val flowScore: Int = 50,
    val flowLabel: String = "NEUTRAL FLOW",
    val rawTacticalScore: Int = 50,
    val tacticalDirectionScore: Int = 50,
    val tacticalDirectionLabel: String = "BALANCED",
    val inventoryScore: Int = 50,
    val inventoryLabel: String = "BALANCED",
    val crowdingSide: String = "LONG",
    val crowdingRiskScore: Int = 0,
    val crowdingRiskLabel: String = "LOW",
    val tradeabilityScore: Int = 0,
    val tradeabilityTier: String = "DO NOT TOUCH",
    val campaignStage: String = "RANGEBOUND / ROTATION",
    val intentState: String = "NEUTRAL AUCTION",
    val consensusState: String = "NEUTRAL",
    val totalConfidence: Int = 0,
    val confidenceLabel: String = "LOW",
    val tradeConviction: String = "LOW",
    val breakdown: Card8Breakdown = Card8Breakdown()
)

/** Card 9: Session CVD & Bar-Delta Trend. */
@Serializable
data class Card9CvdState(
    val runningCvdBase: Double = 0.0,
    val cvdWindowDeltaBase: Double = 0.0,
    val barDeltaFirst: Double = 0.0,
    val barDeltaLast: Double = 0.0,
    val barDeltaTrend: String = "FLAT"
)

/** VALT Volatility & Dead-Market Gating. */
@Serializable
data class ValtVolatilityState(
    val moveMode: ValtMoveMode = ValtMoveMode.FULL_CANDLE,
    val period: Int = 20,
    val targetVolPct: Double = 4.0,
    val highIntensityPct: Double = 7.5,
    val rawIntensityYardstick: Double = 0.0,
    val volScaleFactor: Double = 0.0,
    val latestRawMovePct: Double = 0.0,
    val intensityRatio: Double = 0.0,
    val isDeadMarket: Boolean = true,
    val isHighIntensity: Boolean = false
)

/**
 * Complete evaluated telemetry snapshot across **all Cards 1–9 + VALT + Evaluator gates**.
 * Explicitly tagged with `configTag` so every change to [TelemetryConfig] is traceable.
 */
@Serializable
data class FullTelemetryState(
    val symbol: String,
    val timeframe: Timeframe,
    val barOpenTimeMs: Long,
    val capturedAtMs: Long,
    val configTag: String,
    val livePrice: Double = 0.0,
    val card12: Card12PositioningState = Card12PositioningState(),
    val card3: Card3SmpeState = Card3SmpeState(),
    val card45: Card45CarryState = Card45CarryState(),
    val card6: Card6OiFlowRegimeState = Card6OiFlowRegimeState(),
    val card7: Card7OrderFlowRegimeState = Card7OrderFlowRegimeState(),
    val card8: Card8FlowConsensusState = Card8FlowConsensusState(),
    val card9: Card9CvdState = Card9CvdState(),
    val valt: ValtVolatilityState = ValtVolatilityState(),
    val confirmedStage: String = "RANGEBOUND / ROTATION",
    val confirmedBearSubStage: BearSubStage = BearSubStage.NONE,
    val warningFlags: Set<WarningFlag> = emptySet(),
    val isChoppy: Boolean = false,
    val isCleanEarlyBull: Boolean = false,
    val isCleanEarlyBear: Boolean = false,
    val isAPlusLong: Boolean = false,
    val isAPlusShort: Boolean = false,
    val isNearEarlyBull: Boolean = false
) {
    /**
     * Exports verified namespaced `scanner.*` fields directly so the Rule Studio
     * and Observation saving use the exact same field catalog seamlessly.
     */
    fun toNumericMap(): Map<String, Double> = buildMap {
        val px = when {
            livePrice.isFinite() && livePrice > 0.0 -> livePrice
            card45.markPrice != null && card45.markPrice.isFinite() && card45.markPrice > 0.0 -> card45.markPrice
            else -> null
        }
        if (px != null) put("scanner.livePrice", px)
        put("scanner.structuralDirectionScore", card8.structuralDirectionScore.toDouble())
        put("scanner.tacticalDirectionScore", card8.tacticalDirectionScore.toDouble())
        put("scanner.inventoryScore", card8.inventoryScore.toDouble())
        put("scanner.crowdingRiskScore", card8.crowdingRiskScore.toDouble())
        put("scanner.tradeabilityScore", card8.tradeabilityScore.toDouble())
        put("scanner.rawStructuralScore", card8.rawStructuralScore.toDouble())
        put("scanner.rawTacticalScore", card8.rawTacticalScore.toDouble())
        put("scanner.flowScore", card8.flowScore.toDouble())
        put("scanner.totalConfidence", card8.totalConfidence.toDouble())
        if (card6.available) {
            put("scanner.oiDeltaPercent", card6.oiDeltaPercent)
            put("scanner.oiDelta20Pct", card6.oiDelta20Pct)
            put("scanner.oiPercentile50", card6.oiPercentile50)
            put("scanner.oiFundingRatePct", card6.fundingRatePct)
            put("scanner.oiMarkIndexBasisPct", card6.markIndexBasisPct)
            put("scanner.exitConfidencePct", card6.exitClassification.confidencePct.toDouble())
            put("scanner.exitViolenceScore", card6.exitClassification.violenceScore.toDouble())
        }
        card45.lastFundingRateRatio?.let { put("scanner.lastFundingRate", it) }
        if (card3.available) {
            put("scanner.smpeCapitalRatio", card3.capitalRatio)
            put("scanner.smpeLongCapitalDeltaPct", card3.longCapitalDeltaPct)
            put("scanner.smpeShortCapitalDeltaPct", card3.shortCapitalDeltaPct)
            put("scanner.smpeInventoryMomentum", card3.inventoryMomentum)
        }
        if (card7.available) {
            put("scanner.ofDeltaPct", card7.deltaPct)
            card7.closedDeltaPct?.let { put("scanner.closedDeltaPct", it) }
            put("scanner.ofEffortRatio", card7.effortRatio)
            card7.closedEffortRatio?.let { put("scanner.closedEffortRatio", it) }
            put("scanner.ofFlowEfficiency", card7.flowEfficiency)
            put("scanner.ofDirectionalEfficiency", card7.directionalEfficiency)
            put("scanner.ofConvictionBullPct", card7.convictionBullPct.toDouble())
            put("scanner.ofPersistenceCount", card7.persistenceCount.toDouble())
            put("scanner.card7SideStreakBars", card7.currentRegimeAgeBars.toDouble())
        }
        put("scanner.valtVolScaleFactor", valt.volScaleFactor)
        put("scanner.valtRawIntensityYardstick", valt.rawIntensityYardstick)
        put("scanner.valtLatestRawMovePct", valt.latestRawMovePct)
    }

    fun toEnumMap(): Map<String, String> = buildMap {
        put("scanner.confirmedStage", confirmedStage)
        put("scanner.confirmedBearSubStage", confirmedBearSubStage.name)
        put("scanner.consensusState", card8.consensusState)
        put("scanner.intentState", card8.intentState)
        put("scanner.tradeabilityTier", card8.tradeabilityTier)
        put("scanner.oiActiveRegime", card6.activeRegime)
        put("scanner.oiRegime20", card6.oiRegime20)
        put("scanner.ofActiveRegime", card7.activeRegime)
        put("scanner.smpeDominanceLabel", card3.dominanceLabel)
        put("scanner.smpeRegimeLabel", card3.regimeLabel)
        put("scanner.oiStrengthLevel", card6.strengthLevel)
        put("scanner.oiCvdConfirmation", card6.cvdConfirmation)
        put("scanner.invVsFlowBias", card8.invVsFlowBias)
        put("scanner.crowdingSide", card8.crowdingSide)
        put("scanner.exitClassification", card6.exitClassification.classification)
    }

    fun toBooleanMap(): Map<String, Boolean> = buildMap {
        put("scanner.isAPlusLongSignal", isAPlusLong)
        put("scanner.isAPlusShortSignal", isAPlusShort)
        put("scanner.isNearEarlyBull", isNearEarlyBull)
        put("scanner.isChoppy", isChoppy)
        put("scanner.valtIsDeadMarket", valt.isDeadMarket)
        put("scanner.valtIsHighIntensity", valt.isHighIntensity)
        put("scanner.isLeveragedStandoff", card8.isLeveragedStandoff)
        put("scanner.passesFilter", card6.passesFilter)
        put("scanner.exitIsApplicable", card6.exitClassification.isApplicable)
        put("scanner.flag.LONG_TRAP", WarningFlag.LONG_TRAP in warningFlags)
        put("scanner.flag.SQUEEZE_RISK", WarningFlag.SQUEEZE_RISK in warningFlags)
        put("scanner.flag.LOW_TRADEABILITY", WarningFlag.LOW_TRADEABILITY in warningFlags)
        put("scanner.derived.SHORT_TRAP", card8.consensusState == "SHORT TRAP" || card7.activeRegime == "SHORT TRAP")
    }
}
