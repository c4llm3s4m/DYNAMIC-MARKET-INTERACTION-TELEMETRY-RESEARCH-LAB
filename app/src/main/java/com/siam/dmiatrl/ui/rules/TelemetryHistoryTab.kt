package com.siam.dmiatrl.ui.rules

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.siam.dmiatrl.chart.selection.ChartSelection
import com.siam.dmiatrl.rule.MatchMode
import com.siam.dmiatrl.rule.RuleCondition
import com.siam.dmiatrl.rule.ToleranceMode
import com.siam.dmiatrl.rule.ToleranceSpec
import com.siam.dmiatrl.telemetry.ConditionOperator
import com.siam.dmiatrl.telemetry.ObservationSourceType
import com.siam.dmiatrl.telemetry.SavedChartSnapshot
import com.siam.dmiatrl.telemetry.TelemetryAvailability
import com.siam.dmiatrl.telemetry.TelemetryFieldCatalog
import com.siam.dmiatrl.telemetry.TelemetryFieldDef
import com.siam.dmiatrl.telemetry.TelemetryFieldNamespace
import com.siam.dmiatrl.telemetry.TelemetryFieldTiming
import com.siam.dmiatrl.telemetry.TelemetryFieldType
import com.siam.dmiatrl.telemetry.TelemetryImportProgress
import com.siam.dmiatrl.telemetry.TelemetryImportSummary
import com.siam.dmiatrl.telemetry.TelemetrySnapshot
import com.siam.dmiatrl.ui.theme.BearRed
import com.siam.dmiatrl.ui.theme.BullGreen
import com.siam.dmiatrl.ui.theme.TabularNumStyle
import com.siam.dmiatrl.ui.theme.WarnAmber
import com.siam.dmiatrl.ui.utils.FormatUtils
import java.util.Locale

private enum class HistorySourceFilter(val label: String) {
    ALL("All"),
    CHART("Chart"),
    SCANNER("Scanner")
}

private sealed interface HistoryEntry {
    val sortKeyMs: Long
    val entryId: String

    data class Chart(val snap: SavedChartSnapshot) : HistoryEntry {
        override val sortKeyMs: Long = snap.barOpenTimeMs
        override val entryId: String = "chart:${snap.snapshotId}"
    }

    data class Scanner(val snap: TelemetrySnapshot) : HistoryEntry {
        override val sortKeyMs: Long = snap.barOpenTimeMs
        override val entryId: String = "scanner:${snap.observationId}"
    }
}

@Composable
fun TelemetryHistoryTab(
    history: List<TelemetrySnapshot>,
    chartSnapshots: List<SavedChartSnapshot>,
    activeSelection: ChartSelection?,
    filterByChartRange: Boolean,
    filterBySymbolTf: Boolean,
    dateFilterDays: Int,
    selectedObsIds: Set<String>,
    importProgress: TelemetryImportProgress,
    lastImportSummary: TelemetryImportSummary?,
    totalStoredCount: Int,
    totalChartSnapshotCount: Int,
    onToggleFilterSymbolTf: () -> Unit,
    onToggleFilterRange: () -> Unit,
    onSelectDateFilterDays: (Int) -> Unit,
    onTriggerImport: () -> Unit,
    onToggleSelectObs: (String) -> Unit,
    onDeleteChartSnapshot: (String) -> Unit,
    onSeedRuleFromChartSnapshot: (SavedChartSnapshot) -> Unit,
    onSeedCondition: (RuleCondition, String, String, com.siam.dmiatrl.data.model.Timeframe, Long, Long, TelemetryAvailability, String) -> Unit,
    modifier: Modifier = Modifier
) {
    var sourceFilter by remember { mutableStateOf(HistorySourceFilter.ALL) }
    var inspectingEntryId by remember { mutableStateOf<String?>(null) }
    var seedingScanner by remember { mutableStateOf<Pair<TelemetryFieldDef, TelemetrySnapshot>?>(null) }
    var seedingChart by remember { mutableStateOf<Pair<TelemetryFieldDef, SavedChartSnapshot>?>(null) }

    val entries = remember(history, chartSnapshots, sourceFilter) {
        val list = ArrayList<HistoryEntry>(history.size + chartSnapshots.size)
        if (sourceFilter != HistorySourceFilter.SCANNER) {
            chartSnapshots.forEach { list.add(HistoryEntry.Chart(it)) }
        }
        if (sourceFilter != HistorySourceFilter.CHART) {
            history.forEach { list.add(HistoryEntry.Scanner(it)) }
        }
        list.sortedByDescending { it.sortKeyMs }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header & Scanner CSV/ZIP Import
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "History: $totalChartSnapshotCount chart · $totalStoredCount scanner",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                )
                Text(
                    text = "Use Save Observation on chart selections. Import loads Scanner CSV v4 / ZIP.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Button(
                onClick = onTriggerImport,
                enabled = !importProgress.isImporting
            ) {
                Text(if (importProgress.isImporting) "Importing…" else "Import CSV/ZIP")
            }
        }

        if (importProgress.isImporting) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = "${importProgress.currentEntry} · ${importProgress.processedRows} read · ${importProgress.acceptedRows} added",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        lastImportSummary?.let { s ->
            Surface(
                color = if (s.isPartial || s.rejectedRows > 0) WarnAmber.copy(alpha = 0.12f) else BullGreen.copy(alpha = 0.10f),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, if (s.isPartial || s.rejectedRows > 0) WarnAmber else BullGreen),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "${s.sourceName}: ${s.headline}",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                    if (s.importedEntries.isNotEmpty()) {
                        Text(
                            text = "Imported: ${s.importedEntries.joinToString(", ")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (s.skippedEntries.isNotEmpty()) {
                        Text(
                            text = "Skipped sidecars: ${s.skippedEntries.take(4).joinToString(", ")}${if (s.skippedEntries.size > 4) "…" else ""}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (s.errorSamples.isNotEmpty()) {
                        Text(
                            text = s.errorSamples.first(),
                            style = MaterialTheme.typography.labelSmall,
                            color = BearRed
                        )
                    }
                }
            }
        }

        // Source + Scope Filters
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HistorySourceFilter.entries.forEach { src ->
                FilterChip(
                    selected = sourceFilter == src,
                    onClick = { sourceFilter = src },
                    label = { Text(src.label, style = MaterialTheme.typography.labelSmall) }
                )
            }
            FilterChip(
                selected = filterBySymbolTf,
                onClick = onToggleFilterSymbolTf,
                label = { Text("Active Sym/TF", style = MaterialTheme.typography.labelSmall) }
            )
            FilterChip(
                selected = filterByChartRange,
                onClick = onToggleFilterRange,
                enabled = activeSelection is ChartSelection.RangeSelection || activeSelection is ChartSelection.CandleSelection,
                label = { Text("Chart Range", style = MaterialTheme.typography.labelSmall) }
            )
            listOf(0 to "All Dates", 1 to "24h", 7 to "7d", 30 to "30d").forEach { (days, lbl) ->
                FilterChip(
                    selected = dateFilterDays == days,
                    onClick = { onSelectDateFilterDays(days) },
                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }

        if (selectedObsIds.size > 1) {
            Text(
                text = "${selectedObsIds.size} snapshots selected as provenance references (not inferred as a temporal sequence rule).",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        if (entries.isEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = when (sourceFilter) {
                        HistorySourceFilter.CHART -> "No recorded chart snapshots match the filter. Tap any candle or range on the chart to record OHLCV + RAVV/TSI/RIT values."
                        HistorySourceFilter.SCANNER -> "NO DATA — Import a PerpRadarScanner ML Harvest CSV v4 or ZIP archive. DMIATRL never synthesizes Scanner telemetry."
                        HistorySourceFilter.ALL -> "No snapshots yet. Tap any candle or range on the chart to record DMIATRL indicator values, or import a Scanner CSV/ZIP."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(14.dp)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(entries, key = { it.entryId }) { entry ->
                    val isInspected = inspectingEntryId == entry.entryId
                    when (entry) {
                        is HistoryEntry.Chart -> ChartSnapshotCard(
                            snap = entry.snap,
                            isChecked = entry.snap.snapshotId in selectedObsIds,
                            isInspected = isInspected,
                            onToggleExpand = { inspectingEntryId = if (isInspected) null else entry.entryId },
                            onToggleSelect = { onToggleSelectObs(entry.snap.snapshotId) },
                            onDelete = { onDeleteChartSnapshot(entry.snap.snapshotId) },
                            onCreateRuleFromSnap = { onSeedRuleFromChartSnapshot(entry.snap) },
                            onSeedField = { def -> seedingChart = def to entry.snap }
                        )
                        is HistoryEntry.Scanner -> ScannerSnapshotCard(
                            snap = entry.snap,
                            isChecked = entry.snap.observationId in selectedObsIds,
                            isInspected = isInspected,
                            onToggleExpand = { inspectingEntryId = if (isInspected) null else entry.entryId },
                            onToggleSelect = { onToggleSelectObs(entry.snap.observationId) },
                            onSeedField = { def -> seedingScanner = def to entry.snap }
                        )
                    }
                }
            }
        }
    }

    seedingScanner?.let { (field, snap) ->
        val rawVal = snap.displayValue(field.id) ?: ""
        SeedConditionDialog(
            field = field,
            rawVal = rawVal,
            numericVal = snap.getNumeric(field.id),
            enumVal = snap.getEnum(field.id),
            boolVal = snap.getBoolean(field.id),
            onAdd = { cond ->
                onSeedCondition(
                    cond,
                    snap.observationId,
                    snap.symbol,
                    snap.timeframe,
                    snap.barOpenTimeMs,
                    snap.barCloseTimeMs,
                    snap.availability,
                    snap.sourceName
                )
                seedingScanner = null
            },
            onDismiss = { seedingScanner = null }
        )
    }

    seedingChart?.let { (field, snap) ->
        val rawVal = snap.indicatorSnapshot.displayValue(field.id) ?: ""
        SeedConditionDialog(
            field = field,
            rawVal = rawVal,
            numericVal = snap.indicatorSnapshot.getNumeric(field.id),
            enumVal = snap.indicatorSnapshot.getEnum(field.id),
            boolVal = snap.indicatorSnapshot.getBoolean(field.id),
            onAdd = { cond ->
                onSeedCondition(
                    cond,
                    snap.snapshotId,
                    snap.symbol,
                    snap.timeframe,
                    snap.barOpenTimeMs,
                    snap.barCloseTimeMs,
                    if (snap.indicatorSnapshot.isEmpty) TelemetryAvailability.NO_DATA else snap.coverageStatus,
                    snap.sourceType.label
                )
                seedingChart = null
            },
            onDismiss = { seedingChart = null }
        )
    }
}

@Composable
private fun ChartSnapshotCard(
    snap: SavedChartSnapshot,
    isChecked: Boolean,
    isInspected: Boolean,
    onToggleExpand: () -> Unit,
    onToggleSelect: () -> Unit,
    onDelete: () -> Unit,
    onCreateRuleFromSnap: () -> Unit,
    onSeedField: (TelemetryFieldDef) -> Unit
) {
    val ind = snap.indicatorSnapshot
    val isLive = snap.sourceType == ObservationSourceType.DMIATRL_LIVE_CAPTURE
    val srcColor = if (isLive) WarnAmber else MaterialTheme.colorScheme.primary
    Surface(
        color = if (isChecked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(
            1.dp,
            if (isChecked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggleExpand() }
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Checkbox(
                        checked = isChecked,
                        onCheckedChange = { onToggleSelect() },
                        modifier = Modifier.size(32.dp)
                    )
                    Column {
                        Surface(
                            color = srcColor.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = snap.sourceType.label,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = srcColor,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                        Text(
                            text = "${snap.symbol} · ${snap.timeframe.label} · ${FormatUtils.formatTimestampUtc(snap.barOpenTimeMs)}",
                            style = MaterialTheme.typography.labelMedium.merge(TabularNumStyle).copy(fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = "${snap.selectionType} · ${if (snap.isClosed) "Closed" else "Forming"} · Saved ${FormatUtils.formatTimestampUtc(snap.capturedAtMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete observation", modifier = Modifier.size(16.dp), tint = BearRed)
                }
            }

            val adx = ind.getNumeric("dmiatrl.ravv.adx")?.let { String.format(Locale.US, "%.1f", it) } ?: "N/A"
            val tsi = ind.getNumeric("dmiatrl.tsi.tsi")?.let { String.format(Locale.US, "%.1f%%", it) } ?: "N/A"
            val rit = ind.getNumeric("dmiatrl.rit.rawMovePct")?.let { String.format(Locale.US, "%.2f%%", it) } ?: "N/A"
            val oiTxt = snap.oiContracts?.let { FormatUtils.formatVolume(it) } ?: "N/A"
            Text(
                text = "ADX: $adx · TSI: $tsi · RIT: $rit · OI: $oiTxt",
                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 32.dp, top = 2.dp)
            )

            if (isInspected) {
                Spacer(modifier = Modifier.height(6.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Coverage: ${snap.coverageStatus.label}",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (snap.coverageStatus == TelemetryAvailability.AVAILABLE) BullGreen else WarnAmber
                    )
                    OutlinedButton(onClick = onCreateRuleFromSnap) {
                        Text("Create Rule", style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (snap.missingFields.isNotEmpty()) {
                    Text(
                        text = "Missing: ${snap.missingFields.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = WarnAmber
                    )
                }
                Text(
                    text = "O ${snap.open} · H ${snap.high} · L ${snap.low} · C ${snap.close} · V ${snap.volume}",
                    style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (snap.oiContracts != null) {
                    Text(
                        text = "OI: ${snap.oiContracts} contracts (${snap.oiSource ?: "Binance"})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                listOf(
                    TelemetryFieldNamespace.RAVV,
                    TelemetryFieldNamespace.TSI,
                    TelemetryFieldNamespace.RIT
                ).forEach { ns ->
                    val fields = TelemetryFieldCatalog.supportedFields.filter {
                        it.namespace == ns && ind.hasValue(it.id)
                    }
                    if (fields.isNotEmpty()) {
                        Text(
                            text = ns.label.uppercase(),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                        )
                        fields.forEach { def ->
                            val rawVal = ind.displayValue(def.id) ?: "—"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${def.label}: $rawVal ${def.unit}".trim(),
                                    style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedButton(onClick = { onSeedField(def) }) {
                                    Text("+ Rule", style = MaterialTheme.typography.labelSmall)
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
private fun ScannerSnapshotCard(
    snap: TelemetrySnapshot,
    isChecked: Boolean,
    isInspected: Boolean,
    onToggleExpand: () -> Unit,
    onToggleSelect: () -> Unit,
    onSeedField: (TelemetryFieldDef) -> Unit
) {
    Surface(
        color = if (isChecked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(
            1.dp,
            if (isChecked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggleExpand() }
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Checkbox(
                        checked = isChecked,
                        onCheckedChange = { onToggleSelect() },
                        modifier = Modifier.size(32.dp)
                    )
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                color = BullGreen.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = ObservationSourceType.SCANNER_IMPORTED_CAPTURE.label,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = BullGreen,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                            Text(
                                text = "${snap.symbol} · ${snap.timeframe.label} · ${FormatUtils.formatTimestampUtc(snap.barOpenTimeMs)}",
                                style = MaterialTheme.typography.labelMedium.merge(TabularNumStyle).copy(fontWeight = FontWeight.SemiBold)
                            )
                        }
                        Text(
                            text = "Captured ${FormatUtils.formatTimestampUtc(snap.capturedAtMs)} (lag ${snap.captureLagMs / 1000L}s) · v${snap.schemaVersion}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = snap.availability.label,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = when (snap.availability) {
                        TelemetryAvailability.AVAILABLE -> BullGreen
                        TelemetryAvailability.PARTIAL -> WarnAmber
                        TelemetryAvailability.STALE -> WarnAmber
                        TelemetryAvailability.NO_DATA -> BearRed
                    }
                )
            }

            val stage = snap.getEnum("scanner.confirmedStage") ?: "—"
            val flow = snap.getEnum("scanner.ofActiveRegime") ?: "—"
            val sScore = snap.getNumeric("scanner.structuralDirectionScore")?.toInt()?.toString() ?: "—"
            val tScore = snap.getNumeric("scanner.tacticalDirectionScore")?.toInt()?.toString() ?: "—"
            Text(
                text = "Stage: $stage · Flow: $flow · S/T: $sScore/$tScore",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 32.dp, top = 2.dp)
            )

            if (isInspected) {
                Spacer(modifier = Modifier.height(6.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                Spacer(modifier = Modifier.height(6.dp))
                listOf(
                    TelemetryFieldTiming.CLOSED_BAR,
                    TelemetryFieldTiming.CAPTURE_SNAPSHOT,
                    TelemetryFieldTiming.PASSIVE_CONTEXT
                ).forEach { timing ->
                    val fieldsForTiming = TelemetryFieldCatalog.scannerCsvFields.filter {
                        it.timing == timing && snap.hasValue(it.id)
                    }
                    if (fieldsForTiming.isNotEmpty()) {
                        Text(
                            text = timing.label.uppercase(),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                        )
                        fieldsForTiming.forEach { def ->
                            val rawVal = snap.displayValue(def.id) ?: "—"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${def.label}: $rawVal ${def.unit}".trim(),
                                    style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedButton(onClick = { onSeedField(def) }) {
                                    Text("+ Rule", style = MaterialTheme.typography.labelSmall)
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
private fun SeedConditionDialog(
    field: TelemetryFieldDef,
    rawVal: String,
    numericVal: Double?,
    enumVal: String?,
    boolVal: Boolean?,
    onAdd: (RuleCondition) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedOp by remember { mutableStateOf(if (field.type == TelemetryFieldType.NUMBER) ConditionOperator.APPROX_EQ else ConditionOperator.EQ) }
    var useSimilarity by remember { mutableStateOf(field.type == TelemetryFieldType.NUMBER) }
    var tolTxt by remember { mutableStateOf(defaultToleranceFor(field).toString()) }
    var tolMode by remember { mutableStateOf(ToleranceMode.ABSOLUTE) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Seed Condition: ${field.label}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Reference value: $rawVal ${field.unit} (${field.timing.label})",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    field.supportedOperators.take(5).forEach { op ->
                        FilterChip(
                            selected = selectedOp == op,
                            onClick = {
                                selectedOp = op
                                useSimilarity = op == ConditionOperator.APPROX_EQ
                            },
                            label = { Text(op.symbol, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                if (field.type == TelemetryFieldType.NUMBER && useSimilarity) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        ToleranceMode.entries.forEach { m ->
                            FilterChip(
                                selected = tolMode == m,
                                onClick = { tolMode = m },
                                label = { Text(m.label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                        OutlinedTextField(
                            value = tolTxt,
                            onValueChange = { tolTxt = it },
                            label = { Text("Tol") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cond = when (field.type) {
                        TelemetryFieldType.NUMBER -> {
                            val refNum = numericVal ?: return@Button
                            val tolVal = tolTxt.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: defaultToleranceFor(field)
                            RuleCondition(
                                fieldId = field.id,
                                type = TelemetryFieldType.NUMBER,
                                operator = selectedOp,
                                numericValue = if (selectedOp == ConditionOperator.BETWEEN) null else refNum,
                                minValue = if (selectedOp == ConditionOperator.BETWEEN) refNum - tolVal else null,
                                maxValue = if (selectedOp == ConditionOperator.BETWEEN) refNum + tolVal else null,
                                matchMode = if (useSimilarity) MatchMode.SIMILARITY else MatchMode.EXACT,
                                tolerance = if (useSimilarity) ToleranceSpec(tolMode, tolVal, if (tolMode == ToleranceMode.PERCENT) "%" else field.unit) else null,
                                referenceValueRaw = rawVal
                            )
                        }
                        TelemetryFieldType.ENUM -> RuleCondition(
                            fieldId = field.id,
                            type = TelemetryFieldType.ENUM,
                            operator = selectedOp,
                            enumValue = enumVal ?: return@Button,
                            matchMode = MatchMode.EXACT,
                            referenceValueRaw = rawVal
                        )
                        TelemetryFieldType.BOOLEAN -> RuleCondition(
                            fieldId = field.id,
                            type = TelemetryFieldType.BOOLEAN,
                            operator = ConditionOperator.EQ,
                            booleanValue = boolVal ?: return@Button,
                            matchMode = MatchMode.EXACT,
                            referenceValueRaw = rawVal
                        )
                    }
                    onAdd(cond)
                }
            ) {
                Text("Add to Rule")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
