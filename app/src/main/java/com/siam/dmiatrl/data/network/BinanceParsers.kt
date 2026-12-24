package com.siam.dmiatrl.data.network

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.CandleWindowMerger
import com.siam.dmiatrl.data.model.MarketSymbol
import com.siam.dmiatrl.data.model.OiSample
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt

data class ParsedWsKline(
    val symbol: String,
    val interval: String,
    val eventTimeMs: Long,
    val candle: Candle
)

data class PremiumIndexSample(
    val symbol: String,
    val markPrice: Double,
    val indexPrice: Double,
    val lastFundingRate: Double,
    val nextFundingTimeMs: Long
)

data class RatioSample(
    val timestampMs: Long,
    val ratio: Double,
    val longAccount: Double,
    val shortAccount: Double
)

/**
 * Low-allocation parsers for Binance USD-M Futures REST and WebSocket payloads.
 * Hot-path WebSocket kline frames are decoded in a single pass with zero intermediate DOM trees.
 */
object BinanceParsers {

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    @Serializable
    private data class WsKlineCombinedEnvelope(
        val stream: String = "",
        val data: WsKlineEventDto? = null
    )

    @Serializable
    private data class WsKlineEventDto(
        @kotlinx.serialization.SerialName("e") val eventType: String = "",
        @kotlinx.serialization.SerialName("E") val eventTimeMs: Long = 0L,
        @kotlinx.serialization.SerialName("s") val symbol: String = "",
        @kotlinx.serialization.SerialName("k") val kline: WsKlineBodyDto? = null
    )

    @Serializable
    private data class WsKlineBodyDto(
        @kotlinx.serialization.SerialName("t") val openTimeMs: Long = 0L,
        @kotlinx.serialization.SerialName("T") val closeTimeMs: Long = 0L,
        @kotlinx.serialization.SerialName("s") val symbol: String = "",
        @kotlinx.serialization.SerialName("i") val interval: String = "",
        @kotlinx.serialization.SerialName("o") val open: String = "0",
        @kotlinx.serialization.SerialName("c") val close: String = "0",
        @kotlinx.serialization.SerialName("h") val high: String = "0",
        @kotlinx.serialization.SerialName("l") val low: String = "0",
        @kotlinx.serialization.SerialName("v") val volume: String = "0",
        @kotlinx.serialization.SerialName("q") val quoteVolume: String = "0",
        @kotlinx.serialization.SerialName("V") val takerBuyBaseVolume: String = "0",
        @kotlinx.serialization.SerialName("n") val trades: Long = 0L,
        @kotlinx.serialization.SerialName("x") val isClosed: Boolean = false
    )

    @Serializable
    private data class ExchangeInfoDto(
        val symbols: List<ExchangeSymbolDto> = emptyList()
    )

    @Serializable
    private data class ExchangeSymbolDto(
        val symbol: String = "",
        val baseAsset: String = "",
        val quoteAsset: String = "",
        val contractType: String = "",
        val status: String = "",
        val pricePrecision: Int = 2,
        val quantityPrecision: Int = 3,
        val filters: List<FilterDto> = emptyList()
    )

    @Serializable
    private data class FilterDto(
        val filterType: String = "",
        val tickSize: String? = null
    )

    /**
     * Parses Binance `/fapi/v1/klines` JSON array response.
     * Uses `referenceNowMs` to strictly separate closed candles from the forming bar.
     */
    fun parseRestKlines(
        body: String,
        referenceNowMs: Long = System.currentTimeMillis()
    ): List<Candle> {
        val root: JsonArray = runCatching { json.parseToJsonElement(body).jsonArray }
            .getOrNull() ?: return emptyList()
        val result = ArrayList<Candle>(root.size)
        for (elem in root) {
            val arr = runCatching { elem.jsonArray }.getOrNull() ?: continue
            if (arr.size < 9) continue
            val openTime = arr[0].jsonPrimitive.content.toLongOrNull() ?: continue
            val open = arr[1].jsonPrimitive.content.toDoubleOrNull() ?: continue
            val high = arr[2].jsonPrimitive.content.toDoubleOrNull() ?: continue
            val low = arr[3].jsonPrimitive.content.toDoubleOrNull() ?: continue
            val close = arr[4].jsonPrimitive.content.toDoubleOrNull() ?: continue
            val volume = arr[5].jsonPrimitive.content.toDoubleOrNull() ?: continue
            val closeTime = arr[6].jsonPrimitive.content.toLongOrNull() ?: continue
            val quoteVol = arr[7].jsonPrimitive.content.toDoubleOrNull() ?: 0.0
            val trades = arr[8].jsonPrimitive.content.toLongOrNull() ?: 0L
            val takerBuyBase = if (arr.size >= 10) arr[9].jsonPrimitive.content.toDoubleOrNull() ?: 0.0 else 0.0
            val isClosed = closeTime <= (referenceNowMs - CandleWindowMerger.CLOSE_SAFETY_BUFFER_MS)
            val candle = Candle(
                openTimeMs = openTime,
                closeTimeMs = closeTime,
                open = open,
                high = high,
                low = low,
                close = close,
                volume = volume,
                quoteVolume = quoteVol,
                trades = trades,
                isClosed = isClosed,
                takerBuyBaseVolume = takerBuyBase.coerceIn(0.0, volume.coerceAtLeast(0.0))
            )
            if (candle.isValid()) {
                result.add(candle)
            }
        }
        return result
    }

    /**
     * Single-pass parse for Binance WebSocket kline messages (both combined stream
     * envelope `{"stream":"...","data":{...}}` and direct event `{"e":"kline",...}`).
     */
    fun parseWsKlineFrame(raw: String): ParsedWsKline? {
        if (raw.isEmpty() || !raw.contains("\"k\"")) return null
        val dto: WsKlineEventDto = if (raw.contains("\"data\"")) {
            runCatching { json.decodeFromString<WsKlineCombinedEnvelope>(raw).data }
                .getOrNull() ?: return null
        } else {
            runCatching { json.decodeFromString<WsKlineEventDto>(raw) }
                .getOrNull() ?: return null
        }
        if (dto.eventType != "kline") return null
        val k = dto.kline ?: return null
        val sym = (k.symbol.ifEmpty { dto.symbol }).uppercase()
        if (sym.isEmpty() || k.openTimeMs <= 0L) return null
        val vol = k.volume.toDoubleOrNull() ?: return null
        val takerBuy = (k.takerBuyBaseVolume.toDoubleOrNull() ?: 0.0).coerceIn(0.0, vol.coerceAtLeast(0.0))
        val candle = Candle(
            openTimeMs = k.openTimeMs,
            closeTimeMs = k.closeTimeMs,
            open = k.open.toDoubleOrNull() ?: return null,
            high = k.high.toDoubleOrNull() ?: return null,
            low = k.low.toDoubleOrNull() ?: return null,
            close = k.close.toDoubleOrNull() ?: return null,
            volume = vol,
            quoteVolume = k.quoteVolume.toDoubleOrNull() ?: 0.0,
            trades = k.trades,
            isClosed = k.isClosed,
            takerBuyBaseVolume = takerBuy
        )
        if (!candle.isValid()) return null
        return ParsedWsKline(
            symbol = sym,
            interval = k.interval,
            eventTimeMs = dto.eventTimeMs,
            candle = candle
        )
    }

    fun isSubscribeAck(raw: String): Boolean =
        raw.contains("\"result\":null") && raw.contains("\"id\":")

    fun parseExchangeSymbols(body: String): List<MarketSymbol> {
        val dto = runCatching { json.decodeFromString<ExchangeInfoDto>(body) }
            .getOrNull() ?: return emptyList()
        return dto.symbols
            .asSequence()
            .filter {
                it.contractType == "PERPETUAL" &&
                    it.status == "TRADING" &&
                    it.quoteAsset == "USDT"
            }
            .map { s ->
                val rawTick = s.filters
                    .firstOrNull { it.filterType == "PRICE_FILTER" }
                    ?.tickSize
                    ?.toDoubleOrNull()
                    ?.takeIf { it > 0.0 && it.isFinite() }
                    ?: fallbackTickSize(s.pricePrecision)
                val derivedPrecision = precisionFromTickSize(rawTick, s.pricePrecision)
                MarketSymbol(
                    symbol = s.symbol.uppercase(),
                    baseAsset = s.baseAsset.uppercase(),
                    quoteAsset = s.quoteAsset.uppercase(),
                    contractType = s.contractType,
                    pricePrecision = derivedPrecision,
                    quantityPrecision = s.quantityPrecision,
                    tickSize = rawTick
                )
            }
            .sortedBy { it.symbol }
            .toList()
    }

    private fun fallbackTickSize(precision: Int): Double {
        var tick = 1.0
        repeat(precision.coerceIn(0, 8)) { tick /= 10.0 }
        return tick
    }

    @Serializable
    private data class OpenInterestHistDto(
        val symbol: String = "",
        val sumOpenInterest: String = "0",
        val sumOpenInterestValue: String = "0",
        val timestamp: Long = 0L
    )

    @Serializable
    private data class LiveOpenInterestDto(
        val symbol: String = "",
        val openInterest: String = "0",
        val time: Long = 0L
    )

    fun parseOpenInterestHist(body: String, fallbackSymbol: String, period: String): List<OiSample> {
        val dtos = runCatching { json.decodeFromString<List<OpenInterestHistDto>>(body) }
            .getOrNull() ?: return emptyList()
        return dtos.mapNotNull { dto ->
            val oi = dto.sumOpenInterest.toDoubleOrNull() ?: return@mapNotNull null
            val oiVal = dto.sumOpenInterestValue.toDoubleOrNull() ?: 0.0
            val sample = OiSample(
                symbol = dto.symbol.ifEmpty { fallbackSymbol }.uppercase(),
                periodApi = period,
                timestampMs = dto.timestamp,
                openInterestContracts = oi,
                openInterestValueUsd = oiVal,
                isLiveSnapshot = false,
                source = OiSample.BINANCE_OI_SOURCE
            )
            sample.takeIf { it.isValid() }
        }.sortedBy { it.timestampMs }
    }

    fun parseLiveOpenInterest(body: String, fallbackSymbol: String, period: String): OiSample? {
        val dto = runCatching { json.decodeFromString<LiveOpenInterestDto>(body) }
            .getOrNull() ?: return null
        val oi = dto.openInterest.toDoubleOrNull() ?: return null
        val sample = OiSample(
            symbol = dto.symbol.ifEmpty { fallbackSymbol }.uppercase(),
            periodApi = period,
            timestampMs = dto.time,
            openInterestContracts = oi,
            isLiveSnapshot = true,
            source = OiSample.BINANCE_LIVE_OI_SOURCE
        )
        return sample.takeIf { it.isValid() }
    }

    internal fun precisionFromTickSize(tickSize: Double, fallback: Int): Int {
        if (!tickSize.isFinite() || tickSize <= 0.0) return fallback.coerceIn(0, 8)
        val p = (-log10(tickSize)).roundToInt()
        return if (abs(p) <= 8) p.coerceIn(0, 8) else fallback.coerceIn(0, 8)
    }

    fun parsePremiumIndex(body: String, fallbackSymbol: String): PremiumIndexSample? {
        val obj = runCatching { json.parseToJsonElement(body) as? kotlinx.serialization.json.JsonObject }
            .getOrNull() ?: return null
        val mark = obj["markPrice"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return null
        val index = obj["indexPrice"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.0
        val fund = obj["lastFundingRate"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.0
        val nextFund = obj["nextFundingTime"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
        val sym = obj["symbol"]?.jsonPrimitive?.content?.uppercase() ?: fallbackSymbol.uppercase()
        return PremiumIndexSample(sym, mark, index, fund, nextFund)
    }

    fun parseRatioSeries(body: String): List<RatioSample> {
        val arr = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull() ?: return emptyList()
        val out = ArrayList<RatioSample>(arr.size)
        for (elem in arr) {
            val obj = elem as? kotlinx.serialization.json.JsonObject ?: continue
            val ts = obj["timestamp"]?.jsonPrimitive?.content?.toLongOrNull() ?: continue
            val ratio = obj["longShortRatio"]?.jsonPrimitive?.content?.toDoubleOrNull()
                ?.takeIf { it.isFinite() } ?: continue
            // topLongShortAccountRatio uses longAccount/shortAccount;
            // topLongShortPositionRatio uses longPosition/shortPosition.
            // Never silently coerce missing ratios to 0.5.
            val longAcc = (obj["longAccount"]?.jsonPrimitive?.content
                ?: obj["longPosition"]?.jsonPrimitive?.content)
                ?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: continue
            val shortAcc = (obj["shortAccount"]?.jsonPrimitive?.content
                ?: obj["shortPosition"]?.jsonPrimitive?.content)
                ?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: continue
            out.add(RatioSample(ts, ratio, longAcc, shortAcc))
        }
        return out.sortedBy { it.timestampMs }
    }

    fun parseTakerBuySellRatio(body: String): Double? {
        val arr = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull() ?: return null
        val lastObj = arr.lastOrNull() as? kotlinx.serialization.json.JsonObject ?: return null
        return lastObj["buySellRatio"]?.jsonPrimitive?.content?.toDoubleOrNull()
    }

    /**
     * Parses `GET /fapi/v1/ticker/24hr` (weight 40, fetched once per scan cycle).
     */
    fun parse24hTickers(body: String): List<Ticker24hSample> {
        val arr = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull() ?: return emptyList()
        val out = ArrayList<Ticker24hSample>(arr.size)
        for (elem in arr) {
            val obj = elem as? kotlinx.serialization.json.JsonObject ?: continue
            val sym = obj["symbol"]?.jsonPrimitive?.content?.trim()?.uppercase() ?: continue
            if (sym.isEmpty()) continue
            val quoteVol = obj["quoteVolume"]?.jsonPrimitive?.content?.toDoubleOrNull()
                ?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val pct = obj["priceChangePercent"]?.jsonPrimitive?.content?.toDoubleOrNull()
                ?.takeIf { it.isFinite() } ?: 0.0
            val lastPx = obj["lastPrice"]?.jsonPrimitive?.content?.toDoubleOrNull()
                ?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
            out.add(Ticker24hSample(sym, quoteVol, pct, lastPx))
        }
        return out
    }
}

data class Ticker24hSample(
    val symbol: String,
    val quoteVolumeUsd: Double,
    val priceChangePercent: Double,
    val lastPrice: Double
)
