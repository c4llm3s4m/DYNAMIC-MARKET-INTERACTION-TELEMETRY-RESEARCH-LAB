package com.siam.dmiatrl.ui.utils

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

object FormatUtils {

    private val symbols = DecimalFormatSymbols(Locale.US)

    fun formatPrice(value: Double?, precision: Int = 2): String {
        if (value == null || !value.isFinite()) return "—"
        val safePrec = precision.coerceIn(0, 8)
        val pattern = if (safePrec == 0) "#,##0" else "#,##0.${"0".repeat(safePrec)}"
        return DecimalFormat(pattern, symbols).format(value)
    }

    fun formatVolume(value: Double?): String {
        if (value == null || !value.isFinite()) return "—"
        val absVal = abs(value)
        return when {
            absVal >= 1_000_000_000 -> String.format(Locale.US, "%.2fB", value / 1_000_000_000.0)
            absVal >= 1_000_000 -> String.format(Locale.US, "%.2fM", value / 1_000_000.0)
            absVal >= 1_000 -> String.format(Locale.US, "%.2fK", value / 1_000.0)
            absVal >= 1 -> String.format(Locale.US, "%.2f", value)
            else -> String.format(Locale.US, "%.4f", value)
        }
    }

    fun formatSignedPct(value: Double?): String {
        if (value == null || !value.isFinite()) return "—"
        return String.format(Locale.US, "%+.2f%%", value)
    }

    fun formatTimestampUtc(epochMs: Long): String {
        if (epochMs <= 0L) return "—"
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return "${sdf.format(Date(epochMs))} UTC"
    }

    fun formatTimestampLocal(epochMs: Long): String {
        if (epochMs <= 0L) return "—"
        val sdf = SimpleDateFormat("MMM dd, HH:mm", Locale.US)
        sdf.timeZone = TimeZone.getDefault()
        return sdf.format(Date(epochMs))
    }

    fun formatDuration(durationMs: Long): String {
        if (durationMs <= 0L) return "0m"
        val totalMinutes = durationMs / 60_000L
        val days = totalMinutes / 1440L
        val hours = (totalMinutes % 1440L) / 60L
        val mins = totalMinutes % 60L
        return buildString {
            if (days > 0) append("${days}d ")
            if (hours > 0) append("${hours}h ")
            if (mins > 0 || isEmpty()) append("${mins}m")
        }.trim()
    }

    fun formatAge(lastUpdateMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (lastUpdateMs <= 0L) return "—"
        val sec = ((nowMs - lastUpdateMs).coerceAtLeast(0L)) / 1000L
        return when {
            sec < 2L -> "now"
            sec < 60L -> "${sec}s ago"
            sec < 3_600L -> "${sec / 60L}m ago"
            else -> "${sec / 3_600L}h ago"
        }
    }
}
