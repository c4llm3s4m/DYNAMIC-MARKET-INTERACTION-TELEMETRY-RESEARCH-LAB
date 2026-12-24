package com.siam.dmiatrl

import android.app.Application
import com.siam.dmiatrl.data.network.BinanceFuturesApi
import com.siam.dmiatrl.data.pref.AppPreferences
import com.siam.dmiatrl.harvester.HarvesterCoordinator
import com.siam.dmiatrl.harvester.SqliteHarvesterStore
import com.siam.dmiatrl.rule.SqliteRuleStore
import com.siam.dmiatrl.telemetry.SqliteTelemetryStore

/**
 * App-scoped container keeping research stores, shared rate-limited Binance client,
 * and [HarvesterCoordinator] tied to the application process lifetime.
 */
class DmiatrlApplication : Application() {

    lateinit var api: BinanceFuturesApi
        private set

    lateinit var prefs: AppPreferences
        private set

    lateinit var telemetryStore: SqliteTelemetryStore
        private set

    lateinit var ruleStore: SqliteRuleStore
        private set

    lateinit var harvesterStore: SqliteHarvesterStore
        private set

    lateinit var harvesterCoordinator: HarvesterCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        api = BinanceFuturesApi()
        prefs = AppPreferences(this)
        telemetryStore = SqliteTelemetryStore(this)
        ruleStore = SqliteRuleStore(this)
        harvesterStore = SqliteHarvesterStore(this)
        harvesterCoordinator = HarvesterCoordinator(
            context = this,
            ruleStore = ruleStore,
            store = harvesterStore,
            api = api,
            configProvider = { prefs.getTelemetryConfig() },
            initialUniverseMode = prefs.getUniverseMode(),
            initialCustomSymbols = prefs.getCustomUniverseSymbols(),
            tradableSymbolsProvider = { prefs.loadCachedSymbols().first.map { it.symbol.uppercase() }.toSet() },
            onUniversePrefsChanged = { mode, custom ->
                prefs.setUniverseMode(mode)
                prefs.setCustomUniverseSymbols(custom)
            }
        )
    }
}
