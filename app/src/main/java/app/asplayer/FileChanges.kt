package app.asplayer

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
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
    if (Build.VERSION.SDK_INT >= 30) {
        val uris = files.map { it.id.toUri() }
        val trash = command == FileCommand.DELETE
        val prompt = if (trash) MediaStore.createTrashRequest(contentResolver,uris,true)
            else MediaStore.createWriteRequest(contentResolver,uris)
        if (!authorize(prompt.intentSender)) return cancelled
        if (trash) {
            files.forEach { changed(ChangedFile(it,null)) }
            return "已移入系统回收站 · ${files.size} 项"
        }
    } else if (Build.VERSION.SDK_INT <= 28 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        != PackageManager.PERMISSION_GRANTED && !authorize(null)) return cancelled

    var done = 0
    var reason = ""
    for (file in files) {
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
    return if (done == files.size) "操作完成 · $done 项"
        else "已完成 $done / ${files.size} 项，${reason.ifBlank { "操作已取消" }}"
}
