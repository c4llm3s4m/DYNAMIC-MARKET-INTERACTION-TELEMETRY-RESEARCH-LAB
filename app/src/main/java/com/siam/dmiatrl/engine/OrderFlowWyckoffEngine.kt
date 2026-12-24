package com.siam.dmiatrl.engine

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.Timeframe
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Card 7 — Wyckoff Order Flow Engine & Card 9 Session CVD helper.
 * Pure, deterministic, fully driven by [WyckoffConfig].
 */
object OrderFlowWyckoffEngine {

    private val BULL_REGIMES = setOf("SHORT TRAP", "ASK ABSORPTION", "EXPANSIVE BUYING", "THIN-ASK DRIFT")
    private val BEAR_REGIMES = setOf("LONG TRAP", "BID ABSORPTION", "EXPANSIVE SELLING", "THIN-BID DROP")

    fun boundedNetDeltaPct(buyVol: Double, sellVol: Double): Double {
        if (!buyVol.isFinite() || !sellVol.isFinite()) return 0.0
        val total = buyVol + sellVol
        if (total <= 0.0) return 0.0
        return (((buyVol - sellVol) / total) * 100.0).coerceIn(-100.0, 100.0)
    }

    fun buySharePct(deltaPct: Double): Double =
        if (!deltaPct.isFinite()) 50.0 else ((100.0 + deltaPct) / 2.0).coerceIn(0.0, 100.0)

    fun sellSharePct(deltaPct: Double): Double =
        if (!deltaPct.isFinite()) 50.0 else ((100.0 - deltaPct) / 2.0).coerceIn(0.0, 100.0)

    fun evaluate(
        candles: List<Candle>,
        timeframe: Timeframe,
        livePrice: Double,
        config: WyckoffConfig = WyckoffConfig()
    ): Pair<Card7OrderFlowRegimeState, Card9CvdState> {
        if (candles.isEmpty()) {
            return Card7OrderFlowRegimeState(available = false) to Card9CvdState()
        }
        val tf = config.forTimeframe(timeframe)
        val active = candles.last()
        val closed = if (candles.size > 1) candles.dropLast(1) else emptyList()

        val buyVol = active.takerBuyBaseVolume
        val sellVol = active.takerSellBaseVolume
        val totalVol = buyVol + sellVol
        val netDelta = buyVol - sellVol
        val deltaPct = boundedNetDeltaPct(buyVol, sellVol)
        val buyShare = buySharePct(deltaPct)
        val sellShare = sellSharePct(deltaPct)

        val anchorPrice = active.open
        val lastPrice = if (livePrice > 0.0 && livePrice.isFinite()) livePrice else active.close
        val priceDeltaPct = if (anchorPrice > 0.0) ((lastPrice - anchorPrice) / anchorPrice) * 100.0 else 0.0

        val volHist = closed.takeLast(20).map { it.volume }
        val avg20Vol = if (volHist.isNotEmpty()) volHist.average() else max(totalVol, 1.0)
        val effortRatio = if (avg20Vol > 0.0) totalVol / avg20Vol else 1.0

        val normPriceDelta = abs(priceDeltaPct) / tf.scaleFactor.coerceAtLeast(0.01)
        val flowEff = normPriceDelta / max(abs(deltaPct), 1.0)
        val deltaSign = if (netDelta >= 0.0) 1.0 else -1.0
        val dirEff = (priceDeltaPct * deltaSign) / (tf.scaleFactor.coerceAtLeast(0.01) * max(abs(deltaPct), 1.0))

        val activeRegime = classifyRegime(deltaPct, priceDeltaPct, tf)
        val flowEffLabel = when {
            flowEff < config.effAbsorptionMax -> "ABSORPTION"
            flowEff <= config.effNormalMax -> "NORMAL_AUCTION"
            flowEff <= config.effInitiativeMax -> "INITIATIVE_MOVE"
            else -> "LIQUIDITY_VACUUM"
        }
        val effortVsResult = when {
            effortRatio >= config.highEffortRatio && flowEffLabel in setOf("INITIATIVE_MOVE", "LIQUIDITY_VACUUM") ->
                "HIGH EFFORT / EXPANSIVE RESULT (Ratio: ${String.format(java.util.Locale.US, "%.2fx", effortRatio)})"
            effortRatio >= config.highEffortRatio && flowEffLabel == "ABSORPTION" ->
                "HIGH EFFORT / ABSORPTION RESULT"
            else -> "NORMAL EFFORT / AUCTION"
        }

        // Closed-bar history classification (bounded last 50 bars)
        val recentClosed = closed.takeLast(50)
        val histRegimes = ArrayList<String>(recentClosed.size)
        val histDirEff = ArrayList<Double>(recentClosed.size)
        for (c in recentClosed) {
            val dp = boundedNetDeltaPct(c.takerBuyBaseVolume, c.takerSellBaseVolume)
            val pd = if (c.open > 0.0) ((c.close - c.open) / c.open) * 100.0 else 0.0
            val sgn = if (c.volumeDelta >= 0.0) 1.0 else -1.0
            histRegimes.add(classifyRegime(dp, pd, tf))
            histDirEff.add((pd * sgn) / (tf.scaleFactor.coerceAtLeast(0.01) * max(abs(dp), 1.0)))
        }

        val effSlope = if (histDirEff.size >= 4) histDirEff.last() - histDirEff[histDirEff.size - 4] else 0.0
        val volSlope = if (volHist.size >= 4 && avg20Vol > 0.0) (volHist.last() - volHist[volHist.size - 4]) / avg20Vol else 0.0
        val persistenceCount = histRegimes.takeLast(6).count { it == activeRegime }.coerceAtLeast(1)

        val momentumLabel = when {
            persistenceCount >= config.exhaustionPersistenceCount && effSlope < -config.effSlopeThreshold -> "EXHAUSTING ⚠"
            effSlope > config.effSlopeThreshold || (effSlope >= -config.effSlopeThreshold && volSlope > config.volSlopeThreshold) -> "STRENGTHENING ↑"
            effSlope < -config.effSlopeThreshold && volSlope <= 0.0 -> "WEAKENING ↓"
            else -> "STABLE →"
        }

        val dirEffBias = when {
            dirEff > 0.0 && netDelta >= 0.0 -> "BULLISH ALIGNED"
            dirEff > 0.0 && netDelta < 0.0 -> "BEARISH ALIGNED"
            dirEff < 0.0 -> "DIVERGENT / ABSORBED"
            else -> "NEUTRAL"
        }

        val sideAge = computeSideStreak(activeRegime, histRegimes)
        val persistenceLabel = if (sideAge >= config.establishedStreakBars) "ESTABLISHED (${sideAge}w)" else "INITIAL (${sideAge}w)"

        // 20-bar conviction dominance
        var rawW = 0.0
        var absW = 0.0
        var neutralCnt = 0
        for (r in histRegimes.takeLast(20)) {
            val w = when (r) {
                "EXPANSIVE BUYING" -> 3.0
                "THIN-ASK DRIFT" -> 1.0
                "THIN-BID DROP" -> -1.0
                "EXPANSIVE SELLING" -> -3.0
                else -> 0.0
            }
            if (w == 0.0) neutralCnt++
            rawW += w
            absW += abs(w)
        }
        val activeCap = (absW + 0.5 * neutralCnt).coerceAtLeast(1.0)
        val convictionBull = (((rawW / activeCap) + 1.0) / 2.0 * 100.0).roundToInt().coerceIn(0, 100)

        // Strictly closed bar metrics
        val latestClosed = closed.lastOrNull()
        val closedDeltaPct = latestClosed?.let { boundedNetDeltaPct(it.takerBuyBaseVolume, it.takerSellBaseVolume) }
        val closedEffortRatio = if (closed.size >= 2) {
            val prev20 = closed.dropLast(1).takeLast(20)
            val prevAvg = if (prev20.isNotEmpty()) prev20.map { it.volume }.average() else 0.0
            if (prevAvg > 0.0) latestClosed!!.volume / prevAvg else null
        } else null

        // Card 9: Session CVD & bar-delta trend
        var runningCvd = 0.0
        for (c in candles) runningCvd += c.volumeDelta
        val window50 = candles.takeLast(50)
        val firstDelta = window50.firstOrNull()?.volumeDelta ?: 0.0
        val lastDelta = window50.lastOrNull()?.volumeDelta ?: 0.0
        val trend = when {
            lastDelta > firstDelta -> "RISING"
            lastDelta < firstDelta -> "FALLING"
            else -> "FLAT"
        }
        val cvdWindowDelta = window50.sumOf { it.volumeDelta }

        val card7 = Card7OrderFlowRegimeState(
            available = true,
            activeRegime = activeRegime,
            buyVol = buyVol,
            sellVol = sellVol,
            totalVol = totalVol,
            avg20Vol = avg20Vol,
            netDelta = netDelta,
            deltaPct = deltaPct,
            closedDeltaPct = closedDeltaPct,
            buySharePct = buyShare,
            sellSharePct = sellShare,
            priceDeltaPct = priceDeltaPct,
            effortRatio = effortRatio,
            closedEffortRatio = closedEffortRatio,
            flowEfficiency = flowEff,
            flowEffLabel = flowEffLabel,
            directionalEfficiency = dirEff,
            directionalEfficiencyBias = dirEffBias,
            effortVsResult = effortVsResult,
            effSlope = effSlope,
            volSlope = volSlope,
            persistenceCount = persistenceCount,
            currentRegimeAgeBars = sideAge,
            persistenceLabel = persistenceLabel,
            momentumLabel = momentumLabel,
            convictionBullPct = convictionBull
        )
        val card9 = Card9CvdState(
            runningCvdBase = runningCvd,
            cvdWindowDeltaBase = cvdWindowDelta,
            barDeltaFirst = firstDelta,
            barDeltaLast = lastDelta,
            barDeltaTrend = trend
        )
        return card7 to card9
    }

    fun classifyRegime(deltaPct: Double, priceDeltaPct: Double, tf: WyckoffTfThresholds): String = when {
        deltaPct >= tf.trigger && priceDeltaPct <= -tf.absMax -> "LONG TRAP"
        deltaPct <= -tf.trigger && priceDeltaPct >= tf.absMax -> "SHORT TRAP"
        deltaPct >= tf.trigger && priceDeltaPct <= tf.absMax -> "ASK ABSORPTION"
        deltaPct <= -tf.trigger && priceDeltaPct >= -tf.absMax -> "BID ABSORPTION"
        deltaPct >= tf.trigger && priceDeltaPct > tf.absMax -> "EXPANSIVE BUYING"
        deltaPct <= -tf.trigger && priceDeltaPct < -tf.absMax -> "EXPANSIVE SELLING"
        abs(deltaPct) < tf.trigger && priceDeltaPct >= tf.vacMin -> "THIN-ASK DRIFT"
        abs(deltaPct) < tf.trigger && priceDeltaPct <= -tf.vacMin -> "THIN-BID DROP"
        else -> "BALANCED FLOW"
    }

    private fun computeSideStreak(activeRegime: String, histRegimes: List<String>): Int {
        val side = when (activeRegime) {
            in BULL_REGIMES -> BULL_REGIMES
            in BEAR_REGIMES -> BEAR_REGIMES
            else -> return 0
        }
        var count = 0
        for (i in histRegimes.indices.reversed()) {
            if (histRegimes[i] in side) count++ else break
        }
        return count.coerceAtLeast(1)
    }
}
