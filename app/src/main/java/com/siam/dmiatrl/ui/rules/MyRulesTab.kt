package com.siam.dmiatrl.ui.rules

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleDirection
import com.siam.dmiatrl.rule.RuleRevisionSnapshot
import com.siam.dmiatrl.rule.RuleSkipSnapshot
import com.siam.dmiatrl.rule.SavedRuleRecord

/**
 * Dark trading terminal **Rules** tab matching PerpRadarScanner's visual system.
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
                .background(TerminalPalette.SheetBg)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "NO SAVED RULES",
                color = TerminalPalette.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Create a rule using Visual Builder, strict JSON, or Seed from History.",
                color = TerminalPalette.Muted,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
            TerminalPrimaryButton(text = "+ Create Rule", onClick = onOpenCreate)
        }
        return
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(TerminalPalette.SheetBg)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(rules, key = { it.id }) { rec ->
            val r = rec.rule
            val statusLabel = r?.statusLabel ?: "Malformed"
            val statusColor = when (statusLabel) {
                "Enabled" -> TerminalPalette.Green
                "Draft" -> TerminalPalette.Amber
                "Malformed" -> TerminalPalette.Coral
                else -> TerminalPalette.Muted
            }
            val dirColor = when (r?.direction) {
                RuleDirection.BULLISH -> TerminalPalette.Green
                RuleDirection.BEARISH -> TerminalPalette.Coral
                else -> TerminalPalette.Blue
            }
            val evCount = eventCountsByRuleId[rec.id] ?: 0

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = TerminalPalette.CardBg,
                border = BorderStroke(1.dp, if (rec.enabled && r != null) TerminalPalette.Green.copy(alpha = 0.45f) else TerminalPalette.Border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(11.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = rec.name,
                                    color = TerminalPalette.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                TerminalPill("v${rec.revision}", TerminalPalette.Cyan)
                            }
                            Text(
                                text = "${r?.symbolScope ?: "ALL"} · ${r?.timeframeScope?.label ?: "ALL TFs"} · ${r?.activeConditionCount ?: 0} cond · $evCount events · ${r?.trackOutcomeMinutes ?: 60}m",
                                style = TerminalNumStyle.copy(color = TerminalPalette.TextSecondary, fontSize = 11.sp)
                            )
                        }
                        Switch(
                            checked = rec.enabled && r != null,
                            onCheckedChange = { if (r != null) onToggleEnabled(rec.id, it) },
                            enabled = r != null,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = TerminalPalette.Green,
                                uncheckedThumbColor = TerminalPalette.TextSecondary,
                                uncheckedTrackColor = TerminalPalette.InnerBg,
                                uncheckedBorderColor = TerminalPalette.Border
                            )
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TerminalPill(statusLabel.uppercase(), statusColor)
                        if (r != null) TerminalPill(r.direction.label, dirColor)
                        if (evCount > 0) TerminalPill("$evCount HIT", TerminalPalette.Cyan)
                    }

                    val skipSnap = skipSnapshots[rec.id]
                    if (skipSnap != null && skipSnap.totalSkips > 0L) {
                        Text(
                            text = "Skips: ${skipSnap.compactSummary()}",
                            color = TerminalPalette.Amber,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    if (rec.parseError != null) {
                        Text(
                            text = "Blocked (malformed): ${rec.parseError}",
                            color = TerminalPalette.Coral,
                            fontSize = 10.sp
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (r != null) {
                            TerminalActionButton("Edit", accent = TerminalPalette.TextPrimary, onClick = { onEditRule(r) })
                            TerminalActionButton("Copy", onClick = { onDuplicateRule(rec.id) })
                            TerminalActionButton("Revisions", accent = TerminalPalette.Cyan, onClick = { inspectingRevisionsFor = rec })
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        TerminalActionButton("Delete", accent = TerminalPalette.Coral, onClick = { pendingDelete = rec })
                    }
                }
            }
        }
    }

    val del = pendingDelete
    if (del != null) {
        AlertDialog(
            containerColor = TerminalPalette.CardBg,
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete Rule?", color = TerminalPalette.TextPrimary) },
            text = { Text("Delete '${del.name}' from active rules? Past events and outcomes keep their immutable revision snapshots.", color = TerminalPalette.TextSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteRule(del.id)
                    pendingDelete = null
                }) { Text("Delete", color = TerminalPalette.Coral) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel", color = TerminalPalette.TextSecondary) }
            }
        )
    }

    val revTarget = inspectingRevisionsFor
    if (revTarget != null) {
        AlertDialog(
            containerColor = TerminalPalette.CardBg,
            onDismissRequest = { inspectingRevisionsFor = null },
            title = { Text("Immutable Revisions · ${revTarget.name}", color = TerminalPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold) },
            text = {
                if (revisions.isEmpty()) {
                    Text("No archived revisions recorded yet.", color = TerminalPalette.TextSecondary)
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(revisions, key = { "${it.ruleId}-${it.revision}" }) { snap ->
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TerminalPill("v${snap.revision}", TerminalPalette.Cyan)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = formatTerminalTs(snap.savedAtMs),
                                        style = TerminalNumStyle.copy(color = TerminalPalette.Muted, fontSize = 10.sp)
                                    )
                                }
                                Text(
                                    text = "${snap.rule.direction.label} · ${snap.rule.activeConditionCount} cond · cooldown ${snap.rule.cooldownScans} · ${snap.rule.trackOutcomeMinutes}m",
                                    color = TerminalPalette.TextPrimary,
                                    fontSize = 11.sp
                                )
                                snap.rule.groups.flatMap { it.conditions }.take(5).forEach { c ->
                                    Text(
                                        text = "  • ${c.fieldId} ${c.operator.symbol} ${c.numericValue ?: c.enumValue ?: c.booleanValue ?: "${c.minValue}..${c.maxValue}"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TerminalPalette.TextSecondary
                                    )
                                }
                            }
                            HorizontalDivider(color = TerminalPalette.BorderSubtle)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { inspectingRevisionsFor = null }) { Text("Close", color = TerminalPalette.Cyan) }
            }
        )
    }
}

@Composable
internal fun BadgePill(text: String, color: Color) {
    TerminalPill(text = text, accent = color)
}
