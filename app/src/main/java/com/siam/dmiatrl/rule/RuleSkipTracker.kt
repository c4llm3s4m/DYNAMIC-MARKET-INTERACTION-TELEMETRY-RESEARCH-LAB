package com.siam.dmiatrl.rule

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class RuleSkipReason(val label: String) {
    DISABLED("Disabled"),
    SYMBOL_MISMATCH("Symbol mismatch"),
    TIMEFRAME_MISMATCH("TF mismatch"),
    MISSING_REQUIRED_FIELD("Missing field"),
    CONDITIONS_NOT_MET("Not met"),
    COOLDOWN_ACTIVE("Cooldown"),
    COLLECTOR_LIMIT_REACHED("Collector limit")
}

data class RuleSkipSnapshot(
    val ruleId: String,
    val counts: Map<RuleSkipReason, Long> = emptyMap(),
    val lastMissingField: String? = null,
    val lastReason: RuleSkipReason? = null,
    val lastAtMs: Long = 0L
) {
    val totalSkips: Long get() = counts.values.sum()

    fun countOf(reason: RuleSkipReason): Long = counts[reason] ?: 0L

    fun compactSummary(): String {
        if (counts.isEmpty()) return "No skips"
        val parts = ArrayList<String>(4)
        for (r in RuleSkipReason.entries) {
            val c = counts[r] ?: continue
            if (c > 0L) parts.add("${r.label}:$c")
        }
        val base = parts.joinToString(" · ")
        return if (!lastMissingField.isNullOrBlank()) "$base (last: $lastMissingField)" else base
    }
}

/**
 * Pure-Kotlin, thread-safe in-memory tracker recording why rules did not fire on scan ticks.
 * Zero `android.*` dependencies — directly unit-testable on the JVM.
 */
class RuleSkipTracker {

    private class MutableBucket {
        val counts = ConcurrentHashMap<RuleSkipReason, AtomicLong>()
        @Volatile var lastMissingField: String? = null
        @Volatile var lastReason: RuleSkipReason? = null
        @Volatile var lastAtMs: Long = 0L
    }

    private val buckets = ConcurrentHashMap<String, MutableBucket>()

    fun record(
        ruleId: String,
        reason: RuleSkipReason,
        missingField: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (ruleId.isBlank()) return
        val b = buckets.getOrPut(ruleId) { MutableBucket() }
        b.counts.getOrPut(reason) { AtomicLong(0L) }.incrementAndGet()
        b.lastReason = reason
        b.lastAtMs = nowMs
        if (reason == RuleSkipReason.MISSING_REQUIRED_FIELD && !missingField.isNullOrBlank()) {
            b.lastMissingField = missingField
        }
    }

    fun snapshot(ruleId: String): RuleSkipSnapshot {
        val b = buckets[ruleId] ?: return RuleSkipSnapshot(ruleId)
        val map = LinkedHashMap<RuleSkipReason, Long>()
        for ((k, v) in b.counts) {
            val n = v.get()
            if (n > 0L) map[k] = n
        }
        return RuleSkipSnapshot(
            ruleId = ruleId,
            counts = map,
            lastMissingField = b.lastMissingField,
            lastReason = b.lastReason,
            lastAtMs = b.lastAtMs
        )
    }

    fun allSnapshots(): Map<String, RuleSkipSnapshot> {
        val out = LinkedHashMap<String, RuleSkipSnapshot>(buckets.size)
        for (id in buckets.keys) {
            out[id] = snapshot(id)
        }
        return out
    }

    fun reset(ruleId: String) {
        buckets.remove(ruleId)
    }

    fun clear() {
        buckets.clear()
    }
}
