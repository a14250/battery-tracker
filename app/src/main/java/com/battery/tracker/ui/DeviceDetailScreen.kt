package com.battery.tracker.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.battery.tracker.data.ChargeSample
import com.battery.tracker.data.BatteryDao
import com.battery.tracker.data.BatteryRecord
import com.battery.tracker.data.Device
import androidx.compose.ui.platform.LocalContext
import com.battery.tracker.util.CapacityCalibration
import com.battery.tracker.util.CapacityStats
import com.battery.tracker.util.DeviceBattery
import com.battery.tracker.util.ScreenState
import com.battery.tracker.util.TodayDischarge
import com.battery.tracker.util.CHARGE_CYCLE_RESET_PERCENT
import com.battery.tracker.util.computeTodayDischarge
import com.battery.tracker.util.startOfToday
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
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

/** 预计可用 / 预计下次充电都算到 0%：把最后 20% 也计入（和首页设备卡片一致） */
private const val BATTERY_TARGET = 0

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
    // 今日耗电统计：耗电统计页与趋势统计的「单日耗电」共用这一份，口径一致
    val appContext = LocalContext.current
    val screenSupported = remember { ScreenState.isSupported(appContext) }
    var todayStat by remember(deviceId) { mutableStateOf<TodayDischarge?>(null) }
    val todayRefreshKey = now / 20_000L
    LaunchedEffect(deviceId, records, session, dischargeRecords, todayRefreshKey, battery.percent) {
        val nowMs = System.currentTimeMillis()
        val dayStart = startOfToday(nowMs)
        val allRecords = if (session != null) records + listOf(session!!) else records
        // 「上次充电后」的起点 = 上次充电到达 ≥79% 后【拔电开始用】的那一刻，大数字 = 那一刻到现在。
        // 正在充电的会话不算（还没拔电开始用）。
        // 三个信号取最近的一个，避免充电记录没写全（采样只记到 78%、记录未收尾）时起点退到更早的充电：
        //   ① 放电记录 startPercent ≥79 的最近一条的开始时刻（最贴近「拔电」）
        //   ② 充电记录 afterBattery ≥79 的最近一条的拔电时刻
        //   ③ 充电采样 percent ≥79 的最近一次采样时刻（老数据没有 ①② 时兜底）
        val activeSessionId = session?.id
        val fallbackFrom = dayStart - 30L * 24 * 3_600_000L
        val chargeSamplesWin = withContext(Dispatchers.IO) {
            dao.chargeSamplesBetween(deviceId, fallbackFrom, nowMs)
        }
        val fromDischarge = dischargeRecords.asSequence()
            .filter { it.startTime in 1..nowMs && it.startPercent >= CHARGE_CYCLE_RESET_PERCENT }
            .maxOfOrNull { it.startTime }
        val fromChargeEnd = allRecords.asSequence()
            .filter {
                it.id != activeSessionId && it.chargeEndTime in 1..nowMs &&
                    it.afterBattery >= CHARGE_CYCLE_RESET_PERCENT
            }
            .maxOfOrNull { it.chargeEndTime }
        val fromSample = chargeSamplesWin.asSequence()
            .filter {
                it.sessionId != activeSessionId && it.ts in 1..nowMs &&
                    it.percent >= CHARGE_CYCLE_RESET_PERCENT
            }
            .maxOfOrNull { it.ts }
        val cycleStart = listOfNotNull(fromDischarge, fromChargeEnd, fromSample).maxOrNull()
        // 曲线窗口：有起点就从起点画（可能在昨天/更早），没有就从今天 00:00
        val winStart = cycleStart ?: dayStart
        val (chargeSamples, dischargeSamples) = withContext(Dispatchers.IO) {
            dao.chargeSamplesBetween(deviceId, winStart, nowMs) to
                dao.dischargeSamplesBetween(deviceId, winStart, nowMs)
        }
        todayStat = computeTodayDischarge(
            now = nowMs,
            dayStart = dayStart,
            windowStart = cycleStart ?: dayStart,
            chargeRecords = allRecords,
            dischargeRecords = dischargeRecords,
            chargeSamples = chargeSamples,
            dischargeSamples = dischargeSamples,
            screenSupported = screenSupported,
            currentPercent = if (battery.available) battery.percent else null
        )
    }

    var showDeleteConfirm by remember { mutableStateOf(false) }
    var curveRecordId by remember { mutableStateOf<Long?>(null) }
    var showEditParams by remember { mutableStateOf(false) }
    // 容量标定：拿最近几次会话的电量计读数与电流积分对账
    var calibResults by remember { mutableStateOf<List<CapacityCalibration.Result>>(emptyList()) }
    var calibChecked by remember { mutableStateOf(false) }

    LaunchedEffect(device?.type, battery.charging, battery.available) {
        val d = device ?: return@LaunchedEffect
        if (d.type == "phone" && battery.available) {
            SessionManager.reconcile(dao, d.id, battery.percent, battery.charging || battery.plugged)
        }
    }

    // 历史会话的电流积分 / 电量计对账比较重：只在记录数量或设备参数变化时读库重算。
    // 只有本机手机才有电量计读数，手表和其他设备直接跳过。
    LaunchedEffect(records.size, device?.id, device?.capacityMah) {
        val d = device ?: return@LaunchedEffect
        if (d.type != "phone") { calibChecked = true; return@LaunchedEffect }
        calibChecked = false
        val results = withContext(Dispatchers.IO) {
            records.take(8).mapNotNull { r ->
                runCatching {
                    CapacityCalibration.analyze(dao.samplesOf(r.id))
                }.getOrNull()
            }
        }
        calibResults = results
        calibChecked = true
    }

    val summary = analyze(records)
    val rate = summary.avgPercentPerHour
    val isPhone = device?.type == "phone"
    // 融合：电量计口径 + 校正后的电流积分 + 用户标称容量（不再含手填健康度）。
    // 实时电量计读数每秒都在变，按 100 mAh 分桶做 key，避免每秒重算整张标定卡。
    val instantGauge = if (isPhone && battery.available) {
        CapacityCalibration.instantFullMah(battery.chargeCounterUAh, battery.percent)
    } else null
    val gaugeBucket = instantGauge?.let { (it / 100.0).toLong() } ?: -1L
    val calib: CapacityCalibration.Summary? = if (isPhone) {
        remember(calibResults, device?.capacityMah, gaugeBucket) {
            CapacityCalibration.summarize(
                results = calibResults,
                nominalMah = device?.capacityMah ?: 0,
                instantGaugeFullMah = instantGauge
            )
        }
    } else null
    // 最近一次拔电：没有实时读数的设备拿它当推算锚点
    val latestRecord = records.maxByOrNull { it.chargeEndTime }
    // 当前电量：手机读实时值，其他设备用「上次拔电电量 − 这段时间的消耗」回推
    val currentPercent: Int? = when {
        isPhone && battery.available -> battery.percent
        !isPhone -> latestRecord?.let {
            estimatedPercentSince(
                anchorPercent = it.afterBattery,
                anchorTs = it.chargeEndTime,
                recentRate = summary.lastCycle?.percentPerHour,
                avgRate = rate,
                now = now
            )
        }
        else -> null
    }
    // 综合容量（标定融合 → 电量计 / 标称容量），给充入 mAh、功率与能量折算
    val calibratedFullMah: Double? = CapacityStats.effectiveFullMah(
        device?.capacityMah ?: 0,
        instantGauge,
        if (isPhone) calib?.gaugeFullMah else null,
        if (isPhone) calib?.fusedFullMah else null
    )
    val charging = isPhone && battery.charging
    val overdue = !charging && currentPercent != null && currentPercent <= BATTERY_TARGET
    val nextCharge = if (!charging && currentPercent != null) {
        predictNextChargeTime(now, rate, currentPercent, BATTERY_TARGET)
    } else null

    LiquidBackground {
        Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp)
        ) {
            // 顶栏是悬浮在内容之上的玻璃条：滚动列从屏幕顶端开始，靠首项留白让开它
            Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Spacer(Modifier.height(84.dp))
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
                        text = "共 ${records.size} 条记录 · 有效周期 ${summary.validCycleCount} 个" +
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
                            label = "实际能量",
                            value = calibratedFullMah?.takeIf { it > 0 }?.let { "%.1f Wh".format(batteryWh(it)) } ?: "--",
                            modifier = Modifier.weight(1f)
                        )
                        Metric(
                            label = "平均充电",
                            value = formatWatts(
                                avgChargeWatts(records, calibratedFullMah ?: (dev?.capacityMah ?: 0).toDouble())
                            ),
                            modifier = Modifier.weight(1.1f),
                            accent = AccentCyan
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (dev == null || dev.capacityMah <= 0)
                            "填写容量后可算出平均充电功率：补充能量 ÷ 充电时长"
                        else
                            "功率 = 综合容量 × 3.85V ÷ 1000 × 电量增幅 ÷ 100 ÷ 充电时长",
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
                        today = todayStat,
                        screenSupported = screenSupported,
                        onDelete = { rec ->
                            scope.launch {
                                dao.deleteDischargeSamples(rec.id)
                                dao.deleteDischargeRecord(rec.id)
                            }
                        }
                    )
                } else {
                // ---- 趋势统计：上次充电功率 / 近 7 天充电量 / 每日充电功率 ----
                var trendTab by remember { mutableIntStateOf(0) }
                val dev2 = device
                val mahForPower = calibratedFullMah ?: (dev2?.capacityMah ?: 0).toDouble()
                val todayStart = remember {
                    Calendar.getInstance().apply {
                        set(Calendar.HOUR_OF_DAY, 0)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }.timeInMillis
                }
                // 上次充电：功率曲线按分钟铺开
                val lastCharge = records.maxByOrNull { it.chargeEndTime }
                // 充电中优先画「正在充的这一次」，跟着采样实时长；没在充电才回落到上次充电
                val trendRecord = session ?: lastCharge
                val trendSamples by dao.samplesFlow(trendRecord?.id ?: 0L)
                    .collectAsState(initial = emptyList())
                // 上次充电：曲线画功率（W），横轴按分钟；说明行写累计充入与用时
                val lastPowerPoints = remember(trendSamples) {
                    var carry = 0f
                    trendSamples.mapNotNull { sp ->
                        val v = sp.watts.toFloat()
                        if (v > 0f) carry = v
                        if (carry > 0f) sp.ts to carry else null
                    }
                }
                // 累计充入百分比：电量计（CHARGE_COUNTER）优先，没有电量计退回电量百分比差值
                val chargePctPoints = remember(trendSamples, mahForPower) {
                    val first = trendSamples.firstOrNull() ?: return@remember emptyList()
                    val baseCounter = trendSamples.firstOrNull { it.chargeCounterUAh > 0 }?.chargeCounterUAh
                    trendSamples.mapNotNull { sp ->
                        val pct: Double = if (baseCounter != null && sp.chargeCounterUAh > 0 && mahForPower > 0) {
                            (sp.chargeCounterUAh - baseCounter) / 1000.0 / mahForPower * 100.0
                        } else {
                            (sp.percent - first.percent).toDouble()
                        }
                        sp.ts to pct.coerceAtLeast(0.0).toFloat()
                    }
                }
                val chargePctTotal = chargePctPoints.lastOrNull()?.second ?: 0f
                val chargeMinutes = trendRecord?.let {
                    val end = if (it.chargeEndTime > 0) it.chargeEndTime else now
                    ((end - it.chargeStartTime) / 60_000.0).coerceAtLeast(0.0)
                } ?: 0.0
                // 近 7 天每日充电量
                val dayLabelFmt = remember { SimpleDateFormat("MM-dd", Locale.CHINA) }
                val dayKeyFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.CHINA) }
                val dailyMah = remember(records, todayStart, calibratedFullMah) {
                    val keys = (6 downTo 0).map { back ->
                        val c = Calendar.getInstance().apply {
                            timeInMillis = todayStart
                            add(Calendar.DAY_OF_YEAR, -back)
                        }
                        dayKeyFmt.format(c.time) to dayLabelFmt.format(c.time)
                    }
                    val sums = HashMap<String, Double>()
                    records.forEach { r ->
                        if (r.chargeEndTime <= 0) return@forEach
                        val mah = if (r.chargedMah > 0.5) r.chargedMah
                        else mahForPower * (r.afterBattery - r.beforeBattery) / 100.0
                        if (mah > 0.5) {
                            val k = dayKeyFmt.format(Date(r.chargeEndTime))
                            sums[k] = (sums[k] ?: 0.0) + mah
                        }
                    }
                    keys.map { (key, label) -> label to (sums[key] ?: 0.0).toFloat() }
                }
                val dailyUnit = if (mahForPower > 0) "%" else "mAh"
                val dailyBars = remember(dailyMah, mahForPower) {
                    if (mahForPower > 0) {
                        dailyMah.map { it.first to (it.second / mahForPower * 100.0).toFloat() }
                    } else {
                        dailyMah
                    }
                }
                val dailyTotalMah = dailyMah.sumOf { it.second.toDouble() }
                val dailyTotalPct = dailyBars.sumOf { it.second.toDouble() }
                val dailyCaption = if (mahForPower > 0) {
                    "7 天合计 %.0f%% · %.1fk mAh".format(dailyTotalPct, dailyTotalMah / 1000.0)
                } else {
                    "7 天合计 %.1fk mAh".format(dailyTotalMah / 1000.0)
                }
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "趋势统计",
                            color = GlassText,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TrendChip(if (session != null) "正在充电" else "上次充电", trendTab == 0) { trendTab = 0 }
                            TrendChip("7天充电量", trendTab == 1) { trendTab = 1 }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    // 两页共用同一行标题、同一高度图表、同一行小结，切换时淡入淡出 + 上下伸缩
                    Text(
                        text = when (trendTab) {
                            0 -> trendRecord?.let {
                                if (it.chargeEndTime <= 0) {
                                    "正在充电 ${formatTime(it.chargeStartTime)} → 现在，功率曲线实时增长"
                                } else {
                                    "上次充电 ${formatTime(it.chargeStartTime)} → ${formatTime(it.chargeEndTime)} 的功率曲线"
                                }
                            } ?: "还没有完成的充电记录"
                            else -> "近 7 天每天充入量占综合容量的百分比"
                        },
                        color = TextSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(10.dp))
                    AnimatedContent(
                        targetState = trendTab,
                        transitionSpec = {
                            (fadeIn(tween(220)) + expandVertically(tween(220))) togetherWith
                                (fadeOut(tween(140)) + shrinkVertically(tween(160)))
                        },
                        label = "trendChart"
                    ) { tab ->
                        if (tab == 0) {
                            if (lastPowerPoints.size >= 2) {
                                MinuteCurveChart(
                                    points = lastPowerPoints,
                                    unit = "W",
                                    accent = AccentCyan,
                                    height = 160.dp,
                                    valueStep = 10f,
                                    xStepMin = 5,
                                    endAtLast = true,
                                    caption = if (trendRecord != null && trendRecord.chargeEndTime <= 0) {
                                        "已充入 %.0f%% · 已充 %.0f 分钟".format(chargePctTotal, chargeMinutes)
                                    } else {
                                        "累计充入 %.0f%% · 用时 %.0f 分钟".format(chargePctTotal, chargeMinutes)
                                    }
                                )
                            } else {
                                Text(
                                    if (session != null) "刚插上充电器，采样 10 秒左右就会开始画线"
                                    else "上次充电没有采到采样点（充电 10 秒以上才有），换「7天充电量」看历史",
                                    color = TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                        } else {
                            DailyBarChart(
                                bars = dailyBars,
                                unit = dailyUnit,
                                accent = AccentMint,
                                height = 160.dp,
                                caption = dailyCaption
                            )
                        }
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
                            value = todayStat?.let { "${it.drainedPercent}%" }
                                ?: rate?.let { "%.0f%%".format(it * 24.0) } ?: "--",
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
                // 默认只铺当天的记录，更早的收进一个可展开的卡片
                val todayRecords = records.filter { it.chargeEndTime >= todayStart }
                val olderRecords = records.filter { it.chargeEndTime < todayStart }
                var showOlderRecords by remember { mutableStateOf(false) }
                val listMah = calibratedFullMah ?: (device?.capacityMah ?: 0).toDouble()
                val onDeleteRecord: (BatteryRecord) -> Unit = { rec ->
                    scope.launch {
                        dao.deleteSamples(rec.id)
                        dao.deleteRecord(rec)
                    }
                }
                todayRecords.forEach { record ->
                    RecordListItem(
                        record = record,
                        effectiveMah = listMah,
                        calibratedFullMah = calibratedFullMah,
                        onOpenCurve = { curveRecordId = record.id },
                        onDelete = { onDeleteRecord(record) }
                    )
                }
                if (olderRecords.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { showOlderRecords = !showOlderRecords }
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "更早的记录",
                                color = GlassText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${olderRecords.size} 条 · " + if (showOlderRecords) "收起 ⌃" else "展开 ⌄",
                                color = AccentCyan,
                                fontSize = 11.sp
                            )
                        }
                    }
                    if (showOlderRecords) {
                        olderRecords.forEach { record ->
                            RecordListItem(
                                record = record,
                                effectiveMah = listMah,
                                calibratedFullMah = calibratedFullMah,
                                onOpenCurve = { curveRecordId = record.id },
                                onDelete = { onDeleteRecord(record) }
                            )
                        }
                    }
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
                        text = if (session != null) "结束充电" else "开始充电",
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

            // 功能层：悬浮玻璃顶栏（返回 / 设备名 / 删除）
            GlassTopBar(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 8.dp, start = 12.dp, end = 12.dp)
            ) {
                GlassIconAction(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    onClick = onBack,
                    tint = AccentCyan
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = device?.name ?: "设备详情",
                    color = GlassText,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                GlassTextAction(
                    text = "删除",
                    onClick = { showDeleteConfirm = true },
                    color = WarnRed
                )
            }
        }
    }

    if (showEditParams) {
        val dev = device
        if (dev != null) {
            DeviceEditDialog(
                device = dev,
                onDismiss = { showEditParams = false },
                onIconDeleted = { file -> scope.launch { dao.clearIconFile(file) } },
                onSave = { name, capacity, iconKey, iconFile ->
                    scope.launch {
                        dao.updateDevice(
                            dev.copy(
                                name = name,
                                capacityMah = capacity,
                                iconKey = iconKey,
                                iconFile = iconFile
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
    effectiveMah: Double,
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
                val watts = chargeWatts(record, effectiveMah)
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
                        MinuteCurveChart(points = powerPoints, unit = "W", height = 160.dp)
                    } else {
                        Text("功率采样点不足 2 个，充电 10 秒以上就会开始画线", color = TextSecondary, fontSize = 11.sp)
                    }
                }
                1 -> {
                    Text("电流 / 时间（A）", color = GlassText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    if (currentPoints.size >= 2) {
                        MinuteCurveChart(points = currentPoints, unit = "A", accent = SysTeal, height = 160.dp, valueStep = 1f)
                    } else {
                        Text("没有采到电流数据（部分机型不上报实时电流）", color = TextSecondary, fontSize = 11.sp)
                    }
                }
                else -> {
                    Text("温度 / 时间（℃）", color = GlassText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    if (tempPoints.size >= 2) {
                        MinuteCurveChart(points = tempPoints, unit = "℃", accent = SysOrange, height = 160.dp)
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
    // 计算过程默认折叠，点标题右侧展开
    var expanded by remember { mutableStateOf(false) }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 2.dp)
        ) {
            Text(
                "容量标定",
                color = GlassText,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (expanded) "收起计算过程" else "展开计算过程",
                color = AccentCyan,
                fontSize = 11.sp
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = if (expanded) "⌃" else "⌄",
                color = AccentCyan,
                fontSize = 12.sp
            )
        }
        Spacer(Modifier.height(8.dp))

        if (!checked) {
            Text("正在读取电量计…", color = TextSecondary, fontSize = 11.sp)
            return@GlassCard
        }

        val nominal = dev?.capacityMah ?: 0
        val instant = CapacityCalibration.instantFullMah(battery.chargeCounterUAh, battery.percent)
        val gauge = calib?.gaugeFullMah ?: instant?.takeIf { it > 500.0 }
        val integrated = calib?.integratedFullMah
        val integratedCorrected = calib?.integratedCorrectedFullMah
        val bias = calib?.currentBias()
        // 综合容量：标定融合结果；没有历史瞬间也能按「实时电量计 + 标称容量」给出
        val fused = calib?.fusedFullMah ?: gauge?.let { g ->
            if (nominal > 0) g * 0.85 + nominal * 0.15 else g
        } ?: if (nominal > 0) nominal.toDouble() else null
        // 健康度 = 综合容量 ÷ 标称容量（自动推算，不再手填）
        val health = if (nominal > 0 && fused != null) {
            Math.round(fused / nominal * 100).toInt().coerceIn(1, 150)
        } else null

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Metric(
                label = "综合容量",
                value = fused?.let { "%.0f mAh".format(it) } ?: "--",
                modifier = Modifier.weight(1.15f),
                accent = AccentMint
            )
            Metric(
                label = "预测健康度",
                value = when {
                    health != null -> "$health%"
                    nominal <= 0 -> "需填标称"
                    else -> "--"
                },
                modifier = Modifier.weight(1f),
                accent = AccentMint
            )
            Metric(
                label = "标称容量",
                value = if (nominal > 0) "$nominal mAh" else "--",
                modifier = Modifier.weight(1.15f)
            )
        }

        // 一行结论：不展开也能看懂当前口径与主要偏差
        Spacer(Modifier.height(8.dp))
        val headline = when {
            fused == null -> "还没有可用的容量数据：先填标称容量，或完整充一次电（涨 5% 以上）。"
            bias != null && bias < 0 ->
                "综合容量按电量计为主融合（电流读数系统性偏小约 %.0f%%）".format(-bias * 100)
            bias != null -> "综合容量按电量计为主融合（电流读数系统性偏大 %.0f%%）".format(bias * 100)
            gauge != null -> "综合容量以电量计口径为主，电流积分做交叉校验"
            else -> "本机读不到电量计，综合容量按电流积分与标称容量融合"
        }
        Text(
            text = headline,
            color = if (fused == null) WarnOrange else if (bias != null) WarnOrange else TextSecondary,
            fontSize = 10.sp
        )

        if (expanded) {
            Spacer(Modifier.height(8.dp))

            val weights = ArrayList<String>()
            calib?.let { c ->
                if (c.gaugeWeight > 0.005) weights.add("电量计 %.0f%%".format(c.gaugeWeight * 100))
                if (c.integratedWeight > 0.005) weights.add("电流积分 %.0f%%".format(c.integratedWeight * 100))
                if (c.nominalWeight > 0.005) weights.add("标称容量 %.0f%%".format(c.nominalWeight * 100))
            }
            if (weights.isNotEmpty()) {
                Text("数据源权重：" + weights.joinToString(" · "), color = TextSecondary, fontSize = 10.sp)
                Spacer(Modifier.height(4.dp))
            }

            val detailText = buildString {
                if (gauge != null) append("电量计口径 %.0f mAh".format(gauge))
                if (integrated != null) {
                    if (isNotEmpty()) append(" · ")
                    append("积分口径 %.0f mAh".format(integrated))
                }
                if (integratedCorrected != null && bias != null && integrated != null) {
                    append("（按电流偏差校正后 %.0f mAh）".format(integratedCorrected))
                }
                if (nominal > 0) {
                    if (isNotEmpty()) append("\n")
                    append("标称容量：%d mAh（作为先验参与融合）".format(nominal))
                }
                calib?.let { c ->
                    if (c.count > 0 || c.segmentsTotal > 0) {
                        if (isNotEmpty()) append("\n")
                        append("历史对账：%d 次会话 / %d 个连续片段 / %d 个采样点".format(c.count, c.segmentsTotal, c.samplesTotal))
                        c.spreadPercent?.let { append("，离散度 %.1f%%".format(it)) }
                    }
                }
                if (health != null) {
                    if (isNotEmpty()) append("\n")
                    append("预测健康度：%.0f mAh ÷ %d mAh = %d%%".format(fused ?: 0.0, nominal, health))
                }
            }
            if (detailText.isNotEmpty()) {
                Text(detailText, color = TextSecondary, fontSize = 10.sp)
                Spacer(Modifier.height(4.dp))
            }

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

            if (gauge != null) {
                val roughGap = if (integrated != null && gauge > 0) integrated / gauge - 1.0 else null
                Text(
                    text = when {
                        bias != null && bias < 0 ->
                            "历史积分比电量计低约 %.0f%%，本机电流读数系统性偏小；容量以电量计为主，功率也跟着偏小。"
                                .format(-bias * 100)
                        bias != null ->
                            "历史积分比电量计高约 %.0f%%，容量仍以电量计为主。".format(bias * 100)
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
            } else if (fused != null) {
                Text(
                    text = when {
                        calib != null && !calib.historyHadCounter ->
                            "刚装上这一版：之前的会话没有记录电量计读数，当前也读不到 CHARGE_COUNTER，" +
                                "先按校正后的电流积分与标称容量估算。"
                        else -> "本机不提供电量计读数（CHARGE_COUNTER 为空），无法做绝对标定；已改用电流积分与标称容量融合估算。"
                    },
                    color = WarnOrange,
                    fontSize = 10.sp
                )
            }

            if (nominal <= 0) {
                Spacer(Modifier.height(4.dp))
                Text("还没填标称容量，填上后才能推算健康度。", color = WarnOrange, fontSize = 10.sp)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "充电统计里的「充入 mAh」与耗电记录里的「耗电 mAh」都按综合容量折算；修改标称容量后会立即重新融合。",
                color = TextSecondary,
                fontSize = 10.sp
            )
        }
    }
}

/** 趋势统计右上角的小分段按钮（三段：上次充电 / 7天充电量 / 日功率） */
@Composable
private fun TrendChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val mono = LocalMono.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) mono.accent.copy(alpha = 0.18f) else mono.surfaceElevated)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp)
    ) {
        Text(
            text = text,
            color = if (selected) mono.accent else mono.secondary,
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

/** 一条充电记录：卡片 + 充入 mAh 回退口径，列表和折叠区共用 */
@Composable
private fun RecordListItem(
    record: BatteryRecord,
    effectiveMah: Double,
    calibratedFullMah: Double?,
    onOpenCurve: () -> Unit,
    onDelete: () -> Unit
) {
    Spacer(Modifier.height(10.dp))
    val fallbackMah = calibratedFullMah
        ?.let { it * (record.afterBattery - record.beforeBattery) / 100.0 }
        ?.takeIf { it > 0.5 }
    RecordRow(
        record = record,
        effectiveMah = effectiveMah,
        chargedMah = record.chargedMah.takeIf { it > 0.5 } ?: fallbackMah,
        onOpenCurve = onOpenCurve,
        onDelete = onDelete
    )
}
