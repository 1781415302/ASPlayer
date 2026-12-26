package app.asplayer

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import androidx.core.net.toUri
import java.io.File
import java.io.IOException
import kotlinx.coroutines.*

enum class FileCommand { MENU, MOVE, RENAME, DELETE, DETAILS }

data class FileRequest(val files: List<LocalFile>, val parent: String, val operation: FileCommand = FileCommand.MENU)
data class ChangedFile(val source: LocalFile, val newName: String?, val newId: String? = null)

fun validSegment(name: String) = name.isNotBlank() && name != "." && name != ".." &&
    name.none { it in "/\\:*?\"<>|" || it.isISOControl() } && name == name.trim() && !name.endsWith('.')

fun validFolder(path: String) = path.isNotEmpty() && path.split('/').all(::validSegment)

private fun Context.ensureFree(volume: String, folder: String, name: String) {
    if (Build.VERSION.SDK_INT < 29) return
    val files = MediaStore.Files.getContentUri(volume)
    val where = "relative_path = ? AND _display_name = ? COLLATE NOCASE"
    val cursor = contentResolver.query(files,arrayOf("_id"),where,arrayOf("$folder/",name),null)
        ?: throw IOException("无法检查目标目录")
    cursor.use { if (it.moveToFirst()) throw IOException("目标已存在同名文件") }
}

@Suppress("DEPRECATION")
private fun Context.editFile(file: LocalFile, action: FileCommand, path: String, input: String): ChangedFile {
    val uri = file.id.toUri()
    if (file.document) {
        if (action == FileCommand.DELETE) {
            if (!DocumentsContract.deleteDocument(contentResolver,uri)) throw IOException("删除失败")
            return ChangedFile(file,null)
        }
        require(action == FileCommand.RENAME)
        val result = DocumentsContract.renameDocument(contentResolver,uri,input)
            ?: throw IOException("此目录不支持重命名")
        val actual = contentResolver.query(result,arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),null,null,null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: input
        return ChangedFile(file,actual,result.toString())
    }
    if (action == FileCommand.DELETE) {
        if (contentResolver.delete(uri,null,null) != 1) throw IOException("删除失败")
        return ChangedFile(file,null)
    }
    val rename = action == FileCommand.RENAME
    val name = if (rename) input else file.name
    val destination = if (rename) path.substringAfter('/',"") else input
    if (Build.VERSION.SDK_INT >= 29) {
        ensureFree(path.substringBefore('/'),destination,name)
        val values = ContentValues()
        if (rename) values.put(MediaColumns.DISPLAY_NAME,name)
        else values.put(MediaColumns.RELATIVE_PATH,"$destination/")
        if (contentResolver.update(uri,values,null,null) != 1) throw IOException("系统拒绝更改此文件")
        val realName = contentResolver.query(uri,arrayOf(MediaColumns.DISPLAY_NAME),null,null,null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        return ChangedFile(file,realName ?: name)
    }
    val source = contentResolver.query(uri,arrayOf(MediaColumns.DATA),null,null,null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }?.let(::File)
        ?: throw IOException("文件不可读取")
    val base = source.parentFile ?: throw IOException("找不到文件夹")
    val target = if (rename) File(base,name) else {
        var volume = base
        repeat(path.count { it=='/' }) { volume = volume.parentFile ?: throw IOException("无法确定存储空间") }
        val parent = File(volume,destination).canonicalFile
        if (!parent.path.startsWith(volume.canonicalPath + File.separator)) throw IOException("目录无效")
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("无法创建文件夹")
        File(parent,name)
    }
    if (target.exists()) throw IOException("目标已存在同名文件")
    java.nio.file.Files.move(source.toPath(),target.toPath())
    try {
        val changes = ContentValues().apply { put(MediaColumns.DATA,target.path); put(MediaColumns.DISPLAY_NAME,name) }
        if (contentResolver.update(uri,changes,null,null) != 1) throw IOException("媒体库未更新")
    } catch (e: Exception) {
        java.nio.file.Files.move(target.toPath(),source.toPath())
        throw e
    }
    return ChangedFile(file,name)
}

suspend fun Context.changeFiles(
    request: FileRequest, input: String, authorize: suspend (IntentSender?) -> Boolean,
    changed: (ChangedFile) -> Unit
): String {
    val files = request.files
    val command = request.operation
    val cancelled = "已取消操作"
    val indexed = files.filterNot { it.document }
    var done = 0
    if (Build.VERSION.SDK_INT >= 30 && indexed.isNotEmpty()) {
        val uris = indexed.map { it.id.toUri() }
        val delete = command == FileCommand.DELETE
        val prompt = if (delete) MediaStore.createDeleteRequest(contentResolver,uris)
            else MediaStore.createWriteRequest(contentResolver,uris)
        if (!authorize(prompt.intentSender)) return cancelled
        if (delete) {
            indexed.forEach { changed(ChangedFile(it,null)) }
            done = indexed.size
        }
    } else if (Build.VERSION.SDK_INT <= 28 && indexed.isNotEmpty() && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        != PackageManager.PERMISSION_GRANTED && !authorize(null)) return cancelled

    var reason = ""
    for (file in files) {
        if (command == FileCommand.DELETE && Build.VERSION.SDK_INT >= 30 && !file.document) continue
        suspend fun applyOne() = withContext(Dispatchers.IO) { editFile(file,command,request.parent,input) }
        try {
            val result = try { applyOne() } catch (e: SecurityException) {
                if (Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException) {
                    if (!authorize(e.userAction.actionIntent.intentSender)) break
                    applyOne()
                } else throw e
            }
            changed(result)
            done++
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            reason = when (e) {
                is IOException -> e.message ?: "读写失败"
                is IllegalArgumentException -> "系统不支持此目录，请尝试 Music 或 Movies 下的文件夹"
                else -> "请检查文件权限和目标目录"
            }
        }
    }
    val success = if (command == FileCommand.DELETE) "已永久删除" else "操作完成"
    return if (done == files.size) "$success · $done 项"
        else "已完成 $done / ${files.size} 项，${reason.ifBlank { "操作已取消" }}"
}
