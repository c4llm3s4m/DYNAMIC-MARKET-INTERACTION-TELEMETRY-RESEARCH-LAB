package com.siam.dmiatrl.ui.rules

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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.harvester.HarvestSessionConfig
import com.siam.dmiatrl.harvester.HarvestSessionState
import com.siam.dmiatrl.harvester.HarvesterStorageStats
import com.siam.dmiatrl.harvester.OutcomeSummaryStats
import com.siam.dmiatrl.harvester.RecordedTelemetryEvent
import com.siam.dmiatrl.harvester.ScanStatusSnapshot
import com.siam.dmiatrl.harvester.TrackedOutcome
import com.siam.dmiatrl.harvester.UniverseMode
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleRevisionSnapshot
import com.siam.dmiatrl.rule.RuleSkipSnapshot
import com.siam.dmiatrl.rule.RuleValidator
import com.siam.dmiatrl.rule.SavedRuleRecord
import com.siam.dmiatrl.telemetry.SavedChartSnapshot
import com.siam.dmiatrl.telemetry.TelemetryImportProgress
import com.siam.dmiatrl.telemetry.TelemetryImportSummary
import com.siam.dmiatrl.telemetry.TelemetrySnapshot

/**
 * PerpRadarScanner-parity dark trading terminal shell for **Rules & Telemetry Harvester**.
 */
enum class RuleStudioTab(val label: String) {
    RULES("Rules"),
    EVENTS("Events"),
    OUTCOMES("Outcomes"),
    ML_HARVEST("ML Harvest")
}

enum class CreateSubMode(val label: String) {
    VISUAL("Visual Builder"),
    JSON("JSON Editor"),
    HISTORY("Seed from History")
}

@Composable
fun RuleStudioSheet(
    initialTab: RuleStudioTab,
    initialOpenCreator: Boolean = false,
    initialCreateMode: CreateSubMode = CreateSubMode.VISUAL,
    initialDraft: ResearchRule,
    currentSymbol: String,
    currentTimeframe: Timeframe,
    hasLiveTelemetry: Boolean,
    rules: List<SavedRuleRecord>,
    scannerHistory: List<TelemetrySnapshot>,
    chartSnapshots: List<SavedChartSnapshot>,
    ruleEvents: List<RecordedTelemetryEvent>,
    independentObs: List<RecordedTelemetryEvent>,
    outcomes: List<TrackedOutcome>,
    outcomeSummary: OutcomeSummaryStats,
    universeMode: UniverseMode = UniverseMode.CHART_ONLY,
    customSymbols: List<String> = emptyList(),
    scanStatus: ScanStatusSnapshot = ScanStatusSnapshot(),
    onSetUniverseMode: (UniverseMode) -> Unit = {},
    onSetCustomSymbols: (List<String>) -> Unit = {},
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
    onCopyOutcomesCsv: (String) -> Unit,
    onShareOutcomesCsv: (String) -> Unit,
    onSaveTrajectories: () -> Unit,
    onClearResolvedOutcomes: () -> Unit,
    onToggleSymTf: () -> Unit,
    onSetDateFilterDays: (Int) -> Unit,
    onImportCsvZip: () -> Unit,
    onDismiss: () -> Unit
) {
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    var showCreator by remember(initialOpenCreator) { mutableStateOf(initialOpenCreator) }
    var createMode by remember(initialCreateMode) { mutableStateOf(initialCreateMode) }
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
    val enabledCount = remember(rules) { rules.count { it.enabled && !it.isMalformed } }

    Dialog(
        onDismissRequest = { if (dirty && showCreator) confirmDiscard = true else onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.97f)
                .fillMaxHeight(0.93f),
            shape = RoundedCornerShape(14.dp),
            color = TerminalPalette.SheetBg,
            border = BorderStroke(1.dp, TerminalPalette.Border)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Dark Terminal Header
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(TerminalPalette.PanelBg)
                        .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (showCreator) "CREATE / EDIT RULE" else "RULES & TELEMETRY HARVESTER",
                                color = TerminalPalette.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.8.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.padding(top = 4.dp))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                TerminalPill(
                                    text = scanStatus.pillText(),
                                    accent = if (scanStatus.mode == UniverseMode.CHART_ONLY && scanStatus.offChartPairCount == 0) TerminalPalette.Muted else TerminalPalette.Green
                                )
                                TerminalPill("RULES $enabledCount/${rules.size}", TerminalPalette.Blue)
                                TerminalPill("EVENTS ${ruleEvents.size}", TerminalPalette.Cyan)
                                TerminalPill("OUTCOMES ${outcomes.size}", TerminalPalette.Green)
                                TerminalPill("ML ${storageStats.independentObsCount}", TerminalPalette.Amber)
                            }
                        }
                        IconButton(
                            onClick = { if (dirty && showCreator) confirmDiscard = true else onDismiss() },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Close Rule Studio",
                                tint = TerminalPalette.TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // Compact Dark Pill Tabs (replaces stock Material underline TabRow)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        RuleStudioTab.entries.forEach { tab ->
                            val selected = activeTab == tab && !showCreator
                            val shape = RoundedCornerShape(8.dp)
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(shape)
                                    .background(if (selected) TerminalPalette.Blue else TerminalPalette.InnerBg)
                                    .border(
                                        1.dp,
                                        if (selected) TerminalPalette.Blue else TerminalPalette.Border,
                                        shape
                                    )
                                    .clickable {
                                        if (showCreator && dirty) {
                                            confirmDiscard = true
                                        } else {
                                            showCreator = false
                                            activeTab = tab
                                        }
                                    }
                                    .padding(vertical = 7.dp, horizontal = 4.dp)
                            ) {
                                Text(
                                    text = tab.label,
                                    color = if (selected) Color.White else TerminalPalette.TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = TerminalPalette.Border)

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(TerminalPalette.SheetBg)
                ) {
                    if (showCreator && activeTab == RuleStudioTab.RULES) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(TerminalPalette.PanelBg)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                IconButton(
                                    onClick = { if (dirty) confirmDiscard = true else showCreator = false },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Back to Rules",
                                        tint = TerminalPalette.TextSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    CreateSubMode.entries.forEach { m ->
                                        TerminalFilterPill(
                                            text = m.label,
                                            selected = createMode == m,
                                            accent = TerminalPalette.Cyan,
                                            onClick = { createMode = m }
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(color = TerminalPalette.Border)
                            Box(modifier = Modifier.weight(1f)) {
                                when (createMode) {
                                    CreateSubMode.VISUAL -> CreateVisualBuilderTab(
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
                                    CreateSubMode.HISTORY -> HistoryTab(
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
                                        }
                                    )
                                }
                            }
                            if (createMode != CreateSubMode.HISTORY) {
                                HorizontalDivider(color = TerminalPalette.Border)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(TerminalPalette.PanelBg)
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
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (validation.isValid) TerminalPalette.Green else TerminalPalette.Coral
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TerminalActionButton(
                                            text = "Cancel",
                                            onClick = { if (dirty) confirmDiscard = true else showCreator = false }
                                        )
                                        TerminalPrimaryButton(
                                            text = if (editingExistingId == draft.id) "Update Rule" else "Save Rule",
                                            enabled = validation.isValid,
                                            onClick = {
                                                val allowUpdate = editingExistingId != null && editingExistingId == draft.id
                                                onSaveRule(draft, allowUpdate)
                                                dirty = false
                                                showCreator = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        when (activeTab) {
                            RuleStudioTab.RULES -> {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(TerminalPalette.PanelBg)
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        TerminalPrimaryButton(
                                            text = "+ Create Rule",
                                            onClick = {
                                                draft = ResearchRule(
                                                    symbolScope = currentSymbol,
                                                    timeframeScope = currentTimeframe
                                                )
                                                editingExistingId = null
                                                dirty = false
                                                createMode = CreateSubMode.VISUAL
                                                showCreator = true
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                        TerminalActionButton(
                                            text = "History / Import",
                                            accent = TerminalPalette.Cyan,
                                            onClick = {
                                                createMode = CreateSubMode.HISTORY
                                                showCreator = true
                                            }
                                        )
                                    }
                                    HorizontalDivider(color = TerminalPalette.BorderSubtle)
                                    MyRulesTab(
                                        rules = rules,
                                        eventCountsByRuleId = eventCountsByRuleId,
                                        skipSnapshots = skipSnapshots,
                                        onEditRule = { rule ->
                                            draft = rule
                                            editingExistingId = rule.id
                                            dirty = false
                                            createMode = CreateSubMode.VISUAL
                                            showCreator = true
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
                                            showCreator = true
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }

                            RuleStudioTab.EVENTS -> EventsTab(
                                events = ruleEvents,
                                onCopyCsv = onCopyOutcomesCsv,
                                onShareCsv = onShareOutcomesCsv,
                                onCreateRuleDraft = { seeded ->
                                    draft = seeded
                                    editingExistingId = null
                                    dirty = true
                                    createMode = CreateSubMode.VISUAL
                                    activeTab = RuleStudioTab.RULES
                                    showCreator = true
                                }
                            )

                            RuleStudioTab.OUTCOMES -> OutcomesTab(
                                outcomes = outcomes,
                                summary = outcomeSummary,
                                onCopyCsv = onCopyOutcomesCsv,
                                onShareCsv = onShareOutcomesCsv,
                                onSaveTrajectories = onSaveTrajectories,
                                onClearResolved = onClearResolvedOutcomes,
                                onCreateRuleDraft = { seeded ->
                                    draft = seeded
                                    editingExistingId = null
                                    dirty = true
                                    createMode = CreateSubMode.VISUAL
                                    activeTab = RuleStudioTab.RULES
                                    showCreator = true
                                }
                            )

                            RuleStudioTab.ML_HARVEST -> HarvestTab(
                                currentSymbol = currentSymbol,
                                currentTimeframe = currentTimeframe,
                                hasLiveTelemetry = hasLiveTelemetry,
                                rules = rules,
                                sessions = sessions,
                                storageStats = storageStats,
                                universeMode = universeMode,
                                customSymbols = customSymbols,
                                scanStatus = scanStatus,
                                onSetUniverseMode = onSetUniverseMode,
                                onSetCustomSymbols = onSetCustomSymbols,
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
                        }
                    }
                }
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            containerColor = TerminalPalette.CardBg,
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard Unsaved Changes?", color = TerminalPalette.TextPrimary) },
            text = { Text("Your edits to '${draft.name}' have not been saved.", color = TerminalPalette.TextSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    dirty = false
                    showCreator = false
                }) { Text("Discard", color = TerminalPalette.Coral) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text("Keep Editing", color = TerminalPalette.TextSecondary) }
            }
        )
    }
}
