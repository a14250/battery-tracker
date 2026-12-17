package com.battery.tracker.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Apple 风材质与控件。三条原则：
 * 1) 反馈发生在按下那一刻，而不是松手；
 * 2) 材质有层级：背景 < 卡片 < 弹窗，深色实底，不把浅色半透明叠在浅色半透明上；
 * 3) 全屏背景静止 —— 缓慢循环的全屏动画会一直在抢注意力。
 */

/**
 * 静止的底：两层线性渐变，不画大面积径向光斑。
 * 主题切换时整棵树都要重绘，这里必须便宜 —— 每帧最多重绘两个渐变。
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
                mono.accent.copy(alpha = if (mono.isDark) 0.06f else 0.045f),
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
                .height(200.dp)
                .background(sheen)
        )
        content()
    }
}

/**
 * 卡片。solid=true 是更「重」的材质：弹窗、需要盖住下层内容时用。
 * 始终深色实底，保证文字对比度。
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    corner: Dp = 20.dp,
    contentPadding: Dp = 16.dp,
    onClick: (() -> Unit)? = null,
    solid: Boolean = false,
    /** 设备 / 场景专属色调：只染背景与环境边光，文字仍保持中性 */
    tint: Color = Color.Unspecified,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(corner)
    val mono = LocalMono.current
    val surface = if (solid) mono.surfaceSolid else mono.surface
    val baseColor = if (tint == Color.Unspecified) surface
    else tint.copy(alpha = if (mono.isDark) 0.07f else 0.05f).compositeOver(surface)
    var base = modifier
        .shadow(
            elevation = if (solid) 28.dp else 10.dp,
            shape = shape,
            clip = false,
            ambientColor = mono.shadowAmbient,
            spotColor = mono.shadowSpot
        )
        .clip(shape)
        .background(baseColor)
        .border(
            width = 0.8.dp,
            color = if (tint == Color.Unspecified) {
                if (mono.isDark) Color.White.copy(alpha = if (solid) 0.16f else 0.09f)
                else Color.Black.copy(alpha = if (solid) 0.12f else 0.07f)
            } else {
                tint.copy(alpha = if (mono.isDark) 0.22f else 0.16f)
            },
            shape = shape
        )

    if (onClick != null) {
        base = base.clickable { onClick() }
    }

    Column(modifier = base.padding(contentPadding), content = content)
}

/**
 * 按钮。按下即缩到 0.97（不等松手），弹簧回弹；
 * 主按钮用系统强调色实底，次按钮用更高的中性表面。
 */
@Composable
fun GlassButton(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = 1f, stiffness = 420f),
        label = "btnScale"
    )
    val shape = RoundedCornerShape(14.dp)

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(
                when {
                    !enabled -> LocalMono.current.surfaceElevated
                    primary -> LocalMono.current.accent
                    else -> LocalMono.current.surfaceElevated
                }
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled
            ) { onClick() }
            .padding(vertical = 15.dp, horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = when {
                !enabled -> LocalMono.current.tertiary
                primary -> LocalMono.current.onAccent
                else -> LocalMono.current.label
            },
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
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
        shape = RoundedCornerShape(12.dp),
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

/** 胶囊标签：选中态只加强调色浓度与文字色，不做大面积渐变填充 */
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
        animationSpec = spring(dampingRatio = 1f, stiffness = 420f),
        label = "chipScale"
    )
    val shape = RoundedCornerShape(999.dp)

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(if (selected) AccentCyan.copy(alpha = 0.16f) else AppleSurfaceElevated)
            .border(
                width = 0.8.dp,
                color = if (selected) AccentCyan.copy(alpha = 0.45f) else AppleSeparator,
                shape = shape
            )
            .clickable(interactionSource = interaction, indication = null) { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (selected) AccentCyan else TextSecondary,
            fontSize = 13.sp,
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
 * 两段式（或多段）分段开关：按下即微缩，选中态用强调色淡底 + 描边，
 * 切换时颜色渐变而不是硬切。用在设备详情页的「充电统计 / 耗电统计」。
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
            .border(0.8.dp, mono.separator, outerShape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            val scale by animateFloatAsState(
                targetValue = if (pressed) 0.97f else 1f,
                animationSpec = spring(dampingRatio = 1f, stiffness = 420f),
                label = "segScale"
            )
            val bg by animateColorAsState(
                targetValue = if (selected) mono.accent.copy(alpha = 0.18f) else Color.Transparent,
                animationSpec = tween(180),
                label = "segBg"
            )
            val fg by animateColorAsState(
                targetValue = if (selected) mono.accent else mono.secondary,
                animationSpec = tween(180),
                label = "segFg"
            )
            val shape = RoundedCornerShape(999.dp)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .clip(shape)
                    .background(bg)
                    .then(
                        if (selected) Modifier.border(0.8.dp, mono.accent.copy(alpha = 0.45f), shape)
                        else Modifier
                    )
                    .clickable(interactionSource = interaction, indication = null) { onSelect(index) }
                    .padding(vertical = 11.dp),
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
