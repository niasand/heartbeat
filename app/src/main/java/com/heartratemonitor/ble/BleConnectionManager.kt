package com.heartratemonitor.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * BLE连接管理器
 * 负责连接心率带并监听心率数据
 */
class BleConnectionManager(private val context: Context) {

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager.adapter

    private var bluetoothGatt: BluetoothGatt? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var lastConnectedDeviceAddress: String? = null
    private var autoReconnectEnabled = true
    private var isAutoReconnecting = false
    private val maxReconnectAttempts = 10
    private var reconnectAttempts = 0

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState

    private val _heartRateFlow = MutableStateFlow<HeartRateData?>(null)
    val heartRateFlow: StateFlow<HeartRateData?> = _heartRateFlow

    private val _sessionStartTime = MutableStateFlow<Long?>(null)
    val sessionStartTime: StateFlow<Long?> = _sessionStartTime

    private val _connectedDeviceName = MutableStateFlow<String?>(null)
    val connectedDeviceName: StateFlow<String?> = _connectedDeviceName

    private val _connectedDeviceAddress = MutableStateFlow<String?>(null)
    val connectedDeviceAddress: StateFlow<String?> = _connectedDeviceAddress

    private val _batteryLevel = MutableStateFlow<Int?>(null)
    val batteryLevel: StateFlow<Int?> = _batteryLevel

    @Volatile
    private var userInitiatedDisconnect = false

    private var lastHeartRateTimestamp = 0L
    private val heartbeatTimeoutMs = 20_000L
    private var heartbeatWatchJob: kotlinx.coroutines.Job? = null
    private var hasReceivedData = false
    private var disconnectedByTimeout = false

    private var toneGenerator: ToneGenerator? = null
    private var beepJob: kotlinx.coroutines.Job? = null
    @Volatile private var isBeepEnabled = true
    @Volatile private var currentBeepInterval: Long = 1200L

    private val _autoReconnectState = MutableStateFlow<AutoReconnectState>(AutoReconnectState.IDLE)
    val autoReconnectState: StateFlow<AutoReconnectState> = _autoReconnectState

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.e(TAG, "GATT connection failed, status=$status, newState=$newState")
                _connectionState.value = ConnectionState.ERROR("连接失败: $status")
                _sessionStartTime.value = null
                _batteryLevel.value = null
                stopHeartbeatWatch()
                stopBeepLoop()
                closeGatt(gatt)
                if (autoReconnectEnabled && lastConnectedDeviceAddress != null && !isAutoReconnecting) {
                    startAutoReconnect()
                }
                return
            }

            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    Log.d(TAG, "Connected to device")
                    _connectionState.value = ConnectionState.CONNECTED
                    _sessionStartTime.value = System.currentTimeMillis()
                    lastConnectedDeviceAddress = gatt.device.address
                    _connectedDeviceAddress.value = gatt.device.address
                    _connectedDeviceName.value = safeDeviceName(gatt)
                    userInitiatedDisconnect = false
                    reconnectAttempts = 0
                    isAutoReconnecting = false
                    _autoReconnectState.value = AutoReconnectState.IDLE
                    hasReceivedData = false
                    disconnectedByTimeout = false
                    startHeartbeatWatch()
                    gatt.discoverServices()
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    Log.d(TAG, "Disconnected from device")
                    _connectionState.value = ConnectionState.DISCONNECTED
                    _sessionStartTime.value = null
                    _batteryLevel.value = null
                    _heartRateFlow.value = null
                    stopHeartbeatWatch()
                    stopBeepLoop()
                    closeGatt(gatt)
                    if (autoReconnectEnabled && lastConnectedDeviceAddress != null && !isAutoReconnecting) {
                        startAutoReconnect()
                    }
                }
                else -> {
                    Log.d(TAG, "Connection state changed: $newState, status: $status")
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                Log.d(TAG, "Services discovered")
                enableHeartRateNotifications(gatt)
            } else {
                Log.e(TAG, "Service discovery failed: $status")
                _connectionState.value = ConnectionState.ERROR("服务发现失败")
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            handleHeartRateCharacteristic(characteristic, value)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            @Suppress("DEPRECATION")
            handleHeartRateCharacteristic(characteristic, characteristic.value)
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                readBatteryLevel(gatt)
            }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            handleBatteryRead(characteristic, value, status)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            @Suppress("DEPRECATION")
            handleBatteryRead(characteristic, characteristic.value, status)
        }
    }

    private fun handleHeartRateCharacteristic(
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray?
    ) {
        if (characteristic.uuid != HeartRateData.HEART_RATE_MEASUREMENT_UUID) return
        if (value == null) return
        try {
            val measurement = HeartRateData.parseMeasurement(value)
            _heartRateFlow.value = measurement
            lastHeartRateTimestamp = System.currentTimeMillis()
            hasReceivedData = true
            if (isBeepEnabled) {
                ensureBeepLoopRunning()
                currentBeepInterval = calculateBeepInterval(measurement.value)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse heart rate", e)
        }
    }

    fun setLastDeviceAddress(address: String?) {
        lastConnectedDeviceAddress = address
    }

    fun getLastDeviceAddress(): String? = lastConnectedDeviceAddress

    fun setAutoReconnectEnabled(enabled: Boolean) {
        autoReconnectEnabled = enabled
        if (!enabled) {
            isAutoReconnecting = false
            _autoReconnectState.value = AutoReconnectState.IDLE
        }
    }

    private fun startAutoReconnect() {
        if (lastConnectedDeviceAddress == null || isAutoReconnecting) {
            return
        }

        isAutoReconnecting = true
        reconnectAttempts = 0
        scope.launch {
            attemptReconnect()
        }
    }

    private suspend fun attemptReconnect() {
        while (reconnectAttempts < maxReconnectAttempts && isAutoReconnecting && autoReconnectEnabled) {
            if (_connectionState.value == ConnectionState.CONNECTED) {
                return
            }

            reconnectAttempts++
            _autoReconnectState.value = AutoReconnectState.RECONNECTING(reconnectAttempts, maxReconnectAttempts)
            Log.d(TAG, "Auto reconnect attempt $reconnectAttempts/$maxReconnectAttempts")

            val backoffMs = (2000L * reconnectAttempts).coerceAtMost(30_000L)
            delay(backoffMs)

            if (_connectionState.value == ConnectionState.CONNECTED) {
                return
            }

            lastConnectedDeviceAddress?.let { address ->
                if (_connectionState.value != ConnectionState.CONNECTING) {
                    connectToDeviceInternal(address)
                }
            }

            delay(1000L)
        }

        if (reconnectAttempts >= maxReconnectAttempts && _connectionState.value != ConnectionState.CONNECTED) {
            Log.d(TAG, "Auto reconnect failed after $maxReconnectAttempts attempts")
            _autoReconnectState.value = AutoReconnectState.FAILED
            isAutoReconnecting = false
        }
    }

    fun stopAutoReconnect() {
        isAutoReconnecting = false
        _autoReconnectState.value = AutoReconnectState.IDLE
    }

    @SuppressLint("MissingPermission")
    fun connectToDevice(deviceAddress: String): Boolean {
        lastConnectedDeviceAddress = deviceAddress
        autoReconnectEnabled = true
        return connectToDeviceInternal(deviceAddress)
    }

    @SuppressLint("MissingPermission")
    private fun connectToDeviceInternal(deviceAddress: String): Boolean {
        bluetoothAdapter?.getRemoteDevice(deviceAddress)?.let { device ->
            try {
                closeExistingGatt()
                _connectionState.value = ConnectionState.CONNECTING
                bluetoothGatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    device.connectGatt(context, false, gattCallback, android.bluetooth.BluetoothDevice.TRANSPORT_LE)
                } else {
                    device.connectGatt(context, false, gattCallback)
                }
                return bluetoothGatt != null
            } catch (e: Exception) {
                Log.e(TAG, "Failed to connect to device", e)
                _connectionState.value = ConnectionState.ERROR("连接失败: ${e.message}")
                return false
            }
        }
        _connectionState.value = ConnectionState.ERROR("设备不存在")
        return false
    }

    fun disconnect() {
        userInitiatedDisconnect = true
        autoReconnectEnabled = false
        isAutoReconnecting = false
        _autoReconnectState.value = AutoReconnectState.IDLE
        stopHeartbeatWatch()
        stopBeepLoop()
        releaseToneGenerator()
        closeExistingGatt(disconnectFirst = true)
        _connectionState.value = ConnectionState.DISCONNECTED
        _sessionStartTime.value = null
        _heartRateFlow.value = null
        _batteryLevel.value = null
    }

    fun wasUserInitiatedDisconnect(): Boolean = userInitiatedDisconnect

    fun wasDisconnectedByTimeout(): Boolean = disconnectedByTimeout

    fun disconnectWithAutoReconnect() {
        closeExistingGatt(disconnectFirst = true)
    }

    @SuppressLint("MissingPermission")
    private fun enableHeartRateNotifications(gatt: BluetoothGatt) {
        val service = gatt.getService(HeartRateData.HEART_RATE_SERVICE_UUID)
        if (service == null) {
            Log.e(TAG, "Heart Rate Service not found")
            _connectionState.value = ConnectionState.ERROR("心率服务未找到")
            return
        }

        val characteristic = service.getCharacteristic(HeartRateData.HEART_RATE_MEASUREMENT_UUID)
        if (characteristic == null) {
            Log.e(TAG, "Heart Rate Measurement characteristic not found")
            _connectionState.value = ConnectionState.ERROR("心率特征未找到")
            return
        }

        val notificationSet = gatt.setCharacteristicNotification(characteristic, true)
        if (!notificationSet) {
            Log.e(TAG, "Failed to enable characteristic notification")
            _connectionState.value = ConnectionState.ERROR("无法启用心率通知")
            return
        }

        val descriptor = characteristic.getDescriptor(
            java.util.UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
        )
        if (descriptor == null) {
            Log.e(TAG, "CCCD descriptor missing")
            _connectionState.value = ConnectionState.ERROR("心率通知描述符缺失")
            return
        }

        val writeOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }
        if (!writeOk) {
            Log.e(TAG, "Failed to write CCCD descriptor")
            _connectionState.value = ConnectionState.ERROR("启用心率通知失败")
            return
        }

        Log.d(TAG, "Heart rate notifications enabled")
    }

    @SuppressLint("MissingPermission")
    private fun readBatteryLevel(gatt: BluetoothGatt) {
        val batteryService = gatt.getService(HeartRateData.BATTERY_SERVICE_UUID) ?: return
        val batteryChar = batteryService.getCharacteristic(HeartRateData.BATTERY_LEVEL_UUID) ?: return
        try {
            gatt.readCharacteristic(batteryChar)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read battery level", e)
        }
    }

    private fun handleBatteryRead(
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray?,
        status: Int
    ) {
        if (characteristic.uuid != HeartRateData.BATTERY_LEVEL_UUID) return
        if (status != BluetoothGatt.GATT_SUCCESS || value == null || value.isEmpty()) return
        val percent = value[0].toInt() and 0xFF
        if (percent in 0..100) {
            _batteryLevel.value = percent
        }
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(gatt: BluetoothGatt): String {
        return try {
            gatt.device.name?.takeIf { it.isNotBlank() } ?: "心率设备"
        } catch (_: SecurityException) {
            "心率设备"
        }
    }

    @SuppressLint("MissingPermission")
    private fun closeExistingGatt(disconnectFirst: Boolean = true) {
        val gatt = bluetoothGatt ?: return
        try {
            if (disconnectFirst) {
                gatt.disconnect()
            }
        } catch (_: Exception) {
        }
        try {
            gatt.close()
        } catch (_: Exception) {
        }
        bluetoothGatt = null
    }

    private fun closeGatt(gatt: BluetoothGatt) {
        try {
            gatt.close()
        } catch (_: Exception) {
        }
        if (bluetoothGatt === gatt) {
            bluetoothGatt = null
        }
    }

    private fun startHeartbeatWatch() {
        stopHeartbeatWatch()
        lastHeartRateTimestamp = System.currentTimeMillis()
        heartbeatWatchJob = scope.launch {
            while (true) {
                delay(5000L)
                if (_connectionState.value != ConnectionState.CONNECTED) {
                    return@launch
                }
                if (!hasReceivedData) {
                    continue
                }
                val elapsed = System.currentTimeMillis() - lastHeartRateTimestamp
                if (elapsed > heartbeatTimeoutMs) {
                    Log.w(TAG, "Heartbeat timeout: no data for ${elapsed}ms, forcing disconnect")
                    disconnectedByTimeout = true
                    _connectionState.value = ConnectionState.DISCONNECTED
                    _sessionStartTime.value = null
                    _heartRateFlow.value = null
                    _batteryLevel.value = null
                    stopHeartbeatWatch()
                    stopBeepLoop()
                    closeExistingGatt(disconnectFirst = true)
                    if (autoReconnectEnabled && lastConnectedDeviceAddress != null && !isAutoReconnecting) {
                        startAutoReconnect()
                    }
                    return@launch
                }
            }
        }
    }

    private fun stopHeartbeatWatch() {
        heartbeatWatchJob?.cancel()
        heartbeatWatchJob = null
    }

    fun setBeepEnabled(enabled: Boolean) {
        isBeepEnabled = enabled
        if (!enabled) stopBeepLoop()
    }

    private fun ensureBeepLoopRunning() {
        if (beepJob?.isActive == true) return
        try {
            if (toneGenerator == null) {
                toneGenerator = ToneGenerator(AudioManager.STREAM_MUSIC, 100)
            }
        } catch (e: Exception) {
            Log.w(TAG, "ToneGenerator init failed", e)
            return
        }
        beepJob = scope.launch {
            while (true) {
                val interval = currentBeepInterval
                try {
                    toneGenerator?.stopTone()
                    toneGenerator?.startTone(ToneGenerator.TONE_CDMA_PIP, 150)
                } catch (e: Exception) {
                    Log.w(TAG, "Beep failed", e)
                }
                val nextTime = System.currentTimeMillis() + interval
                delay((nextTime - System.currentTimeMillis()).coerceAtLeast(0L))
            }
        }
    }

    private fun stopBeepLoop() {
        beepJob?.cancel()
        beepJob = null
        currentBeepInterval = 1200L
        releaseToneGenerator()
    }

    private fun releaseToneGenerator() {
        try {
            toneGenerator?.release()
        } catch (_: Exception) {
        }
        toneGenerator = null
    }

    fun release() {
        disconnect()
        scope.cancel()
    }

    private fun calculateBeepInterval(heartRate: Int): Long {
        val baseInterval = 1200L
        val speedMultiplier = when {
            heartRate > 165 -> 2.0
            heartRate > 150 -> 1.8
            heartRate > 130 -> 1.5
            heartRate > 120 -> 1.3
            else -> 1.0
        }
        return (baseInterval / speedMultiplier).toLong()
    }

    companion object {
        private const val TAG = "BleConnectionManager"
    }
}

sealed class ConnectionState {
    data object DISCONNECTED : ConnectionState()
    data object CONNECTING : ConnectionState()
    data object CONNECTED : ConnectionState()
    data class ERROR(val message: String) : ConnectionState()
}

sealed class AutoReconnectState {
    data object IDLE : AutoReconnectState()
    data class RECONNECTING(val attempt: Int, val maxAttempts: Int) : AutoReconnectState()
    data object FAILED : AutoReconnectState()
}
