package com.siam.dmiatrl.ui.rules

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import com.siam.dmiatrl.rule.MatchMode
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleCondition
import com.siam.dmiatrl.rule.RuleConditionGroup
import com.siam.dmiatrl.rule.RuleDirection
import com.siam.dmiatrl.rule.RuleLogicOp
import com.siam.dmiatrl.rule.RuleValidationIssue
import com.siam.dmiatrl.rule.ToleranceMode
import com.siam.dmiatrl.rule.ToleranceSpec
import com.siam.dmiatrl.telemetry.ConditionOperator
import com.siam.dmiatrl.telemetry.TelemetryFieldCatalog
import com.siam.dmiatrl.telemetry.TelemetryFieldDef
import com.siam.dmiatrl.telemetry.TelemetryFieldType
import com.siam.dmiatrl.ui.theme.BearRed
import com.siam.dmiatrl.ui.theme.BullGreen
import com.siam.dmiatrl.ui.theme.TabularNumStyle
import com.siam.dmiatrl.ui.theme.WarnAmber
import java.util.Locale
import java.util.UUID

/**
 * Default visual authoring builder for [ResearchRule].
 * Uses strictly verified fields from [TelemetryFieldCatalog] (RAVV is excluded).
 */
@Composable
fun CreateVisualBuilderTab(
    draft: ResearchRule,
    currentSymbol: String,
    currentTimeframe: Timeframe,
    validationIssues: List<RuleValidationIssue>,
    onDraftChange: (ResearchRule) -> Unit,
    modifier: Modifier = Modifier
) {
    var pickingFieldForGroupId by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(4.dp))
            OutlinedTextField(
                value = draft.name,
                onValueChange = { onDraftChange(draft.copy(name = it)) },
                label = { Text("Rule Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        item {
            // Direction hypothesis (NOT a trade signal)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Hypothesis Direction (not a prediction)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RuleDirection.entries.forEach { dir ->
                        val tint = when (dir) {
                            RuleDirection.BULLISH -> BullGreen
                            RuleDirection.BEARISH -> BearRed
                            RuleDirection.NEUTRAL -> MaterialTheme.colorScheme.primary
                        }
                        FilterChip(
                            selected = draft.direction == dir,
                            onClick = { onDraftChange(draft.copy(direction = dir)) },
                            label = {
                                Text(
                                    dir.label,
                                    color = if (draft.direction == dir) tint else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        )
                    }
                }
            }
        }

        item {
            // Scope + Cooldown + Root Logic
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = draft.symbolScope != null,
                            onClick = {
                                onDraftChange(
                                    draft.copy(symbolScope = if (draft.symbolScope == null) currentSymbol else null)
                                )
                            },
                            label = { Text(draft.symbolScope ?: "All Symbols") }
                        )
                        FilterChip(
                            selected = draft.timeframeScope != null,
                            onClick = {
                                onDraftChange(
                                    draft.copy(timeframeScope = if (draft.timeframeScope == null) currentTimeframe else null)
                                )
                            },
                            label = { Text(draft.timeframeScope?.label ?: "All TFs") }
                        )
                        RuleLogicOp.entries.forEach { op ->
                            FilterChip(
                                selected = draft.rootLogic == op,
                                onClick = { onDraftChange(draft.copy(rootLogic = op)) },
                                label = { Text("Groups: ${op.name}") }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = draft.cooldownScans.toString(),
                            onValueChange = { raw ->
                                val parsed = raw.toIntOrNull()?.coerceIn(0, 100)
                                if (parsed != null) onDraftChange(draft.copy(cooldownScans = parsed))
                                else if (raw.isEmpty()) onDraftChange(draft.copy(cooldownScans = 0))
                            },
                            label = { Text("Cooldown") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.width(100.dp)
                        )
                        OutlinedTextField(
                            value = draft.trackOutcomeMinutes.toString(),
                            onValueChange = { raw ->
                                val parsed = raw.toIntOrNull()?.coerceIn(1, 1440)
                                if (parsed != null) onDraftChange(draft.copy(trackOutcomeMinutes = parsed))
                            },
                            label = { Text("Outcome min") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.width(116.dp)
                        )
                        OutlinedTextField(
                            value = draft.notes,
                            onValueChange = { onDraftChange(draft.copy(notes = it)) },
                            label = { Text("Notes") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        if (draft.provenance != null) {
            item {
                val p = draft.provenance
                val extras = buildList {
                    p.sourceClassification?.takeIf { it.isNotBlank() }?.let { add(it) }
                    p.relativeStepLabel?.takeIf { it.isNotBlank() }?.let { add("row=$it") }
                    p.sourceEventId?.takeIf { it.isNotBlank() }?.let { add("ev=$it") }
                    p.referenceTimestampMs?.let { add("ts=${com.siam.dmiatrl.ui.utils.FormatUtils.formatTimestampUtc(it)}") }
                    if (p.selectedObservationIds.isNotEmpty()) add("${p.selectedObservationIds.size} obs")
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Anchor: ${p.selectionType} · ${p.symbol} ${p.timeframe.label} · ${p.telemetryAvailability.label}" +
                            (if (extras.isNotEmpty()) " · ${extras.joinToString(" · ")}" else ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }

        if (validationIssues.isNotEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = WarnAmber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, WarnAmber.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        validationIssues.take(4).forEach { issue ->
                            Text(
                                text = "• ${issue.path}: ${issue.message}",
                                style = MaterialTheme.typography.labelSmall,
                                color = WarnAmber
                            )
                        }
                        if (validationIssues.size > 4) {
                            Text(
                                text = "+${validationIssues.size - 4} more validation issue(s)",
                                style = MaterialTheme.typography.labelSmall,
                                color = WarnAmber
                            )
                        }
                    }
                }
            }
        }

        items(draft.groups, key = { it.id }) { group ->
            ConditionGroupCard(
                group = group,
                canDeleteGroup = draft.groups.size > 1,
                onGroupChange = { updated ->
                    onDraftChange(draft.copy(groups = draft.groups.map { if (it.id == group.id) updated else it }))
                },
                onDeleteGroup = {
                    onDraftChange(draft.copy(groups = draft.groups.filterNot { it.id == group.id }))
                },
                onAddCondition = { pickingFieldForGroupId = group.id }
            )
        }

        item {
            OutlinedButton(
                onClick = {
                    val newGrp = RuleConditionGroup(
                        id = "grp-${UUID.randomUUID().toString().take(6)}",
                        logic = RuleLogicOp.AND
                    )
                    onDraftChange(draft.copy(groups = draft.groups + newGrp))
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Add Condition Group")
            }
            Text(
                text = "Rule Studio uses Cards 1–9 telemetry (scanner.*) only; chart indicators (RAVV/TSI/RIT) are excluded. Saving keeps the rule Disabled until explicitly enabled.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp, bottom = 14.dp)
            )
        }
    }

    val targetGroupId = pickingFieldForGroupId
    if (targetGroupId != null) {
        FieldPickerDialog(
            onSelect = { def ->
                val newCond = defaultConditionFor(def)
                val updatedGroups = draft.groups.map { g ->
                    if (g.id == targetGroupId) g.copy(conditions = g.conditions + newCond) else g
                }
                onDraftChange(draft.copy(groups = updatedGroups))
                pickingFieldForGroupId = null
            },
            onDismiss = { pickingFieldForGroupId = null }
        )
    }
}

@Composable
private fun ConditionGroupCard(
    group: RuleConditionGroup,
    canDeleteGroup: Boolean,
    onGroupChange: (RuleConditionGroup) -> Unit,
    onDeleteGroup: () -> Unit,
    onAddCondition: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RuleLogicOp.entries.forEach { op ->
                        FilterChip(
                            selected = group.logic == op,
                            onClick = { onGroupChange(group.copy(logic = op)) },
                            label = { Text(op.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onAddCondition) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("Condition")
                    }
                    if (canDeleteGroup) {
                        IconButton(onClick = onDeleteGroup, modifier = Modifier.size(30.dp)) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "Delete group",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (group.conditions.isEmpty()) {
                Text(
                    text = "No conditions yet — tap + Condition to add a verified telemetry field.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            } else {
                group.conditions.forEach { cond ->
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                    ConditionEditorRow(
                        cond = cond,
                        onChange = { next ->
                            onGroupChange(group.copy(conditions = group.conditions.map { if (it.id == cond.id) next else it }))
                        },
                        onDelete = {
                            onGroupChange(group.copy(conditions = group.conditions.filterNot { it.id == cond.id }))
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ConditionEditorRow(
    cond: RuleCondition,
    onChange: (RuleCondition) -> Unit,
    onDelete: () -> Unit
) {
    val def = remember(cond.fieldId) { TelemetryFieldCatalog.findById(cond.fieldId) }
    var opMenuOpen by remember { mutableStateOf(false) }
    var enumMenuOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = def?.label ?: cond.fieldId,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = if (cond.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = buildString {
                        append(cond.fieldId)
                        if (def != null) {
                            if (def.unit.isNotEmpty()) append(" · ${def.unit}")
                            append(" · ${def.timing.label}")
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = cond.enabled,
                onCheckedChange = { onChange(cond.copy(enabled = it)) }
            )
            IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = "Remove condition",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (cond.enabled) {
            // Operator selector
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box {
                    OutlinedButton(onClick = { opMenuOpen = true }) {
                        Text("${cond.operator.symbol} (${cond.operator.label})", style = MaterialTheme.typography.labelSmall)
                    }
                    DropdownMenu(expanded = opMenuOpen, onDismissRequest = { opMenuOpen = false }) {
                        val ops = def?.supportedOperators ?: listOf(cond.operator)
                        ops.forEach { op ->
                            DropdownMenuItem(
                                text = { Text("${op.symbol}  ${op.label}") },
                                onClick = {
                                    opMenuOpen = false
                                    onChange(
                                        cond.copy(
                                            operator = op,
                                            matchMode = if (op == ConditionOperator.APPROX_EQ) MatchMode.SIMILARITY else cond.matchMode,
                                            tolerance = if (op == ConditionOperator.APPROX_EQ && cond.tolerance == null) {
                                                ToleranceSpec(ToleranceMode.ABSOLUTE, defaultTol(def), def?.unit.orEmpty())
                                            } else cond.tolerance,
                                            lookbackScans = if ((op == ConditionOperator.DELTA_GTE || op == ConditionOperator.DELTA_LTE) && cond.lookbackScans < 1) {
                                                3
                                            } else cond.lookbackScans
                                        )
                                    )
                                }
                            )
                        }
                    }
                }
                if (cond.referenceValueRaw != null) {
                    Text(
                        text = "ref: ${cond.referenceValueRaw}",
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            when (cond.type) {
                TelemetryFieldType.NUMBER -> {
                    when (cond.operator) {
                        ConditionOperator.BETWEEN -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = formatNumInput(cond.minValue),
                                    onValueChange = { onChange(cond.copy(minValue = it.toDoubleOrNull())) },
                                    label = { Text("Min ${def?.unit.orEmpty()}") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = formatNumInput(cond.maxValue),
                                    onValueChange = { onChange(cond.copy(maxValue = it.toDoubleOrNull())) },
                                    label = { Text("Max ${def?.unit.orEmpty()}") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        else -> {
                            OutlinedTextField(
                                value = formatNumInput(cond.numericValue),
                                onValueChange = { onChange(cond.copy(numericValue = it.toDoubleOrNull())) },
                                label = {
                                    Text(
                                        if (cond.operator == ConditionOperator.DELTA_GTE || cond.operator == ConditionOperator.DELTA_LTE) {
                                            "Min Δ (${def?.unit.orEmpty()})"
                                        } else {
                                            "Value (${def?.unit.orEmpty()})"
                                        }
                                    )
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (def != null && def.isSliderSuitable && def.minValue != null && def.maxValue != null &&
                                cond.operator != ConditionOperator.DELTA_GTE && cond.operator != ConditionOperator.DELTA_LTE
                            ) {
                                val lo = def.minValue.toFloat()
                                val hi = def.maxValue.toFloat()
                                val cur = (cond.numericValue ?: def.minValue).toFloat().coerceIn(lo, hi)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(formatBound(def.minValue), style = MaterialTheme.typography.labelSmall)
                                    Slider(
                                        value = cur,
                                        onValueChange = { v ->
                                            val stepped = def.sliderStep?.let { s ->
                                                Math.round(v / s) * s
                                            } ?: v.toDouble()
                                            onChange(cond.copy(numericValue = stepped))
                                        },
                                        valueRange = lo..hi,
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(horizontal = 6.dp)
                                    )
                                    Text(formatBound(def.maxValue), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }

                    if (cond.operator == ConditionOperator.DELTA_GTE || cond.operator == ConditionOperator.DELTA_LTE) {
                        OutlinedTextField(
                            value = cond.lookbackScans.toString(),
                            onValueChange = { raw ->
                                raw.toIntOrNull()?.coerceIn(1, 29)?.let { onChange(cond.copy(lookbackScans = it)) }
                            },
                            label = { Text("Lookback scans (1..29)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.width(180.dp)
                        )
                    }

                    if (cond.operator == ConditionOperator.APPROX_EQ || cond.matchMode == MatchMode.SIMILARITY) {
                        val tol = cond.tolerance ?: ToleranceSpec(ToleranceMode.ABSOLUTE, defaultTol(def), def?.unit.orEmpty())
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ToleranceMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = tol.mode == mode,
                                    onClick = { onChange(cond.copy(matchMode = MatchMode.SIMILARITY, tolerance = tol.copy(mode = mode))) },
                                    label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                            OutlinedTextField(
                                value = formatNumInput(tol.value),
                                onValueChange = { raw ->
                                    val v = raw.toDoubleOrNull() ?: 0.0
                                    onChange(cond.copy(matchMode = MatchMode.SIMILARITY, tolerance = tol.copy(value = v)))
                                },
                                label = { Text("Tolerance") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.width(120.dp)
                            )
                        }
                    }
                }
                TelemetryFieldType.ENUM -> {
                    Box {
                        OutlinedButton(onClick = { enumMenuOpen = true }) {
                            Text(cond.enumValue ?: "Select literal…")
                        }
                        DropdownMenu(expanded = enumMenuOpen, onDismissRequest = { enumMenuOpen = false }) {
                            (def?.enumValues ?: emptyList()).forEach { literal ->
                                DropdownMenuItem(
                                    text = { Text(literal) },
                                    onClick = {
                                        enumMenuOpen = false
                                        onChange(cond.copy(enumValue = literal))
                                    }
                                )
                            }
                        }
                    }
                }
                TelemetryFieldType.BOOLEAN -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(true, false).forEach { flag ->
                            FilterChip(
                                selected = cond.booleanValue == flag,
                                onClick = { onChange(cond.copy(booleanValue = flag)) },
                                label = { Text(if (flag) "TRUE" else "FALSE") }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FieldPickerDialog(
    onSelect: (TelemetryFieldDef) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val grouped = remember(query) {
        val q = query.trim().lowercase(Locale.US)
        TelemetryFieldCatalog.supportedFields
            .filter { f ->
                q.isEmpty() ||
                    f.label.lowercase(Locale.US).contains(q) ||
                    f.id.lowercase(Locale.US).contains(q) ||
                    f.group.lowercase(Locale.US).contains(q)
            }
            .groupBy { it.group }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Telemetry Condition") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search Card fields (e.g. score, CVD, OI, stage)…") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    grouped.forEach { (groupName, fields) ->
                        item(key = "hdr-$groupName") {
                            Text(
                                text = groupName,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                            )
                        }
                        items(fields, key = { it.id }) { def ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(def) }
                                    .padding(vertical = 6.dp, horizontal = 4.dp)
                            ) {
                                Text(
                                    text = def.label,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
                                )
                                Text(
                                    text = "${def.type.name} · ${def.unit.ifEmpty { "flag" }} · ${def.timing.label} · ${def.id}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

private fun defaultConditionFor(def: TelemetryFieldDef): RuleCondition = when (def.type) {
    TelemetryFieldType.NUMBER -> RuleCondition(
        fieldId = def.id,
        type = TelemetryFieldType.NUMBER,
        operator = ConditionOperator.GTE,
        numericValue = when {
            def.minValue != null && def.maxValue != null -> (def.minValue + def.maxValue) / 2.0
            else -> 0.0
        }
    )
    TelemetryFieldType.ENUM -> RuleCondition(
        fieldId = def.id,
        type = TelemetryFieldType.ENUM,
        operator = ConditionOperator.EQ,
        enumValue = def.enumValues.firstOrNull()
    )
    TelemetryFieldType.BOOLEAN -> RuleCondition(
        fieldId = def.id,
        type = TelemetryFieldType.BOOLEAN,
        operator = ConditionOperator.EQ,
        booleanValue = true
    )
}

private fun defaultTol(def: TelemetryFieldDef?): Double =
    def?.sliderStep?.takeIf { it > 0.0 } ?: 1.0

private fun formatNumInput(v: Double?): String =
    when {
        v == null || !v.isFinite() -> ""
        v == v.toLong().toDouble() -> v.toLong().toString()
        else -> String.format(Locale.US, "%.4f", v).trimEnd('0').trimEnd('.')
    }

private fun formatBound(v: Double): String =
    if (v == v.toLong().toDouble()) v.toLong().toString() else String.format(Locale.US, "%.1f", v)
