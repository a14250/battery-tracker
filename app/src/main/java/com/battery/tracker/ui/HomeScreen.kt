package com.battery.tracker.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.Add
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import com.battery.tracker.util.WatcherPrefs
import com.battery.tracker.util.DeviceIcons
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

/** 预计可用 / 下次充电都算到 0%：把最后 20% 也计入可用时长 */
private const val BATTERY_TARGET = 0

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

    val watching = WatcherPrefs.isEnabled(LocalContext.current)

    // 悬浮玻璃栏是「盖在内容之上」的兄弟层：内容从它下面滚过。
    // 页面结构：Box { LazyColumn（含上/下让位内边距）; GlassTopBar; 底部玻璃操作条 }
    LiquidBackground {
        Box(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val statusTop = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
            val navBottom = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
            val barReserve = 64.dp   // 玻璃条高度（48dp 动作 + 上下 8dp 内边距）

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = statusTop + 8.dp + barReserve + 12.dp,
                    bottom = navBottom + 10.dp + barReserve + 16.dp
                )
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

            // ---- 功能层①：悬浮玻璃顶栏（标题 + 监测状态 + 设备数 + 设置） ----
            GlassTopBar(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 8.dp, start = 12.dp, end = 12.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "续航记录",
                            color = GlassText,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "${devices.size} 台",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (watching) AccentMint else TextTertiary)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (watching) "后台监测中 · 插电自动开始" else "插电自动开始 · 拔电自动结束",
                            color = if (watching) AccentMint else TextSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                // 添加设备：全局入口收在顶栏（44dp 命中高，图标 + 短文字）
                AddDevicePill(onClick = { showAddDevice = true })
                GlassIconAction(
                    icon = Icons.Filled.Settings,
                    contentDescription = "设置",
                    onClick = { onNavigate(Page.Settings) },
                    tint = GlassText
                )
            }

            // ---- 功能层②：底部悬浮玻璃标签栏（充电 / 记录） ----
            // 「添加设备」和「结束充电」都从底栏移走：添加设备在顶栏，结束充电在充电会话卡里。
            GlassTabBar(
                selected = 0,
                onSelect = { index -> if (index == 1) onNavigate(Page.Records) },
                charging = phoneSession != null || battery.charging,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
            )
        }
    }

    if (showAddDevice) {
        AddDeviceDialog(
            hasPhone = phoneDevice != null,
            onDismiss = { showAddDevice = false },
            onIconDeleted = { file -> scope.launch { dao.clearIconFile(file) } },
            onConfirm = { name, type, capacity, iconKey, iconFile ->
                scope.launch {
                    dao.insertDevice(
                        Device(
                            name = name,
                            type = type,
                            capacityMah = capacity,
                            iconKey = iconKey,
                            iconFile = iconFile
                        )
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
    val leftHours = hoursUntil(rate, battery.percent, BATTERY_TARGET)
    val nextCharge = predictNextChargeTime(now, rate, battery.percent, BATTERY_TARGET)

    // 数值不硬跳：电量变化时数字滚动到新值，进度条用低刚度弹簧弹过去
    val reduceMotion = LocalReduceMotion.current
    val shownPercent by animateIntAsState(
        targetValue = battery.percent,
        animationSpec = if (reduceMotion) snap() else tween(durationMillis = 420),
        label = "percent"
    )
    val shownFraction by animateFloatAsState(
        targetValue = (battery.percent / 100f).coerceIn(0f, 1f),
        animationSpec = if (reduceMotion) snap() else spring(dampingRatio = 0.9f, stiffness = 120f),
        label = "fraction"
    )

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
                        text = if (battery.available) "${shownPercent}%" else "--",
                        color = if (battery.available) batteryColor(battery.percent) else GlassText,
                        style = TitleStyle.copy(fontSize = 32.sp, letterSpacing = (-0.8).sp)
                    )
                    Spacer(Modifier.width(10.dp))
                    val statusText = when {
                        battery.charging -> "充电中"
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (battery.charging) {
                                LiveDot(color = AccentMint, size = 5.dp)
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(statusText, color = GlassText, fontSize = 11.sp)
                        }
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
                        .fillMaxWidth(shownFraction)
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
        latest?.let {
            estimatedPercentSince(
                anchorPercent = it.afterBattery,
                anchorTs = it.chargeEndTime,
                recentRate = lastCycle?.percentPerHour,
                avgRate = summary.avgPercentPerHour,
                now = now
            )
        }
    } else null
    val charging = device.type == "phone" && battery?.charging == true
    val nextCharge = if (!charging && estimatedPercent != null) {
        predictNextChargeTime(now, summary.avgPercentPerHour, estimatedPercent, BATTERY_TARGET)
    } else null

    val accent = deviceAccent(device.id)
    GlassCard(modifier = Modifier.fillMaxWidth(), onClick = onClick, tint = accent) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DeviceIconView(device = device, accent = accent, size = 44.dp, corner = 14.dp, emojiSize = 19.sp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(device.name, color = GlassText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = when {
                        session != null -> "充电中 · 起始 ${session.beforeBattery}%"
                        latest == null -> "还没有充电记录"
                        else -> "上次充电 ${formatAgo(latest.chargeEndTime, now)}"
                    },
                    color = if (session != null) AccentMint else TextSecondary,
                    fontSize = 11.sp
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                // 非手机设备：大数字直接显示回推电量；手机显示实时电量
                val bigPercent = estimatedPercent ?: latest?.afterBattery
                Text(
                    text = if (bigPercent != null) "$bigPercent%" else "--",
                    color = accent,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = when {
                        device.type == "phone" -> "实时电量"
                        estimatedPercent != null -> "回推电量"
                        else -> "上次拔电"
                    },
                    color = TextSecondary, fontSize = 10.sp
                )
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
                estimatedPercent <= BATTERY_TARGET -> "预计下次充电：该充电了（此刻约 $estimatedPercent%）"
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
            "先添加「本机」；插上充电器会自动开始计时，拔掉充电器自动结束并记录电量。手表和其他设备需要手动点开始/结束，也可以给它们选图标。",
            color = TextSecondary,
            fontSize = 12.sp
        )
    }
}

@Composable
fun AddDeviceDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, String, Int, String, String) -> Unit,
    hasPhone: Boolean = false,
    onIconDeleted: (String) -> Unit = {},
    initialName: String = "",
    initialType: String = if (hasPhone) "watch" else "phone",
    initialCapacity: String = ""
) {
    var name by remember { mutableStateOf(initialName) }
    var type by remember { mutableStateOf(initialType) }
    var capacity by remember { mutableStateOf(initialCapacity) }
    var iconKey by remember { mutableStateOf("") }
    var iconFile by remember { mutableStateOf("") }
    var showIconPicker by remember { mutableStateOf(false) }

    val namePlaceholder = when (type) {
        "phone" -> "本机（可留空，默认叫「本机」）"
        "watch" -> "手表名称，如 小米 S1 Pro"
        else -> "设备名称，如 充电宝 / 耳机盒"
    }
    val canSave = when (type) {
        "phone" -> !hasPhone
        else -> name.isNotBlank()
    }
    val resolvedName = when {
        name.isNotBlank() -> name.trim()
        type == "phone" -> "本机"
        type == "watch" -> "手表"
        else -> ""
    }

    Dialog(onDismissRequest = onDismiss) {
        GlassCard(modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp), corner = 26.dp, contentPadding = 22.dp, solid = true) {
            Text("添加设备", color = GlassText, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(14.dp))
            GlassTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = namePlaceholder
            )
            Spacer(Modifier.height(16.dp))
            Text("设备类型", color = TextSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TagChip(text = "本机", selected = type == "phone") {
                    if (!hasPhone) {
                        type = "phone"
                        if (name.isBlank() || name == "手表") name = "本机"
                    }
                }
                TagChip(text = "手表", selected = type == "watch") {
                    type = "watch"
                    if (name == "本机") name = ""
                }
                TagChip(text = "其他设备", selected = type == "other") {
                    type = "other"
                    if (name == "本机") name = ""
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = when {
                    type == "phone" && hasPhone -> "本机只能添加一台，已经添加过了；可以在首页点进那台设备修改参数。"
                    type == "phone" -> "本机读取这台手机的真实电量，插拔电自动计时、自动记录。"
                    type == "watch" -> "手表等没有实时电量读数的设备，通过手动开始 / 结束记录，并可按耗电速率回推电量。"
                    else -> "其他设备：自己起个名字（如充电宝、耳机盒），手动记录充电，支持自定义图标。"
                },
                color = if (type == "phone" && hasPhone) WarnOrange else TextSecondary,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                DeviceIconView(
                    iconKey = iconKey,
                    iconFile = iconFile,
                    type = type,
                    accent = AccentCyan,
                    size = 48.dp,
                    corner = 15.dp,
                    emojiSize = 21.sp
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("设备图标", color = TextSecondary, fontSize = 12.sp)
                    Text(
                        if (iconFile.isNotBlank()) "自定义图标" else "默认：${DeviceIcons.resolveBuiltIn(iconKey, type).label}",
                        color = GlassText,
                        fontSize = 12.sp
                    )
                }
                TagChip(text = "选择图标", selected = false) { showIconPicker = true }
            }
            Spacer(Modifier.height(16.dp))
            Text("标称容量（用于容量标定与估算充电功率，可留空）", color = TextSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            GlassTextField(
                value = capacity,
                onValueChange = { capacity = it.filter { c -> c.isDigit() }.take(5) },
                modifier = Modifier.fillMaxWidth(),
                label = "标称容量 mAh",
                placeholder = "如 5000"
            )
            Spacer(Modifier.height(18.dp))
            GlassButton(
                text = "保存设备",
                modifier = Modifier.fillMaxWidth(),
                primary = true,
                enabled = canSave,
                onClick = {
                    onConfirm(
                        resolvedName,
                        type,
                        capacity.toIntOrNull() ?: 0,
                        iconKey,
                        iconFile
                    )
                }
            )
            Spacer(Modifier.height(8.dp))
            GlassButton(text = "取消", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
        }
    }

    if (showIconPicker) {
        IconPickerDialog(
            currentKey = iconKey,
            currentFile = iconFile,
            type = type,
            accent = AccentCyan,
            onDismiss = { showIconPicker = false },
            onPicked = { key, file ->
                iconKey = key
                iconFile = file
                showIconPicker = false
            },
            onDeleted = { file ->
                if (iconFile == file) {
                    iconKey = ""
                    iconFile = ""
                }
                onIconDeleted(file)
            }
        )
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
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DeviceIconView(
                            device = device,
                            accent = deviceAccent(device.id),
                            size = 28.dp,
                            corner = 9.dp,
                            emojiSize = 14.sp
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(text = device.name, color = GlassText, fontSize = 14.sp)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            GlassButton(text = "取消", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
        }
    }
}

/**
 * 顶栏上的「添加设备」胶囊：44dp 命中高、加号矢量图标 + 短文字。
 * 添加设备属于全局管理，放在顶栏；底栏只留「充电 / 记录」两个主视图切换。
 */
@Composable
private fun AddDevicePill(onClick: () -> Unit) {
    val mono = LocalMono.current
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.62f, stiffness = 520f),
        label = "addPill"
    )
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(mono.accentFill)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(start = 10.dp, end = 14.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = Icons.Filled.Add,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = "添加设备",
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}
