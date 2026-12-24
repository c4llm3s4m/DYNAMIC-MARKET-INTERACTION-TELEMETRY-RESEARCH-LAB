package com.siam.dmiatrl.data.repository

import com.siam.dmiatrl.data.cache.CandleCacheStore
import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.CandleWindowMerger
import com.siam.dmiatrl.data.model.ConnectionState
import com.siam.dmiatrl.data.model.DataFreshness
import com.siam.dmiatrl.data.model.MarketSymbol
import com.siam.dmiatrl.data.model.MarketWindowState
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.BinanceFuturesApi
import com.siam.dmiatrl.data.network.BinanceKlineWsClient
import com.siam.dmiatrl.data.network.RateLimitException
import com.siam.dmiatrl.data.pref.AppPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Coordinates cache-first historical OHLCV loading, left-edge pagination,
 * explicit gap backfill, live single-symbol WebSocket updates, and freshness reporting.
 */
class MarketDataRepository(
    private val api: BinanceFuturesApi,
    private val cache: CandleCacheStore,
    private val prefs: AppPreferences,
    private val isNetworkAvailable: () -> Boolean,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    companion object {
        const val INITIAL_FETCH_LIMIT = 500
        const val PAGINATION_FETCH_LIMIT = 500
        const val MAX_MEMORY_CLOSED_BARS = CandleWindowMerger.DEFAULT_MAX_CLOSED_BARS
    }

    private val wsClient = BinanceKlineWsClient(scope = scope)

    private val _windowState = MutableStateFlow(MarketWindowState())
    val windowState: StateFlow<MarketWindowState> = _windowState.asStateFlow()

    private val _freshness = MutableStateFlow(DataFreshness())
    val freshness: StateFlow<DataFreshness> = _freshness.asStateFlow()

    private val _symbols = MutableStateFlow<List<MarketSymbol>>(MarketSymbol.SEED_METADATA)
    val symbols: StateFlow<List<MarketSymbol>> = _symbols.asStateFlow()

    private val _liveTick = MutableStateFlow<Candle?>(null)
    val liveTick: StateFlow<Candle?> = _liveTick.asStateFlow()

    private var activeLoadJob: Job? = null
    private var paginationJob: Job? = null
    private var currentSymbol: String = ""
    private var currentTimeframe: Timeframe = Timeframe.DEFAULT

    init {
        scope.launch {
            val (cached, isFresh) = prefs.loadCachedSymbols()
            if (cached.isNotEmpty()) {
                _symbols.value = cached
            }
            if (!isFresh && isNetworkAvailable()) {
                refreshSymbols()
            }
        }

        scope.launch {
            wsClient.klineFlow.collect { event ->
                if (!event.symbol.equals(currentSymbol, ignoreCase = true)) return@collect
                if (event.interval != currentTimeframe.apiValue) return@collect

                val incoming = event.candle
                val wasClosed = incoming.isClosed
                _windowState.update { current ->
                    if (current.symbol != event.symbol || current.timeframe != currentTimeframe) {
                        current
                    } else {
                        CandleWindowMerger.applyLiveUpdate(current, incoming, MAX_MEMORY_CLOSED_BARS)
                    }
                }
                _liveTick.value = incoming
                _freshness.update {
                    it.copy(
                        connectionState = ConnectionState.LIVE,
                        lastUpdateMs = System.currentTimeMillis(),
                        errorMessage = null
                    )
                }

                if (wasClosed) {
                    scope.launch {
                        cache.upsertClosedCandles(event.symbol, currentTimeframe, listOf(incoming))
                    }
                }
            }
        }

        scope.launch {
            wsClient.connectionState.collect { wsState ->
                _freshness.update { current ->
                    val next = if (!isNetworkAvailable() && wsState != ConnectionState.LIVE) {
                        ConnectionState.OFFLINE
                    } else if (current.connectionState == ConnectionState.RATE_LIMITED) {
                        current.connectionState
                    } else {
                        wsState
                    }
                    current.copy(connectionState = next)
                }
            }
        }

        scope.launch {
            wsClient.reconnectedSignal.collect {
                val sym = currentSymbol
                val tf = currentTimeframe
                if (sym.isNotEmpty()) {
                    syncLatestFromRest(sym, tf)
                }
            }
        }

        scope.launch {
            api.rateLimiter.snapshot.collect { rl ->
                _freshness.update {
                    it.copy(usedWeight1m = rl.usedWeight1m, rateLimit1m = rl.limit1m)
                }
            }
        }
    }

    fun selectMarket(symbol: String, timeframe: Timeframe, forceReload: Boolean = false) {
        val cleanSym = symbol.trim().uppercase()
        if (!forceReload && cleanSym == currentSymbol && timeframe == currentTimeframe &&
            _windowState.value.closedCandles.isNotEmpty()
        ) {
            wsClient.subscribe(cleanSym, timeframe)
            return
        }

        currentSymbol = cleanSym
        currentTimeframe = timeframe
        activeLoadJob?.cancel()
        paginationJob?.cancel()
        _liveTick.value = null

        _windowState.value = MarketWindowState(
            symbol = cleanSym,
            timeframe = timeframe,
            isLoadingInitial = true,
            hasMoreHistory = true,
            revision = _windowState.value.revision + 1L
        )
        _freshness.update {
            it.copy(
                connectionState = if (isNetworkAvailable()) ConnectionState.SYNCING else ConnectionState.OFFLINE,
                errorMessage = null,
                hasCachedFallback = false
            )
        }

        activeLoadJob = scope.launch {
            // 1. Serve cached closed candles immediately for instant startup / switching
            val cached = cache.loadLatest(cleanSym, timeframe, INITIAL_FETCH_LIMIT)
            if (cleanSym != currentSymbol || timeframe != currentTimeframe) return@launch

            if (cached.isNotEmpty()) {
                val merged = CandleWindowMerger.merge(
                    existingClosed = emptyList(),
                    existingForming = null,
                    incoming = cached,
                    timeframe = timeframe,
                    maxClosedBars = MAX_MEMORY_CLOSED_BARS
                )
                _windowState.update { state ->
                    if (state.symbol != cleanSym || state.timeframe != timeframe) state
                    else state.copy(
                        closedCandles = merged.closedCandles,
                        formingCandle = merged.formingCandle,
                        gaps = merged.gaps,
                        isLoadingInitial = isNetworkAvailable(),
                        revision = state.revision + 1L
                    )
                }
                _freshness.update { it.copy(hasCachedFallback = true) }
            }

            // 2. If offline, keep cached view and clearly report offline state
            if (!isNetworkAvailable()) {
                _windowState.update { it.copy(isLoadingInitial = false) }
                _freshness.update {
                    it.copy(
                        connectionState = ConnectionState.OFFLINE,
                        errorMessage = if (cached.isEmpty()) "Offline — no cached candles" else "Offline — showing cached data",
                        hasCachedFallback = cached.isNotEmpty()
                    )
                }
                return@launch
            }

            // 3. Subscribe live WebSocket immediately alongside REST sync
            wsClient.subscribe(cleanSym, timeframe)

            // 4. Sync latest candles from REST and persist closed bars
            syncLatestFromRest(cleanSym, timeframe)
        }
    }

    private suspend fun syncLatestFromRest(symbol: String, timeframe: Timeframe) {
        try {
            val remote = api.fetchKlines(
                symbol = symbol,
                timeframe = timeframe,
                limit = INITIAL_FETCH_LIMIT
            )
            if (symbol != currentSymbol || timeframe != currentTimeframe) return

            val closedToCache = remote.filter { it.isClosed }
            if (closedToCache.isNotEmpty()) {
                cache.upsertClosedCandles(symbol, timeframe, closedToCache)
                cache.pruneExcess(symbol, timeframe)
            }

            _windowState.update { current ->
                if (current.symbol != symbol || current.timeframe != timeframe) return@update current
                val merged = CandleWindowMerger.merge(
                    existingClosed = current.closedCandles,
                    existingForming = current.formingCandle,
                    incoming = remote,
                    timeframe = timeframe,
                    maxClosedBars = MAX_MEMORY_CLOSED_BARS,
                    keepNewestOnTrim = true
                )
                current.copy(
                    closedCandles = merged.closedCandles,
                    formingCandle = merged.formingCandle,
                    gaps = merged.gaps,
                    hasMoreHistory = remote.size >= 100,
                    isLoadingInitial = false,
                    revision = current.revision + 1L
                )
            }

            _liveTick.value = _windowState.value.latestCandle
            _freshness.update {
                it.copy(
                    connectionState = if (wsClient.connectionState.value == ConnectionState.LIVE) {
                        ConnectionState.LIVE
                    } else {
                        wsClient.connectionState.value
                    },
                    lastUpdateMs = System.currentTimeMillis(),
                    errorMessage = null
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (rle: RateLimitException) {
            _windowState.update { it.copy(isLoadingInitial = false) }
            _freshness.update {
                it.copy(
                    connectionState = ConnectionState.RATE_LIMITED,
                    errorMessage = rle.message
                )
            }
        } catch (e: IOException) {
            _windowState.update { it.copy(isLoadingInitial = false) }
            _freshness.update {
                it.copy(
                    connectionState = if (isNetworkAvailable()) ConnectionState.ERROR else ConnectionState.OFFLINE,
                    errorMessage = e.message ?: "Network error"
                )
            }
        }
    }

    /**
     * Loads older candles prior to the oldest currently visible bar.
     * Checks local SQLite cache first, then falls back to Binance REST pagination.
     */
    fun loadOlderHistory() {
        val snapshot = _windowState.value
        if (snapshot.isLoadingInitial || snapshot.isLoadingOlder || !snapshot.hasMoreHistory) return
        if (snapshot.closedCandles.size >= MAX_MEMORY_CLOSED_BARS) return
        val oldest = snapshot.closedCandles.firstOrNull() ?: return
        val sym = snapshot.symbol
        val tf = snapshot.timeframe

        paginationJob?.cancel()
        paginationJob = scope.launch {
            _windowState.update {
                if (it.symbol == sym && it.timeframe == tf) it.copy(isLoadingOlder = true) else it
            }
            try {
                // Step 1: check local cache strictly before oldest openTime
                val fromCache = cache.loadBefore(sym, tf, oldest.openTimeMs, PAGINATION_FETCH_LIMIT)
                if (sym != currentSymbol || tf != currentTimeframe) return@launch

                val loaded = if (fromCache.size >= 100 || !isNetworkAvailable()) {
                    fromCache
                } else {
                    val remote = api.fetchKlines(
                        symbol = sym,
                        timeframe = tf,
                        limit = PAGINATION_FETCH_LIMIT,
                        endTimeMs = oldest.openTimeMs - 1L
                    )
                    if (sym != currentSymbol || tf != currentTimeframe) return@launch
                    val closedRemote = remote.filter { it.isClosed }
                    if (closedRemote.isNotEmpty()) {
                        cache.upsertClosedCandles(sym, tf, closedRemote)
                        cache.pruneExcess(sym, tf)
                    }
                    fromCache + closedRemote
                }

                _windowState.update { current ->
                    if (current.symbol != sym || current.timeframe != tf) return@update current
                    if (loaded.isEmpty()) {
                        current.copy(
                            isLoadingOlder = false,
                            hasMoreHistory = if (isNetworkAvailable()) false else current.hasMoreHistory
                        )
                    } else {
                        val merged = CandleWindowMerger.merge(
                            existingClosed = current.closedCandles,
                            existingForming = current.formingCandle,
                            incoming = loaded,
                            timeframe = tf,
                            maxClosedBars = MAX_MEMORY_CLOSED_BARS,
                            keepNewestOnTrim = true
                        )
                        current.copy(
                            closedCandles = merged.closedCandles,
                            formingCandle = merged.formingCandle,
                            gaps = merged.gaps,
                            isLoadingOlder = false,
                            hasMoreHistory = loaded.size >= 50 && merged.closedCandles.size < MAX_MEMORY_CLOSED_BARS,
                            revision = current.revision + 1L
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (rle: RateLimitException) {
                _windowState.update { it.copy(isLoadingOlder = false) }
                _freshness.update {
                    it.copy(connectionState = ConnectionState.RATE_LIMITED, errorMessage = rle.message)
                }
            } catch (e: IOException) {
                _windowState.update { it.copy(isLoadingOlder = false) }
                _freshness.update {
                    it.copy(
                        connectionState = if (isNetworkAvailable()) ConnectionState.ERROR else ConnectionState.OFFLINE,
                        errorMessage = e.message ?: "Failed to load older candles"
                    )
                }
            }
        }
    }

    suspend fun refreshSymbols() {
        runCatching { api.fetchPerpetualSymbols() }.onSuccess { list ->
            if (list.isNotEmpty()) {
                _symbols.value = list
                prefs.saveCachedSymbols(list)
            }
        }
    }

    fun refresh() {
        if (currentSymbol.isNotEmpty()) {
            selectMarket(currentSymbol, currentTimeframe, forceReload = true)
        }
    }

    fun pauseStream() {
        wsClient.disconnect()
    }

    fun resumeStream() {
        if (currentSymbol.isNotEmpty() && isNetworkAvailable()) {
            wsClient.subscribe(currentSymbol, currentTimeframe)
        }
    }

    fun close() {
        wsClient.disconnect()
        scope.cancel()
    }
}
