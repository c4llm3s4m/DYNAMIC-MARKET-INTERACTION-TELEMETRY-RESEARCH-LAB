package com.siam.dmiatrl.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import com.siam.dmiatrl.indicator.ravv.RavvPriceSource
import com.siam.dmiatrl.indicator.ravv.RavvSettings
import com.siam.dmiatrl.ui.theme.BearRed

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RavvSettingsSheet(
    currentSettings: RavvSettings,
    onApply: (RavvSettings) -> Unit,
    onResetDefaults: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var enabled by remember(currentSettings) { mutableStateOf(currentSettings.enabled) }
    var showLabels by remember(currentSettings) { mutableStateOf(currentSettings.showLabels) }
    var priceSource by remember(currentSettings) { mutableStateOf(currentSettings.priceSource) }
    var adxLenText by remember(currentSettings) { mutableStateOf(currentSettings.adxLen.toString()) }
    var adxThresholdText by remember(currentSettings) { mutableStateOf(currentSettings.adxThreshold.toString()) }
    var mult1Text by remember(currentSettings) { mutableStateOf(formatMult(currentSettings.mult1)) }
    var mult2Text by remember(currentSettings) { mutableStateOf(formatMult(currentSettings.mult2)) }
    var mult3Text by remember(currentSettings) { mutableStateOf(formatMult(currentSettings.mult3)) }
    var errorText by remember(currentSettings) { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "RAVV V1.2 Settings",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "ADX-Anchored VWAP Matrix (Pine v6)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = {
                        enabled = it
                        // Immediate toggle responsiveness without requiring Apply tap
                        onApply(currentSettings.copy(enabled = it))
                    }
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
            Spacer(modifier = Modifier.height(12.dp))

            // ADX Period & Threshold
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = adxLenText,
                    onValueChange = {
                        adxLenText = it
                        errorText = null
                    },
                    label = { Text("ADX Period") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = adxThresholdText,
                    onValueChange = {
                        adxThresholdText = it
                        errorText = null
                    },
                    label = { Text("Threshold") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Price Source selector
            Text(
                text = "Price Source",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (src in RavvPriceSource.entries) {
                    val active = src == priceSource
                    Surface(
                        color = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(
                            1.dp,
                            if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                        ),
                        modifier = Modifier.clickable { priceSource = src }
                    ) {
                        Text(
                            text = src.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Multipliers
            Text(
                text = "Deviation Band Multipliers",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = mult1Text,
                    onValueChange = {
                        mult1Text = it
                        errorText = null
                    },
                    label = { Text("Zone 1") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = mult2Text,
                    onValueChange = {
                        mult2Text = it
                        errorText = null
                    },
                    label = { Text("Zone 2") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = mult3Text,
                    onValueChange = {
                        mult3Text = it
                        errorText = null
                    },
                    label = { Text("Zone 3") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Show Reset Labels (TREND START / END)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Switch(
                    checked = showLabels,
                    onCheckedChange = { showLabels = it }
                )
            }

            if (errorText != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = errorText!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = BearRed
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        onResetDefaults()
                        errorText = null
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Defaults")
                }
                Button(
                    onClick = {
                        val candidateBase = currentSettings.copy(
                            enabled = enabled,
                            showLabels = showLabels,
                            priceSource = priceSource
                        )
                        RavvSettings.validateInput(
                            adxLenText = adxLenText,
                            adxThresholdText = adxThresholdText,
                            mult1Text = mult1Text,
                            mult2Text = mult2Text,
                            mult3Text = mult3Text,
                            base = candidateBase
                        ).onSuccess { valid ->
                            onApply(valid)
                            onDismiss()
                        }.onFailure { err ->
                            errorText = err.message ?: "Invalid parameter"
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Apply")
                }
            }

            Spacer(modifier = Modifier.height(18.dp))
        }
    }
}

private fun formatMult(value: Double): String {
    val str = value.toString()
    return if (str.endsWith(".0")) str else str
}
