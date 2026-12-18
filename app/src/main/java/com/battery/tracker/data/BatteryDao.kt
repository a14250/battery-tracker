package com.battery.tracker.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface BatteryDao {

    @Query("SELECT * FROM devices ORDER BY id ASC")
    fun allDevices(): Flow<List<Device>>

    @Query("SELECT * FROM devices WHERE type = 'phone'")
    suspend fun phoneDevicesOnce(): List<Device>

    @Query("SELECT * FROM devices ORDER BY id ASC")
    suspend fun devicesOnce(): List<Device>

    @Query("SELECT * FROM battery_records ORDER BY id ASC")
    suspend fun recordsOnce(): List<BatteryRecord>

    @Query("SELECT * FROM devices WHERE id = :id")
    suspend fun deviceById(id: Long): Device?

    @Insert
    suspend fun insertDevice(device: Device): Long

    @Update
    suspend fun updateDevice(device: Device)

    @Query("DELETE FROM devices WHERE id = :id")
    suspend fun deleteDevice(id: Long)

    /** 删除自定义图标后，把还在用它的设备回退到默认图标库 */
    @Query("UPDATE devices SET iconFile = '' WHERE iconFile = :file")
    suspend fun clearIconFile(file: String)

    /** 插入一条记录；chargeEndTime = 0 表示「正在充电」的进行中会话 */
    @Insert
    suspend fun insertRecord(record: BatteryRecord): Long

    @Delete
    suspend fun deleteRecord(record: BatteryRecord)

    /** 结束进行中的充电会话。chargedMah 是本次充入 mAh（容量标定口径） */
    @Query(
        "UPDATE battery_records SET chargeEndTime = :endTime, battery = :afterBattery, " +
            "endTempC = :endTempC, endWatts = :endWatts, chargedMah = :chargedMah WHERE id = :id"
    )
    suspend fun finishSession(
        id: Long,
        endTime: Long,
        afterBattery: Int,
        endTempC: Double = 0.0,
        endWatts: Double = 0.0,
        chargedMah: Double = 0.0
    )

    @Query("SELECT * FROM battery_records WHERE deviceId = :deviceId AND chargeEndTime = 0 ORDER BY chargeStartTime DESC LIMIT 1")
    suspend fun activeSession(deviceId: Long): BatteryRecord?

    @Query("SELECT * FROM battery_records WHERE deviceId = :deviceId AND chargeEndTime = 0 ORDER BY chargeStartTime DESC LIMIT 1")
    fun activeSessionFlow(deviceId: Long): Flow<BatteryRecord?>

    @Query("SELECT * FROM battery_records WHERE id = :id")
    fun recordFlow(id: Long): Flow<BatteryRecord?>

    @Query("SELECT * FROM battery_records WHERE id = :id")
    suspend fun recordById(id: Long): BatteryRecord?

    @Query("SELECT * FROM battery_records WHERE chargeEndTime = 0")
    fun activeSessions(): Flow<List<BatteryRecord>>

    @Query("SELECT * FROM battery_records WHERE deviceId = :deviceId AND chargeEndTime > 0 ORDER BY chargeEndTime DESC")
    fun recordsOf(deviceId: Long): Flow<List<BatteryRecord>>

    @Query("SELECT * FROM battery_records WHERE chargeEndTime > 0 ORDER BY chargeEndTime DESC")
    fun allRecords(): Flow<List<BatteryRecord>>

    /** 该设备最近一条记录（含进行中），用于插电去抖 */
    @Query("SELECT * FROM battery_records WHERE deviceId = :deviceId ORDER BY chargeStartTime DESC, id DESC LIMIT 1")
    suspend fun latestRecord(deviceId: Long): BatteryRecord?

    @Insert
    suspend fun insertSample(sample: ChargeSample)

    /** 批量写入（单事务），导入备份时每个会话可能有上千个采样点 */
    @Insert
    suspend fun insertSamples(samples: List<ChargeSample>)

    @Query("SELECT * FROM charge_samples WHERE sessionId = :sessionId ORDER BY ts ASC")
    suspend fun samplesOf(sessionId: Long): List<ChargeSample>

    @Query("SELECT * FROM charge_samples WHERE sessionId = :sessionId ORDER BY ts ASC")
    fun samplesFlow(sessionId: Long): Flow<List<ChargeSample>>

    @Query("DELETE FROM charge_samples WHERE sessionId = :sessionId")
    suspend fun deleteSamples(sessionId: Long)

    /** 清理过期会话的采样点：每秒一点，长期不清会占用不少空间 */
    @Query(
        "DELETE FROM charge_samples WHERE sessionId IN " +
            "(SELECT id FROM battery_records WHERE chargeEndTime > 0 AND chargeEndTime < :before)"
    )
    suspend fun pruneSamplesBefore(before: Long)

    @Query("DELETE FROM battery_records WHERE deviceId = :deviceId")
    suspend fun clearRecords(deviceId: Long)

    // ================= 耗电统计（discharge_*） =================

    @Insert
    suspend fun insertDischargeRecord(record: DischargeRecord): Long

    @Insert
    suspend fun insertDischargeSample(sample: DischargeSample)

    @Insert
    suspend fun insertDischargeSamples(samples: List<DischargeSample>)

    @Query("SELECT * FROM discharge_records WHERE deviceId = :deviceId AND endTime = 0 ORDER BY startTime DESC LIMIT 1")
    suspend fun activeDischarge(deviceId: Long): DischargeRecord?

    @Query("SELECT * FROM discharge_records WHERE deviceId = :deviceId ORDER BY startTime DESC")
    fun dischargeRecordsOf(deviceId: Long): Flow<List<DischargeRecord>>

    @Query("SELECT * FROM discharge_records ORDER BY id ASC")
    suspend fun allDischargeRecordsOnce(): List<DischargeRecord>

    /** 每 10 秒采一次，用来累计亮屏时长 */
    @Query("SELECT * FROM discharge_samples WHERE sessionId = :sessionId ORDER BY ts DESC LIMIT 1")
    suspend fun lastDischargeSample(sessionId: Long): DischargeSample?

    @Query("SELECT * FROM discharge_samples WHERE sessionId = :sessionId ORDER BY ts ASC")
    suspend fun dischargeSamplesOf(sessionId: Long): List<DischargeSample>

    @Query("SELECT * FROM discharge_samples WHERE deviceId = :deviceId AND ts >= :from AND ts <= :to ORDER BY ts ASC")
    suspend fun dischargeSamplesBetween(deviceId: Long, from: Long, to: Long): List<DischargeSample>

    @Query("SELECT * FROM charge_samples WHERE deviceId = :deviceId AND ts >= :from AND ts <= :to ORDER BY ts ASC")
    suspend fun chargeSamplesBetween(deviceId: Long, from: Long, to: Long): List<ChargeSample>

    @Query(
        "UPDATE discharge_records SET endPercent = :percent, avgWatts = :avgWatts, peakWatts = :peakWatts, " +
            "drainedMah = :drainedMah, screenOnSec = :screenOnSec, startCounterUAh = :startCounterUAh, " +
            "sampleCount = :sampleCount WHERE id = :id"
    )
    suspend fun updateDischargeProgress(
        id: Long,
        percent: Int,
        avgWatts: Double,
        peakWatts: Double,
        drainedMah: Double,
        screenOnSec: Long,
        startCounterUAh: Long,
        sampleCount: Int
    )

    @Query(
        "UPDATE discharge_records SET endTime = :endTime, endPercent = :percent, avgWatts = :avgWatts, " +
            "peakWatts = :peakWatts, drainedMah = :drainedMah, screenOnSec = :screenOnSec, " +
            "sampleCount = :sampleCount WHERE id = :id"
    )
    suspend fun finishDischarge(
        id: Long,
        endTime: Long,
        percent: Int,
        avgWatts: Double,
        peakWatts: Double,
        drainedMah: Double,
        screenOnSec: Long,
        sampleCount: Int
    )

    @Query("DELETE FROM discharge_samples WHERE sessionId = :sessionId")
    suspend fun deleteDischargeSamples(sessionId: Long)

    @Query("DELETE FROM discharge_records WHERE id = :id")
    suspend fun deleteDischargeRecord(id: Long)

    @Query("DELETE FROM discharge_samples WHERE deviceId = :deviceId")
    suspend fun clearDischargeSamples(deviceId: Long)

    @Query("DELETE FROM discharge_records WHERE deviceId = :deviceId")
    suspend fun clearDischargeRecords(deviceId: Long)

    /** 耗电采样点 10 秒一个，只保留最近两周，记录本身的汇总值不动 */
    @Query(
        "DELETE FROM discharge_samples WHERE sessionId IN " +
            "(SELECT id FROM discharge_records WHERE endTime > 0 AND endTime < :before)"
    )
    suspend fun pruneDischargeSamplesBefore(before: Long)
}
