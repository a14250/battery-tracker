package com.battery.tracker.util

import android.content.Context
import android.graphics.Bitmap
import java.io.File
import java.io.FileOutputStream

/**
 * 设备图标仓库：
 * - 默认图标库（内置 emoji 图标，按 key 取）；
 * - 用户导入的自定义图标：裁剪成 256×256 PNG 存在 filesDir/device_icons/ 下，自动持久化，
 *   图标文件名写入 Device.iconFile；数据库里只存文件名，删文件前先检查是否存在。
 */
object DeviceIcons {

    data class BuiltIn(val key: String, val emoji: String, val label: String)

    /** 默认图标库（比原来只有 手机 / 手表 两种丰富一些） */
    val builtIns: List<BuiltIn> = listOf(
        BuiltIn("phone", "📱", "手机"),
        BuiltIn("watch", "⌚", "手表"),
        BuiltIn("earbuds", "🎧", "耳机"),
        BuiltIn("laptop", "💻", "电脑"),
        BuiltIn("camera", "📷", "相机"),
        BuiltIn("game", "🎮", "游戏机"),
        BuiltIn("powerbank", "🔋", "充电宝"),
        BuiltIn("speaker", "🔊", "音箱"),
        BuiltIn("mouse", "🖱", "鼠标"),
        BuiltIn("keyboard", "⌨", "键盘"),
        BuiltIn("flashlight", "🔦", "手电筒"),
        BuiltIn("car", "🚗", "汽车"),
        BuiltIn("bike", "🚲", "自行车"),
        BuiltIn("scooter", "🛴", "滑板车"),
        BuiltIn("bulb", "💡", "台灯"),
        BuiltIn("plug", "🔌", "插头"),
        BuiltIn("robot", "🤖", "机器人"),
        BuiltIn("gadget", "🧩", "其他设备")
    )

    private const val DIR_NAME = "device_icons"

    fun defaultKeyFor(type: String): String = when (type) {
        "phone" -> "phone"
        "watch" -> "watch"
        else -> "gadget"
    }

    /** 解析成实际展示的内置图标：指定 key 无效时退回按类型的默认图标 */
    fun resolveBuiltIn(key: String?, type: String): BuiltIn {
        val wanted = key?.takeIf { it.isNotBlank() } ?: defaultKeyFor(type)
        return builtIns.firstOrNull { it.key == wanted }
            ?: builtIns.firstOrNull { it.key == defaultKeyFor(type) }
            ?: builtIns.last()
    }

    private fun dir(context: Context): File {
        val d = File(context.filesDir, DIR_NAME)
        if (!d.exists()) d.mkdirs()
        return d
    }

    /** 自定义图标文件；文件不存在返回 null */
    fun fileOf(context: Context, fileName: String?): File? {
        if (fileName.isNullOrBlank()) return null
        // 只接受纯文件名，避免路径穿越
        if (fileName.contains('/') || fileName.contains('\\') || fileName.contains("..")) return null
        val f = File(dir(context), fileName)
        return if (f.exists() && f.length() > 0) f else null
    }

    /** 当前已导入的图标列表（按导入时间新→旧） */
    fun listImported(context: Context): List<String> {
        val files = dir(context).listFiles { f -> f.isFile && f.name.endsWith(".png", ignoreCase = true) }
        return files.orEmpty().sortedByDescending { it.lastModified() }.map { it.name }
    }

    /** 保存裁剪好的 256×256 图标，返回文件名 */
    fun saveIcon(context: Context, bitmap: Bitmap): String? {
        return runCatching {
            val name = "icon_${System.currentTimeMillis()}.png"
            val out = File(dir(context), name)
            FileOutputStream(out).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            name
        }.getOrNull()
    }

    fun deleteIcon(context: Context, fileName: String): Boolean {
        if (fileName.isBlank() || fileName.contains('/') || fileName.contains("..")) return false
        return runCatching { File(dir(context), fileName).delete() }.getOrDefault(false)
    }
}