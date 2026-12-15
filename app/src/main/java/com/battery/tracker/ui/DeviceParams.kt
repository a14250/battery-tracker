package com.battery.tracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.battery.tracker.data.Device

/** 编辑设备电池参数：容量 mAh + 健康度 */
@Composable
fun DeviceEditDialog(
    device: Device,
    onDismiss: () -> Unit,
    onSave: (Int, Int) -> Unit
) {
    var name by remember { mutableStateOf(device.name) }
    var capacity by remember { mutableStateOf(if (device.capacityMah > 0) device.capacityMah.toString() else "") }
    var health by remember { mutableStateOf(device.healthPercent.toString()) }

    Dialog(onDismissRequest = onDismiss) {
        GlassCard(modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp), corner = 26.dp, contentPadding = 22.dp, solid = true) {
            Text("设备电池参数", color = GlassText, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text("填了容量和健康度后，才能算出平均充电功率（W）", color = TextSecondary, fontSize = 11.sp)
            Spacer(Modifier.height(14.dp))
            GlassTextField(
                value = name,
                onValueChange = { name = it },
                label = "设备名称"
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassTextField(
                    value = capacity,
                    onValueChange = { capacity = it.filter { c -> c.isDigit() }.take(5) },
                    modifier = Modifier.weight(1f),
                    label = "容量 mAh",
                    placeholder = "如 5000"
                )
                GlassTextField(
                    value = health,
                    onValueChange = { health = it.filter { c -> c.isDigit() }.take(3) },
                    modifier = Modifier.weight(1f),
                    label = "健康度 %",
                    placeholder = "100"
                )
            }
            Spacer(Modifier.height(18.dp))
            GlassButton(
                text = "保存",
                modifier = Modifier.fillMaxWidth(),
                primary = true,
                enabled = name.isNotBlank(),
                onClick = {
                    onSave(capacity.toIntOrNull() ?: 0, (health.toIntOrNull() ?: 100).coerceIn(1, 100))
                }
            )
            Spacer(Modifier.height(8.dp))
            GlassButton(text = "取消", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
        }
    }
}
