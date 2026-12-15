package com.battery.tracker.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 本地文件备份：走系统的「选择文件夹」（SAF），不需要存储权限。
 *
 * 记住一个默认文件夹后，导出直接写到这个文件夹里，不用每次再挑；
 * 导入时直接列出这个文件夹里的备份文件，点一下就恢复。
 */
object LocalBackup {

    private const val PREFS = "backup_local"
    private const val KEY_FOLDER = "folder_uri"

    /** battery-backup-20261204-151230.json */
    fun fileName(now: Long = System.currentTimeMillis()): String =
        BackupJson.FILE_PREFIX +
            SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now)) +
            ".json"

    /** 把文件名还原成给人看的时间 */
    fun prettyName(fileName: String): String {
        return try {
            val core = fileName.removePrefix(BackupJson.FILE_PREFIX).removeSuffix(".json")
            val date = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).parse(core)
            if (date == null) fileName
            else SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(date)
        } catch (_: Exception) {
            fileName
        }
    }

    // ---------------- 默认文件夹 ----------------

    fun folder(context: Context): Uri? {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_FOLDER, null) ?: return null
        return runCatching { Uri.parse(raw) }.getOrNull()
    }

    /** 保存默认文件夹并申请持久权限（重启后依然可用） */
    fun setFolder(context: Context, uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_FOLDER, uri.toString()).apply()
    }

    fun clearFolder(context: Context) {
        folder(context)?.let { uri ->
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_FOLDER).apply()
    }

    /** 文件夹显示名，比如「Download」「Documents」，读不到时返回空串 */
    fun folderLabel(context: Context): String {
        val uri = folder(context) ?: return ""
        return runCatching { displayName(context, treeDocumentUri(uri)) }.getOrDefault("")
    }

    /** 记忆的文件夹还能不能读写（用户可能删了文件夹或撤了权限） */
    fun usable(context: Context): Boolean {
        val uri = folder(context) ?: return false
        val hasPerm = context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isWritePermission
        }
        if (!hasPerm) return false
        return runCatching { queryChildren(context, uri); true }.getOrDefault(false)
    }

    private fun treeDocumentUri(tree: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private fun displayName(context: Context, docUri: Uri): String {
        context.contentResolver.query(
            docUri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { c ->
            if (c.moveToFirst()) return c.getString(0) ?: ""
        }
        return ""
    }

    // ---------------- 目录读写 ----------------

    data class LocalFile(val name: String, val uri: Uri, val modified: Long)

    private fun childrenUri(tree: Uri): Uri = DocumentsContract.buildChildDocumentsUriUsingTree(
        tree, DocumentsContract.getTreeDocumentId(tree)
    )

    private fun queryChildren(context: Context, tree: Uri): List<LocalFile> {
        val result = ArrayList<LocalFile>()
        context.contentResolver.query(
            childrenUri(tree),
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            ),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                val mime = c.getString(2) ?: ""
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                val id = c.getString(0) ?: continue
                result += LocalFile(
                    name = name,
                    uri = DocumentsContract.buildDocumentUriUsingTree(tree, id),
                    modified = if (c.isNull(3)) 0L else c.getLong(3)
                )
            }
        }
        return result
    }

    /** 文件夹里的备份文件，最新在前 */
    fun listBackups(context: Context): List<LocalFile> {
        val tree = folder(context) ?: return emptyList()
        return listBackups(context, tree)
    }

    fun listBackups(context: Context, tree: Uri): List<LocalFile> {
        return runCatching {
            queryChildren(context, tree)
                .filter { it.name.startsWith(BackupJson.FILE_PREFIX) && it.name.endsWith(".json") }
                .sortedByDescending { if (it.modified > 0) it.modified else 0L }
        }.getOrDefault(emptyList())
    }

    /**
     * 写进默认文件夹。同名文件先删掉，避免部分 SAF 实现拒绝覆盖。
     * 返回落地的文件 uri，失败抛异常。
     */
    fun writeToFolder(context: Context, tree: Uri, name: String, text: String): Uri {
        val target = queryChildren(context, tree).firstOrNull { it.name == name }
        if (target != null) {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, target.uri) }
        }
        val created = DocumentsContract.createDocument(
            context.contentResolver,
            childrenUri(tree),
            "application/json",
            name
        ) ?: throw IllegalStateException("无法在该文件夹里创建文件，换个文件夹试试")

        context.contentResolver.openOutputStream(created, "wt")?.use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
        } ?: throw IllegalStateException("无法写入该文件夹")

        return created
    }

    fun write(context: Context, uri: Uri, text: String) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
        } ?: throw IllegalStateException("无法写入所选文件")
    }

    fun read(context: Context, uri: Uri): String {
        return context.contentResolver.openInputStream(uri)?.use { input ->
            input.readBytes().toString(Charsets.UTF_8)
        } ?: throw IllegalStateException("无法读取所选文件")
    }
}
