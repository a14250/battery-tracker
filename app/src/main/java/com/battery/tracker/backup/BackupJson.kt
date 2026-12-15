package com.battery.tracker.backup

import com.battery.tracker.data.BatteryDao
import com.battery.tracker.data.BatteryRecord
import com.battery.tracker.data.ChargeSample
import com.battery.tracker.data.Device
import org.json.JSONArray
import org.json.JSONObject

/**
 * 备份文件结构（schema 3）。
 *
 * 用「设备名 + 类型」当跨机型的关联键，不用数据库自增 id；
 * 每条充电记录下挂它自己的采样点，恢复后曲线能直接画出来。
 * 采样点用紧凑数组 [时间戳, 功率, 电流, 温度] 存，一万个点也就几百 KB。
 */
object BackupJson {

    const val SCHEMA = 3
    const val FILE_PREFIX = "battery-backup-"

    data class Counts(
        val devices: Int,
        val records: Int,
        val samples: Int = 0
    ) {
        override fun toString(): String =
            if (samples > 0) "$devices 台设备、$records 条记录、$samples 个采样点"
            else "$devices 台设备、$records 条记录"
    }

    data class ExportResult(val json: String, val counts: Counts)

    suspend fun export(dao: BatteryDao, includeSamples: Boolean = true): ExportResult {
        val devices = dao.devicesOnce()
        val records = dao.recordsOnce()
        val root = JSONObject()
        root.put("app", "battery_tracker")
        root.put("schema", SCHEMA)
        root.put("exportedAt", System.currentTimeMillis())
        root.put("includesSamples", includeSamples)

        val deviceArr = JSONArray()
        devices.forEach { d ->
            deviceArr.put(JSONObject().apply {
                put("name", d.name)
                put("type", d.type)
                put("capacityMah", d.capacityMah)
                put("healthPercent", d.healthPercent)
            })
        }
        root.put("devices", deviceArr)

        val recordArr = JSONArray()
        var sampleCount = 0
        records.forEach { r ->
            val device = devices.firstOrNull { it.id == r.deviceId } ?: return@forEach
            val o = JSONObject().apply {
                put("device", device.name)
                put("type", device.type)
                put("start", r.chargeStartTime)
                put("end", r.chargeEndTime)
                put("before", r.beforeBattery)
                put("after", r.afterBattery)
            }
            if (includeSamples) {
                val samples = dao.samplesOf(r.id)
                if (samples.isNotEmpty()) {
                    val arr = JSONArray()
                    samples.forEach { s ->
                        arr.put(
                            JSONArray().apply {
                                put(s.ts)
                                put(round(s.watts))
                                put(round(s.currentA))
                                put(round(s.tempC))
                                put(s.percent)
                                put(s.chargeCounterUAh)
                            }
                        )
                    }
                    o.put("samples", arr)
                    sampleCount += samples.size
                }
            }
            recordArr.put(o)
        }
        root.put("records", recordArr)
        return ExportResult(
            root.toString(2),
            Counts(devices.size, recordArr.length(), sampleCount)
        )
    }

    private fun round(v: Double): Double = Math.round(v * 100.0) / 100.0

    /** 合并导入：设备按名字复用，记录按（设备名、开始、结束）去重 */
    suspend fun import(dao: BatteryDao, json: String): Counts {
        val root = JSONObject(json)
        if (root.optString("app") != "battery_tracker") {
            throw IllegalArgumentException("不是本应用的备份文件")
        }
        val deviceArr = root.optJSONArray("devices") ?: JSONArray()
        val existing = dao.devicesOnce().toMutableList()
        var deviceAdded = 0
        val byName = HashMap<String, Long>()
        existing.forEach { byName[it.name + "|" + it.type] = it.id }

        for (i in 0 until deviceArr.length()) {
            val o = deviceArr.optJSONObject(i) ?: continue
            val name = o.optString("name").ifBlank { "未命名设备" }
            val type = o.optString("type", "phone")
            val key = name + "|" + type
            val capacity = o.optInt("capacityMah", 0)
            val health = o.optInt("healthPercent", 100).coerceIn(1, 100)
            val existingId = byName[key]
            if (existingId == null) {
                val id = dao.insertDevice(
                    Device(name = name, type = type, capacityMah = capacity, healthPercent = health)
                )
                byName[key] = id
                deviceAdded++
            } else {
                // 老记录没填容量时，用备份里的补上
                val dev = existing.firstOrNull { it.id == existingId }
                if (dev != null && dev.capacityMah <= 0 && capacity > 0) {
                    dao.updateDevice(dev.copy(capacityMah = capacity, healthPercent = health))
                }
            }
        }

        val recordArr = root.optJSONArray("records") ?: JSONArray()
        val current = dao.recordsOnce().toMutableList()
        val seen = HashSet<String>()
        current.forEach { r ->
            val devName = existing.firstOrNull { it.id == r.deviceId }?.name ?: ""
            seen.add(devName + "|" + r.chargeStartTime + "|" + r.chargeEndTime)
        }

        var recordAdded = 0
        var sampleAdded = 0
        for (i in 0 until recordArr.length()) {
            val o = recordArr.optJSONObject(i) ?: continue
            val name = o.optString("device")
            val type = o.optString("type", "phone")
            val deviceId = byName[name + "|" + type] ?: byName[name + "|phone"] ?: continue
            val start = o.optLong("start", 0L)
            val end = o.optLong("end", 0L)
            val key = name + "|" + start + "|" + end
            if (seen.contains(key)) continue
            seen.add(key)
            val newId = dao.insertRecord(
                BatteryRecord(
                    deviceId = deviceId,
                    chargeEndTime = end,
                    afterBattery = o.optInt("after", 0),
                    chargeStartTime = start,
                    beforeBattery = o.optInt("before", 0)
                )
            )
            recordAdded++

            // 采样点跟着记录一起恢复，曲线才有线可画
            val sampleArr = o.optJSONArray("samples") ?: continue
            val batch = ArrayList<ChargeSample>(sampleArr.length())
            for (j in 0 until sampleArr.length()) {
                val quad = sampleArr.optJSONArray(j) ?: continue
                val ts = quad.optLong(0, 0L)
                if (ts <= 0L) continue
                batch.add(
                    ChargeSample(
                        sessionId = newId,
                        deviceId = deviceId,
                        ts = ts,
                        percent = quad.optInt(4, 0),
                        watts = quad.optDouble(1, 0.0),
                        tempC = quad.optDouble(3, 0.0),
                        currentA = quad.optDouble(2, 0.0),
                        // 老备份没有第 6 列，optLong 会回落到 0（当作未采集）
                        chargeCounterUAh = quad.optLong(5, 0L)
                    )
                )
            }
            if (batch.isNotEmpty()) {
                // 分批写入，避免一次事务塞进上万行
                batch.chunked(500).forEach { dao.insertSamples(it) }
                sampleAdded += batch.size
            }
        }
        return Counts(deviceAdded, recordAdded, sampleAdded)
    }
}
