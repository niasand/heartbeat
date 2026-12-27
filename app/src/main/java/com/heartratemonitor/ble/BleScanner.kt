package com.heartratemonitor.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * BLE扫描器
 * 先按 Heart Rate Service UUID 过滤扫描，无结果再短时宽扫。
 */
class BleScanner(private val context: Context) {

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager

    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager.adapter

    private val bluetoothLeScanner
        get() = bluetoothAdapter?.bluetoothLeScanner

    @Volatile
    private var isScanning = false
    @Volatile
    private var fallbackScan = false
    private val timeoutHandler = Handler(Looper.getMainLooper())
    private val fallbackRunnable = Runnable {
        if (isScanning && _devices.value.isEmpty()) {
            Log.d(TAG, "No UUID matches, falling back to balanced wide scan")
            startWideScan()
        }
    }
    private val timeoutRunnable = Runnable {
        Log.d(TAG, "Scan timeout reached, stopping scan")
        stopScan()
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            val deviceName = device.name
            val deviceAddress = device.address
            val advertisesHeartRate = result.scanRecord
                ?.serviceUuids
                ?.any { it.uuid == HeartRateData.HEART_RATE_SERVICE_UUID } == true

            val deviceInfo = DeviceInfo(
                name = deviceName ?: "未知设备",
                address = deviceAddress
            )

            if (advertisesHeartRate || deviceInfo.isCorosDevice()) {
                _devices.value = _devices.value.toMutableSet().apply {
                    add(deviceInfo)
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.e(TAG, "Scan failed with error: $errorCode")
            isScanning = false
            timeoutHandler.removeCallbacks(timeoutRunnable)
            timeoutHandler.removeCallbacks(fallbackRunnable)
            _scanState.value = ScanState.ERROR("扫描失败: $errorCode")
        }
    }

    private val _scanState = MutableStateFlow<ScanState>(ScanState.IDLE)
    val scanState: StateFlow<ScanState> = _scanState

    private val _devices = MutableStateFlow<Set<DeviceInfo>>(emptySet())
    val devices: StateFlow<Set<DeviceInfo>> = _devices

    sealed class ScanState {
        data object IDLE : ScanState()
        data object SCANNING : ScanState()
        data class ERROR(val message: String) : ScanState()
    }

    @SuppressLint("MissingPermission")
    fun startScan() {
        if (isScanning) {
            Log.d(TAG, "Already scanning")
            return
        }

        bluetoothLeScanner?.let { scanner ->
            _devices.value = emptySet()
            fallbackScan = false
            val scanSettings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
                .build()
            val filters = listOf(
                ScanFilter.Builder()
                    .setServiceUuid(ParcelUuid(HeartRateData.HEART_RATE_SERVICE_UUID))
                    .build()
            )
            try {
                scanner.startScan(filters, scanSettings, scanCallback)
                isScanning = true
                _scanState.value = ScanState.SCANNING
                timeoutHandler.removeCallbacks(timeoutRunnable)
                timeoutHandler.removeCallbacks(fallbackRunnable)
                timeoutHandler.postDelayed(fallbackRunnable, FILTERED_SCAN_MS)
                timeoutHandler.postDelayed(timeoutRunnable, SCAN_TIMEOUT_MS)
                Log.d(TAG, "Started filtered heart rate scan")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start scan", e)
                _scanState.value = ScanState.ERROR("启动扫描失败: ${e.message}")
            }
        } ?: run {
            Log.e(TAG, "BluetoothLeScanner is null")
            _scanState.value = ScanState.ERROR("蓝牙未启用或不支持BLE")
        }
    }

    @SuppressLint("MissingPermission")
    private fun startWideScan() {
        val scanner = bluetoothLeScanner ?: return
        try {
            scanner.stopScan(scanCallback)
        } catch (_: Exception) {
        }
        val scanSettings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .build()
        try {
            fallbackScan = true
            scanner.startScan(null, scanSettings, scanCallback)
            Log.d(TAG, "Started balanced wide scan")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start wide scan", e)
            _scanState.value = ScanState.ERROR("启动扫描失败: ${e.message}")
            isScanning = false
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        timeoutHandler.removeCallbacks(timeoutRunnable)
        timeoutHandler.removeCallbacks(fallbackRunnable)
        if (!isScanning) {
            return
        }

        bluetoothLeScanner?.stopScan(scanCallback)
        isScanning = false
        fallbackScan = false
        _scanState.value = ScanState.IDLE
        Log.d(TAG, "Stopped scanning")
    }

    fun clearDevices() {
        _devices.value = emptySet()
    }

    companion object {
        private const val TAG = "BleScanner"
        const val FILTERED_SCAN_MS = 8_000L
        const val SCAN_TIMEOUT_MS = 15_000L
    }
}
