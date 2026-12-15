package com.battery.tracker.backup

import com.battery.tracker.util.FtpConfig
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 局域网 FTP 备份：上传/列举/下载 JSON 备份文件 */
object FtpBackup {

    private fun open(config: FtpConfig): FTPClient {
        val client = FTPClient()
        client.connectTimeout = 10_000
        client.defaultTimeout = 15_000
        client.connect(config.host.trim(), config.port.coerceIn(1, 65535))
        client.enterLocalPassiveMode()
        client.setControlEncoding("UTF-8")
        val ok = when {
            config.user.isBlank() -> client.login("anonymous", "anonymous")
            else -> client.login(config.user, config.password)
        }
        if (!ok) {
            val code = client.replyCode
            try { client.disconnect() } catch (_: Exception) { }
            throw IllegalIOException("登录失败（账号或密码不对，code=$code）")
        }
        client.setFileType(FTP.BINARY_FILE_TYPE)
        client.enterLocalPassiveMode()
        return client
    }

    class IllegalIOException(message: String) : Exception(message)

    private fun remoteDir(config: FtpConfig): String {
        val d = config.dir.trim().ifEmpty { "/" }
        return if (d.startsWith("/")) d else "/$d"
    }

    fun test(config: FtpConfig): String {
        val client = open(config)
        try {
            if (!client.changeWorkingDirectory(remoteDir(config))) {
                throw IllegalIOException("连接成功，但打不开远程目录 ${remoteDir(config)}")
            }
            val all = namesOf(client)
            val backups = all.filter { isBackup(it) }
            return if (backups.isEmpty()) {
                "连接成功，目录内有 ${all.size} 个文件，其中 0 个备份"
            } else {
                "连接成功，目录内有 ${all.size} 个文件，识别到 ${backups.size} 个备份"
            }
        } finally {
            try { client.logout(); client.disconnect() } catch (_: Exception) { }
        }
    }

    fun upload(config: FtpConfig, content: String): String {
        val client = open(config)
        val name = BackupJson.FILE_PREFIX +
            SimpleDateFormat("yyyyMMdd-HHmmss", Locale.CHINA).format(Date()) + ".json"
        try {
            val dir = remoteDir(config)
            if (!client.changeWorkingDirectory(dir)) {
                // 目录不存在：逐级创建后再进，创建失败就明确报错，避免文件被写到别处
                var acc = ""
                dir.trim('/').split('/').filter { it.isNotEmpty() }.forEach { seg ->
                    acc = "$acc/$seg"
                    runCatching { client.makeDirectory(acc) }
                }
                if (!client.changeWorkingDirectory(dir)) {
                    throw IllegalIOException("远程目录 $dir 不存在且创建失败，请在服务器上先建好这个目录")
                }
            }
            val bytes = content.toByteArray(Charsets.UTF_8)
            val ok = client.storeFile(name, ByteArrayInputStream(bytes))
            if (!ok) throw IllegalIOException("上传失败，服务器返回 ${client.replyCode} ${client.replyString}")
            return name
        } finally {
            try { client.logout(); client.disconnect() } catch (_: Exception) { }
        }
    }

    /** 列出服务器上的备份文件（新的在前） */
    fun list(config: FtpConfig): List<String> {
        val client = open(config)
        try {
            if (!client.changeWorkingDirectory(remoteDir(config))) {
                throw IllegalIOException("打不开远程目录 ${remoteDir(config)}")
            }
            return list(client)
        } finally {
            try { client.logout(); client.disconnect() } catch (_: Exception) { }
        }
    }

    fun downloadLatest(config: FtpConfig, preferred: String? = null): Pair<String, String> {
        val client = open(config)
        try {
            if (!client.changeWorkingDirectory(remoteDir(config))) {
                throw IllegalIOException("打不开远程目录 ${remoteDir(config)}")
            }
            val target = preferred ?: list(client).firstOrNull()
                ?: throw IllegalIOException("服务器上没有备份文件（文件名需以 ${BackupJson.FILE_PREFIX} 开头、以 .json 结尾）")
            val out = ByteArrayOutputStream()
            val ok = client.retrieveFile(target, out)
            if (!ok) throw IllegalIOException("下载失败，服务器返回 ${client.replyCode} ${client.replyString}")
            return target to out.toString("UTF-8")
        } finally {
            try { client.logout(); client.disconnect() } catch (_: Exception) { }
        }
    }

    fun delete(config: FtpConfig, name: String) {
        val client = open(config)
        try {
            client.changeWorkingDirectory(remoteDir(config))
            if (!client.deleteFile(name)) {
                throw IllegalIOException("删除失败，服务器返回 ${client.replyCode} ${client.replyString}")
            }
        } finally {
            try { client.logout(); client.disconnect() } catch (_: Exception) { }
        }
    }

    /**
     * 不同 FTP 服务器对目录请求的应答差别很大：
     * · 规范的会回纯文件名（NLST）
     * · 也有把 LIST 的 "-rw-r--r-- 1 owner group 850 Nov 23 16:29 name" 整行当成 NLST 结果返回的
     * 这里优先用解析后的列表，解析不到再按「最后一段」从原始行里抠文件名。
     */
    private fun namesOf(client: FTPClient): List<String> {
        val parsed = runCatching {
            client.listFiles()?.map { it.name }
                ?.filter { it.isNotBlank() && it != "." && it != ".." }
                .orEmpty()
        }.getOrDefault(emptyList())
        if (parsed.isNotEmpty()) return parsed.distinct()

        val raw = runCatching { client.listNames()?.toList().orEmpty() }.getOrDefault(emptyList())
        return raw.asSequence()
            .flatMap { it.split('\n', '\r').asSequence() }
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .map { line ->
                val first = line.firstOrNull()
                if (first == '-' || first == 'd' || first == 'l') {
                    // 典型 ls 输出，文件名在最后一个空白之后
                    line.split(Regex("\\s+")).lastOrNull().orEmpty()
                } else {
                    line.substringAfterLast('/').substringAfterLast('\\')
                }
            }
            .filter { it.isNotEmpty() && !it.startsWith("total") }
            .distinct()
            .toList()
    }

    private fun isBackup(name: String): Boolean =
        name.startsWith(BackupJson.FILE_PREFIX, ignoreCase = true) &&
            name.endsWith(".json", ignoreCase = true)

    private fun list(client: FTPClient): List<String> {
        val all = namesOf(client)
        val strict = all.filter { isBackup(it) }
        // 有些服务器会改文件名（加前缀/后缀），严格匹配不到时退回「任意 .json」
        val loose = if (strict.isEmpty()) {
            all.filter { it.endsWith(".json", ignoreCase = true) }
        } else strict
        return loose.sortedDescending()
    }
}
