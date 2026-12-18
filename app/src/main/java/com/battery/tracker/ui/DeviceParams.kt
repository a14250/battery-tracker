package com.battery.tracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.battery.tracker.data.Device
import com.battery.tracker.util.DeviceIcons

/** 编辑设备：名称、标称容量（参与容量标定融合）与设备图标；健康度由标定自动推算，不再手填 */
@Composable
fun DeviceEditDialog(
    device: Device,
    onDismiss: () -> Unit,
    onSave: (name: String, capacity: Int, iconKey: String, iconFile: String) -> Unit,
    onIconDeleted: (String) -> Unit = {}
) {
    var name by remember { mutableStateOf(device.name) }
    var capacity by remember { mutableStateOf(if (device.capacityMah > 0) device.capacityMah.toString() else "") }
    var iconKey by remember { mutableStateOf(device.iconKey) }
    var iconFile by remember { mutableStateOf(device.iconFile) }
    var showIconPicker by remember { mutableStateOf(false) }
    val typeLabel = when (device.type) {
        "phone" -> "本机"
        "watch" -> "手表"
        else -> "其他设备"
    }

    Dialog(onDismissRequest = onDismiss) {
        GlassCard(modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp), corner = 26.dp, contentPadding = 22.dp, solid = true) {
            Text("设备设置", color = GlassText, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text("标称 mAh 会和电量计、电流积分一起参与容量标定；健康度由标定结果自动推算，不用手填", color = TextSecondary, fontSize = 11.sp)
            Spacer(Modifier.height(14.dp))
            GlassTextField(
                value = name,
                onValueChange = { name = it },
                label = "设备名称",
                placeholder = "设备名称"
            )
            Spacer(Modifier.height(6.dp))
            Text("设备类型：$typeLabel", color = TextSecondary, fontSize = 11.sp)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                DeviceIconView(
                    iconKey = iconKey,
                    iconFile = iconFile,
                    type = device.type,
                    accent = AccentCyan,
                    size = 48.dp,
                    corner = 15.dp,
                    emojiSize = 21.sp
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("设备图标", color = TextSecondary, fontSize = 12.sp)
                    Text(
                        if (iconFile.isNotBlank()) "自定义图标" else "默认：${DeviceIcons.resolveBuiltIn(iconKey, device.type).label}",
                        color = GlassText,
                        fontSize = 12.sp
                    )
                }
                TagChip(text = "更换图标", selected = false) { showIconPicker = true }
            }
            Spacer(Modifier.height(14.dp))
            GlassTextField(
                value = capacity,
                onValueChange = { capacity = it.filter { c -> c.isDigit() }.take(5) },
                modifier = Modifier.fillMaxWidth(),
                label = "标称容量 mAh",
                placeholder = "如 5000"
            )
            Spacer(Modifier.height(18.dp))
            GlassButton(
                text = "保存",
                modifier = Modifier.fillMaxWidth(),
                primary = true,
                enabled = name.isNotBlank(),
                onClick = {
                    onSave(
                        name.trim(),
                        capacity.toIntOrNull() ?: 0,
                        iconKey,
                        iconFile
                    )
                }
            )
            Spacer(Modifier.height(8.dp))
            GlassButton(text = "取消", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
        }
    }

    if (showIconPicker) {
        IconPickerDialog(
            currentKey = iconKey,
            currentFile = iconFile,
            type = device.type,
            accent = AccentCyan,
            onDismiss = { showIconPicker = false },
            onPicked = { key, file ->
                iconKey = key
                iconFile = file
                showIconPicker = false
            },
            onDeleted = { file ->
                if (iconFile == file) {
                    iconKey = ""
                    iconFile = ""
                }
                onIconDeleted(file)
            }
        )
    }
}