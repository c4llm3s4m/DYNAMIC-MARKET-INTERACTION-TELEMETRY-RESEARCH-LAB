package com.siam.dmiatrl.harvester

import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.rule.ResearchRule

/**
 * Pure-Kotlin multi-timeframe scheduler protecting Binance IP weight budgets
 * and enforcing strict wildcard hygiene.
 */
object MultiTimeframeScheduler {

    /**
     * Active scan timeframes =
     * `{ chartTf } ∪ { enabled rule.timeframeScope } ∪ { PENDING outcome TFs } ∪ { running harvest TFs }`.
     */
    fun computeActiveTimeframes(
        chartTf: Timeframe,
        enabledRules: List<ResearchRule>,
        pendingOutcomeTfs: Set<Timeframe>,
        runningHarvestTfs: Set<Timeframe>
    ): Set<Timeframe> {
        val out = LinkedHashSet<Timeframe>()
        out.add(chartTf)
        for (r in enabledRules) {
            if (r.enabled && r.timeframeScope != null) {
                out.add(r.timeframeScope)
            }
        }
        out.addAll(pendingOutcomeTfs)
        out.addAll(runningHarvestTfs)
        return out
    }

    /**
     * Strict wildcard hygiene: rules with `timeframeScope == null` (`All TFs`) evaluate
     * **ONLY** against `chartTf` so they never double-trigger across background timeframes.
     */
    fun shouldEvaluateRuleOnTimeframe(
        rule: ResearchRule,
        tickTf: Timeframe,
        chartTf: Timeframe
    ): Boolean {
        val scope = rule.timeframeScope ?: return tickTf == chartTf
        return scope == tickTf
    }

    /** Per-timeframe minimum background REST refresh interval (protects 2400 weight/min limit). */
    fun minRefreshIntervalMs(timeframe: Timeframe): Long = when (timeframe) {
        Timeframe.M1, Timeframe.M5 -> 45_000L
        Timeframe.M15 -> 90_000L
        Timeframe.M30 -> 150_000L
        Timeframe.H1 -> 180_000L
        Timeframe.H4, Timeframe.D1 -> 300_000L
    }

    fun isDue(
        lastFetchedMs: Long,
        nowMs: Long,
        timeframe: Timeframe
    ): Boolean {
        if (lastFetchedMs <= 0L) return true
        return (nowMs - lastFetchedMs) >= minRefreshIntervalMs(timeframe)
    }
}
