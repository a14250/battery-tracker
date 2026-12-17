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
 * 今日耗电曲线（复刻那种「电量日内走势」样式）：
 * - 横轴：今天 00:00 → 现在；
 * - 纵轴在右侧，0% / 25% / 50% / 75% / 100% 虚线网格；
 * - 蓝线是耗电（向下），绿线是充电（向上），各自带渐变面积；
 * - 每次会话单独成段，采样中断超过阈值就断开，不把两段硬连起来；
 * - 最末一个点画一个空心圆环标记（像健身圆环那种）。
 */
@Composable
fun DischargeDayChart(
    points: List<DayPoint>,
    dayStart: Long,
    now: Long,
    modifier: Modifier = Modifier,
    height: Dp = 196.dp
) {
    val mono = LocalMono.current
    val dischargeColor = mono.accent
    val chargeColor = mono.positive
    val gridColor = mono.separator
    val labelColor = mono.secondary
    val surface = mono.surface
    val measurer = rememberTextMeasurer()
    val axisStyle = TextStyle(color = labelColor, fontSize = 10.sp)

    Canvas(modifier.fillMaxWidth().height(height)) {
        val endNow = maxOf(now, points.maxOfOrNull { it.ts } ?: now, dayStart + 1L)
        val span = (endNow - dayStart).coerceAtLeast(1L)

        val labels = listOf("100%", "75%", "50%", "25%", "0%")
        val layouts = labels.map { measurer.measure(AnnotatedString(it), axisStyle) }
        val labelW = layouts.maxOf { it.size.width }.toFloat()
        val padRight = labelW + 12.dp.toPx()
        val padLeft = 2.dp.toPx()
        val padTop = 8.dp.toPx()
        val padBottom = 24.dp.toPx()
        val plotW = (size.width - padLeft - padRight).coerceAtLeast(1f)
        val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)

        fun xOf(ts: Long): Float =
            padLeft + plotW * ((ts - dayStart).toFloat() / span.toFloat()).coerceIn(0f, 1f)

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
                end = Offset(padLeft + plotW, y),
                strokeWidth = 1f,
                pathEffect = dash
            )
            val l = layouts[i]
            drawText(
                textLayoutResult = l,
                topLeft = Offset(size.width - l.size.width.toFloat(), y - l.size.height / 2f)
            )
        }

        // 按「充电 / 耗电 + 会话」分组：不同会话不连线；组内间隔过大断开
        val maxGapCharge = 5 * 60_000L
        val maxGapDischarge = 45 * 60_000L
        val segments = ArrayList<Pair<Boolean, List<DayPoint>>>()
        points.groupBy { it.charging to it.sessionId }.values.forEach { group ->
            val charging = group.first().charging
            val limit = if (charging) maxGapCharge else maxGapDischarge
            val sorted = group.sortedBy { it.ts }
            val cur = ArrayList<DayPoint>()
            var prev: Long? = null
            sorted.forEach { p ->
                val last = prev
                if (last != null && p.ts - last > limit && cur.isNotEmpty()) {
                    segments.add(charging to downsampleDayPoints(cur))
                    cur.clear()
                }
                cur.add(p)
                prev = p.ts
            }
            if (cur.isNotEmpty()) segments.add(charging to downsampleDayPoints(cur))
        }

        val baseline = yOf(0)

        // 面积（渐变，从线往下沉到 0%）
        segments.forEach { (charging, seg) ->
            if (seg.size < 2) return@forEach
            val color = if (charging) chargeColor else dischargeColor
            val fill = Path()
            fill.moveTo(xOf(seg.first().ts), baseline)
            seg.forEach { fill.lineTo(xOf(it.ts), yOf(it.percent)) }
            fill.lineTo(xOf(seg.last().ts), baseline)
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

        // 折线
        segments.forEach { (charging, seg) ->
            val color = if (charging) chargeColor else dischargeColor
            if (seg.size >= 2) {
                val line = Path()
                line.moveTo(xOf(seg.first().ts), yOf(seg.first().percent))
                seg.drop(1).forEach { line.lineTo(xOf(it.ts), yOf(it.percent)) }
                drawPath(
                    path = line,
                    color = color,
                    style = Stroke(
                        width = 3.2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            } else {
                drawCircle(
                    color = color,
                    radius = 2.5.dp.toPx(),
                    center = Offset(xOf(seg.first().ts), yOf(seg.first().percent))
                )
            }
        }

        // 末端圆环标记
        val last = segments.flatMap { it.second }.maxByOrNull { it.ts }
        if (last != null) {
            val c = Offset(xOf(last.ts), yOf(last.percent))
            val color = if (last.charging) chargeColor else dischargeColor
            drawCircle(color = color, radius = 7.dp.toPx(), center = c)
            drawCircle(color = surface, radius = 4.dp.toPx(), center = c)
            drawCircle(color = color, radius = 2.dp.toPx(), center = c)
        }

        // 底部时间刻度：左「00:00」，右「现在」
        val tickTop = size.height - padBottom + 5.dp.toPx()
        val leftLayout = measurer.measure(AnnotatedString("00:00"), axisStyle)
        val rightLayout = measurer.measure(AnnotatedString("现在"), axisStyle)
        drawText(textLayoutResult = leftLayout, topLeft = Offset(padLeft, tickTop))
        drawText(
            textLayoutResult = rightLayout,
            topLeft = Offset(padLeft + plotW - rightLayout.size.width.toFloat(), tickTop)
        )
    }
}

/** 一秒一个充电点太多：等距抽到 360 个以内，保留首尾 */
private fun downsampleDayPoints(points: List<DayPoint>, cap: Int = 360): List<DayPoint> {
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