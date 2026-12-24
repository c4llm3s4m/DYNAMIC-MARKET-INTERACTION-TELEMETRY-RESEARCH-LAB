package com.siam.dmiatrl.ui.rules

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.harvester.RecordedTelemetryEvent
import com.siam.dmiatrl.harvester.RecordingStatus
import com.siam.dmiatrl.rule.MatchMode
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleAnchorProvenance
import com.siam.dmiatrl.rule.RuleCondition
import com.siam.dmiatrl.rule.RuleConditionGroup
import com.siam.dmiatrl.rule.RuleDirection
import com.siam.dmiatrl.rule.RuleLogicOp
import com.siam.dmiatrl.telemetry.ConditionOperator
import com.siam.dmiatrl.telemetry.ObservationSourceType
import com.siam.dmiatrl.telemetry.SavedChartSnapshot
import com.siam.dmiatrl.telemetry.TelemetryAvailability
import com.siam.dmiatrl.telemetry.TelemetryFieldCatalog
import com.siam.dmiatrl.telemetry.TelemetryFieldType
import com.siam.dmiatrl.telemetry.TelemetryImportProgress
import com.siam.dmiatrl.telemetry.TelemetryImportSummary
import com.siam.dmiatrl.telemetry.TelemetrySnapshot
import com.siam.dmiatrl.ui.theme.BearRed
import com.siam.dmiatrl.ui.theme.BullGreen
import com.siam.dmiatrl.ui.theme.TabularNumStyle
import com.siam.dmiatrl.ui.theme.WarnAmber
import com.siam.dmiatrl.ui.utils.FormatUtils
import java.util.UUID

/** Unified display row preserving exact source provenance — never silently merges records. */
private data class UnifiedHistoryRow(
    val id: String,
    val sourceType: ObservationSourceType,
    val symbol: String,
    val timeframe: Timeframe,
    val timestampMs: Long,
    val isClosed: Boolean?,
    val ruleId: String? = null,
    val ruleRevision: Int? = null,
    val ruleName: String? = null,
    val direction: RuleDirection? = null,
    val recordingStatus: RecordingStatus? = null,
    val availability: TelemetryAvailability,
    val summaryLine: String,
    val missingInfo: String?,
    val numericValues: Map<String, Double>,
    val enumValues: Map<String, String>,
    val booleanValues: Map<String, Boolean>,
    val recordedEvent: RecordedTelemetryEvent? = null
)

@Composable
fun HistoryTab(
    currentSymbol: String,
    currentTimeframe: Timeframe,
    scannerHistory: List<TelemetrySnapshot>,
    chartSnapshots: List<SavedChartSnapshot>,
    ruleEvents: List<RecordedTelemetryEvent>,
    independentObs: List<RecordedTelemetryEvent>,
    filterBySymTf: Boolean,
    dateFilterDays: Int,
    importProgress: TelemetryImportProgress,
    lastImportSummary: TelemetryImportSummary?,
    onToggleSymTf: () -> Unit,
    onSetDateFilterDays: (Int) -> Unit,
    onImportCsvZip: () -> Unit,
    onSeedRuleFromRows: (ResearchRule) -> Unit,
    modifier: Modifier = Modifier
) {
    var sourceFilter by remember { mutableStateOf<ObservationSourceType?>(null) }
    var dirFilter by remember { mutableStateOf<RuleDirection?>(null) }
    var statusFilter by remember { mutableStateOf<RecordingStatus?>(null) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var inspectingEvent by remember { mutableStateOf<RecordedTelemetryEvent?>(null) }

    val allRows = remember(scannerHistory, chartSnapshots, ruleEvents, independentObs) {
        val list = ArrayList<UnifiedHistoryRow>()
        for (s in scannerHistory) {
            val st = s.getEnum("scanner.confirmedStage") ?: "—"
            val fl = s.getEnum("scanner.ofActiveRegime") ?: "—"
            list.add(
                UnifiedHistoryRow(
                    id = "scan-${s.observationId}",
                    sourceType = ObservationSourceType.SCANNER_IMPORTED_CAPTURE,
                    symbol = s.symbol,
                    timeframe = s.timeframe,
                    timestampMs = s.capturedAtMs,
                    isClosed = s.latestClosedIsLastCandle,
                    availability = s.availability,
                    summaryLine = "$st · $fl · src=${s.sourceName}",
                    missingInfo = if (s.missingFieldIds.isNotEmpty()) "${s.missingFieldIds.size} missing" else null,
                    numericValues = s.numericValues,
                    enumValues = s.enumValues,
                    booleanValues = s.booleanValues
                )
            )
        }
        for (c in chartSnapshots) {
            val tsi = c.indicatorSnapshot.getNumeric("dmiatrl.tsi.tsi")?.let { "TSI %.1f%%".format(it) } ?: "TSI N/A"
            val rit = c.indicatorSnapshot.getNumeric("dmiatrl.rit.rawMovePct")?.let { "RIT %.2f%%".format(it) } ?: "RIT N/A"
            list.add(
                UnifiedHistoryRow(
                    id = "chart-${c.snapshotId}",
                    sourceType = c.sourceType,
                    symbol = c.symbol,
                    timeframe = c.timeframe,
                    timestampMs = c.barOpenTimeMs,
                    isClosed = c.isClosed,
                    availability = c.coverageStatus,
                    summaryLine = "O:${c.open} C:${c.close} · $tsi · $rit",
                    missingInfo = c.missingFields.takeIf { it.isNotEmpty() }?.joinToString(", "),
                    numericValues = c.indicatorSnapshot.numericValues,
                    enumValues = c.indicatorSnapshot.enumValues,
                    booleanValues = c.indicatorSnapshot.booleanValues
                )
            )
        }
        for (e in ruleEvents) {
            val head = if (e.ruleName != null) "${e.ruleName} (rev ${e.ruleRevision ?: "?"}) · " else ""
            list.add(
                UnifiedHistoryRow(
                    id = "ev-${e.eventId}",
                    sourceType = e.sourceType,
                    symbol = e.symbol,
                    timeframe = e.timeframe,
                    timestampMs = e.triggerTimestampMs,
                    isClosed = e.isClosed,
                    ruleId = e.ruleId,
                    ruleRevision = e.ruleRevision,
                    ruleName = e.ruleName,
                    direction = e.direction,
                    recordingStatus = e.recordingStatus,
                    availability = e.availability,
                    summaryLine = "${head}pre=${e.preTriggerPoints.size} post=${e.postTriggerPoints.size} · ${e.configTag}",
                    missingInfo = e.missingFields.takeIf { it.isNotEmpty() }?.joinToString(", "),
                    numericValues = e.numericValues,
                    enumValues = e.enumValues,
                    booleanValues = e.booleanValues,
                    recordedEvent = e
                )
            )
        }
        for (e in independentObs) {
            list.add(
                UnifiedHistoryRow(
                    id = "ih-${e.eventId}",
                    sourceType = ObservationSourceType.INDEPENDENT_HARVEST,
                    symbol = e.symbol,
                    timeframe = e.timeframe,
                    timestampMs = e.triggerTimestampMs,
                    isClosed = e.isClosed,
                    recordingStatus = e.recordingStatus,
                    availability = e.availability,
                    summaryLine = "Native harvest · ${e.numericValues.size} nums · ${e.configTag}",
                    missingInfo = e.missingFields.takeIf { it.isNotEmpty() }?.joinToString(", "),
                    numericValues = e.numericValues,
                    enumValues = e.enumValues,
                    booleanValues = e.booleanValues,
                    recordedEvent = e
                )
            )
        }
        list.sortedByDescending { it.timestampMs }
    }

    val filtered = remember(allRows, sourceFilter, dirFilter, statusFilter) {
        allRows.filter { row ->
            (sourceFilter == null || row.sourceType == sourceFilter) &&
                (dirFilter == null || row.direction == dirFilter) &&
                (statusFilter == null || row.recordingStatus == statusFilter)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Controls & Filters
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = onImportCsvZip) {
                    Text("Import CSV / ZIP", style = MaterialTheme.typography.labelSmall)
                }
                FilterChip(
                    selected = filterBySymTf,
                    onClick = onToggleSymTf,
                    label = { Text(if (filterBySymTf) "$currentSymbol ${currentTimeframe.label}" else "All Markets", style = MaterialTheme.typography.labelSmall) }
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "${filtered.size} rows",
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (importProgress.isImporting) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = "Importing ${importProgress.currentEntry}… accepted ${importProgress.acceptedRows} / rejected ${importProgress.rejectedRows}",
                    style = MaterialTheme.typography.labelSmall
                )
            } else if (lastImportSummary != null) {
                Text(
                    text = "Last import: ${lastImportSummary.acceptedRows} accepted, ${lastImportSummary.duplicateRows} dup, ${lastImportSummary.rejectedRows} rejected (${lastImportSummary.sourceName})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Source filters
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = sourceFilter == null,
                    onClick = { sourceFilter = null },
                    label = { Text("All Sources", style = MaterialTheme.typography.labelSmall) }
                )
                ObservationSourceType.entries.forEach { src ->
                    FilterChip(
                        selected = sourceFilter == src,
                        onClick = { sourceFilter = if (sourceFilter == src) null else src },
                        label = { Text(shortSourceLabel(src), style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            // Date + Direction + Status filters
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(0 to "All time", 1 to "24h", 7 to "7d", 30 to "30d").forEach { (days, label) ->
                    FilterChip(
                        selected = dateFilterDays == days,
                        onClick = { onSetDateFilterDays(days) },
                        label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                    )
                }
                RuleDirection.entries.forEach { d ->
                    FilterChip(
                        selected = dirFilter == d,
                        onClick = { dirFilter = if (dirFilter == d) null else d },
                        label = { Text(d.label, style = MaterialTheme.typography.labelSmall) }
                    )
                }
                listOf(RecordingStatus.COMPLETE, RecordingStatus.COLLECTING_POST, RecordingStatus.INTERRUPTED).forEach { st ->
                    FilterChip(
                        selected = statusFilter == st,
                        onClick = { statusFilter = if (statusFilter == st) null else st },
                        label = { Text(st.label, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            if (selectedIds.isNotEmpty()) {
                val chosen = filtered.filter { it.id in selectedIds }
                Button(
                    onClick = {
                        if (chosen.isNotEmpty()) {
                            onSeedRuleFromRows(seedRuleFromHistoryRows(chosen))
                            selectedIds = emptySet()
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Seed New Rule from ${chosen.size} Selected Row(s) (No auto-enable)")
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
                Text("No matching observations", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Save observations from the chart, run Capture Now / Harvest, or import a PerpRadarScanner ML Harvest CSV/ZIP.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filtered, key = { it.id }) { row ->
                    val checked = row.id in selectedIds
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { on ->
                                    selectedIds = if (on) selectedIds + row.id else selectedIds - row.id
                                }
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    BadgePill(shortSourceLabel(row.sourceType), sourceColor(row.sourceType))
                                    row.direction?.let {
                                        BadgePill(
                                            it.label,
                                            when (it) {
                                                RuleDirection.BULLISH -> BullGreen
                                                RuleDirection.BEARISH -> BearRed
                                                RuleDirection.NEUTRAL -> MaterialTheme.colorScheme.primary
                                            }
                                        )
                                    }
                                    row.recordingStatus?.let {
                                        BadgePill(it.label, if (it == RecordingStatus.INTERRUPTED) WarnAmber else BullGreen)
                                    }
                                }
                                Text(
                                    text = "${row.symbol} · ${row.timeframe.label} · ${FormatUtils.formatTimestampUtc(row.timestampMs)}" +
                                        (row.isClosed?.let { if (it) " (Closed)" else " (Forming)" } ?: ""),
                                    style = MaterialTheme.typography.labelMedium.merge(TabularNumStyle).copy(fontWeight = FontWeight.SemiBold)
                                )
                                Text(
                                    text = row.summaryLine,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (row.missingInfo != null) {
                                    Text(
                                        text = "Missing: ${row.missingInfo}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = WarnAmber
                                    )
                                }
                                if (row.recordedEvent != null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End
                                    ) {
                                        OutlinedButton(onClick = { inspectingEvent = row.recordedEvent }) {
                                            Text("Trajectory", style = MaterialTheme.typography.labelSmall)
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

    val targetEv = inspectingEvent
    if (targetEv != null) {
        TrajectoryDialog(
            event = targetEv,
            onDismiss = { inspectingEvent = null }
        )
    }
}

private fun shortSourceLabel(src: ObservationSourceType): String = when (src) {
    ObservationSourceType.SCANNER_IMPORTED_CAPTURE -> "SCANNER CSV"
    ObservationSourceType.DMIATRL_HISTORICAL_RECONSTRUCTION -> "CHART HIST"
    ObservationSourceType.DMIATRL_LIVE_CAPTURE -> "CHART LIVE"
    ObservationSourceType.RULE_TRIGGERED_CAPTURE -> "RULE TRIGGER"
    ObservationSourceType.INDEPENDENT_HARVEST -> "INDEP HARVEST"
}

private fun sourceColor(src: ObservationSourceType): Color = when (src) {
    ObservationSourceType.SCANNER_IMPORTED_CAPTURE -> Color(0xFF42A5F5)
    ObservationSourceType.DMIATRL_HISTORICAL_RECONSTRUCTION -> Color(0xFFAB47BC)
    ObservationSourceType.DMIATRL_LIVE_CAPTURE -> BullGreen
    ObservationSourceType.RULE_TRIGGERED_CAPTURE -> WarnAmber
    ObservationSourceType.INDEPENDENT_HARVEST -> Color(0xFF26A69A)
}

/**
 * Explicitly seeds a disabled [ResearchRule] draft from selected chronological observations
 * using reference values from the latest selected row WITHOUT creating sequence-matching logic
 * or enabling monitoring automatically.
 */
private fun seedRuleFromHistoryRows(rows: List<UnifiedHistoryRow>): ResearchRule {
    val sorted = rows.sortedBy { it.timestampMs }
    val latest = sorted.last()
    val conditions = ArrayList<RuleCondition>()

    // Seed up to 4 verified supported fields present on the reference row (never RAVV).
    val candidateNums = listOf(
        "scanner.structuralDirectionScore",
        "scanner.tacticalDirectionScore",
        "scanner.inventoryScore",
        "scanner.crowdingRiskScore",
        "scanner.tradeabilityScore",
        "dmiatrl.tsi.tsi",
        "dmiatrl.rit.rawMovePct"
    )
    for (fid in candidateNums) {
        val v = latest.numericValues[fid]?.takeIf { it.isFinite() } ?: continue
        val def = TelemetryFieldCatalog.findById(fid) ?: continue
        if (!def.supported) continue
        conditions.add(
            RuleCondition(
                fieldId = fid,
                type = TelemetryFieldType.NUMBER,
                operator = ConditionOperator.GTE,
                numericValue = v,
                matchMode = MatchMode.EXACT,
                referenceValueRaw = v.toString()
            )
        )
        if (conditions.size >= 4) break
    }
    latest.enumValues["scanner.confirmedStage"]?.let { stage ->
        conditions.add(
            RuleCondition(
                fieldId = "scanner.confirmedStage",
                type = TelemetryFieldType.ENUM,
                operator = ConditionOperator.EQ,
                enumValue = stage,
                referenceValueRaw = stage
            )
        )
    }

    return ResearchRule(
        id = UUID.randomUUID().toString(),
        name = "Rule from ${latest.symbol} ${latest.timeframe.label}",
        revision = 1,
        enabled = false,
        direction = RuleDirection.NEUTRAL,
        symbolScope = latest.symbol,
        timeframeScope = latest.timeframe,
        rootLogic = RuleLogicOp.AND,
        groups = listOf(RuleConditionGroup(id = "grp-1", logic = RuleLogicOp.AND, conditions = conditions)),
        provenance = RuleAnchorProvenance(
            selectionType = if (sorted.size > 1) "HISTORY_MULTI" else "HISTORY_SINGLE",
            symbol = latest.symbol,
            timeframe = latest.timeframe,
            anchorStartMs = sorted.first().timestampMs,
            anchorEndMs = latest.timestampMs,
            selectedObservationIds = sorted.map { it.id },
            telemetryAvailability = latest.availability,
            sourceSummary = sorted.joinToString(",") { it.sourceType.label }.take(120)
        ),
        notes = "Seeded from ${sorted.size} history row(s); adjust thresholds/operators manually."
    )
}
