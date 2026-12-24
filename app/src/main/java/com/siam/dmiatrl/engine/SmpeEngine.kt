package com.siam.dmiatrl.engine

import com.siam.dmiatrl.data.model.OiSample
import com.siam.dmiatrl.data.network.RatioSample
import kotlin.math.abs

/**
 * Card 3 — Smart Money Positioning Engine (SMPE).
 * Pure, deterministic, fully driven by [SmpeConfig].
 */
object SmpeEngine {

    fun evaluate(
        topPositions: List<RatioSample>,
        oiHist: List<OiSample>,
        currentPrice: Double,
        config: SmpeConfig = SmpeConfig()
    ): Card3SmpeState {
        val latestTop = topPositions.lastOrNull() ?: return Card3SmpeState(available = false)
        val latestOi = oiHist.lastOrNull() ?: return Card3SmpeState(available = false)
        if (currentPrice <= 0.0 || !currentPrice.isFinite()) return Card3SmpeState(available = false)

        val longPct = latestTop.longAccount.coerceIn(0.0, 1.0)
        val shortPct = latestTop.shortAccount.coerceIn(0.0, 1.0)
        val totalNotionalOi = if (latestOi.openInterestValueUsd > 0.0) {
            latestOi.openInterestValueUsd
        } else {
            latestOi.openInterestContracts * currentPrice
        }
        val longCap = totalNotionalOi * longPct
        val shortCap = totalNotionalOi * shortPct
        val capRatio = if (shortCap > 0.0) longCap / shortCap else 0.0
        val netInv = longCap - shortCap

        // Find baseline: last sample with different positioning, else earliest available sample.
        val sortedTop = topPositions.sortedBy { it.timestampMs }
        val baselineTop = sortedTop.dropLast(1).lastOrNull {
            it.longAccount != latestTop.longAccount || it.shortAccount != latestTop.shortAccount
        } ?: sortedTop.firstOrNull() ?: latestTop

        val baselineOi = oiHist.minByOrNull { abs(it.timestampMs - baselineTop.timestampMs) } ?: latestOi
        val baselineTotalNotional = if (baselineOi.openInterestValueUsd > 0.0) {
            baselineOi.openInterestValueUsd
        } else {
            baselineOi.openInterestContracts * currentPrice
        }
        val baselineLongCap = baselineTotalNotional * baselineTop.longAccount.coerceIn(0.0, 1.0)
        val baselineShortCap = baselineTotalNotional * baselineTop.shortAccount.coerceIn(0.0, 1.0)

        val longDeltaPct = if (baselineLongCap > 0.0) ((longCap - baselineLongCap) / baselineLongCap) * 100.0 else 0.0
        val shortDeltaPct = if (baselineShortCap > 0.0) ((shortCap - baselineShortCap) / baselineShortCap) * 100.0 else 0.0
        val invMomentum = longDeltaPct - shortDeltaPct
        val posSpread = (longPct * 100.0) - (shortPct * 100.0)
        val smpePriceDeltaPct = 0.0 // updated cleanly when historical price aligned at baseline timestamp

        val dominance = when {
            capRatio < config.domBearMax -> "BEAR DOMINANCE"
            capRatio <= config.domBalancedMax -> "BALANCED"
            capRatio <= config.domBullMax -> "BULL DOMINANCE"
            capRatio <= config.domStrongBullMax -> "STRONG BULL DOMINANCE"
            capRatio <= config.domSponsoredMax -> "SPONSORED RALLY"
            else -> "EXTREME SPONSORSHIP"
        }

        val regime = when {
            longDeltaPct >= config.regSponsoredLongDeltaMin &&
                shortDeltaPct <= config.regSponsoredShortDeltaMax &&
                smpePriceDeltaPct > config.regSponsoredPriceMin -> "SPONSORED_RALLY"
            longDeltaPct >= config.regAccumLongDeltaMin &&
                smpePriceDeltaPct in config.regAccumPriceMin..config.regAccumPriceMax -> "ACCUMULATION"
            longDeltaPct <= config.regAbandonLongDeltaMax &&
                (shortDeltaPct >= config.regAbandonShortDeltaMin || smpePriceDeltaPct < config.regAbandonPriceMax) -> "ABANDONMENT"
            longDeltaPct <= config.regDistLongDeltaMax &&
                smpePriceDeltaPct in config.regDistPriceMin..config.regDistPriceMax -> "DISTRIBUTION"
            else -> "NEUTRAL"
        }

        return Card3SmpeState(
            available = true,
            longAccountPct = longPct,
            shortAccountPct = shortPct,
            totalNotionalOi = totalNotionalOi,
            longCapital = longCap,
            shortCapital = shortCap,
            capitalRatio = capRatio,
            netInventory = netInv,
            longCapitalDeltaPct = longDeltaPct,
            shortCapitalDeltaPct = shortDeltaPct,
            inventoryMomentum = invMomentum,
            positioningSpread = posSpread,
            smpePriceDeltaPct = smpePriceDeltaPct,
            dominanceLabel = dominance,
            regimeLabel = regime
        )
    }
}
