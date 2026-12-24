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
import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.DataFreshness
import com.siam.dmiatrl.data.model.MarketSymbol
import com.siam.dmiatrl.data.model.MarketWindowState
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.data.network.BinanceFuturesApi
import com.siam.dmiatrl.data.pref.AppPreferences
import com.siam.dmiatrl.data.repository.MarketDataRepository
import com.siam.dmiatrl.indicator.IndicatorRegistry
import com.siam.dmiatrl.indicator.ravv.RavvAdxAnchoredVwap
import com.siam.dmiatrl.indicator.ravv.RavvBarOutput
import com.siam.dmiatrl.indicator.ravv.RavvSeriesResult
import com.siam.dmiatrl.indicator.ravv.RavvSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val ravvSettings: RavvSettings = RavvSettings()
)

private data class RavvComputeKey(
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

    private val prefs = AppPreferences(application)
    private val cache = SqliteCandleCache(application)
    private val api = BinanceFuturesApi()

    private val initialRavvSettings = prefs.getRavvSettings()
    val indicatorRegistry = IndicatorRegistry(
        initialIndicators = listOf(RavvAdxAnchoredVwap(initialRavvSettings))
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
            ravvSettings = initialRavvSettings
        )
    )
    val chromeState: StateFlow<ChartChromeState> = _chromeState.asStateFlow()

    init {
        val initial = _chromeState.value
        updateActiveMetadata(initial.selectedSymbol, availableSymbols.value)
        repository.selectMarket(initial.selectedSymbol, initial.selectedTimeframe)

        viewModelScope.launch {
            availableSymbols.collect { list ->
                updateActiveMetadata(_chromeState.value.selectedSymbol, list)
            }
        }

        // Recompute full chronological RAVV series ONLY when closed history, symbol/TF, or gaps change.
        // Never recalculates on crosshair moves, zoom/pan, or intra-bar forming ticks.
        viewModelScope.launch {
            windowState
                .map { w ->
                    RavvComputeKey(
                        symbol = w.symbol,
                        timeframe = w.timeframe,
                        closedCount = w.closedCandles.size,
                        firstOpenMs = w.closedCandles.firstOrNull()?.openTimeMs ?: -1L,
                        lastClosedOpenMs = w.closedCandles.lastOrNull()?.openTimeMs ?: -1L,
                        gapCount = w.gaps.size
                    )
                }
                .distinctUntilChanged()
                .collect {
                    recomputeRavvSeries(windowState.value, _chromeState.value.ravvSettings)
                }
        }

        // Keep an active CandleSelection synced and update provisional forming RAVV bar in O(1).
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

                val ravvSettings = _chromeState.value.ravvSettings
                val series = _ravvSeries.value
                val window = windowState.value
                if (ravvSettings.enabled && !tick.isClosed && series != null &&
                    series.symbol == window.symbol &&
                    series.timeframe == window.timeframe &&
                    series.finalizedState != null &&
                    tick.openTimeMs > series.finalizedState.lastOpenTimeMs
                ) {
                    val provisional = RavvAdxAnchoredVwap.computeProvisionalFormingBar(
                        finalizedState = series.finalizedState,
                        formingCandle = tick,
                        timeframe = window.timeframe,
                        rawSettings = ravvSettings
                    )
                    _ravvLiveBar.value = provisional
                }
            }
        }
    }

    private fun recomputeRavvSeries(window: MarketWindowState, settings: RavvSettings) {
        if (!settings.enabled || window.closedCandles.isEmpty() && window.formingCandle == null) {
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
            // Discard stale background compute if market or settings changed mid-flight.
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

    fun updateRavvSettings(settings: RavvSettings) {
        val clean = settings.validated()
        if (clean == _chromeState.value.ravvSettings) return
        prefs.saveRavvSettings(clean)
        indicatorRegistry.register(RavvAdxAnchoredVwap(clean))
        _chromeState.update { it.copy(ravvSettings = clean) }
        // Recalculate purely from cached window candles — zero REST/WS reload.
        recomputeRavvSeries(windowState.value, clean)
    }

    fun resetRavvSettings() {
        updateRavvSettings(RavvSettings(enabled = _chromeState.value.ravvSettings.enabled))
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
        prefs.setSelectedSymbol(clean)
        updateActiveMetadata(clean, availableSymbols.value)
        _crosshair.value = null
        _ravvLiveBar.value = null
        _chromeState.update {
            it.copy(
                selectedSymbol = clean,
                selection = null,
                pendingRangeStartMs = null,
                isInspectorExpanded = false,
                statusNotice = null
            )
        }
        repository.selectMarket(clean, _chromeState.value.selectedTimeframe)
    }

    fun selectTimeframe(timeframe: Timeframe) {
        if (timeframe == _chromeState.value.selectedTimeframe) return
        savedStateHandle[KEY_TIMEFRAME] = timeframe.apiValue
        prefs.setSelectedTimeframe(timeframe)
        _crosshair.value = null
        _ravvLiveBar.value = null
        _chromeState.update {
            it.copy(
                selectedTimeframe = timeframe,
                selection = null,
                pendingRangeStartMs = null,
                isInspectorExpanded = false,
                statusNotice = null
            )
        }
        repository.selectMarket(_chromeState.value.selectedSymbol, timeframe)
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
        _chromeState.update {
            it.copy(
                selection = null,
                pendingRangeStartMs = null,
                isInspectorExpanded = false,
                statusNotice = null
            )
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
        viewModelScope.launch {
            if (checkNetworkConnected()) {
                repository.refreshSymbols()
            }
        }
    }

    fun onHostStarted() {
        repository.resumeStream()
    }

    fun onHostStopped() {
        repository.pauseStream()
    }

    private fun checkNetworkConnected(): Boolean {
        val cm = getApplication<Application>().getSystemService(ConnectivityManager::class.java)
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    override fun onCleared() {
        repository.close()
        cache.close()
        super.onCleared()
    }

    companion object {
        private const val KEY_SYMBOL = "dmiatrl_symbol"
        private const val KEY_TIMEFRAME = "dmiatrl_timeframe"
        private const val KEY_DARK_THEME = "dmiatrl_dark_theme"
        private const val KEY_TOOL_MODE = "dmiatrl_tool_mode"
    }
}
