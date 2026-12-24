package com.siam.dmiatrl.data.model

import java.util.TreeMap

/**
 * Pure, deterministic candle merging and gap-detection engine.
 *
 * Guarantees:
 * - Strictly ascending unique `openTimeMs` ordering.
 * - Strict separation between closed candles and the single forming candle.
 * - Explicit gap reporting with zero silent interpolation.
 * - Bounded in-memory closed candle window (`maxClosedBars`).
 */
object CandleWindowMerger {

    const val DEFAULT_MAX_CLOSED_BARS = 1_500
    const val CLOSE_SAFETY_BUFFER_MS = 2_000L

    data class MergeResult(
        val closedCandles: List<Candle>,
        val formingCandle: Candle?,
        val gaps: List<GapRange>,
        val trimmedNewest: Boolean,
        val trimmedOldest: Boolean
    )

    fun merge(
        existingClosed: List<Candle>,
        existingForming: Candle?,
        incoming: List<Candle>,
        timeframe: Timeframe,
        maxClosedBars: Int = DEFAULT_MAX_CLOSED_BARS,
        keepNewestOnTrim: Boolean = true
    ): MergeResult {
        val safeMax = maxClosedBars.coerceAtLeast(10)
        val map = TreeMap<Long, Candle>()

        for (c in existingClosed) {
            if (c.isValid() && c.isClosed) {
                map[c.openTimeMs] = c
            }
        }

        var forming: Candle? = existingForming?.takeIf { it.isValid() && !it.isClosed }

        for (c in incoming) {
            if (!c.isValid()) continue
            if (c.isClosed) {
                map[c.openTimeMs] = c
                if (forming != null && forming.openTimeMs <= c.openTimeMs) {
                    forming = null
                }
            } else {
                // Only keep a forming candle if we do not already have a confirmed closed bar at/after it
                val existingClosedAtOrNewer = map.ceilingKey(c.openTimeMs) != null
                if (!existingClosedAtOrNewer) {
                    if (forming == null || c.openTimeMs >= forming.openTimeMs) {
                        forming = c
                    }
                }
            }
        }

        // If somehow a forming candle is older than the latest closed bar, drop it.
        if (forming != null && map.isNotEmpty() && forming.openTimeMs <= map.lastKey()) {
            forming = null
        }

        var closed = map.values.toList()
        var trimmedOldest = false
        var trimmedNewest = false

        if (closed.size > safeMax) {
            if (keepNewestOnTrim) {
                closed = closed.subList(closed.size - safeMax, closed.size).toList()
                trimmedOldest = true
            } else {
                closed = closed.subList(0, safeMax).toList()
                trimmedNewest = true
                forming = null
            }
        }

        val gaps = detectGaps(closed, forming, timeframe)
        return MergeResult(
            closedCandles = closed,
            formingCandle = forming,
            gaps = gaps,
            trimmedNewest = trimmedNewest,
            trimmedOldest = trimmedOldest
        )
    }

    /**
     * Applies a single live WebSocket candle update in O(1) for the common open-bar case,
     * falling back to a full merge only when a candle transitions from forming to closed
     * or arrives out of sequence.
     */
    fun applyLiveUpdate(
        current: MarketWindowState,
        incoming: Candle,
        maxClosedBars: Int = DEFAULT_MAX_CLOSED_BARS
    ): MarketWindowState {
        if (!incoming.isValid()) return current

        val existingForming = current.formingCandle
        val lastClosed = current.closedCandles.lastOrNull()

        // Fast path: in-place update of the currently forming candle
        if (!incoming.isClosed &&
            existingForming != null &&
            incoming.openTimeMs == existingForming.openTimeMs
        ) {
            return current.copy(
                formingCandle = incoming,
                revision = current.revision + 1L
            )
        }

        // Fast path: new forming candle immediately following the last closed candle
        if (!incoming.isClosed &&
            existingForming == null &&
            lastClosed != null &&
            incoming.openTimeMs == lastClosed.openTimeMs + current.timeframe.durationMs
        ) {
            return current.copy(
                formingCandle = incoming,
                revision = current.revision + 1L
            )
        }

        // Slow path: bar closed, gap occurred, or out-of-order candle arrived
        val merged = merge(
            existingClosed = current.closedCandles,
            existingForming = current.formingCandle,
            incoming = listOf(incoming),
            timeframe = current.timeframe,
            maxClosedBars = maxClosedBars,
            keepNewestOnTrim = true
        )
        return current.copy(
            closedCandles = merged.closedCandles,
            formingCandle = merged.formingCandle,
            gaps = merged.gaps,
            revision = current.revision + 1L
        )
    }

    /**
     * Detects missing candle intervals strictly without interpolating any data.
     * Allows minor timestamp jitter tolerance (1s) for exchange alignment.
     */
    fun detectGaps(
        closedCandles: List<Candle>,
        formingCandle: Candle?,
        timeframe: Timeframe
    ): List<GapRange> {
        val expectedStep = timeframe.durationMs
        if (expectedStep <= 0L) return emptyList()
        val toleranceMs = 1_000L
        val gaps = mutableListOf<GapRange>()

        for (i in 1 until closedCandles.size) {
            val prev = closedCandles[i - 1].openTimeMs
            val curr = closedCandles[i].openTimeMs
            val delta = curr - prev
            if (delta > expectedStep + toleranceMs) {
                val missing = ((delta / expectedStep) - 1L).coerceAtLeast(1L).toInt()
                gaps.add(GapRange(afterOpenTimeMs = prev, beforeOpenTimeMs = curr, missingBars = missing))
            }
        }

        val lastClosed = closedCandles.lastOrNull()
        if (lastClosed != null && formingCandle != null) {
            val delta = formingCandle.openTimeMs - lastClosed.openTimeMs
            if (delta > expectedStep + toleranceMs) {
                val missing = ((delta / expectedStep) - 1L).coerceAtLeast(1L).toInt()
                gaps.add(
                    GapRange(
                        afterOpenTimeMs = lastClosed.openTimeMs,
                        beforeOpenTimeMs = formingCandle.openTimeMs,
                        missingBars = missing
                    )
                )
            }
        }

        return gaps
    }
}
