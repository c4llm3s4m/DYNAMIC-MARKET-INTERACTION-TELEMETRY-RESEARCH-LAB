package com.siam.dmiatrl

import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.BinanceParsers
import com.siam.dmiatrl.data.network.Ticker24hSample
import com.siam.dmiatrl.harvester.MultiTimeframeScheduler
import com.siam.dmiatrl.harvester.ScanCycleCache
import com.siam.dmiatrl.harvester.UniverseMode
import com.siam.dmiatrl.harvester.UniverseResolver
import com.siam.dmiatrl.rule.ResearchRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests covering UniverseResolver, MultiTimeframeScheduler, wildcard hygiene,
 * ScanCycleCache (1m -> 5m clamping & reuse), and 24h ticker parsing.
 */
class UniverseScannerTest {

    @Test
    fun universeResolverRanksTradingUsdtPerpsPinsPendingAndDedupsChartPair() {
        val tickers = listOf(
            Ticker24hSample("BTCUSDT", 5_000_000_000.0, 2.5, 90_000.0),
            Ticker24hSample("ETHUSDT", 3_000_000_000.0, -4.0, 3_000.0),
            Ticker24hSample("SOLUSDT", 1_500_000_000.0, 11.2, 210.0),
            Ticker24hSample("DELISTEDUSDT", 9_999_999_999.0, 99.0, 1.0),
            Ticker24hSample("4USDT", 20_000_000.0, 0.5, 0.0089)
        )
        val tradable = setOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "4USDT")

        // Top gainers filters out DELISTEDUSDT and ALWAYS pins PENDING symbol 4USDT even if outside top N
        val gainers = UniverseResolver.resolveSymbols(
            mode = UniverseMode.TOP_20_GAINERS,
            tickers = tickers,
            tradableUsdtPerps = tradable,
            pinnedActiveSymbols = setOf("4USDT"),
            limit = 2
        )
        assertEquals(listOf("4USDT", "SOLUSDT", "BTCUSDT"), gainers)
        assertFalse(gainers.contains("DELISTEDUSDT"))

        // Top movers ranks by abs(priceChangePercent)
        val movers = UniverseResolver.resolveSymbols(
            mode = UniverseMode.TOP_20_MOVERS,
            tickers = tickers,
            tradableUsdtPerps = tradable,
            limit = 2
        )
        assertEquals(listOf("SOLUSDT", "ETHUSDT"), movers)

        // Chart Only yields empty off-chart list unless pinned
        assertTrue(
            UniverseResolver.resolveSymbols(
                mode = UniverseMode.CHART_ONLY,
                tickers = tickers,
                tradableUsdtPerps = tradable
            ).isEmpty()
        )

        // Excludes open (chartSymbol, chartTf) pair from off-chart REST queue
        val pairs = UniverseResolver.buildOffChartPairs(
            universeSymbols = listOf("BTCUSDT", "ETHUSDT", "SOLUSDT"),
            activeTimeframes = setOf(Timeframe.M5, Timeframe.M15),
            chartSymbol = "BTCUSDT",
            chartTf = Timeframe.M5,
            maxPairs = 30
        )
        assertFalse(pairs.contains("BTCUSDT" to Timeframe.M5))
        assertTrue(pairs.contains("BTCUSDT" to Timeframe.M15))
        assertTrue(pairs.contains("ETHUSDT" to Timeframe.M5))
    }

    @Test
    fun multiTimeframeSchedulerUnionsActiveTfsAndEnforcesWildcardHygiene() {
        val r5m = ResearchRule(name = "5m rule", enabled = true, timeframeScope = Timeframe.M5)
        val r1h = ResearchRule(name = "1h rule", enabled = true, timeframeScope = Timeframe.H1)
        val rOff = ResearchRule(name = "off rule", enabled = false, timeframeScope = Timeframe.H4)
        val rWild = ResearchRule(name = "wildcard", enabled = true, timeframeScope = null)

        val active = MultiTimeframeScheduler.computeActiveTimeframes(
            chartTf = Timeframe.M15,
            enabledRules = listOf(r5m, r1h, rOff, rWild),
            pendingOutcomeTfs = setOf(Timeframe.M30),
            runningHarvestTfs = setOf(Timeframe.D1)
        )
        assertEquals(
            setOf(Timeframe.M15, Timeframe.M5, Timeframe.H1, Timeframe.M30, Timeframe.D1),
            active
        )
        assertFalse(active.contains(Timeframe.H4))

        // Wildcard (null TF) evaluates ONLY against chartTf
        assertTrue(MultiTimeframeScheduler.shouldEvaluateRuleOnTimeframe(rWild, Timeframe.M15, Timeframe.M15))
        assertFalse(MultiTimeframeScheduler.shouldEvaluateRuleOnTimeframe(rWild, Timeframe.M5, Timeframe.M15))
        assertFalse(MultiTimeframeScheduler.shouldEvaluateRuleOnTimeframe(rWild, Timeframe.H1, Timeframe.M15))

        // Explicit TF rule matches ONLY its own TF
        assertTrue(MultiTimeframeScheduler.shouldEvaluateRuleOnTimeframe(r5m, Timeframe.M5, Timeframe.M15))
        assertFalse(MultiTimeframeScheduler.shouldEvaluateRuleOnTimeframe(r5m, Timeframe.M15, Timeframe.M15))

        // Per-TF minimum refresh intervals
        assertEquals(45_000L, MultiTimeframeScheduler.minRefreshIntervalMs(Timeframe.M1))
        assertEquals(45_000L, MultiTimeframeScheduler.minRefreshIntervalMs(Timeframe.M5))
        assertEquals(90_000L, MultiTimeframeScheduler.minRefreshIntervalMs(Timeframe.M15))
        assertEquals(150_000L, MultiTimeframeScheduler.minRefreshIntervalMs(Timeframe.M30))
        assertEquals(180_000L, MultiTimeframeScheduler.minRefreshIntervalMs(Timeframe.H1))
        assertEquals(300_000L, MultiTimeframeScheduler.minRefreshIntervalMs(Timeframe.H4))
        assertEquals(300_000L, MultiTimeframeScheduler.minRefreshIntervalMs(Timeframe.D1))
    }

    @Test
    fun scanCycleCacheClamps1mTo5mAndReusesResponsesWithinCycle() = runBlocking {
        val cache = ScanCycleCache()
        assertEquals("5m", cache.normalizePeriod(Timeframe.M1))
        assertEquals("5m", cache.normalizePeriod(Timeframe.M5))
        assertEquals("15m", cache.normalizePeriod(Timeframe.M15))

        var fetchCount = 0
        val sampleBundle = ScanCycleCache.FuturesDataBundle(
            oiHist = emptyList(),
            topPositions = emptyList(),
            globalLongShort = emptyList(),
            takerBuySellRatio = 1.15,
            topAccountRatio = 1.4
        )
        val first = cache.getOrFetchFuturesData("BTCUSDT", Timeframe.M1) { period ->
            assertEquals("5m", period)
            fetchCount++
            sampleBundle
        }
        val second = cache.getOrFetchFuturesData("BTCUSDT", Timeframe.M5) {
            fetchCount++
            sampleBundle
        }
        assertEquals(1, fetchCount)
        assertEquals(1, cache.futuresHits)
        assertEquals(first.takerBuySellRatio, second.takerBuySellRatio)

        var premCalls = 0
        cache.getOrFetchPremium("BTCUSDT") { premCalls++; null }
        cache.getOrFetchPremium("btcusdt") { premCalls++; null }
        assertEquals(1, premCalls)
        assertEquals(1, cache.premiumHits)
    }

    @Test
    fun ticker24hParserSkipsMalformedEntries() {
        val json = """
            [
              {"symbol": "BTCUSDT", "quoteVolume": "12345.6", "priceChangePercent": "3.21", "lastPrice": "90000.5"},
              {"symbol": "", "quoteVolume": "100"},
              {"symbol": "BADNUM", "quoteVolume": "NaN", "priceChangePercent": "Infinity", "lastPrice": "0"}
            ]
        """.trimIndent()
        val parsed = BinanceParsers.parse24hTickers(json)
        assertEquals(2, parsed.size)
        assertEquals("BTCUSDT", parsed[0].symbol)
        assertEquals(3.21, parsed[0].priceChangePercent, 1e-9)
        assertEquals(0.0, parsed[1].quoteVolumeUsd, 1e-9)
        assertEquals(0.0, parsed[1].priceChangePercent, 1e-9)
    }
}
