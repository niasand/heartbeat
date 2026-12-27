package com.heartratemonitor.data

import android.util.Log
import com.heartratemonitor.ble.BleConnectionManager
import com.heartratemonitor.data.repository.HeartRateRepository
import com.heartratemonitor.util.HeartRateValidator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single writer for incoming BLE heart-rate samples.
 * UI ViewModels must not persist samples themselves.
 */
@Singleton
class HeartRateIngestor @Inject constructor(
    private val bleConnectionManager: BleConnectionManager,
    private val heartRateRepository: HeartRateRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            bleConnectionManager.heartRateFlow.collect { data ->
                val value = data?.value ?: return@collect
                if (!HeartRateValidator.isValid(value)) {
                    Log.w(TAG, "Ignoring invalid heart rate: $value")
                    return@collect
                }
                try {
                    heartRateRepository.saveHeartRate(value)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to persist heart rate", e)
                }
            }
        }
    }

    companion object {
        private const val TAG = "HeartRateIngestor"
    }
}
