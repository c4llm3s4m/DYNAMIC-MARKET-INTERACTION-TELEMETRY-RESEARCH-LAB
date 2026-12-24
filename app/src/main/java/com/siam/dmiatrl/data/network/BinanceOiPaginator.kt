package com.siam.dmiatrl.data.network

import com.siam.dmiatrl.data.model.OiSample

data class OiPaginationResult(
    val samples: List<OiSample>,
    val pagesFetched: Int,
    val predates30dRetention: Boolean,
    val hitRetentionBoundary: Boolean
)

/**
 * Pure, testable paginator for Binance `/futures/data/openInterestHist`.
 *
 * Walks backwards using inclusive `endTime = oldestSeen - 1` up to the 30-day retention
 * cutoff (`nowMs - 30d`). Never issues requests strictly before the cutoff and never
 * fabricates or interpolates missing OI samples.
 */
object BinanceOiPaginator {

    const val DEFAULT_MAX_PAGES = 4

    suspend fun fetchBackwardToTarget(
        oldestNeededMs: Long,
        initialEndTimeMs: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
        maxPages: Int = DEFAULT_MAX_PAGES,
        fetchPage: suspend (limit: Int, endTimeMs: Long?) -> List<OiSample>
    ): OiPaginationResult {
        val cutoffMs = OiSample.retentionCutoffMs(nowMs)
        val predatesRetention = oldestNeededMs > 0L && oldestNeededMs < cutoffMs
        val stopTargetMs = maxOf(oldestNeededMs, cutoffMs)
        val safeMaxPages = maxPages.coerceIn(1, 10)

        val collected = sortedMapOf<Long, OiSample>()
        var nextEndTimeMs: Long? = initialEndTimeMs
        var pagesFetched = 0
        var hitBoundary = false

        while (pagesFetched < safeMaxPages) {
            if (nextEndTimeMs != null && nextEndTimeMs < cutoffMs) {
                hitBoundary = true
                break
            }

            val page = fetchPage(OiSample.MAX_PAGE_LIMIT, nextEndTimeMs)
                .filter { it.isValid() }
                .sortedBy { it.timestampMs }
            pagesFetched++

            if (page.isEmpty()) {
                hitBoundary = true
                break
            }

            val oldestInPage = page.first().timestampMs
            for (sample in page) {
                if (sample.timestampMs >= cutoffMs) {
                    collected[sample.timestampMs] = sample
                }
            }

            // Reached or passed the target timestamp / 30d retention boundary
            if (oldestInPage <= stopTargetMs) {
                if (oldestInPage <= cutoffMs) hitBoundary = true
                break
            }

            // Guard against non-advancing exchange responses
            if (nextEndTimeMs != null && oldestInPage > nextEndTimeMs) {
                hitBoundary = true
                break
            }

            // Stop early if exchange returned fewer than a full page (no older history exists)
            if (page.size < OiSample.MAX_PAGE_LIMIT) {
                hitBoundary = true
                break
            }

            val candidateEnd = oldestInPage - 1L
            if (candidateEnd < cutoffMs) {
                hitBoundary = true
                break
            }
            nextEndTimeMs = candidateEnd
        }

        return OiPaginationResult(
            samples = collected.values.toList(),
            pagesFetched = pagesFetched,
            predates30dRetention = predatesRetention,
            hitRetentionBoundary = hitBoundary
        )
    }
}
