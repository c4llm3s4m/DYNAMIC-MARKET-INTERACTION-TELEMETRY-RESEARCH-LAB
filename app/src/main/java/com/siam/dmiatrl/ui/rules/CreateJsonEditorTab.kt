package com.siam.dmiatrl.ui.rules

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.siam.dmiatrl.rule.ResearchRule
import com.siam.dmiatrl.rule.RuleJsonCodec
import com.siam.dmiatrl.rule.RuleValidationIssue
import com.siam.dmiatrl.ui.theme.BearRed
import com.siam.dmiatrl.ui.theme.BullGreen

/**
 * Editable strict JSON editor for the canonical [ResearchRule].
 * Never discards the last valid draft on parse or validation error.
 */
@Composable
fun CreateJsonEditorTab(
    draft: ResearchRule,
    onApplyValidRule: (ResearchRule) -> Unit,
    modifier: Modifier = Modifier
) {
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var text by remember { mutableStateOf(RuleJsonCodec.encode(draft)) }
    var errors by remember { mutableStateOf<List<RuleValidationIssue>>(emptyList()) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    // Sync outward when draft changes outside JSON tab (e.g., seeded from History or Visual).
    LaunchedEffect(draft) {
        val currentDecoded = RuleJsonCodec.decodeAndValidate(text)
        if (currentDecoded !is RuleJsonCodec.DecodeResult.Ok || currentDecoded.rule != draft) {
            text = RuleJsonCodec.encode(draft)
            errors = emptyList()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = {
                clipboard.setText(AnnotatedString(text))
                statusMsg = "Copied rule JSON to clipboard."
            }) {
                Text("Copy", style = MaterialTheme.typography.labelSmall)
            }
            OutlinedButton(onClick = {
                val clip = clipboard.getText()?.text
                if (!clip.isNullOrBlank()) {
                    text = clip
                    statusMsg = "Pasted from clipboard — tap Validate & Apply."
                } else {
                    statusMsg = "Clipboard is empty."
                }
            }) {
                Text("Paste", style = MaterialTheme.typography.labelSmall)
            }
            OutlinedButton(onClick = {
                text = RuleJsonCodec.encode(draft)
                errors = emptyList()
                statusMsg = "Reset to current valid draft."
            }) {
                Text("Reset", style = MaterialTheme.typography.labelSmall)
            }
        }

        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                statusMsg = null
            },
            label = { Text("Canonical ResearchRule JSON (strict)") },
            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp),
            minLines = 14,
            maxLines = 24,
            modifier = Modifier.fillMaxWidth()
        )

        Button(
            onClick = {
                when (val res = RuleJsonCodec.decodeAndValidate(text)) {
                    is RuleJsonCodec.DecodeResult.Ok -> {
                        errors = emptyList()
                        text = RuleJsonCodec.encode(res.rule)
                        onApplyValidRule(res.rule)
                        statusMsg = "Valid rule applied to draft."
                    }
                    is RuleJsonCodec.DecodeResult.Error -> {
                        errors = res.issues
                        statusMsg = "Validation failed — last valid draft preserved."
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Validate & Apply JSON")
        }

        if (statusMsg != null) {
            Text(
                text = statusMsg!!,
                style = MaterialTheme.typography.labelSmall,
                color = if (errors.isEmpty()) BullGreen else BearRed
            )
        }

        if (errors.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = BearRed.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, BearRed.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    errors.forEach { issue ->
                        Text(
                            text = "• ${issue.path}: ${issue.message}",
                            style = MaterialTheme.typography.labelSmall,
                            color = BearRed
                        )
                    }
                }
            }
        }
    }
}
