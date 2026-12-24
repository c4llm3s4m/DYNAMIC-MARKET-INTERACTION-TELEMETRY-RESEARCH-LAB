package com.siam.dmiatrl.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.siam.dmiatrl.engine.FullTelemetryState
import com.siam.dmiatrl.engine.TelemetryConfig
import com.siam.dmiatrl.engine.ValtMoveMode
import com.siam.dmiatrl.ui.theme.BearRed
import com.siam.dmiatrl.ui.theme.BullGreen
import com.siam.dmiatrl.ui.theme.TabularNumStyle
import com.siam.dmiatrl.ui.theme.WarnAmber
import com.siam.dmiatrl.ui.utils.FormatUtils
import java.util.Locale

private enum class TelemetryLabTab(val label: String) {
    CARDS("Cards 1–9"),
    TUNE("Modify"),
    JSON("Config JSON")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TelemetryLabSheet(
    state: FullTelemetryState?,
    config: TelemetryConfig,
    onApplyConfig: (TelemetryConfig) -> Unit,
    onResetConfig: () -> Unit,
    onRefreshExtras: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var tab by remember { mutableStateOf(TelemetryLabTab.CARDS) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Telemetry Cards 1–9",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = "Config: ${config.tag()} · ${config.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(onClick = onRefreshExtras) {
                    Text("Refresh", style = MaterialTheme.typography.labelSmall)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close Telemetry Lab")
                }
            }

            PrimaryTabRow(selectedTabIndex = tab.ordinal) {
                TelemetryLabTab.entries.forEach { t ->
                    Tab(
                        selected = tab == t,
                        onClick = { tab = t },
                        text = { Text(t.label, style = MaterialTheme.typography.labelMedium) }
                    )
                }
            }

            when (tab) {
                TelemetryLabTab.CARDS -> CardsOverviewTab(state = state, modifier = Modifier.weight(1f))
                TelemetryLabTab.TUNE -> QuickTuneTab(
                    config = config,
                    onApply = onApplyConfig,
                    onReset = onResetConfig,
                    modifier = Modifier.weight(1f)
                )
                TelemetryLabTab.JSON -> ConfigJsonTab(
                    config = config,
                    onApply = onApplyConfig,
                    onReset = onResetConfig,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun CardsOverviewTab(
    state: FullTelemetryState?,
    modifier: Modifier = Modifier
) {
    if (state == null) {
        Column(modifier = modifier.padding(16.dp)) {
            Text(
                text = "Waiting for candles and Binance positioning/OI extras…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Card 8 headline summary
        CardBlock(title = "Card 8 · Flow Consensus & Stage (V5.1)") {
            KvRow("Confirmed Stage", "${state.confirmedStage}${if (state.confirmedBearSubStage.label.isNotEmpty()) " (${state.confirmedBearSubStage.label})" else ""}")
            KvRow("Consensus", state.card8.consensusState)
            KvRow("Intent", state.card8.intentState)
            KvRow("S / T / I / C / TR", "${state.card8.structuralDirectionScore} / ${state.card8.tacticalDirectionScore} / ${state.card8.inventoryScore} / ${state.card8.crowdingRiskScore} / ${state.card8.tradeabilityScore}")
            KvRow("Tradeability Tier", "${state.card8.tradeabilityTier} (Conf ${state.card8.totalConfidence}%)")
            KvRow("Inv vs Flow", "${state.card8.invVsFlowLabel} (${state.card8.invVsFlowBias})")
            KvRow("Flags", if (state.warningFlags.isEmpty()) "None" else state.warningFlags.joinToString(", "))
            KvRow(
                "Signals",
                listOfNotNull(
                    "CLEAN BULL".takeIf { state.isCleanEarlyBull },
                    "CLEAN BEAR".takeIf { state.isCleanEarlyBear },
                    "A+ LONG".takeIf { state.isAPlusLong },
                    "A+ SHORT".takeIf { state.isAPlusShort },
                    "NEAR EARLY BULL".takeIf { state.isNearEarlyBull }
                ).ifEmpty { listOf("None") }.joinToString(", "),
                valueColor = if (state.isAPlusLong || state.isCleanEarlyBull) BullGreen
                else if (state.isAPlusShort || state.isCleanEarlyBear) BearRed
                else MaterialTheme.colorScheme.onSurface
            )
            val b = state.card8.breakdown
            Text(
                text = "Breakdown — Struct: smpe=${b.smpeRegimePts}, dom=${b.smpeDomPts}, cvd=${b.cvdTrendPts}, whale=${b.whalePosPts}, decay=-${b.decayPts} (${b.counterFlowBars}b) | Flow: reg=${b.flowRegimePts}, eff=${b.flowEffPts}, dir=${b.dirEffBiasPts}, pers=${b.persistencePts}, mom=${b.momentumPts}",
                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Card 1-2
        CardBlock(title = "Card 1–2 · Positioning & Taker Ratios") {
            KvRow("Period Used", state.card12.futuresDataPeriodUsed + if (state.card12.is1mClampedTo5m) " (1m clamped to 5m)" else "")
            KvRow("Taker Buy/Sell Ratio", fmtOpt(state.card12.takerBuySellRatio, 3))
            KvRow("Top Account Ratio", fmtOpt(state.card12.topAccountRatio, 3))
            KvRow("Top Position Ratio", fmtOpt(state.card12.topPositionRatio, 3))
            KvRow("Global L/S Ratio", fmtOpt(state.card12.globalLongShortRatio, 3))
        }

        // Card 3
        CardBlock(title = "Card 3 · SMPE (Smart Money Positioning)") {
            if (!state.card3.available) {
                Text("Unavailable (waiting for topLongShortPositionRatio + OI).", style = MaterialTheme.typography.bodySmall, color = WarnAmber)
            } else {
                KvRow("Dominance", state.card3.dominanceLabel)
                KvRow("Regime", state.card3.regimeLabel)
                KvRow("Capital Ratio", fmtOpt(state.card3.capitalRatio, 2) + "x")
                KvRow("Long / Short Cap Δ%", "${fmtOpt(state.card3.longCapitalDeltaPct, 2)}% / ${fmtOpt(state.card3.shortCapitalDeltaPct, 2)}%")
                KvRow("Notional OI", FormatUtils.formatVolume(state.card3.totalNotionalOi))
                KvRow("Inv Momentum / Spread", "${fmtOpt(state.card3.inventoryMomentum, 2)} / ${fmtOpt(state.card3.positioningSpread, 2)} pts")
            }
        }

        // Card 4-5
        CardBlock(title = "Card 4–5 · Carry, Funding & Basis") {
            KvRow("Mark / Index", "${fmtOpt(state.card45.markPrice, 4)} / ${fmtOpt(state.card45.indexPrice, 4)}")
            KvRow("Funding Rate", state.card45.fundingRatePct?.let { String.format(Locale.US, "%+.4f%%", it) } ?: "N/A")
            KvRow("Mark/Index Basis", state.card45.markIndexBasisPct?.let { String.format(Locale.US, "%+.4f%%", it) } ?: "N/A")
            KvRow("OI Percentile (50b)", String.format(Locale.US, "%.1f%%", state.card45.oiPercentile50))
            KvRow("Leverage Score", "${state.card45.leverageScore} (${state.card45.leverageEnvironment})")
        }

        // Card 6
        CardBlock(title = "Card 6 · OI Flow Regime & Exit Classifier") {
            if (!state.card6.available) {
                Text("Unavailable (needs >=2 OI samples).", style = MaterialTheme.typography.bodySmall, color = WarnAmber)
            } else {
                KvRow("Active Regime", "${state.card6.activeRegime} (${state.card6.strengthLevel})")
                KvRow("OI Δ% / Price Δ%", "${fmtOpt(state.card6.oiDeltaPercent, 2)}% / ${fmtOpt(state.card6.priceDeltaPct, 2)}%")
                KvRow("20b Regime", "${state.card6.oiRegime20} (${fmtOpt(state.card6.oiDelta20Pct, 2)}%)")
                KvRow("CVD Confirm", state.card6.cvdConfirmation)
                KvRow("Passes Filter", if (state.card6.passesFilter) "YES" else "NO")
                if (state.card6.exitClassification.isApplicable) {
                    val ec = state.card6.exitClassification
                    KvRow("Exit Class", "${ec.classification} (${ec.confidencePct}% · violence ${ec.violenceScore})")
                }
            }
        }

        // Card 7
        CardBlock(title = "Card 7 · Wyckoff Order Flow") {
            KvRow("Active Regime", state.card7.activeRegime)
            KvRow("Delta % (B/S)", "${fmtOpt(state.card7.deltaPct, 2)}% (${fmtOpt(state.card7.buySharePct, 1)} / ${fmtOpt(state.card7.sellSharePct, 1)})")
            KvRow("Closed Delta %", fmtOpt(state.card7.closedDeltaPct, 2) + "%")
            KvRow("Effort Ratio (Closed)", "${fmtOpt(state.card7.effortRatio, 2)}x (${fmtOpt(state.card7.closedEffortRatio, 2)}x)")
            KvRow("Flow Eff / Label", "${fmtOpt(state.card7.flowEfficiency, 4)} · ${state.card7.flowEffLabel}")
            KvRow("Dir Eff Bias", state.card7.directionalEfficiencyBias)
            KvRow("Momentum / Streak", "${state.card7.momentumLabel} · ${state.card7.persistenceLabel}")
            KvRow("Conviction Bull %", "${state.card7.convictionBullPct}%")
        }

        // Card 9
        CardBlock(title = "Card 9 · Session CVD & Bar-Delta Trend") {
            KvRow("Running CVD (base)", FormatUtils.formatVolume(state.card9.runningCvdBase))
            KvRow("50b CVD Δ", FormatUtils.formatVolume(state.card9.cvdWindowDeltaBase))
            KvRow("Bar Δ Trend", "${state.card9.barDeltaTrend} (${FormatUtils.formatVolume(state.card9.barDeltaFirst)} → ${FormatUtils.formatVolume(state.card9.barDeltaLast)})")
        }

        // VALT
        CardBlock(title = "VALT · Volatility & Dead-Market Gate") {
            KvRow("Mode / Period", "${state.valt.moveMode.label} / ${state.valt.period}b")
            KvRow("Yardstick / Target", "${fmtOpt(state.valt.rawIntensityYardstick, 2)}% / ${fmtOpt(state.valt.targetVolPct, 2)}%")
            KvRow("Vol Scale Factor", "${fmtOpt(state.valt.volScaleFactor, 2)}x")
            KvRow("Latest Move / Ratio", "${fmtOpt(state.valt.latestRawMovePct, 2)}% (${fmtOpt(state.valt.intensityRatio, 2)}x)")
            KvRow(
                "Market Gate",
                when {
                    state.valt.isDeadMarket -> "DEAD MARKET"
                    state.valt.isHighIntensity -> "HIGH INTENSITY"
                    else -> "ACTIVE"
                },
                valueColor = if (state.valt.isDeadMarket) WarnAmber else BullGreen
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun QuickTuneTab(
    config: TelemetryConfig,
    onApply: (TelemetryConfig) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    var valtMode by remember(config) { mutableStateOf(config.valt.moveMode) }
    var flowTrigger by remember(config) { mutableStateOf(config.consensus.flowDeltaTriggerPct.toString()) }
    var standoffMin by remember(config) { mutableStateOf(config.consensus.standoffDeltaMinPct.toString()) }
    var oiMinPrice by remember(config) { mutableStateOf(config.oiFlow.minPriceDeltaFilterPct.toString()) }
    var oiMinOi by remember(config) { mutableStateOf(config.oiFlow.minOiDeltaFilterPct.toString()) }
    var earlyBullS by remember(config) { mutableStateOf(config.consensus.earlyBullStructMin.toString()) }
    var earlyBullT by remember(config) { mutableStateOf(config.consensus.earlyBullTactMin.toString()) }
    var earlyBullC by remember(config) { mutableStateOf(config.consensus.earlyBullCrowdMax.toString()) }
    var cleanTradeMin by remember(config) { mutableStateOf(config.evaluator.cleanTradeabilityMin.toString()) }
    var decayPerBar by remember(config) { mutableStateOf(config.consensus.counterFlowDecayPerBar.toString()) }
    var msg by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "Edit core thresholds here or switch to Config JSON to modify ANY threshold, weight, or per-TF value across all 9 cards.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text("VALT Move Mode", style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ValtMoveMode.entries.forEach { m ->
                FilterChip(
                    selected = valtMode == m,
                    onClick = { valtMode = m },
                    label = { Text(m.label) }
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TuneField("Flow Δ Trigger %", flowTrigger, { flowTrigger = it }, Modifier.weight(1f))
            TuneField("Standoff Δ Min %", standoffMin, { standoffMin = it }, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TuneField("OI Min Price Δ%", oiMinPrice, { oiMinPrice = it }, Modifier.weight(1f))
            TuneField("OI Min OI Δ%", oiMinOi, { oiMinOi = it }, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TuneField("Early Bull S >", earlyBullS, { earlyBullS = it }, Modifier.weight(1f))
            TuneField("Early Bull T >=", earlyBullT, { earlyBullT = it }, Modifier.weight(1f))
            TuneField("Crowd <", earlyBullC, { earlyBullC = it }, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TuneField("CLEAN Trade >=", cleanTradeMin, { cleanTradeMin = it }, Modifier.weight(1f))
            TuneField("Decay / Bar", decayPerBar, { decayPerBar = it }, Modifier.weight(1f))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                onReset()
                msg = "Reset to PerpRadar V5.1 defaults."
            }, modifier = Modifier.weight(1f)) {
                Text("Reset V5.1")
            }
            Button(onClick = {
                val updated = config.copy(
                    label = "Custom Modified",
                    valt = config.valt.copy(moveMode = valtMode),
                    oiFlow = config.oiFlow.copy(
                        minPriceDeltaFilterPct = oiMinPrice.toDoubleOrNull()?.coerceAtLeast(0.0) ?: config.oiFlow.minPriceDeltaFilterPct,
                        minOiDeltaFilterPct = oiMinOi.toDoubleOrNull()?.coerceAtLeast(0.0) ?: config.oiFlow.minOiDeltaFilterPct
                    ),
                    consensus = config.consensus.copy(
                        flowDeltaTriggerPct = flowTrigger.toDoubleOrNull()?.coerceAtLeast(0.1) ?: config.consensus.flowDeltaTriggerPct,
                        standoffDeltaMinPct = standoffMin.toDoubleOrNull()?.coerceAtLeast(0.0) ?: config.consensus.standoffDeltaMinPct,
                        earlyBullStructMin = earlyBullS.toIntOrNull()?.coerceIn(0, 100) ?: config.consensus.earlyBullStructMin,
                        earlyBullTactMin = earlyBullT.toIntOrNull()?.coerceIn(0, 100) ?: config.consensus.earlyBullTactMin,
                        earlyBullCrowdMax = earlyBullC.toIntOrNull()?.coerceIn(0, 100) ?: config.consensus.earlyBullCrowdMax,
                        counterFlowDecayPerBar = decayPerBar.toIntOrNull()?.coerceIn(0, 20) ?: config.consensus.counterFlowDecayPerBar
                    ),
                    evaluator = config.evaluator.copy(
                        cleanTradeabilityMin = cleanTradeMin.toIntOrNull()?.coerceIn(0, 100) ?: config.evaluator.cleanTradeabilityMin
                    )
                )
                onApply(updated)
                msg = "Applied (${updated.tag()}) — all cards recomputed live."
            }, modifier = Modifier.weight(1.3f)) {
                Text("Apply to All Cards")
            }
        }
        msg?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = BullGreen)
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun ConfigJsonTab(
    config: TelemetryConfig,
    onApply: (TelemetryConfig) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var text by remember(config) { mutableStateOf(TelemetryConfig.codec.encodeToString(config)) }
    var err by remember { mutableStateOf<String?>(null) }
    var okMsg by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "Edit ANY threshold, weight, cutoff, or per-timeframe table across Cards 1–9 + VALT directly in JSON.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("DMIATRL TelemetryConfig", text))
                okMsg = "Copied Config JSON."
                err = null
            }, modifier = Modifier.weight(1f)) { Text("Copy") }
            OutlinedButton(onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                if (!clip.isNullOrBlank()) {
                    text = clip
                    okMsg = "Pasted JSON."
                    err = null
                }
            }, modifier = Modifier.weight(1f)) { Text("Paste") }
            OutlinedButton(onClick = {
                onReset()
                okMsg = "Reset to V5.1 defaults."
                err = null
            }, modifier = Modifier.weight(1f)) { Text("Reset") }
        }
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                err = null
                okMsg = null
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(360.dp),
            textStyle = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.onSurface
            ),
            isError = err != null,
            label = { Text("TelemetryConfig JSON") }
        )
        Button(
            onClick = {
                runCatching { TelemetryConfig.codec.decodeFromString<TelemetryConfig>(text) }
                    .onSuccess { parsed ->
                        onApply(parsed)
                        err = null
                        okMsg = "Applied (${parsed.tag()}) — all cards recomputed."
                    }
                    .onFailure { e ->
                        err = e.message?.lineSequence()?.firstOrNull() ?: "Invalid TelemetryConfig JSON"
                        okMsg = null
                    }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Validate & Apply Config JSON")
        }
        err?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = BearRed) }
        okMsg?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = BullGreen) }
    }
}

@Composable
private fun CardBlock(title: String, content: @Composable () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            content()
        }
    }
}

@Composable
private fun KvRow(key: String, value: String, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = key,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle).copy(fontWeight = FontWeight.Medium),
            color = valueColor
        )
    }
}

@Composable
private fun TuneField(label: String, value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier
    )
}

private fun fmtOpt(v: Double?, decimals: Int): String =
    v?.takeIf { it.isFinite() }?.let { String.format(Locale.US, "%.${decimals}f", it) } ?: "N/A"
