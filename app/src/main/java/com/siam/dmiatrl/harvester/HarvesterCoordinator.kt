package com.siam.dmiatrl.harvester

import android.content.Context
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.BinanceFuturesApi
import com.siam.dmiatrl.data.network.BinanceRateLimiter
import com.siam.dmiatrl.engine.FullTelemetryEvaluator
import com.siam.dmiatrl.engine.FullTelemetryState
import com.siam.dmiatrl.engine.TelemetryConfig
import com.siam.dmiatrl.rule.EvalTelemetryFrame
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleSkipReason
import com.siam.dmiatrl.rule.RuleSkipSnapshot
import com.siam.dmiatrl.rule.RuleSkipTracker
import com.siam.dmiatrl.rule.RuleValidator
import com.siam.dmiatrl.rule.SqliteRuleStore
import com.siam.dmiatrl.telemetry.ObservationSourceType
import com.siam.dmiatrl.telemetry.TelemetryAvailability
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class RuleEvalDecision(
    val triggered: Boolean,
    val skipReason: RuleSkipReason? = null,
    val missingField: String? = null
)

data class ScanStatusSnapshot(
    val mode: UniverseMode = UniverseMode.CHART_ONLY,
    val activeTimeframes: Set<Timeframe> = setOf(Timeframe.DEFAULT),
    val offChartPairCount: Int = 0,
    val enabledRuleCount: Int = 0,
    val usedWeight1m: Int = 0,
    val limit1m: Int = BinanceRateLimiter.LIMIT_1M,
    val isScanning: Boolean = false,
    val lastCycleMs: Long = 0L
) {
    fun pillText(): String {
        val tfs = activeTimeframes.joinToString("/") { it.label }
        return if (mode == UniverseMode.CHART_ONLY && offChartPairCount == 0) {
            "SCAN: CHART ONLY · $tfs"
        } else {
            "SCAN: ${mode.shortLabel} · $tfs · $offChartPairCount bg · $usedWeight1m/$limit1m wt"
        }
    }
}

/**
 * App-scoped coordinator implementing a **unified PerpRadarScanner-style universe & multi-TF
 * scan loop** where `rule.enabled` is the **single source of truth**.
 *
 * Strictly `scanner.*` Card 1–9 + VALT telemetry only (no RAVV/TSI/RIT).
 */
class HarvesterCoordinator(
    @Suppress("UNUSED_PARAMETER") context: Context,
    val ruleStore: SqliteRuleStore,
    val store: SqliteHarvesterStore,
    private val api: BinanceFuturesApi? = null,
    private val configProvider: () -> TelemetryConfig = { TelemetryConfig.DEFAULT },
    initialUniverseMode: UniverseMode = UniverseMode.CHART_ONLY,
    initialCustomSymbols: List<String> = emptyList(),
    private val tradableSymbolsProvider: () -> Set<String> = { emptySet() },
    private val onUniversePrefsChanged: (UniverseMode, List<String>) -> Unit = { _, _ -> }
) {
    private data class RingEntry(
        val frame: EvalTelemetryFrame,
        val barOpenTimeMs: Long,
        val isClosed: Boolean,
        val missingFields: List<String> = emptyList()
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var activeChartSymbol: String = "BTCUSDT"
    @Volatile private var activeChartTf: Timeframe = Timeframe.DEFAULT
    private var bgPollJob: Job? = null

    val skipTracker = RuleSkipTracker()

    private val _universeMode = MutableStateFlow(initialUniverseMode)
    val universeMode: StateFlow<UniverseMode> = _universeMode.asStateFlow()

    private val _customSymbols = MutableStateFlow(initialCustomSymbols)
    val customSymbols: StateFlow<List<String>> = _customSymbols.asStateFlow()

    private val _scanStatus = MutableStateFlow(ScanStatusSnapshot(mode = initialUniverseMode))
    val scanStatus: StateFlow<ScanStatusSnapshot> = _scanStatus.asStateFlow()

    private val _sessions = MutableStateFlow<List<HarvestSessionState>>(emptyList())
    val sessions: StateFlow<List<HarvestSessionState>> = _sessions.asStateFlow()

    private val _storageStats = MutableStateFlow(HarvesterStorageStats())
    val storageStats: StateFlow<HarvesterStorageStats> = _storageStats.asStateFlow()

    private val _skipSnapshots = MutableStateFlow<Map<String, RuleSkipSnapshot>>(emptyMap())
    val skipSnapshots: StateFlow<Map<String, RuleSkipSnapshot>> = _skipSnapshots.asStateFlow()

    private val _diskLowWarning = MutableStateFlow<String?>(null)
    val diskLowWarning: StateFlow<String?> = _diskLowWarning.asStateFlow()

    private val _lastNotice = MutableStateFlow<String?>(null)
    val lastNotice: StateFlow<String?> = _lastNotice.asStateFlow()

    private val _outcomes = MutableStateFlow<List<TrackedOutcome>>(emptyList())
    val outcomes: StateFlow<List<TrackedOutcome>> = _outcomes.asStateFlow()

    private val _outcomeSummary = MutableStateFlow(OutcomeSummaryStats())
    val outcomeSummary: StateFlow<OutcomeSummaryStats> = _outcomeSummary.asStateFlow()

    // Bounded per-(symbol, timeframe) ring buffer for lookback + pre-trigger context.
    private val ringBuffers = ConcurrentHashMap<String, ArrayDeque<RingEntry>>()
    private val cooldownRemaining = ConcurrentHashMap<String, Int>()
    private val lastIndependentCaptureMs = ConcurrentHashMap<String, Long>()
    private val lastPairFetchMs = ConcurrentHashMap<String, Long>()
    private val activePostCollectors = ConcurrentHashMap<String, RecordedTelemetryEvent>()
    private val activeOutcomes = ConcurrentHashMap<String, TrackedOutcome>()

    // Single source of truth: pinned immutable snapshots of currently enabled rules.
    private val pinnedEnabledRules = ConcurrentHashMap<String, ResearchRule>()
    private val pinnedSessionRules = ConcurrentHashMap<String, ResearchRule>()
    // Per-rule bounded recording configuration set via Capture When (falls back to default config).
    private val ruleRecordingConfigs = ConcurrentHashMap<String, HarvestSessionConfig>()
    private val ruleSessionIds = ConcurrentHashMap<String, String>()

    init {
        scope.launch {
            store.recoverInterruptedOnStartup()
            syncEnabledRulesInternal()
            refreshState()
            ensureBackgroundPollerState()
        }
    }

    fun setActiveChartMarket(symbol: String, timeframe: Timeframe) {
        activeChartSymbol = symbol.trim().uppercase()
        activeChartTf = timeframe
        publishScanStatus(isScanning = bgPollJob?.isActive == true)
    }

    fun setUniverseMode(mode: UniverseMode) {
        _universeMode.value = mode
        onUniversePrefsChanged(mode, _customSymbols.value)
        publishScanStatus(isScanning = bgPollJob?.isActive == true)
        ensureBackgroundPollerState()
    }

    fun setCustomSymbols(symbols: List<String>) {
        val clean = symbols.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct()
        _customSymbols.value = clean
        onUniversePrefsChanged(_universeMode.value, clean)
        ensureBackgroundPollerState()
    }

    /**
     * Refreshes pinned immutable snapshots of ALL `enabled && !isMalformed` rules from `dmiatrl_rules.db`.
     * Existing `PENDING` outcomes keep their original triggering `(ruleId, ruleRevision)`.
     */
    suspend fun syncEnabledRules() {
        syncEnabledRulesInternal()
        publishScanStatus(isScanning = bgPollJob?.isActive == true)
        ensureBackgroundPollerState()
    }

    private suspend fun syncEnabledRulesInternal() {
        val records = ruleStore.listRules()
        val liveEnabledIds = HashSet<String>()
        for (rec in records) {
            val r = rec.rule
            if (rec.isMalformed || r == null || !rec.enabled) {
                continue
            }
            liveEnabledIds.add(r.id)
            val currentPinned = pinnedEnabledRules[r.id]
            if (currentPinned == null || currentPinned.revision != r.revision) {
                val snap = ruleStore.getRevision(r.id, r.revision)?.rule ?: r
                pinnedEnabledRules[r.id] = snap
            }
        }
        // Remove rules that were toggled OFF or deleted (never deletes events or PENDING outcomes).
        val stale = pinnedEnabledRules.keys.filter { it !in liveEnabledIds }
        for (id in stale) {
            pinnedEnabledRules.remove(id)
        }
    }

    suspend fun refreshState() {
        syncEnabledRulesInternal()
        val loaded = store.listSessions()
        _sessions.value = loaded
        _storageStats.value = store.getStorageStats()
        _skipSnapshots.value = skipTracker.allSnapshots()
        val allOutcomes = store.listOutcomes(limit = 300)
        _outcomes.value = allOutcomes
        _outcomeSummary.value = OutcomeMath.computeSummary(allOutcomes)
        publishScanStatus(isScanning = bgPollJob?.isActive == true)
    }

    private fun publishScanStatus(
        isScanning: Boolean,
        pairCount: Int = _scanStatus.value.offChartPairCount,
        lastCycleMs: Long = _scanStatus.value.lastCycleMs
    ) {
        val runningHarvestTfs = _sessions.value
            .filter { it.status == HarvestSessionStatus.RUNNING }
            .flatMap { it.timeframes }
            .toSet()
        val pendingTfs = activeOutcomes.values
            .filter { it.status == OutcomeStatus.PENDING }
            .map { it.timeframe }
            .toSet()
        val activeTfs = MultiTimeframeScheduler.computeActiveTimeframes(
            chartTf = activeChartTf,
            enabledRules = pinnedEnabledRules.values.toList(),
            pendingOutcomeTfs = pendingTfs,
            runningHarvestTfs = runningHarvestTfs
        )
        val rl = api?.rateLimiter?.snapshot?.value
        _scanStatus.value = ScanStatusSnapshot(
            mode = _universeMode.value,
            activeTimeframes = activeTfs,
            offChartPairCount = pairCount,
            enabledRuleCount = pinnedEnabledRules.size,
            usedWeight1m = rl?.usedWeight1m ?: 0,
            limit1m = rl?.limit1m ?: BinanceRateLimiter.LIMIT_1M,
            isScanning = isScanning,
            lastCycleMs = lastCycleMs
        )
    }

    fun clearNotice() {
        _lastNotice.value = null
    }

    /**
     * Explicit **Capture Now** action — records Card 1–9 telemetry (zero indicators).
     *
     * Source provenance rules:
     * - [isHistoricalSelection] = true -> `DMIATRL_HISTORICAL_RECONSTRUCTION` (uses causal bar state;
     *   [observationTimestampMs] preserves exact historical candle timestamp).
     * - [isHistoricalSelection] = false -> `DMIATRL_LIVE_CAPTURE` (never falsely marks a live capture
     *   as historical merely because its candle is closed).
     */
    fun captureNow(
        state: FullTelemetryState,
        isClosed: Boolean,
        symbolCapturedAtMs: Long = System.currentTimeMillis(),
        isHistoricalSelection: Boolean = false,
        observationTimestampMs: Long = symbolCapturedAtMs,
        selectionType: String = "LIVE_CHART",
        ohlcv: CandleOhlcvSummary? = null,
        notes: String = ""
    ) {
        val barCloseMs = state.barOpenTimeMs + state.timeframe.durationMs - 1L
        val verifiedClosed = isClosed && ClosedBarSelector.isBarClosed(barCloseMs, symbolCapturedAtMs)
        val elapsed = ClosedBarSelector.barElapsedRatio(state.barOpenTimeMs, barCloseMs, symbolCapturedAtMs)
        val (nums, enums, bools, missing, avail) = buildTelemetryPayload(state)
        val source = if (isHistoricalSelection) {
            ObservationSourceType.DMIATRL_HISTORICAL_RECONSTRUCTION
        } else {
            ObservationSourceType.DMIATRL_LIVE_CAPTURE
        }
        val event = RecordedTelemetryEvent(
            eventId = "now-${UUID.randomUUID().toString().take(12)}",
            sourceType = source,
            symbol = state.symbol,
            timeframe = state.timeframe,
            triggerTimestampMs = observationTimestampMs,
            capturedAtMs = symbolCapturedAtMs,
            barOpenTimeMs = state.barOpenTimeMs,
            barCloseTimeMs = barCloseMs,
            isClosed = verifiedClosed,
            isClosedBar = verifiedClosed,
            barElapsedRatio = if (verifiedClosed) 1.0 else elapsed,
            configTag = state.configTag,
            availability = avail,
            recordingStatus = if (missing.isNotEmpty() || avail == TelemetryAvailability.PARTIAL) {
                RecordingStatus.PARTIAL
            } else {
                RecordingStatus.COMPLETE
            },
            missingFields = missing,
            numericValues = nums,
            enumValues = enums,
            booleanValues = bools,
            selectionType = selectionType,
            observationOhlcv = ohlcv,
            notes = notes
        )
        scope.launch {
            store.upsertRuleEvent(event)
            _lastNotice.value = "Captured ${state.symbol} ${state.timeframe.label} (${source.label}, $selectionType)."
            refreshState()
        }
    }

    fun startCaptureWhen(
        rule: ResearchRule,
        symbols: List<String>,
        timeframes: List<Timeframe>,
        config: HarvestSessionConfig = HarvestSessionConfig()
    ) {
        val bounded = config.bounded()
        val validation = RuleValidator.validate(rule, activeBufferSize = bounded.maxRamBufferPoints)
        if (!validation.isValid) {
            _lastNotice.value = "Cannot monitor '${rule.name}': ${validation.issues.first().message}"
            return
        }
        if (rule.activeConditionCount == 0) {
            _lastNotice.value = "Cannot monitor '${rule.name}': add at least one active condition."
            return
        }
        val nowMs = System.currentTimeMillis()
        val cleanSymbols = symbols.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct()
        val cleanTfs = timeframes.distinct().ifEmpty { listOfNotNull(rule.timeframeScope) }
        val sessionId = "cw-${UUID.randomUUID().toString().take(8)}"
        scope.launch {
            val pinned = ruleStore.getRevision(rule.id, rule.revision)?.rule ?: rule
            pinnedEnabledRules[pinned.id] = pinned
            ruleRecordingConfigs[pinned.id] = bounded
            ruleSessionIds[pinned.id] = sessionId
            pinnedSessionRules[sessionId] = pinned
            ruleStore.setRuleEnabled(pinned.id, true, nowMs)
            val session = HarvestSessionState(
                sessionId = sessionId,
                mode = HarvestSessionMode.CAPTURE_WHEN,
                status = HarvestSessionStatus.RUNNING,
                ruleId = pinned.id,
                ruleRevision = pinned.revision,
                ruleName = pinned.name,
                pinnedRule = pinned,
                symbols = cleanSymbols,
                timeframes = cleanTfs,
                config = bounded,
                startedAtMs = nowMs,
                updatedAtMs = nowMs
            )
            store.upsertSession(session)
            if (cleanSymbols.isNotEmpty() && _universeMode.value == UniverseMode.CHART_ONLY) {
                setCustomSymbols((_customSymbols.value + cleanSymbols).distinct())
                setUniverseMode(UniverseMode.CUSTOM_SYMBOLS)
            }
            _lastNotice.value = "Enabled '${pinned.name}' (v${pinned.revision}) · pre=${bounded.preTriggerPoints} post=${bounded.postTriggerPoints} every ${bounded.samplingIntervalMs / 1000L}s."
            refreshState()
            ensureBackgroundPollerState()
        }
    }

    fun startIndependentHarvest(
        symbols: List<String>,
        timeframes: List<Timeframe>,
        config: HarvestSessionConfig = HarvestSessionConfig()
    ) {
        val bounded = config.bounded()
        val activeCount = _sessions.value.count { it.status == HarvestSessionStatus.RUNNING }
        if (activeCount >= bounded.maxConcurrentRecordings) {
            _lastNotice.value = "Max concurrent sessions (${bounded.maxConcurrentRecordings}) reached."
            return
        }
        val nowMs = System.currentTimeMillis()
        val session = HarvestSessionState(
            sessionId = "ih-${UUID.randomUUID().toString().take(8)}",
            mode = HarvestSessionMode.INDEPENDENT_HARVEST,
            status = HarvestSessionStatus.RUNNING,
            symbols = symbols.map { it.trim().uppercase() }.distinct(),
            timeframes = timeframes.distinct(),
            config = bounded,
            startedAtMs = nowMs,
            updatedAtMs = nowMs
        )
        scope.launch {
            store.upsertSession(session)
            val cutoff = nowMs - (bounded.retentionDays.toLong() * 86_400_000L)
            store.pruneIndependentOlderThan(cutoff)
            _lastNotice.value = "Started Independent Harvest (${session.symbols.joinToString(", ").ifEmpty { _universeMode.value.label }})."
            refreshState()
            ensureBackgroundPollerState()
        }
    }

    fun stopSession(sessionId: String) {
        val nowMs = System.currentTimeMillis()
        val target = _sessions.value.firstOrNull { it.sessionId == sessionId } ?: return
        pinnedSessionRules.remove(sessionId)
        target.ruleId?.let { rid ->
            if (ruleSessionIds[rid] == sessionId) {
                ruleSessionIds.remove(rid)
                ruleRecordingConfigs.remove(rid)
            }
        }
        scope.launch {
            val stopped = target.copy(status = HarvestSessionStatus.STOPPED, updatedAtMs = nowMs)
            store.upsertSession(stopped)
            val pending = activePostCollectors.values.filter { it.sessionId == sessionId }
            for (e in pending) {
                activePostCollectors.remove(e.eventId)
                store.upsertRuleEvent(e.copy(recordingStatus = RecordingStatus.INTERRUPTED))
            }
            _lastNotice.value = "Stopped session $sessionId."
            refreshState()
            ensureBackgroundPollerState()
        }
    }

    private fun shouldRunBackgroundPoller(): Boolean {
        val hasOffChartMode = _universeMode.value != UniverseMode.CHART_ONLY
        val hasPinnedActive = activeOutcomes.values.any {
            it.status == OutcomeStatus.PENDING &&
                (it.symbol != activeChartSymbol || it.timeframe != activeChartTf)
        } || activePostCollectors.values.any {
            it.symbol != activeChartSymbol || it.timeframe != activeChartTf
        }
        val hasRunningHarvest = _sessions.value.any { it.status == HarvestSessionStatus.RUNNING }
        val needsWork = pinnedEnabledRules.isNotEmpty() || hasPinnedActive || hasRunningHarvest
        return api != null && (hasPinnedActive || (hasOffChartMode && needsWork) || hasRunningHarvest)
    }

    private fun ensureBackgroundPollerState() {
        if (!shouldRunBackgroundPoller()) {
            bgPollJob?.cancel()
            bgPollJob = null
            publishScanStatus(isScanning = false, pairCount = 0)
            return
        }
        if (bgPollJob?.isActive == true) {
            publishScanStatus(isScanning = true)
            return
        }
        val restApi = api ?: return
        bgPollJob = scope.launch {
            while (isActive && shouldRunBackgroundPoller()) {
                val cycleStartMs = System.currentTimeMillis()
                val cycleCache = ScanCycleCache()
                val runningHarvest = _sessions.value.filter { it.status == HarvestSessionStatus.RUNNING }
                val pendingList = activeOutcomes.values.filter { it.status == OutcomeStatus.PENDING }

                val pinnedPairs = LinkedHashSet<Pair<String, Timeframe>>()
                val pinnedSyms = LinkedHashSet<String>()
                for (o in pendingList) {
                    pinnedPairs.add(o.symbol to o.timeframe)
                    pinnedSyms.add(o.symbol)
                }
                for (c in activePostCollectors.values) {
                    pinnedPairs.add(c.symbol to c.timeframe)
                    pinnedSyms.add(c.symbol)
                }
                for (s in runningHarvest) {
                    for (sym in s.symbols) {
                        pinnedSyms.add(sym.trim().uppercase())
                        for (tf in s.timeframes) pinnedPairs.add(sym.trim().uppercase() to tf)
                    }
                }

                // Fetch 24h ticker ONCE per cycle (weight 40) when in a Top-20 mode.
                val tickers = if (_universeMode.value in setOf(
                        UniverseMode.TOP_20_VOLUME,
                        UniverseMode.TOP_20_GAINERS,
                        UniverseMode.TOP_20_MOVERS
                    )
                ) {
                    runCatching { restApi.fetch24hTickers() }.getOrElse { emptyList() }
                } else emptyList()

                val universeSyms = UniverseResolver.resolveSymbols(
                    mode = _universeMode.value,
                    tickers = tickers,
                    tradableUsdtPerps = tradableSymbolsProvider(),
                    customSymbols = _customSymbols.value,
                    pinnedActiveSymbols = pinnedSyms
                )
                val activeTfs = MultiTimeframeScheduler.computeActiveTimeframes(
                    chartTf = activeChartTf,
                    enabledRules = pinnedEnabledRules.values.toList(),
                    pendingOutcomeTfs = pendingList.map { it.timeframe }.toSet(),
                    runningHarvestTfs = runningHarvest.flatMap { it.timeframes }.toSet()
                )
                val offChartPairs = UniverseResolver.buildOffChartPairs(
                    universeSymbols = universeSyms,
                    activeTimeframes = activeTfs,
                    chartSymbol = activeChartSymbol,
                    chartTf = activeChartTf,
                    pinnedPairs = pinnedPairs,
                    maxPairs = UniverseResolver.MAX_OFF_CHART_PAIRS
                )
                publishScanStatus(isScanning = true, pairCount = offChartPairs.size)

                val cfg = configProvider()
                for ((sym, tf) in offChartPairs) {
                    if (!isActive) break
                    val nowMs = System.currentTimeMillis()
                    val pairKey = "$sym|${tf.apiValue}"
                    val lastMs = lastPairFetchMs[pairKey] ?: 0L
                    if (!MultiTimeframeScheduler.isDue(lastMs, nowMs, tf)) continue
                    lastPairFetchMs[pairKey] = nowMs

                    runCatching {
                        val candles = restApi.fetchKlines(sym, tf, limit = 100)
                        // Per-symbol fetch completion timestamp (prevents batch clock skew).
                        val symCapMs = System.currentTimeMillis()
                        if (candles.isNotEmpty()) {
                            val prem = cycleCache.getOrFetchPremium(sym) {
                                runCatching { restApi.fetchPremiumIndex(sym) }.getOrNull()
                            }
                            val fut = cycleCache.getOrFetchFuturesData(sym, tf) { clampedPeriod ->
                                coroutineScope {
                                    val oiDef = async { runCatching { restApi.fetchOpenInterestHist(sym, clampedPeriod, 60) }.getOrElse { emptyList() } }
                                    val topDef = async { runCatching { restApi.fetchTopTraderPositionHist(sym, clampedPeriod, 50) }.getOrElse { emptyList() } }
                                    val glsDef = async { runCatching { restApi.fetchGlobalLongShortHist(sym, clampedPeriod, 50) }.getOrElse { emptyList() } }
                                    val takerDef = async { runCatching { restApi.fetchTakerBuySellRatioLatest(sym, clampedPeriod) }.getOrNull() }
                                    val topAccDef = async { runCatching { restApi.fetchTopAccountRatioLatest(sym, clampedPeriod) }.getOrNull() }
                                    ScanCycleCache.FuturesDataBundle(
                                        oiHist = oiDef.await(),
                                        topPositions = topDef.await(),
                                        globalLongShort = glsDef.await(),
                                        takerBuySellRatio = takerDef.await(),
                                        topAccountRatio = topAccDef.await()
                                    )
                                }
                            }
                            val latestBar = candles.last()
                            val state = FullTelemetryEvaluator.evaluate(
                                symbol = sym,
                                timeframe = tf,
                                candles = candles,
                                oiHist = fut.oiHist,
                                premiumIndex = prem,
                                topPositions = fut.topPositions,
                                globalLongShort = fut.globalLongShort,
                                takerBuySellRatio = fut.takerBuySellRatio,
                                topAccountRatio = fut.topAccountRatio,
                                livePrice = latestBar.close,
                                config = cfg,
                                capturedAtMs = symCapMs
                            )
                            onTelemetryTick(
                                state = state,
                                isClosed = latestBar.isClosed,
                                symbolCapturedAtMs = symCapMs
                            )
                        }
                    }
                }
                cycleCache.clear()
                publishScanStatus(isScanning = true, pairCount = offChartPairs.size, lastCycleMs = System.currentTimeMillis() - cycleStartMs)
                delay(CYCLE_IDLE_DELAY_MS)
            }
            bgPollJob = null
            publishScanStatus(isScanning = false, pairCount = 0)
        }
    }

    /**
     * Evaluates a live or background Card 1–9 snapshot against:
     * 1. Active post-trigger collectors (incremental SQLite writes)
     * 2. `PENDING` forward outcomes (`rawReturnPct`, edge, `MFE`, `MAE`, expiry)
     * 3. **All `enabled` rules** (`pinnedEnabledRules` — single source of truth, strict wildcard hygiene!)
     * 4. Running `INDEPENDENT_HARVEST` sessions (guarded by `DISK_LOW`)
     */
    fun onTelemetryTick(
        state: FullTelemetryState,
        isClosed: Boolean,
        symbolCapturedAtMs: Long = System.currentTimeMillis()
    ) {
        val barCloseMs = state.barOpenTimeMs + state.timeframe.durationMs - 1L
        val verifiedClosed = isClosed && ClosedBarSelector.isBarClosed(barCloseMs, symbolCapturedAtMs)
        val elapsedRatio = ClosedBarSelector.barElapsedRatio(state.barOpenTimeMs, barCloseMs, symbolCapturedAtMs)

        val (nums, enums, bools, missing, avail) = buildTelemetryPayload(state)
        val frame = EvalTelemetryFrame(
            symbol = state.symbol,
            timeframeApi = state.timeframe.apiValue,
            timestampMs = symbolCapturedAtMs,
            numericValues = nums,
            enumValues = enums,
            booleanValues = bools
        )
        val key = "${state.symbol}|${state.timeframe.apiValue}"
        val buf = ringBuffers.getOrPut(key) { ArrayDeque() }
        val priorEntries = synchronized(buf) { buf.toList() }
        val priorFrames = priorEntries.map { it.frame }
        val livePriceNow = nums["scanner.livePrice"] ?: state.livePrice

        // 1. Incremental post-trigger collectors (honors samplingIntervalMs & deduplicates samples)
        val matchingCollectors = activePostCollectors.values.filter {
            it.symbol == state.symbol && it.timeframe == state.timeframe
        }
        for (ev in matchingCollectors) {
            val lastTs = ev.postTriggerPoints.lastOrNull()?.timestampMs ?: ev.triggerTimestampMs
            val minGap = ev.samplingIntervalMs.coerceAtLeast(0L)
            if (symbolCapturedAtMs <= lastTs) continue
            if (minGap > 0L && symbolCapturedAtMs - lastTs < minGap) continue
            val isDuplicate = ev.postTriggerPoints.any {
                it.timestampMs == symbolCapturedAtMs && it.barOpenTimeMs == state.barOpenTimeMs
            }
            if (isDuplicate) continue
            val pt = TrajectoryPoint(
                timestampMs = symbolCapturedAtMs,
                barOpenTimeMs = state.barOpenTimeMs,
                isClosed = verifiedClosed,
                price = livePriceNow,
                numericValues = nums.filterValues { it.isFinite() },
                enumValues = enums.filterValues { it.isNotBlank() },
                booleanValues = bools,
                missingFields = missing
            )
            val nextPost = (ev.postTriggerPoints + pt)
                .sortedBy { it.timestampMs }
                .take(ev.targetPostPoints.coerceAtMost(30))
            val done = nextPost.size >= ev.targetPostPoints
            val anyMissing = ev.missingFields.isNotEmpty() || nextPost.any { it.missingFields.isNotEmpty() }
            val updated = ev.copy(
                postTriggerPoints = nextPost,
                recordingStatus = when {
                    !done -> RecordingStatus.COLLECTING_POST
                    anyMissing -> RecordingStatus.PARTIAL
                    else -> RecordingStatus.COMPLETE
                }
            )
            if (done) activePostCollectors.remove(ev.eventId) else activePostCollectors[ev.eventId] = updated
            scope.launch { store.upsertRuleEvent(updated) }
        }

        // 2. Update PENDING forward outcomes (preserves NEUTRAL raw excursions; dedupes timestamps)
        val matchingOutcomes = activeOutcomes.values.filter {
            it.status == OutcomeStatus.PENDING && it.symbol == state.symbol && it.timeframe == state.timeframe
        }
        for (o in matchingOutcomes) {
            val expired = symbolCapturedAtMs >= o.expiresAtMs
            val nextPostOffset = o.postCount + 1
            val pt = buildOutcomePoint(o.outcomeId, nextPostOffset, symbolCapturedAtMs, state.barOpenTimeMs, verifiedClosed, livePriceNow, nums, enums, bools)
            val rawRet = OutcomeMath.computeRawReturnPct(o.entryPrice, livePriceNow)
            val edge = OutcomeMath.computeDirectionalEdgePct(o.direction, rawRet)
            val excursion = OutcomeMath.computeExcursionPct(o.direction, rawRet)
            val updatedOutcome = o.copy(
                status = if (expired) OutcomeStatus.RESOLVED else OutcomeStatus.PENDING,
                resolvedAtMs = if (expired) symbolCapturedAtMs else null,
                currentPrice = if (livePriceNow > 0.0) livePriceNow else o.currentPrice,
                exitPrice = if (expired) livePriceNow else null,
                rawReturnPct = rawRet,
                directionalEdgePct = edge,
                mfePct = OutcomeMath.updatedMfe(o.mfePct, excursion),
                maePct = OutcomeMath.updatedMae(o.maePct, excursion),
                postCount = nextPostOffset
            )
            if (expired) activeOutcomes.remove(o.outcomeId) else activeOutcomes[o.outcomeId] = updatedOutcome
            scope.launch {
                store.upsertOutcomeScanPoint(pt)
                store.upsertOutcomeHeader(updatedOutcome)
                if (expired) refreshState()
            }
        }

        // 3. Evaluate ALL enabled rules directly (single source of truth; strict wildcard hygiene).
        val activeRules = pinnedEnabledRules.values.toList()
        val runningHarvest = _sessions.value.filter { it.status == HarvestSessionStatus.RUNNING && it.mode == HarvestSessionMode.INDEPENDENT_HARVEST }
        val activeRingCap = RuleValidator.DEFAULT_MAX_RAM_BUFFER_POINTS

        if (activeRules.isNotEmpty() || runningHarvest.isNotEmpty()) {
            scope.launch {
                // 3a. Independent ML Harvest sessions
                for (session in runningHarvest) {
                    if (session.symbols.isNotEmpty() && state.symbol !in session.symbols) continue
                    if (session.timeframes.isNotEmpty() && state.timeframe !in session.timeframes) continue
                    val lastMs = lastIndependentCaptureMs[session.sessionId + key] ?: 0L
                    if (symbolCapturedAtMs - lastMs >= session.config.samplingIntervalMs) {
                        lastIndependentCaptureMs[session.sessionId + key] = symbolCapturedAtMs
                        val eventId = if (verifiedClosed) {
                            ClosedBarSelector.closedBarHarvestId(state.symbol, state.timeframe.apiValue, barCloseMs)
                        } else {
                            "ih-${session.sessionId}-${state.barOpenTimeMs}-${symbolCapturedAtMs / 1000L}"
                        }
                        val obs = RecordedTelemetryEvent(
                            eventId = eventId,
                            sessionId = session.sessionId,
                            sourceType = ObservationSourceType.INDEPENDENT_HARVEST,
                            symbol = state.symbol,
                            timeframe = state.timeframe,
                            triggerTimestampMs = symbolCapturedAtMs,
                            capturedAtMs = symbolCapturedAtMs,
                            barOpenTimeMs = state.barOpenTimeMs,
                            barCloseTimeMs = barCloseMs,
                            isClosed = verifiedClosed,
                            isClosedBar = verifiedClosed,
                            barElapsedRatio = if (verifiedClosed) 1.0 else elapsedRatio,
                            configTag = state.configTag,
                            availability = avail,
                            recordingStatus = if (missing.isNotEmpty() || avail == TelemetryAvailability.PARTIAL) RecordingStatus.PARTIAL else RecordingStatus.COMPLETE,
                            missingFields = missing,
                            numericValues = nums,
                            enumValues = enums,
                            booleanValues = bools
                        )
                        when (val res = store.upsertIndependentObsGuarded(obs, session.config.minFreeSpaceMb)) {
                            is SqliteHarvesterStore.AppendResult.Written -> {
                                _diskLowWarning.value = null
                                store.upsertSession(session.copy(recordedCount = session.recordedCount + 1, updatedAtMs = symbolCapturedAtMs))
                            }
                            is SqliteHarvesterStore.AppendResult.DiskLow -> {
                                val msg = "DISK_LOW: ${res.usableMb}MB free (< ${res.requiredMb}MB). Independent harvest paused; rule events unaffected."
                                _diskLowWarning.value = msg
                                _lastNotice.value = msg
                            }
                        }
                    }
                }

                // 3b. Enabled rules (strict wildcard hygiene: null TF evaluates ONLY on activeChartTf).
                for (ruleSnap in activeRules) {
                    if (ruleSnap.symbolScope != null && !ruleSnap.symbolScope.equals(state.symbol, ignoreCase = true)) {
                        skipTracker.record(ruleSnap.id, RuleSkipReason.SYMBOL_MISMATCH, nowMs = symbolCapturedAtMs)
                        continue
                    }
                    if (!MultiTimeframeScheduler.shouldEvaluateRuleOnTimeframe(ruleSnap, state.timeframe, activeChartTf)) {
                        skipTracker.record(ruleSnap.id, RuleSkipReason.TIMEFRAME_MISMATCH, nowMs = symbolCapturedAtMs)
                        continue
                    }
                    val cdKey = "${ruleSnap.id}|$key"
                    val ruleCfg = ruleRecordingConfigs[ruleSnap.id] ?: HarvestSessionConfig()
                    val decision = evaluateWithSkipAndCooldown(
                        rule = ruleSnap,
                        latest = frame,
                        priorHistory = priorFrames,
                        cooldownKey = cdKey,
                        cooldownMap = cooldownRemaining,
                        sessionCooldownScans = ruleCfg.cooldownScans,
                        activeCollectorCount = activePostCollectors.size,
                        maxConcurrentRecordings = maxOf(DEFAULT_MAX_COLLECTORS, ruleCfg.maxConcurrentRecordings),
                        skipTracker = skipTracker,
                        nowMs = symbolCapturedAtMs
                    )
                    if (decision.triggered) {
                        recordRuleTrigger(ruleSnap, state, barCloseMs, verifiedClosed, elapsedRatio, symbolCapturedAtMs, nums, enums, bools, missing, avail, priorEntries)
                    }
                }
                refreshState()
            }
        }

        // 4. Push latest frame into unified bounded ring buffer AFTER evaluation (no self-lookback).
        synchronized(buf) {
            while (buf.size >= activeRingCap) buf.removeFirst()
            buf.addLast(RingEntry(frame, state.barOpenTimeMs, verifiedClosed, missing))
        }
    }

    private suspend fun recordRuleTrigger(
        ruleSnap: ResearchRule,
        state: FullTelemetryState,
        barCloseMs: Long,
        verifiedClosed: Boolean,
        elapsedRatio: Double,
        symbolCapturedAtMs: Long,
        nums: Map<String, Double>,
        enums: Map<String, String>,
        bools: Map<String, Boolean>,
        missing: List<String>,
        avail: TelemetryAvailability,
        priorEntries: List<RingEntry>
    ) {
        val cfg = (ruleRecordingConfigs[ruleSnap.id] ?: HarvestSessionConfig()).bounded()
        val sessionId = ruleSessionIds[ruleSnap.id]
        val preLimit = cfg.preTriggerPoints
        val postTarget = cfg.postTriggerPoints
        val preSlice = if (preLimit > 0) priorEntries.takeLast(preLimit) else emptyList()
        val prePts = preSlice
            .sortedBy { it.frame.timestampMs }
            .distinctBy { it.frame.timestampMs to it.barOpenTimeMs }
            .map { entry ->
                TrajectoryPoint(
                    timestampMs = entry.frame.timestampMs,
                    barOpenTimeMs = entry.barOpenTimeMs,
                    isClosed = entry.isClosed,
                    price = entry.frame.getNumeric("scanner.livePrice") ?: 0.0,
                    numericValues = entry.frame.numericValues.filterValues { it.isFinite() },
                    enumValues = entry.frame.enumValues.filterValues { it.isNotBlank() },
                    booleanValues = entry.frame.booleanValues,
                    missingFields = entry.missingFields
                )
            }
        val ev = RecordedTelemetryEvent(
            eventId = "ev-${UUID.randomUUID().toString().take(12)}",
            sessionId = sessionId,
            sourceType = ObservationSourceType.RULE_TRIGGERED_CAPTURE,
            ruleId = ruleSnap.id,
            ruleRevision = ruleSnap.revision,
            ruleName = ruleSnap.name,
            direction = ruleSnap.direction,
            symbol = state.symbol,
            timeframe = state.timeframe,
            triggerTimestampMs = symbolCapturedAtMs,
            capturedAtMs = symbolCapturedAtMs,
            barOpenTimeMs = state.barOpenTimeMs,
            barCloseTimeMs = barCloseMs,
            isClosed = verifiedClosed,
            isClosedBar = verifiedClosed,
            barElapsedRatio = if (verifiedClosed) 1.0 else elapsedRatio,
            configTag = state.configTag,
            availability = avail,
            recordingStatus = when {
                postTarget > 0 -> RecordingStatus.COLLECTING_POST
                missing.isNotEmpty() || avail == TelemetryAvailability.PARTIAL -> RecordingStatus.PARTIAL
                else -> RecordingStatus.COMPLETE
            },
            missingFields = missing,
            numericValues = nums,
            enumValues = enums,
            booleanValues = bools,
            preTriggerPoints = prePts,
            targetPrePoints = preLimit,
            targetPostPoints = postTarget,
            samplingIntervalMs = cfg.samplingIntervalMs,
            selectionType = "RULE_TRIGGER"
        )
        if (postTarget > 0) activePostCollectors[ev.eventId] = ev
        store.upsertRuleEvent(ev)
        if (sessionId != null) {
            _sessions.value.firstOrNull { it.sessionId == sessionId }?.let { s ->
                store.upsertSession(s.copy(recordedCount = s.recordedCount + 1, updatedAtMs = symbolCapturedAtMs))
            }
        }

        // Seed forward TrackedOutcome + t-pre..t-1 + t0 scan points immediately.
        val outcomeId = "out-${UUID.randomUUID().toString().take(12)}"
        val trackMins = ruleSnap.trackOutcomeMinutes.coerceIn(1, 1440)
        val entryPx = nums["scanner.livePrice"] ?: state.livePrice
        val cleanPre = preSlice
            .sortedBy { it.frame.timestampMs }
            .distinctBy { it.frame.timestampMs to it.barOpenTimeMs }
        val preOutcomePts = cleanPre.mapIndexed { idx, entry ->
            buildOutcomePoint(
                outcomeId, idx - cleanPre.size, entry.frame.timestampMs, entry.barOpenTimeMs, entry.isClosed,
                entry.frame.getNumeric("scanner.livePrice") ?: 0.0,
                entry.frame.numericValues, entry.frame.enumValues, entry.frame.booleanValues
            )
        }
        val t0Point = buildOutcomePoint(outcomeId, 0, symbolCapturedAtMs, state.barOpenTimeMs, verifiedClosed, entryPx, nums, enums, bools)
        val matchedSummary = ruleSnap.groups.flatMap { it.conditions }.filter { it.enabled }.take(4)
            .joinToString(" · ") { c ->
                val target = c.numericValue ?: c.enumValue ?: c.booleanValue ?: "${c.minValue}..${c.maxValue}"
                "${c.fieldId.substringAfterLast('.')} ${c.operator.symbol} $target"
            }
        val newOutcome = TrackedOutcome(
            outcomeId = outcomeId,
            eventId = ev.eventId,
            ruleId = ruleSnap.id,
            ruleRevision = ruleSnap.revision,
            ruleName = ruleSnap.name,
            direction = ruleSnap.direction,
            symbol = state.symbol,
            timeframe = state.timeframe,
            status = OutcomeStatus.PENDING,
            triggeredAtMs = symbolCapturedAtMs,
            expiresAtMs = symbolCapturedAtMs + (trackMins.toLong() * 60_000L),
            trackOutcomeMinutes = trackMins,
            entryPrice = entryPx,
            currentPrice = entryPx,
            preCount = preOutcomePts.size,
            postCount = 0,
            configTag = state.configTag,
            missingFields = missing,
            matchedSummary = matchedSummary
        )
        for (pt in preOutcomePts) store.upsertOutcomeScanPoint(pt)
        store.upsertOutcomeScanPoint(t0Point)
        store.upsertOutcomeHeader(newOutcome)
        activeOutcomes[outcomeId] = newOutcome
        _lastNotice.value = "Rule triggered: '${ruleSnap.name}' (v${ruleSnap.revision}) on ${state.symbol} ${state.timeframe.label}"
    }

    suspend fun clearResolvedOutcomes(): Int {
        val count = store.clearResolvedAndInterruptedOutcomes()
        refreshState()
        return count
    }

    suspend fun exportCsv(out: OutputStream): Int = store.exportEventsCsv(out)
    suspend fun exportJson(out: OutputStream): Int = store.exportEventsJson(out)
    suspend fun exportMlHarvestCsv(out: OutputStream): Int = store.exportMlHarvestCsv(out)
    suspend fun exportMlHarvestJson(out: OutputStream): Int = store.exportMlHarvestJson(out)
    suspend fun exportOutcomesCsv(out: OutputStream): Int = store.exportOutcomesCsv(out)
    suspend fun exportTrajectoriesJson(out: OutputStream): Int = store.exportTrajectoriesJson(out)
    suspend fun exportEventTrajectoryJson(event: RecordedTelemetryEvent, out: OutputStream): Int =
        store.exportEventTrajectoryJson(event, out)

    private fun buildOutcomePoint(
        outcomeId: String,
        stepOffset: Int,
        timestampMs: Long,
        barOpenTimeMs: Long,
        isClosed: Boolean,
        price: Double,
        nums: Map<String, Double>,
        enums: Map<String, String>,
        bools: Map<String, Boolean>
    ): OutcomeScanPoint {
        val exitFlag = when {
            bools["scanner.isLeveragedStandoff"] == true -> "STANDOFF"
            bools["scanner.flag.SQUEEZE_RISK"] == true -> "SQUEEZE"
            nums["scanner.oiDeltaPercent"]?.let { it <= -2.5 } == true -> "OI_FLUSH"
            else -> null
        }
        return OutcomeScanPoint(
            outcomeId = outcomeId,
            stepOffset = stepOffset,
            timestampMs = timestampMs,
            barOpenTimeMs = barOpenTimeMs,
            isClosed = isClosed,
            price = price,
            structuralScore = nums["scanner.structuralDirectionScore"],
            tacticalScore = nums["scanner.tacticalDirectionScore"],
            inventoryScore = nums["scanner.inventoryScore"],
            crowdingRiskScore = nums["scanner.crowdingRiskScore"],
            tradeabilityScore = nums["scanner.tradeabilityScore"],
            oiDeltaPct = nums["scanner.oiDeltaPercent"],
            flowDeltaPct = nums["scanner.ofDeltaPct"],
            confirmedStage = enums["scanner.confirmedStage"],
            oiRegime = enums["scanner.oiActiveRegime"],
            flowRegime = enums["scanner.ofActiveRegime"],
            consensusLabel = enums["scanner.consensusState"],
            tradeabilityTier = enums["scanner.tradeabilityTier"],
            exitFlag = exitFlag,
            numericValues = nums.filterValues { it.isFinite() }
        )
    }

    private data class PayloadBundle(
        val nums: Map<String, Double>,
        val enums: Map<String, String>,
        val bools: Map<String, Boolean>,
        val missing: List<String>,
        val avail: TelemetryAvailability
    )

    private fun buildTelemetryPayload(state: FullTelemetryState): PayloadBundle {
        val nums = LinkedHashMap<String, Double>()
        val enums = LinkedHashMap<String, String>()
        val bools = LinkedHashMap<String, Boolean>()
        nums.putAll(state.toNumericMap())
        enums.putAll(state.toEnumMap())
        bools.putAll(state.toBooleanMap())

        val missing = ArrayList<String>()
        if (!state.card3.available) missing.add("Card 3 SMPE")
        if (!state.card6.available) missing.add("Card 6 OI Flow")
        if (!state.card7.available) missing.add("Card 7 Order Flow")

        val avail = when {
            nums.isEmpty() && enums.isEmpty() -> TelemetryAvailability.NO_DATA
            missing.isNotEmpty() -> TelemetryAvailability.PARTIAL
            else -> TelemetryAvailability.AVAILABLE
        }
        return PayloadBundle(nums, enums, bools, missing, avail)
    }

    companion object {
        private const val CYCLE_IDLE_DELAY_MS = 10_000L
        private const val DEFAULT_MAX_COLLECTORS = 8
        private val CORE_TRAJECTORY_KEYS = setOf(
            "scanner.livePrice",
            "scanner.structuralDirectionScore",
            "scanner.tacticalDirectionScore",
            "scanner.inventoryScore",
            "scanner.crowdingRiskScore",
            "scanner.tradeabilityScore",
            "scanner.ofDeltaPct",
            "scanner.oiDeltaPercent"
        )

        fun evaluateWithSkipAndCooldown(
            rule: ResearchRule,
            latest: EvalTelemetryFrame,
            priorHistory: List<EvalTelemetryFrame>,
            cooldownKey: String,
            cooldownMap: MutableMap<String, Int>,
            sessionCooldownScans: Int,
            activeCollectorCount: Int,
            maxConcurrentRecordings: Int,
            skipTracker: RuleSkipTracker,
            nowMs: Long = System.currentTimeMillis()
        ): RuleEvalDecision {
            val cd = cooldownMap[cooldownKey] ?: 0
            if (cd > 0) {
                cooldownMap[cooldownKey] = cd - 1
                skipTracker.record(rule.id, RuleSkipReason.COOLDOWN_ACTIVE, nowMs = nowMs)
                return RuleEvalDecision(triggered = false, skipReason = RuleSkipReason.COOLDOWN_ACTIVE)
            }
            if (!rule.enabled && sessionCooldownScans < 0) {
                skipTracker.record(rule.id, RuleSkipReason.DISABLED, nowMs = nowMs)
                return RuleEvalDecision(triggered = false, skipReason = RuleSkipReason.DISABLED)
            }
            val missingField = RuleValidator.firstMissingField(rule, latest, priorHistory)
            if (missingField != null) {
                skipTracker.record(rule.id, RuleSkipReason.MISSING_REQUIRED_FIELD, missingField = missingField, nowMs = nowMs)
                return RuleEvalDecision(triggered = false, skipReason = RuleSkipReason.MISSING_REQUIRED_FIELD, missingField = missingField)
            }
            val matched = RuleValidator.evaluateRule(rule, latest, priorHistory)
            if (!matched) {
                skipTracker.record(rule.id, RuleSkipReason.CONDITIONS_NOT_MET, nowMs = nowMs)
                return RuleEvalDecision(triggered = false, skipReason = RuleSkipReason.CONDITIONS_NOT_MET)
            }
            if (activeCollectorCount >= maxConcurrentRecordings) {
                skipTracker.record(rule.id, RuleSkipReason.COLLECTOR_LIMIT_REACHED, nowMs = nowMs)
                return RuleEvalDecision(triggered = false, skipReason = RuleSkipReason.COLLECTOR_LIMIT_REACHED)
            }
            cooldownMap[cooldownKey] = maxOf(rule.cooldownScans, sessionCooldownScans)
            return RuleEvalDecision(triggered = true)
        }
    }
}
