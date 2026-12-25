package com.siam.dmiatrl.harvester

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure-Kotlin pre-formatted trajectory table row with all 5 scores (`S/T/I/C/TR`),
 * adaptive price precision (handles `$0.008918` micro-caps cleanly), and tenths-rounded
 * `54.8%B / 45.2%S` flow splits.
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
    val stageText: String,
    val oiFlowRegimeText: String,
    val consensusTierText: String,
    val flagsText: String,
    val roleLabel: String
)

object TrajectoryFormatter {

    /**
     * Smart price precision so `$0.008918` never rounds to `0.01`.
     */
    fun formatPrice(price: Double?): String {
        if (price == null || !price.isFinite() || price <= 0.0) return "--"
        val ap = abs(price)
        return when {
            ap < 0.01 -> String.format(Locale.US, "$%.6f", price)
            ap < 1.0 -> String.format(Locale.US, "$%.5f", price)
            ap < 100.0 -> String.format(Locale.US, "$%.3f", price)
            else -> String.format(Locale.US, "$%,.2f", price)
        }
    }

    /**
     * Rounds bounded `deltaPct ∈ [-100, +100]` to tenths-percent `B / S` shares that ALWAYS
     * sum to exactly `100.0%` (e.g., `54.8%B / 45.2%S`).
     */
    fun formatBuySellPair(deltaPct: Double?): String {
        if (deltaPct == null || !deltaPct.isFinite()) return "--"
        val clamped = deltaPct.coerceIn(-100.0, 100.0)
        val buyTenths = (((100.0 + clamped) / 2.0) * 10.0).roundToInt().coerceIn(0, 1000)
        val sellTenths = 1000 - buyTenths
        return String.format(Locale.US, "%.1f%%B / %.1f%%S", buyTenths / 10.0, sellTenths / 10.0)
    }

    fun formatRows(event: RecordedTelemetryEvent): List<FormattedTrajectoryRow> {
        val pre = event.preTriggerPoints
        val post = event.postTriggerPoints
        val t0Ts = event.triggerTimestampMs
        val triggerPrice = event.numericValues["scanner.livePrice"] ?: 0.0
        val out = ArrayList<FormattedTrajectoryRow>(pre.size + 1 + post.size)

        pre.forEachIndexed { idx, pt ->
            val offset = idx - pre.size
            out.add(
                buildRow(
                    stepLabel = "t$offset",
                    offset = offset,
                    timestampMs = pt.timestampMs,
                    t0TimestampMs = t0Ts,
                    isTrigger = false,
                    isClosed = pt.isClosed,
                    price = pt.price,
                    nums = pt.numericValues,
                    enums = pt.enumValues,
                    flags = pt.missingFields
                )
            )
        }

        out.add(
            buildRow(
                stepLabel = "t0",
                offset = 0,
                timestampMs = t0Ts,
                t0TimestampMs = t0Ts,
                isTrigger = true,
                isClosed = event.isClosed,
                price = triggerPrice,
                nums = event.numericValues,
                enums = event.enumValues,
                flags = event.missingFields
            )
        )

        post.forEachIndexed { idx, pt ->
            val offset = idx + 1
            out.add(
                buildRow(
                    stepLabel = "t+$offset",
                    offset = offset,
                    timestampMs = pt.timestampMs,
                    t0TimestampMs = t0Ts,
                    isTrigger = false,
                    isClosed = pt.isClosed,
                    price = pt.price,
                    nums = pt.numericValues,
                    enums = pt.enumValues,
                    flags = pt.missingFields
                )
            )
        }

        return out
    }

    private fun buildRow(
        stepLabel: String,
        offset: Int,
        timestampMs: Long,
        t0TimestampMs: Long,
        isTrigger: Boolean,
        isClosed: Boolean,
        price: Double,
        nums: Map<String, Double>,
        enums: Map<String, String>,
        flags: List<String>
    ): FormattedTrajectoryRow {
        val deltaSec = (timestampMs - t0TimestampMs) / 1000L
        val deltaLabel = when {
            offset == 0 -> "TRIG"
            deltaSec >= 0L -> "+${deltaSec}s"
            else -> "${deltaSec}s"
        }
        val role = when {
            offset == 0 -> "TRIGGER"
            offset < 0 -> "PRE"
            else -> "POST"
        }
        val s = fmtScore(nums["scanner.structuralDirectionScore"])
        val t = fmtScore(nums["scanner.tacticalDirectionScore"])
        val i = fmtScore(nums["scanner.inventoryScore"])
        val c = fmtScore(nums["scanner.crowdingRiskScore"])
        val tr = fmtScore(nums["scanner.tradeabilityScore"])
        val oi = fmtSignedPct(nums["scanner.oiDeltaPercent"])
        val flowDelta = nums["scanner.ofDeltaPct"]
        val flow = fmtSignedPct(flowDelta)
        val bs = formatBuySellPair(flowDelta)
        val stage = enums["scanner.confirmedStage"]?.takeIf { it.isNotBlank() } ?: "--"
        val oiReg = enums["scanner.oiActiveRegime"]?.takeIf { it.isNotBlank() } ?: "--"
        val flReg = enums["scanner.ofActiveRegime"]?.takeIf { it.isNotBlank() } ?: "--"
        val cons = enums["scanner.consensusState"]?.takeIf { it.isNotBlank() } ?: "--"
        val tier = enums["scanner.tradeabilityTier"]?.takeIf { it.isNotBlank() } ?: "--"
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
            priceText = formatPrice(price),
            scoresText = "$s/$t/$i/$c/$tr",
            oiDeltaText = oi,
            flowText = flow,
            buySellText = bs,
            stageText = stage,
            oiFlowRegimeText = "$oiReg / $flReg",
            consensusTierText = "$cons\n$tier",
            flagsText = flagTxt,
            roleLabel = role
        )
    }

    private fun fmtScore(v: Double?): String =
        if (v == null || !v.isFinite()) "--" else v.roundToInt().toString()

    private fun fmtSignedPct(v: Double?): String =
        if (v == null || !v.isFinite()) "--" else String.format(Locale.US, "%+.2f%%", v)
}
