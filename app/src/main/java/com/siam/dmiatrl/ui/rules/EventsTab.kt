package com.siam.dmiatrl.ui.rules

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.siam.dmiatrl.harvester.RecordedTelemetryEvent
import com.siam.dmiatrl.harvester.RecordingStatus
import com.siam.dmiatrl.harvester.TrajectoryFormatter
import com.siam.dmiatrl.rule.RuleDirection
import com.siam.dmiatrl.ui.theme.BearRed
import com.siam.dmiatrl.ui.theme.BullGreen
import com.siam.dmiatrl.ui.theme.TabularNumStyle
import com.siam.dmiatrl.ui.theme.WarnAmber
import com.siam.dmiatrl.ui.utils.FormatUtils
import java.util.Locale

/**
 * Dedicated live trigger feed mirroring PerpRadarScanner's **Events** tab:
 * symbol search, rule filter, `symbol · TF · ruleName vN`, timestamp, matched conditions,
 * and expandable pre-trigger / trigger timeline.
 */
@Composable
fun EventsTab(
    events: List<RecordedTelemetryEvent>,
    modifier: Modifier = Modifier
) {
    var symbolQuery by remember { mutableStateOf("") }
    var selectedRuleFilter by remember { mutableStateOf<String?>(null) }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var dialogEvent by remember { mutableStateOf<RecordedTelemetryEvent?>(null) }

    val ruleNames = remember(events) {
        events.mapNotNull { it.ruleName?.takeIf { n -> n.isNotBlank() } }.distinct().sorted()
    }

    val filtered = remember(events, symbolQuery, selectedRuleFilter) {
        val q = symbolQuery.trim().uppercase(Locale.US)
        events.filter { e ->
            (q.isEmpty() || e.symbol.uppercase(Locale.US).contains(q)) &&
                (selectedRuleFilter == null || e.ruleName == selectedRuleFilter)
        }.sortedByDescending { it.triggerTimestampMs }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        OutlinedTextField(
            value = symbolQuery,
            onValueChange = { symbolQuery = it },
            placeholder = { Text("Search symbol (e.g. BTCUSDT)…") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        if (ruleNames.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = selectedRuleFilter == null,
                    onClick = { selectedRuleFilter = null },
                    label = { Text("All Rules", style = MaterialTheme.typography.labelSmall) }
                )
                ruleNames.forEach { rn ->
                    FilterChip(
                        selected = selectedRuleFilter == rn,
                        onClick = { selectedRuleFilter = if (selectedRuleFilter == rn) null else rn },
                        label = { Text(rn, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("No trigger events yet", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Start a Capture When session on a saved rule or run Capture Now from ML Harvest.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filtered, key = { it.eventId }) { ev ->
                    val expanded = expandedId == ev.eventId
                    val dirColor = when (ev.direction) {
                        RuleDirection.BULLISH -> BullGreen
                        RuleDirection.BEARISH -> BearRed
                        else -> MaterialTheme.colorScheme.primary
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { expandedId = if (expanded) null else ev.eventId }
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${ev.symbol} · ${ev.timeframe.label}",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                                )
                                ev.direction?.let { BadgePill(it.label, dirColor) }
                                BadgePill(
                                    ev.recordingStatus.label,
                                    if (ev.recordingStatus == RecordingStatus.INTERRUPTED) WarnAmber else BullGreen
                                )
                                Spacer(modifier = Modifier.weight(1f))
                                Text(
                                    text = ev.ruleRevision?.let { "v$it" } ?: "NOW",
                                    style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Text(
                                text = (ev.ruleName ?: ev.sourceType.label) + " · " + FormatUtils.formatTimestampUtc(ev.triggerTimestampMs),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "pre=${ev.preTriggerPoints.size} · post=${ev.postTriggerPoints.size} · ${ev.availability.label}" +
                                    (if (ev.missingFields.isNotEmpty()) " · ${ev.missingFields.size} missing" else ""),
                                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                                color = if (ev.missingFields.isNotEmpty()) WarnAmber else MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            AnimatedVisibility(visible = expanded) {
                                val rows = remember(ev.eventId, ev.preTriggerPoints, ev.postTriggerPoints) {
                                    TrajectoryFormatter.formatRows(ev)
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                                    rows.take(8).forEach { r ->
                                        Text(
                                            text = "${r.stepLabel}  px=${r.priceText}  S/T/I/C=${r.scoresText}  OI=${r.oiDeltaText}  FL=${r.flowText} (${r.buySellText})",
                                            style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                                            color = if (r.isTriggerRow) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End
                                    ) {
                                        OutlinedButton(onClick = { dialogEvent = ev }) {
                                            Text("Full Trajectory", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val target = dialogEvent
    if (target != null) {
        TrajectoryDialog(event = target, onDismiss = { dialogEvent = null })
    }
}
