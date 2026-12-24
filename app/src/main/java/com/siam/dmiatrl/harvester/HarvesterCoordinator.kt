package com.siam.dmiatrl.harvester

import android.content.Context
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.engine.FullTelemetryState
import com.siam.dmiatrl.indicator.rit.RawIntensityBarOutput
import com.siam.dmiatrl.indicator.tsi.TsiBarOutput
import com.siam.dmiatrl.rule.EvalTelemetryFrame
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleValidator
import com.siam.dmiatrl.rule.SqliteRuleStore
import com.siam.dmiatrl.telemetry.IndicatorTelemetryResolver
import com.siam.dmiatrl.telemetry.ObservationSourceType
import com.siam.dmiatrl.telemetry.TelemetryAvailability
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * App-scoped coordinator owning active **Capture When** and **Independent Harvest** sessions,
 * bounded per-(symbol, timeframe) RAM ring buffers, per-rule cooldowns, and post-trigger
 * trajectory collection.
 *
 * Scoped to `Application` process lifetime (not a screen/ViewModel). Honestly marks sessions
 * `INTERRUPTED` if the OS stops the process; does not claim guaranteed 24/7 background survival.
 */
class HarvesterCoordinator(
    context: Context,
    val ruleStore: SqliteRuleStore,
    val store: SqliteHarvesterStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _sessions = MutableStateFlow<List<HarvestSessionState>>(emptyList())
    val sessions: StateFlow<List<HarvestSessionState>> = _sessions.asStateFlow()

    private val _storageStats = MutableStateFlow(HarvesterStorageStats())
    val storageStats: StateFlow<HarvesterStorageStats> = _storageStats.asStateFlow()

    private val _lastNotice = MutableStateFlow<String?>(null)
    val lastNotice: StateFlow<String?> = _lastNotice.asStateFlow()

    // Bounded per-(symbol, timeframe) ring buffer for lookback + pre-trigger context.
    private val ringBuffers = ConcurrentHashMap<String, ArrayDeque<EvalTelemetryFrame>>()
    private val cooldownRemaining = ConcurrentHashMap<String, Int>()
    private val lastIndependentCaptureMs = ConcurrentHashMap<String, Long>()
    private val activePostCollectors = ConcurrentHashMap<String, RecordedTelemetryEvent>()

    init {
        scope.launch {
            store.recoverInterruptedOnStartup()
            refreshState()
        }
    }

    suspend fun refreshState() {
        _sessions.value = store.listSessions()
        _storageStats.value = store.getStorageStats()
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
        notes: String = ""
    ) {
        val nowMs = System.currentTimeMillis()
        val (nums, enums, bools, missing, avail) = buildTelemetryPayload(state, tsiBar, ritBar)
        val source = if (isClosed) {
            ObservationSourceType.DMIATRL_HISTORICAL_RECONSTRUCTION
        } else {
            ObservationSourceType.DMIATRL_LIVE_CAPTURE
        }
        val event = RecordedTelemetryEvent(
            eventId = "now-${UUID.randomUUID().toString().take(12)}",
            sourceType = source,
            symbol = state.symbol,
            timeframe = state.timeframe,
            triggerTimestampMs = nowMs,
            barOpenTimeMs = state.barOpenTimeMs,
            barCloseTimeMs = state.barOpenTimeMs + state.timeframe.durationMs - 1L,
            isClosed = isClosed,
            configTag = state.configTag,
            availability = avail,
            recordingStatus = RecordingStatus.COMPLETE,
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
        if (rule.activeConditionCount == 0) {
            _lastNotice.value = "Cannot monitor '${rule.name}': add at least one active condition."
            return
        }
        val bounded = config.bounded()
        val activeCount = _sessions.value.count { it.status == HarvestSessionStatus.RUNNING }
        if (activeCount >= bounded.maxConcurrentRecordings) {
            _lastNotice.value = "Max concurrent sessions (${bounded.maxConcurrentRecordings}) reached."
            return
        }
        val nowMs = System.currentTimeMillis()
        val session = HarvestSessionState(
            sessionId = "cw-${UUID.randomUUID().toString().take(8)}",
            mode = HarvestSessionMode.CAPTURE_WHEN,
            status = HarvestSessionStatus.RUNNING,
            ruleId = rule.id,
            ruleRevision = rule.revision,
            ruleName = rule.name,
            symbols = symbols.map { it.trim().uppercase() }.distinct().ifEmpty { listOfNotNull(rule.symbolScope) },
            timeframes = timeframes.distinct().ifEmpty { listOfNotNull(rule.timeframeScope) },
            config = bounded,
            startedAtMs = nowMs,
            updatedAtMs = nowMs
        )
        scope.launch {
            ruleStore.setRuleEnabled(rule.id, true, nowMs)
            store.upsertSession(session)
            _lastNotice.value = "Started Capture When: '${rule.name}' (rev ${rule.revision})."
            refreshState()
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
        }
    }

    fun stopSession(sessionId: String) {
        val nowMs = System.currentTimeMillis()
        val target = _sessions.value.firstOrNull { it.sessionId == sessionId } ?: return
        scope.launch {
            val stopped = target.copy(status = HarvestSessionStatus.STOPPED, updatedAtMs = nowMs)
            store.upsertSession(stopped)
            if (target.mode == HarvestSessionMode.CAPTURE_WHEN && target.ruleId != null) {
                ruleStore.setRuleEnabled(target.ruleId, false, nowMs)
            }
            // Mark any still-collecting post-trigger events for this session as INTERRUPTED
            val pending = activePostCollectors.values.filter { it.sessionId == sessionId }
            for (e in pending) {
                activePostCollectors.remove(e.eventId)
                store.upsertRuleEvent(e.copy(recordingStatus = RecordingStatus.INTERRUPTED))
            }
            _lastNotice.value = "Stopped session ${sessionId}."
            refreshState()
        }
    }

    /**
     * Feeds live evaluated telemetry into bounded ring buffers, post-trigger collectors,
     * active **Capture When** rules, and **Independent Harvest** sessions.
     */
    fun onTelemetryTick(
        state: FullTelemetryState,
        tsiBar: TsiBarOutput?,
        ritBar: RawIntensityBarOutput?,
        isClosed: Boolean
    ) {
        val nowMs = System.currentTimeMillis()
        val (nums, enums, bools, missing, avail) = buildTelemetryPayload(state, tsiBar, ritBar)
        val frame = EvalTelemetryFrame(
            symbol = state.symbol,
            timeframeApi = state.timeframe.apiValue,
            timestampMs = nowMs,
            numericValues = nums,
            enumValues = enums,
            booleanValues = bools
        )
        val key = "${state.symbol}|${state.timeframe.apiValue}"
        val buf = ringBuffers.getOrPut(key) { ArrayDeque() }
        val prior = synchronized(buf) { buf.toList() }

        // Append post-trigger points to any open collectors for this (symbol, tf)
        val matchingCollectors = activePostCollectors.values.filter {
            it.symbol == state.symbol && it.timeframe == state.timeframe
        }
        for (ev in matchingCollectors) {
            val pt = TrajectoryPoint(
                timestampMs = nowMs,
                barOpenTimeMs = state.barOpenTimeMs,
                isClosed = isClosed,
                price = nums["scanner.livePrice"] ?: state.card45.markPrice ?: 0.0,
                numericValues = nums.filterKeys { it in CORE_TRAJECTORY_KEYS }
            )
            val nextPost = ev.postTriggerPoints + pt
            val done = nextPost.size >= ev.targetPostPoints
            val updated = ev.copy(
                postTriggerPoints = nextPost,
                recordingStatus = if (done) RecordingStatus.COMPLETE else RecordingStatus.COLLECTING_POST
            )
            if (done) activePostCollectors.remove(ev.eventId) else activePostCollectors[ev.eventId] = updated
            scope.launch { store.upsertRuleEvent(updated) }
        }

        val running = _sessions.value.filter { it.status == HarvestSessionStatus.RUNNING }
        if (running.isNotEmpty()) {
            scope.launch {
                for (session in running) {
                    if (session.symbols.isNotEmpty() && state.symbol !in session.symbols) continue
                    if (session.timeframes.isNotEmpty() && state.timeframe !in session.timeframes) continue

                    when (session.mode) {
                        HarvestSessionMode.INDEPENDENT_HARVEST -> {
                            val lastMs = lastIndependentCaptureMs[session.sessionId + key] ?: 0L
                            if (nowMs - lastMs >= session.config.samplingIntervalMs) {
                                lastIndependentCaptureMs[session.sessionId + key] = nowMs
                                val obs = RecordedTelemetryEvent(
                                    eventId = "ih-${session.sessionId}-${state.barOpenTimeMs}-${nowMs / 1000L}",
                                    sessionId = session.sessionId,
                                    sourceType = ObservationSourceType.INDEPENDENT_HARVEST,
                                    symbol = state.symbol,
                                    timeframe = state.timeframe,
                                    triggerTimestampMs = nowMs,
                                    barOpenTimeMs = state.barOpenTimeMs,
                                    barCloseTimeMs = state.barOpenTimeMs + state.timeframe.durationMs - 1L,
                                    isClosed = isClosed,
                                    configTag = state.configTag,
                                    availability = avail,
                                    recordingStatus = RecordingStatus.COMPLETE,
                                    missingFields = missing,
                                    numericValues = nums,
                                    enumValues = enums,
                                    booleanValues = bools
                                )
                                store.upsertIndependentObs(obs)
                                val nextSess = session.copy(recordedCount = session.recordedCount + 1, updatedAtMs = nowMs)
                                store.upsertSession(nextSess)
                            }
                        }

                        HarvestSessionMode.CAPTURE_WHEN -> {
                            val rId = session.ruleId ?: continue
                            val rev = session.ruleRevision ?: continue
                            val ruleSnap = ruleStore.getRevision(rId, rev)?.rule ?: continue
                            val cdKey = "$rId|$key"
                            val cd = cooldownRemaining[cdKey] ?: 0
                            if (cd > 0) {
                                cooldownRemaining[cdKey] = cd - 1
                                continue
                            }
                            if (RuleValidator.evaluateRule(ruleSnap, frame, prior)) {
                                cooldownRemaining[cdKey] = maxOf(ruleSnap.cooldownScans, session.config.cooldownScans)
                                val prePts = prior.takeLast(session.config.preTriggerPoints).map { f ->
                                    TrajectoryPoint(
                                        timestampMs = f.timestampMs,
                                        barOpenTimeMs = state.barOpenTimeMs,
                                        isClosed = true,
                                        price = f.getNumeric("scanner.livePrice") ?: 0.0,
                                        numericValues = f.numericValues.filterKeys { it in CORE_TRAJECTORY_KEYS }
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
                                    triggerTimestampMs = nowMs,
                                    barOpenTimeMs = state.barOpenTimeMs,
                                    barCloseTimeMs = state.barOpenTimeMs + state.timeframe.durationMs - 1L,
                                    isClosed = isClosed,
                                    configTag = state.configTag,
                                    availability = avail,
                                    recordingStatus = if (targetPost > 0) RecordingStatus.COLLECTING_POST else RecordingStatus.COMPLETE,
                                    missingFields = missing,
                                    numericValues = nums,
                                    enumValues = enums,
                                    booleanValues = bools,
                                    preTriggerPoints = prePts,
                                    targetPostPoints = targetPost
                                )
                                if (targetPost > 0) activePostCollectors[ev.eventId] = ev
                                store.upsertRuleEvent(ev)
                                val nextSess = session.copy(recordedCount = session.recordedCount + 1, updatedAtMs = nowMs)
                                store.upsertSession(nextSess)
                                _lastNotice.value = "Rule triggered: '${ruleSnap.name}' (rev $rev) on ${state.symbol}"
                            }
                        }
                    }
                }
                refreshState()
            }
        }

        // Update bounded ring buffer AFTER evaluation so priorHistory never contains latest.
        synchronized(buf) {
            if (buf.size >= MAX_RING_SIZE) buf.removeFirst()
            buf.addLast(frame)
        }
    }

    suspend fun exportCsv(out: OutputStream): Int = store.exportEventsCsv(out)

    suspend fun exportJson(out: OutputStream): Int = store.exportEventsJson(out)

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

        // Append ONLY TSI & RIT (never RAVV — cosmetic/visual only).
        val ind = IndicatorTelemetryResolver.resolveAt(
            symbol = state.symbol,
            timeframe = state.timeframe,
            openTimeMs = state.barOpenTimeMs,
            tsiBar = tsiBar,
            ritBar = ritBar
        )
        nums.putAll(ind.numericValues)
        enums.putAll(ind.enumValues)
        bools.putAll(ind.booleanValues)

        val missing = ArrayList<String>()
        if (!state.card3.available) missing.add("Card 3 SMPE")
        if (!state.card6.available) missing.add("Card 6 OI Flow")
        if (!nums.containsKey("dmiatrl.tsi.tsi")) missing.add("TSI (OI unavailable/warmup)")
        if (!nums.containsKey("dmiatrl.rit.rawMovePct")) missing.add("RIT")

        val avail = when {
            nums.isEmpty() && enums.isEmpty() -> TelemetryAvailability.NO_DATA
            missing.isNotEmpty() -> TelemetryAvailability.PARTIAL
            else -> TelemetryAvailability.AVAILABLE
        }
        return PayloadBundle(nums, enums, bools, missing, avail)
    }

    companion object {
        private const val MAX_RING_SIZE = 30
        private val CORE_TRAJECTORY_KEYS = setOf(
            "scanner.structuralDirectionScore",
            "scanner.tacticalDirectionScore",
            "scanner.inventoryScore",
            "scanner.crowdingRiskScore",
            "scanner.tradeabilityScore",
            "scanner.ofDeltaPct",
            "scanner.oiDeltaPercent",
            "dmiatrl.tsi.tsi",
            "dmiatrl.rit.rawMovePct"
        )
    }
}
