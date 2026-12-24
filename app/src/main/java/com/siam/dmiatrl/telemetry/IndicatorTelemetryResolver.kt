package com.siam.dmiatrl.telemetry

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.indicator.ravv.RavvBarOutput
import com.siam.dmiatrl.indicator.rit.RawIntensityBarOutput
import com.siam.dmiatrl.indicator.tsi.TsiBarOutput

import java.security.MessageDigest

/**
 * Extracts verified, strictly namespaced DMIATRL indicator values at a single exact
 * candle `openTimeMs`. Unavailable values are omitted (never coerced to 0).
 */
object IndicatorTelemetryResolver {

    /**
     * Deterministic observation identity preserving distinct source classifications,
     * closed-vs-live state, methodologies, OHLCV, and OI alignment — while deduplicating
     * repeated saves of the exact same observation.
     */
    fun computeChartSnapshotId(
        symbol: String,
        timeframe: Timeframe,
        barOpenTimeMs: Long,
        sourceType: ObservationSourceType = ObservationSourceType.DMIATRL_HISTORICAL_RECONSTRUCTION,
        isClosed: Boolean = true,
        selectionType: String = "CANDLE",
        methodologyFingerprint: String = "",
        oiContracts: Double? = null
    ): String {
        val raw = "${symbol.trim().uppercase()}|${timeframe.apiValue}|$barOpenTimeMs|" +
            "${sourceType.name}|$isClosed|$selectionType|$methodologyFingerprint|${oiContracts ?: "NA"}"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return buildString(24) {
            for (i in 0 until 12) {
                append(((digest[i].toInt() and 0xFF) or 0x100).toString(16).substring(1))
            }
        }
    }

    fun buildChartSnapshot(
        symbol: String,
        timeframe: Timeframe,
        candle: Candle,
        ravvBar: RavvBarOutput?,
        tsiBar: TsiBarOutput?,
        ritBar: RawIntensityBarOutput?,
        capturedAtMs: Long = System.currentTimeMillis(),
        selectionType: String = "CANDLE",
        rangeStartMs: Long? = null,
        rangeEndMs: Long? = null,
        hasGaps: Boolean = false,
        gapCount: Int = 0,
        oiStatusLabel: String? = null,
        oiSource: String? = null
    ): SavedChartSnapshot {
        val cleanSym = symbol.trim().uppercase()
        val ind = resolveAt(
            symbol = cleanSym,
            timeframe = timeframe,
            openTimeMs = candle.openTimeMs,
            ravvBar = ravvBar,
            tsiBar = tsiBar,
            ritBar = ritBar
        )
        val sourceType = if (candle.isClosed) {
            ObservationSourceType.DMIATRL_HISTORICAL_RECONSTRUCTION
        } else {
            ObservationSourceType.DMIATRL_LIVE_CAPTURE
        }
        val oiContracts = tsiBar?.takeIf { it.openTimeMs == candle.openTimeMs }
            ?.alignedOiContracts?.takeIf { it.isFinite() && it > 0.0 }
        val oiTs = tsiBar?.takeIf { it.openTimeMs == candle.openTimeMs }?.oiSourceTimestampMs

        val missing = ArrayList<String>()
        if (!ind.hasValue("dmiatrl.ravv.adx")) missing.add("RAVV ADX")
        if (!ind.hasValue("dmiatrl.ravv.vwap")) missing.add("RAVV VWAP (inactive/warmup)")
        if (!ind.hasValue("dmiatrl.tsi.tsi")) missing.add("TSI (OI unavailable/warmup)")
        if (!ind.hasValue("dmiatrl.rit.rawMovePct")) missing.add("RIT")
        if (oiContracts == null) missing.add("OI (${oiStatusLabel ?: "unavailable"})")

        val coverage = when {
            ind.isEmpty && oiContracts == null -> TelemetryAvailability.NO_DATA
            hasGaps || missing.isNotEmpty() -> TelemetryAvailability.PARTIAL
            else -> TelemetryAvailability.AVAILABLE
        }
        val methodologyFp = ind.methodologyTags.entries
            .sortedBy { it.key }
            .joinToString(",") { "${it.key}${it.value}" }

        return SavedChartSnapshot(
            snapshotId = computeChartSnapshotId(
                symbol = cleanSym,
                timeframe = timeframe,
                barOpenTimeMs = candle.openTimeMs,
                sourceType = sourceType,
                isClosed = candle.isClosed,
                selectionType = selectionType,
                methodologyFingerprint = methodologyFp,
                oiContracts = oiContracts
            ),
            symbol = cleanSym,
            timeframe = timeframe,
            barOpenTimeMs = candle.openTimeMs,
            barCloseTimeMs = candle.closeTimeMs,
            capturedAtMs = capturedAtMs,
            isClosed = candle.isClosed,
            open = candle.open,
            high = candle.high,
            low = candle.low,
            close = candle.close,
            volume = candle.volume,
            indicatorSnapshot = ind,
            sourceTag = sourceType.label,
            sourceType = sourceType,
            selectionType = selectionType,
            rangeStartMs = rangeStartMs,
            rangeEndMs = rangeEndMs,
            hasGaps = hasGaps,
            gapCount = gapCount,
            oiContracts = oiContracts,
            oiSourceTimestampMs = oiTs,
            oiStatusLabel = oiStatusLabel,
            oiSource = oiSource,
            missingFields = missing,
            coverageStatus = coverage
        )
    }

    fun resolveAt(
        symbol: String,
        timeframe: Timeframe,
        openTimeMs: Long,
        ravvBar: RavvBarOutput?,
        tsiBar: TsiBarOutput?,
        ritBar: RawIntensityBarOutput?
    ): IndicatorBarSnapshot {
        val nums = LinkedHashMap<String, Double>()
        val enums = LinkedHashMap<String, String>()
        val bools = LinkedHashMap<String, Boolean>()
        val tags = LinkedHashMap<String, String>()
        var isClosed = true

        if (ravvBar != null && ravvBar.openTimeMs == openTimeMs) {
            isClosed = isClosed && ravvBar.isClosed
            tags[TelemetryFieldNamespace.RAVV.prefix] = TelemetryFieldCatalog.RAVV_METHODOLOGY
            ravvBar.adx?.takeIf { it.isFinite() }?.let { nums["dmiatrl.ravv.adx"] = it }
            ravvBar.plusDi?.takeIf { it.isFinite() }?.let { nums["dmiatrl.ravv.plusDi"] = it }
            ravvBar.minusDi?.takeIf { it.isFinite() }?.let { nums["dmiatrl.ravv.minusDi"] = it }
            ravvBar.vwap?.takeIf { it.isFinite() }?.let { nums["dmiatrl.ravv.vwap"] = it }
            ravvBar.deviation?.takeIf { it.isFinite() }?.let { nums["dmiatrl.ravv.deviation"] = it }
            ravvBar.upper1?.takeIf { it.isFinite() }?.let { nums["dmiatrl.ravv.upper1"] = it }
            ravvBar.upper2?.takeIf { it.isFinite() }?.let { nums["dmiatrl.ravv.upper2"] = it }
            ravvBar.upper3?.takeIf { it.isFinite() }?.let { nums["dmiatrl.ravv.upper3"] = it }
            ravvBar.lower1?.takeIf { it.isFinite() }?.let { nums["dmiatrl.ravv.lower1"] = it }
            ravvBar.lower2?.takeIf { it.isFinite() }?.let { nums["dmiatrl.ravv.lower2"] = it }
            ravvBar.lower3?.takeIf { it.isFinite() }?.let { nums["dmiatrl.ravv.lower3"] = it }
            bools["dmiatrl.ravv.trendActive"] = ravvBar.trendActive
        }

        if (tsiBar != null && tsiBar.openTimeMs == openTimeMs) {
            isClosed = isClosed && tsiBar.isClosed
            tags[TelemetryFieldNamespace.TSI.prefix] = TelemetryFieldCatalog.TSI_METHODOLOGY
            tsiBar.tsi?.takeIf { it.isFinite() }?.let { nums["dmiatrl.tsi.tsi"] = it }
            tsiBar.tsiRaw?.takeIf { it.isFinite() }?.let { nums["dmiatrl.tsi.tsiRaw"] = it }
            tsiBar.rawMovePct?.takeIf { it.isFinite() }?.let { nums["dmiatrl.tsi.rawMovePct"] = it }
            tsiBar.rawIntensityYardstick?.takeIf { it.isFinite() }?.let { nums["dmiatrl.tsi.rawIntensityYardstick"] = it }
            tsiBar.volScaleFactor?.takeIf { it.isFinite() }?.let { nums["dmiatrl.tsi.volScaleFactor"] = it }
            tsiBar.intensityScore?.takeIf { it.isFinite() }?.let { nums["dmiatrl.tsi.intensityScore"] = it }
            tsiBar.adx?.takeIf { it.isFinite() }?.let { nums["dmiatrl.tsi.adx"] = it }
            tsiBar.atr14?.takeIf { it.isFinite() }?.let { nums["dmiatrl.tsi.atr14"] = it }
            tsiBar.vwapScore?.takeIf { it.isFinite() }?.let { nums["dmiatrl.tsi.vwapScore"] = it }
            tsiBar.oiDelta?.takeIf { it.isFinite() }?.let { nums["dmiatrl.tsi.oiDelta"] = it }
            tsiBar.retentionScore?.takeIf { it.isFinite() }?.let { nums["dmiatrl.tsi.retentionScore"] = it }
            enums["dmiatrl.tsi.status"] = tsiBar.status.label
        }

        if (ritBar != null && ritBar.openTimeMs == openTimeMs) {
            isClosed = isClosed && ritBar.isClosed
            tags[TelemetryFieldNamespace.RIT.prefix] = TelemetryFieldCatalog.RIT_METHODOLOGY
            ritBar.rawMovePct?.takeIf { it.isFinite() }?.let { nums["dmiatrl.rit.rawMovePct"] = it }
            ritBar.yardstickSma?.takeIf { it.isFinite() }?.let { nums["dmiatrl.rit.yardstickSma"] = it }
            bools["dmiatrl.rit.isRising"] = ritBar.isRising
            bools["dmiatrl.rit.isSpike"] = ritBar.isSpike
            bools["dmiatrl.rit.isDrop"] = ritBar.isDrop
            enums["dmiatrl.rit.signal"] = ritBar.signal.label
        }

        return IndicatorBarSnapshot(
            symbol = symbol.trim().uppercase(),
            timeframe = timeframe,
            openTimeMs = openTimeMs,
            isClosed = isClosed,
            numericValues = nums,
            enumValues = enums,
            booleanValues = bools,
            methodologyTags = tags
        )
    }
}
