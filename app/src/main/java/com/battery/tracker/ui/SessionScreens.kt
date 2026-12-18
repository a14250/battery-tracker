package com.battery.tracker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.unit.sp
import com.battery.tracker.data.BatteryDao
import com.battery.tracker.data.BatteryRecord
import com.battery.tracker.data.Device
import com.battery.tracker.util.DeviceBattery
import com.battery.tracker.util.SessionManager
import com.battery.tracker.util.formatHours
import com.battery.tracker.util.formatTime
import com.battery.tracker.util.rememberDeviceBattery
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 开始充电：插电那一刻，记录起始电量 */
@Composable
fun StartChargeScreen(dao: BatteryDao, deviceId: Long, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val battery = rememberDeviceBattery()
    val device by produceState<Device?>(initialValue = null, deviceId) { value = dao.deviceById(deviceId) }

    var time by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var percentText by remember { mutableStateOf("") }
    var showTimeDialog by remember { mutableStateOf(false) }

    LaunchedEffect(battery.percent) {
        if (percentText.isEmpty() && battery.available) percentText = battery.percent.toString()
    }
    val percent = percentText.toIntOrNull()?.coerceIn(0, 100) ?: 0
    val valid = device != null && percent > 0

    LiquidBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(6.dp))
            BackHeader(title = "开始充电", onBack = onDone)
            Spacer(Modifier.height(12.dp))

            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val d = device
                        if (d != null) {
                            DeviceIconView(
                                device = d,
                                accent = LocalMono.current.accent,
                                size = 36.dp,
                                corner = 12.dp,
                                emojiSize = 18.sp
                            )
                        } else {
                            Text(text = "📱", fontSize = 20.sp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(device?.name ?: "加载中…", color = GlassText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text("正在记录「插上充电器」这一刻", color = TextSecondary, fontSize = 11.sp)
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                GlassCard(modifier = Modifier.fillMaxWidth(), onClick = { showTimeDialog = true }) {
                    Text("插电时间", color = TextSecondary, fontSize = 12.sp)
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(formatTime(time), color = GlassText, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("修改 ›", color = AccentCyan, fontSize = 12.sp)
                    }
                    Text("默认当前时间", color = TextSecondary, fontSize = 11.sp)
                }

                Spacer(Modifier.height(12.dp))

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("插电时电量", color = TextSecondary, fontSize = 12.sp)
                            Text("$percent%", color = AccentCyan, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        }
                        if (battery.available) {
                            TagChip(text = "读取本机 ${battery.percent}%", selected = false) {
                                percentText = battery.percent.toString()
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Slider(
                        value = percent.toFloat(),
                        onValueChange = { percentText = it.roundToInt().toString() },
                        valueRange = 0f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = AccentCyan,
                            activeTrackColor = AccentCyan,
                            inactiveTrackColor = LocalMono.current.surfaceElevated
                        )
                    )
                    GlassTextField(
                        value = percentText,
                        onValueChange = { if (it.length <= 3 && it.all { c -> c.isDigit() }) percentText = it },
                        label = "电量（0~100）"
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (battery.available && device?.type == "phone")
                            "本机当前 ${battery.percent}%${if (battery.charging) " · ⚡正在充电" else ""}"
                        else "非本机设备电量需手动填写",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }
                Spacer(Modifier.height(12.dp))
            }

            GlassButton(
                text = "开始充电（记录起始电量）",
                modifier = Modifier.fillMaxWidth(),
                primary = true,
                enabled = valid,
                onClick = {
                    scope.launch {
                        SessionManager.start(dao, deviceId, percent, time)
                        onDone()
                    }
                }
            )
            Spacer(Modifier.height(12.dp))
        }
    }

    if (showTimeDialog) {
        TimeEditDialog(
            title = "修改插电时间",
            initial = time,
            allowClear = false,
            onClear = {},
            onDismiss = { showTimeDialog = false },
            onConfirm = { time = it; showTimeDialog = false }
        )
    }
}

/** 结束充电：拔电那一刻，记录完成电量 */
@Composable
fun EndChargeScreen(dao: BatteryDao, deviceId: Long, sessionId: Long, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val battery = rememberDeviceBattery()
    val device by produceState<Device?>(initialValue = null, deviceId) { value = dao.deviceById(deviceId) }
    val session by produceState<BatteryRecord?>(initialValue = null, sessionId) { value = dao.recordById(sessionId) }

    var time by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var percentText by remember { mutableStateOf("") }
    var showTimeDialog by remember { mutableStateOf(false) }

    LaunchedEffect(battery.percent) {
        if (percentText.isEmpty() && battery.available) percentText = battery.percent.toString()
    }
    val percent = percentText.toIntOrNull()?.coerceIn(0, 100) ?: 0
    val startPercent = session?.beforeBattery ?: 0
    val valid = session != null && percent > 0

    LiquidBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(6.dp))
            BackHeader(title = "结束充电", onBack = onDone)
            Spacer(Modifier.height(12.dp))

            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(device?.name ?: "…", color = GlassText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = session?.let { "插电于 ${formatTime(it.chargeStartTime)} · 起始电量 ${it.beforeBattery}%" } ?: "找不到进行中的充电会话",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }

                Spacer(Modifier.height(12.dp))

                GlassCard(modifier = Modifier.fillMaxWidth(), onClick = { showTimeDialog = true }) {
                    Text("拔电时间", color = TextSecondary, fontSize = 12.sp)
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(formatTime(time), color = GlassText, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("修改 ›", color = AccentCyan, fontSize = 12.sp)
                    }
                    Text("默认当前时间", color = TextSecondary, fontSize = 11.sp)
                }

                Spacer(Modifier.height(12.dp))

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("拔电时电量", color = TextSecondary, fontSize = 12.sp)
                            Text("$percent%", color = AccentMint, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TagChip(text = "充满 100%", selected = percentText == "100") { percentText = "100" }
                            if (battery.available) {
                                TagChip(text = "本机 ${battery.percent}%", selected = false) { percentText = battery.percent.toString() }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Slider(
                        value = percent.toFloat(),
                        onValueChange = { percentText = it.roundToInt().toString() },
                        valueRange = 0f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = AccentMint,
                            activeTrackColor = AccentMint,
                            inactiveTrackColor = LocalMono.current.surfaceElevated
                        )
                    )
                    GlassTextField(
                        value = percentText,
                        onValueChange = { if (it.length <= 3 && it.all { c -> c.isDigit() }) percentText = it },
                        label = "电量（0~100）"
                    )
                }

                Spacer(Modifier.height(12.dp))

                GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
                    val hours = if (session != null) (time - session!!.chargeStartTime) / 3_600_000.0 else 0.0
                    Text(
                        text = if (session != null) "本次充电：$startPercent% → $percent%，用时 ${formatHours(hours)}"
                        else "请先开始一次充电",
                        color = if (session != null) AccentMint else WarnRed,
                        fontSize = 12.sp
                    )
                }
                Spacer(Modifier.height(12.dp))
            }

            GlassButton(
                text = "结束充电并保存",
                modifier = Modifier.fillMaxWidth(),
                primary = true,
                enabled = valid,
                onClick = {
                    val s = session ?: return@GlassButton
                    scope.launch {
                        SessionManager.end(dao, s, percent, time)
                        onDone()
                    }
                }
            )
            Spacer(Modifier.height(12.dp))
        }
    }

    if (showTimeDialog) {
        TimeEditDialog(
            title = "修改拔电时间",
            initial = time,
            allowClear = false,
            onClear = {},
            onDismiss = { showTimeDialog = false },
            onConfirm = { time = it; showTimeDialog = false }
        )
    }
}

/** 首页/详情页共用的「充电会话」卡片 */
@Composable
fun SessionActionCard(
    device: Device,
    session: BatteryRecord?,
    battery: DeviceBattery,
    onStart: () -> Unit,
    onEnd: () -> Unit
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (session != null) "⚡ 正在充电中" else "充电会话",
                    color = GlassText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = when {
                        session != null -> "插电 ${formatTime(session.chargeStartTime)} · 起始 ${session.beforeBattery}%"
                        device.type != "phone" -> "手表无法自动检测，请在充电开始时手动点「开始」"
                        battery.available -> "本机 ${battery.percent}%，插上充电器会自动开始，锁屏也照常记录"
                        else -> "插上充电器会自动开始记录"
                    },
                    color = TextSecondary,
                    fontSize = 11.sp
                )
            }
            Spacer(Modifier.width(10.dp))
            if (session != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Brush.horizontalGradient(listOf(AccentMint, AccentCyan)))
                        .clickable { onEnd() }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text("结束", color = OnAccent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            } else if (device.type != "phone") {
                // 手机走插电自动检测，不再提供手动开始；只有手表等无法检测的设备保留入口
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(AppleSurfaceElevated)
                        .clickable { onStart() }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text("开始充电", color = GlassText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
