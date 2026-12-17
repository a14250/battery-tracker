package com.battery.tracker.backup

import com.battery.tracker.data.BatteryDao
import com.battery.tracker.data.BatteryRecord
import com.battery.tracker.data.ChargeSample
import com.battery.tracker.data.DischargeRecord
import com.battery.tracker.data.DischargeSample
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
        val samples: Int = 0,
        val dischargeRecords: Int = 0
    ) {
        override fun toString(): String = buildString {
            append("$devices 台设备、$records 条记录")
            if (dischargeRecords > 0) append("、$dischargeRecords 条耗电记录")
            if (samples > 0) append("、$samples 个采样点")
        }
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
                put("chargedMah", round(r.chargedMah))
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

        // ---- 耗电记录 + 采样（没有也不影响老版本导入：读取时按可选数组处理） ----
        val disArr = JSONArray()
        var disSampleCount = 0
        dao.allDischargeRecordsOnce().forEach { r ->
            val device = devices.firstOrNull { it.id == r.deviceId } ?: return@forEach
            val o = JSONObject().apply {
                put("device", device.name)
                put("type", device.type)
                put("start", r.startTime)
                put("end", r.endTime)
                put("startPercent", r.startPercent)
                put("endPercent", r.endPercent)
                put("avgWatts", round(r.avgWatts))
                put("peakWatts", round(r.peakWatts))
                put("drainedMah", round(r.drainedMah))
                put("screenOnSec", r.screenOnSec)
                put("startCounterUAh", r.startCounterUAh)
                put("sampleCount", r.sampleCount)
            }
            if (includeSamples) {
                val samples = dao.dischargeSamplesOf(r.id)
                if (samples.isNotEmpty()) {
                    val arr = JSONArray()
                    samples.forEach { d ->
                        arr.put(
                            JSONArray().apply {
                                put(d.ts)
                                put(round(d.watts))
                                put(round(d.currentA))
                                put(round(d.tempC))
                                put(d.percent)
                                put(d.chargeCounterUAh)
                                put(if (d.screenOn) 1 else 0)
                            }
                        )
                    }
                    o.put("samples", arr)
                    disSampleCount += samples.size
                }
            }
            disArr.put(o)
        }
        root.put("dischargeRecords", disArr)

        return ExportResult(
            root.toString(2),
            Counts(devices.size, recordArr.length(), sampleCount + disSampleCount, disArr.length())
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
                    beforeBattery = o.optInt("before", 0),
                    chargedMah = o.optDouble("chargedMah", 0.0)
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
        // ---- 耗电记录（老备份没有这个数组，直接跳过） ----
        val disArr = root.optJSONArray("dischargeRecords") ?: JSONArray()
        val existingDis = dao.allDischargeRecordsOnce()
        val seenDis = HashSet<String>()
        existingDis.forEach { r ->
            val devName = existing.firstOrNull { it.id == r.deviceId }?.name ?: ""
            seenDis.add(devName + "|" + r.startTime + "|" + r.endTime)
        }
        var disAdded = 0
        for (i in 0 until disArr.length()) {
            val o = disArr.optJSONObject(i) ?: continue
            val name = o.optString("device")
            val type = o.optString("type", "phone")
            val deviceId = byName[name + "|" + type] ?: byName[name + "|phone"] ?: continue
            val start = o.optLong("start", 0L)
            val end = o.optLong("end", 0L)
            if (start <= 0L) continue
            val key = name + "|" + start + "|" + end
            if (seenDis.contains(key)) continue
            seenDis.add(key)
            val newId = dao.insertDischargeRecord(
                DischargeRecord(
                    deviceId = deviceId,
                    startTime = start,
                    endTime = end,
                    startPercent = o.optInt("startPercent", 0),
                    endPercent = o.optInt("endPercent", 0),
                    avgWatts = o.optDouble("avgWatts", 0.0),
                    peakWatts = o.optDouble("peakWatts", 0.0),
                    drainedMah = o.optDouble("drainedMah", 0.0),
                    screenOnSec = o.optLong("screenOnSec", 0L),
                    startCounterUAh = o.optLong("startCounterUAh", 0L),
                    sampleCount = o.optInt("sampleCount", 0)
                )
            )
            disAdded++
            val sampleArr = o.optJSONArray("samples") ?: continue
            val batch = ArrayList<DischargeSample>(sampleArr.length())
            for (j in 0 until sampleArr.length()) {
                val a = sampleArr.optJSONArray(j) ?: continue
                val ts = a.optLong(0, 0L)
                if (ts <= 0L) continue
                batch.add(
                    DischargeSample(
                        sessionId = newId,
                        deviceId = deviceId,
                        ts = ts,
                        watts = a.optDouble(1, 0.0),
                        currentA = a.optDouble(2, 0.0),
                        tempC = a.optDouble(3, 0.0),
                        percent = a.optInt(4, 0),
                        chargeCounterUAh = a.optLong(5, 0L),
                        screenOn = a.optInt(6, 0) == 1
                    )
                )
            }
            if (batch.isNotEmpty()) {
                batch.chunked(500).forEach { dao.insertDischargeSamples(it) }
                sampleAdded += batch.size
            }
        }
        return Counts(deviceAdded, recordAdded, sampleAdded, disAdded)
    }
}
