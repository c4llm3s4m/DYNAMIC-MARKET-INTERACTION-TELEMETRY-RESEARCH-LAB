package com.siam.dmiatrl.chart.bridge

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.siam.dmiatrl.chart.selection.ChartSelection
import com.siam.dmiatrl.chart.selection.ChartToolMode
import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.MarketWindowState
import com.siam.dmiatrl.indicator.ravv.RavvBarOutput
import com.siam.dmiatrl.indicator.ravv.RavvOverlayRenderer
import com.siam.dmiatrl.indicator.ravv.RavvSeriesResult
import com.siam.dmiatrl.indicator.rit.RawIntensityBarOutput
import com.siam.dmiatrl.indicator.rit.RawIntensityOverlayRenderer
import com.siam.dmiatrl.indicator.rit.RawIntensitySeriesResult
import com.siam.dmiatrl.indicator.rit.RawIntensitySettings
import com.siam.dmiatrl.indicator.tsi.TsiBarOutput
import com.siam.dmiatrl.indicator.tsi.TsiOverlayRenderer
import com.siam.dmiatrl.indicator.tsi.TsiSeriesResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale

@Serializable
data class CrosshairReadout(
    val timeSec: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val isClosed: Boolean
)

class ChartScrollController {
    internal var scrollAction: (() -> Unit)? = null

    fun scrollToLatest() {
        scrollAction?.invoke()
    }
}

private val bridgeJson = Json { ignoreUnknownKeys = true }

/**
 * Jetpack Compose wrapper hosting the locally bundled Apache-2.0
 * TradingView Lightweight Charts v5 standalone JS engine inside a WebView.
 *
 * Uses `setData()` strictly for initial load / switches / prepends, and
 * incremental `updateCandle()` for live ticks to guarantee lag-free rendering.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LightweightChartView(
    windowState: MarketWindowState,
    liveTick: Candle?,
    ravvSeries: RavvSeriesResult?,
    ravvLiveBar: RavvBarOutput?,
    ravvEnabled: Boolean,
    ravvShowLabels: Boolean,
    tsiSeries: TsiSeriesResult?,
    tsiLiveBar: TsiBarOutput?,
    tsiEnabled: Boolean,
    tsiCollapsed: Boolean,
    ritSeries: RawIntensitySeriesResult?,
    ritLiveBar: RawIntensityBarOutput?,
    ritSettings: RawIntensitySettings,
    pricePrecision: Int,
    tickSize: Double,
    isDarkTheme: Boolean,
    toolMode: ChartToolMode,
    selection: ChartSelection?,
    scrollController: ChartScrollController,
    onCrosshairChanged: (CrosshairReadout?) -> Unit,
    onCandleTap: (Long) -> Unit,
    onPriceTap: (Double, Long?) -> Unit,
    onRangeAnchorSet: (Long, Double) -> Unit,
    onRangeComplete: (Long, Long, Double, Double) -> Unit,
    onSelectionRejected: (String) -> Unit,
    onRequestOlderHistory: () -> Unit,
    onScrolledAwayChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var isChartReady by remember { mutableStateOf(false) }

    var lastRenderedSeriesKey by remember { mutableStateOf("") }
    var lastRenderedFirstOpenMs by remember { mutableStateOf(-1L) }
    var lastRenderedClosedCount by remember { mutableStateOf(0) }
    var lastRenderedGapCount by remember { mutableStateOf(0) }
    var lastLiveUpdateKey by remember { mutableStateOf("") }
    var lastRavvLiveKey by remember { mutableStateOf("") }
    var lastTsiLiveKey by remember { mutableStateOf("") }
    var lastRitLiveKey by remember { mutableStateOf("") }

    val currentOnCrosshair by rememberUpdatedState(onCrosshairChanged)
    val currentOnCandleTap by rememberUpdatedState(onCandleTap)
    val currentOnPriceTap by rememberUpdatedState(onPriceTap)
    val currentOnRangeAnchor by rememberUpdatedState(onRangeAnchorSet)
    val currentOnRangeComplete by rememberUpdatedState(onRangeComplete)
    val currentOnRejected by rememberUpdatedState(onSelectionRejected)
    val currentOnOlder by rememberUpdatedState(onRequestOlderHistory)
    val currentOnScrolledAway by rememberUpdatedState(onScrolledAwayChanged)

    DisposableEffect(scrollController) {
        scrollController.scrollAction = {
            webViewRef?.evaluateJavascript("window.dmiatrl && window.dmiatrl.scrollToLatest();", null)
        }
        onDispose {
            scrollController.scrollAction = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { wv ->
                wv.evaluateJavascript("window.dmiatrl && window.dmiatrl.dispose();", null)
                wv.removeJavascriptInterface("AndroidBridge")
                wv.destroy()
            }
            webViewRef = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(if (isDarkTheme) Color.parseColor("#0D1117") else Color.WHITE)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = false
                    allowFileAccess = true
                    allowContentAccess = false
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    setSupportZoom(false)
                    builtInZoomControls = false
                    displayZoomControls = false
                }
                isHorizontalScrollBarEnabled = false
                isVerticalScrollBarEnabled = false
                overScrollMode = WebView.OVER_SCROLL_NEVER
                webChromeClient = WebChromeClient()
                webViewClient = WebViewClient()

                addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun onChartReady() {
                            mainHandler.post { isChartReady = true }
                        }

                        @JavascriptInterface
                        fun onCrosshair(payload: String) {
                            val parsed = if (payload.isBlank()) {
                                null
                            } else {
                                runCatching { bridgeJson.decodeFromString<CrosshairReadout>(payload) }.getOrNull()
                            }
                            mainHandler.post { currentOnCrosshair(parsed) }
                        }

                        @JavascriptInterface
                        fun onCandleTap(timeSec: Double) {
                            if (timeSec.isFinite() && timeSec > 0) {
                                mainHandler.post { currentOnCandleTap(timeSec.toLong() * 1000L) }
                            }
                        }

                        @JavascriptInterface
                        fun onPriceTap(price: Double, timeSec: Double) {
                            val refMs = if (timeSec.isFinite() && timeSec > 0) timeSec.toLong() * 1000L else null
                            mainHandler.post { currentOnPriceTap(price, refMs) }
                        }

                        @JavascriptInterface
                        fun onRangeAnchorSet(timeSec: Double, price: Double) {
                            if (timeSec.isFinite() && timeSec > 0 && price.isFinite() && price > 0) {
                                mainHandler.post { currentOnRangeAnchor(timeSec.toLong() * 1000L, price) }
                            }
                        }

                        @JavascriptInterface
                        fun onRangeComplete(startSec: Double, endSec: Double, startPrice: Double, endPrice: Double) {
                            if (startSec.isFinite() && endSec.isFinite() && startSec > 0 && endSec > 0) {
                                mainHandler.post {
                                    currentOnRangeComplete(
                                        startSec.toLong() * 1000L,
                                        endSec.toLong() * 1000L,
                                        startPrice,
                                        endPrice
                                    )
                                }
                            }
                        }

                        @JavascriptInterface
                        fun onSelectionRejected(reason: String) {
                            mainHandler.post { currentOnRejected(reason) }
                        }

                        @JavascriptInterface
                        fun onRequestOlderHistory() {
                            mainHandler.post { currentOnOlder() }
                        }

                        @JavascriptInterface
                        fun onScrolledAwayChanged(away: Boolean) {
                            mainHandler.post { currentOnScrolledAway(away) }
                        }
                    },
                    "AndroidBridge"
                )

                loadUrl("file:///android_asset/chart/index.html")
                webViewRef = this
            }
        }
    )

    // Theme sync
    LaunchedEffect(isChartReady, isDarkTheme) {
        if (!isChartReady) return@LaunchedEffect
        webViewRef?.setBackgroundColor(if (isDarkTheme) Color.parseColor("#0D1117") else Color.WHITE)
        webViewRef?.evaluateJavascript("window.dmiatrl.setTheme($isDarkTheme);", null)
    }

    // Tool mode sync
    LaunchedEffect(isChartReady, toolMode) {
        if (!isChartReady) return@LaunchedEffect
        webViewRef?.evaluateJavascript("window.dmiatrl.setToolMode('${toolMode.name}');", null)
    }

    // Price precision / tick size sync
    LaunchedEffect(isChartReady, pricePrecision, tickSize) {
        if (!isChartReady) return@LaunchedEffect
        val safeTick = if (tickSize.isFinite() && tickSize > 0.0) tickSize else 0.01
        val tickStr = String.format(Locale.US, "%.8f", safeTick).trimEnd('0').trimEnd('.')
        webViewRef?.evaluateJavascript(
            "window.dmiatrl.setPriceFormat($pricePrecision, $tickStr);",
            null
        )
    }

    // Full series load / prepend sync (runs only when series changes, closes grow, or history prepends)
    LaunchedEffect(
        isChartReady,
        windowState.symbol,
        windowState.timeframe,
        windowState.closedCandles.size,
        windowState.closedCandles.firstOrNull()?.openTimeMs,
        windowState.gaps.size
    ) {
        if (!isChartReady) return@LaunchedEffect
        val wv = webViewRef ?: return@LaunchedEffect
        val seriesKey = "${windowState.symbol}_${windowState.timeframe.apiValue}"
        val candles = windowState.allCandlesAscending()
        if (candles.isEmpty()) {
            if (seriesKey != lastRenderedSeriesKey) {
                wv.evaluateJavascript("window.dmiatrl.setCandles('$seriesKey', [], [], false);", null)
                lastRenderedSeriesKey = seriesKey
                lastRenderedFirstOpenMs = -1L
                lastRenderedClosedCount = 0
                lastRenderedGapCount = 0
            }
            return@LaunchedEffect
        }

        val firstMs = windowState.closedCandles.firstOrNull()?.openTimeMs ?: candles.first().openTimeMs
        val isNewSeries = seriesKey != lastRenderedSeriesKey
        val closedCountChanged = windowState.closedCandles.size != lastRenderedClosedCount
        val prependedOlder = firstMs != lastRenderedFirstOpenMs
        val gapsChanged = windowState.gaps.size != lastRenderedGapCount

        // Skip full redraw when only the forming bar ticked — handled incrementally below
        if (!isNewSeries && !closedCountChanged && !prependedOlder && !gapsChanged) {
            return@LaunchedEffect
        }

        val barsJson = buildBarsJsonArray(candles)
        val gapsJson = windowState.gaps.joinToString(prefix = "[", postfix = "]", separator = ",") {
            (it.beforeOpenTimeMs / 1000L).toString()
        }
        val preserveViewport = !isNewSeries
        wv.evaluateJavascript(
            "window.dmiatrl.setCandles('$seriesKey', $barsJson, $gapsJson, $preserveViewport);",
            null
        )
        lastRenderedSeriesKey = seriesKey
        lastRenderedFirstOpenMs = firstMs
        lastRenderedClosedCount = windowState.closedCandles.size
        lastRenderedGapCount = windowState.gaps.size
    }

    // Incremental O(1) live forming-candle update (zero full-array redraws!)
    LaunchedEffect(isChartReady, liveTick) {
        if (!isChartReady || liveTick == null || !liveTick.isValid()) return@LaunchedEffect
        val key = "${liveTick.openTimeMs}_${liveTick.close}_${liveTick.high}_${liveTick.low}_${liveTick.volume}_${liveTick.isClosed}"
        if (key == lastLiveUpdateKey) return@LaunchedEffect
        lastLiveUpdateKey = key
        val barJson = formatBarJson(liveTick)
        webViewRef?.evaluateJavascript("window.dmiatrl.updateCandle($barJson);", null)
    }

    // RAVV V1.2 theme style sync (switches VWAP white/dark-slate on theme toggle)
    LaunchedEffect(isChartReady, isDarkTheme) {
        if (!isChartReady) return@LaunchedEffect
        val styleJson = RavvOverlayRenderer.toStyleConfigJson(isDarkTheme)
        webViewRef?.evaluateJavascript("window.dmiatrl.setRavvStyle($styleJson);", null)
    }

    // RAVV V1.2 full series sync (runs only on closed history, settings, or enable changes)
    val matchingRavvSeries = ravvSeries?.takeIf {
        it.symbol == windowState.symbol && it.timeframe == windowState.timeframe
    }
    LaunchedEffect(isChartReady, windowState.symbol, windowState.timeframe, matchingRavvSeries, ravvEnabled, ravvShowLabels) {
        if (!isChartReady) return@LaunchedEffect
        val payload = RavvOverlayRenderer.toSeriesPayloadJson(
            enabled = ravvEnabled,
            showLabels = ravvShowLabels,
            bars = matchingRavvSeries?.bars.orEmpty()
        )
        webViewRef?.evaluateJavascript("window.dmiatrl.setRavvData($payload);", null)
        lastRavvLiveKey = ""
    }

    // RAVV V1.2 incremental O(1) forming-bar update
    LaunchedEffect(isChartReady, ravvEnabled, ravvLiveBar, matchingRavvSeries) {
        if (!isChartReady || !ravvEnabled || ravvLiveBar == null || matchingRavvSeries == null) return@LaunchedEffect
        val key = "${ravvLiveBar.openTimeMs}_${ravvLiveBar.adx}_${ravvLiveBar.vwap}_${ravvLiveBar.upper3}_${ravvLiveBar.lower3}_${ravvLiveBar.candleColor}_${ravvLiveBar.label}"
        if (key == lastRavvLiveKey) return@LaunchedEffect
        lastRavvLiveKey = key
        val barPayload = RavvOverlayRenderer.toSingleBarPayloadJson(ravvLiveBar)
        webViewRef?.evaluateJavascript("window.dmiatrl.updateRavvBar($barPayload);", null)
    }

    // TSI sub-pane full series sync (guarded strictly to active symbol & timeframe)
    val matchingTsiSeries = tsiSeries?.takeIf {
        it.symbol == windowState.symbol && it.timeframe == windowState.timeframe
    }
    LaunchedEffect(
        isChartReady,
        windowState.symbol,
        windowState.timeframe,
        matchingTsiSeries,
        tsiEnabled,
        tsiCollapsed
    ) {
        if (!isChartReady) return@LaunchedEffect
        val payload = TsiOverlayRenderer.toSeriesPayloadJson(
            enabled = tsiEnabled,
            collapsed = tsiCollapsed,
            bars = matchingTsiSeries?.bars.orEmpty(),
            oiStatusLabel = matchingTsiSeries?.oiStatus?.label ?: "OI unavailable",
            oiMessage = matchingTsiSeries?.oiStatusMessage
        )
        webViewRef?.evaluateJavascript("window.dmiatrl.setTsiData($payload);", null)
        lastTsiLiveKey = ""
    }

    // TSI O(1) provisional forming-bar update
    LaunchedEffect(isChartReady, tsiEnabled, tsiCollapsed, tsiLiveBar, matchingTsiSeries) {
        if (!isChartReady || !tsiEnabled || tsiCollapsed || tsiLiveBar == null || matchingTsiSeries == null) {
            return@LaunchedEffect
        }
        val key = "${tsiLiveBar.openTimeMs}_${tsiLiveBar.tsi}_${tsiLiveBar.rawMovePct}_${tsiLiveBar.rawIntensityYardstick}_${tsiLiveBar.volScaleFactor}"
        if (key == lastTsiLiveKey) return@LaunchedEffect
        lastTsiLiveKey = key
        val barPayload = TsiOverlayRenderer.toSingleBarPayloadJson(tsiLiveBar)
        webViewRef?.evaluateJavascript("window.dmiatrl.updateTsiBar($barPayload);", null)
    }

    // Raw Intensity Tracker (VALT Style) sub-pane full series sync
    val matchingRitSeries = ritSeries?.takeIf {
        it.symbol == windowState.symbol && it.timeframe == windowState.timeframe
    }
    LaunchedEffect(
        isChartReady,
        windowState.symbol,
        windowState.timeframe,
        matchingRitSeries,
        ritSettings
    ) {
        if (!isChartReady) return@LaunchedEffect
        val payload = RawIntensityOverlayRenderer.toSeriesPayloadJson(
            enabled = ritSettings.enabled,
            collapsed = ritSettings.collapsed,
            settings = ritSettings,
            bars = matchingRitSeries?.bars.orEmpty()
        )
        webViewRef?.evaluateJavascript("window.dmiatrl.setRitData($payload);", null)
        lastRitLiveKey = ""
    }

    // Raw Intensity Tracker O(1) provisional forming-bar update
    LaunchedEffect(isChartReady, ritSettings.enabled, ritSettings.collapsed, ritLiveBar, matchingRitSeries) {
        if (!isChartReady || !ritSettings.enabled || ritSettings.collapsed || ritLiveBar == null || matchingRitSeries == null) {
            return@LaunchedEffect
        }
        val key = "${ritLiveBar.openTimeMs}_${ritLiveBar.rawMovePct}_${ritLiveBar.yardstickSma}_${ritLiveBar.isSpike}_${ritLiveBar.isDrop}_${ritLiveBar.isRising}"
        if (key == lastRitLiveKey) return@LaunchedEffect
        lastRitLiveKey = key
        val barPayload = RawIntensityOverlayRenderer.toSingleBarPayloadJson(ritLiveBar)
        webViewRef?.evaluateJavascript("window.dmiatrl.updateRitBar($barPayload);", null)
    }

    // Active selection overlay sync
    LaunchedEffect(isChartReady, selection) {
        if (!isChartReady) return@LaunchedEffect
        val payload = when (selection) {
            null -> "null"
            is ChartSelection.CandleSelection ->
                "{\"type\":\"CANDLE\",\"timeSec\":${selection.openTimeMs / 1000L}}"
            is ChartSelection.PriceSelection ->
                "{\"type\":\"PRICE\",\"price\":${selection.price}}"
            is ChartSelection.RangeSelection -> {
                val sp = selection.startPrice?.let { "$it" } ?: "null"
                val ep = selection.endPrice?.let { "$it" } ?: "null"
                "{\"type\":\"RANGE\",\"startSec\":${selection.startTimestampMs / 1000L},\"endSec\":${selection.endTimestampMs / 1000L},\"startPrice\":$sp,\"endPrice\":$ep}"
            }
        }
        webViewRef?.evaluateJavascript("window.dmiatrl.setSelection($payload);", null)
    }
}

private fun buildBarsJsonArray(candles: List<Candle>): String {
    val sb = StringBuilder(candles.size * 96)
    sb.append('[')
    for (i in candles.indices) {
        if (i > 0) sb.append(',')
        appendBarJson(sb, candles[i])
    }
    sb.append(']')
    return sb.toString()
}

private fun formatBarJson(candle: Candle): String = buildString(112) {
    appendBarJson(this, candle)
}

private fun appendBarJson(sb: StringBuilder, c: Candle) {
    sb.append("{\"time\":").append(c.timeSeconds)
        .append(",\"open\":").append(c.open)
        .append(",\"high\":").append(c.high)
        .append(",\"low\":").append(c.low)
        .append(",\"close\":").append(c.close)
        .append(",\"volume\":").append(c.volume)
        .append(",\"isClosed\":").append(c.isClosed)
        .append('}')
}
