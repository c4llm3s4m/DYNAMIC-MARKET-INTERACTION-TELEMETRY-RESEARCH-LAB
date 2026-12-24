package com.siam.dmiatrl.ui.rules

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleDirection
import com.siam.dmiatrl.rule.RuleRevisionSnapshot
import com.siam.dmiatrl.rule.RuleSkipSnapshot
import com.siam.dmiatrl.rule.SavedRuleRecord
import com.siam.dmiatrl.ui.theme.BearRed
import com.siam.dmiatrl.ui.theme.BullGreen
import com.siam.dmiatrl.ui.theme.WarnAmber
import com.siam.dmiatrl.ui.utils.FormatUtils

/**
 * Saved Rules manager displaying Draft / Enabled / Disabled state, direction & scope,
 * associated recorded event counts, Edit/Duplicate/Delete, and immutable Revision History.
 */
@Composable
fun MyRulesTab(
    rules: List<SavedRuleRecord>,
    eventCountsByRuleId: Map<String, Int>,
    skipSnapshots: Map<String, RuleSkipSnapshot> = emptyMap(),
    onEditRule: (ResearchRule) -> Unit,
    onToggleEnabled: (String, Boolean) -> Unit,
    onDuplicateRule: (String) -> Unit,
    onDeleteRule: (String) -> Unit,
    onLoadRevisions: suspend (String) -> List<RuleRevisionSnapshot>,
    onOpenCreate: () -> Unit,
    modifier: Modifier = Modifier
) {
    var pendingDelete by remember { mutableStateOf<SavedRuleRecord?>(null) }
    var inspectingRevisionsFor by remember { mutableStateOf<SavedRuleRecord?>(null) }
    var revisions by remember { mutableStateOf<List<RuleRevisionSnapshot>>(emptyList()) }

    LaunchedEffect(inspectingRevisionsFor) {
        val target = inspectingRevisionsFor
        revisions = if (target != null) onLoadRevisions(target.id) else emptyList()
    }

    if (rules.isEmpty()) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "No saved rules yet",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Create a rule using Visual sliders, strict JSON, or Historical telemetry selection.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(onClick = onOpenCreate) { Text("Create Rule") }
        }
        return
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(rules, key = { it.id }) { rec ->
            val r = rec.rule
            val statusLabel = r?.statusLabel ?: "Malformed"
            val statusColor = when (statusLabel) {
                "Enabled" -> BullGreen
                "Draft" -> WarnAmber
                "Malformed" -> BearRed
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            val dirColor = when (r?.direction) {
                RuleDirection.BULLISH -> BullGreen
                RuleDirection.BEARISH -> BearRed
                else -> MaterialTheme.colorScheme.primary
            }
            val evCount = eventCountsByRuleId[rec.id] ?: 0

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = rec.name,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "rev ${rec.revision} · ${r?.symbolScope ?: "All"} · ${r?.timeframeScope?.label ?: "All TFs"} · ${r?.activeConditionCount ?: 0} cond · $evCount recorded",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (r != null) {
                            Switch(
                                checked = rec.enabled,
                                onCheckedChange = { onToggleEnabled(rec.id, it) }
                            )
                        } else {
                            // Hard-block enabling malformed rules.
                            Switch(
                                checked = false,
                                onCheckedChange = {},
                                enabled = false
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        BadgePill(statusLabel, statusColor)
                        if (r != null) BadgePill(r.direction.label, dirColor)
                    }

                    val skipSnap = skipSnapshots[rec.id]
                    if (skipSnap != null && skipSnap.totalSkips > 0L) {
                        Text(
                            text = "Skips: ${skipSnap.compactSummary()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = WarnAmber
                        )
                    }

                    if (rec.parseError != null) {
                        Text(
                            text = "Blocked (malformed): ${rec.parseError}",
                            style = MaterialTheme.typography.labelSmall,
                            color = BearRed
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (r != null) {
                            OutlinedButton(onClick = { onEditRule(r) }) {
                                Text("Edit", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(onClick = { onDuplicateRule(rec.id) }) {
                                Text("Copy", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(onClick = { inspectingRevisionsFor = rec }) {
                                Text("Revisions", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        TextButton(onClick = { pendingDelete = rec }) {
                            Text("Delete", color = BearRed, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }

    val del = pendingDelete
    if (del != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete Rule?") },
            text = { Text("Delete '${del.name}' from active rules? Previously recorded events retain their immutable revision snapshots.") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteRule(del.id)
                    pendingDelete = null
                }) { Text("Delete", color = BearRed) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            }
        )
    }

    val revTarget = inspectingRevisionsFor
    if (revTarget != null) {
        AlertDialog(
            onDismissRequest = { inspectingRevisionsFor = null },
            title = { Text("Immutable Revisions · ${revTarget.name}") },
            text = {
                if (revisions.isEmpty()) {
                    Text("No archived revisions recorded yet.")
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(revisions, key = { "${it.ruleId}-${it.revision}" }) { snap ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "rev ${snap.revision}",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = FormatUtils.formatTimestampUtc(snap.savedAtMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = "${snap.rule.direction.label} · ${snap.rule.activeConditionCount} active condition(s) · cooldown ${snap.rule.cooldownScans}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                snap.rule.groups.flatMap { it.conditions }.take(5).forEach { c ->
                                    Text(
                                        text = "  • ${c.fieldId} ${c.operator.symbol} ${c.numericValue ?: c.enumValue ?: c.booleanValue ?: "${c.minValue}..${c.maxValue}"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { inspectingRevisionsFor = null }) { Text("Close") }
            }
        )
    }
}

@Composable
internal fun BadgePill(text: String, color: androidx.compose.ui.graphics.Color) {
    Surface(
        color = color.copy(alpha = 0.14f),
        shape = RoundedCornerShape(4.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = color,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}
