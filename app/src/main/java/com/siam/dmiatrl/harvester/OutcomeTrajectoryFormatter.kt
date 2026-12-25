package com.siam.dmiatrl.harvester

import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pre-formatted row for PerpRadarScanner's **10-column Trajectory Timeline**:
 * `STEP`, `ΔSTEP`, `PRICE`, `S/T/I/C/TR`, `OIΔ%`, `FLOWΔ%` (+ tenths-rounded `B/S`),
 * `STAGE`, `OI / FLOW`, `CONSENSUS / TIER`, `EXIT FLAG`.
 */
data class FormattedOutcomeRow(
    val stepLabel: String,
    val deltaStepLabel: String,
    val isTriggerRow: Boolean,
    val priceText: String,
    val scoresText: String,
    val oiDeltaText: String,
    val flowDeltaText: String,
    val buySellText: String,
    val stageText: String,
    val oiFlowRegimeText: String,
    val consensusTierText: String,
    val exitFlagText: String
)

object OutcomeTrajectoryFormatter {

    fun formatRows(points: List<OutcomeScanPoint>): List<FormattedOutcomeRow> {
        if (points.isEmpty()) return emptyList()
        val sorted = points.sortedBy { it.stepOffset }
        val t0Ts = sorted.firstOrNull { it.stepOffset == 0 }?.timestampMs ?: sorted.first().timestampMs
        return sorted.map { pt ->
            val step = when {
                pt.stepOffset == 0 -> "t0"
                pt.stepOffset > 0 -> "t+${pt.stepOffset}"
                else -> "t${pt.stepOffset}"
            }
            val deltaSec = (pt.timestampMs - t0Ts) / 1000L
            val deltaLabel = when {
                pt.stepOffset == 0 -> "TRIG"
                deltaSec >= 0L -> "+${deltaSec}s"
                else -> "${deltaSec}s"
            }
            val s = fmtScore(pt.structuralScore)
            val t = fmtScore(pt.tacticalScore)
            val i = fmtScore(pt.inventoryScore)
            val c = fmtScore(pt.crowdingRiskScore)
            val tr = fmtScore(pt.tradeabilityScore)
            val oiFlow = listOf(pt.oiRegime ?: "--", pt.flowRegime ?: "--").joinToString(" / ")
            val consTier = listOf(pt.consensusLabel ?: "--", pt.tradeabilityTier ?: "--").joinToString("\n")
            val flag = pt.exitFlag?.takeIf { it.isNotBlank() } ?: if (pt.isClosed) "CLOSED" else "LIVE"

            FormattedOutcomeRow(
                stepLabel = step,
                deltaStepLabel = deltaLabel,
                isTriggerRow = pt.stepOffset == 0,
                priceText = if (pt.price.isFinite() && pt.price > 0.0) String.format(Locale.US, "%.2f", pt.price) else "--",
                scoresText = "$s/$t/$i/$c/$tr",
                oiDeltaText = fmtSignedPct(pt.oiDeltaPct),
                flowDeltaText = fmtSignedPct(pt.flowDeltaPct),
                buySellText = TrajectoryFormatter.formatBuySellPair(pt.flowDeltaPct),
                stageText = pt.confirmedStage?.takeIf { it.isNotBlank() } ?: "--",
                oiFlowRegimeText = oiFlow,
                consensusTierText = consTier,
                exitFlagText = flag
            )
        }
    }

    fun buildCsv(outcomes: List<TrackedOutcome>): String = buildString(outcomes.size * 256 + 128) {
        writeCsvTo(outcomes, this)
    }

    /** Streams outcome trajectory CSV rows into [appendable] without buffering the entire export. */
    fun writeCsvTo(outcomes: List<TrackedOutcome>, appendable: Appendable) {
        appendable.append("outcomeId,eventId,ruleId,ruleRevision,ruleName,direction,symbol,timeframe,status,triggeredAtMs,expiresAtMs,resolvedAtMs,entryPrice,exitPrice,rawReturnPct,directionalEdgePct,mfePct,maePct,missingFields,stepOffset,timestampMs,isClosed,price,structuralScore,tacticalScore,inventoryScore,crowdingRiskScore,tradeabilityScore,oiDeltaPct,flowDeltaPct,confirmedStage,oiRegime,flowRegime,consensusLabel,tradeabilityTier,exitFlag\n")
        for (o in outcomes) {
            val missingJoined = o.missingFields.joinToString("|")
            val pts = o.scanPoints.sortedBy { it.stepOffset }.ifEmpty { listOf<OutcomeScanPoint?>(null) }
            for (pt in pts) {
                val cols = listOf(
                    o.outcomeId,
                    o.eventId,
                    o.ruleId,
                    o.ruleRevision.toString(),
                    o.ruleName,
                    o.direction.label,
                    o.symbol,
                    o.timeframe.apiValue,
                    o.status.label,
                    o.triggeredAtMs.toString(),
                    o.expiresAtMs.toString(),
                    ExportSchemaMetadata.formatCsvLong(o.resolvedAtMs),
                    ExportSchemaMetadata.formatCsvDouble(o.entryPrice),
                    ExportSchemaMetadata.formatCsvDouble(o.exitPrice),
                    ExportSchemaMetadata.formatCsvDouble(o.rawReturnPct),
                    ExportSchemaMetadata.formatCsvDouble(o.directionalEdgePct),
                    ExportSchemaMetadata.formatCsvDouble(o.mfePct),
                    ExportSchemaMetadata.formatCsvDouble(o.maePct),
                    missingJoined,
                    pt?.stepOffset?.toString().orEmpty(),
                    ExportSchemaMetadata.formatCsvLong(pt?.timestampMs),
                    pt?.isClosed?.toString().orEmpty(),
                    ExportSchemaMetadata.formatCsvDouble(pt?.price),
                    ExportSchemaMetadata.formatCsvDouble(pt?.structuralScore),
                    ExportSchemaMetadata.formatCsvDouble(pt?.tacticalScore),
                    ExportSchemaMetadata.formatCsvDouble(pt?.inventoryScore),
                    ExportSchemaMetadata.formatCsvDouble(pt?.crowdingRiskScore),
                    ExportSchemaMetadata.formatCsvDouble(pt?.tradeabilityScore),
                    ExportSchemaMetadata.formatCsvDouble(pt?.oiDeltaPct),
                    ExportSchemaMetadata.formatCsvDouble(pt?.flowDeltaPct),
                    pt?.confirmedStage.orEmpty(),
                    pt?.oiRegime.orEmpty(),
                    pt?.flowRegime.orEmpty(),
                    pt?.consensusLabel.orEmpty(),
                    pt?.tradeabilityTier.orEmpty(),
                    pt?.exitFlag.orEmpty()
                )
                appendable.append(cols.joinToString(",") { ExportSchemaMetadata.csvEscape(it) })
                appendable.append('\n')
            }
        }
    }

    private fun fmtScore(v: Double?): String =
        if (v == null || !v.isFinite()) "--" else v.roundToInt().toString()

    private fun fmtSignedPct(v: Double?): String =
        if (v == null || !v.isFinite()) "--" else String.format(Locale.US, "%+.2f%%", v)
}
