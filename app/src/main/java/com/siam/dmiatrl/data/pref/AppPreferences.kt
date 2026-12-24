package com.siam.dmiatrl.data.pref

import android.content.Context
import android.content.SharedPreferences
import com.siam.dmiatrl.data.model.MarketSymbol
import com.siam.dmiatrl.data.model.Timeframe
import kotlinx.serialization.json.Json

class AppPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        private const val PREFS_NAME = "dmiatrl_prefs"
        private const val KEY_SYMBOL = "selected_symbol"
        private const val KEY_TIMEFRAME = "selected_timeframe"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_SYMBOLS_JSON = "cached_symbols_json"
        private const val KEY_SYMBOLS_FETCHED_MS = "cached_symbols_fetched_ms"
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
}
