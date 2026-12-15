package com.battery.tracker.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/*
 * 视觉语言：黑白灰为骨架，少量强调色只承担语义（在做什么、是否正常）。
 * 1) 背景/卡片/文字遵守黑白灰阶，颜色只出现在按钮、选中态、电量与状态；
 * 2) 深色 / 浅色是同一套结构的两个镜像，系统切换主题即刻生效；
 * 3) 排版：大标题负字距，正文接近 0。
 */

data class MonoPalette(
    val isDark: Boolean,
    val bgTop: Color,
    val bgBottom: Color,
    val ink: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceSolid: Color,
    val label: Color,
    val secondary: Color,
    val tertiary: Color,
    val separator: Color,
    val accent: Color,
    val onAccent: Color,
    /** 正向：充好、健康、完成 */
    val positive: Color,
    /** 提醒：电量偏低、温度偏高 */
    val warning: Color,
    /** 危险：极低电量、删除 */
    val critical: Color,
    val glow: Color,
    val shadowAmbient: Color,
    val shadowSpot: Color
)

val DarkPalette = MonoPalette(
    isDark = true,
    bgTop = Color(0xFF121212),
    bgBottom = Color(0xFF000000),
    ink = Color(0xFF0A0A0A),
    surface = Color(0xFF1A1A1A),
    surfaceElevated = Color(0xFF282828),
    surfaceSolid = Color(0xFF111111),
    label = Color(0xFFFAFAFA),
    secondary = Color(0xFFB3B3B3),
    tertiary = Color(0xFF6E6E6E),
    separator = Color(0x1FFFFFFF),
    accent = Color(0xFF0A84FF),
    onAccent = Color(0xFFFFFFFF),
    positive = Color(0xFF30D158),
    warning = Color(0xFFFF9F0A),
    critical = Color(0xFFFF453A),
    glow = Color(0xFFFFFFFF),
    shadowAmbient = Color(0x33000000),
    shadowSpot = Color(0x66000000)
)

val LightPalette = MonoPalette(
    isDark = false,
    bgTop = Color(0xFFFFFFFF),
    bgBottom = Color(0xFFF2F2F7),
    ink = Color(0xFFF2F2F7),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFECECF0),
    surfaceSolid = Color(0xFFFFFFFF),
    label = Color(0xFF0A0A0A),
    secondary = Color(0xFF5C5C60),
    tertiary = Color(0xFF9A9AA0),
    separator = Color(0x1F000000),
    accent = Color(0xFF007AFF),
    onAccent = Color(0xFFFFFFFF),
    positive = Color(0xFF248A3D),
    warning = Color(0xFFC93400),
    critical = Color(0xFFD70015),
    glow = Color(0xFF000000),
    shadowAmbient = Color(0x14000000),
    shadowSpot = Color(0x22000000)
)

val LocalMono = staticCompositionLocalOf { DarkPalette }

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
    CompositionLocalProvider(LocalMono provides p) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
