package com.siam.dmiatrl.ui.rules

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.siam.dmiatrl.harvester.FormattedTrajectoryRow
import com.siam.dmiatrl.harvester.RecordedTelemetryEvent
import com.siam.dmiatrl.harvester.TrajectoryFormatter
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.TrajectoryRowObservation
import com.siam.dmiatrl.rule.TrajectoryRowSelector
import java.util.Locale

/**
 * Scanner-style dark terminal 10-column trajectory dialog for a [RecordedTelemetryEvent].
 *
 * - Supports Timeline (10-column Scanner table) and Raw Scores toggle.
 * - Distinct visual markers for `PRE` (`t-N`), `TRIGGER` (`t0`), and `POST` (`t+N`).
 * - Every row is individually selectable to open [RowTelemetryInspectorDialog].
 * - Optional streaming single-trajectory JSON export via [onExportTrajectory].
 */
@Composable
fun TrajectoryDialog(
    event: RecordedTelemetryEvent,
    onExportTrajectory: (() -> Unit)? = null,
    onCreateRuleDraft: ((ResearchRule) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val rows = remember(event.eventId, event.preTriggerPoints, event.postTriggerPoints) {
        TrajectoryFormatter.formatRows(event)
    }
    var selectedObs by remember { mutableStateOf<TrajectoryRowObservation?>(null) }
    var rawScoresMode by remember { mutableStateOf(false) }

    AlertDialog(
        containerColor = TerminalPalette.CardBg,
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Trajectory · ${event.symbol} ${event.timeframe.label}",
                    color = TerminalPalette.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                TerminalRecordingStatusPill(event.recordingStatus, event.missingFields.size)
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "${event.sourceType.label} · PRE ${event.preTriggerPoints.size} · POST ${event.postTriggerPoints.size}" +
                        (if (event.targetPostPoints > 0) " (target ${event.targetPrePoints}/${event.targetPostPoints})" else "") +
                        " · Tap any row to inspect",
                    color = TerminalPalette.TextSecondary,
                    fontSize = 11.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TerminalFilterPill("Timeline", !rawScoresMode, TerminalPalette.Cyan) { rawScoresMode = false }
                    TerminalFilterPill("Raw Scores", rawScoresMode, TerminalPalette.Amber) { rawScoresMode = true }
                    Spacer(modifier = Modifier.weight(1f))
                    if (onExportTrajectory != null) {
                        TerminalActionButton("Export Trajectory", accent = TerminalPalette.Cyan, onClick = onExportTrajectory)
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))

                if (rawScoresMode) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = TerminalPalette.InnerBg,
                        border = BorderStroke(1.dp, TerminalPalette.Border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 320.dp)
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            itemsIndexed(rows) { idx, r ->
                                val stepOffset = idx - event.preTriggerPoints.size
                                val obs = remember(event, stepOffset) {
                                    TrajectoryRowSelector.fromRecordedEventRow(event, stepOffset)
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(
                                            when {
                                                r.isTriggerRow -> TerminalPalette.Cyan.copy(alpha = 0.10f)
                                                stepOffset < 0 -> TerminalPalette.Amber.copy(alpha = 0.05f)
                                                else -> TerminalPalette.Green.copy(alpha = 0.05f)
                                            }
                                        )
                                        .clickable(enabled = obs != null) { selectedObs = obs }
                                        .padding(8.dp)
                                ) {
                                    Text(
                                        text = "${r.stepLabel} (${r.roleLabel}) · ${r.deltaStepLabel} · ${r.priceText}",
                                        style = TerminalNumStyle.copy(
                                            color = if (r.isTriggerRow) TerminalPalette.Cyan else TerminalPalette.TextPrimary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )
                                    Text(
                                        text = obs?.numericValues?.entries?.joinToString(" · ") { (k, v) ->
                                            "${k.substringAfterLast('.')}=${String.format(Locale.US, "%.2f", v)}"
                                        }.orEmpty().ifEmpty { "No numeric telemetry stored on this row." },
                                        style = TerminalNumStyle.copy(color = TerminalPalette.TextSecondary, fontSize = 10.sp)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(TerminalPalette.InnerBg)
                            .border(1.dp, TerminalPalette.Border, RoundedCornerShape(8.dp))
                            .horizontalScroll(rememberScrollState())
                    ) {
                        Column(modifier = Modifier.width(860.dp)) {
                            TrajectoryHeaderRow()
                            HorizontalDivider(color = TerminalPalette.Border)
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 320.dp)
                            ) {
                                itemsIndexed(rows) { idx, row ->
                                    val stepOffset = idx - event.preTriggerPoints.size
                                    TrajectoryDataRow(
                                        row = row,
                                        stepOffset = stepOffset,
                                        onClick = {
                                            selectedObs = TrajectoryRowSelector.fromRecordedEventRow(event, stepOffset)
                                        }
                                    )
                                    HorizontalDivider(color = TerminalPalette.BorderSubtle)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = TerminalPalette.Cyan) }
        }
    )

    val obs = selectedObs
    if (obs != null) {
        RowTelemetryInspectorDialog(
            observation = obs,
            onCreateRuleDraft = { draft ->
                onCreateRuleDraft?.invoke(draft)
                selectedObs = null
                onDismiss()
            },
            onDismiss = { selectedObs = null }
        )
    }
}

@Composable
private fun TrajectoryHeaderRow() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(TerminalPalette.PanelBg)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("STEP", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(46.dp))
        Text("ΔSTEP", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(48.dp))
        Text("PRICE", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(82.dp))
        Text("S/T/I/C/TR", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(114.dp))
        Text("OIΔ%", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(66.dp))
        Text("FLOWΔ% · B/S", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(126.dp))
        Text("STAGE", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(96.dp))
        Text("OI / FLOW", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(106.dp))
        Text("CONSENSUS / TIER", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(108.dp))
        Text("FLAG", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(64.dp))
    }
}

@Composable
private fun TrajectoryDataRow(
    row: FormattedTrajectoryRow,
    stepOffset: Int,
    onClick: () -> Unit
) {
    val accentColor = when {
        row.isTriggerRow -> TerminalPalette.Cyan
        stepOffset < 0 -> TerminalPalette.Amber.copy(alpha = 0.7f)
        else -> TerminalPalette.Green.copy(alpha = 0.7f)
    }
    val bgColor = when {
        row.isTriggerRow -> TerminalPalette.Cyan.copy(alpha = 0.10f)
        stepOffset < 0 -> TerminalPalette.Amber.copy(alpha = 0.04f)
        else -> TerminalPalette.InnerBg
    }
    val oiColor = when {
        row.oiDeltaText.startsWith("+") -> TerminalPalette.Green
        row.oiDeltaText.startsWith("-") && row.oiDeltaText != "--" -> TerminalPalette.Coral
        else -> TerminalPalette.Muted
    }
    val flColor = when {
        row.flowText.startsWith("+") -> TerminalPalette.Green
        row.flowText.startsWith("-") && row.flowText != "--" -> TerminalPalette.Coral
        else -> TerminalPalette.Muted
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bgColor)
            .clickable(onClick = onClick)
            .drawBehind {
                drawRect(color = accentColor, size = Size(width = 3.dp.toPx(), height = size.height))
            }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            row.stepLabel,
            style = TerminalNumStyle.copy(
                color = if (row.isTriggerRow) TerminalPalette.Cyan else TerminalPalette.TextPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            ),
            modifier = Modifier.width(46.dp)
        )
        Text(row.deltaStepLabel, style = TerminalNumStyle.copy(color = TerminalPalette.TextSecondary, fontSize = 10.sp), modifier = Modifier.width(48.dp))
        Text(row.priceText, style = TerminalNumStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.width(82.dp))
        Text(row.scoresText, style = TerminalNumStyle.copy(fontSize = 11.sp), modifier = Modifier.width(114.dp))
        Text(row.oiDeltaText, style = TerminalNumStyle.copy(color = oiColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.width(66.dp))
        Column(modifier = Modifier.width(126.dp)) {
            Text(row.flowText, style = TerminalNumStyle.copy(color = flColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold))
            Text(row.buySellText, style = TerminalNumStyle.copy(color = TerminalPalette.TextSecondary, fontSize = 9.sp))
        }
        Text(row.stageText, color = TerminalPalette.TextPrimary, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(96.dp))
        Text(row.oiFlowRegimeText, color = TerminalPalette.TextSecondary, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(106.dp))
        Text(row.consensusTierText, color = TerminalPalette.TextSecondary, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(108.dp))
        Text(row.flagsText, color = if (row.flagsText.contains("miss")) TerminalPalette.Amber else TerminalPalette.Green, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, modifier = Modifier.width(64.dp))
    }
}

