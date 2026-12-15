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

    /** 插入一条记录；chargeEndTime = 0 表示「正在充电」的进行中会话 */
    @Insert
    suspend fun insertRecord(record: BatteryRecord): Long

    @Delete
    suspend fun deleteRecord(record: BatteryRecord)

    /** 结束进行中的充电会话 */
    @Query(
        "UPDATE battery_records SET chargeEndTime = :endTime, battery = :afterBattery, " +
            "endTempC = :endTempC, endWatts = :endWatts WHERE id = :id"
    )
    suspend fun finishSession(
        id: Long,
        endTime: Long,
        afterBattery: Int,
        endTempC: Double = 0.0,
        endWatts: Double = 0.0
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
}
