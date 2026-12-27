package com.heartratemonitor.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * BLE扫描器
 * 负责扫描附近的心率带设备
 */
class BleScanner(private val context: Context) {

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager

    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager.adapter

    private val bluetoothLeScanner: BluetoothLeScanner?
        get() = bluetoothAdapter?.bluetoothLeScanner

    @Volatile
    private var isScanning = false
    private val timeoutHandler = Handler(Looper.getMainLooper())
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

            val scanSettings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
                .build()

            // Hardware UUID filters miss straps that only expose 0x180D after connect.
            // Keep an unfiltered scan, then accept devices that advertise the Heart Rate
            // service or match the known name list.
            try {
                scanner.startScan(null, scanSettings, scanCallback)
                isScanning = true
                _scanState.value = ScanState.SCANNING
                timeoutHandler.removeCallbacks(timeoutRunnable)
                timeoutHandler.postDelayed(timeoutRunnable, SCAN_TIMEOUT_MS)
                Log.d(TAG, "Started scanning for heart rate devices")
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
    fun stopScan() {
        timeoutHandler.removeCallbacks(timeoutRunnable)
        if (!isScanning) {
            return
        }

        bluetoothLeScanner?.stopScan(scanCallback)
        isScanning = false
        _scanState.value = ScanState.IDLE
        Log.d(TAG, "Stopped scanning")
    }

    fun clearDevices() {
        _devices.value = emptySet()
    }

    companion object {
        private const val TAG = "BleScanner"
        const val SCAN_TIMEOUT_MS = 15_000L
    }
}
