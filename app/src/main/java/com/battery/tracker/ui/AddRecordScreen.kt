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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.battery.tracker.data.BatteryDao
import com.battery.tracker.data.BatteryRecord
import com.battery.tracker.data.Device
import com.battery.tracker.util.buildTimestamp
import com.battery.tracker.util.formatTime
import com.battery.tracker.util.parts
import com.battery.tracker.util.rememberDeviceBattery
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun AddRecordScreen(dao: BatteryDao, deviceId: Long, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val nativeBattery = rememberDeviceBattery()
    val device by produceState<Device?>(initialValue = null, deviceId) {
        value = dao.deviceById(deviceId)
    }

    var endTime by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var startTime by remember { mutableLongStateOf(0L) }
    var beforeText by remember { mutableStateOf("") }
    var afterText by remember { mutableStateOf("100") }
    var showEndDialog by remember { mutableStateOf(false) }
    var showStartDialog by remember { mutableStateOf(false) }

    // 手机设备：自动用本机电量填充「充电前电量」
    LaunchedEffect(device?.type, nativeBattery.percent) {
        val isPhone = device?.type == "phone"
        if (isPhone && beforeText.isEmpty() && nativeBattery.available) {
            beforeText = nativeBattery.percent.toString()
        }
        if (!isPhone && beforeText.isEmpty()) beforeText = "20"
    }

    val before = beforeText.toIntOrNull()?.coerceIn(0, 100) ?: 0
    val after = afterText.toIntOrNull()?.coerceIn(0, 100) ?: 0
    val valid = before > 0 && after > 0 && after > before && device != null

    LiquidBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(6.dp))
            BackHeader(title = "记录充电", onBack = onBack)
            Spacer(Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val d = device
                        if (d != null) {
                            DeviceIconView(
                                device = d,
                                accent = LocalMono.current.accent,
                                size = 40.dp,
                                corner = 13.dp,
                                emojiSize = 17.sp
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .width(40.dp)
                                    .height(40.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(AppleSurfaceElevated),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(text = "📱", fontSize = 17.sp)
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = device?.name ?: "加载中…",
                                color = GlassText,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (device?.type == "phone" && nativeBattery.available) {
                                Text(
                                    text = "本机当前 ${nativeBattery.percent}%" +
                                        if (nativeBattery.charging) " · 充电中" else "",
                                    color = TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                GlassCard(modifier = Modifier.fillMaxWidth(), onClick = { showEndDialog = true }) {
                    Text("拔电时间（充电完成）", color = TextSecondary, fontSize = 12.sp)
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = formatTime(endTime),
                            color = GlassText,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Text("修改 ›", color = AccentCyan, fontSize = 13.sp)
                    }
                    Spacer(Modifier.height(2.dp))
                    Text("默认当前时间", color = TextSecondary, fontSize = 11.sp)
                }

                Spacer(Modifier.height(12.dp))

                GlassCard(modifier = Modifier.fillMaxWidth(), onClick = { showStartDialog = true }) {
                    Text("插电时间（选填）", color = TextSecondary, fontSize = 12.sp)
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (startTime > 0) formatTime(startTime) else "未记录",
                            color = if (startTime > 0) GlassText else TextSecondary,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Text("设置 ›", color = AccentCyan, fontSize = 13.sp)
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (startTime > 0) "使用时长 = 本次插电 − 上次拔电" else "不填则按 本次拔电 − 上次拔电 计算（含充电耗时）",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }

                Spacer(Modifier.height(12.dp))

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("插电时剩余电量", color = TextSecondary, fontSize = 12.sp)
                            Text("$before%", color = AccentCyan, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        }
                        if (device?.type == "phone" && nativeBattery.available) {
                            TagChip(text = "读取本机 ${nativeBattery.percent}%", selected = false) {
                                beforeText = nativeBattery.percent.toString()
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Slider(
                        value = before.toFloat(),
                        onValueChange = { beforeText = it.roundToInt().toString() },
                        valueRange = 0f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = AccentCyan,
                            activeTrackColor = AccentCyan,
                            inactiveTrackColor = LocalMono.current.surfaceElevated
                        )
                    )
                    GlassTextField(
                        value = beforeText,
                        onValueChange = { input ->
                            if (input.length <= 3 && input.all { it.isDigit() }) beforeText = input
                        },
                        label = "插电时电量（0~100）"
                    )
                }

                Spacer(Modifier.height(12.dp))

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("拔电时电量", color = TextSecondary, fontSize = 12.sp)
                            Text("$after%", color = AccentCyan, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TagChip(text = "充满 100%", selected = afterText == "100") { afterText = "100" }
                            if (device?.type == "phone" && nativeBattery.available) {
                                TagChip(text = "本机 ${nativeBattery.percent}%", selected = false) {
                                    afterText = nativeBattery.percent.toString()
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Slider(
                        value = after.toFloat(),
                        onValueChange = { afterText = it.roundToInt().toString() },
                        valueRange = 0f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = AccentMint,
                            activeTrackColor = AccentMint,
                            inactiveTrackColor = LocalMono.current.surfaceElevated
                        )
                    )
                    GlassTextField(
                        value = afterText,
                        onValueChange = { input ->
                            if (input.length <= 3 && input.all { it.isDigit() }) afterText = input
                        },
                        label = "拔电时电量（0~100）"
                    )
                }

                Spacer(Modifier.height(12.dp))

                GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
                    val delta = after - before
                    Text(
                        text = if (valid) "本次充电：$before% → $after%，充入 $delta%"
                        else "请填写合理电量：插电时电量需小于拔电时电量",
                        color = if (valid) AccentMint else WarnRed,
                        fontSize = 12.sp
                    )
                }

                Spacer(Modifier.height(12.dp))
            }

            GlassButton(
                text = "保存记录",
                modifier = Modifier.fillMaxWidth(),
                primary = true,
                enabled = valid,
                onClick = {
                    scope.launch {
                        dao.insertRecord(
                            BatteryRecord(
                                deviceId = deviceId,
                                chargeEndTime = endTime,
                                afterBattery = after,
                                chargeStartTime = startTime,
                                beforeBattery = before
                            )
                        )
                        onBack()
                    }
                }
            )
            Spacer(Modifier.height(12.dp))
        }
    }

    if (showEndDialog) {
        TimeEditDialog(
            title = "修改拔电时间",
            initial = endTime,
            allowClear = false,
            onClear = {},
            onDismiss = { showEndDialog = false },
            onConfirm = {
                endTime = it
                showEndDialog = false
            }
        )
    }

    if (showStartDialog) {
        TimeEditDialog(
            title = "设置插电时间",
            initial = if (startTime > 0) startTime else endTime,
            allowClear = true,
            onClear = {
                startTime = 0
                showStartDialog = false
            },
            onDismiss = { showStartDialog = false },
            onConfirm = {
                startTime = it
                showStartDialog = false
            }
        )
    }
}

/**
 * 悬浮玻璃顶栏（功能层）：48dp 圆形返回动作 + 页面标题。
 * 记录充电 / 开始充电 / 结束充电 / 设置共用，材质与首页顶栏一致。
 */
@Composable
fun BackHeader(title: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlass(28.dp)
            .heightIn(min = 64.dp)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GlassIconAction(
            icon = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = "返回",
            onClick = onBack,
            tint = AccentCyan
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = title,
            color = GlassText,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun TimeEditDialog(
    title: String,
    initial: Long,
    allowClear: Boolean,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit
) {
    val p = remember(initial) { parts(initial) }
    var year by remember { mutableStateOf(p[0].toString()) }
    var month by remember { mutableStateOf(p[1].toString()) }
    var day by remember { mutableStateOf(p[2].toString()) }
    var hour by remember { mutableStateOf(p[3].toString()) }
    var minute by remember { mutableStateOf(p[4].toString()) }

    val y = year.toIntOrNull()
    val mo = month.toIntOrNull()
    val d = day.toIntOrNull()
    val h = hour.toIntOrNull()
    val mi = minute.toIntOrNull()
    val valid = y != null && y in 1970..2100 &&
        mo != null && mo in 1..12 &&
        d != null && d in 1..31 &&
        h != null && h in 0..23 &&
        mi != null && mi in 0..59

    Dialog(onDismissRequest = onDismiss) {
        GlassCard(modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp), corner = 26.dp, contentPadding = 20.dp, solid = true) {
            Text(title, color = GlassText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(14.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberBox(year, { if (it.length <= 4) year = it }, "年", Modifier.weight(1.6f))
                NumberBox(month, { if (it.length <= 2) month = it }, "月", Modifier.weight(1f))
                NumberBox(day, { if (it.length <= 2) day = it }, "日", Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberBox(hour, { if (it.length <= 2) hour = it }, "时", Modifier.weight(1f))
                NumberBox(minute, { if (it.length <= 2) minute = it }, "分", Modifier.weight(1f))
            }

            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TagChip(text = "用当前时间", selected = false) { onConfirm(System.currentTimeMillis()) }
                if (allowClear) {
                    TagChip(text = "清空", selected = false) { onClear() }
                }
            }

            Spacer(Modifier.height(16.dp))
            GlassButton(
                text = "确定",
                modifier = Modifier.fillMaxWidth(),
                primary = true,
                enabled = valid,
                onClick = { onConfirm(buildTimestamp(y ?: 0, mo ?: 0, d ?: 0, h ?: 0, mi ?: 0)) }
            )
            Spacer(Modifier.height(8.dp))
            GlassButton(text = "取消", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
        }
    }
}

@Composable
private fun NumberBox(
    value: String,
    onValueChange: (String) -> Unit,
    suffix: String,
    modifier: Modifier = Modifier
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        GlassTextField(
            value = value,
            onValueChange = { if (it.all { c -> c.isDigit() }) onValueChange(it) },
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(4.dp))
        Text(suffix, color = TextSecondary, fontSize = 12.sp)
    }
}
