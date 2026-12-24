package com.siam.dmiatrl.research

import com.siam.dmiatrl.chart.selection.ChartSelection

/**
 * Part 2 integration boundaries ONLY.
 *
 * No telemetry retrieval, research rules, S/R discovery, ML, or outcome logic
 * is implemented in Part 1. Future modules will bind against [ChartSelection]
 * through these interfaces.
 */

interface TelemetryContextProvider {
    suspend fun fetchTelemetryAt(selection: ChartSelection): TelemetryLookupPlaceholder
}

interface ResearchRuleAnchor {
    suspend fun createRuleDraftFrom(selection: ChartSelection): String
}

interface SrInteractionProbe {
    suspend fun inspectInteraction(selection: ChartSelection): SrProbePlaceholder
}

interface DirectionalOutcomeQuery {
    suspend fun compareOutcomes(selection: ChartSelection): OutcomeComparisonPlaceholder
}

data class TelemetryLookupPlaceholder(
    val symbol: String,
    val timeframeApi: String,
    val anchorTimestampMs: Long,
    val available: Boolean = false
)

data class SrProbePlaceholder(
    val anchorPrice: Double?,
    val available: Boolean = false
)

data class OutcomeComparisonPlaceholder(
    val sampleCount: Int = 0,
    val available: Boolean = false
)
