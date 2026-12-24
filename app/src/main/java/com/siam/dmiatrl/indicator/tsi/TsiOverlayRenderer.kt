package com.siam.dmiatrl.indicator.tsi

/**
 * Serializes TSI pane outputs and exact Pine Script v6 colors/thresholds for the
 * synchronized Lightweight Charts v5 WebView sub-pane.
 */
object TsiOverlayRenderer {

    // Exact Pine Script v6 dynamic line colors
    const val COLOR_STRONG = "#00E676" // >= 80
    const val COLOR_MODERATE = "#B2FF59" // >= 60
    const val COLOR_NEUTRAL = "#FFEB3B" // >= 40
    const val COLOR_DEAD = "#FF5252" // < 40

    // Threshold line colors
    const val COLOR_HLINE_80 = "#4CAF50" // green dashed
    const val COLOR_HLINE_50 = "#787B86" // gray dotted
    const val COLOR_HLINE_40 = "#FF5252" // red dashed

    const val COLOR_RAW_INTENSITY = "#00FFBB"

    fun colorHexFor(tsi: Double?): String = when {
        tsi == null || !tsi.isFinite() -> COLOR_HLINE_50
        tsi >= 80.0 -> COLOR_STRONG
        tsi >= 60.0 -> COLOR_MODERATE
        tsi >= 40.0 -> COLOR_NEUTRAL
        else -> COLOR_DEAD
    }

    fun toSeriesPayloadJson(
        enabled: Boolean,
        collapsed: Boolean,
        bars: List<TsiBarOutput>,
        oiStatusLabel: String,
        oiMessage: String? = null
    ): String {
        val visible = enabled && !collapsed
        val safeLabel = escapeJson(oiStatusLabel)
        val safeMsg = escapeJson(oiMessage.orEmpty())
        if (!visible || bars.isEmpty()) {
            return "{\"enabled\":$enabled,\"collapsed\":$collapsed,\"oiLabel\":\"$safeLabel\",\"oiMsg\":\"$safeMsg\",\"bars\":[]}"
        }
        val sb = StringBuilder(bars.size * 80 + 96)
        sb.append("{\"enabled\":true,\"collapsed\":false,\"oiLabel\":\"")
            .append(safeLabel)
            .append("\",\"oiMsg\":\"")
            .append(safeMsg)
            .append("\",\"bars\":[")
        for (i in bars.indices) {
            if (i > 0) sb.append(',')
            appendBar(sb, bars[i])
        }
        sb.append("]}")
        return sb.toString()
    }

    fun toSingleBarPayloadJson(bar: TsiBarOutput): String = buildString(96) {
        appendBar(this, bar)
    }

    private fun appendBar(sb: StringBuilder, b: TsiBarOutput) {
        sb.append("{\"t\":").append(b.openTimeMs / 1000L)
            .append(",\"gap\":").append(if (b.hasGapBreakBefore) 1 else 0)
            .append(",\"v\":").append(numOrNull(b.tsi))
            .append(",\"rm\":").append(numOrNull(b.rawMovePct))
            .append(",\"ry\":").append(numOrNull(b.rawIntensityYardstick))
            .append(",\"vs\":").append(numOrNull(b.volScaleFactor))
            .append(",\"st\":\"").append(b.status.label).append('\"')
            .append('}')
    }

    private fun numOrNull(v: Double?): String =
        if (v != null && v.isFinite()) v.toString() else "null"

    private fun escapeJson(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
}
