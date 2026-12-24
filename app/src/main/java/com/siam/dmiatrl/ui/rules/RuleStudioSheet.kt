package com.siam.dmiatrl.ui.rules

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.harvester.HarvestSessionConfig
import com.siam.dmiatrl.harvester.HarvestSessionState
import com.siam.dmiatrl.harvester.HarvesterStorageStats
import com.siam.dmiatrl.harvester.RecordedTelemetryEvent
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleRevisionSnapshot
import com.siam.dmiatrl.rule.RuleSkipSnapshot
import com.siam.dmiatrl.rule.RuleValidator
import com.siam.dmiatrl.rule.SavedRuleRecord
import com.siam.dmiatrl.telemetry.SavedChartSnapshot
import com.siam.dmiatrl.telemetry.TelemetryImportProgress
import com.siam.dmiatrl.telemetry.TelemetryImportSummary
import com.siam.dmiatrl.telemetry.TelemetrySnapshot
import com.siam.dmiatrl.ui.theme.BearRed
import com.siam.dmiatrl.ui.theme.BullGreen

enum class RuleStudioTab(val label: String) {
    CREATE("Create"),
    MY_RULES("My Rules"),
    HARVEST("Harvest"),
    HISTORY("History")
}

private enum class CreateSubMode(val label: String) {
    VISUAL("Visual"),
    JSON("JSON"),
    HISTORY("History")
}

/**
 * Integrated 4-section **Rule Studio** dialog sheet designed to stay crisp and resizable
 * on Xiaomi Pad 6 portrait and `sw600dp+` tablet configurations.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RuleStudioSheet(
    initialTab: RuleStudioTab,
    initialDraft: ResearchRule,
    currentSymbol: String,
    currentTimeframe: Timeframe,
    hasLiveTelemetry: Boolean,
    rules: List<SavedRuleRecord>,
    scannerHistory: List<TelemetrySnapshot>,
    chartSnapshots: List<SavedChartSnapshot>,
    ruleEvents: List<RecordedTelemetryEvent>,
    independentObs: List<RecordedTelemetryEvent>,
    sessions: List<HarvestSessionState>,
    storageStats: HarvesterStorageStats,
    skipSnapshots: Map<String, RuleSkipSnapshot> = emptyMap(),
    diskLowWarning: String? = null,
    harvesterNotice: String?,
    filterBySymTf: Boolean,
    dateFilterDays: Int,
    importProgress: TelemetryImportProgress,
    lastImportSummary: TelemetryImportSummary?,
    onSaveRule: (ResearchRule, Boolean) -> Unit,
    onToggleRuleEnabled: (String, Boolean) -> Unit,
    onDuplicateRule: (String) -> Unit,
    onDeleteRule: (String) -> Unit,
    onLoadRevisions: suspend (String) -> List<RuleRevisionSnapshot>,
    onCaptureNow: () -> Unit,
    onStartCaptureWhen: (ResearchRule, List<String>, List<Timeframe>, HarvestSessionConfig) -> Unit,
    onStartIndependent: (List<String>, List<Timeframe>, HarvestSessionConfig) -> Unit,
    onStopSession: (String) -> Unit,
    onPruneIndependent: (Int) -> Unit,
    onExportCsv: () -> Unit,
    onExportJson: () -> Unit,
    onToggleSymTf: () -> Unit,
    onSetDateFilterDays: (Int) -> Unit,
    onImportCsvZip: () -> Unit,
    onDismiss: () -> Unit
) {
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    var createMode by remember { mutableStateOf(CreateSubMode.VISUAL) }
    var draft by remember(initialDraft) { mutableStateOf(initialDraft) }
    var editingExistingId by remember(initialDraft) {
        mutableStateOf(rules.firstOrNull { it.id == initialDraft.id }?.id)
    }
    var dirty by remember(initialDraft) { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }

    val validation = remember(draft) { RuleValidator.validate(draft) }
    val eventCountsByRuleId = remember(ruleEvents) {
        ruleEvents.mapNotNull { it.ruleId }.groupingBy { it }.eachCount()
    }

    Dialog(
        onDismissRequest = { if (dirty) confirmDiscard = true else onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .fillMaxHeight(0.92f),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.background,
            tonalElevation = 4.dp
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "Rule Studio",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                        )
                        Text(
                            text = "$currentSymbol · ${currentTimeframe.label} · ${rules.size} rule(s) · RAVV excluded",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { if (dirty) confirmDiscard = true else onDismiss() }) {
                        Icon(Icons.Default.Close, contentDescription = "Close Rule Studio")
                    }
                }

                // 4 Main Tabs
                PrimaryTabRow(selectedTabIndex = activeTab.ordinal) {
                    RuleStudioTab.entries.forEach { tab ->
                        Tab(
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                            text = {
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1
                                )
                            }
                        )
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (activeTab) {
                        RuleStudioTab.CREATE -> {
                            Column(modifier = Modifier.fillMaxSize()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    CreateSubMode.entries.forEach { m ->
                                        FilterChip(
                                            selected = createMode == m,
                                            onClick = {
                                                if (m == CreateSubMode.HISTORY) {
                                                    activeTab = RuleStudioTab.HISTORY
                                                } else {
                                                    createMode = m
                                                }
                                            },
                                            label = { Text(m.label, style = MaterialTheme.typography.labelSmall) }
                                        )
                                    }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                                Box(modifier = Modifier.weight(1f)) {
                                    when (createMode) {
                                        CreateSubMode.VISUAL, CreateSubMode.HISTORY -> CreateVisualBuilderTab(
                                            draft = draft,
                                            currentSymbol = currentSymbol,
                                            currentTimeframe = currentTimeframe,
                                            validationIssues = validation.issues,
                                            onDraftChange = {
                                                draft = it
                                                dirty = true
                                            }
                                        )
                                        CreateSubMode.JSON -> CreateJsonEditorTab(
                                            draft = draft,
                                            onApplyValidRule = {
                                                draft = it
                                                dirty = true
                                            }
                                        )
                                    }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = if (validation.isValid) {
                                            "${draft.activeConditionCount} cond · Valid"
                                        } else {
                                            "${validation.issues.size} error(s)"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (validation.isValid) BullGreen else BearRed
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(onClick = {
                                            if (dirty) confirmDiscard = true else onDismiss()
                                        }) {
                                            Text("Cancel")
                                        }
                                        Button(
                                            onClick = {
                                                val allowUpdate = editingExistingId != null && editingExistingId == draft.id
                                                onSaveRule(draft, allowUpdate)
                                                dirty = false
                                                activeTab = RuleStudioTab.MY_RULES
                                            },
                                            enabled = validation.isValid
                                        ) {
                                            Spacer(modifier = Modifier.width(2.dp))
                                            Text(if (editingExistingId == draft.id) "Update Rule" else "Save Rule")
                                        }
                                    }
                                }
                            }
                        }

                        RuleStudioTab.MY_RULES -> MyRulesTab(
                            rules = rules,
                            eventCountsByRuleId = eventCountsByRuleId,
                            skipSnapshots = skipSnapshots,
                            onEditRule = { rule ->
                                draft = rule
                                editingExistingId = rule.id
                                dirty = false
                                createMode = CreateSubMode.VISUAL
                                activeTab = RuleStudioTab.CREATE
                            },
                            onToggleEnabled = onToggleRuleEnabled,
                            onDuplicateRule = onDuplicateRule,
                            onDeleteRule = onDeleteRule,
                            onLoadRevisions = onLoadRevisions,
                            onOpenCreate = {
                                draft = ResearchRule(
                                    symbolScope = currentSymbol,
                                    timeframeScope = currentTimeframe
                                )
                                editingExistingId = null
                                dirty = false
                                createMode = CreateSubMode.VISUAL
                                activeTab = RuleStudioTab.CREATE
                            }
                        )

                        RuleStudioTab.HARVEST -> HarvestTab(
                            currentSymbol = currentSymbol,
                            currentTimeframe = currentTimeframe,
                            hasLiveTelemetry = hasLiveTelemetry,
                            rules = rules,
                            sessions = sessions,
                            storageStats = storageStats,
                            skipSnapshots = skipSnapshots,
                            diskLowWarning = diskLowWarning,
                            lastNotice = harvesterNotice,
                            onCaptureNow = onCaptureNow,
                            onStartCaptureWhen = onStartCaptureWhen,
                            onStartIndependent = onStartIndependent,
                            onStopSession = onStopSession,
                            onPruneIndependent = onPruneIndependent,
                            onExportCsv = onExportCsv,
                            onExportJson = onExportJson
                        )

                        RuleStudioTab.HISTORY -> HistoryTab(
                            currentSymbol = currentSymbol,
                            currentTimeframe = currentTimeframe,
                            scannerHistory = scannerHistory,
                            chartSnapshots = chartSnapshots,
                            ruleEvents = ruleEvents,
                            independentObs = independentObs,
                            filterBySymTf = filterBySymTf,
                            dateFilterDays = dateFilterDays,
                            importProgress = importProgress,
                            lastImportSummary = lastImportSummary,
                            onToggleSymTf = onToggleSymTf,
                            onSetDateFilterDays = onSetDateFilterDays,
                            onImportCsvZip = onImportCsvZip,
                            onSeedRuleFromRows = { seeded ->
                                draft = seeded
                                editingExistingId = null
                                dirty = true
                                createMode = CreateSubMode.VISUAL
                                activeTab = RuleStudioTab.CREATE
                            }
                        )
                    }
                }
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard Unsaved Changes?") },
            text = { Text("Your edits to '${draft.name}' have not been saved.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    dirty = false
                    onDismiss()
                }) { Text("Discard", color = BearRed) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text("Keep Editing") }
            }
        )
    }
}
