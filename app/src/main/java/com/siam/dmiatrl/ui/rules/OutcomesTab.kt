package com.siam.dmiatrl.ui.rules

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.siam.dmiatrl.harvester.FormattedOutcomeRow
import com.siam.dmiatrl.harvester.OutcomeStatus
import com.siam.dmiatrl.harvester.OutcomeSummaryStats
import com.siam.dmiatrl.harvester.OutcomeTrajectoryFormatter
import com.siam.dmiatrl.harvester.TrackedOutcome
import com.siam.dmiatrl.harvester.TrajectoryFormatter
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleDirection
import com.siam.dmiatrl.rule.TrajectoryRowObservation
import com.siam.dmiatrl.rule.TrajectoryRowSelector
import java.util.Locale

/**
 * Dark trading terminal **Outcomes** tracker matching PerpRadarScanner.
 * Every trajectory row (`t-N`, `t0`, `t+N`) is clickable to inspect telemetry or create a rule.
 */
@Composable
fun OutcomesTab(
    outcomes: List<TrackedOutcome>,
    summary: OutcomeSummaryStats,
    onCopyCsv: (String) -> Unit,
    onShareCsv: (String) -> Unit,
    onSaveTrajectories: () -> Unit,
    onClearResolved: () -> Unit,
    onCreateRuleDraft: (ResearchRule) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var statusFilter by remember { mutableStateOf<OutcomeStatus?>(null) }
    var symbolQuery by remember { mutableStateOf("") }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var showRawScoresFor by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmClear by remember { mutableStateOf(false) }
    var selectedRowObs by remember { mutableStateOf<TrajectoryRowObservation?>(null) }

    val filtered = remember(outcomes, statusFilter, symbolQuery) {
        val q = symbolQuery.trim().uppercase(Locale.US)
        outcomes.filter { o ->
            (statusFilter == null || o.status == statusFilter) &&
                (q.isEmpty() || o.symbol.uppercase(Locale.US).contains(q))
        }.sortedByDescending { it.triggeredAtMs }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(TerminalPalette.SheetBg)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            // Terminal KPI Summary Card
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = TerminalPalette.CardBg,
                border = BorderStroke(1.dp, TerminalPalette.Border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        OutcomeKpi("TRACKED", "${summary.trackedCount}")
                        OutcomeKpi("PENDING", "${summary.pendingCount}", TerminalPalette.Amber)
                        OutcomeKpi("RESOLVED", "${summary.resolvedCount}", TerminalPalette.Green)
                        OutcomeKpi(
                            "WIN RATE",
                            summary.winRatePct?.let { String.format(Locale.US, "%.1f%%", it) } ?: "--",
                            summary.winRatePct?.let { if (it >= 50.0) TerminalPalette.Green else TerminalPalette.Coral }
                                ?: TerminalPalette.Muted
                        )
                        OutcomeKpi(
                            "AVG EDGE",
                            summary.avgEdgePct?.let { String.format(Locale.US, "%+.2f%%", it) } ?: "--",
                            summary.avgEdgePct?.let { if (it >= 0.0) TerminalPalette.Green else TerminalPalette.Coral }
                                ?: TerminalPalette.Muted
                        )
                    }
                    HorizontalDivider(color = TerminalPalette.BorderSubtle)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TerminalActionButton("Copy CSV", accent = TerminalPalette.TextPrimary, onClick = {
                            onCopyCsv(OutcomeTrajectoryFormatter.buildCsv(filtered))
                        })
                        TerminalActionButton("Share CSV", accent = TerminalPalette.TextPrimary, onClick = {
                            onShareCsv(OutcomeTrajectoryFormatter.buildCsv(filtered))
                        })
                        TerminalActionButton("Save Trajectories", accent = TerminalPalette.Cyan, onClick = onSaveTrajectories)
                        TerminalActionButton(
                            "Clear Resolved",
                            accent = TerminalPalette.Coral,
                            enabled = summary.resolvedCount + summary.interruptedCount > 0,
                            onClick = { confirmClear = true }
                        )
                    }
                }
            }
        }

        item {
            TerminalSearchBar(
                query = symbolQuery,
                placeholder = "Search symbol…",
                onQueryChange = { symbolQuery = it }
            )
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TerminalFilterPill("All", statusFilter == null) { statusFilter = null }
                OutcomeStatus.entries.forEach { st ->
                    val ac = when (st) {
                        OutcomeStatus.RESOLVED -> TerminalPalette.Green
                        OutcomeStatus.PENDING -> TerminalPalette.Amber
                        OutcomeStatus.INTERRUPTED -> TerminalPalette.Coral
                    }
                    TerminalFilterPill(
                        st.label.lowercase().replaceFirstChar { it.uppercase() },
                        statusFilter == st,
                        accent = ac
                    ) { statusFilter = if (statusFilter == st) null else st }
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("NO TRACKED OUTCOMES", color = TerminalPalette.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Forward outcomes start automatically when a Capture When rule triggers. NEUTRAL rules are excluded from Win Rate / Avg Edge.",
                        color = TerminalPalette.Muted,
                        fontSize = 12.sp
                    )
                }
            }
        } else {
            items(filtered, key = { it.outcomeId }) { o ->
                val expanded = expandedId == o.outcomeId
                val rawMode = o.outcomeId in showRawScoresFor
                val statusColor = when (o.status) {
                    OutcomeStatus.RESOLVED -> TerminalPalette.Green
                    OutcomeStatus.PENDING -> TerminalPalette.Amber
                    OutcomeStatus.INTERRUPTED -> TerminalPalette.Coral
                }
                val dirColor = when (o.direction) {
                    RuleDirection.BULLISH -> TerminalPalette.Green
                    RuleDirection.BEARISH -> TerminalPalette.Coral
                    RuleDirection.NEUTRAL -> TerminalPalette.Muted
                }
                val exitOrCur = o.exitPrice ?: o.currentPrice

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = TerminalPalette.CardBg,
                    border = BorderStroke(1.dp, if (expanded) TerminalPalette.Blue.copy(alpha = 0.6f) else TerminalPalette.Border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expandedId = if (expanded) null else o.outcomeId }
                ) {
                    Column(
                        modifier = Modifier.padding(11.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(o.symbol, color = TerminalPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
                            TerminalPill(o.timeframe.label, TerminalPalette.Blue)
                            TerminalPill("${o.ruleName} v${o.ruleRevision}", TerminalPalette.Cyan)
                            TerminalPill(o.direction.label, dirColor)
                            Spacer(modifier = Modifier.weight(1f))
                            Icon(
                                if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                contentDescription = null,
                                tint = TerminalPalette.Muted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            TerminalPill(o.status.label, statusColor)
                            Text(
                                text = "Entry ${TrajectoryFormatter.formatPrice(o.entryPrice)} → ${TrajectoryFormatter.formatPrice(exitOrCur)}",
                                style = TerminalNumStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            )
                            Text(
                                text = fmtSigned(o.directionalEdgePct),
                                style = TerminalNumStyle.copy(
                                    color = when {
                                        o.directionalEdgePct == null -> TerminalPalette.Muted
                                        o.directionalEdgePct >= 0.0 -> TerminalPalette.Green
                                        else -> TerminalPalette.Coral
                                    },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            TerminalPill("WINDOW t-${o.preCount}..t+${o.postCount}", TerminalPalette.TextSecondary)
                            TerminalPill("PRE ${o.preCount}", TerminalPalette.Muted)
                            TerminalPill("POST ${o.postCount}", TerminalPalette.Muted)
                            TerminalPill("MFE ${fmtSigned(o.mfePct)}", TerminalPalette.Green)
                            TerminalPill("MAE ${fmtSigned(o.maePct)}", TerminalPalette.Coral)
                        }

                        AnimatedVisibility(visible = expanded) {
                            val formattedRows = remember(o.outcomeId, o.scanPoints) {
                                OutcomeTrajectoryFormatter.formatRows(o.scanPoints)
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                HorizontalDivider(color = TerminalPalette.Border)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TerminalFilterPill("Timeline", !rawMode, TerminalPalette.Cyan) {
                                        showRawScoresFor = showRawScoresFor - o.outcomeId
                                    }
                                    TerminalFilterPill("Raw Scores", rawMode, TerminalPalette.Cyan) {
                                        showRawScoresFor = showRawScoresFor + o.outcomeId
                                    }
                                    Spacer(modifier = Modifier.weight(1f))
                                    TerminalActionButton("Copy CSV", accent = TerminalPalette.TextPrimary, onClick = {
                                        onCopyCsv(OutcomeTrajectoryFormatter.buildCsv(listOf(o)))
                                    })
                                    TerminalActionButton("Share", accent = TerminalPalette.TextPrimary, onClick = {
                                        onShareCsv(OutcomeTrajectoryFormatter.buildCsv(listOf(o)))
                                    })
                                }

                                if (rawMode) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(TerminalPalette.InnerBg)
                                            .border(1.dp, TerminalPalette.Border, RoundedCornerShape(8.dp))
                                            .padding(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        o.scanPoints.sortedBy { it.stepOffset }.forEach { pt ->
                                            val lbl = if (pt.stepOffset == 0) "t0" else if (pt.stepOffset > 0) "t+${pt.stepOffset}" else "t${pt.stepOffset}"
                                            Text(
                                                text = "$lbl: ${pt.numericValues.entries.joinToString(" · ") { (k, v) -> "${k.substringAfterLast('.')}=${String.format(Locale.US, "%.2f", v)}" }}",
                                                style = TerminalNumStyle.copy(color = TerminalPalette.TextSecondary, fontSize = 10.sp)
                                            )
                                        }
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(TerminalPalette.InnerBg)
                                            .border(1.dp, TerminalPalette.Border, RoundedCornerShape(8.dp))
                                            .horizontalScroll(rememberScrollState())
                                    ) {
                                        Column(modifier = Modifier.width(860.dp)) {
                                            val sortedPoints = remember(o.outcomeId, o.scanPoints) {
                                                o.scanPoints.sortedBy { it.stepOffset }
                                            }
                                            TenColHeader()
                                            HorizontalDivider(color = TerminalPalette.Border)
                                            formattedRows.forEachIndexed { idx, r ->
                                                val pt = sortedPoints.getOrNull(idx)
                                                TenColRow(
                                                    row = r,
                                                    onClick = pt?.let {
                                                        {
                                                            selectedRowObs = TrajectoryRowSelector.fromOutcomeScanPoint(o, it)
                                                        }
                                                    }
                                                )
                                                HorizontalDivider(color = TerminalPalette.BorderSubtle)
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
    }

    val rowObs = selectedRowObs
    if (rowObs != null) {
        RowTelemetryInspectorDialog(
            observation = rowObs,
            onCreateRuleDraft = { draft ->
                onCreateRuleDraft(draft)
                selectedRowObs = null
            },
            onDismiss = { selectedRowObs = null }
        )
    }

    if (confirmClear) {
        AlertDialog(
            containerColor = TerminalPalette.CardBg,
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear Resolved Outcomes?", color = TerminalPalette.TextPrimary) },
            text = { Text("Deletes RESOLVED and INTERRUPTED outcomes only. PENDING outcomes and independent harvest records are never touched.", color = TerminalPalette.TextSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClearResolved()
                }) { Text("Clear", color = TerminalPalette.Coral) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel", color = TerminalPalette.TextSecondary) }
            }
        )
    }
}

@Composable
private fun TenColHeader() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(TerminalPalette.PanelBg)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("STEP", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(46.dp))
        Text("ΔSTEP", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(48.dp))
        Text("PRICE", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(78.dp))
        Text("S/T/I/C/TR", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(104.dp))
        Text("OIΔ%", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(62.dp))
        Text("FLOWΔ% · B/S", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(120.dp))
        Text("STAGE", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(96.dp))
        Text("OI / FLOW", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(102.dp))
        Text("CONSENSUS / TIER", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(108.dp))
        Text("EXIT FLAG", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(70.dp))
    }
}

@Composable
private fun TenColRow(
    row: FormattedOutcomeRow,
    onClick: (() -> Unit)? = null
) {
    val bg = if (row.isTriggerRow) TerminalPalette.Cyan.copy(alpha = 0.08f) else TerminalPalette.InnerBg
    val oiColor = if (row.oiDeltaText.startsWith("+")) TerminalPalette.Green else if (row.oiDeltaText.startsWith("-") && row.oiDeltaText != "--") TerminalPalette.Coral else TerminalPalette.Muted
    val flColor = if (row.flowDeltaText.startsWith("+")) TerminalPalette.Green else if (row.flowDeltaText.startsWith("-") && row.flowDeltaText != "--") TerminalPalette.Coral else TerminalPalette.Muted
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .let { mod -> if (onClick != null) mod.clickable(onClick = onClick) else mod }
            .drawBehind {
                if (row.isTriggerRow) {
                    drawRect(color = TerminalPalette.Cyan, size = Size(width = 3.dp.toPx(), height = size.height))
                }
            }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(row.stepLabel, style = TerminalNumStyle.copy(color = if (row.isTriggerRow) TerminalPalette.Cyan else TerminalPalette.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold), modifier = Modifier.width(46.dp))
        Text(row.deltaStepLabel, style = TerminalNumStyle.copy(color = TerminalPalette.TextSecondary, fontSize = 10.sp), modifier = Modifier.width(48.dp))
        Text(row.priceText, style = TerminalNumStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.width(78.dp))
        Text(row.scoresText, style = TerminalNumStyle.copy(fontSize = 11.sp), modifier = Modifier.width(104.dp))
        Text(row.oiDeltaText, style = TerminalNumStyle.copy(color = oiColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.width(62.dp))
        Column(modifier = Modifier.width(120.dp)) {
            Text(row.flowDeltaText, style = TerminalNumStyle.copy(color = flColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold))
            Text(row.buySellText, style = TerminalNumStyle.copy(color = TerminalPalette.TextSecondary, fontSize = 9.sp))
        }
        Text(row.stageText, color = TerminalPalette.TextPrimary, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(96.dp))
        Text(row.oiFlowRegimeText, color = TerminalPalette.TextSecondary, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(102.dp))
        Text(row.consensusTierText, color = TerminalPalette.TextSecondary, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(108.dp))
        Text(row.exitFlagText, color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(70.dp))
    }
}

@Composable
private fun OutcomeKpi(label: String, value: String, color: Color = TerminalPalette.TextPrimary) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = TerminalPalette.Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp)
        Spacer(modifier = Modifier.height(2.dp))
        Text(value, style = TerminalNumStyle.copy(color = color, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold))
    }
}

private fun fmtSigned(v: Double?): String =
    if (v == null || !v.isFinite()) "--" else String.format(Locale.US, "%+.2f%%", v)
