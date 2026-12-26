package com.battery.tracker.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.battery.tracker.data.BatteryDao
import com.battery.tracker.data.BatteryRecord
import com.battery.tracker.data.Device
import com.battery.tracker.data.DischargeRecord
import com.battery.tracker.util.CHARGE_CYCLE_RESET_PERCENT
import com.battery.tracker.util.CapacityCalibration
import com.battery.tracker.util.CapacityStats
import com.battery.tracker.util.DeviceBattery
import com.battery.tracker.util.ScreenState
import com.battery.tracker.util.TodayDischarge
import com.battery.tracker.util.analyze
import com.battery.tracker.util.avgChargeWatts
import com.battery.tracker.util.batteryWh
import com.battery.tracker.util.chargeWatts
import com.battery.tracker.util.computeTodayDischarge
import com.battery.tracker.util.formatAgo
import com.battery.tracker.util.formatClock
import com.battery.tracker.util.formatHours
import com.battery.tracker.util.formatTime
import com.battery.tracker.util.formatWatts
import com.battery.tracker.util.hoursUntil
import com.battery.tracker.util.predictNextChargeTime
import com.battery.tracker.util.rememberClockTicker
import com.battery.tracker.util.rememberDeviceBattery
import com.battery.tracker.util.startOfToday
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 预计可用 / 下次充电算到 0%，和首页、详情页保持一致 */
private const val RECORD_TARGET = 0

private val RECORD_TABS = listOf("概览", "充电", "耗电", "趋势", "标定")

/**
 * 记录页：一个设备的「电池档案」。
 *
 * 顶部是设备横向胶囊（本机 / 手表 / 其他），下面是五段：概览 · 充电 · 耗电 · 趋势 · 标定。
 * 内容层全部做实心卡片，玻璃只用在悬浮顶栏与底部「充电 / 记录」标签栏。
 * 非本机设备没有实时读数，所有推算值都明确标注「回推」口径，不伪装成实测。
 */
@Composable
fun RecordsScreen(dao: BatteryDao, onNavigate: (Page) -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val battery = rememberDeviceBattery()
    val now = rememberClockTicker(10_000L)

    val devices by dao.allDevices().collectAsState(initial = emptyList())
    var selectedId by remember { mutableLongStateOf(0L) }
    // 默认选本机；没有本机（或本机被删）时落到第一台
    LaunchedEffect(devices) {
        if (devices.isEmpty()) return@LaunchedEffect
        val stillThere = devices.any { it.id == selectedId }
        if (!stillThere) {
            selectedId = devices.firstOrNull { it.type == "phone" }?.id ?: devices.first().id
        }
    }
    val device: Device? = devices.firstOrNull { it.id == selectedId }
    val deviceId = selectedId

    var tab by remember { mutableIntStateOf(0) }
    val reduceMotion = LocalReduceMotion.current

    if (devices.isEmpty()) {
        LiquidBackground {
            Box(Modifier.fillMaxSize()) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("还没有可查看的设备", color = GlassText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "先在首页顶栏点「添加设备」，本机会自动开始记录",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                }
                GlassTopBar(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(top = 8.dp, start = 12.dp, end = 12.dp)
                ) {
                    Text("记录", color = GlassText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                }
                GlassTabBar(
                    selected = 1,
                    onSelect = { if (it == 0) onNavigate(Page.Home) },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
                )
            }
        }
        return
    }

    val records by dao.recordsOf(deviceId).collectAsState(initial = emptyList())
    val session by dao.activeSessionFlow(deviceId).collectAsState(initial = null)
    val dischargeRecords by dao.dischargeRecordsOf(deviceId).collectAsState(initial = emptyList())
    val screenSupported = remember { ScreenState.isSupported(context) }
    val isPhone = device?.type == "phone"

    val summary = analyze(records)
    val rate = summary.avgPercentPerHour
    val allRecords = if (session != null) records + listOf(session!!) else records
    val latestRecord = records.maxByOrNull { it.chargeEndTime }
    val charging = isPhone && battery.charging

    // 当前电量：手机读实时值；其他设备用「上次拔电电量 − 之后消耗」回推，并标注回推
    val currentPercent: Int? = when {
        isPhone && battery.available -> battery.percent
        isPhone.not() -> latestRecord?.let {
            com.battery.tracker.util.estimatedPercentSince(
                anchorPercent = it.afterBattery,
                anchorTs = it.chargeEndTime,
                recentRate = summary.lastCycle?.percentPerHour,
                avgRate = rate,
                now = now
            )
        }
        else -> null
    }

    // ---- 今日耗电统计：和详情页同一套口径（上次充电 ≥79% 拔电起算）----
    var todayStat by remember(deviceId) { mutableStateOf<TodayDischarge?>(null) }
    val todayRefreshKey = now / 20_000L
    LaunchedEffect(deviceId, records, session, dischargeRecords, todayRefreshKey, battery.percent) {
        val nowMs = System.currentTimeMillis()
        val dayStart = startOfToday(nowMs)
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
        val winStart = cycleStart ?: dayStart
        val (chargeSamples, dischargeSamples) = withContext(Dispatchers.IO) {
            dao.chargeSamplesBetween(deviceId, winStart, nowMs) to
                dao.dischargeSamplesBetween(deviceId, winStart, nowMs)
        }
        todayStat = computeTodayDischarge(
            now = nowMs,
            dayStart = dayStart,
            windowStart = winStart,
            chargeRecords = allRecords,
            dischargeRecords = dischargeRecords,
            chargeSamples = chargeSamples,
            dischargeSamples = dischargeSamples,
            screenSupported = screenSupported,
            currentPercent = if (isPhone && battery.available) battery.percent else null
        )
    }

    // ---- 容量标定（只有本机手机有电量计读数）----
    var calibResults by remember { mutableStateOf<List<CapacityCalibration.Result>>(emptyList()) }
    var calibChecked by remember { mutableStateOf(false) }
    LaunchedEffect(records.size, device?.id, device?.capacityMah) {
        val d = device ?: return@LaunchedEffect
        if (d.type != "phone") { calibChecked = true; return@LaunchedEffect }
        calibChecked = false
        calibResults = withContext(Dispatchers.IO) {
            records.take(8).mapNotNull { r ->
                runCatching { CapacityCalibration.analyze(dao.samplesOf(r.id)) }.getOrNull()
            }
        }
        calibChecked = true
    }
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
    val calibratedFullMah: Double? = CapacityStats.effectiveFullMah(
        device?.capacityMah ?: 0,
        instantGauge,
        if (isPhone) calib?.gaugeFullMah else null,
        if (isPhone) calib?.fusedFullMah else null
    )

    val density = LocalDensity.current
    val statusTop = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val navBottom = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val barReserve = 64.dp

    LiquidBackground {
        Box(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp)
                    .padding(
                        top = statusTop + 8.dp + barReserve + 12.dp,
                        bottom = navBottom + 10.dp + barReserve + 16.dp
                    )
            ) {
                // 设备横向胶囊
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    devices.forEach { d ->
                        TagChip(
                            text = d.name,
                            selected = d.id == deviceId,
                            onClick = {
                                if (d.id != deviceId) {
                                    selectedId = d.id
                                    tab = 0
                                }
                            }
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                GlassSegmented(
                    options = RECORD_TABS,
                    selectedIndex = tab,
                    onSelect = { tab = it }
                )
                Spacer(Modifier.height(12.dp))

                // 注意：AnimatedContent 的内容必须只有一个布局节点。
                // 之前直接把「多张卡片」的同级元素塞进去，它们会被全部摆在同一坐标上互相盖住
                // （概览卡、今日曲线被后来的卡片挡住，卡片边缘还露在外面）。
                // 现在统一收进一个 Column，由它负责纵向排列。
                AnimatedContent(
                    targetState = tab,
                    transitionSpec = {
                        if (reduceMotion) {
                            fadeIn(tween(140)) togetherWith fadeOut(tween(120))
                        } else {
                            (fadeIn(tween(220)) + slideInVertically(tween(280)) { it / 26 })
                                .togetherWith(fadeOut(tween(110)))
                        }.using(null)
                    },
                    label = "recordTab"
                ) { current ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        when (current) {
                            0 -> OverviewTab(
                            device = device,
                            battery = battery,
                            summary = summary,
                            records = allRecords,
                            rate = rate,
                            currentPercent = currentPercent,
                            charging = charging,
                            session = session,
                            latestRecord = latestRecord,
                            today = todayStat,
                            calibratedFullMah = calibratedFullMah,
                            calib = calib,
                            now = now
                        )

                        1 -> ChargeTab(
                            dao = dao,
                            device = device,
                            records = allRecords,
                            effectiveMah = calibratedFullMah ?: (device?.capacityMah ?: 0).toDouble(),
                            calib = calib,
                            now = now,
                            onOpenDetail = { onNavigate(Page.Detail(deviceId)) },
                            onManual = { onNavigate(Page.Manual(deviceId)) }
                        )

                        2 -> DischargeTab(
                            dao = dao,
                            deviceId = deviceId,
                            isPhone = isPhone,
                            battery = battery,
                            chargeRecords = allRecords,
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

                        3 -> TrendTab(
                            dao = dao,
                            records = records,
                            session = session,
                            calibratedFullMah = calibratedFullMah,
                            today = todayStat,
                            now = now
                        )

                            else -> CalibrationTab(
                                device = device,
                                battery = battery,
                                calib = calib,
                                checked = calibChecked,
                                calibratedFullMah = calibratedFullMah,
                                isPhone = isPhone
                            )
                        }
                    }
                }
            }

            // ---- 功能层①：悬浮玻璃顶栏（标题 + 当前设备 + 设置）----
            GlassTopBar(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 8.dp, start = 12.dp, end = 12.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "记录",
                        color = GlassText,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    Text(
                        text = (device?.name ?: "设备") + " · " + (if (isPhone) "实时读数" else "回推口径"),
                        color = TextSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                GlassIconAction(
                    icon = Icons.Filled.Settings,
                    contentDescription = "设置",
                    onClick = { onNavigate(Page.Settings) },
                    tint = GlassText
                )
            }

            // ---- 功能层②：底部标签栏（「记录」高亮，点「充电」回首页）----
            GlassTabBar(
                selected = 1,
                onSelect = { if (it == 0) onNavigate(Page.Home) },
                charging = session != null || charging,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
            )
        }
    }
}

// ============================ 概览 ============================

@Composable
private fun OverviewTab(
    device: Device?,
    battery: DeviceBattery,
    summary: com.battery.tracker.util.EnduranceSummary,
    records: List<BatteryRecord>,
    rate: Double?,
    currentPercent: Int?,
    charging: Boolean,
    session: BatteryRecord?,
    latestRecord: BatteryRecord?,
    today: TodayDischarge?,
    calibratedFullMah: Double?,
    calib: CapacityCalibration.Summary?,
    now: Long
) {
    val isPhone = device?.type == "phone"
    val leftHours = currentPercent?.let { hoursUntil(rate, it, RECORD_TARGET) }
    val nextCharge = if (!charging && currentPercent != null) {
        predictNextChargeTime(now, rate, currentPercent, RECORD_TARGET)
    } else null
    val health = device?.let { calib?.healthPercent(it.capacityMah) }

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        tint = if (currentPercent != null) deviceAccent(device?.id ?: 0L) else Color.Unspecified
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = device?.name ?: "设备",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val shownPercent by animateIntAsState(
                        targetValue = currentPercent ?: 0,
                        animationSpec = if (LocalReduceMotion.current) snap() else tween(durationMillis = 420),
                        label = "recPercent"
                    )
                    Text(
                        text = currentPercent?.let { "$shownPercent%" } ?: "--",
                        color = GlassText,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.8).sp
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = when {
                            charging -> "充电中"
                            session != null -> "充电中"
                            isPhone == true -> "使用中"
                            currentPercent != null -> "回推电量"
                            else -> "无读数"
                        },
                        color = if (charging || session != null) AccentMint else TextSecondary,
                        fontSize = 12.sp
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.widthIn(max = 148.dp)) {
                Text(
                    text = leftHours?.let { if (it <= 0.0) "该充电了" else "还剩 " + formatHours(it) } ?: "--",
                    color = AccentMint,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2
                )
                Text(
                    text = when {
                        charging || session != null -> "充满后开始计时"
                        nextCharge == null -> "下次充电 --"
                        else -> "下次充电 " + formatClock(nextCharge)
                    },
                    color = TextSecondary,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Metric(
                label = "上次充电",
                value = latestRecord?.let { formatClock(it.chargeEndTime) } ?: "--",
                modifier = Modifier.weight(1f)
            )
            Metric(
                label = "拔电电量",
                value = latestRecord?.let { "${it.afterBattery}%" } ?: "--",
                modifier = Modifier.weight(1f)
            )
            Metric(
                label = "平均耗电",
                value = rate?.let { "%.2f%%/h".format(it) } ?: "--",
                modifier = Modifier.weight(1f)
            )
        }

        val sinceReset = today?.sinceResetMillis ?: 0L
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Metric(
                label = "上次充电后已使用",
                value = if (sinceReset > 0) formatHours(sinceReset / 3_600_000.0) else "--",
                modifier = Modifier.weight(1.4f),
                accent = AccentCyan
            )
            Metric(
                label = "今日使用",
                value = today?.let { formatHours(it.usedMillis / 3_600_000.0) } ?: "--",
                modifier = Modifier.weight(1f)
            )
            Metric(
                label = "今日耗电",
                value = today?.let { "${it.drainedPercent}%" } ?: "--",
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = buildString {
                latestRecord?.let { append("上次拔电 ").append(formatTime(it.chargeEndTime)).append(" · ") }
                append("已使用从充到 ≥79% 后拔电那刻算起，跨天照算")
            },
            color = TextSecondary,
            fontSize = 10.sp
        )
    }

    Spacer(Modifier.height(10.dp))

    // 今日曲线
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("今日电量曲线", color = GlassText, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LegendDot(AccentCyan, "耗电")
                LegendDot(AccentMint, "充电")
            }
        }
        Spacer(Modifier.height(4.dp))
        val t = today
        if (t == null || t.points.size < 2) {
            Text("还在攒采样点，用一会儿就有曲线了", color = TextSecondary, fontSize = 11.sp)
        } else {
            DischargeDayChart(
                points = t.points,
                windowStart = t.windowStart,
                now = now,
                clockLabels = false,
                height = 170.dp
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Metric(label = "今日使用", value = formatHours(t.usedMillis / 3_600_000.0), modifier = Modifier.weight(1f))
                Metric(
                    label = "亮屏使用",
                    value = t.screenOnMillis?.let { formatHours(it / 3_600_000.0) } ?: "不可读",
                    modifier = Modifier.weight(1f)
                )
                Metric(label = "充电次数", value = "${t.chargeCount} 次", modifier = Modifier.weight(1f))
            }
        }
    }

    Spacer(Modifier.height(10.dp))

    // 近 7 天充电量
    WeeklyChargeCard(records = records, device = device, calibratedFullMah = calibratedFullMah)

    Spacer(Modifier.height(10.dp))

    // 异常 / 口径提示
    NoticeCard(
        device = device,
        today = today,
        calib = calib,
        latestRecord = latestRecord,
        now = now
    )
}

/** 近 7 天每天充入量：百分比优先（有综合容量时），否则退回 mAh */
@Composable
private fun WeeklyChargeCard(
    records: List<BatteryRecord>,
    device: Device?,
    calibratedFullMah: Double?
) {
    val mahForPower = calibratedFullMah ?: (device?.capacityMah ?: 0).toDouble()
    val dayLabelFmt = remember { SimpleDateFormat("MM-dd", Locale.CHINA) }
    val dayKeyFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.CHINA) }
    val todayStart = remember {
        Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
    val daily = remember(records, mahForPower, todayStart) {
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
        keys.map { (key, label) ->
            val mah = sums[key] ?: 0.0
            if (mahForPower > 0) label to (mah / mahForPower * 100.0).toFloat() else label to mah.toFloat()
        }
    }
    val unit = if (mahForPower > 0) "%" else "mAh"
    val total = daily.sumOf { it.second.toDouble() }
    val caption = if (mahForPower > 0) {
        "7 天合计 %.0f%% · %.1fk mAh".format(total, total / 100.0 * mahForPower / 1000.0)
    } else {
        "7 天合计 %.1fk mAh".format(total / 1000.0)
    }
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Text("近 7 天充电量", color = GlassText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(2.dp))
        Text(
            text = if (mahForPower > 0) "每天充入量占综合容量" else "每天充入量（未填容量，按 mAh 记）",
            color = TextSecondary,
            fontSize = 11.sp
        )
        Spacer(Modifier.height(6.dp))
        DailyBarChart(bars = daily, unit = unit, accent = AccentMint, height = 150.dp, caption = caption)
    }
}

/** 口径与异常提示：只列真实可判定的问题，不硬凑 */
@Composable
private fun NoticeCard(
    device: Device?,
    today: TodayDischarge?,
    calib: CapacityCalibration.Summary?,
    latestRecord: BatteryRecord?,
    now: Long
) {
    val notices = buildList {
        if (today == null) add("今日采样还在统计，稍后会补全曲线")
        if (device?.capacityMah == 0) add("没有填写标称容量：健康度、充入 mAh、功率折算都会缺一块")
        if (device?.type != "phone") {
            add("这台设备没有实时读数：电量为「上次拔电 % − 之后消耗」的回推值，锚点越旧误差越大")
        }
        if (calib != null && calib.count < 2) add("容量标定样本不足（${calib.count} 次），需要完整充放 2 次以上才准")
        if (latestRecord != null && now - latestRecord.chargeEndTime > 3L * 24 * 3_600_000L) {
            add("上次充电已经是 ${formatAgo(latestRecord.chargeEndTime, now)}，回推误差会明显变大")
        }
    }
    if (notices.isEmpty()) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text("数据齐全，没有发现异常", color = TextSecondary, fontSize = 12.sp)
        }
        return
    }
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Text("口径与提示", color = GlassText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        notices.forEach { line ->
            Row(Modifier.padding(vertical = 3.dp)) {
                Box(
                    Modifier
                        .padding(top = 6.dp)
                        .size(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(WarnOrange)
                )
                Spacer(Modifier.width(8.dp))
                Text(line, color = TextSecondary, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(6.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(color)
        )
        Spacer(Modifier.width(4.dp))
        Text(label, color = TextSecondary, fontSize = 10.sp)
    }
}

// ============================ 充电记录 ============================

@Composable
private fun ChargeTab(
    dao: BatteryDao,
    device: Device?,
    records: List<BatteryRecord>,
    effectiveMah: Double,
    calib: CapacityCalibration.Summary?,
    now: Long,
    onOpenDetail: () -> Unit,
    onManual: () -> Unit
) {
    val todayStart = remember {
        Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
    var filter by remember { mutableIntStateOf(0) } // 0 全部 1 今天 2 更早
    var curveRecord by remember { mutableStateOf<BatteryRecord?>(null) }

    val sorted = records.sortedByDescending { it.chargeEndTime }
    val shown = when (filter) {
        1 -> sorted.filter { it.chargeEndTime >= todayStart || it.chargeEndTime == 0L }
        2 -> sorted.filter { it.chargeEndTime in 1 until todayStart }
        else -> sorted
    }
    val doneCount = sorted.count { it.chargeEndTime > 0 }
    val todayCount = sorted.count { it.chargeEndTime >= todayStart && it.chargeEndTime > 0 }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TagChip(text = "全部 $doneCount", selected = filter == 0) { filter = 0 }
        TagChip(text = "今天 $todayCount", selected = filter == 1) { filter = 1 }
        TagChip(text = "更早 ${doneCount - todayCount}", selected = filter == 2) { filter = 2 }
    }
    Spacer(Modifier.height(10.dp))

    if (shown.isEmpty()) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = if (device?.type == "phone") "还没有充电记录：插上充电器会自动开始，拔掉自动结束"
                else "还没有充电记录：这台设备没有自动检测，请在设备详情页手动开始 / 结束",
                color = TextSecondary,
                fontSize = 12.sp
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton(text = "去设备页", modifier = Modifier.weight(1f), onClick = onOpenDetail)
                if (device?.type != "phone") {
                    GlassButton(text = "手动补录", modifier = Modifier.weight(1f), primary = true, onClick = onManual)
                }
            }
        }
        return
    }

    shown.forEach { record ->
        ChargeRecordCard(
            record = record,
            effectiveMah = effectiveMah,
            now = now,
            onOpenCurve = { curveRecord = record }
        )
        Spacer(Modifier.height(10.dp))
    }

    curveRecord?.let { rec ->
        ChargeCurveDialog(record = rec, dao = dao, effectiveMah = effectiveMah, onDismiss = { curveRecord = null })
    }
}

/**
 * 单条充电记录：默认一行摘要（时间区间 / 时长 / 电量变化 / 充入百分比），
 * 点开补上充入 mAh、平均功率、温度与曲线入口，不把列表做成信息墙。
 */
@Composable
private fun ChargeRecordCard(
    record: BatteryRecord,
    effectiveMah: Double,
    now: Long,
    onOpenCurve: () -> Unit
) {
    var expanded by remember(record.id) { mutableStateOf(false) }
    val ongoing = record.chargeEndTime <= 0L
    val endTs = if (ongoing) now else record.chargeEndTime
    val minutes = ((endTs - record.chargeStartTime) / 60_000.0).coerceAtLeast(0.0)
    val delta = record.afterBattery - record.beforeBattery
    val watts = chargeWatts(record, effectiveMah)

    GlassCard(modifier = Modifier.fillMaxWidth(), onClick = { expanded = !expanded }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = formatTime(record.chargeStartTime) + " → " +
                        if (ongoing) "现在" else formatTime(record.chargeEndTime),
                    color = GlassText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = buildString {
                        append("${record.beforeBattery}% → ")
                        append(if (ongoing) "${record.beforeBattery}% 起" else "${record.afterBattery}%")
                        append(" · ")
                        append(formatHours(minutes / 60.0))
                        if (ongoing) append(" · 记录中")
                    },
                    color = if (ongoing) AccentMint else TextSecondary,
                    fontSize = 11.sp
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = if (delta > 0) "+$delta%" else "--",
                    color = if (ongoing) AccentMint else AccentCyan,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (expanded) "收起" else "详情",
                    color = TextTertiary,
                    fontSize = 10.sp
                )
            }
        }

        if (expanded) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Metric(
                    label = "充入电量",
                    value = when {
                        record.chargedMah > 0.5 -> "%.0f mAh".format(record.chargedMah)
                        effectiveMah > 0 && delta > 0 -> "%.0f mAh".format(effectiveMah * delta / 100.0)
                        else -> "--"
                    },
                    modifier = Modifier.weight(1f)
                )
                Metric(
                    label = "平均功率",
                    value = formatWatts(watts),
                    modifier = Modifier.weight(1f),
                    accent = AccentCyan
                )
                Metric(
                    label = "电池温度",
                    value = when {
                        record.endTempC > 0 -> "%.1f℃".format(record.endTempC)
                        record.startTempC > 0 -> "%.1f℃".format(record.startTempC)
                        else -> "--"
                    },
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton(text = "查看功率曲线", modifier = Modifier.weight(1f), onGlass = false, onClick = onOpenCurve)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "充入 mAh 优先取电量计差值，其次按综合容量 × 电量增幅折算；功率 = 补充能量 ÷ 充电时长",
                color = TextTertiary,
                fontSize = 10.sp
            )
        }
    }
}

/** 单次充电的功率曲线弹层（采样点来自 charge_samples） */
@Composable
private fun ChargeCurveDialog(
    record: BatteryRecord,
    dao: BatteryDao,
    effectiveMah: Double,
    onDismiss: () -> Unit
) {
    val samples by dao.samplesFlow(record.id).collectAsState(initial = emptyList())
    val power = remember(samples) {
        var carry = 0f
        samples.mapNotNull { sp ->
            val v = sp.watts.toFloat()
            if (v > 0f) carry = v
            if (carry > 0f) sp.ts to carry else null
        }
    }
    val pct = remember(samples, effectiveMah) {
        val first = samples.firstOrNull() ?: return@remember emptyList<Pair<Long, Float>>()
        val base = samples.firstOrNull { it.chargeCounterUAh > 0 }?.chargeCounterUAh
        samples.mapNotNull { sp ->
            val p: Double = if (base != null && sp.chargeCounterUAh > 0 && effectiveMah > 0) {
                (sp.chargeCounterUAh - base) / 1000.0 / effectiveMah * 100.0
            } else {
                (sp.percent - first.percent).toDouble()
            }
            sp.ts to p.coerceAtLeast(0.0).toFloat()
        }
    }
    val minutes = ((if (record.chargeEndTime > 0) record.chargeEndTime else System.currentTimeMillis()) -
        record.chargeStartTime) / 60_000.0

    Dialog(onDismissRequest = onDismiss) {
        GlassCard(
            modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp),
            corner = 26.dp,
            contentPadding = 20.dp,
            solid = true
        ) {
            Text("单次充电曲线", color = GlassText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                text = formatTime(record.chargeStartTime) + " 起 · 用时 %.0f 分钟".format(minutes),
                color = TextSecondary,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(12.dp))
            MinuteCurveChart(
                points = power,
                unit = "W",
                accent = AccentCyan,
                height = 150.dp,
                valueStep = 10f,
                xStepMin = 5,
                endAtLast = true,
                caption = "累计充入 %.0f%% · 峰值 %.0f W".format(
                    pct.lastOrNull()?.second ?: 0f,
                    power.maxOfOrNull { it.second } ?: 0f
                )
            )
            Spacer(Modifier.height(12.dp))
            GlassButton(text = "关闭", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
        }
    }
}

// ============================ 耗电统计 ============================

@Composable
private fun DischargeTab(
    dao: BatteryDao,
    deviceId: Long,
    isPhone: Boolean?,
    battery: DeviceBattery,
    chargeRecords: List<BatteryRecord>,
    dischargeRecords: List<DischargeRecord>,
    now: Long,
    today: TodayDischarge?,
    screenSupported: Boolean,
    onDelete: (DischargeRecord) -> Unit
) {
    if (isPhone != true) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text("这台设备没有实时读数", color = GlassText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                "耗电曲线靠本机每秒电量采样，手表、充电宝等设备读不到，因此这里只给回推结论（概览页的已使用 / 耗电速率），不伪造曲线。",
                color = TextSecondary,
                fontSize = 12.sp
            )
        }
        return
    }
    DischargeStatsPane(
        dao = dao,
        deviceId = deviceId,
        battery = battery,
        chargeRecords = chargeRecords,
        dischargeRecords = dischargeRecords,
        now = now,
        today = today,
        screenSupported = screenSupported,
        onDelete = onDelete
    )
}

// ============================ 趋势 ============================

@Composable
private fun TrendTab(
    dao: BatteryDao,
    records: List<BatteryRecord>,
    session: BatteryRecord?,
    calibratedFullMah: Double?,
    today: TodayDischarge?,
    now: Long
) {
    var sub by remember { mutableIntStateOf(0) }
    val trendRecord = session ?: records.maxByOrNull { it.chargeEndTime }
    val samples by dao.samplesFlow(trendRecord?.id ?: 0L).collectAsState(initial = emptyList())
    val power = remember(samples) {
        var carry = 0f
        samples.mapNotNull { sp ->
            val v = sp.watts.toFloat()
            if (v > 0f) carry = v
            if (carry > 0f) sp.ts to carry else null
        }
    }
    val minutes = trendRecord?.let {
        val end = if (it.chargeEndTime > 0) it.chargeEndTime else now
        ((end - it.chargeStartTime) / 60_000.0).coerceAtLeast(0.0)
    } ?: 0.0
    val peak = power.maxOfOrNull { it.second } ?: 0f

    GlassSegmented(
        options = listOf("上次充电", "近 7 天"),
        selectedIndex = sub,
        onSelect = { sub = it }
    )
    Spacer(Modifier.height(10.dp))

    if (sub == 0) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = if (session != null) "正在充电 · 功率曲线实时增长" else "上次充电功率曲线",
                color = GlassText,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = trendRecord?.let {
                    if (it.chargeEndTime > 0) {
                        "${formatTime(it.chargeStartTime)} → ${formatTime(it.chargeEndTime)} · 用时 %.0f 分钟".format(minutes)
                    } else {
                        "${formatTime(it.chargeStartTime)} → 现在 · 已充 %.0f 分钟".format(minutes)
                    }
                } ?: "还没有充电记录",
                color = TextSecondary,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(8.dp))
            if (power.size >= 2) {
                MinuteCurveChart(
                    points = power,
                    unit = "W",
                    accent = AccentCyan,
                    height = 170.dp,
                    valueStep = 10f,
                    xStepMin = 5,
                    endAtLast = true,
                    caption = if (session != null) "实时峰值 %.0f W".format(peak)
                    else "峰值 %.0f W · 平均 %.0f W".format(peak, power.map { it.second }.average())
                )
            } else {
                Text(
                    text = if (session != null) "刚插上，采到 10 秒左右开始画线"
                    else "这次充电没有采到采样点（充电 10 秒以上才有）",
                    color = TextSecondary,
                    fontSize = 11.sp
                )
            }
        }
    } else {
        WeeklyChargeCard(records = records, device = null, calibratedFullMah = calibratedFullMah)
        Spacer(Modifier.height(10.dp))
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text("今日耗电", color = GlassText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Metric(
                    label = "今日使用",
                    value = today?.let { formatHours(it.usedMillis / 3_600_000.0) } ?: "--",
                    modifier = Modifier.weight(1f)
                )
                Metric(
                    label = "今日耗电",
                    value = today?.let { "${it.drainedPercent}%" } ?: "--",
                    modifier = Modifier.weight(1f)
                )
                Metric(
                    label = "充电次数",
                    value = today?.let { "${it.chargeCount} 次" } ?: "--",
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

// ============================ 容量标定 ============================

@Composable
private fun CalibrationTab(
    device: Device?,
    battery: DeviceBattery,
    calib: CapacityCalibration.Summary?,
    checked: Boolean,
    calibratedFullMah: Double?,
    isPhone: Boolean?
) {
    if (isPhone != true) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text("容量标定只对本机手机开放", color = GlassText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                "标定需要系统的电量计（CHARGE_COUNTER）与电流读数，手表等设备不提供；这里只保留标称容量 ${device?.capacityMah ?: 0} mAh 作为估算依据。",
                color = TextSecondary,
                fontSize = 12.sp
            )
        }
        return
    }
    val c = calib
    val health = device?.let { c?.healthPercent(it.capacityMah) }
    val nominal = device?.capacityMah ?: 0

    GlassCard(modifier = Modifier.fillMaxWidth(), tint = AccentCyan) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("综合满电容量", color = TextSecondary, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = calibratedFullMah?.let { "%.0f mAh".format(it) } ?: "--",
                    color = GlassText,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("预测健康度", color = TextSecondary, fontSize = 11.sp)
                Text(
                    text = health?.let { "$it%" } ?: "--",
                    color = if (health != null && health < 85) WarnOrange else AccentMint,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (!checked) "正在对账历史采样…"
            else "健康度 = 综合容量 ÷ 标称容量；标称 %d mAh".format(nominal),
            color = TextSecondary,
            fontSize = 10.sp
        )
    }

    Spacer(Modifier.height(10.dp))
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Text("三路数据源", color = GlassText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Metric(
                label = "电量计口径",
                value = c?.gaugeFullMah?.let { "%.0f mAh".format(it) } ?: "--",
                modifier = Modifier.weight(1f)
            )
            Metric(
                label = "电流积分口径",
                value = (c?.integratedCorrectedFullMah ?: c?.integratedFullMah)?.let { "%.0f mAh".format(it) } ?: "--",
                modifier = Modifier.weight(1f),
                accent = AccentCyan
            )
            Metric(
                label = "标称容量",
                value = if (nominal > 0) "$nominal mAh" else "未填写",
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (c == null || c.count == 0) {
                "还没有可用于标定的完整充电：需要一次从低电量充到 80% 以上的会话"
            } else {
                "融合权重 电量计 %.0f%% · 积分 %.0f%% · 标称 %.0f%% · 参与标定 ${c.count} 次"
                    .format(c.gaugeWeight * 100, c.integratedWeight * 100, c.nominalWeight * 100)
            },
            color = TextSecondary,
            fontSize = 10.sp
        )
    }

    Spacer(Modifier.height(10.dp))
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Text("判定与限制", color = GlassText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        val bias = c?.currentBias()
        val lines = buildList {
            add("电量计口径：取 c/p 比值的中位数 → 10% 带内过滤 → 截尾平均，去掉百分比取整抖动")
            add("电流积分口径：电量增幅 × 容量 ÷ 电流对时间的积分，再按偏差校正")
            if (bias != null) add("电流读数系统性偏离 %.0f%%，已按该偏差校正积分口径".format(bias * 100))
            else add("电流读数偏差在 ±5% 内，积分口径不需要校正")
            c?.spreadPercent?.let { add("积分口径离散度 %.1f%%，越小越稳".format(it)) }
            if (c != null && !c.historyHadCounter) {
                add("历史采样是 v1.27 之前的老数据，没有电量计读数，只参与积分口径")
            }
            add("本机电量计读数每秒刷新，融合值按 100 mAh 分桶更新，避免界面抖动")
        }
        lines.forEach { line ->
            Row(Modifier.padding(vertical = 3.dp)) {
                Box(
                    Modifier
                        .padding(top = 6.dp)
                        .size(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(AccentCyan.copy(alpha = 0.6f))
                )
                Spacer(Modifier.width(8.dp))
                Text(line, color = TextSecondary, fontSize = 11.sp)
            }
        }
    }
}
