package com.battery.tracker.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 本机电池状态（安卓标准 BatteryManager + sysfs 兜底，各家机型通用） */
data class DeviceBattery(
    val percent: Int = -1,
    val charging: Boolean = false,
    val plugged: Boolean = false,
    /** 电池温度（℃），null 表示设备不提供 */
    val tempC: Double? = null,
    /** 系统实时功耗（W）：正数为充电功率，负数为放电功率（耗电），null 表示读不到 */
    val watts: Double? = null,
    /** 充电电流（A，绝对值），null 表示设备不提供 */
    val currentA: Double? = null,
    /** 电量计累计电量（µAh），null 表示设备不提供 */
    val chargeCounterUAh: Long? = null
) {
    val available: Boolean get() = percent in 0..100
}

fun parseBattery(intent: Intent?): DeviceBattery {
    if (intent == null) return DeviceBattery()
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
    val percent = if (level >= 0 && scale > 0) level * 100 / scale else -1
    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
    val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
        status == BatteryManager.BATTERY_STATUS_FULL
    val tempRaw = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
    val temp = normalizeTempC(tempRaw.toLong(), fromBroadcast = true)
    return DeviceBattery(percent, charging, plugged != 0, temp)
}

// ======================================================================
// 各品牌差异都在这里：单位不统一、有的只给 mA、有的干脆不给。
// ======================================================================

/**
 * 电流归一化成安培。
 * 现实里同一台手机可能报三种单位：µA（1A = 1_000_000）、mA（1A = 1_000）、极少数直接给 A。
 * 用数量级判断：≥ 100000 按 µA，100 ~ 100000 按 mA。
 */
private fun normalizeCurrentA(raw: Long?): Double? {
    if (raw == null || raw == Long.MIN_VALUE || raw == Int.MIN_VALUE.toLong()) return null
    val abs = kotlin.math.abs(raw)
    if (abs < 100L) return null // 0，或者小到没有参考意义
    val amp = if (abs >= 100_000L) abs / 1_000_000.0 else abs / 1_000.0
    // 手机充电电流现实范围 0.02A ~ 20A，超出视为异常值
    return amp.takeIf { it in 0.02..20.0 }
}

/** 电压归一化成伏特：µV / mV / V 三种写法都见过，按数量级和时间范围一起判 */
private fun normalizeVoltageV(raw: Long?): Double? {
    if (raw == null || raw == 0L || raw == Long.MIN_VALUE) return null
    val abs = kotlin.math.abs(raw)
    val volt = when {
        abs >= 1_000_000L -> abs / 1_000_000.0 // µV
        abs >= 1_000L -> abs / 1_000.0          // mV
        else -> abs.toDouble()                  // V
    }
    // 手机电池工作电压大致 3.0 ~ 5.0V，超出说明单位判错了
    return volt.takeIf { it in 2.5..5.5 }
}

/**
 * 温度归一化成 ℃。
 * 广播里的 EXTRA_TEMPERATURE 固定是 0.1℃；sysfs 的 temp 大多是 0.1℃，
 * 也有直接写 ℃ 的，所以按数值大小判：≥100 当 0.1℃ 处理。
 */
private fun normalizeTempC(raw: Long?, fromBroadcast: Boolean = false): Double? {
    if (raw == null || raw == Long.MIN_VALUE || raw == 0L) return null
    val value = if (fromBroadcast || kotlin.math.abs(raw) >= 100L) raw / 10.0 else raw.toDouble()
    return value.takeIf { it in -20.0..90.0 }
}

/**
 * 直接读内核节点（/sys/class/power_supply）。
 * 有些厂商不实现 BatteryManager 的 CURRENT_NOW，但内核节点是有值的；
 * 反过来也有机型节点读不到，所以两路都试，谁能给就用谁。
 * 路径只在第一次用时探测，之后每秒读文件，成本可以忽略。
 */
private object SysfsProbe {

    private val root = File("/sys/class/power_supply")

    @Volatile private var currentFile: File? = null
    @Volatile private var voltageFile: File? = null
    @Volatile private var tempFile: File? = null
    @Volatile private var resolved = false

    private fun readLong(file: File?): Long? {
        if (file == null) return null
        return try {
            val text = file.readText().trim()
            text.toLongOrNull() ?: text.toDoubleOrNull()?.toLong()
        } catch (_: Throwable) {
            null
        }
    }

    private fun rank(dir: File): Int {
        val n = dir.name.lowercase()
        return when {
            n == "battery" -> 0
            n.contains("battery") -> 1
            n.contains("bms") -> 2
            n.startsWith("batt") -> 3
            n.contains("charge") -> 4
            else -> 5
        }
    }

    @Synchronized
    private fun resolve() {
        if (resolved) return
        val dirs = try {
            root.listFiles()?.filter { it.isDirectory }.orEmpty().sortedBy { rank(it) }
        } catch (_: Throwable) {
            emptyList()
        }

        fun firstReadable(names: List<String>): File? {
            dirs.forEach { dir ->
                names.forEach { name ->
                    val f = File(dir, name)
                    if (readLong(f) != null) return f
                }
            }
            return null
        }

        currentFile = firstReadable(listOf("current_now", "current_avg", "Battery Current Now"))
        voltageFile = firstReadable(listOf("voltage_now", "voltage_avg"))
        tempFile = firstReadable(listOf("temp", "battery_temp", "temp_now", "Battery Temperature"))
        resolved = true
    }

    fun currentA(): Double? {
        resolve()
        return normalizeCurrentA(readLong(currentFile))
    }

    fun voltageV(): Double? {
        resolve()
        return normalizeVoltageV(readLong(voltageFile))
    }

    fun tempC(): Double? {
        resolve()
        return normalizeTempC(readLong(tempFile))
    }
}

/** BatteryManager 标准接口，先 long 版再 int 版，最后用平均值兜底 */
private fun managerCurrentA(context: Context): Double? {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return null

    runCatching { bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) }
        .getOrNull()
        ?.let { normalizeCurrentA(it)?.let { a -> return a } }

    runCatching { bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) }
        .getOrNull()
        ?.let { normalizeCurrentA(it.toLong())?.let { a -> return a } }

    // 有些 ROM 只实现平均值
    runCatching { bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE) }
        .getOrNull()
        ?.let { normalizeCurrentA(it)?.let { a -> return a } }

    return null
}

/**
 * 系统实时功耗（W）与电流（A），**功率带方向**：充电为正，耗电为负。
 *
 * 读数来源按顺序尝试：
 * 1) BatteryManager 的 CURRENT_NOW（long / int / 平均值）；
 * 2) 内核节点 /sys/class/power_supply 下各目录。
 * 电压同理（广播的 EXTRA_VOLTAGE → 内核节点）。
 * 电压拿不到时只返回电流、不给功率 —— 不用 4.35V 这类假设值凑数。
 */
fun readPower(context: Context, voltageMv: Int, charging: Boolean): Pair<Double?, Double?> {
    val current = managerCurrentA(context) ?: SysfsProbe.currentA()
    val voltage = normalizeVoltageV(voltageMv.toLong()) ?: SysfsProbe.voltageV()
    if (current == null) return null to null
    if (voltage == null) return null to current
    val magnitude = current * voltage
    if (magnitude <= 0.02 || magnitude > 60.0) return null to current
    return (if (charging) magnitude else -magnitude) to current
}

/**
 * 电量计累计电量（µAh）。
 * 与百分比不同，它靠库仑积分维护、不经取整，是唯一能拿来当「绝对标尺」的量。
 * 有些 ROM 把 CHARGE_COUNTER 报成 Long.MIN_VALUE 之类的哨兵值，一律当不可用。
 */
fun readChargeCounterUAh(context: Context): Long? {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return null
    val v = runCatching {
        bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
    }.getOrNull()
    if (v != null && v > 0L && v != Long.MIN_VALUE) return v
    // 少数机型 long 通道坏、int 通道正常，退回 int 再试一次
    val i = runCatching {
        bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
    }.getOrNull()
    if (i != null && i > 0 && i != Int.MAX_VALUE && i != Int.MIN_VALUE) return i.toLong()
    return null
}

/** 完整读一次：电量、充电状态、温度、实时功耗、充电电流 */
fun readBatteryOnce(context: Context): DeviceBattery {
    val intent = try {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    } catch (_: Throwable) {
        null
    }
    return readFrom(context, intent)
}

/** 从一次电池广播里解出全部字段，广播缺的（温度、电压）用内核节点补 */
fun readFrom(context: Context, intent: Intent?): DeviceBattery {
    val battery = parseBattery(intent)
    val voltage = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
    val (watts, currentA) = readPower(context, voltage, battery.charging)
    val temp = battery.tempC ?: SysfsProbe.tempC()
    return battery.copy(
        tempC = temp,
        watts = watts,
        currentA = currentA,
        chargeCounterUAh = readChargeCounterUAh(context)
    )
}

/**
 * 界面实时电池状态：只在前台可见（STARTED）时每秒读一次。
 * App 切到后台就注销广播、停掉 1 秒轮询，不在后台空转 CPU；回到前台立即恢复。
 */
@Composable
fun rememberDeviceBattery(): DeviceBattery {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var state by remember { mutableStateOf(readBatteryOnce(context)) }
    DisposableEffect(lifecycleOwner) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        var receiver: BroadcastReceiver? = null
        var job: Job? = null

        fun start() {
            if (receiver == null) {
                val r = object : BroadcastReceiver() {
                    override fun onReceive(c: Context?, intent: Intent?) {
                        if (intent != null) state = readFrom(context, intent)
                    }
                }
                val sticky = context.registerReceiver(r, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                if (sticky != null) state = readFrom(context, sticky)
                receiver = r
            }
            if (job?.isActive != true) {
                job = scope.launch {
                    while (isActive) {
                        delay(1000L)
                        val cur = state
                        // 每秒完整读一次（功耗是瞬时值），读文件放 IO，别占主线程
                        val fresh = withContext(Dispatchers.IO) { readBatteryOnce(context) }
                        // data class 相等时不会触发重组
                        if (fresh != cur) state = fresh
                    }
                }
            }
        }

        fun stop() {
            job?.cancel()
            job = null
            receiver?.let { try { context.unregisterReceiver(it) } catch (_: Throwable) { } }
            receiver = null
        }

        val observer = LifecycleEventObserver { _, _ ->
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) start() else stop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) start()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            stop()
            scope.cancel()
        }
    }
    return state
}

/** 带方向的功耗文本：正为充电，负为耗电 */
fun formatWattsSigned(w: Double?): String {
    if (w == null) return "--"
    val v = "%.1f".format(kotlin.math.abs(w))
    return if (w >= 0) "+$v W 充电" else "-$v W 耗电"
}

/** 带符号的纯数值（用于图表/记录） */
fun formatWattsValue(w: Double): String {
    val v = "%.1f".format(kotlin.math.abs(w))
    return if (w >= 0) "+$v W" else "-$v W"
}
