package com.siam.dmiatrl.ui.rules

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.siam.dmiatrl.rule.InspectedFieldItem
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleDirection
import com.siam.dmiatrl.rule.TrajectoryRowObservation
import com.siam.dmiatrl.rule.TrajectoryRowSelector
import java.util.Locale

private enum class InspectorMode(val label: String) {
    INSPECT("INSPECT TELEMETRY"),
    CREATE_RULE("CREATE RULE FROM ROW")
}

/**
 * Dark terminal Telemetry Inspector & user-controlled Rule Draft creator for any single
 * trajectory row (`t-N`, `t0`, or `t+N`) or single History row.
 *
 * - Auto-selects ALL available, rule-compatible fields on that exact row once opened.
 * - Unsupported/unavailable/indicator fields may be inspected, never selected as conditions.
 * - Provides Select All Compatible and Clear Selection independent of search filtering.
 * - Direction is strictly user-chosen (defaults `NEUTRAL`, never inferred from event/outcome).
 * - Draft is always created with `enabled = false`.
 */
@Composable
fun RowTelemetryInspectorDialog(
    observation: TrajectoryRowObservation,
    onCreateRuleDraft: (ResearchRule) -> Unit,
    onDismiss: () -> Unit
) {
    val allFields = remember(observation) { TrajectoryRowSelector.buildInspectedFields(observation) }
    val compatibleIds = remember(allFields) { TrajectoryRowSelector.compatibleFieldIds(allFields) }

    var mode by remember { mutableStateOf(InspectorMode.INSPECT) }
    var searchQuery by remember { mutableStateOf("") }
    var availableOnly by remember { mutableStateOf(true) }
    var selectedFieldIds by remember(
        observation.eventId,
        observation.observationId,
        observation.stepOffset,
        observation.timestampMs
    ) { mutableStateOf(compatibleIds) }
    var direction by remember { mutableStateOf(RuleDirection.NEUTRAL) }
    val filteredGrouped = remember(allFields, searchQuery, availableOnly, mode) {
        val q = searchQuery.trim().lowercase(Locale.US)
        allFields
            .filter { item ->
                val visPass = if (mode == InspectorMode.CREATE_RULE) {
                    item.isAvailable
                } else {
                    !availableOnly || item.isAvailable
                }
                val qPass = q.isEmpty() ||
                    item.label.lowercase(Locale.US).contains(q) ||
                    item.fieldId.lowercase(Locale.US).contains(q) ||
                    item.group.lowercase(Locale.US).contains(q)
                visPass && qPass
            }
            .groupBy { it.group }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.88f),
            shape = RoundedCornerShape(14.dp),
            color = TerminalPalette.SheetBg,
            border = BorderStroke(1.dp, TerminalPalette.Border)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(TerminalPalette.PanelBg)
                        .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = observation.symbol,
                                color = TerminalPalette.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            TerminalPill(observation.timeframe.label, TerminalPalette.Blue)
                            TerminalPill(observation.relativeStepLabel, TerminalPalette.Cyan, filled = observation.stepOffset == 0)
                            TerminalPill(observation.availability.label, TerminalPalette.Amber)
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Close", tint = TerminalPalette.TextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                    Text(
                        text = "${formatTerminalTs(observation.timestampMs)} · ${observation.sourceType.label} · ${if (observation.isClosed) "CLOSED" else "LIVE"}",
                        style = TerminalNumStyle.copy(color = TerminalPalette.TextSecondary, fontSize = 10.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "ID: ${observation.observationId ?: observation.eventId}",
                        style = TerminalNumStyle.copy(color = TerminalPalette.Muted, fontSize = 9.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    // Mode buttons: INSPECT TELEMETRY | CREATE RULE FROM ROW
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        InspectorMode.entries.forEach { m ->
                            TerminalFilterPill(
                                text = m.label,
                                selected = mode == m,
                                accent = if (m == InspectorMode.CREATE_RULE) TerminalPalette.Green else TerminalPalette.Cyan,
                                onClick = { mode = m }
                            )
                        }
                    }
                }
                HorizontalDivider(color = TerminalPalette.Border)

                // Search + Controls
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TerminalSearchBar(
                        query = searchQuery,
                        placeholder = "Search measurements…",
                        onQueryChange = { searchQuery = it }
                    )
                    if (mode == InspectorMode.INSPECT) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            TerminalFilterPill("Available Only", availableOnly, TerminalPalette.Cyan) { availableOnly = true }
                            TerminalFilterPill("Show All (incl. Missing)", !availableOnly, TerminalPalette.Muted) { availableOnly = false }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("Direction:", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            RuleDirection.entries.forEach { d ->
                                val ac = when (d) {
                                    RuleDirection.BULLISH -> TerminalPalette.Green
                                    RuleDirection.BEARISH -> TerminalPalette.Coral
                                    RuleDirection.NEUTRAL -> TerminalPalette.Blue
                                }
                                TerminalFilterPill(d.label, direction == d, ac) { direction = d }
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            TerminalActionButton(
                                text = "Select All Compatible (${compatibleIds.size})",
                                accent = TerminalPalette.Green,
                                enabled = selectedFieldIds.size < compatibleIds.size,
                                onClick = { selectedFieldIds = compatibleIds }
                            )
                            TerminalActionButton(
                                text = "Clear Selection",
                                accent = TerminalPalette.Coral,
                                enabled = selectedFieldIds.isNotEmpty(),
                                onClick = { selectedFieldIds = emptySet() }
                            )
                        }
                        Text(
                            text = "All ${compatibleIds.size} compatible field(s) auto-selected. Uncheck any to exclude. Search filters view only without changing selections. Draft stays disabled.",
                            color = TerminalPalette.Muted,
                            fontSize = 10.sp
                        )
                    }
                }
                HorizontalDivider(color = TerminalPalette.BorderSubtle)

                // Field List
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (filteredGrouped.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 28.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("No matching measurements on this row.", color = TerminalPalette.Muted, fontSize = 12.sp)
                            }
                        }
                    } else {
                        filteredGrouped.forEach { (groupName, fields) ->
                            item(key = "grp-$groupName") {
                                Text(
                                    text = groupName.uppercase(Locale.US),
                                    color = TerminalPalette.Cyan,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.5.sp,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                                )
                            }
                            items(fields, key = { it.fieldId }) { item ->
                                InspectedFieldRow(
                                    item = item,
                                    selectable = mode == InspectorMode.CREATE_RULE && item.isRuleCompatible,
                                    checked = item.fieldId in selectedFieldIds,
                                    onToggle = {
                                        if (item.isRuleCompatible) {
                                            selectedFieldIds = if (item.fieldId in selectedFieldIds) {
                                                selectedFieldIds - item.fieldId
                                            } else {
                                                selectedFieldIds + item.fieldId
                                            }
                                        }
                                    }
                                )
                                HorizontalDivider(color = TerminalPalette.BorderSubtle)
                            }
                        }
                    }
                    item { Spacer(modifier = Modifier.height(8.dp)) }
                }

                HorizontalDivider(color = TerminalPalette.Border)
                // Footer Action Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(TerminalPalette.PanelBg)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (mode == InspectorMode.CREATE_RULE) {
                            "${selectedFieldIds.size} selected · ${direction.label}"
                        } else {
                            "${allFields.count { it.isAvailable }} available · ${allFields.count { it.isRuleCompatible }} rule-ready"
                        },
                        style = TerminalNumStyle.copy(color = TerminalPalette.TextSecondary, fontSize = 11.sp)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TerminalActionButton("Close", onClick = onDismiss)
                        if (mode == InspectorMode.INSPECT) {
                            TerminalPrimaryButton(
                                text = "Create Rule From Row",
                                onClick = { mode = InspectorMode.CREATE_RULE }
                            )
                        } else {
                            TerminalPrimaryButton(
                                text = "Open in Builder (${selectedFieldIds.size})",
                                enabled = true,
                                onClick = {
                                    val draft = TrajectoryRowSelector.buildDraftRuleFromObservation(
                                        obs = observation,
                                        selectedFieldIds = selectedFieldIds,
                                        direction = direction
                                    )
                                    onCreateRuleDraft(draft)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InspectedFieldRow(
    item: InspectedFieldItem,
    selectable: Boolean,
    checked: Boolean,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = selectable) { onToggle() }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selectable) {
            Checkbox(
                checked = checked,
                onCheckedChange = { onToggle() },
                colors = CheckboxDefaults.colors(
                    checkedColor = TerminalPalette.Green,
                    uncheckedColor = TerminalPalette.Muted,
                    checkmarkColor = TerminalPalette.SheetBg
                ),
                modifier = Modifier.size(28.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = item.label,
                    color = if (item.isAvailable) TerminalPalette.TextPrimary else TerminalPalette.Muted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.unit.isNotEmpty()) {
                    Text(text = "(${item.unit})", color = TerminalPalette.Muted, fontSize = 10.sp)
                }
            }
            Text(
                text = item.fieldId,
                color = TerminalPalette.Muted,
                fontSize = 9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!item.isRuleCompatible && item.incompatibleReason != null) {
                Text(
                    text = item.incompatibleReason,
                    color = TerminalPalette.Amber,
                    fontSize = 9.sp
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = item.actualValueDisplay ?: "Unavailable",
                style = TerminalNumStyle.copy(
                    color = if (item.isAvailable) TerminalPalette.TextPrimary else TerminalPalette.Muted,
                    fontSize = 11.sp,
                    fontWeight = if (item.isAvailable) FontWeight.Bold else FontWeight.Normal
                )
            )
            TerminalPill(
                text = if (item.isRuleCompatible) "RULE OK" else "INSPECT",
                accent = if (item.isRuleCompatible) TerminalPalette.Green else TerminalPalette.Muted
            )
        }
    }
}
