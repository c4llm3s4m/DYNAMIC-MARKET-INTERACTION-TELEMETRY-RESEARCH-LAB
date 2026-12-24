package com.siam.dmiatrl.engine

import com.siam.dmiatrl.data.model.Timeframe
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * Fully tunable, versioned, JSON-serializable telemetry configuration for **all Cards 1–9 + VALT**.
 *
 * Defaults match PerpRadarScanner V5.1 verbatim (`perpradar_telemetry_reference.md`).
 * Edit values via the in-app **Telemetry Lab** UI (Sliders or raw JSON) — every engine reads
 * exclusively from this object, so modifying thresholds/weights requires zero code changes.
 */
@Serializable
data class TelemetryConfig(
    val configVersion: Int = 1,
    val label: String = "PerpRadar V5.1 Default",
    val smpe: SmpeConfig = SmpeConfig(),
    val oiFlow: OiFlowConfig = OiFlowConfig(),
    val wyckoff: WyckoffConfig = WyckoffConfig(),
    val consensus: ConsensusConfig = ConsensusConfig(),
    val valt: ValtConfig = ValtConfig(),
    val evaluator: EvaluatorConfig = EvaluatorConfig()
) {
    /**
     * Short deterministic hash identifying the exact formula/threshold configuration
     * so observations computed under different configs are never silently mixed.
     */
    fun fingerprint(): String {
        val encoded = codec.encodeToString(this)
        val digest = MessageDigest.getInstance("SHA-256").digest(encoded.toByteArray(Charsets.UTF_8))
        return buildString(12) {
            for (i in 0 until 6) {
                append(((digest[i].toInt() and 0xFF) or 0x100).toString(16).substring(1))
            }
        }
    }

    fun tag(): String = "cfg-${fingerprint()}"

    companion object {
        val DEFAULT = TelemetryConfig()

        val codec = Json {
            prettyPrint = true
            encodeDefaults = true
            ignoreUnknownKeys = false
        }

        val lenientReadCodec = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}

@Serializable
data class SmpeConfig(
    val domBearMax: Double = 0.70,
    val domBalancedMax: Double = 1.30,
    val domBullMax: Double = 3.00,
    val domStrongBullMax: Double = 5.00,
    val domSponsoredMax: Double = 10.00,
    val regSponsoredLongDeltaMin: Double = 0.20,
    val regSponsoredShortDeltaMax: Double = -0.10,
    val regSponsoredPriceMin: Double = 0.10,
    val regAccumLongDeltaMin: Double = 0.20,
    val regAccumPriceMin: Double = -0.25,
    val regAccumPriceMax: Double = 0.75,
    val regAbandonLongDeltaMax: Double = -0.60,
    val regAbandonShortDeltaMin: Double = 0.20,
    val regAbandonPriceMax: Double = -0.20,
    val regDistLongDeltaMax: Double = -0.20,
    val regDistPriceMin: Double = -0.25,
    val regDistPriceMax: Double = 0.50
)

@Serializable
data class OiFlowConfig(
    val minPriceDeltaFilterPct: Double = 0.15,
    val minOiDeltaFilterPct: Double = 0.25,
    val highStrengthOiPct: Double = 1.0,
    val traj20OiThresholdPct: Double = 0.25,
    // Leverage Score weights & cutoffs (Card 4–5 / Card 6)
    val fundTier4Pct: Double = 0.20,
    val fundTier3Pct: Double = 0.10,
    val fundTier2Pct: Double = 0.03,
    val fundTier1Pct: Double = 0.01,
    val basisTier3Pct: Double = 0.30,
    val basisTier2Pct: Double = 0.15,
    val basisTier1Pct: Double = 0.05,
    // Exit Classifier thresholds
    val exitPriceExtreme: Double = 4.5,
    val exitPriceHigh: Double = 2.0,
    val exitPriceMod: Double = 0.8,
    val exitOiExtreme: Double = 5.0,
    val exitOiHigh: Double = 2.5,
    val exitOiMod: Double = 1.2,
    val exitEffortExtreme: Double = 3.0,
    val exitEffortHigh: Double = 1.8,
    val exitEffortMod: Double = 1.3,
    val exitDeltaExtremePct: Double = 14.0,
    val exitDeltaModPct: Double = 7.0,
    val exitCapitulationViolenceMin: Int = 80,
    val exitCascadeViolenceMin: Int = 55,
    val exitCascadeEffortMin: Double = 1.5,
    val exitDeleveragingViolenceMin: Int = 30
)

@Serializable
data class WyckoffTfThresholds(
    val absMax: Double,
    val vacMin: Double,
    val trigger: Double,
    val scaleFactor: Double
)

@Serializable
data class WyckoffConfig(
    val effAbsorptionMax: Double = 0.02,
    val effNormalMax: Double = 0.06,
    val effInitiativeMax: Double = 0.12,
    val highEffortRatio: Double = 1.3,
    val effSlopeThreshold: Double = 0.005,
    val volSlopeThreshold: Double = 0.10,
    val establishedStreakBars: Int = 4,
    val exhaustionPersistenceCount: Int = 6,
    val byTimeframe: Map<String, WyckoffTfThresholds> = mapOf(
        "1m" to WyckoffTfThresholds(0.03, 0.20, 15.0, 1.0),
        "5m" to WyckoffTfThresholds(0.07, 0.45, 14.0, 2.2),
        "15m" to WyckoffTfThresholds(0.12, 0.75, 12.0, 3.8),
        "30m" to WyckoffTfThresholds(0.17, 1.05, 11.0, 5.4),
        "1h" to WyckoffTfThresholds(0.22, 1.50, 10.0, 7.5),
        "4h" to WyckoffTfThresholds(0.45, 3.00, 8.5, 15.0),
        "1d" to WyckoffTfThresholds(1.10, 7.00, 7.0, 36.0)
    )
) {
    fun forTimeframe(tf: Timeframe): WyckoffTfThresholds =
        byTimeframe[tf.apiValue] ?: byTimeframe["5m"] ?: WyckoffTfThresholds(0.07, 0.45, 14.0, 2.2)
}

@Serializable
data class ConsensusConfig(
    val flowDeltaTriggerPct: Double = 3.0,
    val inventoryDeltaTriggerPct: Double = 0.15,
    val standoffDeltaMinPct: Double = 0.50,
    val standoffEffortMin: Double = 1.10,
    // Structural points
    val smpeSponsoredPts: Int = 25,
    val smpeAccumPts: Int = 20,
    val smpeDistPts: Int = -20,
    val smpeAbandonPts: Int = -25,
    val cvdTrendPts: Int = 15,
    // Decay
    val counterFlowDecayPerBar: Int = 3,
    val counterFlowDecayMax: Int = 20,
    // Flow score
    val flowExpansivePts: Int = 25,
    val flowThinPts: Int = 10,
    val flowEffHighCutoff: Double = 0.25,
    val flowEffMidCutoff: Double = 0.12,
    val flowEffLowCutoff: Double = 0.04,
    val flowEffHighPts: Int = 20,
    val flowEffMidPts: Int = 10,
    val dirEffAlignPts: Int = 20,
    val persistencePts: Int = 15,
    val momentumPts: Int = 10,
    // Crowding risk
    val crowdingFund95: Double = 0.20,
    val crowdingFund75: Double = 0.10,
    val crowdingFund50: Double = 0.05,
    val crowdingFund30: Double = 0.03,
    val crowdingFund10: Double = 0.01,
    val crowdingGlobalLsHigh: Double = 1.5,
    val crowdingGlobalLsLow: Double = 0.65,
    // Tradeability V5.1
    val tradeabilityAlignedDeduction: Double = 0.28,
    val tradeabilityUnalignedDeduction: Double = 0.15,
    val structuralFloorDelta: Int = 25,
    val structuralFloorPts: Int = 6,
    // Stage cutoffs
    val earlyBullStructMin: Int = 55,
    val earlyBullTactMin: Int = 55,
    val earlyBullCrowdMax: Int = 40,
    val estBullStructMin: Int = 65,
    val lateBullCrowdMin: Int = 60,
    val exhaustBullCrowdMin: Int = 70
)

@Serializable
enum class ValtMoveMode(val label: String) {
    FULL_CANDLE("Full Candle"),
    BODY_ONLY("Body Only")
}

@Serializable
data class ValtTfSpec(
    val minTargetVolPct: Double,
    val highIntensityPct: Double
)

@Serializable
data class ValtConfig(
    val period: Int = 20,
    val moveMode: ValtMoveMode = ValtMoveMode.FULL_CANDLE,
    val byTimeframe: Map<String, ValtTfSpec> = mapOf(
        "1m" to ValtTfSpec(1.0, 1.5),
        "5m" to ValtTfSpec(1.5, 4.0),
        "15m" to ValtTfSpec(4.0, 7.5),
        "30m" to ValtTfSpec(6.0, 10.5),
        "1h" to ValtTfSpec(8.5, 14.0),
        "4h" to ValtTfSpec(15.0, 25.0),
        "1d" to ValtTfSpec(30.0, 50.0)
    )
) {
    fun forTimeframe(tf: Timeframe): ValtTfSpec =
        byTimeframe[tf.apiValue] ?: byTimeframe["5m"] ?: ValtTfSpec(1.5, 4.0)
}

@Serializable
data class EvaluatorConfig(
    val hysteresisConfirmScans: Int = 2,
    val lowTradeabilityMax: Int = 40,
    val cleanTradeabilityMin: Int = 61,
    val aPlusStructLongMin: Int = 80,
    val aPlusTactLongMin: Int = 70,
    val aPlusInvLongMin: Int = 70,
    val aPlusStructShortMax: Int = 20,
    val aPlusTactShortMax: Int = 30,
    val aPlusInvShortMax: Int = 30,
    val aPlusTradeMin: Int = 70,
    val aPlusCrowdMax: Int = 35,
    val aPlusMinOi20Pct: Double = 1.0,
    val aPlusMinYardstickPct: Double = 0.75,
    val aPlusMaxLatestMovePct: Double = 2.0
)
