package com.battery.tracker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import com.battery.tracker.util.WatcherPrefs
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.battery.tracker.data.BatteryDao
import com.battery.tracker.data.BatteryRecord
import com.battery.tracker.data.Device
import com.battery.tracker.util.DeviceBattery
import com.battery.tracker.util.SessionManager
import com.battery.tracker.util.analyze
import com.battery.tracker.util.formatWattsSigned
import com.battery.tracker.util.estimatedPercentSince
import com.battery.tracker.util.formatAgo
import com.battery.tracker.util.rememberClockTicker
import com.battery.tracker.util.formatHours
import com.battery.tracker.util.formatTime
import com.battery.tracker.util.hoursUntil
import com.battery.tracker.util.predictNextChargeTime
import com.battery.tracker.util.rememberDeviceBattery
import kotlinx.coroutines.launch

private const val LOW_BATTERY_TARGET = 20

@Composable
fun HomeScreen(dao: BatteryDao, onNavigate: (Page) -> Unit) {
    val scope = rememberCoroutineScope()
    val battery = rememberDeviceBattery()
    // 相对时间（上次充电 x 前、预计下次充电）需要定时刷新
    val now = rememberClockTicker(10_000L)
    val devices by dao.allDevices().collectAsState(initial = emptyList())
    val records by dao.allRecords().collectAsState(initial = emptyList())
    val activeSessions by dao.activeSessions().collectAsState(initial = emptyList())

    var showAddDevice by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }

    // 弹窗打开时，返回手势只关闭弹窗，不退出应用
    BackHandler(enabled = showAddDevice || showPicker) {
        showAddDevice = false
        showPicker = false
    }

    val phoneDevice = devices.firstOrNull { it.type == "phone" }
    val phoneSession = activeSessions.firstOrNull { it.deviceId == phoneDevice?.id }
    val phoneSummary = analyze(records.filter { r -> r.deviceId == phoneDevice?.id })

    // 应用内实时对账：插着充电但没有会话就自动开始，拔掉就自动结束
    LaunchedEffect(phoneDevice?.id, battery.charging, battery.available) {
        val device = phoneDevice ?: return@LaunchedEffect
        if (battery.available) {
            SessionManager.reconcile(dao, device.id, battery.percent, battery.charging || battery.plugged)
        }
    }

    LiquidBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(6.dp))

            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text("续航记录", style = TitleStyle)
                    Spacer(Modifier.height(4.dp))
                    val watching = WatcherPrefs.isEnabled(LocalContext.current)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (watching) AccentMint else TextTertiary)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (watching) "后台监测中，插电自动开始" else "插电自动开始 · 拔电自动结束",
                            style = FootnoteStyle.copy(
                                color = if (watching) AccentMint else TextSecondary
                            )
                        )
                    }
                }
                // 右上角只用两枚中性胶囊，颜色留给「状态」而不是装饰
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(AppleSurfaceElevated)
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = "${devices.size} 台",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        letterSpacing = 0.2.sp
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(AppleSurfaceElevated)
                        .clickableNoRipple { onNavigate(Page.Settings) },
                    contentAlignment = Alignment.Center
                ) {
                    Text("⚙", color = TextSecondary, fontSize = 15.sp)
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(vertical = 14.dp)
            ) {
                item { BatteryOverviewCard(battery, phoneSummary.avgPercentPerHour, now) }

                if (phoneDevice != null) {
                    item {
                        SessionActionCard(
                            device = phoneDevice,
                            session = phoneSession,
                            battery = battery,
                            onStart = { onNavigate(Page.StartCharge(phoneDevice.id)) },
                            onEnd = {
                                val s = phoneSession
                                if (s != null) onNavigate(Page.EndCharge(phoneDevice.id, s.id))
                            }
                        )
                    }
                }

                if (devices.isEmpty()) {
                    item { EmptyDevices() }
                }
                items(devices, key = { it.id }) { device ->
                    val deviceRecords = records.filter { it.deviceId == device.id }
                    val session = activeSessions.firstOrNull { it.deviceId == device.id }
                    DeviceCard(
                        device = device,
                        records = deviceRecords,
                        session = session,
                        battery = if (device.type == "phone") battery else null,
                        now = now,
                        onClick = { onNavigate(Page.Detail(device.id)) }
                    )
                }
            }

            // 手机插电就自动开始，这里不再放「开始充电」；充电中只留一个手动结束
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val phone = phoneDevice
                val session = phoneSession
                GlassButton(
                    text = "＋ 添加设备",
                    modifier = Modifier.weight(1f),
                    primary = session == null,
                    onClick = { showAddDevice = true }
                )
                if (phone != null && session != null) {
                    GlassButton(
                        text = "⏹ 结束充电",
                        modifier = Modifier.weight(1f),
                        onClick = { onNavigate(Page.EndCharge(phone.id, session.id)) }
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (showAddDevice) {
        AddDeviceDialog(
            onDismiss = { showAddDevice = false },
            onConfirm = { name, type, capacity, health ->
                scope.launch {
                    dao.insertDevice(
                        Device(name = name, type = type, capacityMah = capacity, healthPercent = health)
                    )
                }
                showAddDevice = false
            }
        )
    }

    if (showPicker) {
        DevicePickerDialog(
            devices = devices,
            onDismiss = { showPicker = false },
            onPick = { device ->
                showPicker = false
                val session = activeSessions.firstOrNull { it.deviceId == device.id }
                when {
                    device.type == "phone" && session != null -> onNavigate(Page.EndCharge(device.id, session.id))
                    device.type == "phone" -> onNavigate(Page.StartCharge(device.id))
                    else -> onNavigate(Page.Manual(device.id))
                }
            }
        )
    }
}

@Composable
private fun BatteryOverviewCard(battery: DeviceBattery, rate: Double?, now: Long) {
    val leftHours = hoursUntil(rate, battery.percent, LOW_BATTERY_TARGET)
    val nextCharge = predictNextChargeTime(now, rate, battery.percent, LOW_BATTERY_TARGET)

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        tint = if (battery.available) batteryColor(battery.percent) else Color.Unspecified
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("本机电池", color = TextSecondary, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (battery.available) "${battery.percent}%" else "--",
                        color = if (battery.available) batteryColor(battery.percent) else GlassText,
                        style = TitleStyle.copy(fontSize = 32.sp, letterSpacing = (-0.8).sp)
                    )
                    Spacer(Modifier.width(10.dp))
                    val statusText = when {
                        battery.charging -> "⚡ 充电中"
                        battery.available -> "使用中"
                        else -> "未获取到电量"
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                Brush.horizontalGradient(
                                    if (battery.charging)
                                        listOf(AccentMint.copy(alpha = 0.35f), AccentCyan.copy(alpha = 0.25f))
                                    else
                                        listOf(AppleSurfaceElevated, AppleSurfaceElevated)
                                )
                            )
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(statusText, color = GlassText, fontSize = 11.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                    val sensor = buildString {
                        battery.tempC?.let { append("%.1f℃".format(it)) }
                        battery.watts?.let {
                            if (isNotEmpty()) append(" · ")
                            append(formatWattsSigned(it))
                        }
                        if (battery.watts == null) {
                            if (isNotEmpty()) append(" · ")
                            append(if (battery.currentA == null) "本机不提供电流读数" else "功耗不可读")
                        }
                    }
                    if (sensor.isNotEmpty()) {
                        Text(sensor, color = TextSecondary, fontSize = 10.sp)
                    }
                }
            }
        }

        if (battery.available) {
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(AppleSurfaceElevated)
            ) {
                Box(
                    Modifier
                        .fillMaxWidth((battery.percent / 100f).coerceIn(0f, 1f))
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(batteryColor(battery.percent))
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Metric(
                label = "平均耗电速率",
                value = rate?.let { "%.2f%%/h".format(it) } ?: "--",
                modifier = Modifier.weight(1.1f)
            )
            Metric(
                label = "预计可用",
                value = leftHours?.let { if (it <= 0.0) "该充电了" else formatHours(it) } ?: "--",
                modifier = Modifier.weight(1f),
                accent = AccentMint
            )
            Metric(
                label = "预计下次充电",
                value = when {
                    !battery.available -> "--"
                    battery.charging -> "充电中"
                    nextCharge == null -> "--"
                    else -> formatTime(nextCharge)
                },
                modifier = Modifier.weight(1.4f),
                accent = AccentCyan
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (rate == null) "完成两次完整充电后即可估算耗电速率"
            else "按平均耗电速率推算，电量降到 $LOW_BATTERY_TARGET% 时需要充电",
            color = TextSecondary,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun DeviceCard(
    device: Device,
    records: List<BatteryRecord>,
    session: BatteryRecord?,
    battery: DeviceBattery?,
    now: Long,
    onClick: () -> Unit
) {
    val latest = records.firstOrNull()
    val summary = analyze(records)
    val lastCycle = summary.lastCycle
    // 手机读实时电量；手表等设备用「上次拔电电量 − 这段时间的消耗」回推，两者都能给下次充电时间
    val livePercent = if (device.type == "phone" && battery != null && battery.available && !battery.charging) {
        battery.percent
    } else null
    val estimatedPercent = livePercent ?: if (device.type != "phone") {
        latest?.let { estimatedPercentSince(it.afterBattery, it.chargeEndTime, summary.avgPercentPerHour, now) }
    } else null
    val charging = device.type == "phone" && battery?.charging == true
    val nextCharge = if (!charging && estimatedPercent != null) {
        predictNextChargeTime(now, summary.avgPercentPerHour, estimatedPercent, LOW_BATTERY_TARGET)
    } else null

    val accent = deviceAccent(device.id)
    GlassCard(modifier = Modifier.fillMaxWidth(), onClick = onClick, tint = accent) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Text(text = if (device.type == "watch") "⌚" else "📱", fontSize = 19.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(device.name, color = GlassText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = when {
                        session != null -> "⚡ 充电中 · 起始 ${session.beforeBattery}%"
                        latest == null -> "还没有充电记录"
                        else -> "上次充电 ${formatAgo(latest.chargeEndTime, now)}"
                    },
                    color = if (session != null) AccentMint else TextSecondary,
                    fontSize = 11.sp
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = if (latest != null) "${latest.afterBattery}%" else "--",
                    color = accent,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text("上次拔电", color = TextSecondary, fontSize = 10.sp)
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Metric(
                label = "上个使用周期",
                value = lastCycle?.let { formatHours(it.usedHours) } ?: "--",
                modifier = Modifier.weight(1.2f)
            )
            Metric(
                label = "消耗电量",
                value = lastCycle?.let { "${it.drainedPercent}%" } ?: "--",
                modifier = Modifier.weight(1f)
            )
            Metric(
                label = "满电估算",
                value = summary.avgPercentPerHour?.let { formatHours(100.0 / it) } ?: "--",
                modifier = Modifier.weight(1f),
                accent = AccentMint
            )
        }

        Spacer(Modifier.height(8.dp))
        Text(
            text = when {
                charging -> "预计下次充电：充电完成后开始使用"
                estimatedPercent == null -> "预计下次充电：完成两次充电后即可推算"
                estimatedPercent <= LOW_BATTERY_TARGET -> "预计下次充电：该充电了（此刻约 $estimatedPercent%）"
                nextCharge == null -> "预计下次充电：--"
                device.type == "phone" -> "预计下次充电：${formatTime(nextCharge)}"
                else -> "预计下次充电：${formatTime(nextCharge)}（按上次拔电 ${latest?.afterBattery ?: "--"}% 回推约 $estimatedPercent%）"
            },
            color = AccentCyan,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun EmptyDevices() {
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 22.dp) {
        Text("还没有设备", color = GlassText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            "先添加一台手机；插上充电器会自动开始计时，拔掉充电器自动结束并记录电量。手表需要手动点开始/结束。",
            color = TextSecondary,
            fontSize = 12.sp
        )
    }
}

@Composable
fun AddDeviceDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, String, Int, Int) -> Unit,
    initialName: String = "",
    initialType: String = "phone",
    initialCapacity: String = "",
    initialHealth: String = "100"
) {
    var name by remember { mutableStateOf(initialName) }
    var type by remember { mutableStateOf(initialType) }
    var capacity by remember { mutableStateOf(initialCapacity) }
    var health by remember { mutableStateOf(initialHealth) }

    Dialog(onDismissRequest = onDismiss) {
        GlassCard(modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp), corner = 26.dp, contentPadding = 22.dp, solid = true) {
            Text("添加设备", color = GlassText, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(14.dp))
            GlassTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = "设备名称，如 我的手机 / 华为手表"
            )
            Spacer(Modifier.height(16.dp))
            Text("设备类型", color = TextSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TagChip(text = "📱 手机", selected = type == "phone") { type = "phone" }
                TagChip(text = "⌚ 手表", selected = type == "watch") { type = "watch" }
            }
            Spacer(Modifier.height(16.dp))
            Text("电池参数（用于估算充电功率，可留空）", color = TextSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassTextField(
                    value = capacity,
                    onValueChange = { capacity = it.filter { c -> c.isDigit() }.take(5) },
                    modifier = Modifier.weight(1f),
                    label = "容量 mAh",
                    placeholder = "如 5000"
                )
                GlassTextField(
                    value = health,
                    onValueChange = { health = it.filter { c -> c.isDigit() }.take(3) },
                    modifier = Modifier.weight(1f),
                    label = "健康度 %",
                    placeholder = "100"
                )
            }
            Spacer(Modifier.height(18.dp))
            GlassButton(
                text = "保存设备",
                modifier = Modifier.fillMaxWidth(),
                primary = true,
                enabled = name.isNotBlank(),
                onClick = {
                    onConfirm(
                        name.trim(),
                        type,
                        capacity.toIntOrNull() ?: 0,
                        (health.toIntOrNull() ?: 100).coerceIn(1, 100)
                    )
                }
            )
            Spacer(Modifier.height(8.dp))
            GlassButton(text = "取消", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
        }
    }
}

@Composable
fun DevicePickerDialog(devices: List<Device>, onDismiss: () -> Unit, onPick: (Device) -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        GlassCard(modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp), corner = 26.dp, contentPadding = 22.dp, solid = true) {
            Text("选择设备", color = GlassText, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            devices.forEach { device ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 5.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(AppleSurfaceElevated)
                        .clickable { onPick(device) }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = (if (device.type == "watch") "⌚  " else "📱  ") + device.name,
                        color = GlassText,
                        fontSize = 14.sp
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            GlassButton(text = "取消", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
        }
    }
}

private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier = this.clickable { onClick() }
