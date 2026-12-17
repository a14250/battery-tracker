package com.battery.tracker.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.window.Dialog
import com.battery.tracker.data.ChargeSample
import com.battery.tracker.data.BatteryDao
import com.battery.tracker.data.BatteryRecord
import com.battery.tracker.data.Device
import com.battery.tracker.util.CapacityCalibration
import com.battery.tracker.util.CapacityStats
import com.battery.tracker.util.DeviceBattery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.battery.tracker.util.SessionManager
import com.battery.tracker.util.analyze
import com.battery.tracker.util.avgChargeWatts
import com.battery.tracker.util.batteryWh
import com.battery.tracker.util.chargeWatts
import com.battery.tracker.util.formatWatts
import com.battery.tracker.util.formatWattsValue
import com.battery.tracker.util.formatHours
import com.battery.tracker.util.formatTime
import com.battery.tracker.util.formatClock
import com.battery.tracker.util.hoursBetween
import com.battery.tracker.util.estimatedPercentSince
import com.battery.tracker.util.predictNextChargeTime
import com.battery.tracker.util.rememberDeviceBattery
import com.battery.tracker.util.rememberClockTicker
import kotlinx.coroutines.launch

/** 电量降到这个百分比就该充电了（和设备卡片一致） */
private const val LOW_BATTERY_TARGET = 20

@Composable
fun DeviceDetailScreen(
    dao: BatteryDao,
    deviceId: Long,
    onBack: () -> Unit,
    onStart: () -> Unit,
    onEnd: (Long) -> Unit,
    onManual: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val battery = rememberDeviceBattery()
    // 相对时间文案（预计下次充电等）需要定时驱动刷新
    val now = rememberClockTicker(10_000L)
    val records by dao.recordsOf(deviceId).collectAsState(initial = emptyList())
    val dischargeRecords by dao.dischargeRecordsOf(deviceId).collectAsState(initial = emptyList())
    // 0 = 充电统计，1 = 耗电统计（只对手机显示切换）
    var statTab by remember(deviceId) { mutableIntStateOf(0) }
    val device by produceState<Device?>(initialValue = null, deviceId) { value = dao.deviceById(deviceId) }
    // 进行中的会话用 Flow 订阅，插电 / 拔电 / 手动开始结束都会立刻反映到界面上
    val session by dao.activeSessionFlow(deviceId).collectAsState(initial = null)
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var curveRecordId by remember { mutableStateOf<Long?>(null) }
    var showEditParams by remember { mutableStateOf(false) }
    // 容量标定：拿最近几次会话的电量计读数与电流积分对账
    var calib by remember { mutableStateOf<CapacityCalibration.Summary?>(null) }
    var calibChecked by remember { mutableStateOf(false) }

    LaunchedEffect(device?.type, battery.charging, battery.available) {
        val d = device ?: return@LaunchedEffect
        if (d.type == "phone" && battery.available) {
            SessionManager.reconcile(dao, d.id, battery.percent, battery.charging || battery.plugged)
        }
    }

    // 只在记录数量变化时重算，避免每次重组都读库。
    // 容量标定比较的是「电量计口径」和「电流积分口径」，只有本机手机才有电量计读数，
    // 手表等设备既读不到 CHARGE_COUNTER 也没有本机采样，算出来只会是误导，所以直接跳过。
    LaunchedEffect(records.size, device?.id) {
        val d = device ?: return@LaunchedEffect
        if (d.type != "phone") { calibChecked = true; return@LaunchedEffect }
        if (records.isEmpty()) { calibChecked = true; return@LaunchedEffect }
        val results = withContext(Dispatchers.IO) {
            records.take(8).mapNotNull { r ->
                runCatching {
                    CapacityCalibration.analyze(dao.samplesOf(r.id), d.capacityMah)
                }.getOrNull()
            }
        }
        calib = if (results.isEmpty()) null else CapacityCalibration.summarize(results)
        calibChecked = true
    }

    val summary = analyze(records)
    val rate = summary.avgPercentPerHour
    val isPhone = device?.type == "phone"
    // 最近一次拔电：没有实时读数的设备拿它当推算锚点
    val latestRecord = records.maxByOrNull { it.chargeEndTime }
    // 当前电量：手机读实时值，其他设备用「上次拔电电量 − 这段时间的消耗」回推
    val currentPercent: Int? = when {
        isPhone && battery.available -> battery.percent
        !isPhone -> latestRecord?.let {
            estimatedPercentSince(it.afterBattery, it.chargeEndTime, rate, now)
        }
        else -> null
    }
    // 容量标定出的满电容量（电量计 → 历史标定 → 标称 × 健康度），给充入 mAh 折算兜底
    val calibratedFullMah: Double? = CapacityStats.effectiveFullMah(
        device?.capacityMah ?: 0,
        device?.healthPercent ?: 100,
        CapacityCalibration.instantFullMah(battery.chargeCounterUAh, battery.percent),
        calib?.gaugeFullMah
    )
    val charging = isPhone && battery.charging
    val overdue = !charging && currentPercent != null && currentPercent <= LOW_BATTERY_TARGET
    val nextCharge = if (!charging && currentPercent != null) {
        predictNextChargeTime(now, rate, currentPercent, LOW_BATTERY_TARGET)
    } else null

    LiquidBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                BackHeader(title = device?.name ?: "设备详情", onBack = onBack, modifier = Modifier.weight(1f))
                Text(
                    text = "删除设备",
                    color = WarnRed,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { showDeleteConfirm = true }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }

            Spacer(Modifier.height(12.dp))

            Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                SessionActionCard(
                    device = device ?: Device(id = deviceId, name = "设备", type = "watch"),
                    session = session,
                    battery = battery,
                    onStart = onStart,
                    onEnd = { session?.let { onEnd(it.id) } }
                )

                Spacer(Modifier.height(12.dp))

                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    tint = deviceAccent(deviceId)
                ) {
                    Text("续航概览", color = GlassText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Metric(
                            label = "平均耗电",
                            value = rate?.let { "%.2f%%/h".format(it) } ?: "--",
                            modifier = Modifier.weight(1f)
                        )
                        Metric(
                            label = "满电估算可用",
                            value = rate?.let { formatHours(100.0 / it) } ?: "--",
                            modifier = Modifier.weight(1.2f),
                            accent = AccentMint
                        )
                        Metric(
                            label = "预计下次充电",
                            value = when {
                                charging -> "充电中"
                                currentPercent == null -> "--"
                                overdue -> "该充电了"
                                nextCharge == null -> "--"
                                else -> formatTime(nextCharge)
                            },
                            modifier = Modifier.weight(1.5f),
                            accent = AccentCyan
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "共 ${records.size} 条记录 · 有效周期 ${summary.validCycleCount} 个\n" +
                            "耗电速率 =（上次拔电电量 − 本次插电电量）÷ 使用时长" +
                            if (!isPhone && currentPercent != null && latestRecord != null)
                                "\n非本机设备：以 ${formatTime(latestRecord.chargeEndTime)} 拔电 ${latestRecord.afterBattery}% 为锚点回推，此刻约 ${currentPercent}%"
                            else "",
                        color = TextSecondary,
                        fontSize = 10.sp
                    )
                }

                Spacer(Modifier.height(10.dp))

                // ---- 电池参数 + 充电功率 ----
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("电池参数", color = GlassText, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text(
                            text = "编辑",
                            color = AccentCyan,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showEditParams = true }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    val dev = device
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Metric(
                            label = "容量",
                            value = if (dev != null && dev.capacityMah > 0) "${dev.capacityMah} mAh" else "未填写",
                            modifier = Modifier.weight(1f)
                        )
                        Metric(
                            label = "健康度",
                            value = if (dev != null && dev.capacityMah > 0) "${dev.healthPercent}%" else "--",
                            modifier = Modifier.weight(1f),
                            accent = AccentMint
                        )
                        Metric(
                            label = "实际能量",
                            value = if (dev != null && dev.capacityMah > 0) "%.1f Wh".format(batteryWh(dev.capacityMah, dev.healthPercent)) else "--",
                            modifier = Modifier.weight(1f)
                        )
                        Metric(
                            label = "平均充电",
                            value = if (dev != null) formatWatts(avgChargeWatts(records, dev.capacityMah, dev.healthPercent)) else "--",
                            modifier = Modifier.weight(1.1f),
                            accent = AccentCyan
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (dev == null || dev.capacityMah <= 0)
                            "填写容量后可算出平均充电功率：补充能量 ÷ 充电时长"
                        else
                            "功率 = 容量 × 健康度 × 3.85V ÷ 1000 × 电量增幅 ÷ 100 ÷ 充电时长",
                        color = TextSecondary,
                        fontSize = 10.sp
                    )
                }

                Spacer(Modifier.height(10.dp))

                // ---- 容量标定：电量计 vs 电流积分（只有本机手机有电量计，其他设备不显示）----
                if (isPhone) {
                    CapacityCalibrationCard(
                        dev = device,
                        battery = battery,
                        calib = calib,
                        checked = calibChecked
                    )

                    Spacer(Modifier.height(10.dp))

                    // ---- 充电统计 / 耗电统计 切换 ----
                    GlassSegmented(
                        options = listOf("充电统计", "耗电统计"),
                        selectedIndex = statTab,
                        onSelect = { statTab = it }
                    )

                    Spacer(Modifier.height(10.dp))
                }

                val showDischarge = isPhone && statTab == 1
                if (showDischarge) {
                    DischargeStatsPane(
                        dao = dao,
                        deviceId = deviceId,
                        battery = battery,
                        chargeRecords = if (session != null) records + listOf(session!!) else records,
                        dischargeRecords = dischargeRecords,
                        now = now,
                        onDelete = { rec ->
                            scope.launch {
                                dao.deleteDischargeSamples(rec.id)
                                dao.deleteDischargeRecord(rec.id)
                            }
                        }
                    )
                } else {
                // ---- 统计折线图 ----
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("趋势统计", color = GlassText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    val dev2 = device
                    // 趋势图横轴用每条记录的拔电时间，按真实时间排布
                    val powerSeq = records.reversed().mapNotNull { r ->
                        chargeWatts(r, dev2?.capacityMah ?: 0, dev2?.healthPercent ?: 100)
                            ?.let { r.chargeEndTime to it.toFloat() }
                    }
                    val durationSeq = records.reversed()
                        .filter { it.chargeStartTime > 0 }
                        .map { r -> r.chargeEndTime to (hoursBetween(r.chargeStartTime, r.chargeEndTime) * 60.0).toFloat() }
                    val useChart = powerSeq.size >= 2 || durationSeq.size >= 2
                    val chartPoints = if (powerSeq.size >= 2) powerSeq else durationSeq
                    val chartUnit = if (powerSeq.size >= 2) "W" else "分钟"
                    if (useChart) {
                        Text(
                            text = if (powerSeq.size >= 2) "每次充电平均功率（W）" else "每次充电耗时（分钟，未填容量时用耗时代替）",
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        GlassLineChart(
                            points = chartPoints.takeLast(12),
                            unit = chartUnit,
                            accent = AccentCyan
                        )
                    } else {
                        Text("至少 2 条记录后显示趋势图", color = TextSecondary, fontSize = 11.sp)
                    }

                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Metric(
                            label = "续航天数",
                            value = rate?.let { "%.1f 天".format(100.0 / it / 24.0) } ?: "--",
                            modifier = Modifier.weight(1f),
                            accent = AccentMint
                        )
                        Metric(
                            label = "单日耗电",
                            value = rate?.let { "%.0f%%".format(it * 24.0) } ?: "--",
                            modifier = Modifier.weight(1f)
                        )
                        Metric(
                            label = "日均可用",
                            value = rate?.let { "%.1f 天/满电".format(100.0 / it / 24.0) } ?: "--",
                            modifier = Modifier.weight(1.2f),
                            accent = AccentCyan
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "续航天数 = 100% ÷ 平均耗电速率 ÷ 24 小时，基于已记录的使用周期推算",
                        color = TextSecondary,
                        fontSize = 10.sp
                    )
                }

                Spacer(Modifier.height(10.dp))

                if (records.isEmpty()) {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Text("还没有已完成记录。插上充电器会自动开始，拔掉自动结束。", color = TextSecondary, fontSize = 12.sp)
                    }
                }
                records.forEach { record ->
                    Spacer(Modifier.height(10.dp))
                    val fallbackMah = calibratedFullMah
                        ?.let { it * (record.afterBattery - record.beforeBattery) / 100.0 }
                        ?.takeIf { it > 0.5 }
                    RecordRow(
                        record = record,
                        capacityMah = device?.capacityMah ?: 0,
                        healthPercent = device?.healthPercent ?: 100,
                        chargedMah = record.chargedMah.takeIf { it > 0.5 } ?: fallbackMah,
                        onOpenCurve = { curveRecordId = record.id },
                        onDelete = {
                            scope.launch {
                                dao.deleteSamples(record.id)
                                dao.deleteRecord(record)
                            }
                        }
                    )
                }

                if (summary.cycles.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    CycleList(records)
                }
                } // end 充电统计
                Spacer(Modifier.height(12.dp))
            }

            // 手机走自动识别（插拔电 / 充电会话），用上方「充电统计 / 耗电统计」切换；
            // 手表等没有本机读数的设备仍保留手动补录和手动开始充电。
            if (!isPhone) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton(
                        text = "手动补录",
                        modifier = Modifier.weight(1f),
                        onClick = onManual
                    )
                    GlassButton(
                        text = if (session != null) "⏹ 结束充电" else "🔋 开始充电",
                        modifier = Modifier.weight(1.2f),
                        primary = true,
                        onClick = { if (session != null) session?.let { onEnd(it.id) } else onStart() }
                    )
                }
                Spacer(Modifier.height(12.dp))
            } else {
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    if (showEditParams) {
        val dev = device
        if (dev != null) {
            DeviceEditDialog(
                device = dev,
                onDismiss = { showEditParams = false },
                onSave = { capacity, health ->
                    scope.launch {
                        dao.updateDevice(
                            dev.copy(
                                name = dev.name,
                                capacityMah = capacity,
                                healthPercent = health
                            )
                        )
                    }
                    showEditParams = false
                }
            )
        }
    }

    curveRecordId?.let { id ->
        ChargeCurveDialog(recordId = id, dao = dao, onDismiss = { curveRecordId = null })
    }

    if (showDeleteConfirm) {
        Dialog(onDismissRequest = { showDeleteConfirm = false }) {
            GlassCard(modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp), corner = 26.dp, contentPadding = 22.dp, solid = true) {
                Text("删除设备？", color = GlassText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text("该设备的所有充电记录也会一起删除，不可恢复。", color = TextSecondary, fontSize = 12.sp)
                Spacer(Modifier.height(16.dp))
                GlassButton(
                    text = "确认删除",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        scope.launch {
                            dao.clearRecords(deviceId)
                            dao.clearDischargeSamples(deviceId)
                            dao.clearDischargeRecords(deviceId)
                            dao.deleteDevice(deviceId)
                            showDeleteConfirm = false
                            onBack()
                        }
                    }
                )
                Spacer(Modifier.height(8.dp))
                GlassButton(text = "取消", modifier = Modifier.fillMaxWidth(), primary = true, onClick = { showDeleteConfirm = false })
            }
        }
    }
}

@Composable
private fun RecordRow(
    record: BatteryRecord,
    capacityMah: Int,
    healthPercent: Int,
    chargedMah: Double?,
    onOpenCurve: () -> Unit,
    onDelete: () -> Unit
) {
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = formatTime(record.chargeEndTime) + "  拔电",
                    color = GlassText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "电量 ${record.beforeBattery}% → ${record.afterBattery}% · 插电 ${formatTime(record.chargeStartTime)}",
                    color = TextSecondary,
                    fontSize = 11.sp
                )
                val extra = buildString {
                    if (record.startTempC > 0.0 || record.endTempC > 0.0) {
                        val t1 = if (record.startTempC > 0.0) "%.1f℃".format(record.startTempC) else "--"
                        val t2 = if (record.endTempC > 0.0) "%.1f℃".format(record.endTempC) else "--"
                        append("温度 $t1 → $t2")
                    }
                    if (record.startWatts != 0.0 || record.endWatts != 0.0) {
                        if (isNotEmpty()) append(" · ")
                        val w1 = if (record.startWatts != 0.0) formatWattsValue(record.startWatts) else "--"
                        val w2 = if (record.endWatts != 0.0) formatWattsValue(record.endWatts) else "--"
                        append("实测功耗 $w1 → $w2")
                    }
                }
                if (extra.isNotEmpty()) {
                    Spacer(Modifier.height(3.dp))
                    Text(text = extra, color = TextSecondary, fontSize = 10.sp)
                }
                val watts = chargeWatts(record, capacityMah, healthPercent)
                val mah = chargedMah?.let { "充入 %.0f mAh".format(it) }
                if (watts != null || mah != null) {
                    Spacer(Modifier.height(3.dp))
                    val line = buildString {
                        if (watts != null) {
                            append("充电时长 ${formatHours(hoursBetween(record.chargeStartTime, record.chargeEndTime))} · 平均 ${formatWatts(watts)}")
                        }
                        if (mah != null) {
                            if (isNotEmpty()) append(" · ")
                            append(mah)
                        }
                    }
                    Text(text = line, color = AccentCyan, fontSize = 10.sp)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "查看功率 / 电流 / 温度曲线 ›",
                    color = AccentCyan,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenCurve() }
                        .padding(vertical = 2.dp)
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "✕",
                color = TextSecondary,
                fontSize = 14.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onDelete() }
                    .padding(6.dp)
            )
        }
    }
}

@Composable
private fun CycleList(records: List<BatteryRecord>) {
    val summary = analyze(records)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("使用周期明细", color = TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
        summary.cycles.take(10).forEach { cycle ->
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("截至 ${formatTime(cycle.endTime)}", color = GlassText, fontSize = 13.sp)
                        Text(
                            text = "用电 ${cycle.drainedPercent}% ／ ${formatHours(cycle.usedHours)}" +
                                if (cycle.includesChargeTime) "（含充电时间）" else "",
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(AccentCyan.copy(alpha = 0.22f), AccentViolet.copy(alpha = 0.22f))
                                )
                            )
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text("%.1f%%/h".format(cycle.percentPerHour), color = AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/** 一次充电的功率 / 电流 / 温度曲线（实时订阅采样表，充电中每秒自动长一点） */
@Composable
private fun ChargeCurveDialog(recordId: Long, dao: BatteryDao, onDismiss: () -> Unit) {
    // 记录本身也订阅，充电中点进来时结束时间、拔电电量会实时更新
    val record by dao.recordFlow(recordId).collectAsState(initial = null)
    val samples by dao.samplesFlow(recordId).collectAsState(initial = emptyList())

    val rec = record ?: return

    /**
     * 某些机型充到中后段会停止上报电流（CURRENT_NOW 返回 0），
     * 这一段沿用最后一个有效值，曲线不会在 2/3 处突然断掉；真实断档仍按间隔断开。
     */
    fun seriesOf(select: (ChargeSample) -> Double): List<Pair<Long, Float>> {
        var last = 0.0
        val out = ArrayList<Pair<Long, Float>>(samples.size)
        samples.forEach { s ->
            val v = select(s)
            if (v > 0.0) last = v
            if (last > 0.0) out.add(s.ts to last.toFloat())
        }
        return out
    }

    val powerPoints = seriesOf { it.watts.toDouble() }
    val currentPoints = seriesOf { it.currentA }
    val tempPoints = seriesOf { it.tempC }

    var tab by remember(recordId) { mutableIntStateOf(0) }
    val tabs = listOf("功率", "电流", "温度")

    // 下拉关闭：跟手 1:1，松手时位移够大就关，不够就用弹簧回到原位（可中途反悔）
    val dragY = remember(recordId) { Animatable(0f) }
    val dragScope = rememberCoroutineScope()

    Dialog(onDismissRequest = onDismiss) {
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .offset { IntOffset(0, dragY.value.roundToInt()) }
                .pointerInput(recordId) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (dragY.value > 140f) {
                                onDismiss()
                            } else {
                                dragScope.launch {
                                    dragY.animateTo(
                                        0f,
                                        spring(dampingRatio = 0.8f, stiffness = 420f)
                                    )
                                }
                            }
                        },
                        onDragCancel = {
                            dragScope.launch {
                                dragY.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 420f))
                            }
                        }
                    ) { _, amount ->
                        dragScope.launch {
                            dragY.snapTo((dragY.value + amount).coerceAtLeast(0f))
                        }
                    }
                },
            contentPadding = 16.dp,
            solid = true
        ) {
            // 顶部抓取指示条：告诉用户这张卡片可以往下拖
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(LocalMono.current.tertiary)
            )
            Spacer(Modifier.height(10.dp))
            Text("这一次充电", style = TitleStyle.copy(fontSize = 22.sp, lineHeight = 28.sp))
            Spacer(Modifier.height(4.dp))
            Text(
                "${formatTime(rec.chargeStartTime)} → " +
                    if (rec.chargeEndTime > 0) formatTime(rec.chargeEndTime) else "充电中",
                color = TextSecondary,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(2.dp))
            // 采样间隔按实际数据算，避免写着「每秒 1 点」而实际只有几十个点
            val gaps = samples.map { it.ts }.zipWithNext { a, b -> b - a }.sorted()
            val medianSec = ((gaps.getOrElse(gaps.size / 2) { 1000L }) / 1000L).coerceAtLeast(1L)
            Text(
                "电量 ${rec.beforeBattery}% → " +
                    (if (rec.chargeEndTime > 0) "${rec.afterBattery}%" else "进行中") +
                    " · 采样 ${samples.size} 个点 · 约每 $medianSec 秒 1 点",
                color = TextSecondary,
                fontSize = 11.sp
            )

            // 充入 mAh：优先电量计首尾差，其次电量计容量 × 电量增幅，最后电流积分
            if (rec.chargeEndTime > 0) {
                val mah = if (rec.chargedMah > 0.5) rec.chargedMah else CapacityStats.chargedMah(
                    samples = samples,
                    beforePct = rec.beforeBattery,
                    afterPct = rec.afterBattery,
                    calibratedFullMah = CapacityStats.gaugeFullFromChargeSamples(samples)
                )
                if (mah != null && mah > 0.5) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "本次充入 %.0f mAh".format(mah),
                        color = AccentCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // 三条曲线用 Tab 切换，一屏看完，关闭按钮不用滚动
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tabs.forEachIndexed { i, name ->
                    TagChip(text = name, selected = tab == i, modifier = Modifier.weight(1f)) { tab = i }
                }
            }

            Spacer(Modifier.height(12.dp))

            when (tab) {
                0 -> {
                    Text("功率 / 时间（W）", color = GlassText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    if (powerPoints.size >= 2) {
                        GlassLineChart(points = powerPoints, unit = "W", height = 150.dp)
                    } else {
                        Text("功率采样点不足 2 个，充电 10 秒以上就会开始画线", color = TextSecondary, fontSize = 11.sp)
                    }
                }
                1 -> {
                    Text("电流 / 时间（A）", color = GlassText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    if (currentPoints.size >= 2) {
                        GlassLineChart(points = currentPoints, unit = "A", accent = SysTeal, height = 150.dp)
                    } else {
                        Text("没有采到电流数据（部分机型不上报实时电流）", color = TextSecondary, fontSize = 11.sp)
                    }
                }
                else -> {
                    Text("温度 / 时间（℃）", color = GlassText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    if (tempPoints.size >= 2) {
                        GlassLineChart(points = tempPoints, unit = "℃", accent = SysOrange, height = 150.dp)
                    } else {
                        Text("没有采到温度数据（部分机型只上报电池温度）", color = TextSecondary, fontSize = 11.sp)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(
                "相邻两点超过 8 秒视为采样中断，曲线会断开；中后段若机型停止上报电流，则沿用最后一个有效值。",
                color = TextSecondary,
                fontSize = 10.sp
            )

            Spacer(Modifier.height(14.dp))
            GlassButton("关闭", Modifier.fillMaxWidth()) { onDismiss() }
        }
    }
}

/**
 * 容量标定卡：把电量计口径与电流积分口径摆在一起，让「谁在说谎」可判读。
 *
 * 优先用当下的电量计读数（装完就能出数，不用等下一次充电）；
 * 历史采样的交叉验证是第二层，只用来判断电流读数有没有系统性偏差。
 */
@Composable
private fun CapacityCalibrationCard(
    dev: Device?,
    battery: DeviceBattery,
    calib: CapacityCalibration.Summary?,
    checked: Boolean
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Text("容量标定", color = GlassText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))

        if (!checked) {
            Text("正在读取电量计…", color = TextSecondary, fontSize = 11.sp)
            return@GlassCard
        }

        val nominal = dev?.capacityMah ?: 0
        // 当下这一刻的电量计反推，最优先
        val instant = CapacityCalibration.instantFullMah(battery.chargeCounterUAh, battery.percent)
        val gauge = instant ?: calib?.gaugeFullMah
        val integrated = calib?.integratedFullMah
        val bias = calib?.currentBias()
        val health = if (nominal > 0 && gauge != null) (gauge / nominal * 100).toInt() else null

        if (gauge == null) {
            if (integrated != null) {
                Metric(
                    label = "电流积分口径",
                    value = "%.0f mAh".format(integrated),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
            }
            Text(
                text = when {
                    !battery.available -> "还没读到电池状态，稍等一秒。"
                    calib != null && !calib.historyHadCounter ->
                        "刚装上这一版：之前的会话没有记录电量计读数，当前也读不到 CHARGE_COUNTER，" +
                            "所以没法给出绝对容量。上面的积分值只能内部比较，不能当健康度。"
                    else -> "本机不提供电量计读数（CHARGE_COUNTER 为空），无法给出绝对容量。" +
                        "上面的积分值只能内部比较，不能当健康度。"
                },
                color = WarnOrange,
                fontSize = 10.sp
            )
            return@GlassCard
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Metric(
                label = "电量计容量",
                value = "%.0f mAh".format(gauge),
                modifier = Modifier.weight(1f),
                accent = AccentMint
            )
            Metric(
                label = "健康度",
                value = health?.let { "$it%" } ?: "需填标称",
                modifier = Modifier.weight(1f),
                accent = AccentMint
            )
            Metric(
                label = "积分口径",
                value = integrated?.let { "%.0f mAh".format(it) } ?: "--",
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(8.dp))

        if (instant != null) {
            Text(
                "实时读数：%d mAh @ %d%%（电量计 ÷ 当前电量），单点误差约 ±0.5%%。".format(
                    (battery.chargeCounterUAh ?: 0L) / 1000, battery.percent
                ),
                color = TextSecondary,
                fontSize = 10.sp
            )
            Spacer(Modifier.height(4.dp))
        }

        // 没有逐段对账数据时，用两个口径的总差给一条线索（不下结论）
        val roughGap = if (integrated != null) integrated / gauge - 1.0 else null
        Text(
            text = when {
                bias != null && bias < 0 ->
                    "历史积分比电量计低约 %.0f%%，本机电流读数系统性偏小；容量以电量计为准，功率也跟着偏小。"
                        .format(-bias * 100)
                bias != null ->
                    "历史积分比电量计高约 %.0f%%，容量仍以电量计为准。".format(bias * 100)
                roughGap != null && kotlin.math.abs(roughGap) < 0.05 ->
                    "两个口径差不到 5%，本机电流读数可信。"
                roughGap != null && roughGap < 0 ->
                    "积分口径比电量计低约 %.0f%%。一个是当下瞬时值、一个是历史累加，还不能定论；" +
                        "再完整充一次电，用逐段对账确认电流读数是否偏小。".format(-roughGap * 100)
                roughGap != null ->
                    "积分口径比电量计高约 %.0f%%，等新采样逐段对账后再定论。".format(roughGap * 100)
                else ->
                    "再完整充一次电（涨 5% 以上），就能拿电量计当尺子核对电流读数准不准。"
            },
            color = if (bias != null) WarnOrange else TextSecondary,
            fontSize = 10.sp
        )

        if (nominal <= 0) {
            Spacer(Modifier.height(4.dp))
            Text("设备容量还没填，填上才能算健康度。", color = WarnOrange, fontSize = 10.sp)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "充电统计里的「充入 mAh」与耗电记录里的「耗电 mAh」都按这个电量计容量折算。",
            color = TextSecondary,
            fontSize = 10.sp
        )
    }
}
