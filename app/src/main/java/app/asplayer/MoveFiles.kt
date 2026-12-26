package app.asplayer

import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.net.toUri
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.*

class LocalDirectory : ActivityResultContracts.OpenDocumentTree() {
    override fun createIntent(context: Context, input: Uri?): Intent =
        super.createIntent(context,input).putExtra(Intent.EXTRA_LOCAL_ONLY,true)
}

private const val localAuthority = "com.android.externalstorage.documents"

fun folderPath(tree: Uri): String? {
    if (tree.authority != localAuthority) return null
    val id = DocumentsContract.getTreeDocumentId(tree)
    val volume = id.substringBefore(':').let { if (it == "primary") "external_primary" else it.lowercase() }
    val relative = id.substringAfter(':',"").trim('/')
    return if (relative.isEmpty()) volume else "$volume/$relative"
}

fun folderLabel(tree: Uri): String = folderPath(tree)?.replaceFirst("external_primary","内部存储")
    ?: DocumentsContract.getTreeDocumentId(tree)

fun directMove(request: FileRequest, path: String?): Boolean {
    if (request.files.any { it.document }) return false
    if (path == null || path.substringBefore('/') != request.parent.substringBefore('/')) return false
    val top = path.substringAfter('/',"").substringBefore('/')
    return if (request.files.first().video) top=="Movies" || top=="DCIM"
        else top in listOf("Music","Podcasts","Audiobooks","Ringtones","Alarms","Notifications")
}

private fun Context.namesIn(parent: Uri): MutableSet<String> {
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(parent,DocumentsContract.getDocumentId(parent))
    val cursor = contentResolver.query(children,arrayOf(Document.COLUMN_DISPLAY_NAME),null,null,null)
        ?: throw IOException("无法读取目标目录")
    return cursor.use {
        val names = mutableSetOf<String>()
        while (it.moveToNext()) names.add(it.getString(0).lowercase())
        names
    }
}

private fun Context.create(parent: Uri, type: String, name: String): Uri =
    DocumentsContract.createDocument(contentResolver,parent,type,name)
        ?: throw IOException("无法在此位置新建文件或目录")

private suspend fun Context.copyAndVerify(
    file: LocalFile, folder: Uri, report: (Long) -> Unit
): Uri {
    val resolver = contentResolver
    val source = file.id.toUri()
    val mime = resolver.getType(source) ?: "application/octet-stream"
    val target = create(folder,mime,file.name)
    val digest = MessageDigest.getInstance("SHA-256")
    val job = currentCoroutineContext()
    val buf = ByteArray(256*1024)
    var complete = false
    try {
        var total = 0L
        val input = resolver.openInputStream(source) ?: throw IOException("无法打开原文件")
        input.use { src ->
            val output = resolver.openOutputStream(target,"w") ?: throw IOException("目标目录不可写")
            output.use { dst ->
                while (true) {
                    job.ensureActive()
                    val length = src.read(buf)
                    if (length<0) break
                    dst.write(buf,0,length)
                    digest.update(buf,0,length)
                    total += length
                    report(total)
                }
            }
        }
        if (total == 0L || (file.bytes > 0 && total != file.bytes)) throw IOException("原文件大小已变化")
        val expected = digest.digest()
        val stored = resolver.openInputStream(target) ?: throw IOException("目标文件无法校验")
        stored.use { stream ->
            while (true) {
                job.ensureActive()
                val length = stream.read(buf)
                if (length<0) break
                digest.update(buf,0,length)
            }
        }
        if (!expected.contentEquals(digest.digest())) throw IOException("目标文件校验失败")
        complete = true
        return target
    } finally {
        // Only a new, incomplete destination can be discarded here.
        if (!complete) runCatching { DocumentsContract.deleteDocument(resolver,target) }
    }
}

private fun Context.mediaId(target: Uri, path: String?, source: LocalFile): String? {
    if (Build.VERSION.SDK_INT < 29 || path == null) return null
    val volume = path.substringBefore('/')
    val relative = path.substringAfter('/',"").let { if (it.isEmpty()) "/" else "$it/" }
    val media = if (source.video) MediaStore.Video.Media.getContentUri(volume) else MediaStore.Audio.Media.getContentUri(volume)
    val targetName = contentResolver.query(target,arrayOf(Document.COLUMN_DISPLAY_NAME),null,null,null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return null
    return contentResolver.query(media,arrayOf("_id"),"relative_path=? AND _display_name=?",
        arrayOf(relative,targetName),null)?.use {
        if (it.moveToFirst()) android.content.ContentUris.withAppendedId(media,it.getLong(0)).toString() else null
    }
}

suspend fun Context.moveFiles(
    request: FileRequest, tree: Uri, subfolder: String, authorize: suspend (IntentSender?) -> Boolean,
    report: (String) -> Unit, changed: (ChangedFile) -> Unit
): String {
    val targetPath = folderPath(tree)?.let { if (subfolder.isBlank()) it else "$it/$subfolder" }
    if (targetPath.equals(request.parent,true)) return "文件已在此目录中"
    val parent = DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree))
    val (folder,names) = withContext(Dispatchers.IO) {
        val children = namesIn(parent)
        if (subfolder.isBlank()) parent to children else {
            if (!validSegment(subfolder) || subfolder.lowercase() in children) throw IOException("文件夹名称无效或已存在")
            val created = create(parent,Document.MIME_TYPE_DIR,subfolder)
            created to namesIn(created)
        }
    }
    val pending = request.files.filter { names.add(it.name.lowercase()) }
    if (pending.isEmpty()) return "目标目录已有同名文件，未移动"
    val conflicts = request.files.size - pending.size
    val suffix = if (conflicts>0) "，跳过 $conflicts 个同名文件" else ""
    if (directMove(request,targetPath)) {
        return changeFiles(request.copy(files=pending),requireNotNull(targetPath).substringAfter('/'),authorize,changed) + suffix
    }

    val copies = mutableMapOf<String,String?>()
    for ((i,file) in pending.withIndex()) {
        try {
            val target = withContext(Dispatchers.IO) {
                var last = -1
                copyAndVerify(file,folder) { bytes ->
                    val percent = (bytes*100/file.bytes.coerceAtLeast(1)).toInt().coerceIn(0,100)
                    if (percent!=last) {
                        last=percent
                        report("复制与校验 ${i+1}/${pending.size} · $percent%")
                    }
                }
            }
            copies[file.id] = withContext(Dispatchers.IO) { runCatching { mediaId(target,targetPath,file) }.getOrNull() }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Keep the source if the copy is incomplete. */ }
    }
    val verified = pending.filter { it.id in copies }
    if (verified.isEmpty()) return "复制或校验失败，已保留原文件"
    report("已校验 ${verified.size} 项，等待移除原文件")
    var moved = 0
    try {
        changeFiles(request.copy(files=verified,operation=FileCommand.DELETE),"",authorize) {
            moved++
            val newId = copies[it.source.id]
            changed(ChangedFile(it.source,if (newId==null) null else it.source.name,newId))
        }
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { /* The verified copies remain available. */ }
    val retained = verified.size-moved
    val failed = pending.size-verified.size
    return "已移动 $moved 项" + (if (retained>0) "，$retained 项已复制，原件保留" else "") +
        (if (failed>0) "，$failed 项失败，原件保留" else "") + suffix
}
