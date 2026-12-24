package com.siam.dmiatrl.ui.rules

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleJsonCodec
import com.siam.dmiatrl.rule.RuleValidationIssue
import com.siam.dmiatrl.ui.theme.BearRed
import com.siam.dmiatrl.ui.theme.BullGreen

@Composable
fun JsonRuleEditorTab(
    draft: ResearchRule,
    externalSyncToken: Int,
    onApplyValidRule: (ResearchRule) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var text by remember(externalSyncToken) { mutableStateOf(RuleJsonCodec.encode(draft)) }
    var issues by remember { mutableStateOf<List<RuleValidationIssue>>(emptyList()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(externalSyncToken) {
        text = RuleJsonCodec.encode(draft)
        issues = emptyList()
        statusMessage = null
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "Canonical ResearchRule JSON (strict schema — unknown fields are rejected, never dropped).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("DMIATRL Rule JSON", text))
                    statusMessage = "Copied JSON to clipboard."
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("Copy", style = MaterialTheme.typography.labelMedium)
            }
            OutlinedButton(
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                    if (!clip.isNullOrBlank()) {
                        text = clip
                        when (val res = RuleJsonCodec.decodeAndValidate(clip)) {
                            is RuleJsonCodec.DecodeResult.Ok -> {
                                issues = emptyList()
                                onApplyValidRule(res.rule)
                                statusMessage = "Pasted & applied valid rule."
                            }
                            is RuleJsonCodec.DecodeResult.Error -> {
                                issues = res.issues
                                statusMessage = "Pasted JSON has validation errors; previous valid draft preserved."
                            }
                        }
                    } else {
                        statusMessage = "Clipboard is empty."
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("Paste", style = MaterialTheme.typography.labelMedium)
            }
            OutlinedButton(
                onClick = {
                    text = RuleJsonCodec.encode(draft)
                    issues = emptyList()
                    statusMessage = "Reset editor to last valid draft."
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("Reset", style = MaterialTheme.typography.labelMedium)
            }
        }

        OutlinedTextField(
            value = text,
            onValueChange = { updated ->
                text = updated
                when (val res = RuleJsonCodec.decodeAndValidate(updated)) {
                    is RuleJsonCodec.DecodeResult.Ok -> {
                        issues = emptyList()
                        statusMessage = null
                    }
                    is RuleJsonCodec.DecodeResult.Error -> {
                        issues = res.issues
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp),
            textStyle = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.onSurface
            ),
            isError = issues.isNotEmpty(),
            label = { Text("Rule JSON") }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    when (val res = RuleJsonCodec.decodeAndValidate(text)) {
                        is RuleJsonCodec.DecodeResult.Ok -> {
                            issues = emptyList()
                            onApplyValidRule(res.rule)
                            text = RuleJsonCodec.encode(res.rule)
                            statusMessage = "Valid JSON applied to shared draft."
                        }
                        is RuleJsonCodec.DecodeResult.Error -> {
                            issues = res.issues
                            statusMessage = "Fix ${res.issues.size} error(s) before applying. Last valid draft preserved."
                        }
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("Validate & Apply")
            }
        }

        if (statusMessage != null) {
            Text(
                text = statusMessage!!,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = if (issues.isEmpty()) BullGreen else BearRed
            )
        }

        if (issues.isNotEmpty()) {
            Surface(
                color = BearRed.copy(alpha = 0.10f),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, BearRed.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Validation Issues (${issues.size})",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = BearRed
                    )
                    issues.forEach { issue ->
                        Text(
                            text = "• ${issue.path}: ${issue.message}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}
