package com.siam.dmiatrl.ui.viewmodel

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.siam.dmiatrl.chart.bridge.CrosshairReadout
import com.siam.dmiatrl.chart.selection.ChartSelection
import com.siam.dmiatrl.chart.selection.ChartSelectionValidator
import com.siam.dmiatrl.chart.selection.ChartToolMode
import com.siam.dmiatrl.data.cache.SqliteCandleCache
import com.siam.dmiatrl.data.cache.SqliteOiCache
import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.DataFreshness
import com.siam.dmiatrl.data.model.MarketSymbol
import com.siam.dmiatrl.data.model.MarketWindowState
import com.siam.dmiatrl.data.model.OiAvailabilityStatus
import com.siam.dmiatrl.data.model.OiCoverageState
import com.siam.dmiatrl.data.model.OiSample
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.BinanceFuturesApi
import com.siam.dmiatrl.data.network.BinanceOiPaginator
import com.siam.dmiatrl.data.network.PremiumIndexSample
import com.siam.dmiatrl.data.network.RateLimitException
import com.siam.dmiatrl.data.network.RatioSample
import com.siam.dmiatrl.data.pref.AppPreferences
import com.siam.dmiatrl.data.repository.MarketDataRepository
import com.siam.dmiatrl.engine.CausalTelemetryResolver
import com.siam.dmiatrl.engine.FullTelemetryEvaluator
import com.siam.dmiatrl.engine.FullTelemetryState
import com.siam.dmiatrl.engine.TelemetryConfig
import com.siam.dmiatrl.indicator.IndicatorRegistry
import com.siam.dmiatrl.indicator.ravv.RavvAdxAnchoredVwap
import com.siam.dmiatrl.indicator.ravv.RavvBarOutput
import com.siam.dmiatrl.indicator.ravv.RavvSeriesResult
import com.siam.dmiatrl.indicator.ravv.RavvSettings
import com.siam.dmiatrl.indicator.rit.RawIntensityBarOutput
import com.siam.dmiatrl.indicator.rit.RawIntensityIndicator
import com.siam.dmiatrl.indicator.rit.RawIntensitySeriesResult
import com.siam.dmiatrl.indicator.rit.RawIntensitySettings
import com.siam.dmiatrl.indicator.tsi.TsiBarOutput
import com.siam.dmiatrl.indicator.tsi.TsiIndicator
import com.siam.dmiatrl.indicator.tsi.TsiSeriesResult
import com.siam.dmiatrl.indicator.tsi.TsiSettings
import com.siam.dmiatrl.DmiatrlApplication
import com.siam.dmiatrl.harvester.HarvestSessionConfig
import com.siam.dmiatrl.harvester.HarvestSessionState
import com.siam.dmiatrl.harvester.HarvesterStorageStats
import com.siam.dmiatrl.harvester.RecordedTelemetryEvent
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleAnchorProvenance
import com.siam.dmiatrl.rule.RuleCondition
import com.siam.dmiatrl.rule.RuleConditionGroup
import com.siam.dmiatrl.rule.RuleDirection
import com.siam.dmiatrl.rule.RuleLogicOp
import com.siam.dmiatrl.rule.RuleRevisionSnapshot
import com.siam.dmiatrl.rule.SavedRuleRecord
import com.siam.dmiatrl.rule.SqliteRuleStore
import com.siam.dmiatrl.telemetry.ConditionOperator
import com.siam.dmiatrl.telemetry.IndicatorBarSnapshot
import com.siam.dmiatrl.telemetry.IndicatorTelemetryResolver
import com.siam.dmiatrl.telemetry.SavedChartSnapshot
import com.siam.dmiatrl.telemetry.TelemetryAlignmentResult
import com.siam.dmiatrl.telemetry.TelemetryAvailability
import com.siam.dmiatrl.telemetry.TelemetryFieldType
import com.siam.dmiatrl.telemetry.TelemetryImportProgress
import com.siam.dmiatrl.telemetry.TelemetryImportService
import com.siam.dmiatrl.telemetry.TelemetryImportSummary
import com.siam.dmiatrl.telemetry.TelemetrySnapshot
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

data class ChartChromeState(
    val selectedSymbol: String = MarketSymbol.DEFAULT_SYMBOL,
    val activeMetadata: MarketSymbol = MarketSymbol.SEED_METADATA.first(),
    val selectedTimeframe: Timeframe = Timeframe.DEFAULT,
    val isDarkTheme: Boolean = true,
    val toolMode: ChartToolMode = ChartToolMode.BROWSE,
    val selection: ChartSelection? = null,
    val pendingRangeStartMs: Long? = null,
    val isInspectorExpanded: Boolean = false,
    val isScrolledAway: Boolean = false,
    val statusNotice: String? = null,
    val ravvSettings: RavvSettings = RavvSettings(),
    val tsiSettings: TsiSettings = TsiSettings(),
    val ritSettings: RawIntensitySettings = RawIntensitySettings()
)

private data class IndicatorComputeKey(
    val symbol: String,
    val timeframe: Timeframe,
    val closedCount: Int,
    val firstOpenMs: Long,
    val lastClosedOpenMs: Long,
    val gapCount: Int
)

class ChartViewModel(
    application: Application,
    private val savedStateHandle: SavedStateHandle
) : AndroidViewModel(application) {

    private val app = application as DmiatrlApplication
    private val prefs = app.prefs
    private val cache = SqliteCandleCache(application)
    private val oiCache = SqliteOiCache(application)
    private val telemetryStore = app.telemetryStore
    private val ruleStore = app.ruleStore
    private val harvesterStore = app.harvesterStore
    private val harvesterCoordinator = app.harvesterCoordinator
    private val telemetryImporter = TelemetryImportService(telemetryStore)
    private val stateJson = Json { ignoreUnknownKeys = true }
    // Share the app-scoped rate-limited API client with HarvesterCoordinator.
    private val api = app.api

    private val initialRavvSettings = prefs.getRavvSettings()
    private val initialTsiSettings = prefs.getTsiSettings()
    private val initialRitSettings = prefs.getRawIntensitySettings()

    val indicatorRegistry = IndicatorRegistry(
        initialIndicators = listOf(
            RavvAdxAnchoredVwap(initialRavvSettings),
            TsiIndicator(initialTsiSettings),
            RawIntensityIndicator(initialRitSettings)
        )
    )

    private val repository = MarketDataRepository(
        api = api,
        cache = cache,
        prefs = prefs,
        isNetworkAvailable = { checkNetworkConnected() }
    )

    val windowState: StateFlow<MarketWindowState> = repository.windowState
    val freshness: StateFlow<DataFreshness> = repository.freshness
    val availableSymbols: StateFlow<List<MarketSymbol>> = repository.symbols
    val liveTick: StateFlow<Candle?> = repository.liveTick

    private val _crosshair = MutableStateFlow<CrosshairReadout?>(null)
    val crosshair: StateFlow<CrosshairReadout?> = _crosshair.asStateFlow()

    private val _ravvSeries = MutableStateFlow<RavvSeriesResult?>(null)
    val ravvSeries: StateFlow<RavvSeriesResult?> = _ravvSeries.asStateFlow()

    private val _ravvLiveBar = MutableStateFlow<RavvBarOutput?>(null)
    val ravvLiveBar: StateFlow<RavvBarOutput?> = _ravvLiveBar.asStateFlow()

    private val _oiCoverage = MutableStateFlow(OiCoverageState())
    val oiCoverage: StateFlow<OiCoverageState> = _oiCoverage.asStateFlow()

    private val _tsiSeries = MutableStateFlow<TsiSeriesResult?>(null)
    val tsiSeries: StateFlow<TsiSeriesResult?> = _tsiSeries.asStateFlow()

    private val _tsiLiveBar = MutableStateFlow<TsiBarOutput?>(null)
    val tsiLiveBar: StateFlow<TsiBarOutput?> = _tsiLiveBar.asStateFlow()

    private val _ritSeries = MutableStateFlow<RawIntensitySeriesResult?>(null)
    val ritSeries: StateFlow<RawIntensitySeriesResult?> = _ritSeries.asStateFlow()

    private val _ritLiveBar = MutableStateFlow<RawIntensityBarOutput?>(null)
    val ritLiveBar: StateFlow<RawIntensityBarOutput?> = _ritLiveBar.asStateFlow()

    // Part 2: Telemetry & Rule Studio state
    private val _telemetryAlignment = MutableStateFlow<TelemetryAlignmentResult?>(null)
    val telemetryAlignment: StateFlow<TelemetryAlignmentResult?> = _telemetryAlignment.asStateFlow()

    private val _telemetryHistory = MutableStateFlow<List<TelemetrySnapshot>>(emptyList())
    val telemetryHistory: StateFlow<List<TelemetrySnapshot>> = _telemetryHistory.asStateFlow()

    private val _totalTelemetryCount = MutableStateFlow(0)
    val totalTelemetryCount: StateFlow<Int> = _totalTelemetryCount.asStateFlow()

    private val _chartSnapshots = MutableStateFlow<List<SavedChartSnapshot>>(emptyList())
    val chartSnapshots: StateFlow<List<SavedChartSnapshot>> = _chartSnapshots.asStateFlow()

    private val _totalChartSnapshotCount = MutableStateFlow(0)
    val totalChartSnapshotCount: StateFlow<Int> = _totalChartSnapshotCount.asStateFlow()

    private val _filterHistoryBySymbolTf = MutableStateFlow(true)
    val filterHistoryBySymbolTf: StateFlow<Boolean> = _filterHistoryBySymbolTf.asStateFlow()

    private val _filterHistoryByChartRange = MutableStateFlow(false)
    val filterHistoryByChartRange: StateFlow<Boolean> = _filterHistoryByChartRange.asStateFlow()

    private val _historyDateFilterDays = MutableStateFlow(0) // 0=All, 1=Today, 7=7d, 30=30d
    val historyDateFilterDays: StateFlow<Int> = _historyDateFilterDays.asStateFlow()

    private val _importProgress = MutableStateFlow(TelemetryImportProgress())
    val importProgress: StateFlow<TelemetryImportProgress> = _importProgress.asStateFlow()

    private val _lastImportSummary = MutableStateFlow<TelemetryImportSummary?>(null)
    val lastImportSummary: StateFlow<TelemetryImportSummary?> = _lastImportSummary.asStateFlow()

    // Integrated Rule Studio & Harvester state (app-scoped coordinator)
    private val _savedRules = MutableStateFlow<List<SavedRuleRecord>>(emptyList())
    val savedRules: StateFlow<List<SavedRuleRecord>> = _savedRules.asStateFlow()

    private val _ruleEvents = MutableStateFlow<List<RecordedTelemetryEvent>>(emptyList())
    val ruleEvents: StateFlow<List<RecordedTelemetryEvent>> = _ruleEvents.asStateFlow()

    private val _independentObs = MutableStateFlow<List<RecordedTelemetryEvent>>(emptyList())
    val independentObs: StateFlow<List<RecordedTelemetryEvent>> = _independentObs.asStateFlow()

    val harvestSessions: StateFlow<List<HarvestSessionState>> = harvesterCoordinator.sessions
    val harvesterStorageStats: StateFlow<HarvesterStorageStats> = harvesterCoordinator.storageStats
    val harvesterSkipSnapshots: StateFlow<Map<String, com.siam.dmiatrl.rule.RuleSkipSnapshot>> = harvesterCoordinator.skipSnapshots
    val harvesterDiskLowWarning: StateFlow<String?> = harvesterCoordinator.diskLowWarning
    val outcomes: StateFlow<List<com.siam.dmiatrl.harvester.TrackedOutcome>> = harvesterCoordinator.outcomes
    val outcomeSummary: StateFlow<com.siam.dmiatrl.harvester.OutcomeSummaryStats> = harvesterCoordinator.outcomeSummary
    val universeMode: StateFlow<com.siam.dmiatrl.harvester.UniverseMode> = harvesterCoordinator.universeMode
    val customSymbols: StateFlow<List<String>> = harvesterCoordinator.customSymbols
    val scanStatus: StateFlow<com.siam.dmiatrl.harvester.ScanStatusSnapshot> = harvesterCoordinator.scanStatus
    val harvesterNotice: StateFlow<String?> = harvesterCoordinator.lastNotice

    // Full tunable Card 1–9 + VALT telemetry state
    private val _telemetryConfig = MutableStateFlow(prefs.getTelemetryConfig())
    val telemetryConfig: StateFlow<TelemetryConfig> = _telemetryConfig.asStateFlow()

    private val _fullTelemetry = MutableStateFlow<FullTelemetryState?>(null)
    val fullTelemetry: StateFlow<FullTelemetryState?> = _fullTelemetry.asStateFlow()

    private val _selectedBarTelemetry = MutableStateFlow<FullTelemetryState?>(null)
    val selectedBarTelemetry: StateFlow<FullTelemetryState?> = _selectedBarTelemetry.asStateFlow()

    private val _isSelectedBarHistorical = MutableStateFlow(false)
    val isSelectedBarHistorical: StateFlow<Boolean> = _isSelectedBarHistorical.asStateFlow()

    private var cachedPremiumIndex: PremiumIndexSample? = null
    private var cachedTopPositions: List<RatioSample> = emptyList()
    private var cachedGlobalLs: List<RatioSample> = emptyList()
    private var cachedTakerRatio: Double? = null
    private var cachedTopAccountRatio: Double? = null
    private var extrasFetchJob: Job? = null
    private var extrasPollLoopJob: Job? = null
    private var lastLiveTelemetryEvalMs: Long = 0L
    private var extrasSymTfKey: String = ""

    private var oiFetchJob: Job? = null
    private var lastOiKey: String = ""

    private val _chromeState = MutableStateFlow(
        ChartChromeState(
            selectedSymbol = savedStateHandle.get<String>(KEY_SYMBOL) ?: prefs.getSelectedSymbol(),
            selectedTimeframe = Timeframe.fromApi(
                savedStateHandle.get<String>(KEY_TIMEFRAME) ?: prefs.getSelectedTimeframe().apiValue
            ),
            isDarkTheme = savedStateHandle.get<Boolean>(KEY_DARK_THEME) ?: prefs.isDarkTheme(),
            toolMode = savedStateHandle.get<String>(KEY_TOOL_MODE)
                ?.let { runCatching { ChartToolMode.valueOf(it) }.getOrNull() }
                ?: ChartToolMode.BROWSE,
            selection = savedStateHandle.get<String>(KEY_SELECTION_JSON)
                ?.let { runCatching { stateJson.decodeFromString<ChartSelection>(it) }.getOrNull() },
            ravvSettings = initialRavvSettings,
            tsiSettings = initialTsiSettings,
            ritSettings = initialRitSettings
        )
    )
    val chromeState: StateFlow<ChartChromeState> = _chromeState.asStateFlow()

    init {
        val initial = _chromeState.value
        updateActiveMetadata(initial.selectedSymbol, availableSymbols.value)
        harvesterCoordinator.setActiveChartMarket(initial.selectedSymbol, initial.selectedTimeframe)
        repository.selectMarket(initial.selectedSymbol, initial.selectedTimeframe)
        syncOiHistory(initial.selectedSymbol, initial.selectedTimeframe, force = true)
        syncTelemetryExtras(initial.selectedSymbol, initial.selectedTimeframe, force = true)
        refreshTelemetryCountAndHistory()
        refreshRulesAndHarvester()
        initial.selection?.let {
            refreshTelemetryAlignment(it)
            recomputeSelectedBarTelemetry(it)
        }

        viewModelScope.launch {
            availableSymbols.collect { list ->
                updateActiveMetadata(_chromeState.value.selectedSymbol, list)
            }
        }

        // Recompute full chronological indicator series ONLY when closed history, symbol/TF, or gaps change.
        // Never recalculates on crosshair moves, zoom/pan, or intra-bar forming ticks.
        viewModelScope.launch {
            windowState
                .map { w ->
                    IndicatorComputeKey(
                        symbol = w.symbol,
                        timeframe = w.timeframe,
                        closedCount = w.closedCandles.size,
                        firstOpenMs = w.closedCandles.firstOrNull()?.openTimeMs ?: -1L,
                        lastClosedOpenMs = w.closedCandles.lastOrNull()?.openTimeMs ?: -1L,
                        gapCount = w.gaps.size
                    )
                }
                .distinctUntilChanged()
                .collect { key ->
                    val window = windowState.value
                    recomputeRavvSeries(window, _chromeState.value.ravvSettings)
                    recomputeTsiSeries(window, _chromeState.value.tsiSettings, _oiCoverage.value)
                    recomputeRitSeries(window, _chromeState.value.ritSettings)
                    recomputeFullTelemetry()
                    recomputeSelectedBarTelemetry(_chromeState.value.selection)
                    // Refresh / paginate OI unconditionally on closed-bar advance or left-edge prepend
                    // (decoupled from tsiSettings.enabled because Cards 1–9 require OI).
                    val oiSyncKey = "${key.symbol}_${key.timeframe.apiValue}_${key.firstOpenMs}_${key.lastClosedOpenMs}"
                    if (oiSyncKey != lastOiKey && key.closedCount > 0) {
                        syncOiHistory(key.symbol, key.timeframe, force = false)
                    }
                }
        }

        // Recompute TSI & Full Telemetry whenever OI coverage changes (without reloading candles)
        viewModelScope.launch {
            oiCoverage.collect { cov ->
                recomputeTsiSeries(windowState.value, _chromeState.value.tsiSettings, cov)
                recomputeFullTelemetry()
                recomputeSelectedBarTelemetry(_chromeState.value.selection)
            }
        }

        // Keep active CandleSelection synced and update provisional forming RAVV/TSI bars in O(1).
        viewModelScope.launch {
            repository.liveTick.collect { tick ->
                if (tick == null) return@collect

                _chromeState.update { state ->
                    val sel = state.selection
                    if (sel is ChartSelection.CandleSelection &&
                        sel.symbol.equals(state.selectedSymbol, ignoreCase = true) &&
                        sel.timeframe == state.selectedTimeframe &&
                        sel.openTimeMs == tick.openTimeMs
                    ) {
                        state.copy(selection = sel.refreshFrom(tick))
                    } else {
                        state
                    }
                }

                val window = windowState.value
                val ravvSettings = _chromeState.value.ravvSettings
                val rSeries = _ravvSeries.value
                if (ravvSettings.enabled && !tick.isClosed && rSeries != null &&
                    rSeries.symbol == window.symbol &&
                    rSeries.timeframe == window.timeframe &&
                    rSeries.finalizedState != null &&
                    tick.openTimeMs > rSeries.finalizedState.lastOpenTimeMs
                ) {
                    _ravvLiveBar.value = RavvAdxAnchoredVwap.computeProvisionalFormingBar(
                        finalizedState = rSeries.finalizedState,
                        formingCandle = tick,
                        timeframe = window.timeframe,
                        rawSettings = ravvSettings
                    )
                }

                val tsiSettings = _chromeState.value.tsiSettings
                val tSeries = _tsiSeries.value
                val cov = _oiCoverage.value
                if (tsiSettings.enabled && !tick.isClosed && tSeries != null &&
                    tSeries.symbol == window.symbol &&
                    tSeries.timeframe == window.timeframe &&
                    tSeries.finalizedState != null &&
                    tick.openTimeMs > tSeries.finalizedState.lastOpenTimeMs
                ) {
                    val liveOi = if (cov.symbol == window.symbol && cov.timeframe == window.timeframe) {
                        cov.liveSample
                    } else {
                        null
                    }
                    val aligned = TsiIndicator.resolveAlignedOi(
                        candle = tick,
                        oiByOpenTimeMs = emptyMap(),
                        liveOiSample = liveOi
                    )
                    _tsiLiveBar.value = TsiIndicator.computeProvisionalFormingBar(
                        finalizedState = tSeries.finalizedState,
                        formingCandle = tick,
                        timeframe = window.timeframe,
                        rawSettings = tsiSettings,
                        alignedOi = aligned
                    )
                }

                val ritSettings = _chromeState.value.ritSettings
                val ritSeriesCur = _ritSeries.value
                if (ritSettings.enabled && !tick.isClosed && ritSeriesCur != null &&
                    ritSeriesCur.symbol == window.symbol &&
                    ritSeriesCur.timeframe == window.timeframe &&
                    ritSeriesCur.finalizedState != null &&
                    tick.openTimeMs > ritSeriesCur.finalizedState.lastOpenTimeMs
                ) {
                    _ritLiveBar.value = RawIntensityIndicator.computeProvisionalFormingBar(
                        finalizedState = ritSeriesCur.finalizedState,
                        formingCandle = tick,
                        timeframe = window.timeframe,
                        rawSettings = ritSettings
                    )
                }

                // Throttled live Cards 1–9 recompute feeding Harvester & forward outcomes on intra-bar ticks.
                val nowMs = System.currentTimeMillis()
                if (tick.isClosed || nowMs - lastLiveTelemetryEvalMs >= LIVE_TELEMETRY_THROTTLE_MS) {
                    lastLiveTelemetryEvalMs = nowMs
                    recomputeFullTelemetry()
                }
            }
        }
    }

    private fun syncOiHistory(symbol: String, timeframe: Timeframe, force: Boolean) {
        val cleanSym = symbol.trim().uppercase()
        val period = OiSample.supportedBinancePeriod(timeframe)
        if (period == null) {
            oiFetchJob?.cancel()
            lastOiKey = "${cleanSym}_${timeframe.apiValue}_MISMATCH"
            _oiCoverage.value = OiCoverageState(
                symbol = cleanSym,
                timeframe = timeframe,
                status = OiAvailabilityStatus.CADENCE_MISMATCH,
                message = "${timeframe.label} unsupported by Binance openInterestHist (min 5m)"
            )
            return
        }

        val curWindow = windowState.value
        val firstOpenMs = curWindow.closedCandles.firstOrNull()?.openTimeMs ?: -1L
        val lastClosedMs = curWindow.closedCandles.lastOrNull()?.openTimeMs ?: -1L
        val targetKey = "${cleanSym}_${timeframe.apiValue}_${firstOpenMs}_$lastClosedMs"
        if (!force && targetKey == lastOiKey) return
        lastOiKey = targetKey

        oiFetchJob?.cancel()
        oiFetchJob = viewModelScope.launch {
            val nowMs = System.currentTimeMillis()
            val cutoffMs = OiSample.retentionCutoffMs(nowMs)
            val oldestNeededMs = firstOpenMs
            val predatesRetention = oldestNeededMs > 0L && oldestNeededMs < cutoffMs

            // 1. Load cached historical OI covering the active candle window
            val latestCached = oiCache.loadLatest(cleanSym, period, 1_500)
            val olderCached = if (oldestNeededMs > 0L && latestCached.isNotEmpty() && latestCached.first().timestampMs > oldestNeededMs) {
                oiCache.loadBefore(cleanSym, period, latestCached.first().timestampMs, 1_000)
            } else {
                emptyList()
            }
            val cached = mergeOiSamples(olderCached, latestCached)
            if (cleanSym != _chromeState.value.selectedSymbol || timeframe != _chromeState.value.selectedTimeframe) {
                return@launch
            }
            if (cached.isNotEmpty()) {
                _oiCoverage.value = OiCoverageState(
                    symbol = cleanSym,
                    timeframe = timeframe,
                    status = OiAvailabilityStatus.PARTIAL,
                    samples = cached,
                    message = if (predatesRetention) {
                        "Loaded ${cached.size} cached OI samples · predates 30d retention"
                    } else {
                        "Loaded ${cached.size} cached OI samples"
                    },
                    predates30dRetention = predatesRetention
                )
            } else {
                _oiCoverage.value = OiCoverageState(
                    symbol = cleanSym,
                    timeframe = timeframe,
                    status = OiAvailabilityStatus.LOADING,
                    message = "Fetching Binance openInterestHist ($period)…",
                    predates30dRetention = predatesRetention
                )
            }

            if (!checkNetworkConnected()) {
                _oiCoverage.update {
                    it.copy(
                        status = if (cached.isEmpty()) OiAvailabilityStatus.OFFLINE else OiAvailabilityStatus.PARTIAL,
                        message = if (cached.isEmpty()) {
                            "Offline — no cached OI"
                        } else if (predatesRetention) {
                            "Offline — cached OI (${cached.size} bars) · predates 30d retention"
                        } else {
                            "Offline — cached OI (${cached.size} bars)"
                        },
                        predates30dRetention = predatesRetention
                    )
                }
                return@launch
            }

            try {
                val paginationTargetMs = if (oldestNeededMs > 0L) oldestNeededMs else cutoffMs
                val (pagedHist, liveOi) = coroutineScope {
                    val histDef = async {
                        BinanceOiPaginator.fetchBackwardToTarget(
                            oldestNeededMs = paginationTargetMs,
                            initialEndTimeMs = null,
                            nowMs = nowMs,
                            maxPages = BinanceOiPaginator.DEFAULT_MAX_PAGES
                        ) { limit, endTimeMs ->
                            api.fetchOpenInterestHist(
                                symbol = cleanSym,
                                period = period,
                                limit = limit,
                                endTimeMs = endTimeMs
                            )
                        }
                    }
                    val liveDef = async { runCatching { api.fetchLiveOpenInterest(cleanSym, period) }.getOrNull() }
                    histDef.await() to liveDef.await()
                }
                if (cleanSym != _chromeState.value.selectedSymbol || timeframe != _chromeState.value.selectedTimeframe) {
                    return@launch
                }
                if (pagedHist.samples.isNotEmpty()) {
                    oiCache.upsertSamples(cleanSym, period, pagedHist.samples)
                    oiCache.pruneExcess(cleanSym, period)
                }
                val merged = mergeOiSamples(cached, pagedHist.samples)
                val finalPredates = predatesRetention || pagedHist.predates30dRetention
                val statusMsg = when {
                    merged.isEmpty() && finalPredates -> "No OI returned — range predates 30d Binance retention"
                    merged.isEmpty() -> "No OI history returned for $cleanSym $period"
                    finalPredates -> "Binance openInterestHist ($period, ${pagedHist.pagesFetched}p) · predates 30d retention"
                    else -> "Binance openInterestHist ($period, ${pagedHist.pagesFetched}p, ~30d retention)"
                }
                _oiCoverage.value = OiCoverageState(
                    symbol = cleanSym,
                    timeframe = timeframe,
                    status = when {
                        merged.isEmpty() -> OiAvailabilityStatus.UNAVAILABLE
                        finalPredates -> OiAvailabilityStatus.PARTIAL
                        else -> OiAvailabilityStatus.AVAILABLE
                    },
                    samples = merged,
                    liveSample = liveOi,
                    lastFetchedMs = System.currentTimeMillis(),
                    message = statusMsg,
                    predates30dRetention = finalPredates
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (rle: RateLimitException) {
                _oiCoverage.update {
                    it.copy(
                        status = if (cached.isNotEmpty()) OiAvailabilityStatus.PARTIAL else OiAvailabilityStatus.UNAVAILABLE,
                        message = rle.message,
                        predates30dRetention = predatesRetention
                    )
                }
            } catch (e: IOException) {
                _oiCoverage.update {
                    it.copy(
                        status = if (cached.isNotEmpty()) OiAvailabilityStatus.PARTIAL else OiAvailabilityStatus.UNAVAILABLE,
                        message = e.message ?: "OI fetch failed",
                        predates30dRetention = predatesRetention
                    )
                }
            }
        }
    }

    private fun mergeOiSamples(existing: List<OiSample>, incoming: List<OiSample>): List<OiSample> {
        val map = sortedMapOf<Long, OiSample>()
        for (s in existing) if (s.isValid()) map[s.timestampMs] = s
        for (s in incoming) if (s.isValid()) map[s.timestampMs] = s
        val values = map.values.toList()
        return if (values.size > 1_500) values.subList(values.size - 1_500, values.size) else values
    }

    private fun recomputeRavvSeries(window: MarketWindowState, settings: RavvSettings) {
        if (!settings.enabled || (window.closedCandles.isEmpty() && window.formingCandle == null)) {
            _ravvSeries.value = RavvSeriesResult(
                symbol = window.symbol,
                timeframe = window.timeframe,
                settings = settings,
                bars = emptyList(),
                finalizedCount = 0,
                finalizedState = null
            )
            _ravvLiveBar.value = null
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                RavvAdxAnchoredVwap.computeSeries(
                    symbol = window.symbol,
                    timeframe = window.timeframe,
                    candles = window.allCandlesAscending(),
                    rawSettings = settings
                )
            }
            val currentWindow = windowState.value
            val currentSettings = _chromeState.value.ravvSettings
            if (result.symbol == currentWindow.symbol &&
                result.timeframe == currentWindow.timeframe &&
                result.settings == currentSettings.validated()
            ) {
                _ravvSeries.value = result
                val forming = currentWindow.formingCandle
                _ravvLiveBar.value = if (forming != null && result.finalizedState != null &&
                    forming.openTimeMs > result.finalizedState.lastOpenTimeMs
                ) {
                    RavvAdxAnchoredVwap.computeProvisionalFormingBar(
                        finalizedState = result.finalizedState,
                        formingCandle = forming,
                        timeframe = currentWindow.timeframe,
                        rawSettings = currentSettings
                    )
                } else {
                    null
                }
            }
        }
    }

    private fun recomputeTsiSeries(
        window: MarketWindowState,
        settings: TsiSettings,
        coverage: OiCoverageState
    ) {
        if (!settings.enabled || (window.closedCandles.isEmpty() && window.formingCandle == null)) {
            _tsiSeries.value = TsiSeriesResult(
                symbol = window.symbol,
                timeframe = window.timeframe,
                settings = settings,
                oiStatus = coverage.status,
                oiCoverageBars = 0,
                totalBars = 0,
                bars = emptyList(),
                finalizedState = null,
                oiStatusMessage = coverage.message
            )
            _tsiLiveBar.value = null
            return
        }
        val alignedMap = if (coverage.symbol == window.symbol && coverage.timeframe == window.timeframe) {
            coverage.toAlignedMap()
        } else {
            emptyMap()
        }
        val liveOi = if (coverage.symbol == window.symbol && coverage.timeframe == window.timeframe) {
            coverage.liveSample
        } else {
            null
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                TsiIndicator.computeSeries(
                    symbol = window.symbol,
                    timeframe = window.timeframe,
                    candles = window.allCandlesAscending(),
                    rawSettings = settings,
                    oiByOpenTimeMs = alignedMap,
                    liveOiSample = liveOi,
                    oiStatus = if (coverage.symbol == window.symbol && coverage.timeframe == window.timeframe) {
                        coverage.status
                    } else {
                        OiAvailabilityStatus.LOADING
                    },
                    oiMessage = if (coverage.symbol == window.symbol && coverage.timeframe == window.timeframe) {
                        coverage.message
                    } else {
                        null
                    }
                )
            }
            val currentWindow = windowState.value
            val currentSettings = _chromeState.value.tsiSettings
            if (result.symbol == currentWindow.symbol &&
                result.timeframe == currentWindow.timeframe &&
                result.settings == currentSettings.validated()
            ) {
                _tsiSeries.value = result
                val forming = currentWindow.formingCandle
                _tsiLiveBar.value = if (forming != null && result.finalizedState != null &&
                    forming.openTimeMs > result.finalizedState.lastOpenTimeMs
                ) {
                    val fOi = TsiIndicator.resolveAlignedOi(forming, alignedMap, liveOi)
                    TsiIndicator.computeProvisionalFormingBar(
                        finalizedState = result.finalizedState,
                        formingCandle = forming,
                        timeframe = currentWindow.timeframe,
                        rawSettings = currentSettings,
                        alignedOi = fOi
                    )
                } else {
                    null
                }
            }
        }
    }

    fun updateRavvSettings(settings: RavvSettings) {
        val clean = settings.validated()
        if (clean == _chromeState.value.ravvSettings) return
        prefs.saveRavvSettings(clean)
        indicatorRegistry.register(RavvAdxAnchoredVwap(clean))
        _chromeState.update { it.copy(ravvSettings = clean) }
        recomputeRavvSeries(windowState.value, clean)
    }

    fun resetRavvSettings() {
        updateRavvSettings(RavvSettings(enabled = _chromeState.value.ravvSettings.enabled))
    }

    fun updateTsiSettings(settings: TsiSettings) {
        val clean = settings.validated()
        if (clean == _chromeState.value.tsiSettings) return
        val wasEnabled = _chromeState.value.tsiSettings.enabled
        prefs.saveTsiSettings(clean)
        indicatorRegistry.register(TsiIndicator(clean))
        _chromeState.update { it.copy(tsiSettings = clean) }
        if (clean.enabled && !wasEnabled) {
            syncOiHistory(_chromeState.value.selectedSymbol, _chromeState.value.selectedTimeframe, force = false)
        }
        recomputeTsiSeries(windowState.value, clean, _oiCoverage.value)
    }

    fun resetTsiSettings() {
        val cur = _chromeState.value.tsiSettings
        updateTsiSettings(TsiSettings(enabled = cur.enabled, collapsed = cur.collapsed))
    }

    fun findTsiBarAt(openTimeMs: Long): TsiBarOutput? {
        val live = _tsiLiveBar.value
        if (live != null && live.openTimeMs == openTimeMs) return live
        val list = _tsiSeries.value?.bars ?: return null
        return list.binarySearchBy(openTimeMs) { it.openTimeMs }
            .takeIf { it >= 0 }
            ?.let { list[it] }
    }

    private fun recomputeRitSeries(window: MarketWindowState, settings: RawIntensitySettings) {
        if (!settings.enabled || (window.closedCandles.isEmpty() && window.formingCandle == null)) {
            _ritSeries.value = RawIntensitySeriesResult(
                symbol = window.symbol,
                timeframe = window.timeframe,
                settings = settings,
                bars = emptyList(),
                finalizedState = null
            )
            _ritLiveBar.value = null
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                RawIntensityIndicator.computeSeries(
                    symbol = window.symbol,
                    timeframe = window.timeframe,
                    candles = window.allCandlesAscending(),
                    rawSettings = settings
                )
            }
            val currentWindow = windowState.value
            val currentSettings = _chromeState.value.ritSettings
            if (result.symbol == currentWindow.symbol &&
                result.timeframe == currentWindow.timeframe &&
                result.settings == currentSettings.validated()
            ) {
                _ritSeries.value = result
                val forming = currentWindow.formingCandle
                _ritLiveBar.value = if (forming != null && result.finalizedState != null &&
                    forming.openTimeMs > result.finalizedState.lastOpenTimeMs
                ) {
                    RawIntensityIndicator.computeProvisionalFormingBar(
                        finalizedState = result.finalizedState,
                        formingCandle = forming,
                        timeframe = currentWindow.timeframe,
                        rawSettings = currentSettings
                    )
                } else {
                    null
                }
            }
        }
    }

    fun updateRitSettings(settings: RawIntensitySettings) {
        val clean = settings.validated()
        if (clean == _chromeState.value.ritSettings) return
        prefs.saveRawIntensitySettings(clean)
        indicatorRegistry.register(RawIntensityIndicator(clean))
        _chromeState.update { it.copy(ritSettings = clean) }
        recomputeRitSeries(windowState.value, clean)
    }

    fun resetRitSettings() {
        val cur = _chromeState.value.ritSettings
        updateRitSettings(RawIntensitySettings(enabled = cur.enabled, collapsed = cur.collapsed))
    }

    fun findRavvBarAt(openTimeMs: Long): RavvBarOutput? {
        val live = _ravvLiveBar.value
        if (live != null && live.openTimeMs == openTimeMs) return live
        val list = _ravvSeries.value?.bars ?: return null
        return list.binarySearchBy(openTimeMs) { it.openTimeMs }
            .takeIf { it >= 0 }
            ?.let { list[it] }
    }

    fun findRitBarAt(openTimeMs: Long): RawIntensityBarOutput? {
        val live = _ritLiveBar.value
        if (live != null && live.openTimeMs == openTimeMs) return live
        val list = _ritSeries.value?.bars ?: return null
        return list.binarySearchBy(openTimeMs) { it.openTimeMs }
            .takeIf { it >= 0 }
            ?.let { list[it] }
    }

    private fun updateActiveMetadata(symbol: String, list: List<MarketSymbol>) {
        val found = list.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }
            ?: MarketSymbol.SEED_METADATA.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }
            ?: MarketSymbol(symbol = symbol, baseAsset = symbol.removeSuffix("USDT"))
        _chromeState.update { it.copy(activeMetadata = found) }
    }

    fun selectSymbol(symbol: String) {
        val clean = symbol.trim().uppercase()
        if (clean.isEmpty() || clean == _chromeState.value.selectedSymbol) return
        savedStateHandle[KEY_SYMBOL] = clean
        savedStateHandle[KEY_SELECTION_JSON] = null
        prefs.setSelectedSymbol(clean)
        updateActiveMetadata(clean, availableSymbols.value)
        _crosshair.value = null
        _ravvLiveBar.value = null
        _tsiLiveBar.value = null
        _ritLiveBar.value = null
        _telemetryAlignment.value = null
        _selectedBarTelemetry.value = null
        _isSelectedBarHistorical.value = false
        _chromeState.update {
            it.copy(
                selectedSymbol = clean,
                selection = null,
                pendingRangeStartMs = null,
                isInspectorExpanded = false,
                statusNotice = null
            )
        }
        harvesterCoordinator.setActiveChartMarket(clean, _chromeState.value.selectedTimeframe)
        repository.selectMarket(clean, _chromeState.value.selectedTimeframe)
        syncOiHistory(clean, _chromeState.value.selectedTimeframe, force = true)
        syncTelemetryExtras(clean, _chromeState.value.selectedTimeframe, force = true)
        refreshTelemetryHistory()
    }

    fun selectTimeframe(timeframe: Timeframe) {
        if (timeframe == _chromeState.value.selectedTimeframe) return
        savedStateHandle[KEY_TIMEFRAME] = timeframe.apiValue
        savedStateHandle[KEY_SELECTION_JSON] = null
        prefs.setSelectedTimeframe(timeframe)
        _crosshair.value = null
        _ravvLiveBar.value = null
        _tsiLiveBar.value = null
        _ritLiveBar.value = null
        _telemetryAlignment.value = null
        _selectedBarTelemetry.value = null
        _isSelectedBarHistorical.value = false
        _chromeState.update {
            it.copy(
                selectedTimeframe = timeframe,
                selection = null,
                pendingRangeStartMs = null,
                isInspectorExpanded = false,
                statusNotice = null
            )
        }
        harvesterCoordinator.setActiveChartMarket(_chromeState.value.selectedSymbol, timeframe)
        repository.selectMarket(_chromeState.value.selectedSymbol, timeframe)
        syncOiHistory(_chromeState.value.selectedSymbol, timeframe, force = true)
        syncTelemetryExtras(_chromeState.value.selectedSymbol, timeframe, force = true)
        refreshTelemetryHistory()
    }

    fun toggleTheme() {
        val next = !_chromeState.value.isDarkTheme
        savedStateHandle[KEY_DARK_THEME] = next
        prefs.setDarkTheme(next)
        _chromeState.update { it.copy(isDarkTheme = next) }
    }

    fun setToolMode(mode: ChartToolMode) {
        savedStateHandle[KEY_TOOL_MODE] = mode.name
        _chromeState.update {
            it.copy(
                toolMode = mode,
                pendingRangeStartMs = if (mode == ChartToolMode.RANGE) it.pendingRangeStartMs else null,
                statusNotice = when (mode) {
                    ChartToolMode.BROWSE -> null
                    ChartToolMode.CANDLE -> "Tap a candle to inspect"
                    ChartToolMode.PRICE -> "Tap a price level on the chart"
                    ChartToolMode.RANGE -> "Tap start candle for range"
                }
            )
        }
    }

    fun onCrosshairChanged(readout: CrosshairReadout?) {
        _crosshair.value = readout
    }

    fun onCandleSelected(openTimeMs: Long) {
        val window = windowState.value
        when (val result = ChartSelectionValidator.buildCandleSelection(window, openTimeMs)) {
            is ChartSelectionValidator.ValidationResult.Valid -> {
                persistSelection(result.selection)
                refreshTelemetryAlignment(result.selection)
                recomputeSelectedBarTelemetry(result.selection)
                _chromeState.update {
                    it.copy(
                        selection = result.selection,
                        pendingRangeStartMs = null,
                        isInspectorExpanded = true,
                        statusNotice = null
                    )
                }
            }
            is ChartSelectionValidator.ValidationResult.Rejected -> {
                _chromeState.update { it.copy(statusNotice = result.reason) }
            }
        }
    }

    fun onPriceSelected(price: Double, referenceTimestampMs: Long?) {
        val window = windowState.value
        when (
            val result = ChartSelectionValidator.buildPriceSelection(
                window = window,
                price = price,
                selectedAtMs = System.currentTimeMillis(),
                referenceTimestampMs = referenceTimestampMs
            )
        ) {
            is ChartSelectionValidator.ValidationResult.Valid -> {
                persistSelection(result.selection)
                refreshTelemetryAlignment(result.selection)
                _chromeState.update {
                    it.copy(
                        selection = result.selection,
                        pendingRangeStartMs = null,
                        isInspectorExpanded = true,
                        statusNotice = null
                    )
                }
            }
            is ChartSelectionValidator.ValidationResult.Rejected -> {
                _chromeState.update { it.copy(statusNotice = result.reason) }
            }
        }
    }

    fun onRangeAnchorSet(openTimeMs: Long) {
        _chromeState.update {
            it.copy(
                pendingRangeStartMs = openTimeMs,
                statusNotice = "Tap end candle to complete range"
            )
        }
    }

    fun onRangeCompleted(
        firstTimestampMs: Long,
        secondTimestampMs: Long,
        firstPrice: Double,
        secondPrice: Double
    ) {
        val window = windowState.value
        when (
            val result = ChartSelectionValidator.buildRangeSelection(
                window = window,
                firstTimestampMs = firstTimestampMs,
                secondTimestampMs = secondTimestampMs,
                firstPrice = firstPrice,
                secondPrice = secondPrice
            )
        ) {
            is ChartSelectionValidator.ValidationResult.Valid -> {
                persistSelection(result.selection)
                refreshTelemetryAlignment(result.selection)
                _chromeState.update {
                    it.copy(
                        selection = result.selection,
                        pendingRangeStartMs = null,
                        isInspectorExpanded = true,
                        statusNotice = null
                    )
                }
            }
            is ChartSelectionValidator.ValidationResult.Rejected -> {
                _chromeState.update {
                    it.copy(
                        pendingRangeStartMs = null,
                        statusNotice = result.reason
                    )
                }
            }
        }
    }

    fun onSelectionRejected(reason: String) {
        _chromeState.update { it.copy(statusNotice = reason) }
    }

    fun clearSelection() {
        persistSelection(null)
        _telemetryAlignment.value = null
        _selectedBarTelemetry.value = null
        _isSelectedBarHistorical.value = false
        _filterHistoryByChartRange.value = false
        _chromeState.update {
            it.copy(
                selection = null,
                pendingRangeStartMs = null,
                isInspectorExpanded = false,
                statusNotice = null
            )
        }
    }

    // ==================== PART 2: TELEMETRY & RULE STUDIO ====================

    private fun persistSelection(selection: ChartSelection?) {
        savedStateHandle[KEY_SELECTION_JSON] = selection?.let {
            runCatching { stateJson.encodeToString(it) }.getOrNull()
        }
    }

    fun indicatorValuesAt(openTimeMs: Long): IndicatorBarSnapshot = IndicatorTelemetryResolver.resolveAt(
        symbol = _chromeState.value.selectedSymbol,
        timeframe = _chromeState.value.selectedTimeframe,
        openTimeMs = openTimeMs,
        tsiBar = findTsiBarAt(openTimeMs),
        ritBar = findRitBarAt(openTimeMs)
    )

    private fun refreshTelemetryAlignment(selection: ChartSelection?) {
        if (selection == null) {
            _telemetryAlignment.value = null
            return
        }
        viewModelScope.launch {
            val indBar = when (selection) {
                is ChartSelection.CandleSelection -> indicatorValuesAt(selection.openTimeMs)
                is ChartSelection.PriceSelection -> selection.referenceTimestampMs?.let { indicatorValuesAt(it) }
                is ChartSelection.RangeSelection -> null
            }
            _telemetryAlignment.value = telemetryStore.resolveAlignment(selection, indBar)
        }
    }

    private fun refreshTelemetryCountAndHistory() {
        viewModelScope.launch {
            _totalTelemetryCount.value = telemetryStore.countAll()
            _totalChartSnapshotCount.value = telemetryStore.countChartSnapshots()
            refreshTelemetryHistoryInternal()
            refreshTelemetryAlignment(_chromeState.value.selection)
        }
    }

    fun saveActiveSelectionObservation() {
        val sel = _chromeState.value.selection ?: return
        val window = windowState.value
        val nowMs = System.currentTimeMillis()
        val cov = _oiCoverage.value
        val oiStatusLabel = if (cov.symbol == window.symbol && cov.timeframe == window.timeframe) {
            cov.status.label + if (cov.predates30dRetention) " (>30d)" else ""
        } else {
            "unavailable"
        }
        val oiSrc = if (cov.symbol == window.symbol && cov.timeframe == window.timeframe) cov.source else null
        val snapshots = when (sel) {
            is ChartSelection.CandleSelection -> {
                val candle = window.findCandleByOpenTime(sel.openTimeMs) ?: return
                listOf(
                    IndicatorTelemetryResolver.buildChartSnapshot(
                        symbol = sel.symbol,
                        timeframe = sel.timeframe,
                        candle = candle,
                        tsiBar = findTsiBarAt(candle.openTimeMs),
                        ritBar = findRitBarAt(candle.openTimeMs),
                        capturedAtMs = nowMs,
                        selectionType = "CANDLE",
                        oiStatusLabel = oiStatusLabel,
                        oiSource = oiSrc
                    )
                )
            }
            is ChartSelection.RangeSelection -> {
                val lo = minOf(sel.startTimestampMs, sel.endTimestampMs)
                val hi = maxOf(sel.startTimestampMs, sel.endTimestampMs)
                window.allCandlesAscending()
                    .filter { it.openTimeMs in lo..hi }
                    .map { candle ->
                        IndicatorTelemetryResolver.buildChartSnapshot(
                            symbol = sel.symbol,
                            timeframe = sel.timeframe,
                            candle = candle,
                            tsiBar = findTsiBarAt(candle.openTimeMs),
                            ritBar = findRitBarAt(candle.openTimeMs),
                            capturedAtMs = nowMs,
                            selectionType = "RANGE",
                            rangeStartMs = lo,
                            rangeEndMs = hi,
                            hasGaps = sel.hasGaps,
                            gapCount = sel.gapCount,
                            oiStatusLabel = oiStatusLabel,
                            oiSource = oiSrc
                        )
                    }
            }
            is ChartSelection.PriceSelection -> emptyList()
        }
        if (snapshots.isEmpty()) return
        viewModelScope.launch {
            val (inserted, duplicates) = telemetryStore.insertChartSnapshots(snapshots)
            _totalChartSnapshotCount.value = telemetryStore.countChartSnapshots()
            refreshTelemetryHistoryInternal()
            val label = when {
                inserted == 0 && duplicates > 0 ->
                    "Observation already saved (no duplicate created)"
                duplicates > 0 ->
                    "Saved $inserted new observation(s) ($duplicates already saved)"
                inserted == 1 ->
                    "Saved observation (${snapshots.first().sourceType.label})"
                else ->
                    "Saved $inserted range observations (${snapshots.first().sourceType.label})"
            }
            _chromeState.update { it.copy(statusNotice = label) }
        }
    }

    fun setHistoryDateFilterDays(days: Int) {
        _historyDateFilterDays.value = days
        refreshTelemetryHistory()
    }

    fun deleteChartSnapshot(snapshotId: String) {
        viewModelScope.launch {
            telemetryStore.deleteChartSnapshot(snapshotId)
            _totalChartSnapshotCount.value = telemetryStore.countChartSnapshots()
            refreshTelemetryHistoryInternal()
        }
    }

    fun refreshTelemetryHistory() {
        viewModelScope.launch { refreshTelemetryHistoryInternal() }
    }

    private suspend fun refreshTelemetryHistoryInternal() {
        val chrome = _chromeState.value
        val sel = chrome.selection
        val useSymTf = _filterHistoryBySymbolTf.value
        val useRange = _filterHistoryByChartRange.value
        val dateDays = _historyDateFilterDays.value
        val dateStartMs = if (dateDays > 0) {
            System.currentTimeMillis() - (dateDays.toLong() * 86_400_000L)
        } else null
        val rangeStartMs = if (useRange) {
            when (sel) {
                is ChartSelection.RangeSelection -> sel.startTimestampMs
                is ChartSelection.CandleSelection -> sel.openTimeMs
                else -> null
            }
        } else null
        val startMs = listOfNotNull(dateStartMs, rangeStartMs).maxOrNull()
        val endMs = if (useRange) {
            when (sel) {
                is ChartSelection.RangeSelection -> sel.endTimestampMs
                is ChartSelection.CandleSelection -> sel.openTimeMs
                else -> null
            }
        } else null
        val sym = if (useSymTf) chrome.selectedSymbol else null
        val tf = if (useSymTf) chrome.selectedTimeframe else null
        _telemetryHistory.value = telemetryStore.listHistory(
            symbol = sym,
            timeframe = tf,
            startOpenMs = startMs,
            endOpenMs = endMs,
            limit = 300
        )
        _chartSnapshots.value = telemetryStore.listChartSnapshots(
            symbol = sym,
            timeframe = tf,
            startOpenMs = startMs,
            endOpenMs = endMs,
            limit = 300
        )
        _ruleEvents.value = harvesterStore.listRuleEvents(
            symbol = sym,
            timeframe = tf,
            startMs = startMs,
            endMs = endMs,
            limit = 250
        )
        _independentObs.value = harvesterStore.listIndependentObs(
            symbol = sym,
            timeframe = tf,
            startMs = startMs,
            endMs = endMs,
            limit = 250
        )
    }

    fun refreshRulesAndHarvester() {
        viewModelScope.launch {
            _savedRules.value = ruleStore.listRules()
            harvesterCoordinator.refreshState()
            refreshTelemetryHistoryInternal()
        }
    }

    fun setUniverseMode(mode: com.siam.dmiatrl.harvester.UniverseMode) {
        harvesterCoordinator.setUniverseMode(mode)
    }

    fun setCustomUniverseSymbols(symbols: List<String>) {
        harvesterCoordinator.setCustomSymbols(symbols)
    }

    fun saveRule(rule: ResearchRule, allowUpdateExisting: Boolean) {
        viewModelScope.launch {
            when (val res = ruleStore.saveRule(rule, allowUpdateExisting)) {
                is SqliteRuleStore.SaveResult.Saved -> {
                    _chromeState.update { it.copy(statusNotice = "Saved rule '${res.rule.name}' (rev ${res.rule.revision})") }
                    harvesterCoordinator.syncEnabledRules()
                    refreshRulesAndHarvester()
                }
                is SqliteRuleStore.SaveResult.Rejected -> {
                    _chromeState.update { it.copy(statusNotice = "Rule rejected: ${res.message}") }
                }
            }
        }
    }

    fun setRuleEnabled(ruleId: String, enabled: Boolean) {
        viewModelScope.launch {
            when (val res = ruleStore.setRuleEnabled(ruleId, enabled)) {
                is SqliteRuleStore.SaveResult.Saved -> {
                    harvesterCoordinator.syncEnabledRules()
                    refreshRulesAndHarvester()
                }
                is SqliteRuleStore.SaveResult.Rejected -> {
                    _chromeState.update { it.copy(statusNotice = res.message) }
                }
            }
        }
    }

    fun duplicateRule(ruleId: String) {
        viewModelScope.launch {
            ruleStore.duplicateRule(ruleId)
            refreshRulesAndHarvester()
        }
    }

    fun deleteRule(ruleId: String) {
        viewModelScope.launch {
            ruleStore.deleteRule(ruleId)
            harvesterCoordinator.syncEnabledRules()
            refreshRulesAndHarvester()
        }
    }

    suspend fun loadRuleRevisions(ruleId: String): List<RuleRevisionSnapshot> =
        ruleStore.listRevisions(ruleId)

    fun captureNow() = captureSelectedObservation()

    /**
     * Chart-driven manual capture:
     * - If a historical `CandleSelection` is active (`openTimeMs < latestOpen`), strictly requires
     *   causal `_selectedBarTelemetry` and NEVER substitutes `_fullTelemetry` (latest live state).
     * - If a `PriceSelection` is active, rejects explicitly (a price line is not a telemetry snapshot).
     * - If a live/latest candle is selected (or no older candle is selected), records `DMIATRL_LIVE_CAPTURE`
     *   even if that latest candle happens to be closed.
     */
    fun captureSelectedObservation() {
        val chrome = _chromeState.value
        val sel = chrome.selection
        val window = windowState.value
        val nowMs = System.currentTimeMillis()
        when (sel) {
            is ChartSelection.PriceSelection -> {
                _chromeState.update {
                    it.copy(statusNotice = "Price line is not a telemetry snapshot — select a candle to capture.")
                }
                return
            }
            is ChartSelection.RangeSelection -> {
                _chromeState.update {
                    it.copy(statusNotice = "Range selected — use 'Save Obs' to store candle rows or select a single candle to capture telemetry.")
                }
                return
            }
            is ChartSelection.CandleSelection -> {
                val candle = window.findCandleByOpenTime(sel.openTimeMs)
                val ohlcv = candle?.let {
                    com.siam.dmiatrl.harvester.CandleOhlcvSummary(
                        open = it.open,
                        high = it.high,
                        low = it.low,
                        close = it.close,
                        volume = it.volume,
                        isClosed = it.isClosed
                    )
                } ?: com.siam.dmiatrl.harvester.CandleOhlcvSummary(
                    open = sel.open,
                    high = sel.high,
                    low = sel.low,
                    close = sel.close,
                    volume = sel.volume,
                    isClosed = sel.isClosed
                )
                if (_isSelectedBarHistorical.value) {
                    val histState = _selectedBarTelemetry.value
                    if (histState == null || histState.barOpenTimeMs != sel.openTimeMs) {
                        _chromeState.update {
                            it.copy(statusNotice = "Historical telemetry for selected candle is unavailable or still computing — live state was NOT substituted.")
                        }
                        return
                    }
                    harvesterCoordinator.captureNow(
                        state = histState,
                        isClosed = sel.isClosed,
                        symbolCapturedAtMs = nowMs,
                        isHistoricalSelection = true,
                        observationTimestampMs = sel.closeTimeMs,
                        selectionType = "CANDLE",
                        ohlcv = ohlcv
                    )
                } else {
                    val liveState = _fullTelemetry.value ?: return
                    harvesterCoordinator.captureNow(
                        state = liveState,
                        isClosed = sel.isClosed,
                        symbolCapturedAtMs = nowMs,
                        isHistoricalSelection = false,
                        observationTimestampMs = sel.closeTimeMs,
                        selectionType = "CANDLE",
                        ohlcv = ohlcv
                    )
                }
            }
            null -> {
                val liveState = _fullTelemetry.value ?: return
                val latest = window.latestCandle
                val ohlcv = latest?.let {
                    com.siam.dmiatrl.harvester.CandleOhlcvSummary(
                        open = it.open,
                        high = it.high,
                        low = it.low,
                        close = it.close,
                        volume = it.volume,
                        isClosed = it.isClosed
                    )
                }
                harvesterCoordinator.captureNow(
                    state = liveState,
                    isClosed = latest?.isClosed ?: false,
                    symbolCapturedAtMs = nowMs,
                    isHistoricalSelection = false,
                    observationTimestampMs = nowMs,
                    selectionType = "LIVE_CHART",
                    ohlcv = ohlcv
                )
            }
        }
        viewModelScope.launch {
            kotlinx.coroutines.delay(150L)
            refreshRulesAndHarvester()
            _chromeState.update { it.copy(statusNotice = harvesterCoordinator.lastNotice.value) }
        }
    }

    fun startCaptureWhen(
        rule: ResearchRule,
        symbols: List<String>,
        timeframes: List<Timeframe>,
        config: HarvestSessionConfig
    ) {
        harvesterCoordinator.startCaptureWhen(rule, symbols, timeframes, config)
        refreshRulesAndHarvester()
    }

    fun startIndependentHarvest(
        symbols: List<String>,
        timeframes: List<Timeframe>,
        config: HarvestSessionConfig
    ) {
        harvesterCoordinator.startIndependentHarvest(symbols, timeframes, config)
        refreshRulesAndHarvester()
    }

    fun stopHarvestSession(sessionId: String) {
        harvesterCoordinator.stopSession(sessionId)
        refreshRulesAndHarvester()
    }

    fun pruneIndependentHarvest(retentionDays: Int) {
        viewModelScope.launch {
            val cutoff = System.currentTimeMillis() - (retentionDays.toLong() * 86_400_000L)
            val deleted = harvesterStore.pruneIndependentOlderThan(cutoff)
            harvesterCoordinator.refreshState()
            refreshTelemetryHistoryInternal()
            _chromeState.update { it.copy(statusNotice = "Pruned $deleted old independent harvest row(s)") }
        }
    }

    fun exportMlHarvestCsv(out: OutputStream) {
        viewModelScope.launch {
            try {
                val rows = out.use { harvesterCoordinator.exportMlHarvestCsv(it) }
                _chromeState.update { it.copy(statusNotice = "Exported $rows ML Harvest row(s) to CSV") }
            } catch (e: Exception) {
                _chromeState.update { it.copy(statusNotice = "ML Harvest CSV export failed: ${e.message}") }
            }
        }
    }

    fun exportMlHarvestJson(out: OutputStream) {
        viewModelScope.launch {
            try {
                val rows = out.use { harvesterCoordinator.exportMlHarvestJson(it) }
                _chromeState.update { it.copy(statusNotice = "Exported $rows ML Harvest row(s) to JSON") }
            } catch (e: Exception) {
                _chromeState.update { it.copy(statusNotice = "ML Harvest JSON export failed: ${e.message}") }
            }
        }
    }

    fun exportEventTrajectoryJson(event: RecordedTelemetryEvent, out: OutputStream) {
        viewModelScope.launch {
            try {
                val rows = out.use { harvesterCoordinator.exportEventTrajectoryJson(event, it) }
                _chromeState.update { it.copy(statusNotice = "Exported trajectory ($rows row(s)) to JSON") }
            } catch (e: Exception) {
                _chromeState.update { it.copy(statusNotice = "Trajectory export failed: ${e.message}") }
            }
        }
    }

    fun exportHarvesterCsv(out: OutputStream) = exportMlHarvestCsv(out)

    fun exportHarvesterJson(out: OutputStream) = exportMlHarvestJson(out)

    fun exportTrajectoriesJson(out: OutputStream) {
        viewModelScope.launch {
            try {
                val rows = out.use { harvesterCoordinator.exportTrajectoriesJson(it) }
                _chromeState.update { it.copy(statusNotice = "Saved $rows outcome trajectory(s) to JSON") }
            } catch (e: Exception) {
                _chromeState.update { it.copy(statusNotice = "Trajectory export failed: ${e.message}") }
            }
        }
    }

    fun clearResolvedOutcomes() {
        viewModelScope.launch {
            val count = harvesterCoordinator.clearResolvedOutcomes()
            _chromeState.update { it.copy(statusNotice = "Cleared $count resolved/interrupted outcome(s)") }
        }
    }

    fun buildInspectObservationForSelection(): com.siam.dmiatrl.rule.TrajectoryRowObservation? {
        val chrome = _chromeState.value
        val candleSel = chrome.selection as? ChartSelection.CandleSelection ?: return null
        val isHist = _isSelectedBarHistorical.value
        val ft = if (isHist) _selectedBarTelemetry.value else (_selectedBarTelemetry.value ?: _fullTelemetry.value)
        if (ft != null && ft.symbol == candleSel.symbol && ft.barOpenTimeMs == candleSel.openTimeMs) {
            val nums = LinkedHashMap<String, Double>(ft.toNumericMap())
            nums.putIfAbsent("scanner.livePrice", candleSel.close)
            val missing = buildList {
                if (!ft.card3.available) add("Card 3 SMPE")
                if (!ft.card6.available) add("Card 6 OI Flow")
                if (!ft.card7.available) add("Card 7 Order Flow")
            }
            val avail = when {
                nums.isEmpty() -> TelemetryAvailability.NO_DATA
                missing.isNotEmpty() -> TelemetryAvailability.PARTIAL
                else -> TelemetryAvailability.AVAILABLE
            }
            return com.siam.dmiatrl.rule.TrajectoryRowObservation(
                eventId = "chart-${candleSel.symbol}-${candleSel.timeframe.apiValue}-${candleSel.openTimeMs}",
                observationId = "chart:${candleSel.symbol}:${candleSel.timeframe.apiValue}:${candleSel.openTimeMs}",
                symbol = candleSel.symbol,
                timeframe = candleSel.timeframe,
                timestampMs = candleSel.closeTimeMs,
                barOpenTimeMs = candleSel.openTimeMs,
                stepOffset = 0,
                relativeStepLabel = if (isHist) "HIST" else "LIVE",
                isClosed = candleSel.isClosed,
                sourceType = if (isHist) {
                    com.siam.dmiatrl.telemetry.ObservationSourceType.DMIATRL_HISTORICAL_RECONSTRUCTION
                } else {
                    com.siam.dmiatrl.telemetry.ObservationSourceType.DMIATRL_LIVE_CAPTURE
                },
                availability = avail,
                numericValues = nums,
                enumValues = ft.toEnumMap(),
                booleanValues = ft.toBooleanMap(),
                missingFieldIds = missing.toSet()
            )
        }
        // Fallback ONLY to Scanner CSV snapshot aligned to this exact candle (never live state!).
        val snap = _telemetryAlignment.value?.snapshots?.lastOrNull() ?: return null
        return com.siam.dmiatrl.rule.TrajectoryRowObservation(
            eventId = snap.observationId,
            observationId = snap.observationId,
            symbol = snap.symbol,
            timeframe = snap.timeframe,
            timestampMs = snap.capturedAtMs,
            barOpenTimeMs = snap.barOpenTimeMs,
            stepOffset = 0,
            relativeStepLabel = "CSV",
            isClosed = candleSel.isClosed,
            sourceType = com.siam.dmiatrl.telemetry.ObservationSourceType.SCANNER_IMPORTED_CAPTURE,
            availability = TelemetryAvailability.PARTIAL,
            numericValues = snap.numericValues,
            enumValues = snap.enumValues,
            booleanValues = snap.booleanValues
        )
    }

    fun buildRuleDraftFromSelection(): ResearchRule {
        val chrome = _chromeState.value
        val sel = chrome.selection
        val align = _telemetryAlignment.value
        val ft = if (_isSelectedBarHistorical.value) {
            // Never silently substitute live market telemetry when an older candle is selected.
            _selectedBarTelemetry.value
        } else {
            _selectedBarTelemetry.value ?: _fullTelemetry.value
        }
        val conditions = ArrayList<RuleCondition>()

        // Rule Studio uses ONLY Card 1–9 + VALT telemetry (`scanner.*`). Chart indicators excluded.
        if (ft != null && ft.symbol == chrome.selectedSymbol) {
            val c8 = ft.card8
            val cardNums = listOf(
                "scanner.structuralDirectionScore" to c8.structuralDirectionScore.toDouble(),
                "scanner.tacticalDirectionScore" to c8.tacticalDirectionScore.toDouble(),
                "scanner.inventoryScore" to c8.inventoryScore.toDouble(),
                "scanner.crowdingRiskScore" to c8.crowdingRiskScore.toDouble(),
                "scanner.tradeabilityScore" to c8.tradeabilityScore.toDouble()
            )
            for ((fid, v) in cardNums) {
                conditions.add(
                    RuleCondition(
                        fieldId = fid,
                        type = TelemetryFieldType.NUMBER,
                        operator = ConditionOperator.GTE,
                        numericValue = v,
                        referenceValueRaw = v.toString()
                    )
                )
            }
            if (ft.confirmedStage.isNotBlank()) {
                conditions.add(
                    RuleCondition(
                        fieldId = "scanner.confirmedStage",
                        type = TelemetryFieldType.ENUM,
                        operator = ConditionOperator.EQ,
                        enumValue = ft.confirmedStage,
                        referenceValueRaw = ft.confirmedStage
                    )
                )
            }
            if (ft.card6.available && ft.card6.activeRegime.isNotBlank()) {
                conditions.add(
                    RuleCondition(
                        fieldId = "scanner.oiActiveRegime",
                        type = TelemetryFieldType.ENUM,
                        operator = ConditionOperator.EQ,
                        enumValue = ft.card6.activeRegime,
                        referenceValueRaw = ft.card6.activeRegime
                    )
                )
            }
            if (ft.card7.available && ft.card7.activeRegime.isNotBlank()) {
                conditions.add(
                    RuleCondition(
                        fieldId = "scanner.ofActiveRegime",
                        type = TelemetryFieldType.ENUM,
                        operator = ConditionOperator.EQ,
                        enumValue = ft.card7.activeRegime,
                        referenceValueRaw = ft.card7.activeRegime
                    )
                )
            }
        } else {
            align?.snapshots?.lastOrNull()?.getEnum("scanner.confirmedStage")?.let { stage ->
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
        }

        // Compute truthful availability reflecting native Cards 1–9 OR imported Scanner CSV.
        val resolvedAvailability = when {
            ft != null && ft.symbol == chrome.selectedSymbol -> {
                if (ft.card3.available && ft.card6.available && ft.card7.available) {
                    TelemetryAvailability.AVAILABLE
                } else {
                    TelemetryAvailability.PARTIAL
                }
            }
            else -> align?.availability ?: TelemetryAvailability.NO_DATA
        }

        val provenance = sel?.let {
            val base = RuleAnchorProvenance.fromSelection(
                selection = it,
                observationIds = align?.snapshots?.map { s -> s.observationId } ?: emptyList(),
                availability = resolvedAvailability,
                sourceSummary = when (it) {
                    is ChartSelection.CandleSelection ->
                        if (_isSelectedBarHistorical.value) "DMIATRL_HISTORICAL_RECONSTRUCTION (Cards 1-9 causal)" else "DMIATRL_LIVE_CAPTURE (Cards 1-9)"
                    is ChartSelection.RangeSelection -> "RANGE_SELECTION"
                    is ChartSelection.PriceSelection -> "PRICE_ANCHOR"
                }
            )
            base.copy(
                referenceTimestampMs = when (it) {
                    is ChartSelection.CandleSelection -> it.closeTimeMs
                    is ChartSelection.RangeSelection -> it.endTimestampMs
                    is ChartSelection.PriceSelection -> it.referenceTimestampMs
                },
                sourceClassification = when (it) {
                    is ChartSelection.CandleSelection ->
                        if (_isSelectedBarHistorical.value) "DMIATRL_HISTORICAL_RECONSTRUCTION" else "DMIATRL_LIVE_CAPTURE"
                    is ChartSelection.RangeSelection -> "RANGE_SELECTION"
                    is ChartSelection.PriceSelection -> "PRICE_ANCHOR"
                }
            )
        }

        return ResearchRule(
            name = "Rule · ${chrome.selectedSymbol} ${chrome.selectedTimeframe.label}",
            direction = RuleDirection.NEUTRAL,
            symbolScope = chrome.selectedSymbol,
            timeframeScope = chrome.selectedTimeframe,
            rootLogic = RuleLogicOp.AND,
            groups = listOf(RuleConditionGroup(id = "grp-1", logic = RuleLogicOp.AND, conditions = conditions)),
            provenance = provenance
        )
    }

    fun toggleHistoryFilterSymbolTf() {
        _filterHistoryBySymbolTf.value = !_filterHistoryBySymbolTf.value
        refreshTelemetryHistory()
    }

    fun toggleHistoryFilterRange() {
        _filterHistoryByChartRange.value = !_filterHistoryByChartRange.value
        refreshTelemetryHistory()
    }

    fun importTelemetryStream(stream: InputStream, sourceName: String) {
        viewModelScope.launch {
            try {
                stream.use { input ->
                    val summary = telemetryImporter.importStream(
                        inputStream = input,
                        sourceName = sourceName,
                        onProgress = { _importProgress.value = it }
                    )
                    _lastImportSummary.value = summary
                }
                refreshTelemetryCountAndHistory()
            } catch (_: Exception) {
                _importProgress.value = TelemetryImportProgress(isImporting = false)
            }
        }
    }

    // ==================== CARD 1-9 TUNABLE TELEMETRY ENGINE ====================

    fun updateTelemetryConfig(config: TelemetryConfig) {
        prefs.saveTelemetryConfig(config)
        _telemetryConfig.value = config
        recomputeFullTelemetry()
    }

    fun resetTelemetryConfig() {
        updateTelemetryConfig(TelemetryConfig.DEFAULT)
    }

    fun refreshTelemetryExtras() {
        val chrome = _chromeState.value
        syncTelemetryExtras(chrome.selectedSymbol, chrome.selectedTimeframe, force = true)
    }

    private fun syncTelemetryExtras(symbol: String, timeframe: Timeframe, force: Boolean) {
        val key = "${symbol}_${timeframe.apiValue}"
        if (!force && key == extrasSymTfKey) return
        extrasSymTfKey = key
        extrasFetchJob?.cancel()
        if (!checkNetworkConnected()) {
            recomputeFullTelemetry()
            return
        }
        val period = if (timeframe == Timeframe.M1) "5m" else timeframe.apiValue
        extrasFetchJob = viewModelScope.launch(Dispatchers.IO) {
            coroutineScope {
                val premDef = async { runCatching { api.fetchPremiumIndex(symbol) }.getOrNull() }
                val topPosDef = async { runCatching { api.fetchTopTraderPositionHist(symbol, period, 50) }.getOrElse { emptyList() } }
                val glsDef = async { runCatching { api.fetchGlobalLongShortHist(symbol, period, 50) }.getOrElse { emptyList() } }
                val takerDef = async { runCatching { api.fetchTakerBuySellRatioLatest(symbol, period) }.getOrNull() }
                val topAccDef = async { runCatching { api.fetchTopAccountRatioLatest(symbol, period) }.getOrNull() }

                val prem = premDef.await()
                val topPos = topPosDef.await()
                val gls = glsDef.await()
                val taker = takerDef.await()
                val topAcc = topAccDef.await()

                if (_chromeState.value.selectedSymbol == symbol && _chromeState.value.selectedTimeframe == timeframe) {
                    cachedPremiumIndex = prem
                    cachedTopPositions = topPos
                    cachedGlobalLs = gls
                    cachedTakerRatio = taker
                    cachedTopAccountRatio = topAcc
                    recomputeFullTelemetry()
                    recomputeSelectedBarTelemetry(_chromeState.value.selection)
                }
            }
        }
    }

    private fun recomputeSelectedBarTelemetry(selection: ChartSelection?) {
        val candleSel = selection as? ChartSelection.CandleSelection
        if (candleSel == null) {
            _selectedBarTelemetry.value = null
            _isSelectedBarHistorical.value = false
            return
        }
        val window = windowState.value
        val candles = window.allCandlesAscending()
        val latestOpen = window.latestCandle?.openTimeMs ?: -1L
        val isHistorical = candleSel.openTimeMs < latestOpen
        _isSelectedBarHistorical.value = isHistorical
        if (!isHistorical) {
            _selectedBarTelemetry.value = _fullTelemetry.value
            return
        }
        val cov = _oiCoverage.value
        val oiList = if (cov.symbol == window.symbol && cov.timeframe == window.timeframe) cov.samples else emptyList()
        val cfg = _telemetryConfig.value
        val topPos = cachedTopPositions
        val gls = cachedGlobalLs
        viewModelScope.launch {
            val evaluated = withContext(Dispatchers.Default) {
                CausalTelemetryResolver.evaluateAtCandle(
                    symbol = candleSel.symbol,
                    timeframe = candleSel.timeframe,
                    targetOpenTimeMs = candleSel.openTimeMs,
                    candles = candles,
                    oiHist = oiList,
                    topPositions = topPos,
                    globalLongShort = gls,
                    config = cfg
                )
            }
            if ((_chromeState.value.selection as? ChartSelection.CandleSelection)?.openTimeMs == candleSel.openTimeMs) {
                _selectedBarTelemetry.value = evaluated
            }
        }
    }

    private fun recomputeFullTelemetry() {
        val window = windowState.value
        val candles = window.allCandlesAscending()
        if (candles.isEmpty()) {
            _fullTelemetry.value = null
            return
        }
        val cov = _oiCoverage.value
        val oiList = if (cov.symbol == window.symbol && cov.timeframe == window.timeframe) cov.samples else emptyList()
        val liveP = repository.liveTick.value?.close ?: window.latestCandle?.close ?: 0.0
        val cfg = _telemetryConfig.value
        viewModelScope.launch {
            val state = withContext(Dispatchers.Default) {
                FullTelemetryEvaluator.evaluate(
                    symbol = window.symbol,
                    timeframe = window.timeframe,
                    candles = candles,
                    oiHist = oiList,
                    premiumIndex = cachedPremiumIndex,
                    topPositions = cachedTopPositions,
                    globalLongShort = cachedGlobalLs,
                    takerBuySellRatio = cachedTakerRatio,
                    topAccountRatio = cachedTopAccountRatio,
                    livePrice = liveP,
                    config = cfg
                )
            }
            if (_chromeState.value.selectedSymbol == window.symbol && _chromeState.value.selectedTimeframe == window.timeframe) {
                _fullTelemetry.value = state
                if (!_isSelectedBarHistorical.value && _chromeState.value.selection is ChartSelection.CandleSelection) {
                    _selectedBarTelemetry.value = state
                }
                val latest = window.latestCandle
                harvesterCoordinator.onTelemetryTick(
                    state = state,
                    isClosed = latest?.isClosed ?: true
                )
            }
        }
    }

    fun setInspectorExpanded(expanded: Boolean) {
        _chromeState.update { it.copy(isInspectorExpanded = expanded) }
    }

    fun setScrolledAway(away: Boolean) {
        _chromeState.update { if (it.isScrolledAway == away) it else it.copy(isScrolledAway = away) }
    }

    fun requestOlderHistory() {
        repository.loadOlderHistory()
    }

    fun refresh() {
        repository.refresh()
        syncOiHistory(_chromeState.value.selectedSymbol, _chromeState.value.selectedTimeframe, force = true)
        syncTelemetryExtras(_chromeState.value.selectedSymbol, _chromeState.value.selectedTimeframe, force = true)
        viewModelScope.launch {
            if (checkNetworkConnected()) {
                repository.refreshSymbols()
            }
        }
    }

    fun onHostStarted() {
        repository.resumeStream()
        startPeriodicExtrasPolling()
    }

    fun onHostStopped() {
        repository.pauseStream()
        extrasPollLoopJob?.cancel()
        extrasPollLoopJob = null
    }

    private fun startPeriodicExtrasPolling() {
        if (extrasPollLoopJob?.isActive == true) return
        extrasPollLoopJob = viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(EXTRAS_POLL_INTERVAL_MS)
                if (checkNetworkConnected()) {
                    val chrome = _chromeState.value
                    syncTelemetryExtras(chrome.selectedSymbol, chrome.selectedTimeframe, force = true)
                }
            }
        }
    }

    private fun checkNetworkConnected(): Boolean {
        val cm = getApplication<Application>().getSystemService(ConnectivityManager::class.java)
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    override fun onCleared() {
        oiFetchJob?.cancel()
        extrasFetchJob?.cancel()
        extrasPollLoopJob?.cancel()
        repository.close()
        cache.close()
        oiCache.close()
        super.onCleared()
    }

    companion object {
        private const val LIVE_TELEMETRY_THROTTLE_MS = 3_000L
        private const val EXTRAS_POLL_INTERVAL_MS = 30_000L
        private const val KEY_SYMBOL = "dmiatrl_symbol"
        private const val KEY_TIMEFRAME = "dmiatrl_timeframe"
        private const val KEY_DARK_THEME = "dmiatrl_dark_theme"
        private const val KEY_TOOL_MODE = "dmiatrl_tool_mode"
        private const val KEY_SELECTION_JSON = "dmiatrl_selection_json"
    }
}
