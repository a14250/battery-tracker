package com.battery.tracker.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/**
 * 纵轴「0 起始、每格固定为 step 的整数倍」：
 * 格数 = ceil(最大读数 / step)，顶到刚好装下最大读数的那一格。
 * 功率 step=10 → 峰值 46.6W 时纵轴 0/10/20/30/40/50W。
 */
private fun zeroAxis(rawMax: Float, baseStep: Float, maxDivs: Int = 6): Pair<Float, Int> {
    if (rawMax <= 0f) return baseStep to 1
    // 峰值特别高时把每格翻倍（10 → 20 → 40），保持刻度是 10 的整数倍且不超过 6 格
    var step = baseStep
    var divs = ceil(rawMax / step).toInt()
    while (divs > maxDivs) {
        step *= 2f
        divs = ceil(rawMax / step).toInt()
    }
    return step to divs.coerceAtLeast(1)
}

/** 采样过密时等距抽稀，保证长曲线也不卡 */
private fun thinOut(points: List<Pair<Long, Float>>, cap: Int = 600): List<Pair<Long, Float>> {
    if (points.size <= cap) return points
    val step = (points.size.toDouble() / cap).toInt().coerceAtLeast(1)
    val out = ArrayList<Pair<Long, Float>>(cap + 1)
    var i = 0
    while (i < points.size) {
        out.add(points[i])
        i += step
    }
    if (out.last().first != points.last().first) out.add(points.last())
    return out
}

/**
 * 单次充电曲线：横轴「本次充电已过分钟数」，从 0 分起，每 10 分钟一条网格；
 * 纵轴 0 起始、刻度取 10 的整数倍，顶到能装下本次最大读数的最小格数。
 */
@Composable
fun MinuteCurveChart(
    points: List<Pair<Long, Float>>,
    modifier: Modifier = Modifier,
    unit: String = "",
    accent: Color = AccentCyan,
    height: Dp = 160.dp,
    valueStep: Float = 10f,
    /** 横轴每格多少分钟（默认 10，充电量曲线用 5） */
    xStepMin: Int = 10,
    /** true：横轴正好停在最后一个采样点（如 14 分），不再向上凑整 */
    endAtLast: Boolean = false,
    /** 传了就用这行文字替代「平均 / 峰值」 */
    caption: String? = null
) {
    val mono = LocalMono.current
    val gridColor = mono.separator
    val vGridColor = mono.glow.copy(alpha = 0.06f)
    val dotColor = mono.label
    val measurer = rememberTextMeasurer()
    val axisStyle = TextStyle(color = mono.secondary, fontSize = 9.sp)

    if (points.size < 2) {
        Text("采样点不足，充电 10 秒以上就能画出曲线", color = TextSecondary, fontSize = 11.sp)
        return
    }

    val sampled = thinOut(points.sortedBy { it.first })
    val t0 = sampled.first().first
    val endMin = ((sampled.last().first - t0) / 60_000.0).coerceAtLeast(0.1)
    val axisMin = if (endAtLast) {
        ceil(endMin).toInt().coerceAtLeast(1)
    } else {
        (ceil(endMin / xStepMin) * xStepMin).toInt().coerceAtLeast(xStepMin)
    }
    // 刻度标签：最多 6 个，超过就把步长翻倍
    var labelEvery = xStepMin
    while (axisMin / labelEvery > 6) labelEvery += xStepMin

    val rawMax = sampled.maxOf { it.second }
    val (step, divisions) = zeroAxis(rawMax, valueStep)
    val axisMax = step * divisions

    Canvas(modifier.fillMaxWidth().height(height)) {
        val yLayouts = (0..divisions).map { i ->
            val v = i * step
            val txt = if (step >= 10f) "%.0f%s".format(v, unit) else "%.1f%s".format(v, unit)
            measurer.measure(AnnotatedString(txt), axisStyle)
        }
        val padLeft = yLayouts.maxOf { it.size.width }.toFloat() + 10.dp.toPx()
        val padRight = 10.dp.toPx()
        val padTop = 12.dp.toPx()
        val padBottom = 26.dp.toPx()
        val plotW = (size.width - padLeft - padRight).coerceAtLeast(1f)
        val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)

        fun xOf(ts: Long): Float =
            padLeft + plotW * ((ts - t0) / 60_000f / axisMin.toFloat()).coerceIn(0f, 1f)

        fun yOf(v: Float): Float =
            padTop + plotH * (1f - (v / axisMax).coerceIn(0f, 1f))

        // 横向网格 + 左侧刻度（0 在最下面）
        for (i in 0..divisions) {
            val y = padTop + plotH * (1f - i / divisions.toFloat())
            drawLine(gridColor, Offset(padLeft, y), Offset(size.width - padRight, y), strokeWidth = 1f)
            val l = yLayouts[i]
            drawText(l, topLeft = Offset(padLeft - 6.dp.toPx() - l.size.width, y - l.size.height / 2f))
        }
        // 竖向网格：每 xStepMin 分钟一条
        var m = xStepMin
        while (m < axisMin) {
            val x = padLeft + plotW * (m / axisMin.toFloat())
            drawLine(vGridColor, Offset(x, padTop), Offset(x, padTop + plotH), strokeWidth = 1f)
            m += xStepMin
        }

        // 采样中断断开（阈值按这组数据的节奏自适应）
        val gaps = sampled.zipWithNext { a, b -> b.first - a.first }.sorted()
        val medianGap = gaps.getOrElse(gaps.size / 2) { 1_000L }
        val gapLimit = maxOf(8_000L, medianGap * 3)

        val segments = ArrayList<MutableList<Offset>>()
        var current = ArrayList<Offset>()
        var prevTs: Long? = null
        sampled.forEach { (ts, v) ->
            val p = Offset(xOf(ts), yOf(v))
            val last = prevTs
            if (last != null && ts - last > gapLimit && current.isNotEmpty()) {
                segments.add(current)
                current = ArrayList()
            }
            current.add(p)
            prevTs = ts
        }
        if (current.isNotEmpty()) segments.add(current)

        val baseline = padTop + plotH
        segments.forEach { seg ->
            if (seg.size >= 2) {
                val line = smoothLinePath(seg)
                val fill = Path()
                fill.addPath(line)
                fill.lineTo(seg.last().x, baseline)
                fill.lineTo(seg.first().x, baseline)
                fill.close()
                drawPath(
                    path = fill,
                    brush = Brush.verticalGradient(
                        listOf(accent.copy(alpha = 0.30f), accent.copy(alpha = 0.03f)),
                        startY = padTop,
                        endY = baseline
                    )
                )
                drawPath(line, accent, style = Stroke(3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            } else {
                drawCircle(accent, radius = 2.5f, center = seg.first())
            }
        }
        val all = segments.flatten()
        if (all.size <= 80) {
            all.forEachIndexed { i, p ->
                drawCircle(
                    color = if (i == all.lastIndex) dotColor else accent,
                    radius = if (i == all.lastIndex) 5f else 3f,
                    center = p
                )
            }
        } else {
            drawCircle(dotColor, radius = 3.5f, center = all.last())
        }

        // 底部刻度：0分起，每 labelEvery 分钟一格；轴末端单独标出结束分钟
        val tickTop = size.height - padBottom + 5.dp.toPx()
        var label = 0
        while (label <= axisMin) {
            val layout = measurer.measure(AnnotatedString("${label}分"), axisStyle)
            val f = label / axisMin.toFloat()
            val x = when {
                label == 0 -> padLeft
                label == axisMin -> padLeft + plotW - layout.size.width
                else -> padLeft + plotW * f - layout.size.width / 2f
            }
            drawText(layout, topLeft = Offset(x, tickTop))
            label += labelEvery
        }
        if (axisMin % labelEvery != 0) {
            val endLayout = measurer.measure(AnnotatedString("${axisMin}分"), axisStyle)
            drawText(endLayout, topLeft = Offset(padLeft + plotW - endLayout.size.width, tickTop))
        }
    }

    if (caption == null) {
        val avg = sampled.sumOf { it.second.toDouble() } / sampled.size
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = "平均 %.1f%s · 峰值 %.1f%s".format(avg, unit, rawMax, unit),
                color = accent,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = caption,
                color = accent,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/**
 * 每天每次平均充电功率：横轴固定 00–24 时，纵轴 0 起始、每格 10W 的整数倍。
 * points 为 (一天中的小时数 0~24, 平均功率 W)。
 */
@Composable
fun DayHoursPowerChart(
    points: List<Pair<Float, Float>>,
    modifier: Modifier = Modifier,
    accent: Color = AccentCyan,
    height: Dp = 160.dp,
    valueStep: Float = 10f
) {
    val mono = LocalMono.current
    val gridColor = mono.separator
    val vGridColor = mono.glow.copy(alpha = 0.06f)
    val dotColor = mono.label
    val measurer = rememberTextMeasurer()
    val axisStyle = TextStyle(color = mono.secondary, fontSize = 9.sp)

    if (points.isEmpty()) {
        Text("最近 7 天还没有充电记录", color = TextSecondary, fontSize = 11.sp)
        return
    }

    val rawMax = points.maxOf { it.second }
    val (step, divisions) = zeroAxis(rawMax, valueStep)
    val axisMax = step * divisions

    Canvas(modifier.fillMaxWidth().height(height)) {
        val yLayouts = (0..divisions).map { i ->
            measurer.measure(AnnotatedString("%.0fW".format(i * step)), axisStyle)
        }
        val padLeft = yLayouts.maxOf { it.size.width }.toFloat() + 10.dp.toPx()
        val padRight = 10.dp.toPx()
        val padTop = 12.dp.toPx()
        val padBottom = 24.dp.toPx()
        val plotW = (size.width - padLeft - padRight).coerceAtLeast(1f)
        val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)
        val plotRight = padLeft + plotW

        fun xOf(h: Float): Float = padLeft + plotW * (h / 24f).coerceIn(0f, 1f)
        fun yOf(v: Float): Float = padTop + plotH * (1f - (v / axisMax).coerceIn(0f, 1f))

        for (i in 0..divisions) {
            val y = padTop + plotH * (1f - i / divisions.toFloat())
            drawLine(gridColor, Offset(padLeft, y), Offset(plotRight, y), strokeWidth = 1f)
            val l = yLayouts[i]
            drawText(l, topLeft = Offset(padLeft - 6.dp.toPx() - l.size.width, y - l.size.height / 2f))
        }
        listOf(6f, 12f, 18f).forEach { h ->
            val x = xOf(h)
            drawLine(vGridColor, Offset(x, padTop), Offset(x, padTop + plotH), strokeWidth = 1f)
        }

        val pts = points.sortedBy { it.first }.map { Offset(xOf(it.first), yOf(it.second)) }
        val baseline = padTop + plotH
        if (pts.size >= 2) {
            val line = smoothLinePath(pts)
            val fill = Path()
            fill.addPath(line)
            fill.lineTo(pts.last().x, baseline)
            fill.lineTo(pts.first().x, baseline)
            fill.close()
            drawPath(
                path = fill,
                brush = Brush.verticalGradient(
                    listOf(accent.copy(alpha = 0.28f), accent.copy(alpha = 0.03f)),
                    startY = padTop,
                    endY = baseline
                )
            )
            drawPath(line, accent, style = Stroke(3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        pts.forEach { drawCircle(accent, radius = 3.5f, center = it) }
        pts.lastOrNull()?.let { drawCircle(dotColor, radius = 5f, center = it) }

        val tickTop = size.height - padBottom + 5.dp.toPx()
        listOf(0, 6, 12, 18, 24).forEachIndexed { index, h ->
            val layout = measurer.measure(AnnotatedString("%02d".format(h)), axisStyle)
            val x = when (index) {
                0 -> padLeft
                4 -> plotRight - layout.size.width
                else -> xOf(h.toFloat()) - layout.size.width / 2f
            }
            drawText(layout, topLeft = Offset(x, tickTop))
        }
    }
}

/**
 * 近 7 天每日充电量柱状图：横轴是日期，纵轴 0 起始。
 */
@Composable
fun DailyBarChart(
    bars: List<Pair<String, Float>>,
    modifier: Modifier = Modifier,
    unit: String = "mAh",
    accent: Color = AccentMint,
    height: Dp = 160.dp,
    /** 图下那行小结，和曲线图的「累计充入…」对齐高度 */
    caption: String? = null
) {
    val mono = LocalMono.current
    val gridColor = mono.separator
    val measurer = rememberTextMeasurer()
    val axisStyle = TextStyle(color = mono.secondary, fontSize = 9.sp)

    if (bars.isEmpty() || bars.all { it.second <= 0f }) {
        Text("最近 7 天还没有充入记录", color = TextSecondary, fontSize = 11.sp)
        return
    }

    // 入场动效：首次出现 / 数据变化时柱子从基线「长」上来，不做逐柱延迟以免整卡发抖
    val reduceMotion = LocalReduceMotion.current
    val grow = remember { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(bars.map { it.first to it.second }) {
        if (reduceMotion) {
            grow.snapTo(1f)
        } else {
            grow.snapTo(0f)
            grow.animateTo(1f, tween(durationMillis = 520, easing = FastOutSlowInEasing))
        }
    }

    val rawMax = bars.maxOf { it.second }
    // 百分比按 10% 一格；mAh 按 500 一格，峰值高时自动翻倍
    val baseStep = if (unit == "%") 10f else 500f
    val (step, divisions) = zeroAxis(rawMax, baseStep, 6)
    val axisMax = step * divisions

    Canvas(modifier.fillMaxWidth().height(height)) {
        val yLayouts = (0..divisions).map { i ->
            val v = i * step
            val txt = when {
                unit == "%" -> "%.0f%%".format(v)
                v >= 1000f -> "%.1fk".format(v / 1000f)
                else -> "%.0f".format(v)
            }
            measurer.measure(AnnotatedString(txt), axisStyle)
        }
        val padLeft = yLayouts.maxOf { it.size.width }.toFloat() + 10.dp.toPx()
        val padRight = 10.dp.toPx()
        val padTop = 12.dp.toPx()
        val padBottom = 24.dp.toPx()
        val plotW = (size.width - padLeft - padRight).coerceAtLeast(1f)
        val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)
        val plotRight = padLeft + plotW
        val baseline = padTop + plotH

        for (i in 0..divisions) {
            val y = padTop + plotH * (1f - i / divisions.toFloat())
            drawLine(gridColor, Offset(padLeft, y), Offset(plotRight, y), strokeWidth = 1f)
            val l = yLayouts[i]
            drawText(l, topLeft = Offset(padLeft - 6.dp.toPx() - l.size.width, y - l.size.height / 2f))
        }
        val slot = plotW / bars.size.coerceAtLeast(1)
        val barW = slot * 0.5f
        bars.forEachIndexed { i, (label, value) ->
            val h = plotH * (value / axisMax).coerceIn(0f, 1f) * grow.value
            val left = padLeft + slot * i + (slot - barW) / 2f
            if (h > 0f) {
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(accent.copy(alpha = 0.85f), accent.copy(alpha = 0.28f)),
                        startY = baseline - h,
                        endY = baseline
                    ),
                    topLeft = Offset(left, baseline - h),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(barW / 2f)
                )
            }
            val l = measurer.measure(AnnotatedString(label), axisStyle)
            drawText(
                l,
                topLeft = Offset(
                    padLeft + slot * i + (slot - l.size.width) / 2f,
                    size.height - padBottom + 5.dp.toPx()
                )
            )
        }
    }

    if (caption != null) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = caption,
                color = accent,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
