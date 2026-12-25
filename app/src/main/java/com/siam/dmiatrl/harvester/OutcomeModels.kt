package com.siam.dmiatrl.harvester

import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.rule.RuleDirection
import kotlinx.serialization.Serializable

@Serializable
enum class OutcomeStatus(val label: String) {
    PENDING("PENDING"),
    RESOLVED("RESOLVED"),
    INTERRUPTED("INTERRUPTED")
}

/**
 * Single point in a forward-outcome trajectory (`t-pre .. t0 .. t+post`).
 * Matches PerpRadarScanner's 10-column timeline fields with strict nullability (`--` on UI).
 * Strictly excludes RAVV (`dmiatrl.ravv.*`).
 */
@Serializable
data class OutcomeScanPoint(
    val outcomeId: String,
    val stepOffset: Int,
    val timestampMs: Long,
    val barOpenTimeMs: Long,
    val isClosed: Boolean,
    val price: Double,
    val structuralScore: Double? = null,
    val tacticalScore: Double? = null,
    val inventoryScore: Double? = null,
    val crowdingRiskScore: Double? = null,
    val tradeabilityScore: Double? = null,
    val oiDeltaPct: Double? = null,
    val flowDeltaPct: Double? = null,
    val confirmedStage: String? = null,
    val oiRegime: String? = null,
    val flowRegime: String? = null,
    val consensusLabel: String? = null,
    val tradeabilityTier: String? = null,
    val exitFlag: String? = null,
    val numericValues: Map<String, Double> = emptyMap()
)

@Serializable
data class TrackedOutcome(
    val outcomeId: String,
    val eventId: String,
    val ruleId: String,
    val ruleRevision: Int,
    val ruleName: String,
    val direction: RuleDirection,
    val symbol: String,
    val timeframe: Timeframe,
    val status: OutcomeStatus,
    val triggeredAtMs: Long,
    val expiresAtMs: Long,
    val resolvedAtMs: Long? = null,
    val trackOutcomeMinutes: Int,
    val entryPrice: Double,
    val currentPrice: Double,
    val exitPrice: Double? = null,
    val rawReturnPct: Double? = null,
    val directionalEdgePct: Double? = null,
    val mfePct: Double? = null,
    val maePct: Double? = null,
    val preCount: Int = 0,
    val postCount: Int = 0,
    val configTag: String = "",
    val missingFields: List<String> = emptyList(),
    val matchedSummary: String = "",
    val scanPoints: List<OutcomeScanPoint> = emptyList()
)

data class OutcomeSummaryStats(
    val trackedCount: Int = 0,
    val pendingCount: Int = 0,
    val resolvedCount: Int = 0,
    val interruptedCount: Int = 0,
    val winRatePct: Double? = null,
    val avgEdgePct: Double? = null
)

/**
 * Pure-Kotlin forward-outcome math.
 * - `BULLISH` edge = `+rawReturnPct`
 * - `BEARISH` edge = `-rawReturnPct`
 * - `NEUTRAL` edge = `null` (strictly excluded from Win Rate & Avg Edge)
 */
object OutcomeMath {

    fun computeRawReturnPct(entryPrice: Double, price: Double): Double? {
        if (!entryPrice.isFinite() || entryPrice <= 0.0 || !price.isFinite() || price <= 0.0) return null
        return ((price - entryPrice) / entryPrice) * 100.0
    }

    fun computeDirectionalEdgePct(direction: RuleDirection, rawReturnPct: Double?): Double? {
        if (rawReturnPct == null || !rawReturnPct.isFinite()) return null
        return when (direction) {
            RuleDirection.BULLISH -> rawReturnPct
            RuleDirection.BEARISH -> -rawReturnPct
            RuleDirection.NEUTRAL -> null
        }
    }

    /**
     * Value tracked for MFE/MAE excursion bounds:
     * - `BULLISH` / `BEARISH`: directional edge (`+raw` / `-raw`).
     * - `NEUTRAL`: raw directional price return (`rawReturnPct`) so price excursions are preserved
     *   while [computeDirectionalEdgePct] remains `null` (excluded from win rate / avg edge).
     */
    fun computeExcursionPct(direction: RuleDirection, rawReturnPct: Double?): Double? {
        if (rawReturnPct == null || !rawReturnPct.isFinite()) return null
        return when (direction) {
            RuleDirection.BULLISH -> rawReturnPct
            RuleDirection.BEARISH -> -rawReturnPct
            RuleDirection.NEUTRAL -> rawReturnPct
        }
    }

    fun updatedMfe(prevMfe: Double?, excursionPct: Double?): Double? {
        if (excursionPct == null || !excursionPct.isFinite()) return prevMfe
        return if (prevMfe == null || !prevMfe.isFinite()) excursionPct else maxOf(prevMfe, excursionPct)
    }

    fun updatedMae(prevMae: Double?, excursionPct: Double?): Double? {
        if (excursionPct == null || !excursionPct.isFinite()) return prevMae
        return if (prevMae == null || !prevMae.isFinite()) excursionPct else minOf(prevMae, excursionPct)
    }

    fun computeSummary(outcomes: List<TrackedOutcome>): OutcomeSummaryStats {
        val pending = outcomes.count { it.status == OutcomeStatus.PENDING }
        val resolved = outcomes.filter { it.status == OutcomeStatus.RESOLVED }
        val interrupted = outcomes.count { it.status == OutcomeStatus.INTERRUPTED }
        // Only directional RESOLVED outcomes (BULLISH / BEARISH) with finite edge count in Win Rate & Avg Edge.
        val directionalEdges = resolved
            .filter { it.direction != RuleDirection.NEUTRAL }
            .mapNotNull { it.directionalEdgePct?.takeIf { e -> e.isFinite() } }
        val winRate = if (directionalEdges.isNotEmpty()) {
            (directionalEdges.count { it > 0.0 }.toDouble() / directionalEdges.size.toDouble()) * 100.0
        } else null
        val avgEdge = if (directionalEdges.isNotEmpty()) directionalEdges.average() else null
        return OutcomeSummaryStats(
            trackedCount = outcomes.size,
            pendingCount = pending,
            resolvedCount = resolved.size,
            interruptedCount = interrupted,
            winRatePct = winRate,
            avgEdgePct = avgEdge
        )
    }
}
