package com.siam.dmiatrl.ui.rules

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.siam.dmiatrl.harvester.FormattedOutcomeRow
import com.siam.dmiatrl.harvester.OutcomeStatus
import com.siam.dmiatrl.harvester.OutcomeSummaryStats
import com.siam.dmiatrl.harvester.OutcomeTrajectoryFormatter
import com.siam.dmiatrl.harvester.TrackedOutcome
import com.siam.dmiatrl.rule.RuleDirection
import com.siam.dmiatrl.ui.theme.BearRed
import com.siam.dmiatrl.ui.theme.BullGreen
import com.siam.dmiatrl.ui.theme.TabularNumStyle
import com.siam.dmiatrl.ui.theme.WarnAmber
import java.util.Locale

/**
 * Forward Outcome Tracker mirroring PerpRadarScanner's **Outcomes** tab:
 * - Summary card (`TRACKED`, `PENDING`, `RESOLVED`, `WIN RATE`, `AVG EDGE`) + CSV/Trajectory actions
 * - Status chips (`All`, `Resolved`, `Pending`, `Interrupted`) + symbol search
 * - Expandable cards with `Entry -> Exit`, `WINDOW t-pre..t+post`, `PRE`, `POST`, `MFE`, `MAE`,
 *   `Timeline | Raw Scores` toggle, and **10-column Trajectory Timeline** with `3.dp` left `t0` accent
 *   bar via `.clip(...)` + `.drawBehind` (NO `IntrinsicSize.Min`!).
 */
@Composable
fun OutcomesTab(
    outcomes: List<TrackedOutcome>,
    summary: OutcomeSummaryStats,
    onCopyCsv: (String) -> Unit,
    onShareCsv: (String) -> Unit,
    onSaveTrajectories: () -> Unit,
    onClearResolved: () -> Unit,
    modifier: Modifier = Modifier
) {
    var statusFilter by remember { mutableStateOf<OutcomeStatus?>(null) }
    var symbolQuery by remember { mutableStateOf("") }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var showRawScoresFor by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmClear by remember { mutableStateOf(false) }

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
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            // Summary Card
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        OutcomeStat("TRACKED", "${summary.trackedCount}")
                        OutcomeStat("PENDING", "${summary.pendingCount}", WarnAmber)
                        OutcomeStat("RESOLVED", "${summary.resolvedCount}", BullGreen)
                        OutcomeStat(
                            "WIN RATE",
                            summary.winRatePct?.let { String.format(Locale.US, "%.1f%%", it) } ?: "--",
                            summary.winRatePct?.let { if (it >= 50.0) BullGreen else BearRed }
                                ?: MaterialTheme.colorScheme.onSurface
                        )
                        OutcomeStat(
                            "AVG EDGE",
                            summary.avgEdgePct?.let { String.format(Locale.US, "%+.2f%%", it) } ?: "--",
                            summary.avgEdgePct?.let { if (it >= 0.0) BullGreen else BearRed }
                                ?: MaterialTheme.colorScheme.onSurface
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(onClick = { onCopyCsv(OutcomeTrajectoryFormatter.buildCsv(filtered)) }) {
                            Text("Copy CSV", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(onClick = { onShareCsv(OutcomeTrajectoryFormatter.buildCsv(filtered)) }) {
                            Text("Share CSV", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(onClick = onSaveTrajectories) {
                            Text("Save Trajectories", style = MaterialTheme.typography.labelSmall)
                        }
                        TextButton(
                            onClick = { confirmClear = true },
                            enabled = summary.resolvedCount + summary.interruptedCount > 0
                        ) {
                            Text("Clear Resolved", color = BearRed, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = symbolQuery,
                onValueChange = { symbolQuery = it },
                placeholder = { Text("Search symbol…") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = statusFilter == null,
                    onClick = { statusFilter = null },
                    label = { Text("All", style = MaterialTheme.typography.labelSmall) }
                )
                OutcomeStatus.entries.forEach { st ->
                    FilterChip(
                        selected = statusFilter == st,
                        onClick = { statusFilter = if (statusFilter == st) null else st },
                        label = {
                            Text(
                                st.label.lowercase().replaceFirstChar { it.uppercase() },
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    )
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
                    Text("No tracked outcomes yet", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Forward outcomes start automatically whenever a Capture When rule triggers. NEUTRAL rules are excluded from Win Rate / Avg Edge.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(filtered, key = { it.outcomeId }) { o ->
                val expanded = expandedId == o.outcomeId
                val rawMode = o.outcomeId in showRawScoresFor
                val statusColor = when (o.status) {
                    OutcomeStatus.RESOLVED -> BullGreen
                    OutcomeStatus.PENDING -> WarnAmber
                    OutcomeStatus.INTERRUPTED -> BearRed
                }
                val dirColor = when (o.direction) {
                    RuleDirection.BULLISH -> BullGreen
                    RuleDirection.BEARISH -> BearRed
                    RuleDirection.NEUTRAL -> MaterialTheme.colorScheme.primary
                }
                val exitOrCur = o.exitPrice ?: o.currentPrice

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expandedId = if (expanded) null else o.outcomeId }
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${o.symbol} · ${o.timeframe.label}",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                            )
                            BadgePill(o.direction.label, dirColor)
                            BadgePill(o.status.label, statusColor)
                            Spacer(modifier = Modifier.weight(1f))
                            Text(
                                text = "v${o.ruleRevision}",
                                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = "${o.ruleName} · Entry ${fmtPx(o.entryPrice)} → ${fmtPx(exitOrCur)} · Edge ${fmtSigned(o.directionalEdgePct)}",
                            style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "WINDOW t-${o.preCount}..t+${o.postCount}",
                                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "PRE ${o.preCount} · POST ${o.postCount} · MFE ${fmtSigned(o.mfePct)} · MAE ${fmtSigned(o.maePct)}",
                                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        AnimatedVisibility(visible = expanded) {
                            val formattedRows = remember(o.outcomeId, o.scanPoints) {
                                OutcomeTrajectoryFormatter.formatRows(o.scanPoints)
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FilterChip(
                                        selected = !rawMode,
                                        onClick = { showRawScoresFor = showRawScoresFor - o.outcomeId },
                                        label = { Text("Timeline", style = MaterialTheme.typography.labelSmall) }
                                    )
                                    FilterChip(
                                        selected = rawMode,
                                        onClick = { showRawScoresFor = showRawScoresFor + o.outcomeId },
                                        label = { Text("Raw Scores", style = MaterialTheme.typography.labelSmall) }
                                    )
                                    Spacer(modifier = Modifier.weight(1f))
                                    TextButton(onClick = { onCopyCsv(OutcomeTrajectoryFormatter.buildCsv(listOf(o))) }) {
                                        Text("Copy CSV", style = MaterialTheme.typography.labelSmall)
                                    }
                                    TextButton(onClick = { onShareCsv(OutcomeTrajectoryFormatter.buildCsv(listOf(o))) }) {
                                        Text("Share", style = MaterialTheme.typography.labelSmall)
                                    }
                                }

                                if (rawMode) {
                                    o.scanPoints.sortedBy { it.stepOffset }.forEach { pt ->
                                        val lbl = if (pt.stepOffset == 0) "t0" else if (pt.stepOffset > 0) "t+${pt.stepOffset}" else "t${pt.stepOffset}"
                                        Text(
                                            text = "$lbl: ${pt.numericValues.entries.joinToString(" · ") { (k, v) -> "${k.substringAfterLast('.')}=${String.format(Locale.US, "%.2f", v)}" }}",
                                            style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                } else {
                                    // 10-column horizontally scrollable Trajectory Timeline (NO IntrinsicSize.Min!)
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState())
                                    ) {
                                        Column(modifier = Modifier.width(860.dp)) {
                                            TenColHeader()
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                            formattedRows.forEach { r ->
                                                TenColRow(r)
                                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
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

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear Resolved Outcomes?") },
            text = { Text("Deletes RESOLVED and INTERRUPTED outcomes only. PENDING outcomes and independent harvest records are never touched.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClearResolved()
                }) { Text("Clear", color = BearRed) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun TenColHeader() {
    val st = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("STEP", style = st, modifier = Modifier.width(46.dp))
        Text("ΔSTEP", style = st, modifier = Modifier.width(48.dp))
        Text("PRICE", style = st, modifier = Modifier.width(74.dp))
        Text("S/T/I/C/TR", style = st, modifier = Modifier.width(104.dp))
        Text("OIΔ%", style = st, modifier = Modifier.width(62.dp))
        Text("FLOWΔ% · B/S", style = st, modifier = Modifier.width(120.dp))
        Text("STAGE", style = st, modifier = Modifier.width(96.dp))
        Text("OI / FLOW", style = st, modifier = Modifier.width(104.dp))
        Text("CONSENSUS / TIER", style = st, modifier = Modifier.width(110.dp))
        Text("EXIT FLAG", style = st, modifier = Modifier.width(70.dp))
    }
}

@Composable
private fun TenColRow(row: FormattedOutcomeRow) {
    val accent = MaterialTheme.colorScheme.primary
    val bg = if (row.isTriggerRow) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface
    val shape = RoundedCornerShape(4.dp)
    val st = MaterialTheme.typography.labelSmall.merge(TabularNumStyle).copy(
        fontWeight = if (row.isTriggerRow) FontWeight.Bold else FontWeight.Normal
    )
    // Distinct t0 highlight using 3.dp left accent bar via drawBehind (NEVER IntrinsicSize.Min).
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .drawBehind {
                if (row.isTriggerRow) {
                    drawRect(color = accent, size = Size(width = 3.dp.toPx(), height = size.height))
                }
            }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(row.stepLabel, style = st, modifier = Modifier.width(46.dp))
        Text(row.deltaStepLabel, style = st, modifier = Modifier.width(48.dp))
        Text(row.priceText, style = st, modifier = Modifier.width(74.dp))
        Text(row.scoresText, style = st, modifier = Modifier.width(104.dp))
        Text(row.oiDeltaText, style = st, modifier = Modifier.width(62.dp))
        Text("${row.flowDeltaText}\n${row.buySellText}", style = st, maxLines = 2, modifier = Modifier.width(120.dp))
        Text(row.stageText, style = st, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(96.dp))
        Text(row.oiFlowRegimeText, style = st, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(104.dp))
        Text(row.consensusTierText, style = st, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(110.dp))
        Text(row.exitFlagText, style = st, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(70.dp))
    }
}

@Composable
private fun OutcomeStat(
    label: String,
    value: String,
    color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelLarge.merge(TabularNumStyle).copy(fontWeight = FontWeight.Bold), color = color)
    }
}

private fun fmtPx(v: Double): String =
    if (v.isFinite() && v > 0.0) String.format(Locale.US, "%.2f", v) else "--"

private fun fmtSigned(v: Double?): String =
    if (v == null || !v.isFinite()) "--" else String.format(Locale.US, "%+.2f%%", v)
