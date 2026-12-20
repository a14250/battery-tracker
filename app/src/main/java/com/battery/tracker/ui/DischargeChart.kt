package com.battery.tracker.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.battery.tracker.util.DayPoint

/**
 * 今日耗电曲线（电量日内走势）：
 * - 横轴固定为完整的一天 00:00 → 24:00，底部每 6 小时一个刻度，数据画到此刻为止；
 * - 纵轴在右侧，0% / 25% / 50% / 75% / 100% 虚线网格；
 * - 蓝线是耗电（向下），绿线是充电（向上），各自带渐变面积；
 * - 曲线用单调三次样条平滑（不会过冲、不越界），不再是一格一格的电量锯齿；
 * - 每次会话单独成段，采样中断超过阈值就断开，不把两段硬连起来；
 * - 最末一个点画一个空心圆环标记。
 */
@Composable
fun DischargeDayChart(
    points: List<DayPoint>,
    windowStart: Long,
    now: Long,
    modifier: Modifier = Modifier,
    /** 从今天 00:00 起画（时钟刻度）；false 时按「距上次充电多少小时」画（0h、2h…） */
    clockLabels: Boolean = false,
    height: Dp = 210.dp
) {
    val mono = LocalMono.current
    val dischargeColor = mono.accent
    val chargeColor = mono.positive
    val gridColor = mono.separator
    val vGridColor = mono.glow.copy(alpha = 0.06f)
    val labelColor = mono.secondary
    val surface = mono.surface
    val measurer = rememberTextMeasurer()
    val axisStyle = TextStyle(color = labelColor, fontSize = 9.sp)

    Canvas(modifier.fillMaxWidth().height(height)) {
        val span = if (clockLabels) 24L * 3_600_000L else (now - windowStart).coerceAtLeast(3_600_000L)
        val hours = span / 3_600_000.0

        val labels = listOf("100%", "75%", "50%", "25%", "0%")
        val layouts = labels.map { measurer.measure(AnnotatedString(it), axisStyle) }
        val labelW = layouts.maxOf { it.size.width }.toFloat()
        val padRight = labelW + 12.dp.toPx()
        val padLeft = 2.dp.toPx()
        val padTop = 8.dp.toPx()
        val padBottom = 24.dp.toPx()
        val plotW = (size.width - padLeft - padRight).coerceAtLeast(1f)
        val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)
        val plotRight = padLeft + plotW

        fun xOf(ts: Long): Float =
            padLeft + plotW * ((ts - windowStart).toDouble() / span.toDouble()).toFloat().coerceIn(0f, 1f)

        fun yOf(pct: Int): Float =
            padTop + plotH * (1f - pct.coerceIn(0, 100) / 100f)

        // 横向虚线网格 + 右侧刻度
        val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx()), 0f)
        for (i in 0..4) {
            val pct = 100 - i * 25
            val y = yOf(pct)
            drawLine(
                color = gridColor,
                start = Offset(padLeft, y),
                end = Offset(plotRight, y),
                strokeWidth = 1f,
                pathEffect = dash
            )
            val l = layouts[i]
            drawText(
                textLayoutResult = l,
                topLeft = Offset(size.width - l.size.width.toFloat(), y - l.size.height / 2f)
            )
        }

        // 竖向网格：整天按 6 小时一条，回溯窗口按 2 小时一条（太密就放宽）
        val stepH = when {
            clockLabels -> 6.0
            hours <= 12 -> 2.0
            hours <= 24 -> 4.0
            else -> 6.0
        }
        var hh = stepH
        while (hh < hours) {
            val x = xOf(windowStart + (hh * 3_600_000).toLong())
            drawLine(
                color = vGridColor,
                start = Offset(x, padTop),
                end = Offset(x, padTop + plotH),
                strokeWidth = 1f
            )
            hh += stepH
        }

        // 按「充电 / 耗电 + 会话」分组：不同会话不连线；组内间隔过大断开
        val maxGapCharge = 5 * 60_000L
        val maxGapDischarge = 45 * 60_000L
        val runs = ArrayList<Pair<Boolean, List<DayPoint>>>()
        points.groupBy { it.charging to it.sessionId }.values.forEach { group ->
            val charging = group.first().charging
            val limit = if (charging) maxGapCharge else maxGapDischarge
            val sorted = group.sortedBy { it.ts }
            val cur = ArrayList<DayPoint>()
            var prev: Long? = null
            sorted.forEach { p ->
                val last = prev
                if (last != null && p.ts - last > limit && cur.isNotEmpty()) {
                    runs.add(charging to smoothDayAnchors(cur))
                    cur.clear()
                }
                cur.add(p)
                prev = p.ts
            }
            if (cur.isNotEmpty()) runs.add(charging to smoothDayAnchors(cur))
        }

        val baseline = yOf(0)
        // 转成像素坐标（并裁到窗口范围内）
        val plotted = runs.map { (charging, seg) ->
            charging to seg.filter { it.ts in windowStart..(windowStart + span) }
                .map { Offset(xOf(it.ts), yOf(it.percent)) }
        }

        // 同一次会话里采样断档：用灰色虚线连过去，并在中间标「无采样 xx 分」，别让曲线凭空少一截
        for (idx in 1 until plotted.size) {
            val prevPts = plotted[idx - 1].second
            val curPts = plotted[idx].second
            if (prevPts.isEmpty() || curPts.isEmpty()) continue
            val gapMs = runs[idx].second.first().ts - runs[idx - 1].second.last().ts
            if (gapMs < 10 * 60_000L) continue
            val from = prevPts.last()
            val to = curPts.first()
            drawLine(
                color = labelColor.copy(alpha = 0.35f),
                start = from,
                end = to,
                strokeWidth = 1.4.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()), 0f)
            )
            if (to.x - from.x > 70.dp.toPx()) {
                val mins = (gapMs / 60_000L).toInt()
                val txt = if (mins >= 60) "无采样 %d时%d分".format(mins / 60, mins % 60) else "无采样 $mins 分"
                val l = measurer.measure(AnnotatedString(txt), TextStyle(color = labelColor.copy(alpha = 0.75f), fontSize = 8.sp))
                drawText(
                    textLayoutResult = l,
                    topLeft = Offset((from.x + to.x) / 2f - l.size.width / 2f, (from.y + to.y) / 2f - l.size.height - 6.dp.toPx())
                )
            }
        }

        // 面积（渐变，从线往下沉到 0%）
        plotted.forEach { (charging, pts) ->
            if (pts.size < 2) return@forEach
            val color = if (charging) chargeColor else dischargeColor
            val line = smoothLinePath(pts)
            val fill = Path()
            fill.addPath(line)
            fill.lineTo(pts.last().x, baseline)
            fill.lineTo(pts.first().x, baseline)
            fill.close()
            drawPath(
                path = fill,
                brush = Brush.verticalGradient(
                    colors = listOf(color.copy(alpha = 0.30f), color.copy(alpha = 0.03f)),
                    startY = padTop,
                    endY = baseline
                )
            )
        }

        // 平滑折线
        plotted.forEach { (charging, pts) ->
            val color = if (charging) chargeColor else dischargeColor
            if (pts.size >= 2) {
                drawPath(
                    path = smoothLinePath(pts),
                    color = color,
                    style = Stroke(
                        width = 3.2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            } else if (pts.size == 1) {
                drawCircle(color = color, radius = 2.5.dp.toPx(), center = pts[0])
            }
        }

        // 末端圆环标记（最近一个点）
        val lastDayPoint = runs.flatMap { it.second }.maxByOrNull { it.ts }
        if (lastDayPoint != null && lastDayPoint.ts in windowStart..(windowStart + span)) {
            val c = Offset(xOf(lastDayPoint.ts), yOf(lastDayPoint.percent))
            val color = if (lastDayPoint.charging) chargeColor else dischargeColor
            drawCircle(color = color, radius = 7.dp.toPx(), center = c)
            drawCircle(color = surface, radius = 4.dp.toPx(), center = c)
            drawCircle(color = color, radius = 2.dp.toPx(), center = c)
        }

        // 底部刻度
        val tickTop = size.height - padBottom + 5.dp.toPx()
        val ticks = if (clockLabels) {
            listOf("00:00", "06:00", "12:00", "18:00", "24:00").mapIndexed { i, t -> i / 4f to t }
        } else {
            val out = ArrayList<Pair<Float, String>>()
            var h = 0.0
            while (h <= hours + 1e-6) {
                out.add((h / hours).toFloat() to "%dh".format(h.toInt()))
                h += stepH
            }
            // 末端补一个「现在」的整点标签（不重复时）
            val lastH = hours.toInt()
            if (out.last().second != "${lastH}h" && lastH > 0) {
                out.removeAt(out.lastIndex)
                out.add((lastH / hours).toFloat() to "${lastH}h")
            }
            out
        }
        ticks.forEachIndexed { index, (f, text) ->
            val layout = measurer.measure(AnnotatedString(text), axisStyle)
            val x = when (index) {
                0 -> padLeft
                ticks.lastIndex -> plotRight - layout.size.width
                else -> padLeft + plotW * f - layout.size.width / 2f
            }
            drawText(textLayoutResult = layout, topLeft = Offset(x, tickTop))
        }
    }
}

/**
 * 把一串整数百分比的采样压缩成「变化锚点」：
 * 连续相同百分比只保留最后一次（平台段只留两端），再交给单调样条平滑，
 * 这样曲线是顺滑的百分比变化，而不是一格一格的楼梯锯齿。
 */
private fun smoothDayAnchors(points: List<DayPoint>, cap: Int = 240): List<DayPoint> {
    if (points.isEmpty()) return emptyList()
    val out = ArrayList<DayPoint>()
    fun push(p: DayPoint) {
        if (out.isNotEmpty() && p.ts == out.last().ts) out[out.size - 1] = p else out.add(p)
    }
    push(points.first())
    var lastPct = points.first().percent
    for (i in 1 until points.size - 1) {
        val p = points[i]
        if (p.percent != lastPct) {
            push(p)
            lastPct = p.percent
        }
    }
    val last = points.last()
    if (last.percent != lastPct) {
        push(last)
    } else if (out.last().ts != last.ts) {
        // 末尾是一段平台：补一个同值终点，让曲线平缓落到此刻
        push(last)
    }
    return downsampleAnchors(out, cap)
}

private fun downsampleAnchors(points: List<DayPoint>, cap: Int): List<DayPoint> {
    if (points.size <= cap) return points
    val step = (points.size.toDouble() / cap).toInt().coerceAtLeast(1)
    val out = ArrayList<DayPoint>(cap + 1)
    var i = 0
    while (i < points.size) {
        out.add(points[i])
        i += step
    }
    if (out.last().ts != points.last().ts) out.add(points.last())
    return out
}