package com.siam.dmiatrl.data.network

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.MarketSymbol
import com.siam.dmiatrl.data.model.OiSample
import com.siam.dmiatrl.data.model.Timeframe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Public Binance USD-M Futures REST API client (`https://fapi.binance.com`).
 *
 * Uses [BinanceRateLimiter] to honor `X-MBX-USED-WEIGHT-1M` and HTTP 429/418 backoff.
 * Supports full historical pagination (up to 1500 candles per request).
 */
class BinanceFuturesApi(
    val rateLimiter: BinanceRateLimiter = BinanceRateLimiter(),
    private val baseUrl: String = DEFAULT_BASE_URL,
    okHttpClient: OkHttpClient? = null
) {
    companion object {
        const val DEFAULT_BASE_URL = "https://fapi.binance.com"
        const val MAX_KLINE_LIMIT = 1_500
        const val DEFAULT_PAGE_LIMIT = 500
    }

    private val client: OkHttpClient = okHttpClient ?: OkHttpClient.Builder()
        .addInterceptor(rateLimiter.interceptor)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun fetchPerpetualSymbols(): List<MarketSymbol> {
        val body = executeGet("$baseUrl/fapi/v1/exchangeInfo")
        val symbols = BinanceParsers.parseExchangeSymbols(body)
        if (symbols.isEmpty()) {
            throw IOException("Binance exchangeInfo returned no perpetual USDT symbols")
        }
        return symbols
    }

    /**
     * Fetches real OHLCV klines from Binance USD-M Futures.
     *
     * @param endTimeMs Inclusive upper bound on candle openTime (for loading older pages).
     * @param startTimeMs Inclusive lower bound on candle openTime (for gap backfill / sync).
     */
    suspend fun fetchKlines(
        symbol: String,
        timeframe: Timeframe,
        limit: Int = DEFAULT_PAGE_LIMIT,
        startTimeMs: Long? = null,
        endTimeMs: Long? = null
    ): List<Candle> {
        val safeSymbol = symbol.trim().uppercase()
        val safeLimit = limit.coerceIn(1, MAX_KLINE_LIMIT)
        val url = buildString {
            append(baseUrl)
            append("/fapi/v1/klines?symbol=")
            append(safeSymbol)
            append("&interval=")
            append(timeframe.apiValue)
            append("&limit=")
            append(safeLimit)
            if (startTimeMs != null && startTimeMs > 0L) {
                append("&startTime=")
                append(startTimeMs)
            }
            if (endTimeMs != null && endTimeMs > 0L) {
                append("&endTime=")
                append(endTimeMs)
            }
        }
        val body = executeGet(url)
        return BinanceParsers.parseRestKlines(body)
    }

    /**
     * Fetches historical Open Interest samples from `/futures/data/openInterestHist`.
     * Binance supports periods `5m`, `15m`, `30m`, `1h`, `2h`, `4h`, `6h`, `12h`, `1d`
     * with max limit 500 and ~30 days retention. Does NOT support `1m`.
     */
    suspend fun fetchOpenInterestHist(
        symbol: String,
        period: String,
        limit: Int = DEFAULT_PAGE_LIMIT,
        startTimeMs: Long? = null,
        endTimeMs: Long? = null
    ): List<OiSample> {
        val safeSymbol = symbol.trim().uppercase()
        val safeLimit = limit.coerceIn(1, 500)
        val url = buildString {
            append(baseUrl)
            append("/futures/data/openInterestHist?symbol=")
            append(safeSymbol)
            append("&period=")
            append(period)
            append("&limit=")
            append(safeLimit)
            if (startTimeMs != null && startTimeMs > 0L) {
                append("&startTime=")
                append(startTimeMs)
            }
            if (endTimeMs != null && endTimeMs > 0L) {
                append("&endTime=")
                append(endTimeMs)
            }
        }
        val body = executeGet(url)
        return BinanceParsers.parseOpenInterestHist(body, safeSymbol, period)
    }

    /**
     * Fetches the current live Open Interest snapshot (`openInterest` in base contracts).
     */
    suspend fun fetchLiveOpenInterest(symbol: String, period: String): OiSample? {
        val safeSymbol = symbol.trim().uppercase()
        val body = executeGet("$baseUrl/fapi/v1/openInterest?symbol=$safeSymbol")
        return BinanceParsers.parseLiveOpenInterest(body, safeSymbol, period)
    }

    suspend fun fetchPremiumIndex(symbol: String): PremiumIndexSample? {
        val safeSymbol = symbol.trim().uppercase()
        val body = executeGet("$baseUrl/fapi/v1/premiumIndex?symbol=$safeSymbol")
        return BinanceParsers.parsePremiumIndex(body, safeSymbol)
    }

    suspend fun fetchTopTraderPositionHist(symbol: String, period: String, limit: Int = 50): List<RatioSample> {
        val safeSymbol = symbol.trim().uppercase()
        val body = executeGet("$baseUrl/futures/data/topLongShortPositionRatio?symbol=$safeSymbol&period=$period&limit=${limit.coerceIn(1, 500)}")
        return BinanceParsers.parseRatioSeries(body)
    }

    suspend fun fetchGlobalLongShortHist(symbol: String, period: String, limit: Int = 50): List<RatioSample> {
        val safeSymbol = symbol.trim().uppercase()
        val body = executeGet("$baseUrl/futures/data/globalLongShortAccountRatio?symbol=$safeSymbol&period=$period&limit=${limit.coerceIn(1, 500)}")
        return BinanceParsers.parseRatioSeries(body)
    }

    suspend fun fetchTopAccountRatioLatest(symbol: String, period: String): Double? {
        val safeSymbol = symbol.trim().uppercase()
        val body = executeGet("$baseUrl/futures/data/topLongShortAccountRatio?symbol=$safeSymbol&period=$period&limit=1")
        return BinanceParsers.parseRatioSeries(body).lastOrNull()?.ratio
    }

    suspend fun fetchTakerBuySellRatioLatest(symbol: String, period: String): Double? {
        val safeSymbol = symbol.trim().uppercase()
        val body = executeGet("$baseUrl/futures/data/takerlongshortRatio?symbol=$safeSymbol&period=$period&limit=1")
        return BinanceParsers.parseTakerBuySellRatio(body)
    }

    /** Single weight-40 call returning 24h stats for all USD-M Futures symbols. */
    suspend fun fetch24hTickers(): List<Ticker24hSample> {
        val body = executeGet("$baseUrl/fapi/v1/ticker/24hr")
        return BinanceParsers.parse24hTickers(body)
    }

    private suspend fun executeGet(url: String): String {
        rateLimiter.awaitGate()
        return withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                val code = response.code
                val bodyStr = response.body?.string().orEmpty()
                if (code == 429 || code == 418) {
                    val retrySec = response.header("Retry-After")?.toLongOrNull() ?: 15L
                    throw RateLimitException(
                        httpCode = code,
                        retryAfterMs = retrySec * 1_000L,
                        message = "HTTP $code from Binance (retry in ${retrySec}s)"
                    )
                }
                if (!response.isSuccessful) {
                    throw IOException("Binance REST HTTP $code: ${bodyStr.take(180)}")
                }
                bodyStr
            }
        }
    }
}
