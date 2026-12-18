package com.battery.tracker.util

import com.battery.tracker.data.ChargeSample
import kotlin.math.abs

/**
 * 电池容量标定：把「电量计口径」「电流积分口径」「用户填写的标称容量」三种数据源摆到一起，
 * 交叉校验后做加权融合，给出更准、更稳的综合满电容量。
 *
 * 背景（2026-12 实测，75 次充电、9.6 万采样点）：
 * 单靠百分比反推容量，结果永远比标称低 12%–19%，但分不清是电池衰减、
 * 百分比不满格，还是电流读数偏低。电量计读数（CHARGE_COUNTER，µAh）由库仑计自己维护，
 * 不经百分比取整，是硬标尺；电流积分可以做独立复核；用户手填的 mAh 与健康度则是先验基线。
 *
 * 判读规则：
 * - [ratio] ≈ 1（0.95–1.05）→ 电流读数可信，积分口径与电量计口径一致。
 * - [ratio] 明显小于 1 → 本机电流读数系统性偏低，积分值按 ratio 校正后再参与融合。
 * - [ratio] 明显大于 1 → 电流读数偏高（少见），同样以电量计为主。
 *
 * v1.32 改进：
 * 1. 一次会话不再只取最长一段，所有满足间隔连续的片段都参与积分，样本利用率更高；
 * 2. 电量计满电容量不再用「最后一个点 ÷ 百分比」单点值，而是对该段所有采样做
 *    中位数 + 去离群截尾平均，抵消百分比取整带来的 ±0.5% 抖动；
 * 3. 积分口径先按历史电流偏差 ratio 校正，再作为独立来源参与融合；
 * 4. 用户手填的标称容量作为先验数据源参与加权融合；
 * 5. v1.32 起取消用户手填健康度：健康度完全由标定结果（综合容量 ÷ 标称容量）推算。
 */
object CapacityCalibration {

    /** 单次会话的标定结果 */
    data class Result(
        /** 电量计口径的满电容量（mAh），null 表示本机不提供电量计 */
        val gaugeFullMah: Double?,
        /** 电流积分口径的满电容量（mAh） */
        val integratedFullMah: Double?,
        /** 本段内电量计变化量（mAh），null 表示不可用 */
        val gaugeDeltaMah: Double?,
        /** 本段内电流积分量（mAh） */
        val integratedMah: Double?,
        /** 积分量 ÷ 电量计变化量；1 表示两者一致 */
        val ratio: Double?,
        /** 参与计算的采样点数 */
        val samples: Int,
        /** 被跳过的断档次数（间隔 > 3s 或电量计复位） */
        val gaps: Int,
        /** 区间起点 / 终点电量 */
        val percentFrom: Int,
        val percentTo: Int,
        /** 参与计算的连续片段数 */
        val segments: Int = 1
    ) {
        val usable: Boolean
            get() = integratedFullMah != null && percentTo - percentFrom >= 3 && samples >= 60
    }

    private const val MAX_GAP_MS = 3_000L
    private const val MIN_SEG_SAMPLES = 20
    private const val MIN_SEG_DPCT = 2
    /** 电量计在一次充电里正常不会往回掉；掉超过 5 mAh 视为复位/异常，断开该段 */
    private const val COUNTER_RESET_DROP_UAH = 5_000L

    /**
     * 用「当下这一刻」的电量计读数反推满电容量（mAh）。
     *
     * 这是唯一不依赖历史采样、装完就能出数的口径：库仑计给的是绝对值，
     * 除以当前百分比就是满电容量。代价是百分比只到整数，94% 时误差约 ±0.5%。
     *
     * @param counterUAh 当前 CHARGE_COUNTER（µAh），null / 非正数表示本机没有
     * @param percent 当前电量（1..100）
     */
    fun instantFullMah(counterUAh: Long?, percent: Int): Double? {
        if (counterUAh == null || counterUAh <= 0L) return null
        if (percent !in 1..100) return null
        return counterUAh / 1000.0 / percent * 100.0
    }

    /**
     * 标定一次会话（综合该会话内所有连续充电片段）。
     *
     * 只做测量，不做融合：标称容量在 [summarize] 里当先验使用；
     * v1.32 起不再接受用户手填的健康度（健康度改为标定结果）。
     */
    fun analyze(samples: List<ChargeSample>): Result? {
        val valid = samples.filter { it.currentA > 0 }.sortedBy { it.ts }
        if (valid.size < MIN_SEG_SAMPLES) return null

        // 按时间间隔 / 电量计复位切段：断档或复位的两段不能拼起来积分
        val rawSegments = ArrayList<MutableList<ChargeSample>>()
        var cur = mutableListOf(valid.first())
        var gaps = 0
        for (i in 1 until valid.size) {
            val prev = valid[i - 1]
            val s = valid[i]
            val dt = s.ts - prev.ts
            val reset = prev.chargeCounterUAh > 0 && s.chargeCounterUAh > 0 &&
                s.chargeCounterUAh < prev.chargeCounterUAh - COUNTER_RESET_DROP_UAH
            if (dt in 1..MAX_GAP_MS && !reset) {
                cur.add(s)
            } else {
                gaps++
                rawSegments.add(cur)
                cur = mutableListOf(s)
            }
        }
        rawSegments.add(cur)

        var totalDpct = 0
        var totalIntegrated = 0.0
        var pairedIntegrated = 0.0
        var pairedGauge = 0.0
        var samplesUsed = 0
        var usedSegments = 0
        var pMin = 101
        var pMax = -1
        val counterRatios = ArrayList<Double>()

        for (seg in rawSegments) {
            if (seg.size < MIN_SEG_SAMPLES) continue
            val pFrom = seg.first().percent
            val pTo = seg.last().percent
            val dPct = pTo - pFrom
            if (dPct < MIN_SEG_DPCT) continue

            // 电流梯形积分 → mAh（ts 为毫秒）
            var integrated = 0.0
            for (i in 1 until seg.size) {
                val dtH = (seg[i].ts - seg[i - 1].ts) / 3_600_000.0
                integrated += (seg[i].currentA + seg[i - 1].currentA) / 2.0 * dtH * 1000.0
            }
            if (integrated <= 0.1) continue

            // 电量计变化量：取该段首尾都有读数的那部分
            val counterCount = seg.count { it.chargeCounterUAh > 0 }
            val hasCounter = counterCount >= seg.size / 2
            val firstC = seg.firstOrNull { it.chargeCounterUAh > 0 && it.percent in 1..100 }
            val lastC = seg.lastOrNull { it.chargeCounterUAh > 0 && it.percent in 1..100 }
            var gaugeDelta: Double? = null
            if (hasCounter && firstC != null && lastC != null &&
                lastC.ts > firstC.ts && lastC.chargeCounterUAh > firstC.chargeCounterUAh
            ) {
                val d = (lastC.chargeCounterUAh - firstC.chargeCounterUAh) / 1000.0
                if (d > 1.0) gaugeDelta = d
            }

            totalDpct += dPct
            totalIntegrated += integrated
            samplesUsed += seg.size
            usedSegments++
            pMin = minOf(pMin, pFrom)
            pMax = maxOf(pMax, pTo)

            if (gaugeDelta != null) {
                pairedIntegrated += integrated
                pairedGauge += gaugeDelta
            }
            // 电量计绝对值样本：c ÷ p × 100，后面做去离群的中位数/截尾平均
            if (hasCounter) {
                for (s in seg) {
                    if (s.chargeCounterUAh > 0 && s.percent in 1..100) {
                        counterRatios.add(s.chargeCounterUAh / 1000.0 / s.percent * 100.0)
                    }
                }
            }
        }

        if (usedSegments == 0 || totalDpct <= 0 || totalIntegrated <= 0.0) return null

        val integratedFull = totalIntegrated / totalDpct * 100.0
        val ratio = if (pairedGauge > 0.5) pairedIntegrated / pairedGauge else null
        val gaugeFull = robustGaugeFull(counterRatios)

        return Result(
            gaugeFullMah = gaugeFull,
            integratedFullMah = integratedFull,
            gaugeDeltaMah = if (pairedGauge > 0.5) pairedGauge else null,
            integratedMah = totalIntegrated,
            ratio = ratio,
            samples = samplesUsed,
            gaps = gaps,
            percentFrom = pMin,
            percentTo = pMax,
            segments = usedSegments
        )
    }

    /**
     * 多次会话汇总 + 融合：
     * - 电量计口径：历史各会话中位数 + 当下实时读数（历史 70% / 实时 30%）；
     * - 电流积分口径：先按历史电流偏差 ratio 校正，再作为独立校验来源；
     * - 标称容量：用户手填的标称 mAh 当先验基线（不再乘健康度）。
     *
     * 权重：有电量计时以它为主（0.75 起、随会话数最多 +0.10），
     * 校正积分占 0.08–0.10 做交叉校验，标称容量占约 0.15 做平滑约束；
     * 没有电量计时以校正积分为主、标称容量兜底；都没有时只用标称容量。
     */
    fun summarize(
        results: List<Result>,
        nominalMah: Int = 0,
        instantGaugeFullMah: Double? = null
    ): Summary {
        val gauges = results.mapNotNull { it.gaugeFullMah }.filter { it in 300.0..30_000.0 }
        val integrals = results.mapNotNull { it.integratedFullMah }.filter { it > 0 }
        val ratios = results.mapNotNull { it.ratio }.filter { it > 0 }
        val histGauge = median(gauges)
        val instant = instantGaugeFullMah?.takeIf { it in 300.0..30_000.0 }
        val gauge = when {
            histGauge != null && instant != null -> histGauge * 0.7 + instant * 0.3
            histGauge != null -> histGauge
            else -> instant
        }
        val ratioMed = median(ratios)
        val integratedMed = median(integrals)
        // 电流读数系统性偏低时，积分值按 ratio 校正回电量计刻度
        val integratedCorrected = when {
            integratedMed == null -> null
            ratioMed != null && ratioMed in 0.5..1.5 -> integratedMed / ratioMed
            else -> integratedMed
        }
        val prior = if (nominalMah > 0) nominalMah.toDouble() else null
        val spreadP = spread(integrals)

        var wG = 0.0
        var wI = 0.0
        var wP = 0.0
        if (gauge != null) {
            wG = 0.78 + minOf(0.10, 0.02 * results.size)
            if (integratedCorrected != null) wI = 0.08
            if (prior != null) wP = 0.15
        } else if (integratedCorrected != null) {
            wI = if (spreadP != null && spreadP < 8.0) 0.85 else 0.70
            if (prior != null) wP = 1.0 - wI
        } else if (prior != null) {
            wP = 1.0
        }
        val sumW = wG + wI + wP
        val fused = if (sumW > 0.0) {
            ((gauge ?: 0.0) * wG + (integratedCorrected ?: 0.0) * wI + (prior ?: 0.0) * wP) / sumW
        } else null

        return Summary(
            count = results.size,
            historyHadCounter = gauges.isNotEmpty() || ratios.isNotEmpty(),
            gaugeFullMah = gauge,
            integratedFullMah = integratedMed,
            ratio = ratioMed,
            spreadPercent = spreadP,
            fusedFullMah = fused,
            nominalFullMah = prior,
            gaugeWeight = if (sumW > 0) wG / sumW else 0.0,
            integratedWeight = if (sumW > 0) wI / sumW else 0.0,
            nominalWeight = if (sumW > 0) wP / sumW else 0.0,
            segmentsTotal = results.sumOf { it.segments },
            samplesTotal = results.sumOf { it.samples },
            integratedCorrectedFullMah = integratedCorrected
        )
    }

    data class Summary(
        val count: Int,
        /** 历史采样里是否真的带电量计读数（false = 都是 v1.27 之前的老数据） */
        val historyHadCounter: Boolean,
        /** 电量计口径满电容量（mAh，历史中位数与实时值的融合） */
        val gaugeFullMah: Double?,
        /** 电流积分口径满电容量（mAh 中位数） */
        val integratedFullMah: Double?,
        /** 积分 ÷ 电量计，中位数 */
        val ratio: Double?,
        /** 积分口径的离散度（相对标准差 %） */
        val spreadPercent: Double?,
        /** 三路融合后的综合满电容量（mAh） */
        val fusedFullMah: Double? = null,
        /** 用户手填的标称容量（mAh） */
        val nominalFullMah: Double? = null,
        /** 归一化后的各数据源权重 */
        val gaugeWeight: Double = 0.0,
        val integratedWeight: Double = 0.0,
        val nominalWeight: Double = 0.0,
        /** 参与标定的片段数 / 采样点数 */
        val segmentsTotal: Int = 0,
        val samplesTotal: Int = 0,
        /** 按电流偏差校正后的积分口径满电容量 */
        val integratedCorrectedFullMah: Double? = null
    ) {
        /** 健康度（标定结果）：综合容量 ÷ 标称容量；没有标称容量时为空 */
        fun healthPercent(nominalMah: Int): Int? {
            if (nominalMah <= 0) return null
            val full = fusedFullMah ?: gaugeFullMah ?: return null
            return Math.round(full / nominalMah * 100).toInt().coerceIn(1, 150)
        }

        /** 电流读数是否系统性偏离（判定阈值 5%） */
        fun currentBias(): Double? = ratio?.let { if (abs(it - 1.0) < 0.05) null else it - 1.0 }
    }

    /**
     * 电量计满电容量：对一段内所有 c/p 比值做「中位数 → 10% 带内过滤 → 截尾平均」，
     * 去掉百分比取整抖动和个别异常点，比只用最后一个点更准更稳。
     */
    private fun robustGaugeFull(ratios: List<Double>): Double? {
        if (ratios.size < 3) return ratios.firstOrNull()?.takeIf { it > 0 }
        val sorted = ratios.sorted()
        val med = medianOfSorted(sorted) ?: return null
        if (med <= 0) return null
        val band = sorted.filter { abs(it - med) <= med * 0.10 }
        if (band.isEmpty()) return med
        val trim = (band.size * 0.1).toInt()
        val trimmed = if (band.size - 2 * trim >= 3) band.drop(trim).dropLast(trim) else band
        return trimmed.average()
    }

    private fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        return medianOfSorted(values.sorted())
    }

    private fun medianOfSorted(sorted: List<Double>): Double? {
        if (sorted.isEmpty()) return null
        val m = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[m - 1] + sorted[m]) / 2 else sorted[m]
    }

    private fun spread(values: List<Double>): Double? {
        if (values.size < 3) return null
        val mean = values.average()
        if (mean <= 0) return null
        val varSum = values.sumOf { (it - mean) * (it - mean) }
        return Math.sqrt(varSum / (values.size - 1)) / mean * 100.0
    }
}