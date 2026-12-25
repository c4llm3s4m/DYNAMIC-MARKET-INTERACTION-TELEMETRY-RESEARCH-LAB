package com.siam.dmiatrl.ui.screens

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CandlestickChart
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.HorizontalRule
import androidx.compose.material.icons.filled.KeyboardDoubleArrowRight
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.siam.dmiatrl.chart.bridge.ChartScrollController
import com.siam.dmiatrl.chart.bridge.CrosshairReadout
import com.siam.dmiatrl.chart.bridge.LightweightChartView
import com.siam.dmiatrl.chart.selection.ChartToolMode
import com.siam.dmiatrl.data.model.ConnectionState
import com.siam.dmiatrl.data.model.DataFreshness
import com.siam.dmiatrl.data.model.Timeframe
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Tune
import androidx.compose.ui.platform.LocalContext
import com.siam.dmiatrl.ui.components.ObservationInspector
import com.siam.dmiatrl.ui.components.RavvSettingsSheet
import com.siam.dmiatrl.ui.components.RawIntensitySettingsSheet
import com.siam.dmiatrl.ui.components.SymbolSearchSheet
import com.siam.dmiatrl.ui.components.TelemetryLabSheet
import com.siam.dmiatrl.ui.components.TsiSettingsSheet
import com.siam.dmiatrl.ui.rules.CreateSubMode
import com.siam.dmiatrl.ui.rules.RuleStudioSheet
import com.siam.dmiatrl.ui.rules.RuleStudioTab
import com.siam.dmiatrl.ui.theme.BearRed
import com.siam.dmiatrl.ui.theme.BullGreen
import com.siam.dmiatrl.ui.theme.TabularNumStyle
import com.siam.dmiatrl.ui.theme.WarnAmber
import com.siam.dmiatrl.ui.utils.FormatUtils
import com.siam.dmiatrl.ui.viewmodel.ChartViewModel
import kotlinx.coroutines.delay

@Composable
fun ChartScreen(viewModel: ChartViewModel) {
    val chrome by viewModel.chromeState.collectAsStateWithLifecycle()
    val windowState by viewModel.windowState.collectAsStateWithLifecycle()
    val freshness by viewModel.freshness.collectAsStateWithLifecycle()
    val symbols by viewModel.availableSymbols.collectAsStateWithLifecycle()
    val liveTick by viewModel.liveTick.collectAsStateWithLifecycle()
    val crosshair by viewModel.crosshair.collectAsStateWithLifecycle()
    val ravvSeries by viewModel.ravvSeries.collectAsStateWithLifecycle()
    val ravvLiveBar by viewModel.ravvLiveBar.collectAsStateWithLifecycle()
    val tsiSeries by viewModel.tsiSeries.collectAsStateWithLifecycle()
    val tsiLiveBar by viewModel.tsiLiveBar.collectAsStateWithLifecycle()
    val ritSeries by viewModel.ritSeries.collectAsStateWithLifecycle()
    val ritLiveBar by viewModel.ritLiveBar.collectAsStateWithLifecycle()

    val telemetryAlignment by viewModel.telemetryAlignment.collectAsStateWithLifecycle()
    val telemetryConfig by viewModel.telemetryConfig.collectAsStateWithLifecycle()
    val fullTelemetry by viewModel.fullTelemetry.collectAsStateWithLifecycle()
    val selectedBarTelemetry by viewModel.selectedBarTelemetry.collectAsStateWithLifecycle()
    val isSelectedBarHistorical by viewModel.isSelectedBarHistorical.collectAsStateWithLifecycle()

    // Integrated Rule Studio & Harvester flows
    val savedRules by viewModel.savedRules.collectAsStateWithLifecycle()
    val scannerHistory by viewModel.telemetryHistory.collectAsStateWithLifecycle()
    val chartSnapshots by viewModel.chartSnapshots.collectAsStateWithLifecycle()
    val ruleEvents by viewModel.ruleEvents.collectAsStateWithLifecycle()
    val independentObs by viewModel.independentObs.collectAsStateWithLifecycle()
    val harvestSessions by viewModel.harvestSessions.collectAsStateWithLifecycle()
    val harvesterStorageStats by viewModel.harvesterStorageStats.collectAsStateWithLifecycle()
    val harvesterSkipSnapshots by viewModel.harvesterSkipSnapshots.collectAsStateWithLifecycle()
    val harvesterDiskLowWarning by viewModel.harvesterDiskLowWarning.collectAsStateWithLifecycle()
    val outcomes by viewModel.outcomes.collectAsStateWithLifecycle()
    val outcomeSummary by viewModel.outcomeSummary.collectAsStateWithLifecycle()
    val universeMode by viewModel.universeMode.collectAsStateWithLifecycle()
    val customSymbols by viewModel.customSymbols.collectAsStateWithLifecycle()
    val scanStatus by viewModel.scanStatus.collectAsStateWithLifecycle()
    val harvesterNotice by viewModel.harvesterNotice.collectAsStateWithLifecycle()
    val filterBySymTf by viewModel.filterHistoryBySymbolTf.collectAsStateWithLifecycle()
    val dateFilterDays by viewModel.historyDateFilterDays.collectAsStateWithLifecycle()
    val importProgress by viewModel.importProgress.collectAsStateWithLifecycle()
    val lastImportSummary by viewModel.lastImportSummary.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val scrollController = remember { ChartScrollController() }
    var showSymbolSheet by remember { mutableStateOf(false) }
    var showRavvSheet by remember { mutableStateOf(false) }
    var showTsiSheet by remember { mutableStateOf(false) }
    var showRitSheet by remember { mutableStateOf(false) }
    var showTelemetryLab by remember { mutableStateOf(false) }
    var ruleStudioOpenTab by remember { mutableStateOf<RuleStudioTab?>(null) }
    var ruleStudioOpenCreator by remember { mutableStateOf(false) }
    var ruleStudioCreateMode by remember { mutableStateOf(CreateSubMode.VISUAL) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val stream = context.contentResolver.openInputStream(uri)
            if (stream != null) {
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "import.csv"
                viewModel.importTelemetryStream(stream, name)
            }
        }
    }
    val exportCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            context.contentResolver.openOutputStream(uri)?.let { viewModel.exportMlHarvestCsv(it) }
        }
    }
    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            context.contentResolver.openOutputStream(uri)?.let { viewModel.exportMlHarvestJson(it) }
        }
    }
    val exportTrajectoriesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            context.contentResolver.openOutputStream(uri)?.let { viewModel.exportTrajectoriesJson(it) }
        }
    }
    var pendingTrajectoryExportEvent by remember { mutableStateOf<com.siam.dmiatrl.harvester.RecordedTelemetryEvent?>(null) }
    val exportEventTrajectoryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val ev = pendingTrajectoryExportEvent
        pendingTrajectoryExportEvent = null
        if (uri != null && ev != null) {
            context.contentResolver.openOutputStream(uri)?.let { viewModel.exportEventTrajectoryJson(ev, it) }
        }
    }
    var chartInspectedObs by remember { mutableStateOf<com.siam.dmiatrl.rule.TrajectoryRowObservation?>(null) }
    var ruleStudioSeededDraft by remember { mutableStateOf<com.siam.dmiatrl.rule.ResearchRule?>(null) }

    // Light 1s ticker strictly for freshness age text (does not touch chart WebView)
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val latestCandle = liveTick ?: windowState.latestCandle
    val latestPrice = latestCandle?.close
    val latestChangePct = latestCandle?.changePct
    val precision = chrome.activeMetadata.pricePrecision

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars)
    ) {
        // 1. Top Header
        TopChartHeader(
            symbol = chrome.selectedSymbol,
            marketBadge = chrome.activeMetadata.marketBadge,
            latestPrice = latestPrice,
            changePct = latestChangePct,
            precision = precision,
            freshness = freshness,
            nowMs = nowMs,
            isDarkTheme = chrome.isDarkTheme,
            onOpenSymbolPicker = { showSymbolSheet = true },
            onOpenRuleStudio = {
                viewModel.refreshRulesAndHarvester()
                ruleStudioOpenCreator = false
                ruleStudioOpenTab = RuleStudioTab.RULES
            },
            onOpenTelemetryLab = { showTelemetryLab = true },
            onToggleTheme = { viewModel.toggleTheme() },
            onRefresh = { viewModel.refresh() }
        )

        // 2. Timeframe Selector Bar + Compact RAVV / TSI / RIT Indicator Pills
        TimeframeBar(
            selected = chrome.selectedTimeframe,
            ravvEnabled = chrome.ravvSettings.enabled,
            tsiEnabled = chrome.tsiSettings.enabled,
            ritEnabled = chrome.ritSettings.enabled,
            onSelect = { viewModel.selectTimeframe(it) },
            onOpenRavvSettings = { showRavvSheet = true },
            onOpenTsiSettings = { showTsiSheet = true },
            onOpenRitSettings = { showRitSheet = true }
        )

        // 3. Compact OHLCV Readout Strip (shows hovered crosshair candle or latest live bar)
        OhlcvReadoutStrip(
            crosshair = crosshair,
            fallbackCandle = latestCandle,
            precision = precision
        )

        // 4. Optional subtle status / offline / gap banner
        val bannerText = when {
            freshness.connectionState == ConnectionState.OFFLINE ->
                freshness.errorMessage ?: "Offline — unable to reach Binance"
            freshness.connectionState == ConnectionState.RATE_LIMITED ->
                freshness.errorMessage ?: "Rate limit reached — backing off"
            freshness.connectionState == ConnectionState.ERROR && freshness.errorMessage != null ->
                freshness.errorMessage
            windowState.gaps.isNotEmpty() ->
                "${windowState.gaps.size} gap(s) detected in loaded history (not interpolated)"
            chrome.statusNotice != null -> chrome.statusNotice
            else -> null
        }
        val isWarningBanner = freshness.connectionState in setOf(
            ConnectionState.OFFLINE,
            ConnectionState.RATE_LIMITED,
            ConnectionState.ERROR,
            ConnectionState.STALE
        ) || windowState.gaps.isNotEmpty()

        if (bannerText != null) {
            StatusBanner(text = bannerText, isWarning = isWarningBanner)
        }

        // 5. Full-width Candlestick + Volume Workspace
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            LightweightChartView(
                windowState = windowState,
                liveTick = liveTick,
                ravvSeries = ravvSeries,
                ravvLiveBar = ravvLiveBar,
                ravvEnabled = chrome.ravvSettings.enabled,
                ravvShowLabels = chrome.ravvSettings.showLabels,
                tsiSeries = tsiSeries,
                tsiLiveBar = tsiLiveBar,
                tsiEnabled = chrome.tsiSettings.enabled,
                tsiCollapsed = chrome.tsiSettings.collapsed,
                ritSeries = ritSeries,
                ritLiveBar = ritLiveBar,
                ritSettings = chrome.ritSettings,
                pricePrecision = precision,
                tickSize = chrome.activeMetadata.tickSize,
                isDarkTheme = chrome.isDarkTheme,
                toolMode = chrome.toolMode,
                selection = chrome.selection,
                scrollController = scrollController,
                onCrosshairChanged = { viewModel.onCrosshairChanged(it) },
                onCandleTap = { viewModel.onCandleSelected(it) },
                onPriceTap = { price, refMs -> viewModel.onPriceSelected(price, refMs) },
                onRangeAnchorSet = { timeMs, _ -> viewModel.onRangeAnchorSet(timeMs) },
                onRangeComplete = { sMs, eMs, sP, eP -> viewModel.onRangeCompleted(sMs, eMs, sP, eP) },
                onSelectionRejected = { viewModel.onSelectionRejected(it) },
                onRequestOlderHistory = { viewModel.requestOlderHistory() },
                onScrolledAwayChanged = { viewModel.setScrolledAway(it) },
                modifier = Modifier.fillMaxSize()
            )

            // Initial load overlay (only when no cached candles exist yet)
            if (windowState.isLoadingInitial && windowState.totalVisibleBars == 0) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.72f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Loading ${chrome.selectedSymbol} ${chrome.selectedTimeframe.label}…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Pagination spinner pill
            if (windowState.isLoadingOlder) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.8.dp)
                        Text(
                            text = "Loading older candles…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // Return to latest candle FAB
            androidx.compose.animation.AnimatedVisibility(
                visible = chrome.isScrolledAway,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 68.dp, bottom = 36.dp)
            ) {
                SmallFloatingActionButton(
                    onClick = { scrollController.scrollToLatest() },
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.primary,
                    shape = CircleShape
                ) {
                    Icon(
                        imageVector = Icons.Default.KeyboardDoubleArrowRight,
                        contentDescription = "Return to latest candle"
                    )
                }
            }
        }

        // 6. Compact TSI & RIT readout strip (raw intensity, yardstick, signals + collapse toggles)
        if (chrome.tsiSettings.enabled || chrome.ritSettings.enabled) {
            val readoutMs = crosshair?.timeSec?.times(1000L)
                ?: (chrome.selection as? com.siam.dmiatrl.chart.selection.ChartSelection.CandleSelection)?.openTimeMs
            val activeTsiBar = if (chrome.tsiSettings.enabled) {
                readoutMs?.let { viewModel.findTsiBarAt(it) } ?: tsiLiveBar ?: tsiSeries?.latestBar
            } else null
            val activeRitBar = if (chrome.ritSettings.enabled) {
                readoutMs?.let { viewModel.findRitBarAt(it) } ?: ritLiveBar ?: ritSeries?.latestBar
            } else null
            SubPaneReadoutStrip(
                tsiEnabled = chrome.tsiSettings.enabled,
                tsiBar = activeTsiBar,
                tsiCollapsed = chrome.tsiSettings.collapsed,
                oiStatus = tsiSeries?.oiStatus,
                predates30dRetention = tsiSeries?.predates30dRetention == true,
                onToggleTsiCollapse = {
                    viewModel.updateTsiSettings(chrome.tsiSettings.copy(collapsed = !chrome.tsiSettings.collapsed))
                },
                ritEnabled = chrome.ritSettings.enabled,
                ritBar = activeRitBar,
                ritCollapsed = chrome.ritSettings.collapsed,
                onToggleRitCollapse = {
                    viewModel.updateRitSettings(chrome.ritSettings.copy(collapsed = !chrome.ritSettings.collapsed))
                }
            )
        }

        // 7. Compact Selection / Drawing Toolbar
        SelectionToolBar(
            activeMode = chrome.toolMode,
            hasSelection = chrome.selection != null || chrome.pendingRangeStartMs != null,
            onSelectMode = { viewModel.setToolMode(it) },
            onClear = { viewModel.clearSelection() }
        )

        // 8. Collapsible Observation Inspector
        val selTsiBar = (chrome.selection as? com.siam.dmiatrl.chart.selection.ChartSelection.CandleSelection)
            ?.let { viewModel.findTsiBarAt(it.openTimeMs) }
        val oiStatusLabel = tsiSeries?.let { ts ->
            ts.oiStatus.label + if (ts.predates30dRetention) " (>30d)" else ""
        }
        ObservationInspector(
            selection = chrome.selection,
            pricePrecision = precision,
            expanded = chrome.isInspectorExpanded,
            onToggleExpanded = { viewModel.setInspectorExpanded(!chrome.isInspectorExpanded) },
            onClear = { viewModel.clearSelection() },
            telemetryAvailability = telemetryAlignment?.availability,
            indicatorSnapshot = telemetryAlignment?.indicatorSnapshot,
            matchingScannerSnapshot = telemetryAlignment?.snapshots?.lastOrNull(),
            alignedOiContracts = selTsiBar?.alignedOiContracts,
            oiStatusLabel = oiStatusLabel,
            fullTelemetry = fullTelemetry,
            selectedBarTelemetry = selectedBarTelemetry,
            isSelectedBarHistorical = isSelectedBarHistorical,
            onSaveSnapshot = { viewModel.saveActiveSelectionObservation() },
            onCaptureSelected = { viewModel.captureSelectedObservation() },
            onInspectTelemetry = {
                val obs = viewModel.buildInspectObservationForSelection()
                if (obs != null) {
                    chartInspectedObs = obs
                } else {
                    viewModel.onSelectionRejected("Telemetry for selected candle is not yet available.")
                }
            },
            onCreateRule = {
                viewModel.refreshRulesAndHarvester()
                ruleStudioSeededDraft = null
                ruleStudioOpenCreator = true
                ruleStudioCreateMode = CreateSubMode.VISUAL
                ruleStudioOpenTab = RuleStudioTab.RULES
            },
            onInspectHistory = {
                viewModel.refreshRulesAndHarvester()
                ruleStudioSeededDraft = null
                ruleStudioOpenCreator = true
                ruleStudioCreateMode = CreateSubMode.HISTORY
                ruleStudioOpenTab = RuleStudioTab.RULES
            }
        )
    }

    if (showSymbolSheet) {
        SymbolSearchSheet(
            symbols = symbols,
            selectedSymbol = chrome.selectedSymbol,
            onSelectSymbol = { viewModel.selectSymbol(it) },
            onDismiss = { showSymbolSheet = false }
        )
    }

    if (showRavvSheet) {
        RavvSettingsSheet(
            currentSettings = chrome.ravvSettings,
            onApply = { viewModel.updateRavvSettings(it) },
            onResetDefaults = { viewModel.resetRavvSettings() },
            onDismiss = { showRavvSheet = false }
        )
    }

    if (showTsiSheet) {
        TsiSettingsSheet(
            currentSettings = chrome.tsiSettings,
            tsiResult = tsiSeries,
            onApply = { viewModel.updateTsiSettings(it) },
            onResetDefaults = { viewModel.resetTsiSettings() },
            onDismiss = { showTsiSheet = false }
        )
    }

    if (showRitSheet) {
        RawIntensitySettingsSheet(
            currentSettings = chrome.ritSettings,
            onApply = { viewModel.updateRitSettings(it) },
            onResetDefaults = { viewModel.resetRitSettings() },
            onDismiss = { showRitSheet = false }
        )
    }

    if (showTelemetryLab) {
        TelemetryLabSheet(
            state = fullTelemetry,
            config = telemetryConfig,
            onApplyConfig = { viewModel.updateTelemetryConfig(it) },
            onResetConfig = { viewModel.resetTelemetryConfig() },
            onRefreshExtras = { viewModel.refreshTelemetryExtras() },
            onDismiss = { showTelemetryLab = false }
        )
    }

    val openTab = ruleStudioOpenTab
    if (openTab != null) {
        val seedDraft = remember(openTab, ruleStudioSeededDraft, chrome.selection, chrome.selectedSymbol, chrome.selectedTimeframe) {
            ruleStudioSeededDraft ?: viewModel.buildRuleDraftFromSelection()
        }
        RuleStudioSheet(
            initialTab = openTab,
            initialOpenCreator = ruleStudioOpenCreator,
            initialCreateMode = ruleStudioCreateMode,
            initialDraft = seedDraft,
            currentSymbol = chrome.selectedSymbol,
            currentTimeframe = chrome.selectedTimeframe,
            hasLiveTelemetry = fullTelemetry != null,
            rules = savedRules,
            scannerHistory = scannerHistory,
            chartSnapshots = chartSnapshots,
            ruleEvents = ruleEvents,
            independentObs = independentObs,
            outcomes = outcomes,
            outcomeSummary = outcomeSummary,
            universeMode = universeMode,
            customSymbols = customSymbols,
            scanStatus = scanStatus,
            onSetUniverseMode = { viewModel.setUniverseMode(it) },
            onSetCustomSymbols = { viewModel.setCustomUniverseSymbols(it) },
            sessions = harvestSessions,
            storageStats = harvesterStorageStats,
            skipSnapshots = harvesterSkipSnapshots,
            diskLowWarning = harvesterDiskLowWarning,
            harvesterNotice = harvesterNotice,
            filterBySymTf = filterBySymTf,
            dateFilterDays = dateFilterDays,
            importProgress = importProgress,
            lastImportSummary = lastImportSummary,
            onSaveRule = { rule, allowUpdate -> viewModel.saveRule(rule, allowUpdate) },
            onToggleRuleEnabled = { id, en -> viewModel.setRuleEnabled(id, en) },
            onDuplicateRule = { id -> viewModel.duplicateRule(id) },
            onDeleteRule = { id -> viewModel.deleteRule(id) },
            onLoadRevisions = { id -> viewModel.loadRuleRevisions(id) },
            onStartCaptureWhen = { r, s, t, c -> viewModel.startCaptureWhen(r, s, t, c) },
            onStartIndependent = { s, t, c -> viewModel.startIndependentHarvest(s, t, c) },
            onStopSession = { id -> viewModel.stopHarvestSession(id) },
            onPruneIndependent = { days -> viewModel.pruneIndependentHarvest(days) },
            onExportCsv = { exportCsvLauncher.launch("dmiatrl_ml_harvest.csv") },
            onExportJson = { exportJsonLauncher.launch("dmiatrl_ml_harvest.json") },
            onSaveTrajectories = { exportTrajectoriesLauncher.launch("dmiatrl_trajectories.json") },
            onExportEventTrajectory = { ev ->
                pendingTrajectoryExportEvent = ev
                exportEventTrajectoryLauncher.launch("dmiatrl_trajectory_${ev.symbol}_${ev.eventId}.json")
            },
            onClearResolvedOutcomes = { viewModel.clearResolvedOutcomes() },
            onToggleSymTf = { viewModel.toggleHistoryFilterSymbolTf() },
            onSetDateFilterDays = { viewModel.setHistoryDateFilterDays(it) },
            onImportCsvZip = {
                importLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "application/zip", "*/*"))
            },
            onDismiss = {
                ruleStudioOpenCreator = false
                ruleStudioSeededDraft = null
                ruleStudioOpenTab = null
            }
        )
    }

    val inspectedFromChart = chartInspectedObs
    if (inspectedFromChart != null) {
        com.siam.dmiatrl.ui.rules.RowTelemetryInspectorDialog(
            observation = inspectedFromChart,
            onCreateRuleDraft = { draft ->
                chartInspectedObs = null
                viewModel.refreshRulesAndHarvester()
                ruleStudioSeededDraft = draft
                ruleStudioOpenCreator = true
                ruleStudioCreateMode = CreateSubMode.VISUAL
                ruleStudioOpenTab = RuleStudioTab.RULES
            },
            onDismiss = { chartInspectedObs = null }
        )
    }
}

@Composable
private fun TopChartHeader(
    symbol: String,
    marketBadge: String,
    latestPrice: Double?,
    changePct: Double?,
    precision: Int,
    freshness: DataFreshness,
    nowMs: Long,
    isDarkTheme: Boolean,
    onOpenSymbolPicker: () -> Unit,
    onOpenRuleStudio: () -> Unit,
    onOpenTelemetryLab: () -> Unit,
    onToggleTheme: () -> Unit,
    onRefresh: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Row 1: App title + freshness status + quick actions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "DMIATRL",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    FreshnessPill(freshness = freshness, nowMs = nowMs)
                    IconButton(onClick = onOpenRuleStudio, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = "Open Rule Studio",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(onClick = onOpenTelemetryLab, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Default.Analytics,
                            contentDescription = "Open Telemetry Cards 1-9",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(onClick = onRefresh, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh market data",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onToggleTheme, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = if (isDarkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                            contentDescription = "Toggle theme",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Row 2: Symbol selector + market identity + live price
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.clickable { onOpenSymbolPicker() }
                ) {
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = symbol,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = marketBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Icon(
                            imageVector = Icons.Default.ArrowDropDown,
                            contentDescription = "Select symbol",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    val priceColor = when {
                        changePct == null -> MaterialTheme.colorScheme.onSurface
                        changePct >= 0.0 -> BullGreen
                        else -> BearRed
                    }
                    Text(
                        text = FormatUtils.formatPrice(latestPrice, precision),
                        style = MaterialTheme.typography.titleMedium.merge(TabularNumStyle).copy(fontWeight = FontWeight.Bold),
                        color = priceColor
                    )
                    Text(
                        text = "Bar ${FormatUtils.formatSignedPct(changePct)}",
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
private fun FreshnessPill(
    freshness: DataFreshness,
    nowMs: Long
) {
    val dotColor = when (freshness.connectionState) {
        ConnectionState.LIVE -> BullGreen
        ConnectionState.SYNCING, ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> MaterialTheme.colorScheme.primary
        ConnectionState.STALE, ConnectionState.RATE_LIMITED -> WarnAmber
        ConnectionState.OFFLINE, ConnectionState.ERROR -> BearRed
    }
    Surface(
        color = dotColor.copy(alpha = 0.14f),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            val ageText = if (freshness.lastUpdateMs > 0L && freshness.connectionState == ConnectionState.LIVE) {
                FormatUtils.formatAge(freshness.lastUpdateMs, nowMs)
            } else {
                freshness.connectionState.label
            }
            Text(
                text = ageText,
                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                color = dotColor,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TimeframeBar(
    selected: Timeframe,
    ravvEnabled: Boolean,
    tsiEnabled: Boolean,
    ritEnabled: Boolean,
    onSelect: (Timeframe) -> Unit,
    onOpenRavvSettings: () -> Unit,
    onOpenTsiSettings: () -> Unit,
    onOpenRitSettings: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    for (tf in Timeframe.entries) {
                        val active = tf == selected
                        Surface(
                            color = if (active) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                Color.Transparent
                            },
                            shape = RoundedCornerShape(6.dp),
                            border = if (active) {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f))
                            } else {
                                null
                            },
                            modifier = Modifier.clickable { onSelect(tf) }
                        ) {
                            Text(
                                text = tf.label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (active) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(5.dp))

                IndicatorPill(label = "RAVV", enabled = ravvEnabled, onClick = onOpenRavvSettings)
                Spacer(modifier = Modifier.width(4.dp))
                IndicatorPill(label = "TSI", enabled = tsiEnabled, onClick = onOpenTsiSettings)
                Spacer(modifier = Modifier.width(4.dp))
                IndicatorPill(label = "RIT", enabled = ritEnabled, onClick = onOpenRitSettings)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f))
        }
    }
}

@Composable
private fun IndicatorPill(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        color = if (enabled) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(
            1.dp,
            if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier.clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(if (enabled) BullGreen else MaterialTheme.colorScheme.onSurfaceVariant)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = if (enabled) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
    }
}

@Composable
private fun SubPaneReadoutStrip(
    tsiEnabled: Boolean,
    tsiBar: com.siam.dmiatrl.indicator.tsi.TsiBarOutput?,
    tsiCollapsed: Boolean,
    oiStatus: com.siam.dmiatrl.data.model.OiAvailabilityStatus?,
    predates30dRetention: Boolean,
    onToggleTsiCollapse: () -> Unit,
    ritEnabled: Boolean,
    ritBar: com.siam.dmiatrl.indicator.rit.RawIntensityBarOutput?,
    ritCollapsed: Boolean,
    onToggleRitCollapse: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (tsiEnabled) {
            val tsiText = tsiBar?.tsi?.let { String.format(java.util.Locale.US, "%.1f%%", it) } ?: "N/A"
            val rawText = tsiBar?.rawMovePct?.let { String.format(java.util.Locale.US, "%.2f%%", it) } ?: "—"
            val yardText = tsiBar?.rawIntensityYardstick?.let { String.format(java.util.Locale.US, "%.2f%%", it) } ?: "—"
            val tsiColor = when {
                tsiBar?.tsi == null -> WarnAmber
                tsiBar.tsi >= 80.0 -> BullGreen
                tsiBar.tsi >= 60.0 -> Color(0xFFB2FF59)
                tsiBar.tsi >= 40.0 -> Color(0xFFFFEB3B)
                else -> BearRed
            }
            Row(
                modifier = Modifier.clickable { onToggleTsiCollapse() },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "TSI $tsiText",
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle).copy(fontWeight = FontWeight.Bold),
                    color = tsiColor
                )
                Text(
                    text = "Raw $rawText · Yd $yardText",
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (oiStatus != null && oiStatus != com.siam.dmiatrl.data.model.OiAvailabilityStatus.AVAILABLE) {
                    val statusLabel = if (predates30dRetention) "${oiStatus.label} (>30d)" else oiStatus.label
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = WarnAmber
                    )
                }
                Text(
                    text = if (tsiCollapsed) "▲" else "▼",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        if (tsiEnabled && ritEnabled) {
            Text(
                text = "|",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline
            )
        }

        if (ritEnabled) {
            val rmText = ritBar?.rawMovePct?.let { String.format(java.util.Locale.US, "%.2f%%", it) } ?: "—"
            val ysText = ritBar?.yardstickSma?.let { String.format(java.util.Locale.US, "%.2f%%", it) } ?: "—"
            val ritColor = if (ritBar?.isRising == true) BullGreen else BearRed
            val sigTag = when {
                ritBar == null || ritBar.rawMovePct == null -> ""
                ritBar.isSpike && ritBar.isDrop -> " SPIKE/DROP"
                ritBar.isSpike -> " SPIKE"
                ritBar.isDrop -> " DROP"
                else -> ""
            }
            Row(
                modifier = Modifier.clickable { onToggleRitCollapse() },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "RIT $rmText",
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle).copy(fontWeight = FontWeight.Bold),
                    color = if (ritBar?.rawMovePct == null) MaterialTheme.colorScheme.onSurfaceVariant else ritColor
                )
                Text(
                    text = "SMA $ysText$sigTag",
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = if (ritCollapsed) "▲" else "▼",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun OhlcvReadoutStrip(
    crosshair: CrosshairReadout?,
    fallbackCandle: com.siam.dmiatrl.data.model.Candle?,
    precision: Int
) {
    val open = crosshair?.open ?: fallbackCandle?.open
    val high = crosshair?.high ?: fallbackCandle?.high
    val low = crosshair?.low ?: fallbackCandle?.low
    val close = crosshair?.close ?: fallbackCandle?.close
    val vol = crosshair?.volume ?: fallbackCandle?.volume
    val isClosed = crosshair?.isClosed ?: fallbackCandle?.isClosed
    val valueColor = if (open != null && close != null && close >= open) BullGreen else BearRed

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OhlcPair("O", FormatUtils.formatPrice(open, precision), valueColor)
        OhlcPair("H", FormatUtils.formatPrice(high, precision), valueColor)
        OhlcPair("L", FormatUtils.formatPrice(low, precision), valueColor)
        OhlcPair("C", FormatUtils.formatPrice(close, precision), valueColor)
        OhlcPair("V", FormatUtils.formatVolume(vol), MaterialTheme.colorScheme.onSurface)
        if (isClosed != null) {
            Text(
                text = if (isClosed) "CLOSED" else "FORMING",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = if (isClosed) MaterialTheme.colorScheme.onSurfaceVariant else WarnAmber
            )
        }
        if (crosshair != null) {
            Text(
                text = FormatUtils.formatTimestampUtc(crosshair.timeSec * 1000L),
                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun OhlcPair(label: String, value: String, color: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle).copy(fontWeight = FontWeight.Medium),
            color = color
        )
    }
}

@Composable
private fun StatusBanner(text: String, isWarning: Boolean) {
    val bg = if (isWarning) WarnAmber.copy(alpha = 0.14f) else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    val fg = if (isWarning) WarnAmber else MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (isWarning) {
            Icon(
                imageVector = Icons.Default.WarningAmber,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(14.dp)
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = 1
        )
    }
}

@Composable
private fun SelectionToolBar(
    activeMode: ChartToolMode,
    hasSelection: Boolean,
    onSelectMode: (ChartToolMode) -> Unit,
    onClear: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ToolButton(
                    label = "Crosshair",
                    icon = Icons.Default.AddLocationAlt,
                    selected = activeMode == ChartToolMode.BROWSE,
                    onClick = { onSelectMode(ChartToolMode.BROWSE) }
                )
                ToolButton(
                    label = "Candle",
                    icon = Icons.Default.CandlestickChart,
                    selected = activeMode == ChartToolMode.CANDLE,
                    onClick = { onSelectMode(ChartToolMode.CANDLE) }
                )
                ToolButton(
                    label = "Price Line",
                    icon = Icons.Default.HorizontalRule,
                    selected = activeMode == ChartToolMode.PRICE,
                    onClick = { onSelectMode(ChartToolMode.PRICE) }
                )
                ToolButton(
                    label = "Range",
                    icon = Icons.Default.OpenInFull,
                    selected = activeMode == ChartToolMode.RANGE,
                    onClick = { onSelectMode(ChartToolMode.RANGE) }
                )
                if (hasSelection) {
                    Surface(
                        color = BearRed.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { onClear() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = "Clear selection",
                                tint = BearRed,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Clear",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                color = BearRed
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier.clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
