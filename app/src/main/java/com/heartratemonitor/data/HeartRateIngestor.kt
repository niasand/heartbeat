package com.heartratemonitor.data

import android.util.Log
import com.heartratemonitor.ble.BleConnectionManager
import com.heartratemonitor.ble.ConnectionState
import com.heartratemonitor.data.repository.HeartRateRepository
import com.heartratemonitor.util.HeartRateValidator
import com.heartratemonitor.util.HeartRateWriteBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    private val buffer = HeartRateWriteBuffer()
    private val flushMutex = Mutex()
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
                val shouldFlush = buffer.add(value)
                if (shouldFlush) {
                    flush()
                }
            }
        }
        scope.launch {
            bleConnectionManager.connectionState.collect { state ->
                if (state is ConnectionState.DISCONNECTED || state is ConnectionState.ERROR) {
                    flush()
                }
            }
        }
        scope.launch {
            while (true) {
                delay(1_000L)
                if (buffer.shouldFlush()) {
                    flush()
                }
            }
        }
        scope.launch {
            pruneOldSamples()
        }
    }

    suspend fun flush() {
        flushMutex.withLock {
            val batch = buffer.drain()
            if (batch.isEmpty()) return
            try {
                heartRateRepository.saveHeartRates(batch)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to persist heart rate batch", e)
            }
        }
    }

    private suspend fun pruneOldSamples() {
        try {
            val cutoff = System.currentTimeMillis() - RETENTION_MS
            heartRateRepository.deleteBefore(cutoff)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to prune old heart rates", e)
        }
    }

    companion object {
        private const val TAG = "HeartRateIngestor"
        const val RETENTION_MS = 30L * 24 * 60 * 60 * 1000
    }
}
