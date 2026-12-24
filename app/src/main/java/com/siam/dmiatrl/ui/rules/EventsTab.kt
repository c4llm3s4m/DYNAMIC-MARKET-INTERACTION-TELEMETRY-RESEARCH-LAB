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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.sp
import com.siam.dmiatrl.harvester.ExportSchemaMetadata
import com.siam.dmiatrl.harvester.RecordedTelemetryEvent
import com.siam.dmiatrl.harvester.TrajectoryFormatter
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleDirection
import com.siam.dmiatrl.rule.TrajectoryRowObservation
import com.siam.dmiatrl.rule.TrajectoryRowSelector
import java.util.Locale

/**
 * PerpRadarScanner-style dark trading terminal **Events** feed.
 * Zero raw monospace debug dumps — structured card hierarchy, semantic score pills,
 * honest status pills (`PARTIAL` amber when missing > 0), and inline 10-column timeline.
 * Every trajectory row (`t-N`, `t0`, `t+N`) is clickable to inspect telemetry or create a rule.
 */
@Composable
fun EventsTab(
    events: List<RecordedTelemetryEvent>,
    onCopyCsv: (String) -> Unit = {},
    onShareCsv: (String) -> Unit = {},
    onCreateRuleDraft: (ResearchRule) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var symbolQuery by remember { mutableStateOf("") }
    var selectedRuleFilter by remember { mutableStateOf<String?>(null) }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var dialogEvent by remember { mutableStateOf<RecordedTelemetryEvent?>(null) }
    var selectedRowObs by remember { mutableStateOf<TrajectoryRowObservation?>(null) }

    val ruleNames = remember(events) {
        events.mapNotNull { it.ruleName?.takeIf { n -> n.isNotBlank() } }.distinct().sorted()
    }

    val filtered = remember(events, symbolQuery, selectedRuleFilter) {
        val q = symbolQuery.trim().uppercase(Locale.US)
        events.filter { e ->
            (q.isEmpty() || e.symbol.uppercase(Locale.US).contains(q)) &&
                (selectedRuleFilter == null || e.ruleName == selectedRuleFilter)
        }.sortedByDescending { it.triggerTimestampMs }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(TerminalPalette.SheetBg)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TerminalSearchBar(
            query = symbolQuery,
            placeholder = "Search symbol (e.g. BTCUSDT, 4USDT)…",
            onQueryChange = { symbolQuery = it }
        )

        if (ruleNames.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TerminalFilterPill(
                    text = "All Rules",
                    selected = selectedRuleFilter == null,
                    onClick = { selectedRuleFilter = null }
                )
                ruleNames.forEach { rn ->
                    TerminalFilterPill(
                        text = rn,
                        selected = selectedRuleFilter == rn,
                        onClick = { selectedRuleFilter = if (selectedRuleFilter == rn) null else rn }
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("NO TRIGGER EVENTS", color = TerminalPalette.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Start Capture When on a saved rule or run Capture Now from ML Harvest.",
                    color = TerminalPalette.Muted,
                    fontSize = 12.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filtered, key = { it.eventId }) { ev ->
                    TerminalEventCard(
                        event = ev,
                        expanded = expandedId == ev.eventId,
                        onToggleExpand = { expandedId = if (expandedId == ev.eventId) null else ev.eventId },
                        onCopyCsv = { onCopyCsv(buildEventCsv(ev)) },
                        onShareCsv = { onShareCsv(buildEventCsv(ev)) },
                        onOpenFullTrajectory = { dialogEvent = ev },
                        onSelectRow = { obs -> selectedRowObs = obs }
                    )
                }
            }
        }
    }

    val target = dialogEvent
    if (target != null) {
        TrajectoryDialog(
            event = target,
            onCreateRuleDraft = onCreateRuleDraft,
            onDismiss = { dialogEvent = null }
        )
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
}

@Composable
private fun TerminalEventCard(
    event: RecordedTelemetryEvent,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onCopyCsv: () -> Unit,
    onShareCsv: () -> Unit,
    onOpenFullTrajectory: () -> Unit,
    onSelectRow: (TrajectoryRowObservation) -> Unit
) {
    val nums = event.numericValues
    val enums = event.enumValues
    val entryPrice = nums["scanner.livePrice"] ?: event.preTriggerPoints.lastOrNull()?.price
    val stage = enums["scanner.confirmedStage"]
    val oiRegime = enums["scanner.oiActiveRegime"]
    val flowRegime = enums["scanner.ofActiveRegime"]
    val sourceLabel = event.ruleName?.let { "$it v${event.ruleRevision ?: 1}" } ?: "CAPTURE NOW"
    val totalScans = event.preTriggerPoints.size + 1 + event.postTriggerPoints.size

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = TerminalPalette.CardBg,
        border = BorderStroke(1.dp, if (expanded) TerminalPalette.Blue.copy(alpha = 0.6f) else TerminalPalette.Border),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggleExpand() }
    ) {
        Column(
            modifier = Modifier.padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Row 1: Header (Symbol + TF + Rule/Source on left; Status + TS + Chevron on right)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = event.symbol,
                        color = TerminalPalette.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    TerminalPill(event.timeframe.label, TerminalPalette.Blue)
                    TerminalPill(sourceLabel, TerminalPalette.Cyan)
                    event.direction?.let {
                        val dc = when (it) {
                            RuleDirection.BULLISH -> TerminalPalette.Green
                            RuleDirection.BEARISH -> TerminalPalette.Coral
                            RuleDirection.NEUTRAL -> TerminalPalette.Muted
                        }
                        TerminalPill(it.label, dc)
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = TerminalPalette.Muted,
                    modifier = Modifier.size(18.dp)
                )
            }

            // Status + Timestamp sub-header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TerminalRecordingStatusPill(event.recordingStatus, event.missingFields.size)
                Text(
                    text = formatTerminalTs(event.triggerTimestampMs),
                    style = TerminalNumStyle.copy(color = TerminalPalette.TextSecondary, fontSize = 11.sp)
                )
                if (!event.isClosedBar) {
                    TerminalPill("LIVE", TerminalPalette.Cyan)
                } else {
                    TerminalPill("CLOSED", TerminalPalette.Muted)
                }
            }

            // Row 2: Entry Price & Context Regimes
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Entry", color = TerminalPalette.Muted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = TrajectoryFormatter.formatPrice(entryPrice),
                        style = TerminalNumStyle.copy(
                            color = if (entryPrice != null && entryPrice > 0.0) TerminalPalette.TextPrimary else TerminalPalette.Muted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
                if (!stage.isNullOrBlank()) TerminalPill(stage, TerminalPalette.Blue)
                if (!oiRegime.isNullOrBlank()) TerminalPill(oiRegime, TerminalPalette.Amber)
                if (!flowRegime.isNullOrBlank()) TerminalPill(flowRegime, TerminalPalette.TextSecondary)
            }

            // Row 3: Five Semantic Score Pills (Struct, Tact, Inv, Crowd, Trade)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                TerminalScoreChip("Struct", nums["scanner.structuralDirectionScore"])
                TerminalScoreChip("Tact", nums["scanner.tacticalDirectionScore"])
                TerminalScoreChip("Inv", nums["scanner.inventoryScore"])
                TerminalScoreChip("Crowd", nums["scanner.crowdingRiskScore"], invertRisk = true)
                TerminalScoreChip("Trade", nums["scanner.tradeabilityScore"])
            }

            // Row 4: Window Pills & Compact 30dp Action Buttons
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                TerminalPill("WINDOW t-${event.preTriggerPoints.size}..t+${event.postTriggerPoints.size} · $totalScans", TerminalPalette.TextSecondary)
                TerminalPill("PRE ${event.preTriggerPoints.size}", TerminalPalette.Muted)
                TerminalPill("POST ${event.postTriggerPoints.size}", TerminalPalette.Muted)
                if (event.missingFields.isNotEmpty()) {
                    TerminalPill("${event.missingFields.size} MISSING", TerminalPalette.Amber)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TerminalActionButton("Copy CSV", accent = TerminalPalette.TextPrimary, onClick = onCopyCsv)
                TerminalActionButton("Share CSV", accent = TerminalPalette.TextPrimary, onClick = onShareCsv)
                Spacer(modifier = Modifier.weight(1f))
                TerminalActionButton("Full Trajectory", accent = TerminalPalette.Cyan, onClick = onOpenFullTrajectory)
            }

            // Inline Expandable 10-Column Trajectory Timeline + Exact Missing Fields
            AnimatedVisibility(visible = expanded) {
                val rows = remember(event.eventId, event.preTriggerPoints, event.postTriggerPoints) {
                    TrajectoryFormatter.formatRows(event)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HorizontalDivider(color = TerminalPalette.Border)
                    if (event.missingFields.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(TerminalPalette.Amber.copy(alpha = 0.1f))
                                .border(1.dp, TerminalPalette.Amber.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "Missing field(s): ${event.missingFields.joinToString(", ")}",
                                color = TerminalPalette.Amber,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    // Inline 10-column dark table with 3.dp cyan left t0 bar via drawBehind
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(TerminalPalette.InnerBg)
                            .border(1.dp, TerminalPalette.Border, RoundedCornerShape(8.dp))
                            .horizontalScroll(rememberScrollState())
                    ) {
                        Column(modifier = Modifier.width(860.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(TerminalPalette.PanelBg)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text("STEP", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(46.dp))
                                Text("ΔSTEP", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(48.dp))
                                Text("PRICE", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(82.dp))
                                Text("S/T/I/C/TR", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(114.dp))
                                Text("OIΔ%", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(66.dp))
                                Text("FLOWΔ% · B/S", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(126.dp))
                                Text("STAGE", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(96.dp))
                                Text("OI / FLOW", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(106.dp))
                                Text("CONSENSUS / TIER", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(108.dp))
                                Text("FLAG", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(64.dp))
                            }
                            HorizontalDivider(color = TerminalPalette.Border)
                            rows.forEachIndexed { idx, r ->
                                val stepOffset = idx - event.preTriggerPoints.size
                                val oiColor = signedColor(r.oiDeltaText)
                                val flColor = signedColor(r.flowText)
                                val rowBg = if (r.isTriggerRow) TerminalPalette.Cyan.copy(alpha = 0.08f) else TerminalPalette.InnerBg
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(rowBg)
                                        .clickable {
                                            TrajectoryRowSelector
                                                .fromRecordedEventRow(event, stepOffset)
                                                ?.let(onSelectRow)
                                        }
                                        .drawBehind {
                                            if (r.isTriggerRow) {
                                                drawRect(
                                                    color = TerminalPalette.Cyan,
                                                    size = Size(width = 3.dp.toPx(), height = size.height)
                                                )
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(r.stepLabel, style = TerminalNumStyle.copy(color = if (r.isTriggerRow) TerminalPalette.Cyan else TerminalPalette.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold), modifier = Modifier.width(46.dp))
                                    Text(r.deltaStepLabel, style = TerminalNumStyle.copy(color = TerminalPalette.TextSecondary, fontSize = 10.sp), modifier = Modifier.width(48.dp))
                                    Text(r.priceText, style = TerminalNumStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.width(82.dp))
                                    Text(r.scoresText, style = TerminalNumStyle.copy(fontSize = 11.sp), modifier = Modifier.width(114.dp))
                                    Text(r.oiDeltaText, style = TerminalNumStyle.copy(color = oiColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.width(66.dp))
                                    Column(modifier = Modifier.width(126.dp)) {
                                        Text(r.flowText, style = TerminalNumStyle.copy(color = flColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold))
                                        Text(r.buySellText, style = TerminalNumStyle.copy(color = TerminalPalette.TextSecondary, fontSize = 9.sp))
                                    }
                                    Text(if (r.isTriggerRow) (stage ?: "--") else "--", color = TerminalPalette.TextPrimary, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(96.dp))
                                    Text(if (r.isTriggerRow) "${oiRegime ?: "--"} / ${flowRegime ?: "--"}" else "--", color = TerminalPalette.TextSecondary, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(106.dp))
                                    Text(
                                        if (r.isTriggerRow) "${enums["scanner.consensusState"] ?: "--"}\n${enums["scanner.tradeabilityTier"] ?: "--"}" else "--",
                                        color = TerminalPalette.TextSecondary, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(108.dp)
                                    )
                                    Text(r.flagsText, color = if (r.flagsText.contains("miss")) TerminalPalette.Amber else TerminalPalette.Green, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, modifier = Modifier.width(64.dp))
                                }
                                HorizontalDivider(color = TerminalPalette.BorderSubtle)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun signedColor(text: String) = when {
    text.startsWith("+") -> TerminalPalette.Green
    text.startsWith("-") && text != "--" -> TerminalPalette.Coral
    else -> TerminalPalette.Muted
}

private fun buildEventCsv(e: RecordedTelemetryEvent): String {
    val header = "eventId,sourceType,symbol,timeframe,triggerTsMs,status,entryPrice,struct,tact,inv,crowd,trade,oiDeltaPct,flowDeltaPct,stage,missingFields\n"
    val n = e.numericValues
    val row = listOf(
        e.eventId,
        e.sourceType.label,
        e.symbol,
        e.timeframe.apiValue,
        e.triggerTimestampMs.toString(),
        if (e.missingFields.isNotEmpty()) "PARTIAL" else e.recordingStatus.label,
        ExportSchemaMetadata.formatCsvDouble(n["scanner.livePrice"]),
        ExportSchemaMetadata.formatCsvDouble(n["scanner.structuralDirectionScore"]),
        ExportSchemaMetadata.formatCsvDouble(n["scanner.tacticalDirectionScore"]),
        ExportSchemaMetadata.formatCsvDouble(n["scanner.inventoryScore"]),
        ExportSchemaMetadata.formatCsvDouble(n["scanner.crowdingRiskScore"]),
        ExportSchemaMetadata.formatCsvDouble(n["scanner.tradeabilityScore"]),
        ExportSchemaMetadata.formatCsvDouble(n["scanner.oiDeltaPercent"]),
        ExportSchemaMetadata.formatCsvDouble(n["scanner.ofDeltaPct"]),
        e.enumValues["scanner.confirmedStage"].orEmpty(),
        e.missingFields.joinToString("|")
    ).joinToString(",") { ExportSchemaMetadata.csvEscape(it) }
    return header + row + "\n"
}
