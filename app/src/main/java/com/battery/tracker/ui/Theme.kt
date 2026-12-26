package com.battery.tracker.ui

import android.content.Context
import android.os.PowerManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/*
 * 视觉语言（Liquid Glass v3.0 统一 token）：
 *   内容层：ground 分组底色 + 实心 surface 卡片（+ 细描边 / 柔和投影），正文全部落在实心面上；
 *   功能层：只有悬浮在内容之上的条、按钮、弹层用玻璃 —— 玻璃主体 72% 不透明、thick 92% 起，
 *           配「左上最亮 → 两侧变淡 → 右下回光」的 1dp 渐变 rim、顶部内高光与柔和外阴影。
 *   颜色：黑白灰为骨架，tint 每屏只给一个主体动作；深色/浅色是同一结构的镜像。
 *
 * 注：本工程 compileSdk 34 / Compose 1.6.8，无法引入要求 Compose 1.9+ 的 Backdrop / Haze 2.x，
 *     因此玻璃按规范「无模糊条件」的降级配方实现：thick 近实色 + 渐变 rim + 内高光 + 阴影，不做实时背景模糊。
 */

data class MonoPalette(
    val isDark: Boolean,
    /** 页面分组底色（--lg-ground） */
    val ground: Color,
    val bgTop: Color,
    val bgBottom: Color,
    val ink: Color,
    /** 内容层卡片（--lg-surface） */
    val surface: Color,
    /** 控件槽 / 次级填充（分段轨道、输入底、进度槽） */
    val surfaceElevated: Color,
    /** 更「重」的实心面：Dialog */
    val surfaceSolid: Color,
    /** 主文本（--lg-label） */
    val label: Color,
    /** 次级文本（--lg-label-2） */
    val secondary: Color,
    /** 三级文本 / 占位 */
    val tertiary: Color,
    /** 发丝分隔线（--lg-separator） */
    val separator: Color,
    /** 唯一强调色：图标 / 选中态 / 小字（--lg-tint） */
    val accent: Color,
    val onAccent: Color,
    /** 实心强调按钮底色：浅色用 #0066CC 保证白字对比度 ≥ 4.5:1 */
    val accentFill: Color,
    /** 正向：充好、健康、完成 */
    val positive: Color,
    /** 提醒：电量偏低、温度偏高 */
    val warning: Color,
    /** 危险：极低电量、删除 */
    val critical: Color,
    val glow: Color,
    val shadowAmbient: Color,
    val shadowSpot: Color,
    // ---- Liquid Glass 材质 token（--lg-glass / --lg-rim-* / --lg-sheen / --lg-shadow） ----
    /** regular 玻璃主体：rgba(252,252,254,.72) / rgba(38,38,43,.72) */
    val glass: Color,
    /** thick：降低透明度 / 省电模式下的近实色玻璃 ≥ 92% */
    val glassThick: Color,
    /** 左上 rim 高光 */
    val rim1: Color,
    /** 侧边 rim（弱） */
    val rim2: Color,
    /** 右下 rim 回光 */
    val rim3: Color,
    /** 顶部 sheen 强度 0.30 / 0.15 */
    val sheen: Float,
    /** 玻璃外阴影（柔和的一层） */
    val glassShadow: Color
)

val DarkPalette = MonoPalette(
    isDark = true,
    ground = Color(0xFF131316),
    bgTop = Color(0xFF17171B),
    bgBottom = Color(0xFF101013),
    ink = Color(0xFF131316),
    surface = Color(0xFF1D1D20),
    surfaceElevated = Color(0xFF2C2C2E),
    surfaceSolid = Color(0xFF17171A),
    label = Color(0xFFF5F5F7),
    secondary = Color(0xFF9B9BA1),
    tertiary = Color(0xFF6E6E73),
    separator = Color(0x1CFFFFFF),
    accent = Color(0xFF4DA3FF),
    onAccent = Color(0xFFFFFFFF),
    accentFill = Color(0xFF0A84FF),
    positive = Color(0xFF30D158),
    warning = Color(0xFFFF9F0A),
    critical = Color(0xFFFF4245),
    glow = Color(0xFFFFFFFF),
    shadowAmbient = Color(0x33000000),
    shadowSpot = Color(0x66000000),
    glass = Color(0xB826262B),
    glassThick = Color(0xF0202024),
    rim1 = Color(0x6BFFFFFF),
    rim2 = Color(0x0FFFFFFF),
    rim3 = Color(0x33FFFFFF),
    sheen = 0.15f,
    glassShadow = Color(0x8C000000)
)

val LightPalette = MonoPalette(
    isDark = false,
    ground = Color(0xFFF2F2F7),
    bgTop = Color(0xFFF8F8FB),
    bgBottom = Color(0xFFF2F2F7),
    ink = Color(0xFFF2F2F7),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFE9E9EE),
    surfaceSolid = Color(0xFFFFFFFF),
    label = Color(0xFF1D1D1F),
    secondary = Color(0xFF6E6E73),
    tertiary = Color(0xFF9A9AA0),
    separator = Color(0x213C3C43),
    accent = Color(0xFF0088FF),
    onAccent = Color(0xFFFFFFFF),
    accentFill = Color(0xFF0066CC),
    positive = Color(0xFF248A3D),
    warning = Color(0xFFC93400),
    critical = Color(0xFFFF383C),
    glow = Color(0xFF000000),
    shadowAmbient = Color(0x14000000),
    shadowSpot = Color(0x22000000),
    glass = Color(0xB8FCFCFE),
    glassThick = Color(0xEBFCFCFE),
    rim1 = Color(0xE6FFFFFF),
    rim2 = Color(0x29FFFFFF),
    rim3 = Color(0x8CFFFFFF),
    sheen = 0.30f,
    glassShadow = Color(0x1A000000)
)

val LocalMono = staticCompositionLocalOf { DarkPalette }

/**
 * 「降低透明度」降级开关：省电模式视为用户希望少用视觉效果 —— 玻璃退回 thick 近实色并去掉 sheen，
 * 同屏所有玻璃共享这一判定，避免一部分玻璃、一部分塑料。
 */
val LocalReduceTransparency = staticCompositionLocalOf { false }

/**
 * 「减少动态效果」：系统把动画时长缩放设为 0（开发者选项 / 无障碍里关掉动画）时为 true。
 * 打开后所有位移改用淡入淡出、弹簧改成 snap、呼吸点与拉伸全部停用；
 * 页面结构不变，功能一样能用。
 */
val LocalReduceMotion = staticCompositionLocalOf { false }

private fun isReduceMotion(context: Context): Boolean = runCatching {
    android.provider.Settings.Global.getFloat(
        context.contentResolver,
        android.provider.Settings.Global.ANIMATOR_DURATION_SCALE
    ) == 0f
}.getOrDefault(false)

private fun isPowerSave(context: Context): Boolean = runCatching {
    (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isPowerSaveMode
}.getOrDefault(false)

// 旧名称全部保留并由调色板驱动，各页面不必逐处改色
val GlassText: Color
    @Composable get() = LocalMono.current.label

val TextSecondary: Color
    @Composable get() = LocalMono.current.secondary

val TextTertiary: Color
    @Composable get() = LocalMono.current.tertiary

val AccentCyan: Color
    @Composable get() = LocalMono.current.accent

val AccentViolet: Color
    @Composable get() = LocalMono.current.secondary

val AccentMint: Color
    @Composable get() = LocalMono.current.positive

val WarnRed: Color
    @Composable get() = LocalMono.current.critical

val WarnOrange: Color
    @Composable get() = LocalMono.current.warning

val AppleSeparator: Color
    @Composable get() = LocalMono.current.separator

val AppleSurface: Color
    @Composable get() = LocalMono.current.surface

val AppleSurfaceElevated: Color
    @Composable get() = LocalMono.current.surfaceElevated

val AppleSurfaceSolid: Color
    @Composable get() = LocalMono.current.surfaceSolid

val InkDeep: Color
    @Composable get() = LocalMono.current.ink

val BgTop: Color
    @Composable get() = LocalMono.current.bgTop

val BgBottom: Color
    @Composable get() = LocalMono.current.bgBottom

val OnAccent: Color
    @Composable get() = LocalMono.current.onAccent

val AppleShadowAmbient: Color
    @Composable get() = LocalMono.current.shadowAmbient

val AppleShadowSpot: Color
    @Composable get() = LocalMono.current.shadowSpot

// 图表曾用的彩色语义，单色化后按亮度区分
val SysBlue: Color
    @Composable get() = LocalMono.current.accent

val SysTeal: Color
    @Composable get() = LocalMono.current.secondary

val SysGreen: Color
    @Composable get() = LocalMono.current.positive

val SysOrange: Color
    @Composable get() = LocalMono.current.warning

val SysYellow: Color
    @Composable get() = LocalMono.current.warning

val SysPink: Color
    @Composable get() = LocalMono.current.secondary

val SysPurple: Color
    @Composable get() = LocalMono.current.secondary

/** 设备统一用强调色，靠位置和名称区分，不再让每台设备各染一色 */
@Composable
fun deviceAccent(deviceId: Long): Color = LocalMono.current.accent

/** 电量只在需要提醒时才变色，正常电量用强调色 */
@Composable
fun batteryColor(percent: Int): Color = when {
    percent <= 15 -> LocalMono.current.critical
    percent <= 35 -> LocalMono.current.warning
    else -> LocalMono.current.accent
}

val TitleStyle: TextStyle
    @Composable get() = rememberTitle()

val SectionStyle: TextStyle
    @Composable get() = rememberSection()

val BodyStyle: TextStyle
    @Composable get() = rememberBody()

val FootnoteStyle: TextStyle
    @Composable get() = rememberFootnote()

@Composable
private fun rememberTitle(): TextStyle {
    val p = LocalMono.current
    return remember(p) {
        TextStyle(
            color = p.label,
            fontSize = 30.sp,
            lineHeight = 36.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.6).sp
        )
    }
}

@Composable
private fun rememberSection(): TextStyle {
    val p = LocalMono.current
    return remember(p) {
        TextStyle(
            color = p.secondary,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.2.sp
        )
    }
}

@Composable
private fun rememberBody(): TextStyle {
    val p = LocalMono.current
    return remember(p) {
        TextStyle(
            color = p.label,
            fontSize = 15.sp,
            lineHeight = 21.sp,
            fontWeight = FontWeight.Normal,
            letterSpacing = 0.sp
        )
    }
}

@Composable
private fun rememberFootnote(): TextStyle {
    val p = LocalMono.current
    return remember(p) {
        TextStyle(
            color = p.secondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Normal,
            letterSpacing = 0.1.sp
        )
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val p = if (dark) DarkPalette else LightPalette
    val context = LocalContext.current
    // 省电模式 / 系统关闭动画（ANIMATOR_DURATION_SCALE == 0）都视为「少用效果」
    val reduceTransparency = remember { isPowerSave(context) }
    val reduceMotion = remember { isReduceMotion(context) }

    // colorScheme 只按明暗构建一次，避免每次重组都重建 Material 的默认样式表
    val scheme = remember(dark) {
        if (dark) {
            darkColorScheme(
                primary = p.accent,
                onPrimary = p.onAccent,
                secondary = p.secondary,
                background = p.ink,
                onBackground = p.label,
                surface = p.surface,
                onSurface = p.label,
                surfaceVariant = p.surfaceElevated,
                onSurfaceVariant = p.secondary,
                error = p.label,
                outline = p.separator
            )
        } else {
            lightColorScheme(
                primary = p.accent,
                onPrimary = p.onAccent,
                secondary = p.secondary,
                background = p.ink,
                onBackground = p.label,
                surface = p.surface,
                onSurface = p.label,
                surfaceVariant = p.surfaceElevated,
                onSurfaceVariant = p.secondary,
                error = p.label,
                outline = p.separator
            )
        }
    }

    // 不做整屏淡入淡出：深色切换会重建 Activity，过渡交给窗口层做（见 MainActivity）
    CompositionLocalProvider(
        LocalMono provides p,
        LocalReduceTransparency provides reduceTransparency,
        LocalReduceMotion provides reduceMotion
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}