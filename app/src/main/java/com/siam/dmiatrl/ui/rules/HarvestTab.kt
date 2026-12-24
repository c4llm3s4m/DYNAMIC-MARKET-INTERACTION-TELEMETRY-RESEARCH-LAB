package com.siam.dmiatrl.ui.rules

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.harvester.HarvestSessionConfig
import com.siam.dmiatrl.harvester.HarvestSessionMode
import com.siam.dmiatrl.harvester.HarvestSessionState
import com.siam.dmiatrl.harvester.HarvestSessionStatus
import com.siam.dmiatrl.harvester.HarvesterStorageStats
import com.siam.dmiatrl.harvester.ScanStatusSnapshot
import com.siam.dmiatrl.harvester.UniverseMode
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleSkipSnapshot
import com.siam.dmiatrl.rule.SavedRuleRecord
import java.util.Locale

/**
 * Dark trading terminal **ML Harvest** tab matching PerpRadarScanner's visual system.
 */
@Composable
fun HarvestTab(
    currentSymbol: String,
    currentTimeframe: Timeframe,
    hasLiveTelemetry: Boolean,
    rules: List<SavedRuleRecord>,
    sessions: List<HarvestSessionState>,
    storageStats: HarvesterStorageStats,
    universeMode: UniverseMode = UniverseMode.CHART_ONLY,
    customSymbols: List<String> = emptyList(),
    scanStatus: ScanStatusSnapshot = ScanStatusSnapshot(),
    onSetUniverseMode: (UniverseMode) -> Unit = {},
    onSetCustomSymbols: (List<String>) -> Unit = {},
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
            .background(TerminalPalette.SheetBg)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = TerminalPalette.Amber.copy(alpha = 0.08f),
                border = BorderStroke(1.dp, TerminalPalette.Amber.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Process-lifetime scope: sessions run while DMIATRL is alive (marked INTERRUPTED if killed). " +
                        "Only Card 1–9 telemetry (scanner.*) is recorded — chart indicators (RAVV/TSI/RIT) are excluded.",
                    color = TerminalPalette.TextSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        if (diskLowWarning != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = TerminalPalette.Coral.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, TerminalPalette.Coral.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = diskLowWarning,
                        color = TerminalPalette.Coral,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }

        if (lastNotice != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = TerminalPalette.Cyan.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, TerminalPalette.Cyan.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = lastNotice,
                        color = TerminalPalette.Cyan,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }

        item {
            // Universe Selector Card (controls global background scan loop)
            var customInput by remember(customSymbols) { mutableStateOf(customSymbols.joinToString(", ")) }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = TerminalPalette.CardBg,
                border = BorderStroke(1.dp, TerminalPalette.Border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("SCAN UNIVERSE", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
                        TerminalPill(
                            text = "${scanStatus.usedWeight1m}/${scanStatus.limit1m} wt",
                            accent = if (scanStatus.usedWeight1m > 1800) TerminalPalette.Amber else TerminalPalette.Green
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        UniverseMode.entries.forEach { m ->
                            TerminalFilterPill(
                                text = m.label,
                                selected = universeMode == m,
                                accent = if (m == UniverseMode.CHART_ONLY) TerminalPalette.Blue else TerminalPalette.Cyan,
                                onClick = { onSetUniverseMode(m) }
                            )
                        }
                    }
                    if (universeMode == UniverseMode.CUSTOM_SYMBOLS) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedTextField(
                                value = customInput,
                                onValueChange = { customInput = it },
                                label = { Text("Pinned symbols (comma-separated)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            TerminalPrimaryButton(
                                text = "Apply",
                                onClick = {
                                    onSetCustomSymbols(
                                        customInput.split(",").map { it.trim().uppercase() }.filter { it.isNotEmpty() }
                                    )
                                }
                            )
                        }
                    }
                    Text(
                        text = "Enabled rules auto-scan this universe (single source of truth). Wildcard (All TFs) rules evaluate on chart TF only. PENDING outcomes stay pinned even if outside Top 20.",
                        color = TerminalPalette.Muted,
                        fontSize = 10.sp
                    )
                }
            }
        }

        item {
            // Controls Card
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = TerminalPalette.CardBg,
                border = BorderStroke(1.dp, TerminalPalette.Border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("CONTROLS", color = TerminalPalette.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
                        TerminalPill("$currentSymbol · ${currentTimeframe.label}", TerminalPalette.Blue)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TerminalPrimaryButton(
                            text = "Capture Now",
                            enabled = hasLiveTelemetry,
                            onClick = onCaptureNow,
                            modifier = Modifier.weight(1f)
                        )
                        TerminalActionButton(
                            text = "Capture When",
                            accent = TerminalPalette.Cyan,
                            onClick = { showCaptureWhenDialog = true },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    TerminalActionButton(
                        text = "Start Independent Harvest (Isolated Table)",
                        accent = TerminalPalette.Green,
                        onClick = { showIndependentDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        item {
            // Storage KPI Card
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = TerminalPalette.CardBg,
                border = BorderStroke(1.dp, TerminalPalette.Border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "HARVESTER STORAGE · ISOLATED FROM SCANNER CSV",
                        color = TerminalPalette.Muted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.4.sp
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        StatMini("RULE/NOW", "${storageStats.ruleEventCount}", TerminalPalette.Cyan)
                        StatMini("INDEP", "${storageStats.independentObsCount}", TerminalPalette.Green)
                        StatMini("SESSIONS", "${storageStats.sessionCount}")
                        StatMini("DB SIZE", formatBytes(storageStats.dbSizeBytes), TerminalPalette.Amber)
                    }
                    HorizontalDivider(color = TerminalPalette.BorderSubtle)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TerminalActionButton("Export CSV", accent = TerminalPalette.TextPrimary, onClick = onExportCsv, modifier = Modifier.weight(1f))
                        TerminalActionButton("Export JSON", accent = TerminalPalette.TextPrimary, onClick = onExportJson, modifier = Modifier.weight(1f))
                        TerminalActionButton("Prune >30d", accent = TerminalPalette.Coral, onClick = { onPruneIndependent(30) })
                    }
                }
            }
        }

        item {
            Text(
                text = "SESSIONS (${sessions.size})",
                color = TerminalPalette.Muted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        if (sessions.isEmpty()) {
            item {
                Text(
                    text = "No monitoring sessions started yet. Use Capture When or Independent Harvest above.",
                    color = TerminalPalette.Muted,
                    fontSize = 12.sp
                )
            }
        } else {
            items(sessions, key = { it.sessionId }) { s ->
                val statusColor = when (s.status) {
                    HarvestSessionStatus.RUNNING -> TerminalPalette.Green
                    HarvestSessionStatus.INTERRUPTED -> TerminalPalette.Amber
                    HarvestSessionStatus.STOPPED -> TerminalPalette.Muted
                    HarvestSessionStatus.COMPLETED -> TerminalPalette.Blue
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = TerminalPalette.CardBg,
                    border = BorderStroke(1.dp, if (s.status == HarvestSessionStatus.RUNNING) TerminalPalette.Green.copy(alpha = 0.45f) else TerminalPalette.Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (s.mode == HarvestSessionMode.CAPTURE_WHEN) {
                                        "${s.ruleName ?: s.ruleId ?: "Rule"} v${s.ruleRevision ?: "?"}"
                                    } else {
                                        "Independent Harvest"
                                    },
                                    color = TerminalPalette.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${s.symbols.joinToString(", ").ifEmpty { "ALL" }} · ${s.timeframes.joinToString(", ") { it.label }.ifEmpty { "ALL TFs" }}",
                                    color = TerminalPalette.TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            TerminalPill(s.status.label, statusColor)
                        }
                        Text(
                            text = "Recorded ${s.recordedCount} · Pre/Post ${s.config.preTriggerPoints}/${s.config.postTriggerPoints} · ${s.config.samplingIntervalMs / 1000L}s · ${formatTerminalTs(s.startedAtMs)}",
                            style = TerminalNumStyle.copy(color = TerminalPalette.Muted, fontSize = 10.sp)
                        )
                        if (s.mode == HarvestSessionMode.CAPTURE_WHEN && s.ruleId != null) {
                            val skipSnap = skipSnapshots[s.ruleId]
                            if (skipSnap != null && skipSnap.totalSkips > 0L) {
                                Text(
                                    text = "Skips: ${skipSnap.compactSummary()}",
                                    color = TerminalPalette.Amber,
                                    fontSize = 10.sp
                                )
                            }
                        }
                        if (s.interruptedReason != null) {
                            Text(text = s.interruptedReason, color = TerminalPalette.Amber, fontSize = 10.sp)
                        }
                        if (s.status == HarvestSessionStatus.RUNNING) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TerminalActionButton("Stop Session", accent = TerminalPalette.Coral, onClick = { onStopSession(s.sessionId) })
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
        containerColor = TerminalPalette.CardBg,
        onDismissRequest = onDismiss,
        title = { Text("Start Capture When", color = TerminalPalette.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (validRules.isEmpty()) {
                    Text("No saved rules with active conditions yet. Create and save a rule first.", color = TerminalPalette.TextSecondary)
                } else {
                    OutlinedButton(onClick = { ruleMenuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(selectedRule?.let { "${it.name} (v${it.revision})" } ?: "Select rule", color = TerminalPalette.Cyan)
                    }
                    DropdownMenu(expanded = ruleMenuOpen, onDismissRequest = { ruleMenuOpen = false }) {
                        validRules.forEach { r ->
                            DropdownMenuItem(
                                text = { Text("${r.name} · ${r.direction.label} (v${r.revision})") },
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
                        OutlinedTextField(value = preInput, onValueChange = { preInput = it }, label = { Text("Pre") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = postInput, onValueChange = { postInput = it }, label = { Text("Post") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = cooldownInput, onValueChange = { cooldownInput = it }, label = { Text("CD") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Text("Timeframe: ${defaultTimeframe.label} · Limits bounded (0–30 pts).", color = TerminalPalette.Muted, fontSize = 11.sp)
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
                }) { Text("Start", color = TerminalPalette.Green) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = TerminalPalette.TextSecondary) }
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
        containerColor = TerminalPalette.CardBg,
        onDismissRequest = onDismiss,
        title = { Text("Start Independent Harvest", color = TerminalPalette.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Records ordinary market observations separately from rule triggers and Scanner imports.", color = TerminalPalette.TextSecondary, fontSize = 12.sp)
                OutlinedTextField(value = symbolInput, onValueChange = { symbolInput = it }, label = { Text("Symbols (comma-separated)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = intervalSecInput, onValueChange = { intervalSecInput = it }, label = { Text("Interval s (≥5)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = retentionInput, onValueChange = { retentionInput = it }, label = { Text("Retention d") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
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
            }) { Text("Start", color = TerminalPalette.Green) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = TerminalPalette.TextSecondary) }
        }
    )
}

@Composable
private fun StatMini(label: String, value: String, color: Color = TerminalPalette.TextPrimary) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = TerminalPalette.Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp)
        Spacer(modifier = Modifier.height(2.dp))
        Text(value, style = TerminalNumStyle.copy(color = color, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold))
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_048_576L -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
    bytes >= 1_024L -> String.format(Locale.US, "%.1f KB", bytes / 1_024.0)
    else -> "$bytes B"
}
