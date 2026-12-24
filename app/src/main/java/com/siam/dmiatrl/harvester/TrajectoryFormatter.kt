package com.siam.dmiatrl.harvester

import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure-Kotlin pre-formatted trajectory table row so Compose performs zero heavy string
 * formatting inside layout/recomposition.
 */
data class FormattedTrajectoryRow(
    val stepLabel: String,
    val deltaStepLabel: String,
    val isTriggerRow: Boolean,
    val isClosed: Boolean,
    val priceText: String,
    val scoresText: String,
    val oiDeltaText: String,
    val flowText: String,
    val buySellText: String,
    val flagsText: String
)

object TrajectoryFormatter {

    /**
     * Rounds bounded `deltaPct ∈ [-100, +100]` to tenths-percent `B / S` shares that ALWAYS
     * sum to exactly `100.0%` (e.g., `54.3% / 45.7%`).
     */
    fun formatBuySellPair(deltaPct: Double?): String {
        if (deltaPct == null || !deltaPct.isFinite()) return "-- / --"
        val clamped = deltaPct.coerceIn(-100.0, 100.0)
        val buyTenths = (((100.0 + clamped) / 2.0) * 10.0).roundToInt().coerceIn(0, 1000)
        val sellTenths = 1000 - buyTenths
        return String.format(Locale.US, "%.1f/%.1f%%", buyTenths / 10.0, sellTenths / 10.0)
    }

    fun formatRows(event: RecordedTelemetryEvent): List<FormattedTrajectoryRow> {
        val pre = event.preTriggerPoints
        val post = event.postTriggerPoints
        val triggerPrice = event.numericValues["scanner.livePrice"] ?: 0.0
        val out = ArrayList<FormattedTrajectoryRow>(pre.size + 1 + post.size)

        pre.forEachIndexed { idx, pt ->
            val offset = idx - pre.size // e.g. -5..-1
            out.add(buildRow("t$offset", offset, false, pt.isClosed, pt.price, pt.numericValues, emptyList()))
        }

        out.add(
            buildRow(
                stepLabel = "t0",
                offset = 0,
                isTrigger = true,
                isClosed = event.isClosed,
                price = triggerPrice,
                nums = event.numericValues,
                flags = event.missingFields
            )
        )

        post.forEachIndexed { idx, pt ->
            val offset = idx + 1 // +1..+N
            out.add(buildRow("t+$offset", offset, false, pt.isClosed, pt.price, pt.numericValues, emptyList()))
        }

        return out
    }

    private fun buildRow(
        stepLabel: String,
        offset: Int,
        isTrigger: Boolean,
        isClosed: Boolean,
        price: Double,
        nums: Map<String, Double>,
        flags: List<String>
    ): FormattedTrajectoryRow {
        val deltaLabel = when {
            offset == 0 -> "TRIG"
            offset < 0 -> "${offset}s"
            else -> "+${offset}s"
        }
        val priceText = if (price.isFinite() && price > 0.0) String.format(Locale.US, "%.2f", price) else "--"
        val s = fmtScore(nums["scanner.structuralDirectionScore"])
        val t = fmtScore(nums["scanner.tacticalDirectionScore"])
        val i = fmtScore(nums["scanner.inventoryScore"])
        val c = fmtScore(nums["scanner.crowdingRiskScore"])
        val oi = fmtSignedPct(nums["scanner.oiDeltaPercent"])
        val flowDelta = nums["scanner.ofDeltaPct"]
        val flow = fmtSignedPct(flowDelta)
        val bs = formatBuySellPair(flowDelta)
        val flagTxt = when {
            flags.isNotEmpty() -> "${flags.size} miss"
            isClosed -> "CLOSED"
            else -> "LIVE"
        }
        return FormattedTrajectoryRow(
            stepLabel = stepLabel,
            deltaStepLabel = deltaLabel,
            isTriggerRow = isTrigger,
            isClosed = isClosed,
            priceText = priceText,
            scoresText = "$s/$t/$i/$c",
            oiDeltaText = oi,
            flowText = flow,
            buySellText = bs,
            flagsText = flagTxt
        )
    }

    private fun fmtScore(v: Double?): String =
        if (v == null || !v.isFinite()) "--" else v.roundToInt().toString()

    private fun fmtSignedPct(v: Double?): String =
        if (v == null || !v.isFinite()) "--" else String.format(Locale.US, "%+.2f%%", v)
}
