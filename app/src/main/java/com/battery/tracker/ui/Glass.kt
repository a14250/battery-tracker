package com.battery.tracker.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * 液态玻璃 v3.0 —— 基础件（内容层材质 + 通用控件）。
 *
 * 1) 反馈发生在按下那一刻（pointerdown → 立即缩放 0.965，弹簧回弹 0.62/520），不等松手；
 * 2) 内容层一律实心：卡片 = surface + 发丝描边 + 柔和阴影；tint 只染一点底与环境描边；
 * 3) 按钮统一 48dp 高、胶囊形、六态可辨（默认 / 按下 / 禁用 / 加载）；
 * 4) 全屏背景静止，不画循环动画。
 *
 * 悬浮玻璃条 / 玻璃材质片 / 图标按钮见 LiquidGlass.kt。
 */

/**
 * 静止的底：ground 为基调，顶部一层极淡的强调色光晕，其余全平。
 * 主题切换时整棵树都要重绘，这里必须便宜。
 */
@Composable
fun LiquidBackground(content: @Composable BoxScope.() -> Unit) {
    val mono = LocalMono.current
    val bg = remember(mono) {
        Brush.verticalGradient(listOf(mono.bgTop, mono.ink, mono.bgBottom))
    }
    val sheen = remember(mono) {
        Brush.verticalGradient(
            listOf(
                mono.accent.copy(alpha = if (mono.isDark) 0.05f else 0.035f),
                Color.Transparent
            )
        )
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(bg)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(180.dp)
                .background(sheen)
        )
        content()
    }
}

/**
 * 内容层卡片：实心 surface + 1dp 发丝描边（浅色 black 6%，深色 white 8%）+ 柔和阴影。
 * solid=true 是更「重」的材质：弹窗、需要盖住下层内容时用。
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    corner: Dp = 22.dp,
    contentPadding: Dp = 16.dp,
    onClick: (() -> Unit)? = null,
    solid: Boolean = false,
    /** 设备 / 场景专属色调：只染一点底色与环境描边，文字仍保持中性 */
    tint: Color = Color.Unspecified,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(corner)
    val mono = LocalMono.current
    val surface = if (solid) mono.surfaceSolid else mono.surface
    val baseColor = if (tint == Color.Unspecified) surface
    else tint.copy(alpha = if (mono.isDark) 0.06f else 0.045f).compositeOver(surface)
    val hairline = if (mono.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)
    val borderColor = if (tint == Color.Unspecified) hairline
    else tint.copy(alpha = if (mono.isDark) 0.24f else 0.18f)

    var base = modifier
        .shadow(
            elevation = if (solid) 24.dp else 8.dp,
            shape = shape,
            clip = false,
            ambientColor = mono.shadowAmbient,
            spotColor = mono.shadowSpot
        )
        .clip(shape)
        .background(baseColor)
        .border(width = if (mono.isDark) 0.8.dp else 1.dp, color = borderColor, shape = shape)

    if (onClick != null) {
        base = base.clickable { onClick() }
    }

    Column(modifier = base.padding(contentPadding), content = content)
}

/**
 * 胶囊按钮。48dp 高、20dp 左右内边距。
 * primary=true：实心 accentFill（浅色 #0066CC，白字 ≥ 4.5:1）；否则为次级材质片。
 * onGlass=true：按钮叠在玻璃条上时用 —— 半透明亮片 + 亮描边，不再叠第二层玻璃。
 * loading=true：宽度锁定、文案保留、前置 16dp 转圈，期间不响应点击。
 */
@Composable
fun GlassButton(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    loading: Boolean = false,
    onGlass: Boolean = false,
    onClick: () -> Unit
) {
    val mono = LocalMono.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val active = enabled && !loading
    val scale by animateFloatAsState(
        targetValue = if (pressed && active) 0.965f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 520f),
        label = "btnScale"
    )
    val shape = RoundedCornerShape(999.dp)
    val bg = when {
        !enabled -> mono.surfaceElevated.copy(alpha = if (onGlass) 0.45f else 1f)
        primary -> mono.accentFill
        onGlass -> if (mono.isDark) Color.White.copy(alpha = 0.13f) else Color.White.copy(alpha = 0.62f)
        else -> mono.surfaceElevated
    }
    val fg = when {
        !enabled -> mono.tertiary
        primary -> Color.White
        else -> mono.label
    }
    val onGlassRim = if (mono.isDark) Color.White.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.90f)

    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.4f
            }
            .clip(shape)
            .background(bg)
            .then(
                if (onGlass && enabled && !primary) Modifier.border(1.dp, onGlassRim, shape) else Modifier
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = active
            ) { onClick() }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = fg
                )
            }
            Text(
                text = text,
                color = fg,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "",
    placeholder: String = ""
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = if (label.isEmpty()) null else ({ Text(label) }),
        placeholder = if (placeholder.isEmpty()) null else ({ Text(placeholder) }),
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = GlassText,
            unfocusedTextColor = GlassText,
            cursorColor = AccentCyan,
            focusedBorderColor = AccentCyan,
            unfocusedBorderColor = AppleSeparator,
            focusedContainerColor = AppleSurface,
            unfocusedContainerColor = AppleSurface
        )
    )
}

/** 胶囊标签：44dp 命中高；选中态加粗 + 强调色淡底 + 强调描边（形状与字重同时变化，不只靠颜色） */
@Composable
fun TagChip(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 520f),
        label = "chipScale"
    )
    val shape = RoundedCornerShape(999.dp)

    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(if (selected) AccentCyan.copy(alpha = 0.16f) else AppleSurfaceElevated)
            .border(
                width = 1.dp,
                color = if (selected) AccentCyan.copy(alpha = 0.50f) else AppleSeparator,
                shape = shape
            )
            .clickable(interactionSource = interaction, indication = null) { onClick() }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (selected) AccentCyan else TextSecondary,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@Composable
fun Metric(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    accent: Color = GlassText
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            color = TextTertiary,
            fontSize = 11.sp,
            letterSpacing = 0.2.sp
        )
        Text(
            text = value,
            color = accent,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/**
 * 分段控件（充电统计 / 耗电统计）：轨道是深一档的实心槽，选中项是一枚「材质片」——
 * 上亮下暗的竖向渐变 + 亮描边 + 轻柔投影，不再叠第二层玻璃；切换时颜色渐变而非硬切。
 */
@Composable
fun GlassSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val mono = LocalMono.current
    val outerShape = RoundedCornerShape(999.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(outerShape)
            .background(mono.surfaceElevated)
            .border(1.dp, mono.separator, outerShape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            val scale by animateFloatAsState(
                targetValue = if (pressed) 0.97f else 1f,
                animationSpec = spring(dampingRatio = 0.62f, stiffness = 520f),
                label = "segScale"
            )
            val pieceAlpha by animateFloatAsState(
                targetValue = if (selected) 1f else 0f,
                animationSpec = tween(180),
                label = "segPiece"
            )
            val fg by animateColorAsState(
                targetValue = if (selected) mono.label else mono.secondary,
                animationSpec = tween(180),
                label = "segFg"
            )
            val shape = RoundedCornerShape(999.dp)
            val pieceBrush = if (mono.isDark) {
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.07f))
                )
            } else {
                Brush.verticalGradient(listOf(Color.White, Color(0xFFF4F4F8)))
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .clip(shape)
                    .background(pieceBrush, alpha = pieceAlpha)
                    .then(
                        if (pieceAlpha > 0.01f) Modifier.border(
                            1.dp,
                            if (mono.isDark) Color.White.copy(alpha = 0.22f * pieceAlpha) else Color.Black.copy(alpha = 0.07f * pieceAlpha),
                            shape
                        ) else Modifier
                    )
                    .clickable(interactionSource = interaction, indication = null) { onSelect(index) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = fg,
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                )
            }
        }
    }
}