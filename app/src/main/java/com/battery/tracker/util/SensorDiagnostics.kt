package com.battery.tracker.util

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import java.io.File

/**
 * 读数自检：把每一路可能的来源原样打出来。
 * 不同品牌（真我/OPPO/三星/荣耀…）给电流的方式差别很大，
 * 与其猜，不如让用户把这份报告发出来，一眼就能定位到底是哪一层被挡了。
 */
object SensorDiagnostics {

    private fun readRaw(file: File): String {
        return try {
            if (!file.exists()) "不存在"
            else {
                val t = file.readText().trim()
                if (t.isEmpty()) "空" else t
            }
        } catch (e: Throwable) {
            // SELinux / 权限挡住的时候能直接看出来
            "读取失败（" + (e.javaClass.simpleName) + "）"
        }
    }

    private fun intProp(bm: BatteryManager, key: Int): String =
        runCatching { bm.getIntProperty(key).toString() }.getOrElse { "异常：" + it.javaClass.simpleName }

    private fun longProp(bm: BatteryManager, key: Int): String =
        runCatching { bm.getLongProperty(key).toString() }.getOrElse { "异常：" + it.javaClass.simpleName }

    private fun render(value: Double?, unit: String, digits: Int = 2): String =
        if (value == null) "读不到" else ("%." + digits + "f " + unit).format(value)

    fun report(context: Context): String {
        val sb = StringBuilder()

        sb.append("机型：").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            .append("（").append(Build.BRAND).append("）\n")
        sb.append("系统：Android ").append(Build.VERSION.RELEASE)
            .append(" / SDK ").append(Build.VERSION.SDK_INT).append('\n')

        // ---- 第一路：BatteryManager ----
        sb.append("\n【BatteryManager】\n")
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        if (bm == null) {
            sb.append("取不到 BatteryManager\n")
        } else {
            sb.append("CURRENT_NOW(int)  = ")
                .append(intProp(bm, BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)).append('\n')
            sb.append("CURRENT_NOW(long) = ")
                .append(longProp(bm, BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)).append('\n')
            sb.append("CURRENT_AVG(long)= ")
                .append(longProp(bm, BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)).append('\n')
            sb.append("CHARGE_COUNTER   = ")
                .append(longProp(bm, BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)).append('\n')
            sb.append("CAPACITY         = ")
                .append(intProp(bm, BatteryManager.BATTERY_PROPERTY_CAPACITY)).append('\n')
        }

        // ---- 第二路：电池广播 ----
        sb.append("\n【电池广播】\n")
        val intent: Intent? = try {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Throwable) {
            null
        }
        if (intent == null) {
            sb.append("拿不到 ACTION_BATTERY_CHANGED\n")
        } else {
            sb.append("EXTRA_VOLTAGE     = ")
                .append(intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, Int.MIN_VALUE)).append(" mV\n")
            sb.append("EXTRA_TEMPERATURE = ")
                .append(intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)).append(" (0.1℃)\n")
            sb.append("EXTRA_LEVEL/SCALE = ")
                .append(intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)).append(" / ")
                .append(intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)).append('\n')
            sb.append("EXTRA_STATUS/PLUG= ")
                .append(intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)).append(" / ")
                .append(intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)).append('\n')
        }

        // ---- 第三路：内核节点 ----
        sb.append("\n【/sys/class/power_supply】\n")
        val root = File("/sys/class/power_supply")
        val dirs = try {
            root.listFiles()?.filter { it.isDirectory }.orEmpty()
        } catch (_: Throwable) {
            emptyList()
        }
        if (dirs.isEmpty()) {
            sb.append("列不出目录（可能没有权限）\n")
        } else {
            dirs.forEach { dir ->
                sb.append('[').append(dir.name).append("]\n")
                listOf(
                    "type", "status", "capacity",
                    "current_now", "current_avg",
                    "voltage_now", "temp", "battery_temp"
                ).forEach { name ->
                    sb.append("  ").append(name).append(" = ")
                        .append(readRaw(File(dir, name))).append('\n')
                }
            }
        }

        // ---- 屏幕 / 解锁状态：亮屏使用时间靠它识别 ----
        sb.append("\n【屏幕与解锁状态（亮屏使用时间测试）】\n")
        val pm = ScreenState.powerManager(context)
        val km = ScreenState.keyguardManager(context)
        sb.append("PowerManager.isInteractive  = ")
            .append(if (pm == null) "取不到 PowerManager" else pm.isInteractive.toString()).append('\n')
        sb.append("Keyguard.isKeyguardLocked   = ")
            .append(if (km == null) "取不到 KeyguardManager" else km.isKeyguardLocked.toString()).append('\n')
        sb.append("Keyguard.isDeviceLocked     = ")
            .append(if (km == null) "取不到 KeyguardManager" else km.isDeviceLocked.toString()).append('\n')
        sb.append("判定                        = ")
            .append(
                when {
                    !ScreenState.isSupported(context) -> "本机缺少系统服务，无法统计亮屏时长"
                    ScreenState.isScreenOnUnlocked(context) -> "亮屏且已解锁（此刻会计入亮屏使用）"
                    ScreenState.isInteractive(context) -> "亮屏但仍在锁屏（不计入亮屏使用）"
                    else -> "熄屏（不计入亮屏使用）"
                }
            ).append('\n')
        sb.append("说明：耗电采样时只要判定为「亮屏且已解锁」，这一段就累计为亮屏使用时间。\n")

        // ---- 结论：App 最终算出来的值 ----
        sb.append("\n【App 解析结果】\n")
        val once = readBatteryOnce(context)
        sb.append("电量     = ").append(once.percent).append("%\n")
        sb.append("充电状态 = ").append(if (once.charging) "充电中" else "未充电")
            .append(" / 插电=").append(once.plugged).append('\n')
        sb.append("电流     = ").append(render(once.currentA, "A", 3)).append('\n')
        sb.append("功率     = ").append(render(once.watts, "W", 2)).append('\n')
        sb.append("温度     = ").append(render(once.tempC, "℃", 1)).append('\n')
        sb.append("亮屏解锁 = ").append(if (ScreenState.isScreenOnUnlocked(context)) "是" else "否")
            .append("（可识别=").append(ScreenState.isSupported(context)).append("）\n")
        sb.append("\n如果上面三路里有值、结论却是「读不到」，把这份报告发出来即可定位。")

        return sb.toString()
    }

    /** 给 UI 用的短摘要 */
    fun quickLine(context: Context): String {
        val b = readBatteryOnce(context)
        val parts = ArrayList<String>()
        parts += if (b.currentA != null) "电流 " + render(b.currentA, "A", 3) else "电流读不到"
        parts += if (b.watts != null) render(b.watts, "W", 1) else "功率读不到"
        parts += if (b.tempC != null) render(b.tempC, "℃", 1) else "温度读不到"
        return parts.joinToString(" · ")
    }
}
