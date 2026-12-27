package com.heartratemonitor.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.heartratemonitor.ble.DeviceInfo
import com.heartratemonitor.data.pref.PairedDevice

/**
 * 设备列表对话框
 */
@Composable
fun DeviceListDialog(
    devices: List<DeviceInfo>,
    isScanning: Boolean,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onDismiss: () -> Unit,
    onDeviceSelected: (String) -> Unit,
    scanError: String? = null,
    pairedDevices: List<PairedDevice> = emptyList(),
    connectedAddress: String? = null,
    batteryLevel: Int? = null,
    onDisconnect: (() -> Unit)? = null
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .height(560.dp),
            shape = MaterialTheme.shapes.large
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "选择心率设备",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "关闭")
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                if (connectedAddress != null && onDisconnect != null) {
                    OutlinedButton(
                        onClick = onDisconnect,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("断开当前设备")
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onStartScan,
                        modifier = Modifier.weight(1f),
                        enabled = !isScanning
                    ) {
                        Text(if (isScanning) "扫描中..." else "开始扫描")
                    }

                    OutlinedButton(
                        onClick = onStopScan,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("停止")
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                val pairedAddresses = pairedDevices.map { it.address.lowercase() }.toSet()
                val remembered = pairedDevices.map { DeviceInfo(it.name, it.address) }
                val scannedNew = devices.filterNot { it.address.lowercase() in pairedAddresses }
                val combinedEmpty = remembered.isEmpty() && devices.isEmpty()

                if (scanError != null && combinedEmpty) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = scanError,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                } else if (combinedEmpty) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (isScanning) "正在扫描设备..." else "暂无设备",
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                } else {
                    if (scanError != null) {
                        Text(
                            text = scanError,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (remembered.isNotEmpty()) {
                            item {
                                Text(
                                    "最近使用",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            items(remembered) { device ->
                                val paired = pairedDevices.firstOrNull { it.address == device.address }
                                DeviceItem(
                                    device = device,
                                    highlighted = true,
                                    subtitle = buildString {
                                        append(device.address)
                                        paired?.batteryPercent?.let { append(" · 电量 $it%") }
                                        if (device.address == connectedAddress) append(" · 已连接")
                                    },
                                    onClick = { onDeviceSelected(device.address) }
                                )
                            }
                        }
                        if (scannedNew.isNotEmpty() || (remembered.isEmpty() && devices.isNotEmpty())) {
                            item {
                                Text(
                                    "扫描结果",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            items(if (remembered.isEmpty()) devices else scannedNew) { device ->
                                DeviceItem(
                                    device = device,
                                    highlighted = false,
                                    subtitle = buildString {
                                        append(device.address)
                                        if (device.address == connectedAddress && batteryLevel != null) {
                                            append(" · 电量 $batteryLevel%")
                                        }
                                    },
                                    onClick = { onDeviceSelected(device.address) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DeviceItem(
    device: DeviceInfo,
    onClick: () -> Unit,
    highlighted: Boolean = false,
    subtitle: String = device.address
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (highlighted) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Favorite,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = device.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
            }
        }
    }
}
