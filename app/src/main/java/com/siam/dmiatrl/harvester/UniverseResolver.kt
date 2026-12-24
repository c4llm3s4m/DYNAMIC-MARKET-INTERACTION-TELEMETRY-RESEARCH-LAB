package com.siam.dmiatrl.harvester

import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.Ticker24hSample
import kotlinx.serialization.Serializable

@Serializable
enum class UniverseMode(val label: String, val shortLabel: String) {
    CHART_ONLY("Chart Only", "CHART ONLY"),
    CUSTOM_SYMBOLS("Custom / Pinned", "CUSTOM"),
    TOP_20_VOLUME("Top 20 Volume", "TOP 20 VOL"),
    TOP_20_GAINERS("Top 20 Gainers", "TOP 20 GAIN"),
    TOP_20_MOVERS("Top 20 Movers", "TOP 20 MOV")
}

/**
 * Pure-Kotlin universe resolver selecting bounded off-chart `(symbol, timeframe)` pairs.
 *
 * Guarantees:
 * - Filters strictly to `TRADING` USDT perpetuals when `tradableUsdtPerps` is provided.
 * - Always pins symbols with `PENDING` outcomes or active post-trigger collectors even
 *   if they fall out of the Top 20 ranking.
 * - Skips duplicates with the currently open `(chartSymbol, chartTf)` pair (already fed
 *   by the live 3s WebSocket stream).
 */
object UniverseResolver {

    const val TOP_N = 20
    const val MAX_OFF_CHART_PAIRS = 30

    fun resolveSymbols(
        mode: UniverseMode,
        tickers: List<Ticker24hSample>,
        tradableUsdtPerps: Set<String>,
        customSymbols: List<String> = emptyList(),
        pinnedActiveSymbols: Set<String> = emptySet(),
        limit: Int = TOP_N
    ): List<String> {
        val allowed: (String) -> Boolean = { sym ->
            tradableUsdtPerps.isEmpty() || sym in tradableUsdtPerps
        }
        val cleanPinned = pinnedActiveSymbols
            .map { it.trim().uppercase() }
            .filter { it.isNotEmpty() }
            .toCollection(LinkedHashSet())

        val ranked: List<String> = when (mode) {
            UniverseMode.CHART_ONLY -> emptyList()
            UniverseMode.CUSTOM_SYMBOLS -> customSymbols
                .map { it.trim().uppercase() }
                .filter { it.isNotEmpty() && allowed(it) }
                .distinct()
                .take(limit)
            UniverseMode.TOP_20_VOLUME -> tickers
                .filter { allowed(it.symbol.uppercase()) }
                .sortedByDescending { it.quoteVolumeUsd }
                .map { it.symbol.uppercase() }
                .distinct()
                .take(limit)
            UniverseMode.TOP_20_GAINERS -> tickers
                .filter { allowed(it.symbol.uppercase()) }
                .sortedByDescending { it.priceChangePercent }
                .map { it.symbol.uppercase() }
                .distinct()
                .take(limit)
            UniverseMode.TOP_20_MOVERS -> tickers
                .filter { allowed(it.symbol.uppercase()) }
                .sortedByDescending { kotlin.math.abs(it.priceChangePercent) }
                .map { it.symbol.uppercase() }
                .distinct()
                .take(limit)
        }

        // Pinned symbols (PENDING outcomes / active collectors) ALWAYS stay in front.
        val merged = LinkedHashSet<String>()
        merged.addAll(cleanPinned)
        merged.addAll(ranked)
        return merged.toList()
    }

    /**
     * Builds deduplicated off-chart `(symbol, timeframe)` pairs excluding the active chart pair
     * and keeping the total bounded to [maxPairs].
     */
    fun buildOffChartPairs(
        universeSymbols: List<String>,
        activeTimeframes: Set<Timeframe>,
        chartSymbol: String,
        chartTf: Timeframe,
        pinnedPairs: Set<Pair<String, Timeframe>> = emptySet(),
        maxPairs: Int = MAX_OFF_CHART_PAIRS
    ): List<Pair<String, Timeframe>> {
        val chartKey = chartSymbol.trim().uppercase() to chartTf
        val out = LinkedHashSet<Pair<String, Timeframe>>()

        // Pinned (symbol, tf) pairs first so PENDING outcomes always finish cleanly.
        for (p in pinnedPairs) {
            val norm = p.first.trim().uppercase() to p.second
            if (norm.first.isNotEmpty() && norm != chartKey) {
                out.add(norm)
                if (out.size >= maxPairs) return out.toList()
            }
        }

        for (sym in universeSymbols) {
            val clean = sym.trim().uppercase()
            if (clean.isEmpty()) continue
            for (tf in activeTimeframes) {
                val pair = clean to tf
                if (pair != chartKey) {
                    out.add(pair)
                    if (out.size >= maxPairs) return out.toList()
                }
            }
        }
        return out.toList()
    }
}
