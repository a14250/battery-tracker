package com.battery.tracker.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.battery.tracker.data.Device
import com.battery.tracker.util.DeviceIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** 设备图标：优先展示用户导入的 PNG，否则展示默认图标库里的 emoji（按 key / 设备类型回退） */
@Composable
fun DeviceIconView(
    iconKey: String,
    iconFile: String,
    type: String,
    accent: Color,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    corner: Dp = 14.dp,
    emojiSize: TextUnit = 19.sp
) {
    val context = LocalContext.current
    val file = remember(iconFile) { DeviceIcons.fileOf(context, iconFile) }
    val bitmap = remember(file?.absolutePath, file?.lastModified()) {
        file?.let { runCatching { BitmapFactory.decodeFile(it.absolutePath) }.getOrNull() }
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(accent.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "设备图标",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Text(
                text = DeviceIcons.resolveBuiltIn(iconKey, type).emoji,
                fontSize = emojiSize
            )
        }
    }
}

@Composable
fun DeviceIconView(
    device: Device,
    accent: Color,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    corner: Dp = 14.dp,
    emojiSize: TextUnit = 19.sp
) {
    DeviceIconView(
        iconKey = device.iconKey,
        iconFile = device.iconFile,
        type = device.type,
        accent = accent,
        modifier = modifier,
        size = size,
        corner = corner,
        emojiSize = emojiSize
    )
}

/** 图标库选择弹窗：默认图标库 + 用户导入的自定义图标（可删除、可继续导入） */
@Composable
fun IconPickerDialog(
    currentKey: String,
    currentFile: String,
    type: String,
    accent: Color,
    onDismiss: () -> Unit,
    onPicked: (iconKey: String, iconFile: String) -> Unit,
    /** 用户删除了某个已导入图标（调用方负责把还在用它的设备回退并落库） */
    onDeleted: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var imported by remember { mutableStateOf(DeviceIcons.listImported(context)) }
    var cropSource by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    val imageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            busy = true
            scope.launch {
                val bmp = withContext(Dispatchers.IO) { decodePickedBitmap(context, uri) }
                busy = false
                if (bmp != null) {
                    cropSource = bmp
                }
            }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        GlassCard(
            modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp),
            corner = 26.dp,
            contentPadding = 18.dp,
            solid = true
        ) {
            Text("选择设备图标", color = GlassText, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "默认图标库直接点选；也可以从文件夹选一张图片，裁剪后会自动保存到「我的图标」",
                color = TextSecondary,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(12.dp))

            Column(Modifier.fillMaxWidth().heightIn(max = 328.dp).verticalScroll(rememberScrollState())) {
                Text("默认图标库", color = TextSecondary, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                val defaultKey = DeviceIcons.defaultKeyFor(type)
                DeviceIcons.builtIns.chunked(4).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        row.forEach { icon ->
                            val selected = currentFile.isBlank() &&
                                (if (currentKey.isBlank()) defaultKey else currentKey) == icon.key
                            IconTile(
                                selected = selected,
                                accent = accent,
                                modifier = Modifier.weight(1f),
                                onClick = { onPicked(icon.key, "") }
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(icon.emoji, fontSize = 22.sp)
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        icon.label,
                                        color = if (selected) accent else TextSecondary,
                                        fontSize = 9.sp,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                Spacer(Modifier.height(4.dp))
                Text("我的图标", color = TextSecondary, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                if (imported.isEmpty()) {
                    Text(
                        "还没有导入的图标",
                        color = TextTertiary,
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.height(6.dp))
                } else {
                    imported.chunked(4).forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            row.forEach { name ->
                                val selected = currentFile == name
                                Box(Modifier.weight(1f)) {
                                    IconTile(
                                        selected = selected,
                                        accent = accent,
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = { onPicked("", name) }
                                    ) {
                                        val bmp = remember(name) {
                                            DeviceIcons.fileOf(context, name)?.let {
                                                runCatching { BitmapFactory.decodeFile(it.absolutePath) }.getOrNull()
                                            }
                                        }
                                        if (bmp != null) {
                                            Image(
                                                bitmap = bmp.asImageBitmap(),
                                                contentDescription = "自定义图标",
                                                modifier = Modifier.fillMaxSize().padding(5.dp)
                                                    .clip(RoundedCornerShape(10.dp)),
                                                contentScale = ContentScale.Crop
                                            )
                                        } else {
                                            Text("🖼", fontSize = 20.sp)
                                        }
                                    }
                                    // 删除已导入的图标
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(2.dp)
                                            .size(18.dp)
                                            .clip(CircleShape)
                                            .background(WarnRed)
                                            .clickable {
                                                DeviceIcons.deleteIcon(context, name)
                                                imported = DeviceIcons.listImported(context)
                                                onDeleted(name)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("✕", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            GlassButton(
                text = if (busy) "读取图片中…" else "＋ 导入图片（从文件夹选择）",
                modifier = Modifier.fillMaxWidth(),
                primary = true,
                enabled = !busy,
                onClick = { imageLauncher.launch("image/*") }
            )
            Spacer(Modifier.height(8.dp))
            GlassButton(text = "取消", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
        }
    }

    cropSource?.let { source ->
        IconCropDialog(
            bitmap = source,
            onDismiss = { cropSource = null },
            onConfirm = { cropped ->
                scope.launch {
                    val name = withContext(Dispatchers.IO) { DeviceIcons.saveIcon(context, cropped) }
                    cropSource = null
                    if (name != null) {
                        imported = DeviceIcons.listImported(context)
                        onPicked("", name)
                    }
                }
            }
        )
    }
}

@Composable
private fun IconTile(
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .height(58.dp)
            .clip(shape)
            .background(if (selected) accent.copy(alpha = 0.18f) else AppleSurfaceElevated)
            .border(1.dp, if (selected) accent.copy(alpha = 0.8f) else AppleSeparator, shape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
        content = content
    )
}

/** 裁剪图标：固定方形视口，双指缩放 / 拖动调整位置，导出 256×256 PNG */
@Composable
fun IconCropDialog(
    bitmap: Bitmap,
    onDismiss: () -> Unit,
    onConfirm: (Bitmap) -> Unit
) {
    val config = LocalConfiguration.current
    val viewport = minOf((config.screenWidthDp - 88).coerceAtLeast(180).dp, 300.dp)
    var zoom by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var vpPx by remember { mutableFloatStateOf(0f) }

    fun applyZoom(target: Float) {
        val nz = target.coerceIn(1f, 5f)
        zoom = nz
        offset = clampCropOffset(offset, nz, vpPx, bitmap.width, bitmap.height)
    }

    Dialog(onDismissRequest = onDismiss) {
        GlassCard(
            modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp),
            corner = 26.dp,
            contentPadding = 18.dp,
            solid = true
        ) {
            Text("裁剪图标", color = GlassText, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text("拖动调整位置，双指缩放（或用下方按钮），方形区域会自适应缩放成图标", color = TextSecondary, fontSize = 11.sp)
            Spacer(Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(viewport)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.Black)
                    .onSizeChanged { vpPx = it.width.toFloat() }
                    .pointerInput(vpPx, bitmap) {
                        detectTransformGestures { centroid, pan, gestureZoom, _ ->
                            val vp = vpPx
                            if (vp <= 0f) return@detectTransformGestures
                            val oldZoom = zoom
                            val newZoom = (oldZoom * gestureZoom).coerceIn(1f, 5f)
                            val c = Offset(vp / 2f, vp / 2f)
                            val ratio = newZoom / oldZoom
                            val raw = centroid - c - (centroid - c - offset) * ratio + pan
                            zoom = newZoom
                            offset = clampCropOffset(raw, newZoom, vp, bitmap.width, bitmap.height)
                        }
                    }
            ) {
                val image = remember(bitmap) { bitmap.asImageBitmap() }
                Canvas(Modifier.fillMaxSize()) {
                    val vp = size.width.coerceAtLeast(1f)
                    val base = vp / minOf(image.width, image.height).coerceAtLeast(1)
                    val s = base * zoom
                    val dw = image.width * s
                    val dh = image.height * s
                    val left = vp / 2f + offset.x - dw / 2f
                    val top = vp / 2f + offset.y - dh / 2f
                    drawImage(
                        image = image,
                        dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                        dstSize = IntSize(dw.roundToInt().coerceAtLeast(1), dh.roundToInt().coerceAtLeast(1)),
                        filterQuality = FilterQuality.High
                    )
                }
                // 裁剪框参考线（九宫格淡线）
                Canvas(Modifier.fillMaxSize()) {
                    val line = Color.White.copy(alpha = 0.16f)
                    val w = size.width
                    val h = size.height
                    for (f in listOf(1f / 3f, 2f / 3f)) {
                        drawLine(line, Offset(w * f, 0f), Offset(w * f, h), strokeWidth = 1f)
                        drawLine(line, Offset(0f, h * f), Offset(w, h * f), strokeWidth = 1f)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GlassButton(text = "－", modifier = Modifier.weight(1f), onClick = { applyZoom(zoom - 0.25f) })
                GlassButton(text = "＋", modifier = Modifier.weight(1f), onClick = { applyZoom(zoom + 0.25f) })
                GlassButton(text = "重置", modifier = Modifier.weight(1.2f), onClick = {
                    zoom = 1f
                    offset = Offset.Zero
                })
            }
            Spacer(Modifier.height(10.dp))
            GlassButton(
                text = "使用这张图标",
                modifier = Modifier.fillMaxWidth(),
                primary = true,
                onClick = {
                    if (vpPx > 0f) {
                        onConfirm(renderCroppedIcon(bitmap, zoom, offset, vpPx))
                    }
                }
            )
            Spacer(Modifier.height(8.dp))
            GlassButton(text = "取消", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
        }
    }
}

private fun clampCropOffset(o: Offset, zoomVal: Float, vp: Float, bmpW: Int, bmpH: Int): Offset {
    if (vp <= 0f) return o
    val base = vp / minOf(bmpW, bmpH).coerceAtLeast(1)
    val s = base * zoomVal
    val maxX = ((bmpW * s - vp) / 2f).coerceAtLeast(0f)
    val maxY = ((bmpH * s - vp) / 2f).coerceAtLeast(0f)
    return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
}

/** 按当前缩放 / 偏移把视口内容渲染成 256×256 PNG 位图 */
private fun renderCroppedIcon(bitmap: Bitmap, zoom: Float, offset: Offset, vpPx: Float): Bitmap {
    val outSize = 256
    val out = Bitmap.createBitmap(outSize, outSize, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(out)
    val k = outSize / vpPx
    val base = vpPx / minOf(bitmap.width, bitmap.height).coerceAtLeast(1)
    val s = base * zoom
    val left = vpPx / 2f + offset.x - bitmap.width * s / 2f
    val top = vpPx / 2f + offset.y - bitmap.height * s / 2f
    val dst = RectF(left * k, top * k, (left + bitmap.width * s) * k, (top + bitmap.height * s) * k)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    canvas.drawBitmap(bitmap, null, dst, paint)
    return out
}

/** 读取用户选择的图片：按 EXIF 摆正方向，并限制最长边不超过 1600px（裁剪足够清晰又省内存） */
private fun decodePickedBitmap(context: Context, uri: Uri): Bitmap? = runCatching {
    val resolver = context.contentResolver
    val orientation = runCatching {
        resolver.openInputStream(uri)?.use { input ->
            ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
    }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    var sample = 1
    val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
    while (maxDim / sample > 1600) sample *= 2
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val raw = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        ?: return@runCatching null
    if (orientation == ExifInterface.ORIENTATION_NORMAL) return@runCatching raw

    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.postRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.postRotate(270f)
            matrix.postScale(-1f, 1f)
        }
    }
    runCatching {
        Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
    }.getOrDefault(raw)
}.getOrNull()