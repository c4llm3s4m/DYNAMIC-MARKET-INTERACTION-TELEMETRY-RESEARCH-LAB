package com.siam.dmiatrl.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.siam.dmiatrl.chart.selection.ChartSelection
import com.siam.dmiatrl.chart.selection.ObservationDataStatus
import com.siam.dmiatrl.engine.FullTelemetryState
import com.siam.dmiatrl.telemetry.IndicatorBarSnapshot
import com.siam.dmiatrl.telemetry.TelemetryAvailability
import com.siam.dmiatrl.telemetry.TelemetrySnapshot
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.OutlinedButton
import java.util.Locale
import com.siam.dmiatrl.ui.theme.BearRed
import com.siam.dmiatrl.ui.theme.BullGreen
import com.siam.dmiatrl.ui.theme.TabularNumStyle
import com.siam.dmiatrl.ui.theme.WarnAmber
import com.siam.dmiatrl.ui.utils.FormatUtils

/**
 * Collapsible observation inspector sheet docked cleanly at the bottom edge.
 * Stays compact (~44dp) when collapsed to preserve portrait chart space on Xiaomi Pad 6.
 */
@Composable
fun ObservationInspector(
    selection: ChartSelection?,
    pricePrecision: Int,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    telemetryAvailability: TelemetryAvailability? = null,
    indicatorSnapshot: IndicatorBarSnapshot? = null,
    matchingScannerSnapshot: TelemetrySnapshot? = null,
    alignedOiContracts: Double? = null,
    oiStatusLabel: String? = null,
    fullTelemetry: FullTelemetryState? = null,
    selectedBarTelemetry: FullTelemetryState? = null,
    isSelectedBarHistorical: Boolean = false,
    onSaveSnapshot: (() -> Unit)? = null,
    onCaptureSelected: (() -> Unit)? = null,
    onInspectTelemetry: (() -> Unit)? = null,
    onCreateRule: (() -> Unit)? = null,
    onInspectHistory: (() -> Unit)? = null
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            // Compact header bar (always visible)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = selection != null) { onToggleExpanded() }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    val (tag, summary) = when (selection) {
                        null -> "INSPECTOR" to "No observation selected"
                        is ChartSelection.CandleSelection ->
                            "CANDLE" to "${selection.symbol} · ${selection.timeframe.label} · ${FormatUtils.formatPrice(selection.close, pricePrecision)}"
                        is ChartSelection.PriceSelection ->
                            "PRICE" to "${selection.symbol} · ${FormatUtils.formatPrice(selection.price, pricePrecision)}"
                        is ChartSelection.RangeSelection ->
                            "RANGE" to "${selection.barCount} bars · ${FormatUtils.formatDuration(selection.durationMs)}"
                    }
                    Surface(
                        color = if (selection != null) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = tag,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (selection != null) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelMedium.merge(TabularNumStyle),
                        color = if (selection != null) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1
                    )
                }

                if (selection != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusChip(status = selection.dataStatus)
                        IconButton(
                            onClick = onClear,
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Clear selection",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = if (expanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                            contentDescription = if (expanded) "Collapse inspector" else "Expand inspector",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = expanded && selection != null,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                if (selection != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
                    ) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                        Spacer(modifier = Modifier.height(10.dp))

                        when (selection) {
                            is ChartSelection.CandleSelection -> CandleDetails(selection, pricePrecision)
                            is ChartSelection.PriceSelection -> PriceDetails(selection, pricePrecision)
                            is ChartSelection.RangeSelection -> RangeDetails(selection, pricePrecision)
                        }

                        if (selection !is ChartSelection.PriceSelection) {
                            Spacer(modifier = Modifier.height(8.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                val tsi = indicatorSnapshot?.getNumeric("dmiatrl.tsi.tsi")
                                    ?.let { String.format(Locale.US, "%.1f%%", it) } ?: "N/A"
                                val tsiStatus = indicatorSnapshot?.getEnum("dmiatrl.tsi.status") ?: ""
                                val rit = indicatorSnapshot?.getNumeric("dmiatrl.rit.rawMovePct")
                                    ?.let { String.format(Locale.US, "%.2f%%", it) } ?: "N/A"
                                val ritSig = indicatorSnapshot?.getEnum("dmiatrl.rit.signal") ?: ""
                                MetricCell("TSI", if (tsiStatus.isNotEmpty() && tsi != "N/A") "$tsi $tsiStatus" else tsi)
                                MetricCell("RIT", if (ritSig.isNotEmpty() && ritSig != "NORMAL" && ritSig != "N/A") "$rit $ritSig" else rit)
                                val oiText = alignedOiContracts?.let { FormatUtils.formatVolume(it) }
                                    ?: (oiStatusLabel ?: "N/A")
                                MetricCell("OI", oiText, valueColor = if (alignedOiContracts != null) MaterialTheme.colorScheme.onSurface else WarnAmber)
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                val scannerText = if (matchingScannerSnapshot != null) {
                                    val st = matchingScannerSnapshot.getEnum("scanner.confirmedStage") ?: "—"
                                    val fl = matchingScannerSnapshot.getEnum("scanner.ofActiveRegime") ?: "—"
                                    "$st · $fl"
                                } else {
                                    "NO DATA (not imported)"
                                }
                                MetricCell("Scanner CSV", scannerText, valueColor = if (matchingScannerSnapshot != null) BullGreen else MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    text = "RAVV is visual-only (excluded)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            val activeCards = if (selection is ChartSelection.CandleSelection && isSelectedBarHistorical) {
                                selectedBarTelemetry
                            } else {
                                selectedBarTelemetry ?: fullTelemetry
                            }
                            if (activeCards != null) {
                                Spacer(modifier = Modifier.height(6.dp))
                                val c8 = activeCards.card8
                                val modeTag = if (isSelectedBarHistorical && selection is ChartSelection.CandleSelection) {
                                    "HIST causal"
                                } else {
                                    "LIVE"
                                }
                                Text(
                                    text = "Cards 1–9 [$modeTag] (${activeCards.configTag}): ${activeCards.confirmedStage} · S/T/I/C/TR ${c8.structuralDirectionScore}/${c8.tacticalDirectionScore}/${c8.inventoryScore}/${c8.crowdingRiskScore}/${c8.tradeabilityScore} · ${activeCards.card7.activeRegime}",
                                    style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                                    color = MaterialTheme.colorScheme.primary
                                )
                                if (isSelectedBarHistorical && selection is ChartSelection.CandleSelection) {
                                    Text(
                                        text = "Causal bar snapshot — live funding/basis/latest ratios omitted",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else if (isSelectedBarHistorical && selection is ChartSelection.CandleSelection) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Cards 1–9 [HIST]: Computing causal bar telemetry…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (onSaveSnapshot != null || onCaptureSelected != null || onInspectTelemetry != null || onCreateRule != null || onInspectHistory != null) {
                            Spacer(modifier = Modifier.height(10.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (selection !is ChartSelection.PriceSelection) {
                                    val av = telemetryAvailability ?: TelemetryAvailability.NO_DATA
                                    val avColor = when (av) {
                                        TelemetryAvailability.AVAILABLE -> BullGreen
                                        TelemetryAvailability.PARTIAL -> WarnAmber
                                        TelemetryAvailability.STALE -> WarnAmber
                                        TelemetryAvailability.NO_DATA -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                    Text(
                                        text = av.label,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = avColor,
                                        modifier = Modifier.padding(end = 4.dp)
                                    )
                                }
                                if (onInspectTelemetry != null && selection is ChartSelection.CandleSelection) {
                                    OutlinedButton(onClick = onInspectTelemetry) {
                                        Text("Inspect Telemetry", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                if (onCaptureSelected != null && selection is ChartSelection.CandleSelection) {
                                    OutlinedButton(
                                        onClick = onCaptureSelected,
                                        enabled = !isSelectedBarHistorical || selectedBarTelemetry != null
                                    ) {
                                        Text("Capture Selected", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                if (onCreateRule != null) {
                                    OutlinedButton(onClick = onCreateRule) {
                                        Text("Create Rule", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                if (onSaveSnapshot != null && selection !is ChartSelection.PriceSelection) {
                                    OutlinedButton(onClick = onSaveSnapshot) {
                                        Text("Save Obs", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                if (onInspectHistory != null) {
                                    OutlinedButton(onClick = onInspectHistory) {
                                        Text("History", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CandleDetails(
    sel: ChartSelection.CandleSelection,
    precision: Int
) {
    val pct = if (sel.open > 0.0) ((sel.close - sel.open) / sel.open) * 100.0 else 0.0
    val deltaColor = if (sel.close >= sel.open) BullGreen else BearRed

    MetaHeaderRow(
        symbol = sel.symbol,
        timeframe = sel.timeframe.label,
        timestampUtc = FormatUtils.formatTimestampUtc(sel.openTimeMs),
        timestampLocal = FormatUtils.formatTimestampLocal(sel.openTimeMs)
    )
    Spacer(modifier = Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        MetricCell("Open", FormatUtils.formatPrice(sel.open, precision))
        MetricCell("High", FormatUtils.formatPrice(sel.high, precision))
        MetricCell("Low", FormatUtils.formatPrice(sel.low, precision))
        MetricCell("Close", FormatUtils.formatPrice(sel.close, precision), valueColor = deltaColor)
        MetricCell("Change", FormatUtils.formatSignedPct(pct), valueColor = deltaColor)
    }
    Spacer(modifier = Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        MetricCell("Volume", FormatUtils.formatVolume(sel.volume))
        MetricCell("State", if (sel.isClosed) "Closed" else "Forming (live)", valueColor = if (sel.isClosed) BullGreen else WarnAmber)
        MetricCell("Close Time", FormatUtils.formatTimestampUtc(sel.closeTimeMs))
    }
}

@Composable
private fun PriceDetails(
    sel: ChartSelection.PriceSelection,
    precision: Int
) {
    val distPct = sel.contextClosePrice?.takeIf { it > 0.0 }?.let {
        ((sel.price - it) / it) * 100.0
    }
    MetaHeaderRow(
        symbol = sel.symbol,
        timeframe = sel.timeframe.label,
        timestampUtc = FormatUtils.formatTimestampUtc(sel.selectedAtMs),
        timestampLocal = FormatUtils.formatTimestampLocal(sel.selectedAtMs)
    )
    Spacer(modifier = Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        MetricCell("Selected Price", FormatUtils.formatPrice(sel.price, precision), valueColor = MaterialTheme.colorScheme.primary)
        MetricCell("Context Close", FormatUtils.formatPrice(sel.contextClosePrice, precision))
        MetricCell("Distance", FormatUtils.formatSignedPct(distPct))
    }
    if (sel.referenceTimestampMs != null) {
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Anchor context: ${FormatUtils.formatTimestampUtc(sel.referenceTimestampMs)} (user price line — not a telemetry snapshot)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun RangeDetails(
    sel: ChartSelection.RangeSelection,
    precision: Int
) {
    val deltaColor = when {
        sel.priceDelta == null -> MaterialTheme.colorScheme.onSurface
        sel.priceDelta!! >= 0.0 -> BullGreen
        else -> BearRed
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        MetricCell("Symbol / TF", "${sel.symbol} · ${sel.timeframe.label}")
        MetricCell("Bars", "${sel.barCount}")
        MetricCell("Duration", FormatUtils.formatDuration(sel.durationMs))
        MetricCell("Gaps", if (sel.hasGaps) "${sel.gapCount} gap(s)" else "None", valueColor = if (sel.hasGaps) WarnAmber else BullGreen)
    }
    Spacer(modifier = Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        MetricCell("Start", FormatUtils.formatTimestampUtc(sel.startTimestampMs))
        MetricCell("End", FormatUtils.formatTimestampUtc(sel.endTimestampMs))
    }
    Spacer(modifier = Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        MetricCell("Start Price", FormatUtils.formatPrice(sel.startPrice, precision))
        MetricCell("End Price", FormatUtils.formatPrice(sel.endPrice, precision))
        MetricCell("Δ Price", FormatUtils.formatPrice(sel.priceDelta, precision), valueColor = deltaColor)
        MetricCell("Δ %", FormatUtils.formatSignedPct(sel.priceDeltaPct), valueColor = deltaColor)
    }
}

@Composable
private fun MetaHeaderRow(
    symbol: String,
    timeframe: String,
    timestampUtc: String,
    timestampLocal: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$symbol · $timeframe",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = "$timestampUtc ($timestampLocal)",
            style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun MetricCell(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.merge(TabularNumStyle).copy(fontWeight = FontWeight.Medium),
            color = valueColor
        )
    }
}

@Composable
private fun StatusChip(status: ObservationDataStatus) {
    val color = when (status) {
        ObservationDataStatus.AVAILABLE -> BullGreen
        ObservationDataStatus.FORMING -> MaterialTheme.colorScheme.primary
        ObservationDataStatus.HAS_GAPS -> WarnAmber
        ObservationDataStatus.PARTIAL -> WarnAmber
        ObservationDataStatus.UNAVAILABLE -> BearRed
    }
    Box(
        modifier = Modifier.padding(end = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = color.copy(alpha = 0.16f),
            shape = RoundedCornerShape(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = status.label,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = color
                )
            }
        }
    }
    Spacer(modifier = Modifier.width(2.dp))
}
