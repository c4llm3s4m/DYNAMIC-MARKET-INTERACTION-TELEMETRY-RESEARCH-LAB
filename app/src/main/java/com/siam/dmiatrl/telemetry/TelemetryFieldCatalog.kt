package com.siam.dmiatrl.telemetry

import com.siam.dmiatrl.telemetry.TelemetryFieldNamespace.RAVV
import com.siam.dmiatrl.telemetry.TelemetryFieldNamespace.RIT
import com.siam.dmiatrl.telemetry.TelemetryFieldNamespace.SCANNER
import com.siam.dmiatrl.telemetry.TelemetryFieldNamespace.TSI
import com.siam.dmiatrl.telemetry.TelemetryFieldTiming.CAPTURE_SNAPSHOT
import com.siam.dmiatrl.telemetry.TelemetryFieldTiming.CLOSED_BAR
import com.siam.dmiatrl.telemetry.TelemetryFieldTiming.INDICATOR_BAR
import com.siam.dmiatrl.telemetry.TelemetryFieldTiming.PASSIVE_CONTEXT
import com.siam.dmiatrl.telemetry.TelemetryFieldType.BOOLEAN
import com.siam.dmiatrl.telemetry.TelemetryFieldType.ENUM
import com.siam.dmiatrl.telemetry.TelemetryFieldType.NUMBER

/**
 * Single source of truth for verified, namespaced telemetry and chart-indicator fields.
 *
 * Column names, types, units, timing classes, and enum literals match
 * `perpradar_telemetry_reference.md` (ML Harvest CSV schema v4, 187 columns).
 *
 * Namespaces prevent round-trip collisions:
 * - `scanner.*`      — PerpRadarScanner ML Harvest CSV v4 & Rule DSL fields
 * - `dmiatrl.ravv.*` — DMIATRL RAVV V1.2 indicator output
 * - `dmiatrl.tsi.*`  — DMIATRL TSI V1 (research-safe path) indicator output
 * - `dmiatrl.rit.*`  — DMIATRL Raw Intensity Tracker (VALT Style) indicator output
 */
object TelemetryFieldCatalog {

    const val SCANNER_METHODOLOGY_V5 = "V5-ClosedBar-Harvest-v1"
    const val RAVV_METHODOLOGY = "RAVV-V1.2"
    const val TSI_METHODOLOGY = "TSI-V1-ResearchSafe"
    const val RIT_METHODOLOGY = "RIT-VALT-V1"

    // Exact enum literals produced by PerpRadarScanner engines (per reference doc Section 1.4 & 2.x)
    val STAGE_LITERALS = listOf(
        "EARLY BULL",
        "ESTABLISHED BULL",
        "LATE-STAGE BULL",
        "BULL EXHAUSTION",
        "DISTRIBUTION",
        "EARLY / ESTABLISHED BEAR",
        "LATE-STAGE BEAR / SQUEEZE RISK",
        "RANGEBOUND / ROTATION"
    )
    val BEAR_SUB_STAGE_LITERALS = listOf("NONE", "EARLY_BEAR", "ESTABLISHED_BEAR")
    val OI_REGIME_LITERALS = listOf("NEW LONGS", "NEW SHORTS", "SHORT EXIT", "LONG EXIT", "NEUTRAL")
    val OI_20B_REGIME_LITERALS = listOf(
        "SHORT COVERING RALLY",
        "NEW LONG EXPANSION",
        "NEW SHORT EXPANSION",
        "LONG LIQUIDATION CASCADE",
        "BALANCED OI TRAJECTORY"
    )
    val FLOW_REGIME_LITERALS = listOf(
        "LONG TRAP",
        "SHORT TRAP",
        "ASK ABSORPTION",
        "BID ABSORPTION",
        "EXPANSIVE BUYING",
        "EXPANSIVE SELLING",
        "THIN-ASK DRIFT",
        "THIN-BID DROP",
        "BALANCED FLOW"
    )
    val CONSENSUS_LITERALS = listOf(
        "SMART MONEY DOMINANCE",
        "LONG TRAP",
        "SHORT TRAP",
        "BULLISH ABSORPTION TRAP",
        "BEARISH DISTRIBUTION WALL",
        "STRONG BULLISH CONTINUATION",
        "STRONG BEARISH CONTINUATION",
        "LONG LIQUIDATION CASCADE",
        "CAPITULATION REVERSAL",
        "SHORT SQUEEZE",
        "DISTRIBUTION",
        "ACCUMULATION",
        "NEUTRAL"
    )
    val INTENT_LITERALS = listOf(
        "INVENTORY TRANSFER",
        "PROFIT TAKING",
        "SHORT COVERING",
        "SHORT SQUEEZE",
        "LONG LIQUIDATION",
        "BULL TRAP FORMING",
        "BEAR TRAP FORMING",
        "INITIATIVE BUYING",
        "INITIATIVE SHORTING",
        "INITIATIVE BUYING (UNCONFIRMED)",
        "INITIATIVE SHORTING (UNCONFIRMED)",
        "NEUTRAL AUCTION"
    )
    val TRADEABILITY_TIER_LITERALS = listOf("PREMIUM", "GOOD", "CHOPPY", "VERY POOR", "DO NOT TOUCH")
    val SMPE_DOMINANCE_LITERALS = listOf(
        "BEAR DOMINANCE",
        "BALANCED",
        "BULL DOMINANCE",
        "STRONG BULL DOMINANCE",
        "SPONSORED RALLY",
        "EXTREME SPONSORSHIP"
    )
    val SMPE_REGIME_LITERALS = listOf("SPONSORED_RALLY", "ACCUMULATION", "ABANDONMENT", "DISTRIBUTION", "NEUTRAL")
    val STRENGTH_LEVEL_LITERALS = listOf("LOW", "MEDIUM", "HIGH")
    val CVD_CONFIRM_LITERALS = listOf("CVD CONFIRMED", "DIVERGENCE", "NEUTRAL")
    val TSI_STATUS_LITERALS = listOf("STRONG EXPANSION", "MODERATE", "NEUTRAL / CHURN", "DEAD / EXHAUSTION", "UNAVAILABLE")
    val RIT_SIGNAL_LITERALS = listOf("SPIKE", "DROP", "SPIKE / DROP", "NORMAL", "N/A")

    val allFields: List<TelemetryFieldDef> = listOf(
        // ==================== SCANNER: CARD 8 CORE SCORES (CAPTURE_SNAPSHOT) ====================
        score("scanner.structuralDirectionScore", "Structural Score", "Card 8 · Scores", "structuralDirectionScore", "V5.1 post-decay structural direction score (0..100)."),
        score("scanner.tacticalDirectionScore", "Tactical Score", "Card 8 · Scores", "tacticalDirectionScore", "Tactical direction score (0..100)."),
        score("scanner.inventoryScore", "Inventory Score", "Card 8 · Scores", "inventoryScore", "Inventory score (0..100)."),
        score("scanner.crowdingRiskScore", "Crowding Risk", "Card 8 · Scores", "crowdingRiskScore", "Crowding risk score (0..100)."),
        score("scanner.tradeabilityScore", "Tradeability Score", "Card 8 · Scores", "tradeabilityScore", "Tradeability score (0..100)."),
        score("scanner.rawStructuralScore", "Raw Structural Score", "Card 8 · Scores", "rawStructuralScore", "Pre-decay structural score (0..100)."),
        score("scanner.rawTacticalScore", "Raw Tactical Score", "Card 8 · Scores", "rawTacticalScore", "Raw tactical score (0..100)."),
        score("scanner.flowScore", "Flow Score", "Card 8 · Scores", "flowScore", "Order flow score (0..100)."),
        score("scanner.totalConfidence", "Total Confidence", "Card 8 · Scores", "totalConfidence", "Consensus confidence score (0..100)."),

        // ==================== SCANNER: CARD 8 & STAGE ENUMS ====================
        enumField("scanner.confirmedStage", "Confirmed Stage", "Card 8 · Regimes", "confirmedStage", STAGE_LITERALS, "Post-hysteresis confirmed stage."),
        enumField("scanner.confirmedBearSubStage", "Bear Sub-Stage", "Card 8 · Regimes", "confirmedBearSubStage", BEAR_SUB_STAGE_LITERALS, "Matches enum .name literals (NONE / EARLY_BEAR / ESTABLISHED_BEAR)."),
        enumField("scanner.consensusState", "Flow Consensus", "Card 8 · Regimes", "consensusState", CONSENSUS_LITERALS, "Card 8 flow consensus classification."),
        enumField("scanner.intentState", "Market Intent", "Card 8 · Regimes", "intentState", INTENT_LITERALS, "Card 8 auction intent classification."),
        enumField("scanner.tradeabilityTier", "Tradeability Tier", "Card 8 · Regimes", "tradeabilityTier", TRADEABILITY_TIER_LITERALS, "Card 8 tradeability tier."),
        enumField("scanner.oiActiveRegime", "OI Active Regime", "Card 6 · OI", "oiActiveRegime", OI_REGIME_LITERALS, "Rolling TF-window OI quadrant."),
        enumField("scanner.oiRegime20", "OI 20b Regime", "Card 6 · OI", "oiRegime20", OI_20B_REGIME_LITERALS, "20-bar OI trajectory regime."),
        enumField("scanner.ofActiveRegime", "Order Flow Regime", "Card 7 · Order Flow", "ofActiveRegime", FLOW_REGIME_LITERALS, "Wyckoff order flow classification."),
        enumField("scanner.smpeDominanceLabel", "SMPE Dominance", "Card 3 · SMPE", "smpeDominanceLabel", SMPE_DOMINANCE_LITERALS, "Note space in 'SPONSORED RALLY'."),
        enumField("scanner.smpeRegimeLabel", "SMPE Regime", "Card 3 · SMPE", "smpeRegimeLabel", SMPE_REGIME_LITERALS, "Note underscore in 'SPONSORED_RALLY'."),
        enumField("scanner.oiStrengthLevel", "OI Strength Level", "Card 6 · OI", "oiStrengthLevel", STRENGTH_LEVEL_LITERALS, "OI signal strength."),
        enumField("scanner.oiCvdConfirmation", "OI CVD Confirmation", "Card 6 · OI", "oiCvdConfirmation", CVD_CONFIRM_LITERALS, "CVD confirmation state."),
        enumField("scanner.invVsFlowBias", "Inv vs Flow Bias", "Card 8 · Regimes", "invVsFlowBias", emptyList(), "Inventory vs flow bias literal (exact match)."),
        enumField("scanner.crowdingSide", "Crowding Side", "Card 8 · Regimes", "crowdingSide", emptyList(), "Crowding side literal (exact match)."),
        enumField("scanner.exitClassification", "Exit Classification", "Card 6 · OI", "exitClassification", emptyList(), "Exit event classification literal (exact match)."),

        // ==================== SCANNER: CARD 6 OI / FUNDING / BASIS ====================
        num("scanner.oiDeltaPercent", "OI Δ%", "Card 6 · OI", "oiDeltaPercent", "%", CAPTURE_SNAPSHOT, description = "Rolling TF-window OI % change."),
        num("scanner.oiDelta20Pct", "OI 20b Δ%", "Card 6 · OI", "oiDelta20Pct", "%", CAPTURE_SNAPSHOT, description = "20-bar OI % change."),
        num("scanner.oiPercentile50", "OI Percentile (50b)", "Card 6 · OI", "oiPercentile50", "%", CAPTURE_SNAPSHOT, min = 0.0, max = 100.0, step = 1.0, slider = true, description = "Min-max OI percentile over last 50 samples."),
        num("scanner.oiFundingRatePct", "Funding Rate %", "Card 6 · OI", "oiFundingRatePct", "%", CAPTURE_SNAPSHOT, description = "Percent unit (e.g. 0.01 = 0.01%). Distinct from raw ratio lastFundingRate."),
        num("scanner.lastFundingRate", "Funding Rate (ratio)", "Card 6 · OI", "lastFundingRate", "ratio", CAPTURE_SNAPSHOT, description = "Raw decimal ratio (e.g. 0.0001 = 0.01%)."),
        num("scanner.oiMarkIndexBasisPct", "Mark/Index Basis %", "Card 6 · OI", "oiMarkIndexBasisPct", "%", CAPTURE_SNAPSHOT, description = "Percent mark vs index basis."),
        num("scanner.oiDeltaStreakScans", "OI Δ Streak (scans)", "Card 6 · OI", "oiDeltaStreakScans", "scans", CAPTURE_SNAPSHOT, description = "Signed consecutive OI delta scan streak."),
        num("scanner.exitConfidencePct", "Exit Confidence %", "Card 6 · OI", "exitConfidencePct", "%", CAPTURE_SNAPSHOT, min = 0.0, max = 100.0, step = 1.0, slider = true),
        num("scanner.exitViolenceScore", "Exit Violence Score", "Card 6 · OI", "exitViolenceScore", "score", CAPTURE_SNAPSHOT),

        // ==================== SCANNER: CARD 3 SMPE ====================
        num("scanner.smpeCapitalRatio", "SMPE Capital Ratio", "Card 3 · SMPE", "smpeCapitalRatio", "ratio", CAPTURE_SNAPSHOT, description = "longCapital / shortCapital."),
        num("scanner.smpeLongCapitalDeltaPct", "SMPE Long Cap Δ%", "Card 3 · SMPE", "smpeLongCapitalDeltaPct", "%", CAPTURE_SNAPSHOT),
        num("scanner.smpeShortCapitalDeltaPct", "SMPE Short Cap Δ%", "Card 3 · SMPE", "smpeShortCapitalDeltaPct", "%", CAPTURE_SNAPSHOT),
        num("scanner.smpeInventoryMomentum", "SMPE Inventory Momentum", "Card 3 · SMPE", "smpeInventoryMomentum", "pct_pts", CAPTURE_SNAPSHOT),

        // ==================== SCANNER: CARD 7 ORDER FLOW ====================
        num("scanner.ofDeltaPct", "Order Flow Δ% (live)", "Card 7 · Order Flow", "ofDeltaPct", "%", CAPTURE_SNAPSHOT, min = -100.0, max = 100.0, step = 1.0, slider = true, description = "Active-candle bounded net delta %."),
        num("scanner.closedDeltaPct", "Closed Order Flow Δ%", "Card 7 · Order Flow", "closedDeltaPct", "%", CLOSED_BAR, min = -100.0, max = 100.0, step = 1.0, slider = true, nullable = true, description = "Strictly closed bar bounded net delta % (schema v4+)."),
        num("scanner.ofEffortRatio", "Effort Ratio (live)", "Card 7 · Order Flow", "ofEffortRatio", "x avg", CAPTURE_SNAPSHOT, description = "Intra-bar active volume / 20-bar closed avg."),
        num("scanner.closedEffortRatio", "Closed Effort Ratio", "Card 7 · Order Flow", "closedEffortRatio", "x avg", CLOSED_BAR, nullable = true, description = "Strictly closed bar effort ratio."),
        num("scanner.maxClosedEffortRatio20", "Max Closed Effort (20b)", "Card 7 · Order Flow", "maxClosedEffortRatio20", "x avg", CLOSED_BAR, nullable = true, description = "Max effort ratio over last 20 closed bars (schema v3+)."),
        num("scanner.effortPace", "Effort Pace", "Card 7 · Order Flow", "effortPace", "x/bar", CAPTURE_SNAPSHOT, nullable = true, description = "Null when barElapsedRatio < 0.15."),
        num("scanner.barElapsedRatio", "Bar Elapsed Ratio", "Card 7 · Order Flow", "barElapsedRatio", "ratio", CAPTURE_SNAPSHOT, min = 0.0, max = 1.0, step = 0.05, slider = true, nullable = true),
        num("scanner.ofFlowEfficiency", "Flow Efficiency", "Card 7 · Order Flow", "ofFlowEfficiency", "ratio", CAPTURE_SNAPSHOT),
        num("scanner.ofDirectionalEfficiency", "Directional Efficiency", "Card 7 · Order Flow", "ofDirectionalEfficiency", "ratio", CAPTURE_SNAPSHOT),
        num("scanner.ofConvictionBullPct", "Conviction Bull %", "Card 7 · Order Flow", "ofConvictionBullPct", "%", CAPTURE_SNAPSHOT, min = 0.0, max = 100.0, step = 1.0, slider = true),
        num("scanner.ofPersistenceCount", "Persistence Count", "Card 7 · Order Flow", "ofPersistenceCount", "bars", CAPTURE_SNAPSHOT),
        num("scanner.card7SideStreakBars", "Card 7 Side Streak", "Card 7 · Order Flow", "card7SideStreakBars", "bars", CAPTURE_SNAPSHOT, description = "Maps to WyckoffDebugState.currentRegimeAgeBars."),

        // ==================== SCANNER: VALT & MARKET ====================
        num("scanner.valtVolScaleFactor", "VALT Vol Scale", "VALT & Price", "valtVolScaleFactor", "ratio", CAPTURE_SNAPSHOT, min = 0.0, max = 1.0, step = 0.05, slider = true, description = "Clamped flat at 1.0 above dead-market threshold."),
        num("scanner.valtRawIntensityYardstick", "VALT Raw Intensity %", "VALT & Price", "valtRawIntensityYardstick", "%", CAPTURE_SNAPSHOT, description = "20-bar rolling avg raw move %."),
        num("scanner.valtLatestRawMovePct", "Latest Raw Move %", "VALT & Price", "valtLatestRawMovePct", "%", CAPTURE_SNAPSHOT, description = "Active candle raw move %."),
        num("scanner.livePrice", "Live Price", "VALT & Price", "livePrice", "quote", CAPTURE_SNAPSHOT),
        num("scanner.change24hPct", "24h Change %", "VALT & Price", "change24hPct", "%", CAPTURE_SNAPSHOT),
        num("scanner.quoteVol24h", "24h Quote Volume", "VALT & Price", "quoteVol24h", "USDT", CAPTURE_SNAPSHOT),

        // ==================== SCANNER: CLOSED BAR OHLCV ====================
        num("scanner.open", "Closed Bar Open", "Closed Bar OHLCV", "open", "quote", CLOSED_BAR, nullable = false),
        num("scanner.high", "Closed Bar High", "Closed Bar OHLCV", "high", "quote", CLOSED_BAR, nullable = false),
        num("scanner.low", "Closed Bar Low", "Closed Bar OHLCV", "low", "quote", CLOSED_BAR, nullable = false),
        num("scanner.close", "Closed Bar Close", "Closed Bar OHLCV", "close", "quote", CLOSED_BAR, nullable = false),
        num("scanner.volume", "Closed Bar Volume", "Closed Bar OHLCV", "volume", "base", CLOSED_BAR, nullable = false),
        num("scanner.volumeDelta", "Closed Volume Delta", "Closed Bar OHLCV", "volumeDelta", "base", CLOSED_BAR, nullable = false),
        num("scanner.candlePriceChangePct", "Closed Bar Δ%", "Closed Bar OHLCV", "candlePriceChangePct", "%", CLOSED_BAR, nullable = false),

        // ==================== SCANNER: BOOLEANS & FLAGS ====================
        boolField("scanner.isAPlusLongSignal", "A+ Long Signal", "Card 8 · Flags", "isAPlusLongSignal", CAPTURE_SNAPSHOT),
        boolField("scanner.isAPlusShortSignal", "A+ Short Signal", "Card 8 · Flags", "isAPlusShortSignal", CAPTURE_SNAPSHOT),
        boolField("scanner.isNearEarlyBull", "Near Early Bull", "Card 8 · Flags", "isNearEarlyBull", CAPTURE_SNAPSHOT),
        boolField("scanner.isChoppy", "Choppy Market", "Card 8 · Flags", "isChoppy", CAPTURE_SNAPSHOT),
        boolField("scanner.valtIsDeadMarket", "VALT Dead Market", "Card 8 · Flags", "valtIsDeadMarket", CAPTURE_SNAPSHOT),
        boolField("scanner.valtIsHighIntensity", "VALT High Intensity", "Card 8 · Flags", "valtIsHighIntensity", CAPTURE_SNAPSHOT),
        boolField("scanner.isLeveragedStandoff", "Leveraged Standoff", "Card 8 · Flags", "isLeveragedStandoff", CAPTURE_SNAPSHOT),
        boolField("scanner.passesFilter", "OI Passes Filter", "Card 8 · Flags", "passesFilter", CAPTURE_SNAPSHOT),
        boolField("scanner.exitIsApplicable", "Exit Applicable", "Card 8 · Flags", "exitIsApplicable", CAPTURE_SNAPSHOT),
        // Derived strictly from verified CSV columns (warningFlags / consensusState / ofActiveRegime)
        boolField("scanner.flag.LONG_TRAP", "Long Trap Flag", "Card 8 · Flags", null, CAPTURE_SNAPSHOT, description = "Derived from warningFlags containing LONG_TRAP."),
        boolField("scanner.flag.SQUEEZE_RISK", "Squeeze Risk Flag", "Card 8 · Flags", null, CAPTURE_SNAPSHOT, description = "Derived from warningFlags containing SQUEEZE_RISK."),
        boolField("scanner.flag.LOW_TRADEABILITY", "Low Tradeability Flag", "Card 8 · Flags", null, CAPTURE_SNAPSHOT, description = "Derived from warningFlags containing LOW_TRADEABILITY."),
        boolField("scanner.derived.SHORT_TRAP", "Short Trap Regime/Consensus", "Card 8 · Flags", null, CAPTURE_SNAPSHOT, description = "Derived: consensusState == SHORT TRAP || ofActiveRegime == SHORT TRAP."),

        // ==================== SCANNER: PASSIVE MARKET CONTEXT ====================
        num("scanner.mktBtcLivePrice", "BTC Live Price", "Passive Context", "mktBtcLivePrice", "quote", PASSIVE_CONTEXT, nullable = true),
        enumField("scanner.mktBtcConfirmedStage", "BTC Confirmed Stage", "Passive Context", "mktBtcConfirmedStage", STAGE_LITERALS, "Passive market context snapshot.", timing = PASSIVE_CONTEXT),
        enumField("scanner.mktBtcFlowRegime", "BTC Flow Regime", "Passive Context", "mktBtcFlowRegime", FLOW_REGIME_LITERALS, "Passive market context snapshot.", timing = PASSIVE_CONTEXT),
        enumField("scanner.mktBtcOiRegime", "BTC OI Regime", "Passive Context", "mktBtcOiRegime", OI_REGIME_LITERALS, "Passive market context snapshot.", timing = PASSIVE_CONTEXT),
        num("scanner.mktBtcChange24hPct", "BTC 24h Δ%", "Passive Context", "mktBtcChange24hPct", "%", PASSIVE_CONTEXT, nullable = true),
        num("scanner.mktBtcFundingRatePct", "BTC Funding Rate %", "Passive Context", "mktBtcFundingRatePct", "%", PASSIVE_CONTEXT, nullable = true),
        num("scanner.universeSize", "Universe Size", "Passive Context", "universeSize", "symbols", PASSIVE_CONTEXT, nullable = true),
        num("scanner.choppyCount", "Choppy Count", "Passive Context", "choppyCount", "symbols", PASSIVE_CONTEXT, nullable = true),
        num("scanner.squeezeRiskCount", "Squeeze Risk Count", "Passive Context", "squeezeRiskCount", "symbols", PASSIVE_CONTEXT, nullable = true),
        num("scanner.medianTradeability", "Median Tradeability", "Passive Context", "medianTradeability", "score", PASSIVE_CONTEXT, min = 0.0, max = 100.0, step = 1.0, slider = true, nullable = true),

        // ==================== UNSUPPORTED RULE-DSL-ONLY FIELDS (EXPLICIT) ====================
        unsupported("scanner.dslOnly.SR_RANGE_POS_50", "S/R Range Pos (50b)", "Absent from ML Harvest CSV v4."),
        unsupported("scanner.dslOnly.SR_RANGE_POS_20", "S/R Range Pos (20b)", "Absent from ML Harvest CSV v4."),
        unsupported("scanner.dslOnly.SR_DIST_TO_LOW_20_PCT", "Dist to Low (20b) %", "Absent from ML Harvest CSV v4."),
        unsupported("scanner.dslOnly.CLOSED_5M_SR_RANGE_POS_50", "S/R Range Pos 50b (5m)", "Absent from ML Harvest CSV v4."),
        unsupported("scanner.dslOnly.CLOSED_5M_SR_DIST_TO_LOW_20_PCT", "Dist to Low 20b / Close (5m)", "Absent from ML Harvest CSV v4."),
        unsupported("scanner.dslOnly.RANGE_WIDTH_20_PCT", "Range Width 20b % (5m)", "Absent from ML Harvest CSV v4."),
        unsupported("scanner.dslOnly.RET_1_PCT", "Closed 1-Bar Return % (5m)", "Absent from ML Harvest CSV v4."),
        unsupported("scanner.dslOnly.CLOSED_5M_OI_DELTA_PCT", "Closed OI Δ% (5m)", "Absent from ML Harvest CSV v4."),
        unsupported("scanner.dslOnly.CLOSED_5M_OI_20B_PCT", "Closed OI 20b Δ% (5m)", "Absent from ML Harvest CSV v4."),
        unsupported("scanner.dslOnly.PAZ_BLEND_AB", "PAZ Blend A+B", "Live LightGBM output not exported in ML Harvest CSV v4."),
        unsupported("scanner.dslOnly.IS_CLEAN_BULL", "Clean Early Bull Checklist", "Checklist boolean absent from ML Harvest CSV v4."),
        unsupported("scanner.dslOnly.IS_CLEAN_BEAR", "Clean Early Bear Checklist", "Checklist boolean absent from ML Harvest CSV v4."),

        // ==================== DMIATRL: RAVV V1.2 (INDICATOR_BAR) ====================
        TelemetryFieldDef("dmiatrl.ravv.adx", "RAVV ADX", "DMIATRL · RAVV V1.2", RAVV, NUMBER, INDICATOR_BAR, "pts", minValue = 0.0, maxValue = 100.0, sliderStep = 1.0, isSliderSuitable = true, methodologyTag = RAVV_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.ravv.plusDi", "RAVV +DI", "DMIATRL · RAVV V1.2", RAVV, NUMBER, INDICATOR_BAR, "pts", minValue = 0.0, maxValue = 100.0, sliderStep = 1.0, isSliderSuitable = true, methodologyTag = RAVV_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.ravv.minusDi", "RAVV -DI", "DMIATRL · RAVV V1.2", RAVV, NUMBER, INDICATOR_BAR, "pts", minValue = 0.0, maxValue = 100.0, sliderStep = 1.0, isSliderSuitable = true, methodologyTag = RAVV_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.ravv.vwap", "RAVV Anchored VWAP", "DMIATRL · RAVV V1.2", RAVV, NUMBER, INDICATOR_BAR, "quote", methodologyTag = RAVV_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.ravv.deviation", "RAVV Std Deviation", "DMIATRL · RAVV V1.2", RAVV, NUMBER, INDICATOR_BAR, "quote", methodologyTag = RAVV_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.ravv.upper1", "RAVV Upper 1", "DMIATRL · RAVV V1.2", RAVV, NUMBER, INDICATOR_BAR, "quote", methodologyTag = RAVV_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.ravv.upper2", "RAVV Upper 2", "DMIATRL · RAVV V1.2", RAVV, NUMBER, INDICATOR_BAR, "quote", methodologyTag = RAVV_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.ravv.upper3", "RAVV Upper 3", "DMIATRL · RAVV V1.2", RAVV, NUMBER, INDICATOR_BAR, "quote", methodologyTag = RAVV_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.ravv.lower1", "RAVV Lower 1", "DMIATRL · RAVV V1.2", RAVV, NUMBER, INDICATOR_BAR, "quote", methodologyTag = RAVV_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.ravv.lower2", "RAVV Lower 2", "DMIATRL · RAVV V1.2", RAVV, NUMBER, INDICATOR_BAR, "quote", methodologyTag = RAVV_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.ravv.lower3", "RAVV Lower 3", "DMIATRL · RAVV V1.2", RAVV, NUMBER, INDICATOR_BAR, "quote", methodologyTag = RAVV_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.ravv.trendActive", "RAVV Trend Active", "DMIATRL · RAVV V1.2", RAVV, BOOLEAN, INDICATOR_BAR, methodologyTag = RAVV_METHODOLOGY),

        // ==================== DMIATRL: TSI V1 (INDICATOR_BAR) ====================
        TelemetryFieldDef("dmiatrl.tsi.tsi", "TSI Final", "DMIATRL · TSI V1", TSI, NUMBER, INDICATOR_BAR, "%", minValue = 0.0, maxValue = 100.0, sliderStep = 1.0, isSliderSuitable = true, methodologyTag = TSI_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.tsi.tsiRaw", "TSI Raw", "DMIATRL · TSI V1", TSI, NUMBER, INDICATOR_BAR, "%", minValue = 0.0, maxValue = 100.0, sliderStep = 1.0, isSliderSuitable = true, methodologyTag = TSI_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.tsi.rawMovePct", "TSI Raw Move %", "DMIATRL · TSI V1", TSI, NUMBER, INDICATOR_BAR, "%", methodologyTag = TSI_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.tsi.rawIntensityYardstick", "TSI Yardstick %", "DMIATRL · TSI V1", TSI, NUMBER, INDICATOR_BAR, "%", methodologyTag = TSI_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.tsi.volScaleFactor", "TSI Vol Scale", "DMIATRL · TSI V1", TSI, NUMBER, INDICATOR_BAR, "ratio", minValue = 0.0, maxValue = 1.0, sliderStep = 0.05, isSliderSuitable = true, methodologyTag = TSI_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.tsi.intensityScore", "TSI Intensity Score", "DMIATRL · TSI V1", TSI, NUMBER, INDICATOR_BAR, "pts", minValue = 0.0, maxValue = 100.0, sliderStep = 1.0, isSliderSuitable = true, methodologyTag = TSI_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.tsi.adx", "TSI ADX", "DMIATRL · TSI V1", TSI, NUMBER, INDICATOR_BAR, "pts", minValue = 0.0, maxValue = 100.0, sliderStep = 1.0, isSliderSuitable = true, methodologyTag = TSI_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.tsi.atr14", "TSI ATR(14)", "DMIATRL · TSI V1", TSI, NUMBER, INDICATOR_BAR, "quote", methodologyTag = TSI_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.tsi.vwapScore", "TSI VWAP Score", "DMIATRL · TSI V1", TSI, NUMBER, INDICATOR_BAR, "pts", minValue = 0.0, maxValue = 100.0, sliderStep = 5.0, isSliderSuitable = true, methodologyTag = TSI_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.tsi.oiDelta", "TSI OI Delta", "DMIATRL · TSI V1", TSI, NUMBER, INDICATOR_BAR, "contracts", methodologyTag = TSI_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.tsi.retentionScore", "TSI Retention Score", "DMIATRL · TSI V1", TSI, NUMBER, INDICATOR_BAR, "pts", minValue = 0.0, maxValue = 100.0, sliderStep = 1.0, isSliderSuitable = true, methodologyTag = TSI_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.tsi.status", "TSI Status Tier", "DMIATRL · TSI V1", TSI, ENUM, INDICATOR_BAR, enumValues = TSI_STATUS_LITERALS, methodologyTag = TSI_METHODOLOGY),

        // ==================== DMIATRL: RIT (VALT STYLE) (INDICATOR_BAR) ====================
        TelemetryFieldDef("dmiatrl.rit.rawMovePct", "RIT Raw Move %", "DMIATRL · RIT (VALT)", RIT, NUMBER, INDICATOR_BAR, "%", methodologyTag = RIT_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.rit.yardstickSma", "RIT Yardstick SMA %", "DMIATRL · RIT (VALT)", RIT, NUMBER, INDICATOR_BAR, "%", methodologyTag = RIT_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.rit.isRising", "RIT Intensity Rising", "DMIATRL · RIT (VALT)", RIT, BOOLEAN, INDICATOR_BAR, methodologyTag = RIT_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.rit.isSpike", "RIT Spike Signal", "DMIATRL · RIT (VALT)", RIT, BOOLEAN, INDICATOR_BAR, methodologyTag = RIT_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.rit.isDrop", "RIT Drop Signal", "DMIATRL · RIT (VALT)", RIT, BOOLEAN, INDICATOR_BAR, methodologyTag = RIT_METHODOLOGY),
        TelemetryFieldDef("dmiatrl.rit.signal", "RIT Signal", "DMIATRL · RIT (VALT)", RIT, ENUM, INDICATOR_BAR, enumValues = RIT_SIGNAL_LITERALS, methodologyTag = RIT_METHODOLOGY)
    )

    private val byId: Map<String, TelemetryFieldDef> = allFields.associateBy { it.id }

    val supportedFields: List<TelemetryFieldDef> = allFields.filter { it.supported }
    val scannerCsvFields: List<TelemetryFieldDef> = allFields.filter { it.supported && it.csvColumn != null }
    val unsupportedFields: List<TelemetryFieldDef> = allFields.filter { !it.supported }

    fun findById(id: String): TelemetryFieldDef? = byId[id]

    fun isSupportedField(id: String): Boolean = byId[id]?.supported == true

    fun groupedSupportedFields(): Map<String, List<TelemetryFieldDef>> =
        supportedFields.groupBy { it.group }

    private fun score(id: String, label: String, group: String, csvCol: String, desc: String) =
        TelemetryFieldDef(
            id = id,
            label = label,
            group = group,
            namespace = SCANNER,
            type = NUMBER,
            timing = CAPTURE_SNAPSHOT,
            unit = "score",
            csvColumn = csvCol,
            minValue = 0.0,
            maxValue = 100.0,
            sliderStep = 1.0,
            isSliderSuitable = true,
            nullable = false,
            methodologyTag = SCANNER_METHODOLOGY_V5,
            description = desc
        )

    private fun num(
        id: String,
        label: String,
        group: String,
        csvCol: String,
        unit: String,
        timing: TelemetryFieldTiming,
        min: Double? = null,
        max: Double? = null,
        step: Double? = null,
        slider: Boolean = false,
        nullable: Boolean = true,
        description: String = ""
    ) = TelemetryFieldDef(
        id = id,
        label = label,
        group = group,
        namespace = SCANNER,
        type = NUMBER,
        timing = timing,
        unit = unit,
        csvColumn = csvCol,
        minValue = min,
        maxValue = max,
        sliderStep = step,
        isSliderSuitable = slider,
        nullable = nullable,
        methodologyTag = SCANNER_METHODOLOGY_V5,
        description = description
    )

    private fun enumField(
        id: String,
        label: String,
        group: String,
        csvCol: String,
        literals: List<String>,
        desc: String,
        timing: TelemetryFieldTiming = CAPTURE_SNAPSHOT
    ) = TelemetryFieldDef(
        id = id,
        label = label,
        group = group,
        namespace = SCANNER,
        type = ENUM,
        timing = timing,
        unit = "enum",
        csvColumn = csvCol,
        enumValues = literals,
        nullable = true,
        methodologyTag = SCANNER_METHODOLOGY_V5,
        description = desc
    )

    private fun boolField(
        id: String,
        label: String,
        group: String,
        csvCol: String?,
        timing: TelemetryFieldTiming,
        description: String = ""
    ) = TelemetryFieldDef(
        id = id,
        label = label,
        group = group,
        namespace = SCANNER,
        type = BOOLEAN,
        timing = timing,
        unit = "bool",
        csvColumn = csvCol,
        nullable = csvCol == null,
        methodologyTag = SCANNER_METHODOLOGY_V5,
        description = description
    )

    private fun unsupported(id: String, label: String, reason: String) = TelemetryFieldDef(
        id = id,
        label = label,
        group = "Unsupported (DSL-only)",
        namespace = SCANNER,
        type = NUMBER,
        timing = CAPTURE_SNAPSHOT,
        supported = false,
        unsupportedReason = reason,
        methodologyTag = SCANNER_METHODOLOGY_V5,
        description = reason
    )
}
