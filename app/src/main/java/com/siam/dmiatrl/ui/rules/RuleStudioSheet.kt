package com.siam.dmiatrl.ui.rules

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.siam.dmiatrl.chart.selection.ChartSelection
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleAnchorProvenance
import com.siam.dmiatrl.rule.RuleDirection
import com.siam.dmiatrl.rule.RuleJsonCodec
import com.siam.dmiatrl.rule.SavedRuleRecord
import com.siam.dmiatrl.telemetry.SavedChartSnapshot
import com.siam.dmiatrl.telemetry.TelemetryAlignmentResult
import com.siam.dmiatrl.telemetry.TelemetryAvailability
import com.siam.dmiatrl.telemetry.TelemetryImportProgress
import com.siam.dmiatrl.telemetry.TelemetryImportSummary
import com.siam.dmiatrl.telemetry.TelemetrySnapshot
import com.siam.dmiatrl.ui.theme.BearRed
import com.siam.dmiatrl.ui.theme.BullGreen
import com.siam.dmiatrl.ui.theme.WarnAmber
import com.siam.dmiatrl.ui.utils.FormatUtils

enum class RuleStudioTab(val label: String) {
    VISUAL("Visual"),
    JSON("JSON"),
    HISTORY("History"),
    SAVED("Saved")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RuleStudioSheet(
    initialDraft: ResearchRule,
    isEditingExisting: Boolean,
    savedRules: List<SavedRuleRecord>,
    activeSelection: ChartSelection?,
    alignment: TelemetryAlignmentResult?,
    history: List<TelemetrySnapshot>,
    chartSnapshots: List<SavedChartSnapshot>,
    filterBySymbolTf: Boolean,
    filterByChartRange: Boolean,
    dateFilterDays: Int,
    importProgress: TelemetryImportProgress,
    lastImportSummary: TelemetryImportSummary?,
    totalStoredCount: Int,
    totalChartSnapshotCount: Int,
    feedbackMessage: String?,
    onToggleFilterSymbolTf: () -> Unit,
    onToggleFilterRange: () -> Unit,
    onSelectDateFilterDays: (Int) -> Unit,
    onTriggerImport: () -> Unit,
    onDeleteChartSnapshot: (String) -> Unit,
    onSave: (ResearchRule, Boolean) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onOpenSavedRule: (ResearchRule) -> Unit,
    onClearFeedback: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by remember { mutableStateOf(RuleStudioTab.VISUAL) }
    var draft by remember(initialDraft.id, initialDraft.revision) { mutableStateOf(initialDraft) }
    var editingExisting by remember(initialDraft.id) { mutableStateOf(isEditingExisting) }
    var baselineJson by remember(initialDraft.id, initialDraft.revision) {
        mutableStateOf(RuleJsonCodec.encode(initialDraft))
    }
    var jsonSyncToken by remember { mutableIntStateOf(0) }
    var showDiscardDialog by remember { mutableStateOf(false) }

    val isDirty = remember(draft, baselineJson) { RuleJsonCodec.encode(draft) != baselineJson }
    val selectedObsIds = remember(draft.provenance) {
        draft.provenance?.selectedObservationIds?.toSet().orEmpty()
    }
    val activeSnapshot = remember(alignment, selectedObsIds, history) {
        alignment?.snapshots?.lastOrNull()
            ?: history.firstOrNull { it.observationId in selectedObsIds }
    }

    fun requestClose() {
        if (isDirty) showDiscardDialog = true else onDismiss()
    }

    ModalBottomSheet(
        onDismissRequest = ::requestClose,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Rule Studio",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = "rev ${draft.revision}${if (isDirty) "*" else ""}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = buildString {
                            append("Hypothesis: ${draft.direction.label}")
                            append(" · ${draft.symbolScope ?: "Any Sym"} ${draft.timeframeScope?.label ?: "Any TF"}")
                            append(" · ${draft.activeConditionCount} active cond")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = ::requestClose) {
                    Icon(Icons.Default.Close, contentDescription = "Close Rule Studio")
                }
            }

            // Name + Direction + Source Availability compact header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = draft.name,
                        onValueChange = { draft = draft.copy(name = it) },
                        label = { Text("Rule Name") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RuleDirection.entries.forEach { dir ->
                        val activeColor = when (dir) {
                            RuleDirection.BULLISH -> BullGreen
                            RuleDirection.BEARISH -> BearRed
                            RuleDirection.NEUTRAL -> MaterialTheme.colorScheme.primary
                        }
                        FilterChip(
                            selected = draft.direction == dir,
                            onClick = { draft = draft.copy(direction = dir) },
                            label = {
                                Text(
                                    text = dir.label,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (draft.direction == dir) activeColor else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    alignment?.let { al ->
                        Surface(
                            color = availabilityColor(al.availability).copy(alpha = 0.16f),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = al.availability.label,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = availabilityColor(al.availability),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
                alignment?.let { al ->
                    Text(
                        text = al.message,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2
                    )
                }
                feedbackMessage?.let { msg ->
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onClearFeedback() }
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // Tabs
            PrimaryTabRow(selectedTabIndex = selectedTab.ordinal) {
                RuleStudioTab.entries.forEach { tab ->
                    Tab(
                        selected = selectedTab == tab,
                        onClick = {
                            if (tab == RuleStudioTab.JSON) jsonSyncToken++
                            selectedTab = tab
                        },
                        text = {
                            val label = if (tab == RuleStudioTab.SAVED) "Saved (${savedRules.size})" else tab.label
                            Text(label, style = MaterialTheme.typography.labelMedium)
                        }
                    )
                }
            }

            // Body
            Column(modifier = Modifier.weight(1f)) {
                when (selectedTab) {
                    RuleStudioTab.VISUAL -> VisualConditionBuilderTab(
                        draft = draft,
                        activeSnapshot = activeSnapshot,
                        indicatorSnapshot = alignment?.indicatorSnapshot,
                        onDraftChange = { draft = it }
                    )
                    RuleStudioTab.JSON -> JsonRuleEditorTab(
                        draft = draft,
                        externalSyncToken = jsonSyncToken,
                        onApplyValidRule = { valid -> draft = valid }
                    )
                    RuleStudioTab.HISTORY -> TelemetryHistoryTab(
                        history = history,
                        chartSnapshots = chartSnapshots,
                        activeSelection = activeSelection,
                        filterByChartRange = filterByChartRange,
                        filterBySymbolTf = filterBySymbolTf,
                        dateFilterDays = dateFilterDays,
                        selectedObsIds = selectedObsIds,
                        importProgress = importProgress,
                        lastImportSummary = lastImportSummary,
                        totalStoredCount = totalStoredCount,
                        totalChartSnapshotCount = totalChartSnapshotCount,
                        onToggleFilterSymbolTf = onToggleFilterSymbolTf,
                        onToggleFilterRange = onToggleFilterRange,
                        onSelectDateFilterDays = onSelectDateFilterDays,
                        onTriggerImport = onTriggerImport,
                        onToggleSelectObs = { obsId ->
                            val currentIds = draft.provenance?.selectedObservationIds.orEmpty()
                            val nextIds = if (obsId in currentIds) currentIds - obsId else currentIds + obsId
                            val prov = (draft.provenance ?: activeSelection?.let {
                                RuleAnchorProvenance.fromSelection(
                                    it,
                                    nextIds,
                                    alignment?.availability ?: TelemetryAvailability.AVAILABLE
                                )
                            } ?: RuleAnchorProvenance(
                                selectionType = "HISTORY",
                                symbol = draft.symbolScope ?: "",
                                timeframe = draft.timeframeScope ?: com.siam.dmiatrl.data.model.Timeframe.DEFAULT,
                                selectedObservationIds = nextIds,
                                telemetryAvailability = TelemetryAvailability.AVAILABLE
                            )).copy(selectedObservationIds = nextIds)
                            draft = draft.copy(provenance = prov)
                        },
                        onDeleteChartSnapshot = onDeleteChartSnapshot,
                        onSeedRuleFromChartSnapshot = { snap ->
                            draft = draft.copy(
                                symbolScope = snap.symbol,
                                timeframeScope = snap.timeframe,
                                provenance = RuleAnchorProvenance(
                                    selectionType = snap.selectionType,
                                    symbol = snap.symbol,
                                    timeframe = snap.timeframe,
                                    anchorStartMs = snap.rangeStartMs ?: snap.barOpenTimeMs,
                                    anchorEndMs = snap.rangeEndMs ?: snap.barCloseTimeMs,
                                    anchorPrice = snap.close,
                                    selectedObservationIds = listOf(snap.snapshotId),
                                    telemetryAvailability = snap.coverageStatus,
                                    sourceSummary = snap.sourceType.label
                                )
                            )
                            jsonSyncToken++
                            selectedTab = RuleStudioTab.VISUAL
                        },
                        onSeedCondition = { cond, obsId, sym, tf, startMs, endMs, avail, srcName ->
                            val baseIds = (draft.provenance?.selectedObservationIds.orEmpty() + obsId).distinct()
                            val prov = (draft.provenance ?: RuleAnchorProvenance(
                                selectionType = srcName,
                                symbol = sym,
                                timeframe = tf,
                                anchorStartMs = startMs,
                                anchorEndMs = endMs,
                                selectedObservationIds = baseIds,
                                telemetryAvailability = avail,
                                sourceSummary = srcName
                            )).copy(selectedObservationIds = baseIds)
                            val updatedGroups = if (draft.groups.isEmpty()) {
                                listOf(com.siam.dmiatrl.rule.RuleConditionGroup(conditions = listOf(cond)))
                            } else {
                                draft.groups.mapIndexed { idx, g ->
                                    if (idx == 0) g.copy(conditions = g.conditions + cond) else g
                                }
                            }
                            draft = draft.copy(
                                symbolScope = draft.symbolScope ?: sym,
                                timeframeScope = draft.timeframeScope ?: tf,
                                groups = updatedGroups,
                                provenance = prov
                            )
                            jsonSyncToken++
                            selectedTab = RuleStudioTab.VISUAL
                        }
                    )
                    RuleStudioTab.SAVED -> SavedRulesTab(
                        savedRules = savedRules,
                        onOpen = { rec ->
                            rec.rule?.let {
                                draft = it
                                editingExisting = true
                                baselineJson = RuleJsonCodec.encode(it)
                                jsonSyncToken++
                                onOpenSavedRule(it)
                                selectedTab = RuleStudioTab.VISUAL
                            }
                        },
                        onDuplicate = onDuplicate,
                        onDelete = onDelete
                    )
                }
            }

            // Bottom Action Bar
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (editingExisting) {
                    OutlinedButton(onClick = { onDuplicate(draft.id) }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Duplicate", modifier = Modifier.size(16.dp))
                    }
                    OutlinedButton(onClick = { onDelete(draft.id) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", modifier = Modifier.size(16.dp), tint = BearRed)
                    }
                }
                OutlinedButton(onClick = ::requestClose, modifier = Modifier.weight(1f)) {
                    Text("Cancel")
                }
                Button(
                    onClick = { onSave(draft, editingExisting) },
                    modifier = Modifier.weight(1.3f)
                ) {
                    Text(if (editingExisting) "Save Update" else "Save Rule")
                }
            }
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text("Discard unsaved changes?") },
            text = { Text("You have unsaved edits in '${draft.name}'. Closing will discard them.") },
            confirmButton = {
                TextButton(onClick = {
                    showDiscardDialog = false
                    onDismiss()
                }) {
                    Text("Discard", color = BearRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) { Text("Keep Editing") }
            }
        )
    }
}

@Composable
private fun SavedRulesTab(
    savedRules: List<SavedRuleRecord>,
    onOpen: (SavedRuleRecord) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit
) {
    if (savedRules.isEmpty()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "No saved rules yet. Create one in Visual, JSON, or History and tap Save.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(savedRules, key = { it.id }) { rec ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, if (rec.isMalformed) BearRed else MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !rec.isMalformed) { onOpen(rec) }
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = rec.name,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                        )
                        if (rec.isMalformed) {
                            Text(
                                text = "Malformed rule (isolated safely): ${rec.parseError}",
                                style = MaterialTheme.typography.labelSmall,
                                color = BearRed
                            )
                        } else {
                            val r = rec.rule!!
                            Text(
                                text = "${r.direction.label} · rev ${r.revision} · ${r.activeConditionCount} cond · ${FormatUtils.formatTimestampUtc(rec.updatedAtMs)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (!rec.isMalformed) {
                        IconButton(onClick = { onDuplicate(rec.id) }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Duplicate", modifier = Modifier.size(16.dp))
                        }
                    }
                    IconButton(onClick = { onDelete(rec.id) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", modifier = Modifier.size(16.dp), tint = BearRed)
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

private fun availabilityColor(avail: TelemetryAvailability) = when (avail) {
    TelemetryAvailability.AVAILABLE -> BullGreen
    TelemetryAvailability.PARTIAL -> WarnAmber
    TelemetryAvailability.STALE -> WarnAmber
    TelemetryAvailability.NO_DATA -> BearRed
}
