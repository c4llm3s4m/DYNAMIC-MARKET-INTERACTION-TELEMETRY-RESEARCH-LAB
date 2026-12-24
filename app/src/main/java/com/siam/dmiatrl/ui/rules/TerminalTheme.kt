package com.siam.dmiatrl.ui.rules

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.siam.dmiatrl.harvester.RecordingStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * Shared dark trading terminal design tokens matching PerpRadarScanner's
 * `compose-expressive-terminal-ui` hierarchy.
 */
object TerminalPalette {
    val SheetBg = Color(0xFF0B0E14)
    val PanelBg = Color(0xFF0F141B)
    val CardBg = Color(0xFF141B24)
    val InnerBg = Color(0xFF0D1218)
    val Border = Color(0xFF243041)
    val BorderSubtle = Color(0xFF1C2634)

    val Green = Color(0xFF22C55E)
    val Coral = Color(0xFFF87171)
    val Cyan = Color(0xFF00E5FF)
    val Amber = Color(0xFFF59E0B)
    val Blue = Color(0xFF3B82F6)
    val Muted = Color(0xFF64748B)
    val TextPrimary = Color(0xFFE5E7EB)
    val TextSecondary = Color(0xFF94A3B8)
}

val TerminalNumStyle = TextStyle(
    fontFeatureSettings = "tnum",
    color = TerminalPalette.TextPrimary
)

fun formatTerminalTs(epochMs: Long): String {
    if (epochMs <= 0L) return "--"
    val fmt = SimpleDateFormat("MM-dd HH:mm 'UTC'", Locale.US)
    fmt.timeZone = TimeZone.getTimeZone("UTC")
    return fmt.format(Date(epochMs))
}

@Composable
fun TerminalPill(
    text: String,
    accent: Color,
    filled: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val shape = RoundedCornerShape(5.dp)
    val bg = if (filled) accent else accent.copy(alpha = 0.14f)
    val fg = if (filled) Color(0xFF06101B) else accent
    Surface(
        color = bg,
        shape = shape,
        border = if (filled) null else BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = if (onClick != null) modifier.clickable { onClick() } else modifier
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.3.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
fun TerminalRecordingStatusPill(
    status: RecordingStatus,
    missingCount: Int = 0
) {
    val effective = if (status == RecordingStatus.COMPLETE && missingCount > 0) {
        RecordingStatus.PARTIAL
    } else {
        status
    }
    val color = when (effective) {
        RecordingStatus.COMPLETE -> TerminalPalette.Green
        RecordingStatus.PARTIAL -> TerminalPalette.Amber
        RecordingStatus.COLLECTING_POST -> TerminalPalette.Cyan
        RecordingStatus.INTERRUPTED -> TerminalPalette.Coral
    }
    TerminalPill(text = effective.label, accent = color)
}

@Composable
fun TerminalScoreChip(
    label: String,
    value: Double?,
    invertRisk: Boolean = false
) {
    val numText = if (value == null || !value.isFinite()) "--" else value.roundToInt().toString()
    val tint = when {
        value == null || !value.isFinite() -> TerminalPalette.Muted
        invertRisk && value <= 25.0 -> TerminalPalette.Green
        invertRisk && value >= 70.0 -> TerminalPalette.Coral
        invertRisk && value >= 45.0 -> TerminalPalette.Amber
        !invertRisk && value >= 70.0 -> TerminalPalette.Green
        !invertRisk && value <= 30.0 -> TerminalPalette.Coral
        else -> TerminalPalette.TextPrimary
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(TerminalPalette.InnerBg)
            .border(1.dp, if (tint == TerminalPalette.Green || tint == TerminalPalette.Coral) tint.copy(alpha = 0.45f) else TerminalPalette.Border, RoundedCornerShape(6.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            color = TerminalPalette.Muted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = numText,
            style = TerminalNumStyle.copy(
                color = tint,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        )
    }
}

@Composable
fun TerminalActionButton(
    text: String,
    accent: Color = TerminalPalette.TextSecondary,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(7.dp)
    val fg = if (enabled) accent else TerminalPalette.Muted.copy(alpha = 0.5f)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(30.dp)
            .clip(shape)
            .background(TerminalPalette.InnerBg)
            .border(1.dp, if (enabled) TerminalPalette.Border else TerminalPalette.BorderSubtle, shape)
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 10.dp)
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
fun TerminalPrimaryButton(
    text: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(7.dp)
    val bg = if (enabled) TerminalPalette.Blue else TerminalPalette.Border
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(32.dp)
            .clip(shape)
            .background(bg)
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 12.dp)
    ) {
        Text(
            text = text,
            color = if (enabled) Color.White else TerminalPalette.Muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
fun TerminalFilterPill(
    text: String,
    selected: Boolean,
    accent: Color = TerminalPalette.Blue,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(7.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .height(28.dp)
            .clip(shape)
            .background(if (selected) accent.copy(alpha = 0.2f) else TerminalPalette.InnerBg)
            .border(1.dp, if (selected) accent else TerminalPalette.Border, shape)
            .clickable { onClick() }
            .padding(horizontal = 9.dp)
    ) {
        Text(
            text = text,
            color = if (selected) accent else TerminalPalette.TextSecondary,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
fun TerminalSearchBar(
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(shape)
            .background(TerminalPalette.InnerBg)
            .border(1.dp, TerminalPalette.Border, shape)
            .padding(horizontal = 10.dp)
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = TerminalPalette.Muted,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Box(modifier = Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(
                    text = placeholder,
                    color = TerminalPalette.Muted,
                    fontSize = 12.sp,
                    maxLines = 1
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(color = TerminalPalette.TextPrimary, fontSize = 12.sp),
                cursorBrush = SolidColor(TerminalPalette.Cyan),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (query.isNotEmpty()) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Clear search",
                tint = TerminalPalette.Muted,
                modifier = Modifier
                    .size(16.dp)
                    .clickable { onQueryChange("") }
            )
        }
    }
}
