package com.siam.dmiatrl.indicator.ravv

/**
 * Serializes RAVV V1.2 calculation outputs into compact JSON payloads consumed by
 * the locally bundled Lightweight Charts v5 WebView renderer.
 *
 * Keeps all Pine visual constants (colors, opacity, line widths, label colors) in one place
 * independent of the calculation engine.
 */
object RavvOverlayRenderer {

    // Exact Pine Script v6 palette converted to CSS colors (alpha = (100 - transp) / 100)
    const val COLOR_VWAP_DARK = "#FFFFFF"
    const val COLOR_VWAP_LIGHT = "#0F172A" // Contrast fallback on white chart background
    const val COLOR_UPPER_1 = "rgba(255, 170, 0, 0.70)" // #ffaa00, transp 30
    const val COLOR_UPPER_2 = "rgba(255, 85, 0, 0.90)"  // #ff5500, transp 10
    const val COLOR_UPPER_3 = "rgba(255, 0, 0, 1.00)"   // #ff0000, transp 0
    const val COLOR_LOWER_1 = "rgba(0, 255, 170, 0.70)" // #00ffaa, transp 30
    const val COLOR_LOWER_2 = "rgba(0, 230, 255, 0.90)" // #00e6ff, transp 10
    const val COLOR_LOWER_3 = "rgba(0, 85, 255, 1.00)"  // #0055ff, transp 0

    const val COLOR_CLOUD_UPPER = "rgba(255, 0, 0, 0.15)" // color.new(color.red, 85)
    const val COLOR_CLOUD_LOWER = "rgba(0, 0, 255, 0.15)" // color.new(color.blue, 85)

    const val COLOR_BAR_HIGH_ADX = "#00E6FF"                 // #00e6ff, transp 0
    const val COLOR_BAR_LOW_ADX = "rgba(120, 123, 134, 0.50)" // TradingView gray, transp 50

    const val COLOR_LABEL_START_BG = "rgba(76, 175, 80, 0.80)" // color.new(color.green, 20)
    const val COLOR_LABEL_END_BG = "rgba(255, 82, 82, 0.80)"   // color.new(color.red, 20)

    fun toStyleConfigJson(isDarkTheme: Boolean): String = buildString(256) {
        append("{\"vwap\":\"").append(if (isDarkTheme) COLOR_VWAP_DARK else COLOR_VWAP_LIGHT)
        append("\",\"u1\":\"").append(COLOR_UPPER_1)
        append("\",\"u2\":\"").append(COLOR_UPPER_2)
        append("\",\"u3\":\"").append(COLOR_UPPER_3)
        append("\",\"l1\":\"").append(COLOR_LOWER_1)
        append("\",\"l2\":\"").append(COLOR_LOWER_2)
        append("\",\"l3\":\"").append(COLOR_LOWER_3)
        append("\",\"cloudUp\":\"").append(COLOR_CLOUD_UPPER)
        append("\",\"cloudLo\":\"").append(COLOR_CLOUD_LOWER)
        append("\",\"barHigh\":\"").append(COLOR_BAR_HIGH_ADX)
        append("\",\"barLow\":\"").append(COLOR_BAR_LOW_ADX)
        append("\",\"lblStart\":\"").append(COLOR_LABEL_START_BG)
        append("\",\"lblEnd\":\"").append(COLOR_LABEL_END_BG)
        append("\"}")
    }

    /**
     * Full series payload for initial load, pagination, settings change, or bar close.
     * Emits explicit null values on inactive bars so `plot.style_linebr` breaks cleanly.
     */
    fun toSeriesPayloadJson(
        enabled: Boolean,
        showLabels: Boolean,
        bars: List<RavvBarOutput>
    ): String {
        if (!enabled || bars.isEmpty()) {
            return "{\"enabled\":false,\"showLabels\":$showLabels,\"bars\":[]}"
        }
        val sb = StringBuilder(bars.size * 120 + 64)
        sb.append("{\"enabled\":true,\"showLabels\":").append(showLabels).append(",\"bars\":[")
        for (i in bars.indices) {
            if (i > 0) sb.append(',')
            appendBarPayload(sb, bars[i])
        }
        sb.append("]}")
        return sb.toString()
    }

    /**
     * Compact O(1) payload for a provisional forming-candle update.
     */
    fun toSingleBarPayloadJson(bar: RavvBarOutput): String = buildString(140) {
        appendBarPayload(this, bar)
    }

    private fun appendBarPayload(sb: StringBuilder, b: RavvBarOutput) {
        val sec = b.openTimeMs / 1000L
        sb.append("{\"t\":").append(sec)
            .append(",\"h\":").append(b.high)
            .append(",\"gap\":").append(if (b.hasGapBreakBefore) 1 else 0)
            .append(",\"bc\":").append(
                when (b.candleColor) {
                    RavvCandleColor.HIGH_ADX_CYAN -> 1
                    RavvCandleColor.LOW_ADX_GRAY -> 2
                    null -> 0
                }
            )
            .append(",\"lb\":").append(
                when (b.label) {
                    RavvLabelKind.TREND_START -> 1
                    RavvLabelKind.TREND_END -> 2
                    null -> 0
                }
            )
            .append(",\"vw\":").append(numOrNull(b.vwap))
            .append(",\"u1\":").append(numOrNull(b.upper1))
            .append(",\"u2\":").append(numOrNull(b.upper2))
            .append(",\"u3\":").append(numOrNull(b.upper3))
            .append(",\"l1\":").append(numOrNull(b.lower1))
            .append(",\"l2\":").append(numOrNull(b.lower2))
            .append(",\"l3\":").append(numOrNull(b.lower3))
            .append('}')
    }

    private fun numOrNull(value: Double?): String =
        if (value != null && value.isFinite()) value.toString() else "null"
}
