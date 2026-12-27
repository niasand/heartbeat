package com.heartratemonitor

import android.app.Application
import com.heartratemonitor.data.HeartRateIngestor
import com.heartratemonitor.data.pref.PreferencesManager
import com.heartratemonitor.service.AutoSyncWorker
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class HeartRateMonitorApp : Application() {

    @Inject
    lateinit var heartRateIngestor: HeartRateIngestor

    @Inject
    lateinit var preferencesManager: PreferencesManager

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        heartRateIngestor.start()
        appScope.launch {
            preferencesManager.autoCloudSyncFlow.collectLatest { enabled ->
                if (enabled) {
                    AutoSyncWorker.schedulePeriodic(this@HeartRateMonitorApp)
                } else {
                    AutoSyncWorker.cancelPeriodic(this@HeartRateMonitorApp)
                }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        kotlinx.coroutines.runBlocking {
            heartRateIngestor.flush()
        }
        if (preferencesManager.cachedAutoCloudSync) {
            AutoSyncWorker.enqueueOnce(this)
        }
    }
}
