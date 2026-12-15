package com.battery.tracker.ui

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.battery.tracker.BatteryApp
import com.battery.tracker.backup.BackupJson
import com.battery.tracker.backup.LocalBackup
import com.battery.tracker.backup.FtpBackup
import com.battery.tracker.util.FtpConfig
import com.battery.tracker.util.SensorDiagnostics
import com.battery.tracker.util.FtpPrefs
import com.battery.tracker.util.WatcherPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 打开各家的「自启动 / 后台运行」设置页，找不到就退回应用详情 */
private fun openAutoStart(context: android.content.Context) {
    val candidates = listOf(
        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"),
        ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
        ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")
    )
    candidates.forEach { cn ->
        val intent = Intent().setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (cn.packageName == "com.miui.powerkeeper") {
            intent.putExtra("package_name", context.packageName)
        }
        val ok = runCatching { context.startActivity(intent) }.isSuccess
        if (ok) return
    }
    runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + context.packageName)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

/** battery-backup-20261122-222501.json → 2026-11-22 22:25:01 */
private fun prettyName(name: String): String {
    val body = name.removePrefix("battery-backup-").removeSuffix(".json")
    if (body.length != 15 || body[8] != '-') return name
    val d = body.substring(0, 8)
    val t = body.substring(9, 15)
    return d.substring(0, 4) + "-" + d.substring(4, 6) + "-" + d.substring(6, 8) +
        " " + t.substring(0, 2) + ":" + t.substring(2, 4) + ":" + t.substring(4, 6)
}

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = (context.applicationContext as BatteryApp).db.dao()
    val clipboard = LocalClipboardManager.current

    var enabled by remember { mutableStateOf(WatcherPrefs.isEnabled(context)) }

    val saved = remember { FtpPrefs.load(context) }
    var host by remember { mutableStateOf(saved.host) }
    var port by remember { mutableStateOf(saved.port.toString()) }
    var user by remember { mutableStateOf(saved.user) }
    var pass by remember { mutableStateOf(saved.password) }
    var dir by remember { mutableStateOf(saved.dir) }

    var files by remember { mutableStateOf<List<String>>(emptyList()) }
    var filesLoaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var statusOk by remember { mutableStateOf(true) }
    // 备份区默认收起，点标题展开
    var backupOpen by remember { mutableStateOf(false) }
    var diag by remember { mutableStateOf("") }
    // 默认连同每秒采样一起导出：不带采样点的备份恢复后曲线是空的
    var includeSamples by remember { mutableStateOf(true) }

    fun currentConfig(): FtpConfig = FtpConfig(
        host = host.trim(),
        port = port.toIntOrNull() ?: 21,
        user = user,
        password = pass,
        dir = dir.trim().ifEmpty { "/" }
    )

    fun runTask(label: String, onSuccess: (() -> Unit)? = null, block: suspend () -> String) {
        if (busy) return
        busy = true
        status = "$label…"
        statusOk = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    Triple(true, block(), "")
                } catch (e: Exception) {
                    Triple(false, "", e.message ?: e.javaClass.simpleName)
                }
            }
            busy = false
            statusOk = result.first
            status = if (result.first) result.second else "${label}失败：${result.third}"
            if (result.first) onSuccess?.invoke()
        }
    }

    fun refreshFiles() {
        FtpPrefs.save(context, currentConfig())
        val c = currentConfig()
        if (!c.valid) {
            statusOk = false
            status = "请先填服务器地址"
            return
        }
        busy = true
        status = "读取服务器文件列表…"
        statusOk = true
        scope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { FtpBackup.list(c) } }
            busy = false
            res.onSuccess { list ->
                files = list
                filesLoaded = true
                statusOk = true
                status = "服务器上共 " + list.size + " 个备份文件"
            }.onFailure {
                statusOk = false
                status = "读取文件列表失败：" + (it.message ?: "未知错误")
            }
        }
    }

    // ---- 本地文件夹：记住一个默认目录，之后导出/导入都不再挑 ----
    var folder by remember { mutableStateOf(LocalBackup.folder(context)) }
    var folderLabel by remember { mutableStateOf(LocalBackup.folderLabel(context)) }
    // 选完文件夹后接着做原本想做的事
    var pendingAction by remember { mutableStateOf("") }
    var pickList by remember { mutableStateOf<List<LocalBackup.LocalFile>>(emptyList()) }
    var pickOpen by remember { mutableStateOf(false) }

    val treeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri == null) {
            pendingAction = ""
            return@rememberLauncherForActivityResult
        }
        LocalBackup.setFolder(context, uri)
        folder = uri
        folderLabel = LocalBackup.folderLabel(context)
        if (pendingAction.isEmpty()) {
            statusOk = true
            status = "默认文件夹已设为「" + folderLabel + "」"
        }
    }

    fun importFrom(file: LocalBackup.LocalFile) {
        runTask("导入") {
            val json = LocalBackup.read(context, file.uri)
            val counts = BackupJson.import(dao, json)
            "已导入 " + prettyName(file.name) + " · " + counts
        }
    }

    fun doExport() {
        val tree = folder
        if (tree == null) {
            pendingAction = "export"
            treeLauncher.launch(null)
            return
        }
        runTask("导出") {
            val export = BackupJson.export(dao, includeSamples)
            val name = LocalBackup.fileName()
            LocalBackup.writeToFolder(context, tree, name, export.json)
            "已导出 " + name + "\n" + export.counts
        }
    }

    fun doImport() {
        val tree = folder
        if (tree == null) {
            pendingAction = "import"
            treeLauncher.launch(null)
            return
        }
        val list = runCatching { LocalBackup.listBackups(context, tree) }.getOrDefault(emptyList())
        when {
            list.isEmpty() -> {
                statusOk = false
                status = "文件夹「" + folderLabel + "」里还没有备份文件"
            }
            list.size == 1 -> importFrom(list[0])
            else -> {
                pickList = list
                pickOpen = true
            }
        }
    }

    // 选完文件夹后，继续做刚才想做的那件事
    LaunchedEffect(folder, pendingAction) {
        if (folder == null || pendingAction.isEmpty()) return@LaunchedEffect
        val action = pendingAction
        pendingAction = ""
        if (action == "export") doExport() else doImport()
    }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    LiquidBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "‹ 返回",
                    color = AccentCyan,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .clickable { onBack() }
                        .padding(vertical = 8.dp, horizontal = 4.dp)
                )
                Spacer(Modifier.weight(1f))
            }
            Text("设置", color = GlassText, fontSize = 25.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))

            // ---------- 后台常驻 ----------
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("后台常驻监测", color = GlassText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            if (enabled) "运行中 · 插电自动开始，拔电自动结束" else "已关闭 · 只有打开应用时才会记到插拔",
                            color = if (enabled) AccentMint else TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = { on ->
                            enabled = on
                            WatcherPrefs.setEnabled(context, on)
                            if (on && Build.VERSION.SDK_INT >= 33) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = LocalMono.current.onAccent,
                            checkedTrackColor = LocalMono.current.accent,
                            uncheckedThumbColor = LocalMono.current.tertiary,
                            uncheckedTrackColor = LocalMono.current.surfaceElevated
                        )
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "锁屏、切后台都会继续每秒采样。小米/OPPO/vivo 还需做三件事：① 电池优化设为「不限制」；" +
                        "② 允许自启动；③ 在最近任务里给本应用加锁。否则系统会把进程冻结，导致锁屏期间采不到数据。",
                    color = TextSecondary,
                    fontSize = 11.sp
                )
                Spacer(Modifier.height(10.dp))
                GlassButton(
                    text = "允许自启动（小米 / OPPO / vivo）",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { openAutoStart(context) }
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton(
                        text = "忽略电池优化",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            try {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                        Uri.parse("package:" + context.packageName)
                                    )
                                )
                            } catch (_: Exception) {
                                try {
                                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                } catch (_: Exception) { }
                            }
                        }
                    )
                    GlassButton(
                        text = "应用详情",
                        modifier = Modifier.weight(1f),
                        primary = true,
                        onClick = {
                            try {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:" + context.packageName)
                                    )
                                )
                            } catch (_: Exception) { }
                        }
                    )
                }
            }

            // ---------- 备份与恢复（默认收起） ----------
            Spacer(Modifier.height(12.dp))
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                onClick = { backupOpen = !backupOpen }
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "备份与恢复",
                            style = BodyStyle.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Spacer(Modifier.height(2.dp))
                        Text("手机文件夹 · 局域网 FTP", style = FootnoteStyle)
                    }
                    Text(
                        if (backupOpen) "收起" else "展开",
                        color = AccentCyan,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            AnimatedVisibility(visible = backupOpen) {
                Column {
                    // ---------- 本地文件夹备份 ----------
                    Spacer(Modifier.height(12.dp))
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "备份到手机文件夹",
                            style = BodyStyle.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Spacer(Modifier.height(8.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    pendingAction = ""
                                    treeLauncher.launch(folder)
                                }
                                .padding(vertical = 4.dp)
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (folder == null) "默认文件夹：未选择" else "默认文件夹：" + folderLabel.ifEmpty { "已选择" },
                                    style = BodyStyle.copy(fontSize = 13.sp)
                                )
                                Text(
                                    if (folder == null) "点这里选一个（Download、Documents 都行），以后直接存这里"
                                    else "点这里可以换一个文件夹",
                                    style = FootnoteStyle
                                )
                            }
                            Text(
                                if (folder == null) "选择" else "更改",
                                color = AccentCyan,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GlassButton(
                                text = if (busy) "处理中…" else "立即导出",
                                modifier = Modifier.weight(1f),
                                primary = true,
                                enabled = !busy,
                                onClick = { doExport() }
                            )
                            GlassButton(
                                text = "从文件夹导入",
                                modifier = Modifier.weight(1f),
                                enabled = !busy,
                                onClick = { doImport() }
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("包含每秒采样点", style = BodyStyle.copy(fontSize = 13.sp))
                                Text("勾上后曲线也能一起恢复，文件会大一些", style = FootnoteStyle)
                            }
                            Switch(
                                checked = includeSamples,
                                onCheckedChange = { includeSamples = it },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = LocalMono.current.onAccent,
                                    checkedTrackColor = LocalMono.current.accent,
                                    uncheckedThumbColor = LocalMono.current.tertiary,
                                    uncheckedTrackColor = LocalMono.current.surfaceElevated
                                )
                            )
                        }
                    }

            // ---------- 局域网 FTP 备份 ----------
            Spacer(Modifier.height(12.dp))
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("局域网 FTP 备份", color = GlassText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(3.dp))
                Text(
                    "把记录以 JSON 文件备份到同一 WiFi 下的 FTP 服务器（NAS、电脑、路由器均可）",
                    color = TextSecondary,
                    fontSize = 11.sp
                )
                Spacer(Modifier.height(12.dp))

                GlassTextField(value = host, onValueChange = { host = it }, label = "服务器地址", placeholder = "192.168.1.10")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassTextField(
                        value = port,
                        onValueChange = { port = it.filter { c -> c.isDigit() }.take(5) },
                        modifier = Modifier.weight(1f),
                        label = "端口",
                        placeholder = "21"
                    )
                    GlassTextField(
                        value = dir,
                        onValueChange = { dir = it },
                        modifier = Modifier.weight(2f),
                        label = "远程目录",
                        placeholder = "/backup"
                    )
                }
                Spacer(Modifier.height(8.dp))
                GlassTextField(value = user, onValueChange = { user = it }, label = "用户名", placeholder = "留空则匿名登录")
                Spacer(Modifier.height(8.dp))
                GlassTextField(value = pass, onValueChange = { pass = it }, label = "密码", placeholder = "可选")

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton(
                        text = "保存配置",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            FtpPrefs.save(context, currentConfig())
                            statusOk = true
                            status = "配置已保存"
                        }
                    )
                    GlassButton(
                        text = "测试连接",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            FtpPrefs.save(context, currentConfig())
                            val c = currentConfig()
                            if (!c.valid) {
                                statusOk = false
                                status = "请先填服务器地址"
                            } else {
                                runTask("测试连接") { FtpBackup.test(c) }
                            }
                        }
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton(
                        text = if (busy) "处理中…" else "立即备份",
                        modifier = Modifier.weight(1f),
                        primary = true,
                        enabled = !busy,
                        onClick = {
                            FtpPrefs.save(context, currentConfig())
                            val c = currentConfig()
                            if (!c.valid) {
                                statusOk = false
                                status = "请先填服务器地址"
                            } else {
                                runTask("备份", onSuccess = { refreshFiles() }) {
                                    val export = BackupJson.export(dao, includeSamples)
                                    val name = FtpBackup.upload(c, export.json)
                                    "已上传 $name（${export.counts.devices} 台设备 / ${export.counts.records} 条记录）"
                                }
                            }
                        }
                    )
                    GlassButton(
                        text = "从服务器恢复",
                        modifier = Modifier.weight(1f),
                        enabled = !busy,
                        onClick = {
                            FtpPrefs.save(context, currentConfig())
                            val c = currentConfig()
                            if (!c.valid) {
                                statusOk = false
                                status = "请先填服务器地址"
                            } else {
                                runTask("恢复") {
                                    val (name, json) = FtpBackup.downloadLatest(c)
                                    val counts = BackupJson.import(dao, json)
                                    "已从 $name 恢复：新增 ${counts.devices} 台设备、${counts.records} 条记录"
                                }
                            }
                        }
                    )
                }

                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "服务器上的备份" + (if (filesLoaded) "（" + files.size + "）" else ""),
                        color = GlassText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (busy) "读取中…" else "刷新列表",
                        color = AccentCyan,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clickable(enabled = !busy) { refreshFiles() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Spacer(Modifier.height(6.dp))
                if (!filesLoaded) {
                    Text("点「刷新列表」读取服务器上的备份文件", color = TextSecondary, fontSize = 11.sp)
                } else if (files.isEmpty()) {
                    Text("服务器目录里还没有备份文件", color = TextSecondary, fontSize = 11.sp)
                } else {
                    val c = currentConfig()
                    files.forEach { name ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(vertical = 6.dp)
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(prettyName(name), color = GlassText, fontSize = 12.sp)
                                Text(name, color = TextSecondary, fontSize = 9.sp)
                            }
                            Text(
                                text = "恢复",
                                color = AccentCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clickable(enabled = !busy) {
                                        runTask("恢复") {
                                            val pair = FtpBackup.downloadLatest(c, name)
                                            val counts = BackupJson.import(dao, pair.second)
                                            "已从 " + pair.first + " 恢复：新增 " + counts.devices +
                                                " 台设备、" + counts.records + " 条记录"
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            )
                            Text(
                                text = "删除",
                                color = WarnRed,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clickable(enabled = !busy) {
                                        runTask("删除") {
                                            FtpBackup.delete(c, name)
                                            files = files.toMutableList().also { it.remove(name) }
                                            "已删除 " + name
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            if (pickOpen) {
                val mono = LocalMono.current
                AlertDialog(
                    onDismissRequest = { pickOpen = false },
                    containerColor = mono.surface,
                    title = {
                        Text(
                            "选择要恢复的备份",
                            style = BodyStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = mono.label
                        )
                    },
                    text = {
                        Column(
                            Modifier
                                .heightIn(max = 340.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            pickList.forEach { file ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !busy) {
                                            pickOpen = false
                                            importFrom(file)
                                        }
                                        .padding(vertical = 10.dp)
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            prettyName(file.name),
                                            color = mono.label,
                                            fontSize = 14.sp
                                        )
                                        Text("点击恢复这一份", color = mono.tertiary, fontSize = 11.sp)
                                    }
                                    Text(
                                        "恢复",
                                        color = mono.accent,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { pickOpen = false }) {
                            Text("取消", color = mono.accent)
                        }
                    }
                )
            }

            if (status.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                GlassCard(modifier = Modifier.fillMaxWidth(), corner = 18.dp, contentPadding = 14.dp) {
                    Text(
                        text = status,
                        color = if (statusOk) AccentMint else WarnRed,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("备份说明", style = BodyStyle.copy(fontWeight = FontWeight.SemiBold))
                Spacer(Modifier.height(6.dp))
                Text(
                    "· 一个 JSON 文件装下全部数据：设备、每次充电的起止与电量、以及每个会话的每秒采样点\n" +
                        "· 导出到手机文件夹用系统的文件选择器，不需要存储权限；文件放在 Download、Documents 里都行\n" +
                        "· 恢复是「合并」：同名同类型的设备复用，同一条记录（同一开始时间）不会重复导入\n" +
                        "· 采样点按会话分批写入，恢复后曲线可直接画出来\n" +
                        "· FTP 服务器需开启被动模式（PASV，绝大多数默认就是）",
                    style = FootnoteStyle
                )
            }
                }
            }

            Spacer(Modifier.height(12.dp))
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("读数自检", style = BodyStyle.copy(fontWeight = FontWeight.SemiBold))
                Spacer(Modifier.height(4.dp))
                Text(
                    "别的手机上如果看不到电流、功率或温度，在这里生成一份自检报告，复制发我 —— 里面是每一路读数的原始值，能直接看出是在哪一层被挡住的。",
                    style = FootnoteStyle
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton(
                        text = if (busy) "读取中…" else "生成自检报告",
                        modifier = Modifier.weight(1f),
                        enabled = !busy,
                        onClick = {
                            busy = true
                            scope.launch {
                                val text = withContext(Dispatchers.IO) { SensorDiagnostics.report(context) }
                                busy = false
                                diag = text
                            }
                        }
                    )
                    if (diag.isNotEmpty()) {
                        GlassButton(
                            text = "复制",
                            modifier = Modifier.weight(0.62f),
                            onClick = {
                                clipboard.setText(AnnotatedString(diag))
                                statusOk = true
                                status = "自检报告已复制，直接粘贴发过来就行"
                            }
                        )
                    }
                }
                if (diag.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = diag,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = LocalMono.current.secondary,
                            lineHeight = 15.sp
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}
