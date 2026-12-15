package com.battery.tracker.util

import android.content.Context

/** 局域网 FTP 备份服务器配置（保存在本机 SharedPreferences） */
data class FtpConfig(
    val host: String = "",
    val port: Int = 21,
    val user: String = "",
    val password: String = "",
    val dir: String = "/"
) {
    val valid: Boolean get() = host.isNotBlank()
}

object FtpPrefs {

    private const val FILE = "ftp"
    private const val K_HOST = "host"
    private const val K_PORT = "port"
    private const val K_USER = "user"
    private const val K_PASS = "pass"
    private const val K_DIR = "dir"

    fun load(context: Context): FtpConfig {
        val sp = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return FtpConfig(
            host = sp.getString(K_HOST, "") ?: "",
            port = sp.getInt(K_PORT, 21),
            user = sp.getString(K_USER, "") ?: "",
            password = sp.getString(K_PASS, "") ?: "",
            dir = sp.getString(K_DIR, "/") ?: "/"
        )
    }

    fun save(context: Context, config: FtpConfig) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(K_HOST, config.host.trim())
            .putInt(K_PORT, config.port)
            .putString(K_USER, config.user)
            .putString(K_PASS, config.password)
            .putString(K_DIR, config.dir)
            .apply()
    }
}
