package com.battery.tracker.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "devices")
data class Device(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: String, // "phone"（本机）/ "watch"（手表）/ "other"（其他设备）
    /** 标称电池容量，单位 mAh；0 表示未填写 */
    @ColumnInfo(defaultValue = "0") val capacityMah: Int = 0,
    /**
     * 已废弃（v1.32）：健康度改为容量标定的推算结果（综合容量 ÷ 标称容量），
     * 不再由用户填写、也不参与任何计算；字段保留仅为兼容旧数据库与旧备份文件。
     */
    @ColumnInfo(defaultValue = "100") val healthPercent: Int = 100,
    /** 默认图标库里的图标 key；空串表示按设备类型取默认图标 */
    @ColumnInfo(defaultValue = "") val iconKey: String = "",
    /** 用户导入的自定义图标文件名（保存在应用内部 filesDir/device_icons 下）；空串表示未设置 */
    @ColumnInfo(defaultValue = "") val iconFile: String = ""
)

/**
 * 一次充电记录：
 * chargeStartTime 插上充电器时间（选填，0 表示未记录）
 * chargeEndTime   拔电（充电完成）时间
 * beforeBattery   插电时剩余电量
 * afterBattery    拔电时电量
 */
@Entity(tableName = "battery_records")
data class BatteryRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val deviceId: Long,
    val chargeEndTime: Long,
    @ColumnInfo(name = "battery") val afterBattery: Int,
    @ColumnInfo(name = "chargeStartTime", defaultValue = "0") val chargeStartTime: Long = 0,
    @ColumnInfo(name = "beforeBattery", defaultValue = "0") val beforeBattery: Int = 0,
    /** 插电瞬间电池温度（℃），0 表示未采集到 */
    @ColumnInfo(defaultValue = "0") val startTempC: Double = 0.0,
    /** 拔电瞬间电池温度（℃） */
    @ColumnInfo(defaultValue = "0") val endTempC: Double = 0.0,
    /** 插电瞬间系统实时功耗（W，负数表示放电） */
    @ColumnInfo(defaultValue = "0") val startWatts: Double = 0.0,
    /** 拔电瞬间系统实时功耗（W） */
    @ColumnInfo(defaultValue = "0") val endWatts: Double = 0.0,
    /**
     * 本次充入电量（mAh）。结束时按容量标定口径写入：
     * 优先取电量计差值（CHARGE_COUNTER 首尾差），其次按标定容量 × 电量增幅折算。
     * 0 表示尚未计算（老记录）或当时没有可用口径。
     */
    @ColumnInfo(defaultValue = "0") val chargedMah: Double = 0.0
)

/**
 * 充电过程中的采样点：充电中每秒一个（数值无变化时跳过），用来画这一次充电的功率 / 温度折线。
 * sessionId 指向 battery_records.id（进行中的会话也有 id）。
 */
@Entity(tableName = "charge_samples", indices = [Index("sessionId")])
data class ChargeSample(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val deviceId: Long,
    val ts: Long,
    val percent: Int,
    val watts: Double,
    val tempC: Double,
    /** 充电电流（A，绝对值），0 表示未采集到 */
    @ColumnInfo(defaultValue = "0") val currentA: Double = 0.0,
    /**
     * 电量计累计电量（µAh，BatteryManager.CHARGE_COUNTER）。
     * 这是唯一能当「绝对标尺」用的量：它由电量计自己按库仑积分维护，
     * 不经过百分比取整，可以和电流积分互相校验。0 表示该机型不提供。
     */
    @ColumnInfo(defaultValue = "0") val chargeCounterUAh: Long = 0L
)

/**
 * 一次耗电（使用）记录：从拔电 / 结束充电那一刻自动静默开始，到插电 / 开始充电时结束。
 * 和充电记录一样由常驻服务自动维护，用户不用手动操作。
 */
@Entity(tableName = "discharge_records", indices = [Index("deviceId")])
data class DischargeRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val deviceId: Long,
    val startTime: Long,
    /** 0 表示仍在耗电中 */
    val endTime: Long = 0,
    val startPercent: Int,
    val endPercent: Int = 0,
    /** 平均放电功率（W，正值表示耗电） */
    val avgWatts: Double = 0.0,
    /** 峰值放电功率（W） */
    val peakWatts: Double = 0.0,
    /** 已耗电电量（mAh） */
    val drainedMah: Double = 0.0,
    /** 亮屏且已解锁的累计时长（秒） */
    val screenOnSec: Long = 0,
    /** 开始那一刻的电量计读数（µAh），0 表示不可用 */
    val startCounterUAh: Long = 0,
    val sampleCount: Int = 0
)

/**
 * 耗电过程中的采样点：每 10 秒一个，用来画今日耗电曲线、算平均 / 峰值放电功率和亮屏时长。
 * sessionId 指向 discharge_records.id。
 */
@Entity(tableName = "discharge_samples", indices = [Index("sessionId"), Index("ts")])
data class DischargeSample(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val deviceId: Long,
    val ts: Long,
    val percent: Int,
    /** 放电功率（W，正值表示耗电），0 表示未读到 */
    val watts: Double = 0.0,
    val tempC: Double = 0.0,
    val currentA: Double = 0.0,
    /** 电量计读数（µAh），0 表示该机型不提供 */
    val chargeCounterUAh: Long = 0L,
    /** 采样那一刻是否亮屏且已解锁 */
    val screenOn: Boolean = false
)
