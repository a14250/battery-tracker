package com.battery.tracker.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "devices")
data class Device(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: String, // "phone" 或 "watch"
    /** 标称电池容量，单位 mAh；0 表示未填写 */
    @ColumnInfo(defaultValue = "0") val capacityMah: Int = 0,
    /** 电池健康度百分比（100 表示全新） */
    @ColumnInfo(defaultValue = "100") val healthPercent: Int = 100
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
    @ColumnInfo(defaultValue = "0") val endWatts: Double = 0.0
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
