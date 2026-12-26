package com.battery.tracker.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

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
 * 液滴选择器（底部动效核心，移植自液态玻璃 compose-kit 的 LiquidSwitcher）。
 *
 * 选中项不是「各自点亮」，而是一枚实心液滴在段间滑动：
 *  · 位移用阻尼 0.80 / 刚度 320 的弹簧，落位带一点过冲手感；
 *  · 液滴沿运动方向按瞬时速度拉伸（最多 +30%），垂直方向同步收窄；
 *  · 文字/图标画两层：玻璃上的中性墨色一层，选中墨色一层并按液滴形状裁剪，
 *    墨色是「被液滴扫过去」才变，不是整块同时跳色；
 *  · 按下时整条栏轻微横向鼓起、纵向压扁，松开弹回；
 *  · 轻点切换给一次极短触感反馈。
 * 打开「减少动态效果」时：位移直接落位、不拉伸、不鼓包。
 */
@Composable
fun LiquidSelector(
    count: Int,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** 轨道内边距：液滴不顶到玻璃边 */
    inset: Dp = 6.dp,
    /** 段与段之间留给液滴的缝 */
    gap: Dp = 4.dp,
    /** 沿运动方向的最大拉伸比例，0 = 不拉伸（分段控件用小一点更稳） */
    stretch: Float = 0.30f,
    content: @Composable (index: Int, onPill: Boolean) -> Unit
) {
    val mono = LocalMono.current
    val reduceMotion = LocalReduceMotion.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    // 手势回调会长期存活，用 updatedState 读当前选中项，避免拿到旧的 index
    val currentSelected by rememberUpdatedState(selected)
    val select by rememberUpdatedState(onSelect)
    val at = remember { Animatable(selected.toFloat(), 0.01f) }
    LaunchedEffect(selected) {
        if (reduceMotion) {
            at.snapTo(selected.toFloat())
        } else {
            at.animateTo(
                targetValue = selected.toFloat(),
                animationSpec = spring(
                    dampingRatio = 0.80f,
                    stiffness = 320f,
                    visibilityThreshold = 0.01f
                )
            )
        }
    }

    var pressed by remember { mutableStateOf(false) }
    val tug by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 520f),
        label = "tug"
    )

    val piece = if (mono.isDark) {
        Brush.verticalGradient(listOf(Color(0xFF3C3C43), Color(0xFF2A2A31)))
    } else {
        Brush.verticalGradient(listOf(Color.White, Color(0xFFF2F2F7)))
    }
    val rim = if (mono.isDark) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.05f)
    val density = LocalDensity.current
    val insetPx = with(density) { inset.toPx() }
    val gapPx = with(density) { gap.toPx() }

    // 液滴几何：左、上、长、高（像素）。在绘制阶段读取动画值，不触发重组。
    fun geom(size: Size): FloatArray {
        val slot = (size.width - insetPx * 2f) / count
        val s = if (reduceMotion) 0f else (abs(at.velocity) / 14f).coerceAtMost(1f)
        val along = (slot - gapPx).coerceAtLeast(1f) * (1f + stretch * s)
        val across = (size.height - insetPx * 2f) * (1f - 0.10f * s)
        val cx = insetPx + slot * (at.value + 0.5f)
        val left = (cx - along / 2f)
            .coerceIn(insetPx, (size.width - insetPx - along).coerceAtLeast(insetPx))
        val top = (size.height - across) / 2f
        return floatArrayOf(left, top, along, across)
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = 1f + 0.012f * tug
                scaleY = 1f - 0.018f * tug
            }
            .pointerInput(count, insetPx) {
                // 按下压扁一点；轻点选中；横向拖拽时液滴贴着手指出走，松手落到最近的一段
                fun valueAt(x: Float): Float {
                    val slot = (size.width - insetPx * 2f) / count
                    return ((x - insetPx) / slot - 0.5f).coerceIn(0f, (count - 1).toFloat())
                }

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    var x = down.position.x
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.positionChanged()) {
                            change.consume()
                            x = change.position.x
                            val v = valueAt(x)
                            scope.launch {
                                at.animateTo(
                                    targetValue = v,
                                    animationSpec = spring(dampingRatio = 0.8f, stiffness = 700f)
                                )
                            }
                        }
                        if (!change.pressed) break
                    }
                    pressed = false
                    val target = valueAt(x).roundToInt()
                    if (target != currentSelected) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        select(target)
                    } else {
                        // 拖到一半又回到本段：液滴自己归位，不要停在手指位置
                        val home = currentSelected.toFloat()
                        if (abs(at.value - home) > 0.01f) {
                            scope.launch {
                                at.animateTo(home, spring(dampingRatio = 0.82f, stiffness = 380f))
                            }
                        }
                    }
                }
            }
    ) {
        // 1. 玻璃上的中性墨色
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = inset),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(count) { index ->
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    content(index, false)
                }
            }
        }
        // 2. 液滴本体
        Box(
            Modifier.fillMaxSize().drawBehind {
                val g = geom(size)
                val corner = CornerRadius(g[3] / 2f)
                drawRoundRect(piece, Offset(g[0], g[1]), Size(g[2], g[3]), corner)
                drawRoundRect(
                    color = rim,
                    topLeft = Offset(g[0] + 0.5f, g[1] + 0.5f),
                    size = Size((g[2] - 1f).coerceAtLeast(0f), (g[3] - 1f).coerceAtLeast(0f)),
                    cornerRadius = corner,
                    style = Stroke(1f)
                )
            }
        )
        // 3. 选中墨色：整层按液滴形状裁剪
        Box(
            Modifier.fillMaxSize().drawWithContent {
                val g = geom(size)
                val path = Path().apply {
                    addRoundRect(
                        RoundRect(
                            g[0], g[1], g[0] + g[2], g[1] + g[3],
                            g[3] / 2f, g[3] / 2f
                        )
                    )
                }
                clipPath(path) { this@drawWithContent.drawContent() }
            }
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = inset),
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(count) { index ->
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        content(index, true)
                    }
                }
            }
        }
    }
}

/**
 * 底部悬浮玻璃标签栏（充电 / 记录）。
 * 选中项是一枚会滑动的液滴（见 [LiquidSelector]），不再是每段各自点亮。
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

    LiquidSelector(
        count = tabs.size,
        selected = selected,
        onSelect = onSelect,
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .liquidGlass(32.dp),
        inset = 6.dp,
        gap = 4.dp
    ) { index, onPill ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            TabGlyph(index = index, color = if (onPill) mono.accent else mono.secondary)
            Text(
                text = tabs[index],
                color = if (onPill) mono.label else mono.secondary,
                fontSize = 14.sp,
                fontWeight = if (onPill) FontWeight.SemiBold else FontWeight.Medium
            )
            if (index == 0 && charging) LiveDot(color = mono.positive, animate = !onPill)
        }
    }
}

/** 呼吸点：约 2.2 秒一呼一吸，只用于「正在进行」的状态（充电中）。减少动态效果时常亮。 */
@Composable
fun LiveDot(color: Color, size: Dp = 6.dp, animate: Boolean = true) {
    val reduceMotion = LocalReduceMotion.current
    val transition = rememberInfiniteTransition(label = "livedot")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = if (reduceMotion || !animate) 1f else 0.32f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "livedotAlpha"
    )
    Box(
        Modifier
            .size(size)
            .graphicsLayer { this.alpha = alpha }
            .clip(CircleShape)
            .background(color)
    )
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
