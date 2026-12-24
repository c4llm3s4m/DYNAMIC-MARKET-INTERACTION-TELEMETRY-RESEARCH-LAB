package com.siam.dmiatrl.harvester

import android.content.Context
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.BinanceFuturesApi
import com.siam.dmiatrl.engine.FullTelemetryEvaluator
import com.siam.dmiatrl.engine.FullTelemetryState
import com.siam.dmiatrl.engine.TelemetryConfig
import com.siam.dmiatrl.indicator.rit.RawIntensityBarOutput
import com.siam.dmiatrl.indicator.tsi.TsiBarOutput
import com.siam.dmiatrl.rule.EvalTelemetryFrame
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleSkipReason
import com.siam.dmiatrl.rule.RuleSkipSnapshot
import com.siam.dmiatrl.rule.RuleSkipTracker
import com.siam.dmiatrl.rule.RuleValidator
import com.siam.dmiatrl.rule.SqliteRuleStore
import com.siam.dmiatrl.telemetry.IndicatorTelemetryResolver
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

/**
 * Pure-Kotlin evaluation outcome used by both [HarvesterCoordinator] and JVM unit tests.
 */
data class RuleEvalDecision(
    val triggered: Boolean,
    val skipReason: RuleSkipReason? = null,
    val missingField: String? = null
)

/**
 * App-scoped coordinator owning active **Capture When** and **Independent Harvest** sessions,
 * unified bounded per-(symbol, timeframe) RAM ring buffers, pinned immutable `ruleRevision`
 * evaluation, [RuleSkipTracker] observability, per-symbol closed-bar timing hygiene,
 * incremental post-trigger SQLite persistence, and `DISK_LOW` pausing.
 *
 * **Cooldown semantics (explicit):**
 * - Per-`(ruleId, symbol, timeframe)` cooldown decrements by `1` on EVERY scan tick (match or not).
 * - Hitting `maxConcurrentRecordings` (`COLLECTOR_LIMIT_REACHED`) does NOT arm cooldown because
 *   no trigger event was recorded.
 */
class HarvesterCoordinator(
    context: Context,
    val ruleStore: SqliteRuleStore,
    val store: SqliteHarvesterStore,
    private val api: BinanceFuturesApi? = null,
    private val configProvider: () -> TelemetryConfig = { TelemetryConfig.DEFAULT }
) {
    private data class RingEntry(
        val frame: EvalTelemetryFrame,
        val barOpenTimeMs: Long,
        val isClosed: Boolean
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var activeChartKey: String? = null

    private var bgPollJob: Job? = null

    fun setActiveChartMarket(symbol: String, timeframe: Timeframe) {
        activeChartKey = "${symbol.trim().uppercase()}|${timeframe.apiValue}"
    }

    val skipTracker = RuleSkipTracker()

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
    private val activePostCollectors = ConcurrentHashMap<String, RecordedTelemetryEvent>()
    private val activeOutcomes = ConcurrentHashMap<String, TrackedOutcome>()

    // Immutable pinned rule snapshots keyed by sessionId so edits never mutate running sessions.
    private val pinnedSessionRules = ConcurrentHashMap<String, ResearchRule>()

    init {
        scope.launch {
            store.recoverInterruptedOnStartup()
            refreshState()
        }
    }

    suspend fun refreshState() {
        val loaded = store.listSessions()
        _sessions.value = loaded
        _storageStats.value = store.getStorageStats()
        _skipSnapshots.value = skipTracker.allSnapshots()
        val allOutcomes = store.listOutcomes(limit = 300)
        _outcomes.value = allOutcomes
        _outcomeSummary.value = OutcomeMath.computeSummary(allOutcomes)
    }

    fun clearNotice() {
        _lastNotice.value = null
    }

    /** Explicit **Capture Now** action — records actual available telemetry (zero RAVV). */
    fun captureNow(
        state: FullTelemetryState,
        tsiBar: TsiBarOutput?,
        ritBar: RawIntensityBarOutput?,
        isClosed: Boolean,
        symbolCapturedAtMs: Long = System.currentTimeMillis(),
        notes: String = ""
    ) {
        val barCloseMs = state.barOpenTimeMs + state.timeframe.durationMs - 1L
        val verifiedClosed = isClosed && ClosedBarSelector.isBarClosed(barCloseMs, symbolCapturedAtMs)
        val elapsed = ClosedBarSelector.barElapsedRatio(state.barOpenTimeMs, barCloseMs, symbolCapturedAtMs)
        val (nums, enums, bools, missing, avail) = buildTelemetryPayload(state, tsiBar, ritBar)
        val source = if (verifiedClosed) {
            ObservationSourceType.DMIATRL_HISTORICAL_RECONSTRUCTION
        } else {
            ObservationSourceType.DMIATRL_LIVE_CAPTURE
        }
        val event = RecordedTelemetryEvent(
            eventId = "now-${UUID.randomUUID().toString().take(12)}",
            sourceType = source,
            symbol = state.symbol,
            timeframe = state.timeframe,
            triggerTimestampMs = symbolCapturedAtMs,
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
            notes = notes
        )
        scope.launch {
            store.upsertRuleEvent(event)
            _lastNotice.value = "Captured ${state.symbol} ${state.timeframe.label} (${source.label})."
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
        val activeCount = _sessions.value.count { it.status == HarvestSessionStatus.RUNNING }
        if (activeCount >= bounded.maxConcurrentRecordings) {
            skipTracker.record(rule.id, RuleSkipReason.COLLECTOR_LIMIT_REACHED)
            _skipSnapshots.value = skipTracker.allSnapshots()
            _lastNotice.value = "Max concurrent sessions (${bounded.maxConcurrentRecordings}) reached."
            return
        }
        val nowMs = System.currentTimeMillis()
        scope.launch {
            // Pin strictly to the immutable snapshot in rule_revisions (fallback to passed copy).
            val pinned = ruleStore.getRevision(rule.id, rule.revision)?.rule ?: rule
            val session = HarvestSessionState(
                sessionId = "cw-${UUID.randomUUID().toString().take(8)}",
                mode = HarvestSessionMode.CAPTURE_WHEN,
                status = HarvestSessionStatus.RUNNING,
                ruleId = pinned.id,
                ruleRevision = pinned.revision,
                ruleName = pinned.name,
                pinnedRule = pinned,
                symbols = symbols.map { it.trim().uppercase() }.distinct().ifEmpty { listOfNotNull(pinned.symbolScope) },
                timeframes = timeframes.distinct().ifEmpty { listOfNotNull(pinned.timeframeScope) },
                config = bounded,
                startedAtMs = nowMs,
                updatedAtMs = nowMs
            )
            pinnedSessionRules[session.sessionId] = pinned
            ruleStore.setRuleEnabled(pinned.id, true, nowMs)
            store.upsertSession(session)
            _lastNotice.value = "Started Capture When: '${pinned.name}' pinned at rev ${pinned.revision}."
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
            _lastNotice.value = "Started Independent Harvest (${session.symbols.joinToString(", ")})."
            refreshState()
            ensureBackgroundPollerState()
        }
    }

    fun stopSession(sessionId: String) {
        val nowMs = System.currentTimeMillis()
        val target = _sessions.value.firstOrNull { it.sessionId == sessionId } ?: return
        pinnedSessionRules.remove(sessionId)
        scope.launch {
            val stopped = target.copy(status = HarvestSessionStatus.STOPPED, updatedAtMs = nowMs)
            store.upsertSession(stopped)
            if (target.mode == HarvestSessionMode.CAPTURE_WHEN && target.ruleId != null) {
                ruleStore.setRuleEnabled(target.ruleId, false, nowMs)
            }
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

    /**
     * Lightweight, rate-limit-safe app-scoped multi-symbol poller.
     * Polls ONLY `(symbol, timeframe)` pairs NOT currently open on the chart (max 8 pairs),
     * sequentially, stamping exact per-symbol `symbolCapturedAtMs` right when each fetch completes.
     */
    private fun ensureBackgroundPollerState() {
        val restApi = api ?: return
        val running = _sessions.value.filter { it.status == HarvestSessionStatus.RUNNING }
        val neededPairs = LinkedHashSet<Pair<String, Timeframe>>()
        for (s in running) {
            for (sym in s.symbols) {
                for (tf in s.timeframes) {
                    val pairKey = "${sym.trim().uppercase()}|${tf.apiValue}"
                    if (pairKey != activeChartKey) {
                        neededPairs.add(sym.trim().uppercase() to tf)
                        if (neededPairs.size >= MAX_BG_PAIRS) break
                    }
                }
                if (neededPairs.size >= MAX_BG_PAIRS) break
            }
            if (neededPairs.size >= MAX_BG_PAIRS) break
        }
        if (neededPairs.isEmpty()) {
            bgPollJob?.cancel()
            bgPollJob = null
            return
        }
        if (bgPollJob?.isActive == true) return
        bgPollJob = scope.launch {
            while (isActive) {
                val activeSessions = _sessions.value.filter { it.status == HarvestSessionStatus.RUNNING }
                if (activeSessions.isEmpty()) break
                val targets = LinkedHashSet<Pair<String, Timeframe>>()
                for (s in activeSessions) {
                    for (sym in s.symbols) {
                        for (tf in s.timeframes) {
                            val k = "${sym.trim().uppercase()}|${tf.apiValue}"
                            if (k != activeChartKey && targets.size < MAX_BG_PAIRS) {
                                targets.add(sym.trim().uppercase() to tf)
                            }
                        }
                    }
                }
                if (targets.isEmpty()) break
                val cfg = configProvider()
                for ((sym, tf) in targets) {
                    if (!isActive) break
                    val period = if (tf == Timeframe.M1) "5m" else tf.apiValue
                    runCatching {
                        val bundle = coroutineScope {
                            val kDef = async { restApi.fetchKlines(sym, tf, limit = 100) }
                            val oiDef = async { runCatching { restApi.fetchOpenInterestHist(sym, period, limit = 60) }.getOrElse { emptyList() } }
                            val premDef = async { runCatching { restApi.fetchPremiumIndex(sym) }.getOrNull() }
                            val topDef = async { runCatching { restApi.fetchTopTraderPositionHist(sym, period, 50) }.getOrElse { emptyList() } }
                            val glsDef = async { runCatching { restApi.fetchGlobalLongShortHist(sym, period, 50) }.getOrElse { emptyList() } }
                            val takerDef = async { runCatching { restApi.fetchTakerBuySellRatioLatest(sym, period) }.getOrNull() }
                            val topAccDef = async { runCatching { restApi.fetchTopAccountRatioLatest(sym, period) }.getOrNull() }
                            val candles = kDef.await()
                            // Exact per-symbol timestamp immediately after fetch finishes (no batch clock skew).
                            val symCapMs = System.currentTimeMillis()
                            Triple(candles, oiDef.await(), Pair(symCapMs, listOf(premDef.await(), topDef.await(), glsDef.await(), takerDef.await(), topAccDef.await())))
                        }
                        val candles = bundle.first
                        if (candles.isNotEmpty()) {
                            val oiList = bundle.second
                            val symCapMs = bundle.third.first
                            val extras = bundle.third.second
                            @Suppress("UNCHECKED_CAST")
                            val prem = extras[0] as? com.siam.dmiatrl.data.network.PremiumIndexSample
                            @Suppress("UNCHECKED_CAST")
                            val topPos = extras[1] as List<com.siam.dmiatrl.data.network.RatioSample>
                            @Suppress("UNCHECKED_CAST")
                            val gls = extras[2] as List<com.siam.dmiatrl.data.network.RatioSample>
                            val taker = extras[3] as? Double
                            val topAcc = extras[4] as? Double
                            val latestBar = candles.last()
                            val state = FullTelemetryEvaluator.evaluate(
                                symbol = sym,
                                timeframe = tf,
                                candles = candles,
                                oiHist = oiList,
                                premiumIndex = prem,
                                topPositions = topPos,
                                globalLongShort = gls,
                                takerBuySellRatio = taker,
                                topAccountRatio = topAcc,
                                livePrice = latestBar.close,
                                config = cfg,
                                capturedAtMs = symCapMs
                            )
                            onTelemetryTick(
                                state = state,
                                tsiBar = null,
                                ritBar = null,
                                isClosed = latestBar.isClosed,
                                symbolCapturedAtMs = symCapMs
                            )
                        }
                    }
                }
                val intervalMs = activeSessions.minOfOrNull { it.config.samplingIntervalMs }
                    ?.coerceAtLeast(MIN_BG_POLL_INTERVAL_MS) ?: MIN_BG_POLL_INTERVAL_MS
                delay(intervalMs)
            }
            bgPollJob = null
        }
    }

    /**
     * Feeds live evaluated telemetry into unified bounded ring buffers, incremental post-trigger
     * collectors, pinned **Capture When** rules, and guarded **Independent Harvest** sessions.
     *
     * @param symbolCapturedAtMs Exact timestamp when THIS symbol's fetch completed (never a shared batch-end clock).
     */
    fun onTelemetryTick(
        state: FullTelemetryState,
        tsiBar: TsiBarOutput?,
        ritBar: RawIntensityBarOutput?,
        isClosed: Boolean,
        symbolCapturedAtMs: Long = System.currentTimeMillis()
    ) {
        val barCloseMs = state.barOpenTimeMs + state.timeframe.durationMs - 1L
        val verifiedClosed = isClosed && ClosedBarSelector.isBarClosed(barCloseMs, symbolCapturedAtMs)
        val elapsedRatio = ClosedBarSelector.barElapsedRatio(state.barOpenTimeMs, barCloseMs, symbolCapturedAtMs)

        val (nums, enums, bools, missing, avail) = buildTelemetryPayload(state, tsiBar, ritBar)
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

        // 1. Append post-trigger points incrementally to SQLite on every tick (survives process kill).
        val matchingCollectors = activePostCollectors.values.filter {
            it.symbol == state.symbol && it.timeframe == state.timeframe
        }
        for (ev in matchingCollectors) {
            val pt = TrajectoryPoint(
                timestampMs = symbolCapturedAtMs,
                barOpenTimeMs = state.barOpenTimeMs,
                isClosed = verifiedClosed,
                price = nums["scanner.livePrice"] ?: state.card45.markPrice ?: 0.0,
                numericValues = nums.filterKeys { it in CORE_TRAJECTORY_KEYS }
            )
            val nextPost = (ev.postTriggerPoints + pt).take(ev.targetPostPoints.coerceAtMost(30))
            val done = nextPost.size >= ev.targetPostPoints
            val updated = ev.copy(
                postTriggerPoints = nextPost,
                recordingStatus = if (done) RecordingStatus.COMPLETE else RecordingStatus.COLLECTING_POST
            )
            if (done) activePostCollectors.remove(ev.eventId) else activePostCollectors[ev.eventId] = updated
            scope.launch { store.upsertRuleEvent(updated) }
        }

        // 1b. Update every PENDING forward outcome for this (symbol, tf): rawReturnPct, edge, MFE, MAE, expiry.
        val matchingOutcomes = activeOutcomes.values.filter {
            it.status == OutcomeStatus.PENDING && it.symbol == state.symbol && it.timeframe == state.timeframe
        }
        val livePriceNow = nums["scanner.livePrice"] ?: state.card45.markPrice ?: 0.0
        for (o in matchingOutcomes) {
            val nextPostOffset = o.postCount + 1
            val pt = buildOutcomePoint(
                outcomeId = o.outcomeId,
                stepOffset = nextPostOffset,
                timestampMs = symbolCapturedAtMs,
                barOpenTimeMs = state.barOpenTimeMs,
                isClosed = verifiedClosed,
                price = livePriceNow,
                nums = nums,
                enums = enums,
                bools = bools
            )
            val rawRet = OutcomeMath.computeRawReturnPct(o.entryPrice, livePriceNow)
            val edge = OutcomeMath.computeDirectionalEdgePct(o.direction, rawRet)
            val nextMfe = OutcomeMath.updatedMfe(o.mfePct, edge)
            val nextMae = OutcomeMath.updatedMae(o.maePct, edge)
            val expired = symbolCapturedAtMs >= o.expiresAtMs
            val updatedOutcome = o.copy(
                status = if (expired) OutcomeStatus.RESOLVED else OutcomeStatus.PENDING,
                resolvedAtMs = if (expired) symbolCapturedAtMs else null,
                currentPrice = if (livePriceNow > 0.0) livePriceNow else o.currentPrice,
                exitPrice = if (expired) livePriceNow else null,
                rawReturnPct = rawRet,
                directionalEdgePct = edge,
                mfePct = nextMfe,
                maePct = nextMae,
                postCount = nextPostOffset
            )
            if (expired) activeOutcomes.remove(o.outcomeId) else activeOutcomes[o.outcomeId] = updatedOutcome
            scope.launch {
                store.upsertOutcomeScanPoint(pt)
                store.upsertOutcomeHeader(updatedOutcome)
                if (expired) refreshState()
            }
        }

        // 2. Evaluate RUNNING sessions against priorFrames (strictly NO self-lookback).
        val running = _sessions.value.filter { it.status == HarvestSessionStatus.RUNNING }
        val activeRingCap = (running.maxOfOrNull { it.config.maxRamBufferPoints }
            ?: RuleValidator.DEFAULT_MAX_RAM_BUFFER_POINTS).coerceIn(5, 60)

        if (running.isNotEmpty()) {
            scope.launch {
                for (session in running) {
                    when (session.mode) {
                        HarvestSessionMode.INDEPENDENT_HARVEST -> {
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
                                    recordingStatus = if (missing.isNotEmpty() || avail == TelemetryAvailability.PARTIAL) {
                                        RecordingStatus.PARTIAL
                                    } else {
                                        RecordingStatus.COMPLETE
                                    },
                                    missingFields = missing,
                                    numericValues = nums,
                                    enumValues = enums,
                                    booleanValues = bools
                                )
                                when (val res = store.upsertIndependentObsGuarded(obs, session.config.minFreeSpaceMb)) {
                                    is SqliteHarvesterStore.AppendResult.Written -> {
                                        _diskLowWarning.value = null
                                        store.upsertSession(
                                            session.copy(recordedCount = session.recordedCount + 1, updatedAtMs = symbolCapturedAtMs)
                                        )
                                    }
                                    is SqliteHarvesterStore.AppendResult.DiskLow -> {
                                        val msg = "DISK_LOW: ${res.usableMb}MB free (< ${res.requiredMb}MB). Independent harvest paused; rule events unaffected."
                                        _diskLowWarning.value = msg
                                        _lastNotice.value = msg
                                    }
                                }
                            }
                        }

                        HarvestSessionMode.CAPTURE_WHEN -> {
                            val rId = session.ruleId ?: continue
                            val rev = session.ruleRevision ?: continue
                            // Always use the pinned immutable revision snapshot — NEVER mutable research_rules.
                            val ruleSnap = pinnedSessionRules[session.sessionId]
                                ?: session.pinnedRule
                                ?: ruleStore.getRevision(rId, rev)?.rule?.also { pinnedSessionRules[session.sessionId] = it }
                                ?: continue

                            if (session.symbols.isNotEmpty() && state.symbol !in session.symbols) {
                                skipTracker.record(rId, RuleSkipReason.SYMBOL_MISMATCH, nowMs = symbolCapturedAtMs)
                                continue
                            }
                            if (session.timeframes.isNotEmpty() && state.timeframe !in session.timeframes) {
                                skipTracker.record(rId, RuleSkipReason.TIMEFRAME_MISMATCH, nowMs = symbolCapturedAtMs)
                                continue
                            }

                            val cdKey = "$rId|$key"
                            val decision = evaluateWithSkipAndCooldown(
                                rule = ruleSnap,
                                latest = frame,
                                priorHistory = priorFrames,
                                cooldownKey = cdKey,
                                cooldownMap = cooldownRemaining,
                                sessionCooldownScans = session.config.cooldownScans,
                                activeCollectorCount = activePostCollectors.size,
                                maxConcurrentRecordings = session.config.maxConcurrentRecordings,
                                skipTracker = skipTracker,
                                nowMs = symbolCapturedAtMs
                            )
                            if (decision.triggered) {
                                val prePts = priorEntries.takeLast(session.config.preTriggerPoints).map { entry ->
                                    TrajectoryPoint(
                                        timestampMs = entry.frame.timestampMs,
                                        barOpenTimeMs = entry.barOpenTimeMs,
                                        isClosed = entry.isClosed,
                                        price = entry.frame.getNumeric("scanner.livePrice") ?: 0.0,
                                        numericValues = entry.frame.numericValues.filterKeys { it in CORE_TRAJECTORY_KEYS }
                                    )
                                }
                                val targetPost = session.config.postTriggerPoints
                                val ev = RecordedTelemetryEvent(
                                    eventId = "cw-${UUID.randomUUID().toString().take(12)}",
                                    sessionId = session.sessionId,
                                    sourceType = ObservationSourceType.RULE_TRIGGERED_CAPTURE,
                                    ruleId = rId,
                                    ruleRevision = rev,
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
                                        targetPost > 0 -> RecordingStatus.COLLECTING_POST
                                        missing.isNotEmpty() || avail == TelemetryAvailability.PARTIAL -> RecordingStatus.PARTIAL
                                        else -> RecordingStatus.COMPLETE
                                    },
                                    missingFields = missing,
                                    numericValues = nums,
                                    enumValues = enums,
                                    booleanValues = bools,
                                    preTriggerPoints = prePts,
                                    targetPostPoints = targetPost
                                )
                                if (targetPost > 0) activePostCollectors[ev.eventId] = ev
                                store.upsertRuleEvent(ev)
                                store.upsertSession(
                                    session.copy(recordedCount = session.recordedCount + 1, updatedAtMs = symbolCapturedAtMs)
                                )

                                // Seed forward TrackedOutcome + t-pre..t-1 + t0 scan points immediately!
                                val outcomeId = "out-${UUID.randomUUID().toString().take(12)}"
                                val trackMins = ruleSnap.trackOutcomeMinutes.coerceIn(1, 1440)
                                val entryPx = nums["scanner.livePrice"] ?: state.card45.markPrice ?: 0.0
                                val preSlice = priorEntries.takeLast(session.config.preTriggerPoints)
                                val preOutcomePts = preSlice.mapIndexed { idx, entry ->
                                    val offset = idx - preSlice.size
                                    buildOutcomePoint(
                                        outcomeId = outcomeId,
                                        stepOffset = offset,
                                        timestampMs = entry.frame.timestampMs,
                                        barOpenTimeMs = entry.barOpenTimeMs,
                                        isClosed = entry.isClosed,
                                        price = entry.frame.getNumeric("scanner.livePrice") ?: 0.0,
                                        nums = entry.frame.numericValues,
                                        enums = entry.frame.enumValues,
                                        bools = entry.frame.booleanValues
                                    )
                                }
                                val t0Point = buildOutcomePoint(
                                    outcomeId = outcomeId,
                                    stepOffset = 0,
                                    timestampMs = symbolCapturedAtMs,
                                    barOpenTimeMs = state.barOpenTimeMs,
                                    isClosed = verifiedClosed,
                                    price = entryPx,
                                    nums = nums,
                                    enums = enums,
                                    bools = bools
                                )
                                val matchedSummary = ruleSnap.groups
                                    .flatMap { it.conditions }
                                    .filter { it.enabled }
                                    .take(4)
                                    .joinToString(" · ") { c ->
                                        val target = c.numericValue ?: c.enumValue ?: c.booleanValue ?: "${c.minValue}..${c.maxValue}"
                                        "${c.fieldId.substringAfterLast('.')} ${c.operator.symbol} $target"
                                    }
                                val newOutcome = TrackedOutcome(
                                    outcomeId = outcomeId,
                                    eventId = ev.eventId,
                                    ruleId = rId,
                                    ruleRevision = rev,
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

                                _lastNotice.value = "Rule triggered: '${ruleSnap.name}' (pinned rev $rev) on ${state.symbol}"
                            }
                        }
                    }
                }
                refreshState()
            }
        }

        // 3. Push latest frame into unified bounded ring buffer AFTER evaluation (no self-lookback).
        synchronized(buf) {
            while (buf.size >= activeRingCap) buf.removeFirst()
            buf.addLast(RingEntry(frame, state.barOpenTimeMs, verifiedClosed))
        }
    }

    suspend fun clearResolvedOutcomes(): Int {
        val count = store.clearResolvedAndInterruptedOutcomes()
        refreshState()
        return count
    }

    suspend fun exportCsv(out: OutputStream): Int = store.exportEventsCsv(out)

    suspend fun exportJson(out: OutputStream): Int = store.exportEventsJson(out)

    suspend fun exportOutcomesCsv(out: OutputStream): Int = store.exportOutcomesCsv(out)

    suspend fun exportTrajectoriesJson(out: OutputStream): Int = store.exportTrajectoriesJson(out)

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
            bools["scanner.isCrowdingDanger"] == true -> "CROWDING"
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
            consensusLabel = enums["scanner.consensusLabel"],
            tradeabilityTier = enums["scanner.tradeabilityTier"],
            exitFlag = exitFlag,
            numericValues = nums.filterKeys { it in CORE_TRAJECTORY_KEYS }
        )
    }

    private data class PayloadBundle(
        val nums: Map<String, Double>,
        val enums: Map<String, String>,
        val bools: Map<String, Boolean>,
        val missing: List<String>,
        val avail: TelemetryAvailability
    )

    private fun buildTelemetryPayload(
        state: FullTelemetryState,
        tsiBar: TsiBarOutput?,
        ritBar: RawIntensityBarOutput?
    ): PayloadBundle {
        val nums = LinkedHashMap<String, Double>()
        val enums = LinkedHashMap<String, String>()
        val bools = LinkedHashMap<String, Boolean>()
        nums.putAll(state.toNumericMap())
        enums.putAll(state.toEnumMap())
        bools.putAll(state.toBooleanMap())

        // Cards 1–9 + VALT telemetry only (`scanner.*`). Chart indicators (RAVV/TSI/RIT) are excluded.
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
        private const val MAX_BG_PAIRS = 8
        private const val MIN_BG_POLL_INTERVAL_MS = 15_000L
        private val CORE_TRAJECTORY_KEYS = setOf(
            "scanner.structuralDirectionScore",
            "scanner.tacticalDirectionScore",
            "scanner.inventoryScore",
            "scanner.crowdingRiskScore",
            "scanner.tradeabilityScore",
            "scanner.ofDeltaPct",
            "scanner.oiDeltaPercent"
        )

        /**
         * Pure-Kotlin evaluation step shared between runtime ticks and JVM unit tests.
         * Decrements cooldown on EVERY scan tick (match or not). Does NOT arm cooldown
         * when blocked by `maxConcurrentRecordings`.
         */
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
                skipTracker.record(
                    rule.id,
                    RuleSkipReason.MISSING_REQUIRED_FIELD,
                    missingField = missingField,
                    nowMs = nowMs
                )
                return RuleEvalDecision(
                    triggered = false,
                    skipReason = RuleSkipReason.MISSING_REQUIRED_FIELD,
                    missingField = missingField
                )
            }
            val matched = RuleValidator.evaluateRule(rule, latest, priorHistory)
            if (!matched) {
                skipTracker.record(rule.id, RuleSkipReason.CONDITIONS_NOT_MET, nowMs = nowMs)
                return RuleEvalDecision(triggered = false, skipReason = RuleSkipReason.CONDITIONS_NOT_MET)
            }
            if (activeCollectorCount >= maxConcurrentRecordings) {
                // Explicit policy: do NOT arm cooldown when collector limit prevents recording.
                skipTracker.record(rule.id, RuleSkipReason.COLLECTOR_LIMIT_REACHED, nowMs = nowMs)
                return RuleEvalDecision(triggered = false, skipReason = RuleSkipReason.COLLECTOR_LIMIT_REACHED)
            }
            cooldownMap[cooldownKey] = maxOf(rule.cooldownScans, sessionCooldownScans)
            return RuleEvalDecision(triggered = true)
        }
    }
}
