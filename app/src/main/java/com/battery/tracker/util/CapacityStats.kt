package com.battery.tracker.util

import com.battery.tracker.data.ChargeSample
import com.battery.tracker.data.DischargeSample
import kotlin.math.abs

/**
 * 容量 / 电量口径换算：把「充入 mAh」「耗电 mAh」与容量标定接起来。
 *
 * 标定结论（见 [CapacityCalibration]）：本机电流读数系统性偏低约 16%，容量以电量计为准。
 * 所以这里的优先顺序固定为：
 *   1. 电量计差值（CHARGE_COUNTER 首尾差）—— 最准，不经过百分比取整；
 *   2. 标定容量 × 电量增幅（电量计口径的满电容量，或标称 × 健康度）；
 *   3. 电流积分 —— 只在没有电量计、也没有容量时兜底（会偏低）。
 */
object CapacityStats {

    /** 从充电采样里推出电量计口径的满电容量（mAh）：取最后一个带电量计的采样 */
    fun gaugeFullFromChargeSamples(samples: List<ChargeSample>): Double? {
        val s = samples.lastOrNull { it.chargeCounterUAh > 0 && it.percent in 1..100 } ?: return null
        return s.chargeCounterUAh / 1000.0 / s.percent * 100.0
    }

    /** 从耗电采样里推出电量计口径的满电容量（mAh） */
    fun gaugeFullFromDischargeSamples(samples: List<DischargeSample>): Double? {
        val s = samples.lastOrNull { it.chargeCounterUAh > 0 && it.percent in 1..100 } ?: return null
        return s.chargeCounterUAh / 1000.0 / s.percent * 100.0
    }

    /**
     * 满电容量（综合容量）：
     * 1. 容量标定三路融合结果（电量计 + 校正积分 + 标称容量先验）—— [CapacityCalibration.summarize] 给出；
     * 2. 没有历史标定时：当下电量计反推与「标称容量」按 85% / 15% 加权；
     * 3. 都没有时退回标称容量。
     *
     * v1.32 起不再使用用户手填的健康度：健康度本身就是标定结果。
     */
    fun effectiveFullMah(
        nominalMah: Int,
        instantGaugeFullMah: Double?,
        calibGaugeFullMah: Double?,
        fusedFullMah: Double? = null
    ): Double? {
        if (fusedFullMah != null && fusedFullMah > 500.0) return fusedFullMah
        val prior = if (nominalMah > 0) nominalMah.toDouble() else null
        val instant = instantGaugeFullMah?.takeIf { it > 500.0 }
        val calib = calibGaugeFullMah?.takeIf { it > 500.0 }
        val measured = when {
            calib != null && instant != null -> calib * 0.7 + instant * 0.3
            calib != null -> calib
            else -> instant
        }
        if (measured != null) {
            return if (prior != null && prior > 0.0) measured * 0.85 + prior * 0.15 else measured
        }
        return prior
    }

    /** 一次充电里电量计涨了多少 mAh（µAh → mAh），读不到或没涨返回 null */
    fun chargeGaugeDeltaMah(samples: List<ChargeSample>): Double? {
        val first = samples.firstOrNull { it.chargeCounterUAh > 0 } ?: return null
        val last = samples.lastOrNull { it.chargeCounterUAh > 0 } ?: return null
        if (last.chargeCounterUAh <= first.chargeCounterUAh) return null
        return (last.chargeCounterUAh - first.chargeCounterUAh) / 1000.0
    }

    /** 一次耗电里电量计掉了多少 mAh，读不到或没掉返回 null */
    fun dischargeGaugeDropMah(samples: List<DischargeSample>): Double? {
        val first = samples.firstOrNull { it.chargeCounterUAh > 0 } ?: return null
        val last = samples.lastOrNull { it.chargeCounterUAh > 0 } ?: return null
        if (last.chargeCounterUAh >= first.chargeCounterUAh) return null
        return (first.chargeCounterUAh - last.chargeCounterUAh) / 1000.0
    }

    /** 电流梯形积分（mAh），只跨间隔合理的相邻点 */
    private fun integrate(samples: List<Pair<Long, Double>>, maxGapMs: Long): Double? {
        if (samples.size < 2) return null
        var sum = 0.0
        var used = 0
        for (i in 1 until samples.size) {
            val a = samples[i - 1]
            val b = samples[i]
            val dt = b.first - a.first
            if (dt !in 1..maxGapMs) continue
            val cur = (abs(a.second) + abs(b.second)) / 2.0
            if (cur <= 0.0) continue
            sum += cur * (dt / 3_600_000.0) * 1000.0
            used++
        }
        return if (used > 0) sum else null
    }

    fun chargeIntegratedMah(samples: List<ChargeSample>): Double? =
        integrate(samples.map { it.ts to it.currentA }, maxGapMs = 30_000L)

    fun dischargeIntegratedMah(samples: List<DischargeSample>): Double? =
        integrate(samples.map { it.ts to it.currentA }, maxGapMs = 120_000L)

    /**
     * 一次充电的「充入 mAh」。
     * @param calibratedFullMah 容量标定得到的满电容量（mAh），可为空，会自动从采样里的电量计反推
     */
    fun chargedMah(
        samples: List<ChargeSample>,
        beforePct: Int,
        afterPct: Int,
        calibratedFullMah: Double? = null
    ): Double? {
        chargeGaugeDeltaMah(samples)?.takeIf { it > 0.5 }?.let { return it }
        val full = calibratedFullMah?.takeIf { it > 0.0 } ?: gaugeFullFromChargeSamples(samples)
        val deltaPct = afterPct - beforePct
        if (full != null && full > 0.0 && deltaPct > 0) return full * deltaPct / 100.0
        chargeIntegratedMah(samples)?.takeIf { it > 0.5 }?.let { return it }
        return null
    }

    /**
     * 一次耗电的「耗电 mAh」。
     * @param calibratedFullMah 容量标定得到的满电容量（mAh），可为空，会自动从采样里的电量计反推
     */
    fun drainedMah(
        samples: List<DischargeSample>,
        startPct: Int,
        endPct: Int,
        calibratedFullMah: Double? = null
    ): Double? {
        dischargeGaugeDropMah(samples)?.takeIf { it > 0.5 }?.let { return it }
        val full = calibratedFullMah?.takeIf { it > 0.0 } ?: gaugeFullFromDischargeSamples(samples)
        val deltaPct = startPct - endPct
        if (full != null && full > 0.0 && deltaPct > 0) return full * deltaPct / 100.0
        dischargeIntegratedMah(samples)?.takeIf { it > 0.5 }?.let { return it }
        return null
    }
}