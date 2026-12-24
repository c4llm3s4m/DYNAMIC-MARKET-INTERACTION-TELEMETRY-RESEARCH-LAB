package com.siam.dmiatrl

import android.app.Application
import com.siam.dmiatrl.harvester.HarvesterCoordinator
import com.siam.dmiatrl.harvester.SqliteHarvesterStore
import com.siam.dmiatrl.rule.SqliteRuleStore
import com.siam.dmiatrl.telemetry.SqliteTelemetryStore

/**
 * App-scoped container keeping research stores and [HarvesterCoordinator] tied to the
 * application process lifetime rather than any single screen or ViewModel.
 *
 * NOTE: Monitoring runs strictly while the app process is alive; no fragile foreground
 * service claims guaranteed 24/7 uninterrupted capture. Orphaned `RUNNING` sessions are
 * recovered and marked `INTERRUPTED` on next process startup.
 */
class DmiatrlApplication : Application() {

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
        telemetryStore = SqliteTelemetryStore(this)
        ruleStore = SqliteRuleStore(this)
        harvesterStore = SqliteHarvesterStore(this)
        harvesterCoordinator = HarvesterCoordinator(
            context = this,
            ruleStore = ruleStore,
            store = harvesterStore
        )
    }
}
