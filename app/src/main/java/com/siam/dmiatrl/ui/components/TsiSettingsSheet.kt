package com.siam.dmiatrl.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import com.siam.dmiatrl.data.model.OiAvailabilityStatus
import com.siam.dmiatrl.indicator.tsi.TsiCalculationMode
import com.siam.dmiatrl.indicator.tsi.TsiSeriesResult
import com.siam.dmiatrl.indicator.tsi.TsiSettings
import com.siam.dmiatrl.indicator.tsi.TsiVolSource
import com.siam.dmiatrl.ui.theme.BearRed
import com.siam.dmiatrl.ui.theme.BullGreen
import com.siam.dmiatrl.ui.theme.WarnAmber

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TsiSettingsSheet(
    currentSettings: TsiSettings,
    tsiResult: TsiSeriesResult?,
    onApply: (TsiSettings) -> Unit,
    onResetDefaults: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var enabled by remember(currentSettings) { mutableStateOf(currentSettings.enabled) }
    var collapsed by remember(currentSettings) { mutableStateOf(currentSettings.collapsed) }
    var volSource by remember(currentSettings) { mutableStateOf(currentSettings.volSource) }
    var mode by remember(currentSettings) { mutableStateOf(currentSettings.mode) }
    var targetVolText by remember(currentSettings) { mutableStateOf(currentSettings.targetVolPct.toString()) }
    var valtPeriodText by remember(currentSettings) { mutableStateOf(currentSettings.valtPeriod.toString()) }
    var adxLenText by remember(currentSettings) { mutableStateOf(currentSettings.adxLen.toString()) }
    var adxThresholdText by remember(currentSettings) { mutableStateOf(currentSettings.adxThreshold.toString()) }
    var zoneAtrMultText by remember(currentSettings) { mutableStateOf(currentSettings.zoneAtrMult.toString()) }
    var oiLookbackText by remember(currentSettings) { mutableStateOf(currentSettings.oiLookback.toString()) }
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
                        text = "TSI Settings",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Volatility-Gated Trend Strength Index (Pine v6)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = {
                        enabled = it
                        onApply(currentSettings.copy(enabled = it))
                    }
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // OI Status & Coverage Banner
            if (tsiResult != null) {
                val statusColor = when (tsiResult.oiStatus) {
                    OiAvailabilityStatus.AVAILABLE -> BullGreen
                    OiAvailabilityStatus.PARTIAL, OiAvailabilityStatus.LOADING -> WarnAmber
                    OiAvailabilityStatus.CADENCE_MISMATCH, OiAvailabilityStatus.UNAVAILABLE, OiAvailabilityStatus.OFFLINE -> BearRed
                }
                Surface(
                    color = statusColor.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                        val retentionTag = if (tsiResult.predates30dRetention) " · Predates 30d retention" else ""
                        Text(
                            text = "${tsiResult.oiStatus.label} · ${tsiResult.oiCoverageBars}/${tsiResult.totalBars} bars (base contracts)$retentionTag",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = statusColor
                        )
                        val detail = tsiResult.oiStatusMessage
                            ?: "Source: Binance USD-M Futures openInterestHist"
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Collapse Sub-Pane",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Switch(
                    checked = collapsed,
                    onCheckedChange = {
                        collapsed = it
                        onApply(currentSettings.copy(collapsed = it))
                    }
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // OI Handling Mode (Research-Safe vs Pine-Compat)
            Text(
                text = "OI Missing-Data Mode",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (m in TsiCalculationMode.entries) {
                    val active = m == mode
                    Surface(
                        color = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(
                            1.dp,
                            if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { mode = m }
                    ) {
                        Text(
                            text = if (m == TsiCalculationMode.RESEARCH_SAFE) "Research-Safe" else "Pine Compat",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (mode == TsiCalculationMode.RESEARCH_SAFE) {
                    "Marks TSI unavailable when real OI is missing, stale, or unsupported (e.g. 1m)."
                } else {
                    "Reference parity only: substitutes close price for missing OI like Pine nz(currentOI, close)."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (mode == TsiCalculationMode.RESEARCH_SAFE) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    WarnAmber
                }
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Volatility Source
            Text(
                text = "Volatility Source",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (src in TsiVolSource.entries) {
                    val active = src == volSource
                    Surface(
                        color = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(
                            1.dp,
                            if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { volSource = src }
                    ) {
                        Text(
                            text = src.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = targetVolText,
                    onValueChange = { targetVolText = it; errorText = null },
                    label = { Text("Target Vol %") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = valtPeriodText,
                    onValueChange = { valtPeriodText = it; errorText = null },
                    label = { Text("VALT Period") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = adxLenText,
                    onValueChange = { adxLenText = it; errorText = null },
                    label = { Text("ADX Length") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = adxThresholdText,
                    onValueChange = { adxThresholdText = it; errorText = null },
                    label = { Text("ADX Anchor") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = zoneAtrMultText,
                    onValueChange = { zoneAtrMultText = it; errorText = null },
                    label = { Text("VWAP ATR Mult") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = oiLookbackText,
                    onValueChange = { oiLookbackText = it; errorText = null },
                    label = { Text("OI Lookback") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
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
                            collapsed = collapsed,
                            volSource = volSource,
                            mode = mode
                        )
                        TsiSettings.validateInput(
                            targetVolText = targetVolText,
                            valtPeriodText = valtPeriodText,
                            adxLenText = adxLenText,
                            adxThresholdText = adxThresholdText,
                            zoneAtrMultText = zoneAtrMultText,
                            oiLookbackText = oiLookbackText,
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
