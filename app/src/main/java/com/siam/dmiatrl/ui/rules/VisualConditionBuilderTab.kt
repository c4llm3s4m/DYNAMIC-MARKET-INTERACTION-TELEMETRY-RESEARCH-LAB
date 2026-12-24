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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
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
import com.siam.dmiatrl.rule.MatchMode
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleCondition
import com.siam.dmiatrl.rule.RuleConditionGroup
import com.siam.dmiatrl.rule.RuleLogicOp
import com.siam.dmiatrl.rule.RuleValidator
import com.siam.dmiatrl.rule.ToleranceMode
import com.siam.dmiatrl.rule.ToleranceSpec
import com.siam.dmiatrl.telemetry.ConditionOperator
import com.siam.dmiatrl.telemetry.IndicatorBarSnapshot
import com.siam.dmiatrl.telemetry.TelemetryFieldCatalog
import com.siam.dmiatrl.telemetry.TelemetryFieldDef
import com.siam.dmiatrl.telemetry.TelemetryFieldType
import com.siam.dmiatrl.telemetry.TelemetrySnapshot
import com.siam.dmiatrl.ui.theme.BearRed
import com.siam.dmiatrl.ui.theme.WarnAmber
import java.util.Locale
import java.util.UUID

@Composable
fun VisualConditionBuilderTab(
    draft: ResearchRule,
    activeSnapshot: TelemetrySnapshot?,
    indicatorSnapshot: IndicatorBarSnapshot?,
    onDraftChange: (ResearchRule) -> Unit,
    modifier: Modifier = Modifier
) {
    var pickerTargetGroupId by remember { mutableStateOf<String?>(null) }
    val validation = remember(draft) { RuleValidator.validate(draft) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Root logic & add group
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Groups:", style = MaterialTheme.typography.labelMedium)
                RuleLogicOp.entries.forEach { op ->
                    FilterChip(
                        selected = draft.rootLogic == op,
                        onClick = { onDraftChange(draft.copy(rootLogic = op)) },
                        label = { Text(op.label, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
            OutlinedButton(
                onClick = {
                    val newGroup = RuleConditionGroup(
                        id = "grp-${UUID.randomUUID().toString().take(4)}",
                        logic = RuleLogicOp.AND
                    )
                    onDraftChange(draft.copy(groups = draft.groups + newGroup))
                }
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("Group", style = MaterialTheme.typography.labelSmall)
            }
        }

        if (!validation.isValid) {
            Surface(
                color = BearRed.copy(alpha = 0.10f),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, BearRed.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    validation.issues.take(4).forEach { issue ->
                        Text(
                            text = "• ${issue.path}: ${issue.message}",
                            style = MaterialTheme.typography.labelSmall,
                            color = BearRed
                        )
                    }
                }
            }
        }

        draft.groups.forEachIndexed { gIdx, group ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                shape = RoundedCornerShape(10.dp),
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
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Group ${gIdx + 1}",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                            )
                            RuleLogicOp.entries.forEach { op ->
                                FilterChip(
                                    selected = group.logic == op,
                                    onClick = {
                                        val updated = draft.groups.map {
                                            if (it.id == group.id) it.copy(logic = op) else it
                                        }
                                        onDraftChange(draft.copy(groups = updated))
                                    },
                                    label = { Text(op.name, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                        if (draft.groups.size > 1) {
                            IconButton(
                                onClick = {
                                    onDraftChange(draft.copy(groups = draft.groups.filterNot { it.id == group.id }))
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove group", modifier = Modifier.size(16.dp), tint = BearRed)
                            }
                        }
                    }

                    if (group.conditions.isEmpty()) {
                        Text(
                            text = "No conditions in this group yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        group.conditions.forEach { cond ->
                            ConditionCard(
                                condition = cond,
                                activeSnapshot = activeSnapshot,
                                indicatorSnapshot = indicatorSnapshot,
                                onUpdate = { next ->
                                    val updatedGroups = draft.groups.map { g ->
                                        if (g.id == group.id) {
                                            g.copy(conditions = g.conditions.map { if (it.id == cond.id) next else it })
                                        } else g
                                    }
                                    onDraftChange(draft.copy(groups = updatedGroups))
                                },
                                onDelete = {
                                    val updatedGroups = draft.groups.map { g ->
                                        if (g.id == group.id) {
                                            g.copy(conditions = g.conditions.filterNot { it.id == cond.id })
                                        } else g
                                    }
                                    onDraftChange(draft.copy(groups = updatedGroups))
                                }
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = { pickerTargetGroupId = group.id },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("Add Condition", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }

    pickerTargetGroupId?.let { targetGroupId ->
        FieldPickerDialog(
            onSelectField = { field ->
                val defaultCond = createDefaultCondition(field, activeSnapshot, indicatorSnapshot)
                val updatedGroups = draft.groups.map { g ->
                    if (g.id == targetGroupId) g.copy(conditions = g.conditions + defaultCond) else g
                }
                onDraftChange(draft.copy(groups = updatedGroups))
                pickerTargetGroupId = null
            },
            onDismiss = { pickerTargetGroupId = null }
        )
    }
}

@Composable
private fun ConditionCard(
    condition: RuleCondition,
    activeSnapshot: TelemetrySnapshot?,
    indicatorSnapshot: IndicatorBarSnapshot?,
    onUpdate: (RuleCondition) -> Unit,
    onDelete: () -> Unit
) {
    val fieldDef = remember(condition.fieldId) { TelemetryFieldCatalog.findById(condition.fieldId) }
    val observedVal = remember(condition.fieldId, activeSnapshot, indicatorSnapshot) {
        indicatorSnapshot?.numericValues?.get(condition.fieldId)?.toString()
            ?: indicatorSnapshot?.enumValues?.get(condition.fieldId)
            ?: indicatorSnapshot?.booleanValues?.get(condition.fieldId)?.toString()
            ?: activeSnapshot?.displayValue(condition.fieldId)
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(
            1.dp,
            if (fieldDef?.supported == true) MaterialTheme.colorScheme.outline else BearRed
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = fieldDef?.label ?: condition.fieldId,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = buildString {
                            append(condition.fieldId)
                            if (fieldDef != null) {
                                append(" · ${fieldDef.timing.label}")
                                if (fieldDef.unit.isNotEmpty()) append(" · ${fieldDef.unit}")
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = condition.enabled,
                        onCheckedChange = { onUpdate(condition.copy(enabled = it)) }
                    )
                    IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete condition", modifier = Modifier.size(16.dp), tint = BearRed)
                    }
                }
            }

            if (activeSnapshot != null || indicatorSnapshot != null) {
                val warnColor = if (observedVal == null) WarnAmber else MaterialTheme.colorScheme.onSurfaceVariant
                Text(
                    text = if (observedVal != null) "Observed: $observedVal" else "Missing / unavailable at selected observation (never matches 0)",
                    style = MaterialTheme.typography.labelSmall,
                    color = warnColor
                )
            }

            if (fieldDef == null || !fieldDef.supported) {
                Text(
                    text = fieldDef?.unsupportedReason ?: "Unknown field — cannot edit visually; remove or fix in JSON.",
                    style = MaterialTheme.typography.labelSmall,
                    color = BearRed
                )
                return@Column
            }

            // Operator row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                fieldDef.supportedOperators.forEach { op ->
                    FilterChip(
                        selected = condition.operator == op,
                        onClick = {
                            val nextTol = if (op == ConditionOperator.APPROX_EQ && condition.tolerance == null) {
                                ToleranceSpec(ToleranceMode.ABSOLUTE, defaultToleranceFor(fieldDef), fieldDef.unit)
                            } else condition.tolerance
                            val nextMode = if (op == ConditionOperator.APPROX_EQ) MatchMode.SIMILARITY else MatchMode.EXACT
                            onUpdate(
                                condition.copy(
                                    operator = op,
                                    matchMode = nextMode,
                                    tolerance = nextTol,
                                    minValue = if (op == ConditionOperator.BETWEEN) condition.minValue ?: (condition.numericValue ?: fieldDef.minValue ?: 0.0) else condition.minValue,
                                    maxValue = if (op == ConditionOperator.BETWEEN) condition.maxValue ?: (condition.numericValue ?: fieldDef.maxValue ?: 1.0) else condition.maxValue
                                )
                            )
                        },
                        label = { Text(op.symbol, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            // Typed value editor
            when (fieldDef.type) {
                TelemetryFieldType.NUMBER -> NumericValueEditor(fieldDef, condition, onUpdate)
                TelemetryFieldType.ENUM -> EnumValueEditor(fieldDef, condition, onUpdate)
                TelemetryFieldType.BOOLEAN -> BooleanValueEditor(condition, onUpdate)
            }
        }
    }
}

@Composable
private fun NumericValueEditor(
    fieldDef: TelemetryFieldDef,
    condition: RuleCondition,
    onUpdate: (RuleCondition) -> Unit
) {
    if (condition.operator == ConditionOperator.BETWEEN) {
        var minTxt by remember(condition.id, condition.minValue) { mutableStateOf(formatNum(condition.minValue)) }
        var maxTxt by remember(condition.id, condition.maxValue) { mutableStateOf(formatNum(condition.maxValue)) }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = minTxt,
                onValueChange = { s ->
                    minTxt = s
                    s.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { onUpdate(condition.copy(minValue = it)) }
                },
                label = { Text("Min") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = maxTxt,
                onValueChange = { s ->
                    maxTxt = s
                    s.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { onUpdate(condition.copy(maxValue = it)) }
                },
                label = { Text("Max") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
            )
        }
        return
    }

    var valueTxt by remember(condition.id, condition.numericValue) { mutableStateOf(formatNum(condition.numericValue)) }
    OutlinedTextField(
        value = valueTxt,
        onValueChange = { s ->
            valueTxt = s
            s.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { onUpdate(condition.copy(numericValue = it)) }
        },
        label = { Text("Value ${if (fieldDef.unit.isNotEmpty()) "(${fieldDef.unit})" else ""}") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth()
    )

    // Use slider ONLY for bounded, meaningful fields (never force all fields into 0..100)
    if (fieldDef.isSliderSuitable && fieldDef.minValue != null && fieldDef.maxValue != null) {
        val lo = fieldDef.minValue.toFloat()
        val hi = fieldDef.maxValue.toFloat()
        val cur = (condition.numericValue ?: fieldDef.minValue).toFloat().coerceIn(lo, hi)
        Slider(
            value = cur,
            onValueChange = { fv ->
                val step = fieldDef.sliderStep ?: 1.0
                val snapped = Math.round(fv.toDouble() / step) * step
                onUpdate(condition.copy(numericValue = snapped))
            },
            valueRange = lo..hi
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatNum(fieldDef.minValue), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(formatNum(fieldDef.maxValue), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (condition.operator == ConditionOperator.APPROX_EQ || condition.matchMode == MatchMode.SIMILARITY) {
        val tol = condition.tolerance ?: ToleranceSpec(ToleranceMode.ABSOLUTE, defaultToleranceFor(fieldDef), fieldDef.unit)
        var tolTxt by remember(condition.id, tol.value) { mutableStateOf(formatNum(tol.value)) }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ToleranceMode.entries.forEach { mode ->
                FilterChip(
                    selected = tol.mode == mode,
                    onClick = { onUpdate(condition.copy(tolerance = tol.copy(mode = mode))) },
                    label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) }
                )
            }
            OutlinedTextField(
                value = tolTxt,
                onValueChange = { s ->
                    tolTxt = s
                    s.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }?.let {
                        onUpdate(condition.copy(tolerance = tol.copy(value = it, unit = if (tol.mode == ToleranceMode.PERCENT) "%" else fieldDef.unit)))
                    }
                },
                label = { Text("Tolerance") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun EnumValueEditor(
    fieldDef: TelemetryFieldDef,
    condition: RuleCondition,
    onUpdate: (RuleCondition) -> Unit
) {
    if (fieldDef.enumValues.isNotEmpty()) {
        var expanded by remember { mutableStateOf(false) }
        Box {
            OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                Text(condition.enumValue ?: "Select value…")
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                fieldDef.enumValues.forEach { lit ->
                    DropdownMenuItem(
                        text = { Text(lit) },
                        onClick = {
                            onUpdate(condition.copy(enumValue = lit, matchMode = MatchMode.EXACT))
                            expanded = false
                        }
                    )
                }
            }
        }
    } else {
        var txt by remember(condition.id, condition.enumValue) { mutableStateOf(condition.enumValue.orEmpty()) }
        OutlinedTextField(
            value = txt,
            onValueChange = {
                txt = it
                onUpdate(condition.copy(enumValue = it, matchMode = MatchMode.EXACT))
            },
            label = { Text("Exact enum literal") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun BooleanValueEditor(
    condition: RuleCondition,
    onUpdate: (RuleCondition) -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = condition.booleanValue == true,
            onClick = { onUpdate(condition.copy(booleanValue = true, matchMode = MatchMode.EXACT)) },
            label = { Text("TRUE") }
        )
        FilterChip(
            selected = condition.booleanValue == false,
            onClick = { onUpdate(condition.copy(booleanValue = false, matchMode = MatchMode.EXACT)) },
            label = { Text("FALSE") }
        )
    }
}

@Composable
private fun FieldPickerDialog(
    onSelectField: (TelemetryFieldDef) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val grouped = remember(query) {
        val q = query.trim().lowercase()
        TelemetryFieldCatalog.allFields.filter { def ->
            q.isEmpty() ||
                def.label.lowercase().contains(q) ||
                def.id.lowercase().contains(q) ||
                def.group.lowercase().contains(q)
        }.groupBy { it.group }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Condition Field") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search scanner.*, ravv.*, tsi.*, rit.*") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    grouped.forEach { (group, fields) ->
                        item(key = "hdr-$group") {
                            Text(
                                text = group,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (group.startsWith("Unsupported")) WarnAmber else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                            )
                        }
                        items(fields, key = { it.id }) { field ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = field.supported) { onSelectField(field) }
                                    .padding(vertical = 6.dp, horizontal = 4.dp)
                            ) {
                                Text(
                                    text = field.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (field.supported) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = if (field.supported) {
                                        "${field.id} · ${field.type} · ${field.timing.label}"
                                    } else {
                                        "UNSUPPORTED: ${field.unsupportedReason}"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (field.supported) MaterialTheme.colorScheme.onSurfaceVariant else WarnAmber
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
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

internal fun createDefaultCondition(
    field: TelemetryFieldDef,
    activeSnapshot: TelemetrySnapshot?,
    indicatorSnapshot: IndicatorBarSnapshot?
): RuleCondition = when (field.type) {
    TelemetryFieldType.NUMBER -> {
        val observed = indicatorSnapshot?.numericValues?.get(field.id)
            ?: activeSnapshot?.getNumeric(field.id)
        val seed = observed ?: field.minValue ?: 0.0
        RuleCondition(
            fieldId = field.id,
            type = TelemetryFieldType.NUMBER,
            operator = ConditionOperator.GTE,
            numericValue = seed,
            referenceValueRaw = observed?.toString()
        )
    }
    TelemetryFieldType.ENUM -> {
        val observed = indicatorSnapshot?.enumValues?.get(field.id)
            ?: activeSnapshot?.getEnum(field.id)
        RuleCondition(
            fieldId = field.id,
            type = TelemetryFieldType.ENUM,
            operator = ConditionOperator.EQ,
            enumValue = observed ?: field.enumValues.firstOrNull() ?: "",
            referenceValueRaw = observed
        )
    }
    TelemetryFieldType.BOOLEAN -> {
        val observed = indicatorSnapshot?.booleanValues?.get(field.id)
            ?: activeSnapshot?.getBoolean(field.id)
        RuleCondition(
            fieldId = field.id,
            type = TelemetryFieldType.BOOLEAN,
            operator = ConditionOperator.EQ,
            booleanValue = observed ?: true,
            referenceValueRaw = observed?.toString()
        )
    }
}

internal fun defaultToleranceFor(field: TelemetryFieldDef): Double = when {
    field.unit == "score" -> 5.0
    field.unit == "%" -> 0.5
    field.unit == "ratio" -> 0.1
    else -> 1.0
}

private fun formatNum(value: Double?): String = when {
    value == null || !value.isFinite() -> ""
    value % 1.0 == 0.0 -> value.toLong().toString()
    else -> String.format(Locale.US, "%.4f", value).trimEnd('0').trimEnd('.')
}
