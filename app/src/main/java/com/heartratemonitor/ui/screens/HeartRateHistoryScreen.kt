package com.heartratemonitor.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.heartratemonitor.ui.theme.AppColors
import com.heartratemonitor.ui.components.HeartRateWaveView
import com.heartratemonitor.viewmodel.HeartRateViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.heartratemonitor.data.dao.DailyHeartRateStats
import com.heartratemonitor.util.HeartRateZones
import com.heartratemonitor.util.WaveformPoint

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HeartRateHistoryScreen(viewModel: HeartRateViewModel = viewModel()) {
    val dayHeartRates by viewModel.dayHeartRates.collectAsState()
    val minuteHistory by viewModel.minuteHistory.collectAsState()
    val heartRateStats by viewModel.heartRateStats.collectAsState()
    val dailyStats by viewModel.dailyStats.collectAsState()
    val selectedDayStart by viewModel.selectedHistoryDayStart.collectAsState()
    val zoneBreakdown by viewModel.dayZoneBreakdown.collectAsState()
    val maxHeartRate by viewModel.maxHeartRate.collectAsState()

    var showDailyStats by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }

    val dayLabel = remember(selectedDayStart) {
        SimpleDateFormat("M月d日", Locale.CHINA).format(Date(selectedDayStart))
    }
    val waveSamples = remember(dayHeartRates) {
        dayHeartRates.sortedBy { it.timestamp }.map {
            WaveformPoint(it.timestamp, it.heartRate.coerceIn(40, 220))
        }
    }
    val displayStats = heartRateStats ?: HeartRateViewModel.HeartRateStats(0.0, 0, 0, 0)
    val todayStart = HeartRateViewModel.startOfDay(System.currentTimeMillis())
    val minDay = todayStart - 29L * 24 * 60 * 60 * 1000

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(
                onClick = { viewModel.shiftHistoryDay(-1) },
                enabled = selectedDayStart > minDay
            ) { Icon(Icons.Default.ChevronLeft, contentDescription = "前一天") }
            Text(
                text = dayLabel,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable { showDatePicker = true }
            )
            IconButton(
                onClick = { viewModel.shiftHistoryDay(1) },
                enabled = selectedDayStart < todayStart
            ) { Icon(Icons.Default.ChevronRight, contentDescription = "后一天") }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { viewModel.exportCsv(scopeAll = false) },
                modifier = Modifier.weight(1f)
            ) { Text("导出当日 CSV") }
            OutlinedButton(
                onClick = { viewModel.exportCsv(scopeAll = true) },
                modifier = Modifier.weight(1f)
            ) { Text("导出全部 CSV") }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                StatItem("最高", displayStats.max.toString(), AppColors.HeartRateHigh)
                StatItem("平均", displayStats.avg.toInt().toString(), MaterialTheme.colorScheme.primary)
                StatItem("最低", displayStats.min.toString(), AppColors.HeartRateNormal)
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth().height(300.dp),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (showDailyStats) "过去7天心率统计" else "${dayLabel}心率曲线",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "按时序",
                            fontSize = 13.sp,
                            fontWeight = if (!showDailyStats) FontWeight.Bold else FontWeight.Normal,
                            color = if (!showDailyStats) AppColors.HeartRateHigh else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clickable { showDailyStats = false }
                        )
                        Text(
                            text = "按天",
                            fontSize = 13.sp,
                            fontWeight = if (showDailyStats) FontWeight.Bold else FontWeight.Normal,
                            color = if (showDailyStats) AppColors.HeartRateHigh else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clickable { showDailyStats = true }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                if (showDailyStats) {
                    DailyHeartRateChart(
                        dailyStats = dailyStats,
                        onDaySelected = { date ->
                            parseDay(date)?.let {
                                viewModel.selectHistoryDay(it)
                                showDailyStats = false
                            }
                        }
                    )
                } else if (waveSamples.isNotEmpty()) {
                    HeartRateWaveView(
                        samples = waveSamples,
                        modifier = Modifier.fillMaxSize(),
                        showYAxis = true
                    )
                } else {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("当天暂无趋势数据", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                    }
                }
            }
        }

        ZoneBreakdownCard(zoneBreakdown, maxHeartRate)

        Card(
            modifier = Modifier.fillMaxWidth().weight(1f),
            shape = RoundedCornerShape(16.dp)
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(minuteHistory) { bucket ->
                    MinuteHistoryItem(bucket)
                }
            }
        }

        if (minuteHistory.isNotEmpty()) {
            Text(
                text = "按分钟汇总 ${minuteHistory.size} 条 · 原始样本 ${dayHeartRates.size} 条",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center
            )
        }
    }

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = selectedDayStart,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                    val local = HeartRateViewModel.startOfDay(utcTimeMillis)
                    return local in minDay..todayStart
                }
            }
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { viewModel.selectHistoryDay(it) }
                    showDatePicker = false
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("取消") }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }
}

@Composable
fun StatItem(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 8.dp)) {
        Text(text = label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
        Text(text = value, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = color)
        Text(text = "BPM", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
    }
}

@Composable
private fun MinuteHistoryItem(bucket: com.heartratemonitor.util.MinuteHeartRateBucket) {
    val time = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(bucket.minuteStartMillis))
    Row(
        modifier = Modifier.fillMaxWidth().padding(8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = time, style = MaterialTheme.typography.bodyMedium)
        Text(
            text = "最低 ${bucket.min}  平均 ${bucket.avg}  最高 ${bucket.max}",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun ZoneBreakdownCard(breakdown: List<HeartRateZones.ZoneBreakdown>, maxHr: Int) {
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("心率分区（最大心率 $maxHr）", fontWeight = FontWeight.Bold)
            breakdown.forEach { zone ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Z${zone.zone} ${zone.label}", modifier = Modifier.width(72.dp), fontSize = 12.sp)
                    LinearProgressIndicator(
                        progress = { (zone.percent / 100.0).toFloat() },
                        modifier = Modifier.weight(1f).height(8.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("${zone.percent.toInt()}% · ${formatZoneDuration(zone.durationSeconds)}", fontSize = 12.sp)
                }
            }
        }
    }
}

private fun formatZoneDuration(seconds: Int): String {
    val mins = seconds / 60
    val secs = seconds % 60
    return if (mins > 0) "${mins}分${secs}秒" else "${secs}秒"
}

private fun parseDay(date: String): Long? {
    return try {
        val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date) ?: return null
        HeartRateViewModel.startOfDay(parsed.time)
    } catch (_: Exception) {
        null
    }
}

@Composable
private fun DailyHeartRateChart(
    dailyStats: List<DailyHeartRateStats>,
    onDaySelected: (String) -> Unit
) {
    if (dailyStats.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("暂无每日数据", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
        }
        return
    }

    val maxBpm = dailyStats.maxOf { it.maxHeartRate }.coerceAtLeast(1)
    val yAxisMax = ((maxBpm + 9) / 10 * 10).coerceAtLeast(100)
    val chartHeight = 180.dp
    val axisColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
    val highColor = AppColors.HeartRateHigh
    val avgColor = MaterialTheme.colorScheme.primary
    val lowColor = AppColors.HeartRateNormal

    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokeWidth = 1.dp.toPx()
                drawLine(
                    color = axisColor,
                    start = androidx.compose.ui.geometry.Offset(0f, 0f),
                    end = androidx.compose.ui.geometry.Offset(0f, size.height),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round
                )
            }
            Column(
                modifier = Modifier.fillMaxHeight().padding(end = 4.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text("$yAxisMax", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${yAxisMax * 3 / 4}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${yAxisMax / 2}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${yAxisMax / 4}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("0", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(
                modifier = Modifier.fillMaxSize().padding(start = 28.dp, end = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                dailyStats.forEach { day ->
                    val highH = (day.maxHeartRate.toFloat() / yAxisMax) * (chartHeight.value - 20)
                    val avgH = (day.avgHeartRate.toFloat() / yAxisMax) * (chartHeight.value - 20)
                    val lowH = (day.minHeartRate.toFloat() / yAxisMax) * (chartHeight.value - 20)
                    Column(
                        modifier = Modifier.weight(1f).clickable { onDaySelected(day.date) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom
                    ) {
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("${day.minHeartRate}", fontSize = 10.sp, color = lowColor, maxLines = 1)
                                Box(Modifier.width(10.dp).height(lowH.dp.coerceAtLeast(2.dp)).background(color = lowColor, shape = RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)))
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("${day.avgHeartRate.toInt()}", fontSize = 10.sp, color = avgColor, maxLines = 1)
                                Box(Modifier.width(10.dp).height(avgH.dp.coerceAtLeast(2.dp)).background(color = avgColor, shape = RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)))
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("${day.maxHeartRate}", fontSize = 10.sp, color = highColor, maxLines = 1)
                                Box(Modifier.width(10.dp).height(highH.dp.coerceAtLeast(2.dp)).background(color = highColor, shape = RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)))
                            }
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 28.dp, end = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            dailyStats.forEach { day ->
                val dateLabel = if (day.date.length >= 10) day.date.substring(5) else day.date
                Text(
                    text = dateLabel,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).clickable { onDaySelected(day.date) },
                    textAlign = TextAlign.Center
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            LegendDot(color = lowColor, label = "最低")
            Spacer(modifier = Modifier.width(16.dp))
            LegendDot(color = avgColor, label = "平均")
            Spacer(modifier = Modifier.width(16.dp))
            LegendDot(color = highColor, label = "最高")
        }
    }
}

@Composable
private fun RowScope.LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(modifier = Modifier.size(8.dp).background(color, RoundedCornerShape(2.dp)))
        Text(text = label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
