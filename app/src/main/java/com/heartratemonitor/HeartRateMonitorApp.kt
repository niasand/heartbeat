package com.heartratemonitor

import android.app.Application
import com.heartratemonitor.data.HeartRateIngestor
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class HeartRateMonitorApp : Application() {

    @Inject
    lateinit var heartRateIngestor: HeartRateIngestor

    override fun onCreate() {
        super.onCreate()
        heartRateIngestor.start()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        kotlinx.coroutines.runBlocking {
            heartRateIngestor.flush()
        }
    }
}
