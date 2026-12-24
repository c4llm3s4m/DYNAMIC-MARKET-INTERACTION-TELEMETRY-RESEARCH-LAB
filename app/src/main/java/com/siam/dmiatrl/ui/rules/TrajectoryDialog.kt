package com.siam.dmiatrl.ui.rules

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.siam.dmiatrl.harvester.FormattedTrajectoryRow
import com.siam.dmiatrl.harvester.RecordedTelemetryEvent
import com.siam.dmiatrl.harvester.TrajectoryFormatter
import com.siam.dmiatrl.ui.theme.TabularNumStyle

import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.TrajectoryRowObservation
import com.siam.dmiatrl.rule.TrajectoryRowSelector

/**
 * Responsive, clip-free trajectory table for a [RecordedTelemetryEvent].
 *
 * - Uses pre-formatted [TrajectoryFormatter] rows remembered on `(preTriggerPoints, postTriggerPoints, eventId)`.
 * - Every row (`t-N`, `t0`, `t+N`) is selectable to open [RowTelemetryInspectorDialog].
 * - Switches between weighted tablet columns (`>= 600.dp`) and `horizontalScroll` fixed columns on narrow screens.
 * - Uses `.clip(shape)` + `.drawBehind` for the left `t0` accent bar (never `height(IntrinsicSize.Min)`).
 */
@Composable
fun TrajectoryDialog(
    event: RecordedTelemetryEvent,
    onCreateRuleDraft: ((ResearchRule) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val rows = remember(event.eventId, event.preTriggerPoints, event.postTriggerPoints) {
        TrajectoryFormatter.formatRows(event)
    }
    var selectedObs by remember { mutableStateOf<TrajectoryRowObservation?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Trajectory · ${event.symbol} ${event.timeframe.label}",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "${event.sourceType.label} · pre=${event.preTriggerPoints.size} post=${event.postTriggerPoints.size} · ${event.recordingStatus.label} · Tap any row to inspect",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))

                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val isWide = maxWidth >= 560.dp
                    val content: @Composable () -> Unit = {
                        Column(modifier = if (isWide) Modifier.fillMaxWidth() else Modifier.width(620.dp)) {
                            TrajectoryHeaderRow(isWide = isWide)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 320.dp)
                            ) {
                                itemsIndexed(rows) { idx, row ->
                                    val stepOffset = idx - event.preTriggerPoints.size
                                    TrajectoryDataRow(
                                        row = row,
                                        isWide = isWide,
                                        onClick = {
                                            selectedObs = TrajectoryRowSelector.fromRecordedEventRow(event, stepOffset)
                                        }
                                    )
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                                }
                            }
                        }
                    }

                    if (isWide) {
                        content()
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                        ) {
                            content()
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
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
private fun TrajectoryHeaderRow(isWide: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
        Text("STEP", style = style, modifier = if (isWide) Modifier.weight(0.9f) else Modifier.width(52.dp))
        Text("PRICE", style = style, modifier = if (isWide) Modifier.weight(1.2f) else Modifier.width(82.dp))
        Text("S/T/I/C", style = style, modifier = if (isWide) Modifier.weight(1.4f) else Modifier.width(104.dp))
        Text("OIΔ%", style = style, modifier = if (isWide) Modifier.weight(1.0f) else Modifier.width(68.dp))
        Text("FLOWΔ%", style = style, modifier = if (isWide) Modifier.weight(1.0f) else Modifier.width(72.dp))
        Text("B/S", style = style, modifier = if (isWide) Modifier.weight(1.3f) else Modifier.width(96.dp))
        Text("FLAG", style = style, modifier = if (isWide) Modifier.weight(0.9f) else Modifier.width(62.dp))
    }
}

@Composable
private fun TrajectoryDataRow(
    row: FormattedTrajectoryRow,
    isWide: Boolean,
    onClick: () -> Unit
) {
    val accentColor = MaterialTheme.colorScheme.primary
    val bgColor = if (row.isTriggerRow) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val rowShape = RoundedCornerShape(4.dp)

    // No height(IntrinsicSize.Min) — draw left t0 accent bar with drawBehind.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(bgColor)
            .clickable(onClick = onClick)
            .drawBehind {
                if (row.isTriggerRow) {
                    drawRect(color = accentColor, size = Size(width = 4.dp.toPx(), height = size.height))
                }
            }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle).copy(
            fontWeight = if (row.isTriggerRow) FontWeight.Bold else FontWeight.Normal
        )
        Text(row.stepLabel, style = style, modifier = if (isWide) Modifier.weight(0.9f) else Modifier.width(52.dp))
        Text(row.priceText, style = style, modifier = if (isWide) Modifier.weight(1.2f) else Modifier.width(82.dp))
        Text(row.scoresText, style = style, modifier = if (isWide) Modifier.weight(1.4f) else Modifier.width(104.dp))
        Text(row.oiDeltaText, style = style, modifier = if (isWide) Modifier.weight(1.0f) else Modifier.width(68.dp))
        Text(row.flowText, style = style, modifier = if (isWide) Modifier.weight(1.0f) else Modifier.width(72.dp))
        Text(row.buySellText, style = style, modifier = if (isWide) Modifier.weight(1.3f) else Modifier.width(96.dp))
        Text(row.flagsText, style = style, modifier = if (isWide) Modifier.weight(0.9f) else Modifier.width(62.dp))
    }
}
