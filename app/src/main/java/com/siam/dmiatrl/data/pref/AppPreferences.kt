package com.siam.dmiatrl.data.pref

import android.content.Context
import android.content.SharedPreferences
import com.siam.dmiatrl.data.model.MarketSymbol
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.engine.TelemetryConfig
import com.siam.dmiatrl.indicator.ravv.RavvSettings
import com.siam.dmiatrl.indicator.rit.RawIntensitySettings
import com.siam.dmiatrl.indicator.tsi.TsiSettings
import kotlinx.serialization.json.Json

class AppPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    companion object {
        private const val PREFS_NAME = "dmiatrl_prefs"
        private const val KEY_SYMBOL = "selected_symbol"
        private const val KEY_TIMEFRAME = "selected_timeframe"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_SYMBOLS_JSON = "cached_symbols_json"
        private const val KEY_SYMBOLS_FETCHED_MS = "cached_symbols_fetched_ms"
        private const val KEY_RAVV_SETTINGS_JSON = "ravv_settings_json"
        private const val KEY_TSI_SETTINGS_JSON = "tsi_settings_json"
        private const val KEY_RIT_SETTINGS_JSON = "rit_settings_json"
        private const val KEY_TELEMETRY_CONFIG_JSON = "telemetry_config_json"
        private const val KEY_UNIVERSE_MODE = "universe_mode"
        private const val KEY_CUSTOM_SYMBOLS = "custom_universe_symbols"
        private const val SYMBOLS_TTL_MS = 6L * 3_600_000L
    }

    fun getSelectedSymbol(): String =
        prefs.getString(KEY_SYMBOL, MarketSymbol.DEFAULT_SYMBOL)
            ?.trim()
            ?.uppercase()
            ?.takeIf { it.isNotEmpty() }
            ?: MarketSymbol.DEFAULT_SYMBOL

    fun setSelectedSymbol(symbol: String) {
        prefs.edit().putString(KEY_SYMBOL, symbol.trim().uppercase()).apply()
    }

    fun getSelectedTimeframe(): Timeframe =
        Timeframe.fromApi(prefs.getString(KEY_TIMEFRAME, Timeframe.DEFAULT.apiValue))

    fun setSelectedTimeframe(timeframe: Timeframe) {
        prefs.edit().putString(KEY_TIMEFRAME, timeframe.apiValue).apply()
    }

    fun isDarkTheme(): Boolean = prefs.getBoolean(KEY_DARK_THEME, true)

    fun setDarkTheme(isDark: Boolean) {
        prefs.edit().putBoolean(KEY_DARK_THEME, isDark).apply()
    }

    fun loadCachedSymbols(nowMs: Long = System.currentTimeMillis()): Pair<List<MarketSymbol>, Boolean> {
        val raw = prefs.getString(KEY_SYMBOLS_JSON, null) ?: return emptyList<MarketSymbol>() to false
        val fetchedMs = prefs.getLong(KEY_SYMBOLS_FETCHED_MS, 0L)
        val decoded = runCatching { json.decodeFromString<List<MarketSymbol>>(raw) }
            .getOrElse { emptyList() }
        val isFresh = decoded.isNotEmpty() && (nowMs - fetchedMs) < SYMBOLS_TTL_MS
        return decoded to isFresh
    }

    fun saveCachedSymbols(symbols: List<MarketSymbol>, fetchedAtMs: Long = System.currentTimeMillis()) {
        if (symbols.isEmpty()) return
        runCatching { json.encodeToString(symbols) }.getOrNull()?.let { encoded ->
            prefs.edit()
                .putString(KEY_SYMBOLS_JSON, encoded)
                .putLong(KEY_SYMBOLS_FETCHED_MS, fetchedAtMs)
                .apply()
        }
    }

    fun getRavvSettings(): RavvSettings {
        val raw = prefs.getString(KEY_RAVV_SETTINGS_JSON, null) ?: return RavvSettings()
        return runCatching { json.decodeFromString<RavvSettings>(raw).validated() }
            .getOrElse { RavvSettings() }
    }

    fun saveRavvSettings(settings: RavvSettings) {
        val clean = settings.validated()
        runCatching { json.encodeToString(clean) }.getOrNull()?.let { encoded ->
            prefs.edit().putString(KEY_RAVV_SETTINGS_JSON, encoded).apply()
        }
    }

    fun getTsiSettings(): TsiSettings {
        val raw = prefs.getString(KEY_TSI_SETTINGS_JSON, null) ?: return TsiSettings()
        return runCatching { json.decodeFromString<TsiSettings>(raw).validated() }
            .getOrElse { TsiSettings() }
    }

    fun saveTsiSettings(settings: TsiSettings) {
        val clean = settings.validated()
        runCatching { json.encodeToString(clean) }.getOrNull()?.let { encoded ->
            prefs.edit().putString(KEY_TSI_SETTINGS_JSON, encoded).apply()
        }
    }

    fun getRawIntensitySettings(): RawIntensitySettings {
        val raw = prefs.getString(KEY_RIT_SETTINGS_JSON, null) ?: return RawIntensitySettings()
        return runCatching { json.decodeFromString<RawIntensitySettings>(raw).validated() }
            .getOrElse { RawIntensitySettings() }
    }

    fun saveRawIntensitySettings(settings: RawIntensitySettings) {
        val clean = settings.validated()
        runCatching { json.encodeToString(clean) }.getOrNull()?.let { encoded ->
            prefs.edit().putString(KEY_RIT_SETTINGS_JSON, encoded).apply()
        }
    }

    fun getTelemetryConfig(): TelemetryConfig {
        val raw = prefs.getString(KEY_TELEMETRY_CONFIG_JSON, null) ?: return TelemetryConfig.DEFAULT
        return runCatching { TelemetryConfig.lenientReadCodec.decodeFromString<TelemetryConfig>(raw) }
            .getOrElse { TelemetryConfig.DEFAULT }
    }

    fun saveTelemetryConfig(config: TelemetryConfig) {
        runCatching { TelemetryConfig.codec.encodeToString(config) }.getOrNull()?.let { encoded ->
            prefs.edit().putString(KEY_TELEMETRY_CONFIG_JSON, encoded).apply()
        }
    }

    fun getUniverseMode(): com.siam.dmiatrl.harvester.UniverseMode {
        val raw = prefs.getString(KEY_UNIVERSE_MODE, null)
            ?: return com.siam.dmiatrl.harvester.UniverseMode.CHART_ONLY
        return runCatching { com.siam.dmiatrl.harvester.UniverseMode.valueOf(raw) }
            .getOrElse { com.siam.dmiatrl.harvester.UniverseMode.CHART_ONLY }
    }

    fun setUniverseMode(mode: com.siam.dmiatrl.harvester.UniverseMode) {
        prefs.edit().putString(KEY_UNIVERSE_MODE, mode.name).apply()
    }

    fun getCustomUniverseSymbols(): List<String> =
        prefs.getString(KEY_CUSTOM_SYMBOLS, "")
            .orEmpty()
            .split(",")
            .map { it.trim().uppercase() }
            .filter { it.isNotEmpty() }
            .distinct()

    fun setCustomUniverseSymbols(symbols: List<String>) {
        val clean = symbols.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct()
        prefs.edit().putString(KEY_CUSTOM_SYMBOLS, clean.joinToString(",")).apply()
    }
}
