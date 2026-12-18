package com.battery.tracker.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import kotlin.math.sqrt

/**
 * 单调三次样条（Fritsch–Carlson）平滑路径：相邻点之间用三次贝塞尔衔接，
 * 曲线平滑且不会过冲（不会越过相邻两点的高/低值，电量百分比不会画出 >100% 或 <0% 的弧）。
 *
 * 输入点需按 x 递增且至少 2 个；x 相同的点会被跳过（保留后一个）。
 */
fun smoothLinePath(points: List<Offset>): Path {
    val path = Path()
    if (points.isEmpty()) return path
    // 去掉 x 重复 / 倒退的点，保证单调递增
    val pts = ArrayList<Offset>(points.size)
    for (p in points) {
        if (pts.isEmpty()) {
            pts.add(p)
        } else if (p.x > pts.last().x + 0.001f) {
            pts.add(p)
        } else if (p.x >= pts.last().x - 0.001f) {
            pts[pts.size - 1] = p
        }
    }
    path.moveTo(pts[0].x, pts[0].y)
    val n = pts.size
    if (n == 1) return path
    if (n == 2) {
        path.lineTo(pts[1].x, pts[1].y)
        return path
    }

    val h = DoubleArray(n - 1) { (pts[it + 1].x - pts[it].x).toDouble().coerceAtLeast(1e-4) }
    val d = DoubleArray(n - 1) { (pts[it + 1].y - pts[it].y).toDouble() / h[it] }
    val m = DoubleArray(n)
    m[0] = d[0]
    m[n - 1] = d[n - 2]
    for (i in 1 until n - 1) {
        val d0 = d[i - 1]
        val d1 = d[i]
        m[i] = if (d0 * d1 <= 0.0) {
            0.0
        } else {
            val w1 = 2.0 * h[i] + h[i - 1]
            val w2 = h[i] + 2.0 * h[i - 1]
            (w1 + w2) / (w1 / d0 + w2 / d1)
        }
    }
    // 限制切线幅度，确保每段都是单调的（不过冲）
    for (i in 0 until n - 1) {
        val di = d[i]
        if (di == 0.0) {
            m[i] = 0.0
            m[i + 1] = 0.0
        } else {
            var a = m[i] / di
            var b = m[i + 1] / di
            if (a < 0.0) a = 0.0
            if (b < 0.0) b = 0.0
            val s = a * a + b * b
            if (s > 9.0) {
                val t = 3.0 / sqrt(s)
                m[i] = a * t * di
                m[i + 1] = b * t * di
            }
        }
    }

    for (i in 0 until n - 1) {
        val x0 = pts[i].x
        val y0 = pts[i].y.toDouble()
        val x1 = pts[i + 1].x
        val y1 = pts[i + 1].y.toDouble()
        val hh = h[i]
        val c1x = x0 + hh / 3.0
        val c1y = y0 + m[i] * hh / 3.0
        val c2x = x1 - hh / 3.0
        val c2y = y1 - m[i + 1] * hh / 3.0
        path.cubicTo(c1x.toFloat(), c1y.toFloat(), c2x.toFloat(), c2y.toFloat(), x1, y1.toFloat())
    }
    return path
}