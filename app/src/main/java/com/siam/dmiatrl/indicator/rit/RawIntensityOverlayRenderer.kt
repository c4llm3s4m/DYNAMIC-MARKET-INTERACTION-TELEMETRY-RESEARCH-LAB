package com.siam.dmiatrl.indicator.rit

/**
 * Serializes Raw Intensity Tracker (VALT Style) outputs and exact Pine Script v6 colors
 * for the synchronized Lightweight Charts v5 DPR-scaled canvas sub-pane.
 */
object RawIntensityOverlayRenderer {

    // Exact Pine Script v6 colors
    const val COLOR_RISING = "#00E676"                // isIntensityRising == true
    const val COLOR_FALLING = "#FF5252"               // isIntensityRising == false
    const val COLOR_YARDSTICK_ORANGE = "#FF9800"      // color.orange
    const val COLOR_SPIKE_DOT = "#4CAF50"             // color.green circles
    const val COLOR_DROP_DOT = "#FF5252"              // color.red circles
    const val COLOR_FLOOR_YELLOW = "rgba(255, 235, 59, 0.50)" // color.new(color.yellow, 50)
    const val COLOR_TARGET_GREEN = "rgba(76, 175, 80, 0.50)"  // color.new(color.green, 50)

    fun toSeriesPayloadJson(
        enabled: Boolean,
        collapsed: Boolean,
        settings: RawIntensitySettings,
        bars: List<RawIntensityBarOutput>
    ): String {
        val visible = enabled && !collapsed
        if (!visible || bars.isEmpty()) {
            return "{\"enabled\":$enabled,\"collapsed\":$collapsed,\"minFloor\":${settings.minIntensityFloor},\"highTarget\":${settings.highIntensityTarget},\"bars\":[]}"
        }
        val sb = StringBuilder(bars.size * 72 + 96)
        sb.append("{\"enabled\":true,\"collapsed\":false,\"minFloor\":")
            .append(settings.minIntensityFloor)
            .append(",\"highTarget\":")
            .append(settings.highIntensityTarget)
            .append(",\"bars\":[")
        for (i in bars.indices) {
            if (i > 0) sb.append(',')
            appendBar(sb, bars[i])
        }
        sb.append("]}")
        return sb.toString()
    }

    fun toSingleBarPayloadJson(bar: RawIntensityBarOutput): String = buildString(80) {
        appendBar(this, bar)
    }

    private fun appendBar(sb: StringBuilder, b: RawIntensityBarOutput) {
        sb.append("{\"t\":").append(b.openTimeMs / 1000L)
            .append(",\"gap\":").append(if (b.hasGapBreakBefore) 1 else 0)
            .append(",\"rm\":").append(numOrNull(b.rawMovePct))
            .append(",\"ys\":").append(numOrNull(b.yardstickSma))
            .append(",\"up\":").append(if (b.isRising) 1 else 0)
            .append(",\"sp\":").append(if (b.isSpike) 1 else 0)
            .append(",\"dr\":").append(if (b.isDrop) 1 else 0)
            .append('}')
    }

    private fun numOrNull(v: Double?): String =
        if (v != null && v.isFinite()) v.toString() else "null"
}
