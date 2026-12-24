package com.siam.dmiatrl.ui.rules

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.harvester.HarvestSessionConfig
import com.siam.dmiatrl.harvester.HarvestSessionMode
import com.siam.dmiatrl.harvester.HarvestSessionState
import com.siam.dmiatrl.harvester.HarvestSessionStatus
import com.siam.dmiatrl.harvester.HarvesterStorageStats
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleSkipSnapshot
import com.siam.dmiatrl.rule.SavedRuleRecord
import com.siam.dmiatrl.ui.theme.BearRed
import com.siam.dmiatrl.ui.theme.BullGreen
import com.siam.dmiatrl.ui.theme.TabularNumStyle
import com.siam.dmiatrl.ui.theme.WarnAmber
import com.siam.dmiatrl.ui.utils.FormatUtils
import java.util.Locale

/**
 * User-controlled Harvester console supporting:
 * - **Capture Now** (explicit single snapshot of available native telemetry, zero RAVV)
 * - **Capture When** (rule-triggered bounded recording with pre/post trajectories)
 * - **Independent Harvest** (isolated background native telemetry capture)
 */
@Composable
fun HarvestTab(
    currentSymbol: String,
    currentTimeframe: Timeframe,
    hasLiveTelemetry: Boolean,
    rules: List<SavedRuleRecord>,
    sessions: List<HarvestSessionState>,
    storageStats: HarvesterStorageStats,
    skipSnapshots: Map<String, RuleSkipSnapshot> = emptyMap(),
    diskLowWarning: String? = null,
    lastNotice: String?,
    onCaptureNow: () -> Unit,
    onStartCaptureWhen: (ResearchRule, List<String>, List<Timeframe>, HarvestSessionConfig) -> Unit,
    onStartIndependent: (List<String>, List<Timeframe>, HarvestSessionConfig) -> Unit,
    onStopSession: (String) -> Unit,
    onPruneIndependent: (Int) -> Unit,
    onExportCsv: () -> Unit,
    onExportJson: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showCaptureWhenDialog by remember { mutableStateOf(false) }
    var showIndependentDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = WarnAmber.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, WarnAmber.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Process-lifetime scope: Capture When and Independent Harvest run while DMIATRL is alive. " +
                        "If Android kills the process, active sessions are marked INTERRUPTED on next startup. " +
                        "Only verified Card 1–9 telemetry (scanner.*) is recorded — chart indicators (RAVV/TSI/RIT) and synthetic CSV rows are excluded.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        if (diskLowWarning != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = BearRed.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, BearRed.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = diskLowWarning,
                        style = MaterialTheme.typography.labelSmall,
                        color = BearRed,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }

        if (lastNotice != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = lastNotice,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }

        item {
            // Controls Card
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Controls · $currentSymbol ${currentTimeframe.label}",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onCaptureNow,
                            enabled = hasLiveTelemetry,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Capture Now", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(
                            onClick = { showCaptureWhenDialog = true },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Capture When", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    OutlinedButton(
                        onClick = { showIndependentDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Start Independent Harvest (Isolated Table)", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        item {
            // Storage & Exports Card
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Harvester Storage (Isolated from Scanner CSV)",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        StatMini("Rule / Manual", "${storageStats.ruleEventCount}")
                        StatMini("Independent", "${storageStats.independentObsCount}")
                        StatMini("Sessions", "${storageStats.sessionCount}")
                        StatMini("DB Size", formatBytes(storageStats.dbSizeBytes))
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(onClick = onExportCsv, modifier = Modifier.weight(1f)) {
                            Text("Export CSV", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(onClick = onExportJson, modifier = Modifier.weight(1f)) {
                            Text("Export JSON", style = MaterialTheme.typography.labelSmall)
                        }
                        TextButton(onClick = { onPruneIndependent(30) }) {
                            Text("Prune >30d", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Sessions (${sessions.size})",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        if (sessions.isEmpty()) {
            item {
                Text(
                    text = "No monitoring sessions started yet. Use Capture When or Independent Harvest above.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(sessions, key = { it.sessionId }) { s ->
                val statusColor = when (s.status) {
                    HarvestSessionStatus.RUNNING -> BullGreen
                    HarvestSessionStatus.INTERRUPTED -> WarnAmber
                    HarvestSessionStatus.STOPPED -> MaterialTheme.colorScheme.onSurfaceVariant
                    HarvestSessionStatus.COMPLETED -> MaterialTheme.colorScheme.primary
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (s.mode == HarvestSessionMode.CAPTURE_WHEN) {
                                        "Capture When · ${s.ruleName ?: s.ruleId ?: "Rule"} (rev ${s.ruleRevision ?: "?"})"
                                    } else {
                                        "Independent Harvest"
                                    },
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                                )
                                Text(
                                    text = "${s.symbols.joinToString(", ").ifEmpty { "All" }} · ${s.timeframes.joinToString(", ") { it.label }.ifEmpty { "All TFs" }}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            BadgePill(s.status.label, statusColor)
                        }
                        Text(
                            text = "Recorded: ${s.recordedCount} · Pre/Post: ${s.config.preTriggerPoints}/${s.config.postTriggerPoints} · Interval: ${s.config.samplingIntervalMs / 1000L}s · Started ${FormatUtils.formatTimestampUtc(s.startedAtMs)}",
                            style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (s.mode == HarvestSessionMode.CAPTURE_WHEN && s.ruleId != null) {
                            val skipSnap = skipSnapshots[s.ruleId]
                            if (skipSnap != null && skipSnap.totalSkips > 0L) {
                                Text(
                                    text = "Skips: ${skipSnap.compactSummary()}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = WarnAmber
                                )
                            }
                        }
                        if (s.interruptedReason != null) {
                            Text(
                                text = s.interruptedReason,
                                style = MaterialTheme.typography.labelSmall,
                                color = WarnAmber
                            )
                        }
                        if (s.status == HarvestSessionStatus.RUNNING) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = { onStopSession(s.sessionId) }) {
                                    Text("Stop Session", color = BearRed)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCaptureWhenDialog) {
        val validRules = remember(rules) { rules.mapNotNull { it.rule }.filter { it.activeConditionCount > 0 } }
        CaptureWhenDialog(
            validRules = validRules,
            defaultSymbol = currentSymbol,
            defaultTimeframe = currentTimeframe,
            onStart = { rule, syms, tfs, cfg ->
                onStartCaptureWhen(rule, syms, tfs, cfg)
                showCaptureWhenDialog = false
            },
            onDismiss = { showCaptureWhenDialog = false }
        )
    }

    if (showIndependentDialog) {
        IndependentHarvestDialog(
            defaultSymbol = currentSymbol,
            defaultTimeframe = currentTimeframe,
            onStart = { syms, tfs, cfg ->
                onStartIndependent(syms, tfs, cfg)
                showIndependentDialog = false
            },
            onDismiss = { showIndependentDialog = false }
        )
    }
}

@Composable
private fun CaptureWhenDialog(
    validRules: List<ResearchRule>,
    defaultSymbol: String,
    defaultTimeframe: Timeframe,
    onStart: (ResearchRule, List<String>, List<Timeframe>, HarvestSessionConfig) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedRule by remember { mutableStateOf(validRules.firstOrNull()) }
    var ruleMenuOpen by remember { mutableStateOf(false) }
    var symbolInput by remember { mutableStateOf(defaultSymbol) }
    var preInput by remember { mutableStateOf("5") }
    var postInput by remember { mutableStateOf("5") }
    var cooldownInput by remember { mutableStateOf("3") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Start Capture When") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (validRules.isEmpty()) {
                    Text("No saved rules with active conditions yet. Create and save a rule first.")
                } else {
                    OutlinedButton(onClick = { ruleMenuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(selectedRule?.let { "${it.name} (rev ${it.revision})" } ?: "Select rule")
                    }
                    DropdownMenu(expanded = ruleMenuOpen, onDismissRequest = { ruleMenuOpen = false }) {
                        validRules.forEach { r ->
                            DropdownMenuItem(
                                text = { Text("${r.name} · ${r.direction.label} (rev ${r.revision})") },
                                onClick = {
                                    selectedRule = r
                                    cooldownInput = r.cooldownScans.toString()
                                    ruleMenuOpen = false
                                }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = symbolInput,
                        onValueChange = { symbolInput = it },
                        label = { Text("Symbols (comma-separated)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = preInput,
                            onValueChange = { preInput = it },
                            label = { Text("Pre pts") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = postInput,
                            onValueChange = { postInput = it },
                            label = { Text("Post pts") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = cooldownInput,
                            onValueChange = { cooldownInput = it },
                            label = { Text("Cooldown") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text(
                        text = "Timeframe: ${defaultTimeframe.label} · Limits bounded (0–30 pts).",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            if (selectedRule != null) {
                TextButton(onClick = {
                    val syms = symbolInput.split(",").map { it.trim().uppercase() }.filter { it.isNotEmpty() }
                    val cfg = HarvestSessionConfig(
                        preTriggerPoints = preInput.toIntOrNull() ?: 5,
                        postTriggerPoints = postInput.toIntOrNull() ?: 5,
                        cooldownScans = cooldownInput.toIntOrNull() ?: 3
                    ).bounded()
                    onStart(selectedRule!!, syms, listOf(defaultTimeframe), cfg)
                }) { Text("Start") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun IndependentHarvestDialog(
    defaultSymbol: String,
    defaultTimeframe: Timeframe,
    onStart: (List<String>, List<Timeframe>, HarvestSessionConfig) -> Unit,
    onDismiss: () -> Unit
) {
    var symbolInput by remember { mutableStateOf(defaultSymbol) }
    var intervalSecInput by remember { mutableStateOf("15") }
    var retentionInput by remember { mutableStateOf("30") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Start Independent Harvest") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Records ordinary market observations separately from rule triggers and Scanner imports.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = symbolInput,
                    onValueChange = { symbolInput = it },
                    label = { Text("Symbols (comma-separated)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = intervalSecInput,
                        onValueChange = { intervalSecInput = it },
                        label = { Text("Interval (sec, min 5)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = retentionInput,
                        onValueChange = { retentionInput = it },
                        label = { Text("Retention (days)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val syms = symbolInput.split(",").map { it.trim().uppercase() }.filter { it.isNotEmpty() }
                val cfg = HarvestSessionConfig(
                    samplingIntervalMs = ((intervalSecInput.toLongOrNull() ?: 15L) * 1000L),
                    retentionDays = retentionInput.toIntOrNull() ?: 30
                ).bounded()
                onStart(syms, listOf(defaultTimeframe), cfg)
            }) { Text("Start") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun StatMini(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.labelLarge.merge(TabularNumStyle).copy(fontWeight = FontWeight.Bold))
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_048_576L -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
    bytes >= 1_024L -> String.format(Locale.US, "%.1f KB", bytes / 1_024.0)
    else -> "$bytes B"
}
