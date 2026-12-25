package com.battery.tracker.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.Canvas
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * 液态玻璃 v3.0 —— 功能层（悬浮玻璃 + 栏上的动作）。
 *
 * 玻璃只给「浮在滚动内容之上的功能层」：顶栏、底栏、弹层。
 * 材质 = 半透明玻璃底（regular 72% / 省电模式 thick 92%）
 *      + 顶部 sheen（内高光）
 *      + 1dp 不均匀渐变 rim：左上最亮 → 两侧变淡 → 右下回光
 *      + 柔和外阴影。
 * 本工程构建链（compileSdk 34 / Compose 1.6.8）用不了 Backdrop / Haze 2.x 的实时 backdrop blur，
 * 所以这里是规范 §4 的「无模糊条件」降级配方；视觉上仍保留玻璃的层次、边光与投影。
 */

/**
 * 悬浮玻璃材质。corner：胶囊条传 28dp，圆形传 999dp。
 * 高光（rim）用 drawWithCache 绘制，随任意尺寸 / 拉伸自动贴合圆角，不需要切图。
 */
@Composable
fun Modifier.liquidGlass(corner: Dp = 28.dp): Modifier {
    val mono = LocalMono.current
    val reduced = LocalReduceTransparency.current
    val shape = RoundedCornerShape(corner)
    val fill = if (reduced) mono.glassThick else mono.glass

    return this
        .shadow(
            elevation = if (mono.isDark) 18.dp else 12.dp,
            shape = shape,
            clip = false,
            ambientColor = mono.glassShadow,
            spotColor = mono.glassShadow
        )
        .clip(shape)
        .background(fill, shape)
        .drawWithCache {
            val stroke = 1.dp.toPx()
            val radius = (corner.toPx() - stroke / 2f).coerceAtLeast(0f)
            // 左上最亮 → 0.32 处衰减到侧边 → 0.68 之后回升，右下为回光
            val rim = Brush.linearGradient(
                0.00f to mono.rim1,
                0.32f to mono.rim2,
                0.68f to mono.rim2,
                1.00f to mono.rim3,
                start = Offset.Zero,
                end = Offset(size.width, size.height)
            )
            // 顶部 sheen：内高光只落在上缘，往下 42% 淡出；降低透明度时关闭
            val sheenAlpha = if (reduced) 0f else mono.sheen
            val sheen = Brush.verticalGradient(
                0.00f to Color.White.copy(alpha = sheenAlpha),
                0.42f to Color.Transparent,
                startY = 0f,
                endY = size.height
            )
            onDrawBehind {
                val r = CornerRadius(radius, radius)
                if (sheenAlpha > 0f) {
                    drawRoundRect(brush = sheen, cornerRadius = r)
                }
                drawRoundRect(
                    brush = rim,
                    topLeft = Offset(stroke / 2f, stroke / 2f),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius((radius - stroke / 2f).coerceAtLeast(0f), (radius - stroke / 2f).coerceAtLeast(0f)),
                    style = Stroke(width = stroke)
                )
            }
        }
}

/**
 * 悬浮玻璃顶栏：高 64dp（含上下 8dp 内边距，内部动作 48dp 命中），左右 16dp 内边距。
 * 用法：放在页面根 Box 里 align(TopCenter) + statusBarsPadding()，下面的内容用 padding 让开它，
 * 滚动时内容会从玻璃底下经过。
 */
@Composable
fun GlassTopBar(
    modifier: Modifier = Modifier,
    corner: Dp = 28.dp,
    content: @Composable RowScope.() -> Unit
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlass(corner)
            .heightIn(min = 64.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/**
 * 玻璃栏上的图标按钮：48×48 命中区，按下即缩到 0.90 并弹簧回弹。
 * 栏本身已是玻璃，按钮不再叠第二层玻璃（透明底，只有图标）。
 */
@Composable
fun GlassIconAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalMono.current.label
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.90f else 1f,
        animationSpec = spring(dampingRatio = 0.60f, stiffness = 560f),
        label = "iconScale"
    )
    Box(
        modifier = modifier
            .size(48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}

/** 玻璃栏上的文字动作（「删除」等）：44dp 命中高，不加底色、不加玻璃 */
@Composable
fun GlassTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = LocalMono.current.accent
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val alpha by animateFloatAsState(
        targetValue = if (pressed) 0.45f else 1f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 560f),
        label = "textActionAlpha"
    )
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = color.copy(alpha = color.alpha * alpha),
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}
/**
 * 底部悬浮玻璃标签栏（充电 / 记录）。
 * 选中项是一枚「材质片」：上亮下暗竖向渐变 + 发丝描边 + 轻柔投影；未选中只有图标与文字。
 * 图标用 Canvas 现画（闪电 / 柱状），不引额外图标包，也不会随系统字体变成彩色 emoji。
 * 充电中时「充电」旁边挂一个绿色呼吸点，只提示状态、不改变文字。
 */
@Composable
fun GlassTabBar(
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** 「充电」页签上挂呼吸点：正在充电中 */
    charging: Boolean = false
) {
    val mono = LocalMono.current
    val tabs = listOf("充电", "记录")

    Row(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlass(32.dp)
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        tabs.forEachIndexed { index, label ->
            val active = index == selected
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            val scale by animateFloatAsState(
                targetValue = if (pressed) 0.97f else 1f,
                animationSpec = spring(dampingRatio = 0.62f, stiffness = 520f),
                label = "tabScale"
            )
            val pieceAlpha by animateFloatAsState(
                targetValue = if (active) 1f else 0f,
                animationSpec = tweenSpring(),
                label = "tabPiece"
            )
            val fg by animateColorAsState(
                targetValue = if (active) mono.label else mono.secondary,
                animationSpec = tweenSpring(),
                label = "tabFg"
            )
            val tint by animateColorAsState(
                targetValue = if (active) mono.accent else mono.secondary,
                animationSpec = tweenSpring(),
                label = "tabTint"
            )
            val shape = RoundedCornerShape(999.dp)
            val piece = if (mono.isDark) {
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.06f))
                )
            } else {
                Brush.verticalGradient(listOf(Color.White, Color(0xFFF3F3F7)))
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .clip(shape)
                    .background(piece, alpha = pieceAlpha)
                    .then(
                        if (pieceAlpha > 0.01f) Modifier.border(
                            1.dp,
                            if (mono.isDark) Color.White.copy(alpha = 0.20f * pieceAlpha)
                            else Color.Black.copy(alpha = 0.06f * pieceAlpha),
                            shape
                        ) else Modifier
                    )
                    .clickable(interactionSource = interaction, indication = null) { onSelect(index) },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    TabGlyph(index = index, color = tint)
                    Text(
                        text = label,
                        color = fg,
                        fontSize = 14.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                    )
                    if (index == 0 && charging) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(mono.positive)
                        )
                    }
                }
            }
        }
    }
}

/** 页签图标：0 = 闪电（充电），1 = 柱状（记录） */
@Composable
private fun TabGlyph(index: Int, color: Color) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val w = size.width
        val h = size.height
        if (index == 0) {
            val p = Path().apply {
                moveTo(w * 0.58f, 0f)
                lineTo(w * 0.16f, h * 0.56f)
                lineTo(w * 0.44f, h * 0.56f)
                lineTo(w * 0.36f, h)
                lineTo(w * 0.84f, h * 0.42f)
                lineTo(w * 0.54f, h * 0.42f)
                close()
            }
            drawPath(p, color)
        } else {
            val barW = w * 0.2f
            listOf(
                0.06f to 0.44f,
                0.38f to 0.68f,
                0.70f to 1.0f
            ).forEach { (x, hh) ->
                drawRoundRect(
                    color = color,
                    topLeft = Offset(w * x, h * (1f - hh)),
                    size = Size(barW, h * hh),
                    cornerRadius = CornerRadius(barW / 2.2f, barW / 2.2f)
                )
            }
        }
    }
}

/** 统一短动效：约 200ms 的快速线性收放，避免标签切换时颜色拖尾 */
private fun <T> tweenSpring(): androidx.compose.animation.core.TweenSpec<T> =
    androidx.compose.animation.core.tween(200)
