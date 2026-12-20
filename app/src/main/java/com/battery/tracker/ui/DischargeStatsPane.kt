package com.battery.tracker.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.battery.tracker.data.BatteryDao
import com.battery.tracker.data.BatteryRecord
import com.battery.tracker.data.DischargeRecord
import com.battery.tracker.util.DeviceBattery
import com.battery.tracker.util.ScreenState
import com.battery.tracker.util.CHARGE_CYCLE_RESET_PERCENT
import com.battery.tracker.util.TodayDischarge
import com.battery.tracker.util.computeTodayDischarge
import com.battery.tracker.util.formatClock
import com.battery.tracker.util.formatHours
import com.battery.tracker.util.formatTime
import com.battery.tracker.util.splitHoursMinutes
import com.battery.tracker.util.startOfToday
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 设备详情页「耗电统计」页签（本机手机专用）：
 * 今日 24 小时耗电曲线（充电 / 放电） + 今天已使用 / 亮屏使用 / 单日耗电 / 充电次数 + 耗电记录列表。
 */
@Composable
fun DischargeStatsPane(
    dao: BatteryDao,
    deviceId: Long,
    battery: DeviceBattery,
    chargeRecords: List<BatteryRecord>,
    dischargeRecords: List<DischargeRecord>,
    now: Long,
    /** 今日统计由上层统一算好（趋势统计也要用同一个数字，避免两处口径打架） */
    today: TodayDischarge?,
    screenSupported: Boolean,
    onDelete: (DischargeRecord) -> Unit
) {
    val t = today
    if (t == null) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text("正在统计今天的耗电…", color = TextSecondary, fontSize = 12.sp)
        }
    } else {
        TodayDischargeCard(today = t, now = now, screenSupported = screenSupported)
    }

    Spacer(Modifier.height(12.dp))
    Text(
        text = "耗电记录",
        color = TextSecondary,
        fontSize = 12.sp,
        modifier = Modifier.padding(start = 4.dp)
    )
    Spacer(Modifier.height(6.dp))

    if (dischargeRecords.isEmpty()) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                "还没有耗电记录。拔掉充电器（或结束充电）后会自动静默开始记录，插上电自动收尾。",
                color = TextSecondary,
                fontSize = 12.sp
            )
        }
    } else {
        dischargeRecords.forEach { record ->
            DischargeRecordRow(
                record = record,
                now = now,
                screenSupported = screenSupported,
                onDelete = { onDelete(record) }
            )
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun TodayDischargeCard(today: TodayDischarge, now: Long, screenSupported: Boolean) {
    val sinceReset = today.windowStart > 0 && today.windowStart != today.dayStart
    val (hours, minutes) = splitHoursMinutes(if (sinceReset) today.sinceResetMillis else today.usedMillis)
    var showHelp by remember { mutableStateOf(false) }
    // 气泡 5 秒后自己消失
    LaunchedEffect(showHelp) {
        if (showHelp) {
            kotlinx.coroutines.delay(5_000L)
            showHelp = false
        }
    }
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Box {
            Column {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (sinceReset) "上次充电后已使用" else "今天已使用",
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                            Spacer(Modifier.size(5.dp))
                            Box(
                                modifier = Modifier
                                    .size(15.dp)
                                    .clip(CircleShape)
                                    .border(BorderStroke(1.dp, TextTertiary), CircleShape)
                                    .clickable { showHelp = !showHelp },
                                contentAlignment = Alignment.Center
                            ) {
                                Text("?", color = TextSecondary, fontSize = 9.sp, lineHeight = 9.sp)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Row {
                            Text(
                                "$hours",
                                style = TitleStyle.copy(fontSize = 30.sp, lineHeight = 34.sp),
                                modifier = Modifier.alignByBaseline()
                            )
                            Text(
                                " 时 ",
                                color = TextSecondary,
                                fontSize = 13.sp,
                                modifier = Modifier.alignByBaseline()
                            )
                            Text(
                                "$minutes",
                                style = TitleStyle.copy(fontSize = 30.sp, lineHeight = 34.sp),
                                modifier = Modifier.alignByBaseline()
                            )
                            Text(
                                " 分",
                                color = TextSecondary,
                                fontSize = 13.sp,
                                modifier = Modifier.alignByBaseline()
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        LegendDot(AccentCyan)
                        Spacer(Modifier.size(5.dp))
                        Text("耗电", color = TextSecondary, fontSize = 12.sp)
                        Spacer(Modifier.size(14.dp))
                        LegendDot(AccentMint)
                        Spacer(Modifier.size(5.dp))
                        Text("充电", color = TextSecondary, fontSize = 12.sp)
                    }
                }

                Spacer(Modifier.height(12.dp))

                if (today.points.size >= 2) {
                    DischargeDayChart(
                        points = today.points,
                        windowStart = today.windowStart,
                        now = now,
                        clockLabels = !sinceReset
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(120.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("这段时间的数据还太少，用一会儿就会画出曲线", color = TextSecondary, fontSize = 12.sp)
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    today.screenOnMillis?.let { sm ->
                        Metric(
                            label = "亮屏使用",
                            value = formatFriendlyDuration(sm),
                            modifier = Modifier.weight(1.25f),
                            accent = AccentMint
                        )
                    }
                    Metric(
                        label = "单日耗电",
                        value = "${today.drainedPercent}%",
                        modifier = Modifier.weight(1f)
                    )
                    Metric(
                        label = "充电次数",
                        value = "${today.chargeCount} 次",
                        modifier = Modifier.weight(1f),
                        accent = AccentCyan
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = (
                        if (sinceReset) {
                            "大数字是距上次充电到达 ≥${CHARGE_CYCLE_RESET_PERCENT}% 的时刻（${formatClock(today.windowStart)}）到现在的使用时长，跨天也算；曲线从该时刻重新算起，蓝线耗电、绿线充电；" +
                                "中间的点线表示那段没有采样（App 被系统省电清退时会这样）。"
                        } else {
                            "曲线取自今天 00:00 至现在的采样：蓝线耗电、绿线充电；充电到达 ≥${CHARGE_CYCLE_RESET_PERCENT}% 才会开启新的一轮曲线。"
                        } +
                            "单日耗电是今天各段使用的电量降幅之和。" +
                            (if (screenSupported) "亮屏使用按「亮屏且已解锁」累计。"
                            else "本机识别不到亮屏 / 解锁状态，不显示亮屏使用。")
                        ),
                    color = TextSecondary,
                    fontSize = 10.sp
                )
            }

            // 悬浮气泡：点问号出现，5 秒后自动收起，也可以再点一下关掉
            HelpBubble(visible = showHelp, onClick = { showHelp = false })
        }
    }
}

@Composable
private fun HelpBubble(visible: Boolean, onClick: () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(140)),
        exit = fadeOut(animationSpec = tween(180)),
        modifier = Modifier.padding(start = 2.dp, top = 26.dp)
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 250.dp)
                .shadow(14.dp, RoundedCornerShape(14.dp))
                .clip(RoundedCornerShape(14.dp))
                .background(AppleSurfaceElevated)
                .border(BorderStroke(0.8.dp, AppleSeparator), RoundedCornerShape(14.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 13.dp, vertical = 10.dp)
        ) {
            Text(
                text = "距上次充电到达 ≥${CHARGE_CYCLE_RESET_PERCENT}% 电量的时刻，到现在的使用时长（跨天也算）。",
                color = GlassText,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
        }
    }
}

@Composable
private fun LegendDot(color: Color) {
    Box(
        Modifier
            .size(7.dp)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
private fun DischargeRecordRow(
    record: DischargeRecord,
    now: Long,
    screenSupported: Boolean,
    onDelete: () -> Unit
) {
    val ongoing = record.endTime == 0L
    val end = if (ongoing) now else record.endTime
    val duration = (end - record.startTime).coerceAtLeast(0L)
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = formatTime(record.startTime) + if (ongoing) "  使用中" else "  开始使用",
                    color = GlassText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "电量 ${record.startPercent}% → " +
                        (if (ongoing) "进行中" else "${record.endPercent}%") +
                        " · 用时 ${formatHours(duration / 3_600_000.0)}",
                    color = TextSecondary,
                    fontSize = 11.sp
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (record.drainedMah > 0.5) "耗电 %.0f mAh".format(record.drainedMah) else "耗电 -- mAh",
                    color = AccentCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.size(8.dp))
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
        Spacer(Modifier.height(4.dp))
        val detail = buildString {
            append(if (record.avgWatts > 0.0) "平均 %.2f W".format(record.avgWatts) else "平均 -- W")
            append(if (record.peakWatts > 0.0) " · 峰值 %.1f W".format(record.peakWatts) else " · 峰值 -- W")
            if (screenSupported && record.screenOnSec > 0L) {
                append(" · 亮屏 ${formatHours(record.screenOnSec / 3600.0)}")
            }
        }
        Text(detail, color = TextSecondary, fontSize = 10.sp)
    }
}

/** 0 分钟也直说，不用「--」 */
private fun formatFriendlyDuration(millis: Long): String {
    val totalMin = (millis.coerceAtLeast(0L) / 60_000L).toInt()
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h > 0) "${h} 小时 ${m} 分" else "${m} 分钟"
}