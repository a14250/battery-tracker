package com.battery.tracker.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 断线阈值：按这组数据自己的采样节奏来定。
 * 每秒采样时阈值 8 秒；如果整组数据本来就 15 秒一个点（旧版本遗留、机型限频），
 * 阈值会放宽到约 3 倍中位间隔，曲线照常连成线，不会碎成一堆孤点。
 */
private const val MIN_GAP_MS = 8_000L

/**
 * 液态玻璃风折线图。横轴为真实时间轴（按时间戳线性映射，不按点数等分），
 * 左侧 Y 轴带数值刻度，底部为首 / 中 / 尾三个时间刻度。
 * 采样中断的时间段会断线，不会用一条直线糊过去。
 *
 * @param points (采样时间戳, 数值)，按时间从旧到新
 */
@Composable
fun GlassLineChart(
    points: List<Pair<Long, Float>>,
    modifier: Modifier = Modifier,
    unit: String = "",
    accent: Color = AccentCyan,
    height: Dp = 170.dp
) {
    val gridColor = LocalMono.current.separator
    val vGridColor = LocalMono.current.glow.copy(alpha = 0.06f)
    val dotColor = LocalMono.current.label

    if (points.size < 2) {
        Text("采样点不足，充电 10 秒以上就能画出曲线", color = TextSecondary, fontSize = 11.sp)
        return
    }

    // 一秒一个点，长时间充电点数很多：等距抽样到 600 点以内再画，保证流畅
    val cap = 600
    val sampled: List<Pair<Long, Float>>
    if (points.size <= cap) {
        sampled = points
    } else {
        val step = (points.size.toDouble() / cap).toInt().coerceAtLeast(1)
        val out = ArrayList<Pair<Long, Float>>(cap + 1)
        var i = 0
        while (i < points.size) {
            out.add(points[i])
            i += step
        }
        if (out.last().first != points.last().first) out.add(points.last())
        sampled = out
    }

    // 断线阈值自适应
    val intervals = sampled.zipWithNext { a, b -> b.first - a.first }.sorted()
    val medianGap = intervals.getOrElse(intervals.size / 2) { 1_000L }
    val gapLimit = maxOf(MIN_GAP_MS, medianGap * 3)

    val t0 = sampled.first().first
    val t1 = sampled.last().first
    val spanT = (t1 - t0).coerceAtLeast(1L)
    // 时间刻度精度随跨度自适应：2 小时内到秒，1 天内到分，跨天只显示日期
    val timePattern = when {
        spanT < 2 * 3_600_000L -> "HH:mm:ss"
        spanT < 24 * 3_600_000L -> "HH:mm"
        else -> "MM-dd"
    }
    val fmt = SimpleDateFormat(timePattern, Locale.CHINA)
    val startLabel = fmt.format(Date(t0))
    val midLabel = fmt.format(Date(t0 + spanT / 2))
    val endLabel = fmt.format(Date(t1))

    val rawMax = sampled.maxOf { it.second }
    val rawMin = sampled.minOf { it.second }
    val rawSpan = (rawMax - rawMin).takeIf { it > 0.0001f } ?: (if (rawMax > 0f) rawMax else 1f)
    // 上下各留 6% 余量，曲线不贴边
    val maxV = rawMax + rawSpan * 0.06f
    val minV = (rawMin - rawSpan * 0.06f).coerceAtLeast(0f)
    val spanV = (maxV - minV).takeIf { it > 0.0001f } ?: 1f

    val measurer = rememberTextMeasurer()
    val axisStyle = TextStyle(color = TextSecondary, fontSize = 9.sp)
    val unitSuffix = if (unit == "℃") "℃" else " $unit"

    Canvas(modifier.fillMaxWidth().height(height)) {
        val yLayouts = (0..4).map { i ->
            val v = maxV - spanV * i / 4f
            val txt = if (kotlin.math.abs(v) >= 10f) "%.0f%s".format(v, unitSuffix)
            else "%.1f%s".format(v, unitSuffix)
            measurer.measure(AnnotatedString(txt), axisStyle)
        }
        val padLeft = yLayouts.maxOf { it.size.width }.toFloat() + 8.dp.toPx()
        val padRight = 12.dp.toPx()
        val padTop = 10.dp.toPx()
        val padBottom = 28.dp.toPx()
        val plotW = (size.width - padLeft - padRight).coerceAtLeast(1f)
        val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)

        fun xOf(ts: Long): Float =
            padLeft + plotW * ((ts - t0).toFloat() / spanT.toFloat())

        fun yOf(v: Float): Float =
            padTop + plotH * (1f - (v - minV) / spanV).coerceIn(0f, 1f)

        // 横向网格 + 左侧数值刻度（标签与网格线垂直居中）
        for (i in 0..4) {
            val y = padTop + plotH * (i / 4f)
            drawLine(
                color = gridColor,
                start = Offset(padLeft, y),
                end = Offset(size.width - padRight, y),
                strokeWidth = 1f
            )
            val l = yLayouts[i]
            drawText(
                textLayoutResult = l,
                topLeft = Offset(padLeft - 6.dp.toPx() - l.size.width.toFloat(), y - l.size.height / 2f)
            )
        }

        // 竖向网格：与首 / 中 / 尾时间刻度对齐
        listOf(0f, 0.5f, 1f).forEach { f ->
            val x = padLeft + plotW * f
            drawLine(
                color = vGridColor,
                start = Offset(x, padTop),
                end = Offset(x, padTop + plotH),
                strokeWidth = 1f
            )
        }

        // 按间隔切段：采样中断处断线，避免把两段数据连成一条假曲线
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
                // 单调三次样条平滑，避免逐点折线的锯齿
                val line = smoothLinePath(seg)
                val fill = Path()
                fill.addPath(line)
                fill.lineTo(seg.last().x, baseline)
                fill.lineTo(seg.first().x, baseline)
                fill.close()
                drawPath(
                    path = fill,
                    brush = Brush.verticalGradient(
                        listOf(accent.copy(alpha = 0.30f), accent.copy(alpha = 0.03f))
                    )
                )
                drawPath(
                    path = line,
                    color = accent,
                    style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            } else {
                // 孤立点：画个小圆，提示这里只有一条读数
                drawCircle(color = accent, radius = 2.5f, center = seg.first())
            }
        }

        // 点数少时逐点标出，点多时只高亮末点
        val allPts = segments.flatten()
        if (allPts.size <= 80) {
            allPts.forEachIndexed { i, p ->
                drawCircle(
                    color = if (i == allPts.lastIndex) dotColor else accent,
                    radius = if (i == allPts.lastIndex) 5f else 3f,
                    center = p
                )
            }
        } else {
            drawCircle(color = dotColor, radius = 3.5f, center = allPts.last())
        }

        // 底部时间刻度
        val tickTop = size.height - padBottom + 5.dp.toPx()
        val sLayout = measurer.measure(AnnotatedString(startLabel), axisStyle)
        val mLayout = measurer.measure(AnnotatedString(midLabel), axisStyle)
        val eLayout = measurer.measure(AnnotatedString(endLabel), axisStyle)
        drawText(textLayoutResult = sLayout, topLeft = Offset(padLeft, tickTop))
        drawText(
            textLayoutResult = mLayout,
            topLeft = Offset(padLeft + plotW / 2f - mLayout.size.width / 2f, tickTop)
        )
        drawText(
            textLayoutResult = eLayout,
            topLeft = Offset(size.width - padRight - eLayout.size.width.toFloat(), tickTop)
        )
    }

    // 平均值 / 峰值，比「首 → 末」更能说明这一次充电的水平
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
}
