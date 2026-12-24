package com.siam.dmiatrl

import com.siam.dmiatrl.data.network.BinanceParsers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BinanceParsersTest {

    @Test
    fun parseRestKlines_separatesClosedAndForming() {
        val body = """
            [
              [1700000000000,"35000.1","35100.5","34950.0","35050.2","120.5",1700000299999,"4220000",450,"60","2100000","0"],
              [1700000300000,"35050.2","35090.0","35020.0","35075.0","40.0",1700000599999,"1400000",180,"20","700000","0"]
            ]
        """.trimIndent()
        val candles = BinanceParsers.parseRestKlines(body, referenceNowMs = 1700000400000L)
        assertEquals(2, candles.size)
        assertTrue(candles[0].isClosed)
        assertFalse(candles[1].isClosed)
        assertEquals(35050.2, candles[0].close, 1e-9)
        assertEquals(120.5, candles[0].volume, 1e-9)
    }

    @Test
    fun parseWsKlineFrame_parsesCombinedEnvelope() {
        val payload = """
            {"stream":"btcusdt@kline_15m","data":{"e":"kline","E":1700000400123,"s":"BTCUSDT","k":{"t":1700000300000,"T":1700001199999,"s":"BTCUSDT","i":"15m","o":"35000.0","c":"35123.4","h":"35150.0","l":"34980.0","v":"55.5","n":200,"x":false,"q":"1950000"}}}
        """.trimIndent()
        val parsed = BinanceParsers.parseWsKlineFrame(payload)
        assertNotNull(parsed)
        assertEquals("BTCUSDT", parsed!!.symbol)
        assertEquals("15m", parsed.interval)
        assertEquals(35123.4, parsed.candle.close, 1e-9)
        assertFalse(parsed.candle.isClosed)
    }

    @Test
    fun parseWsKlineFrame_ignoresSubscribeAck() {
        val ack = """{"result":null,"id":1}"""
        assertTrue(BinanceParsers.isSubscribeAck(ack))
        assertNull(BinanceParsers.parseWsKlineFrame(ack))
    }

    @Test
    fun parseExchangeSymbols_filtersPerpetualTradingUsdtOnly() {
        val body = """
            {
              "symbols": [
                {"symbol":"BTCUSDT","baseAsset":"BTC","quoteAsset":"USDT","contractType":"PERPETUAL","status":"TRADING","pricePrecision":2,"quantityPrecision":3,"filters":[{"filterType":"PRICE_FILTER","tickSize":"0.10"}]},
                {"symbol":"BTCUSD_PERP","baseAsset":"BTC","quoteAsset":"USD","contractType":"PERPETUAL","status":"TRADING","pricePrecision":1,"quantityPrecision":0,"filters":[]},
                {"symbol":"OLDUSDT","baseAsset":"OLD","quoteAsset":"USDT","contractType":"PERPETUAL","status":"SETTLING","pricePrecision":2,"quantityPrecision":1,"filters":[]},
                {"symbol":"BTCUSDT_260327","baseAsset":"BTC","quoteAsset":"USDT","contractType":"CURRENT_QUARTER","status":"TRADING","pricePrecision":1,"quantityPrecision":3,"filters":[]}
              ]
            }
        """.trimIndent()
        val symbols = BinanceParsers.parseExchangeSymbols(body)
        assertEquals(1, symbols.size)
        assertEquals("BTCUSDT", symbols[0].symbol)
        assertEquals(0.1, symbols[0].tickSize, 1e-9)
        assertEquals(1, symbols[0].pricePrecision)
    }
}
