package app.asplayer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private val videoExtensions = setOf("mp4","m4v","mkv","webm","ts","m2ts","mov","avi","flv","3gp","mpg","mpeg","wmv","rmvb","vob","ogv")
private val audioExtensions = setOf("mp3","aac","wav","flac","ogg","oga","opus","m4a","m4b","alac","aiff","amr","ac3","eac3","dts","wma","ape","mka")

internal fun isVideoFile(name: String, mime: String): Boolean? {
    if (name.startsWith(".trashed-") || name.startsWith(".pending-") || name==".nomedia") return null
    return when (name.substringAfterLast('.',"").lowercase()) {
        in videoExtensions -> true
        in audioExtensions -> false
        else -> when {
            mime.startsWith("video/") -> true
            mime.startsWith("audio/") -> false
            else -> null
        }
    }
}

private fun Context.scanTrees() = contentResolver.persistedUriPermissions
    .filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
    .map { it.uri }

private data class Directory(val id: String, val path: String)

// A directory grant lets us enumerate descendants that are not in MediaStore.
// Never remove .nomedia or publish these files to the device-wide media index.
internal suspend fun Context.readScanDirectories(library: MediaLibrary) {
    val fields = arrayOf(Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,
        Document.COLUMN_LAST_MODIFIED,Document.COLUMN_SIZE)
    val job = currentCoroutineContext()
    val trees = scanTrees()
    library.scannedTrees = trees.size
    for (tree in trees) {
        val stack = ArrayDeque<Directory>()
        val visited = hashSetOf<String>()
        val root = DocumentsContract.getTreeDocumentId(tree)
        stack.add(Directory(root,folderPath(tree) ?: "${tree.authority}/$root"))
        while (stack.isNotEmpty()) {
            job.ensureActive()
            val dir = stack.removeLast()
            if (!visited.add(dir.id)) continue
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree,dir.id)
            try {
                val cursor = contentResolver.query(children,fields,null,null,null)
                    ?: throw java.io.IOException("目录不可读")
                cursor.use {
                    while (it.moveToNext()) {
                        job.ensureActive()
                        val id=it.getString(0) ?: continue
                        val name=it.getString(1) ?: continue
                        val mime=it.getString(2).orEmpty()
                        if (mime == Document.MIME_TYPE_DIR) {
                            stack.add(Directory(id,"${dir.path}/$name"))
                            continue
                        }
                        val video=isVideoFile(name,mime) ?: continue
                        val uri=DocumentsContract.buildDocumentUriUsingTree(tree,id)
                        library.add(dir.path,LocalFile(uri.toString(),name,it.getLong(3),it.getLong(4).coerceAtLeast(0),
                            video,0L,dir.path,document=true))
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { library.incomplete=true }
        }
    }
}

@Composable
internal fun ScanDirectories(library: MediaLibrary?, rescan: () -> Unit, close: () -> Unit) {
    val activity = LocalActivity.current as MainActivity
    val resolver = activity.contentResolver
    var roots by remember { mutableStateOf(activity.scanTrees()) }
    fun choose() {
        activity.selectDirectory(null) { uri ->
            if (uri != null) {
                val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
                val write = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                try {
                    try { resolver.takePersistableUriPermission(uri,read or write) }
                    catch (_: SecurityException) { resolver.takePersistableUriPermission(uri,read) }
                    rescan()
                    close()
                } catch (_: SecurityException) {
                    Toast.makeText(activity,"无法保存目录授权，请选择手机本地目录。",Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    AlertDialog(onDismissRequest=close,title={ Text("扫描目录") },text={
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            Text("文件夹没显示时，请添加它或它的上级目录。应用会直接读取所有子目录，包括含 .nomedia 的目录。")
            if (roots.isNotEmpty()) {
                Text("补充找到 ${library?.addedByFolder ?: 0} 个音视频",color=Mint,modifier=Modifier.padding(vertical=12.dp))
                roots.forEach { tree ->
                    HorizontalDivider()
                    Text(folderLabel(tree),Modifier.padding(top=10.dp))
                    TextButton({
                        runCatching {
                            val grant=resolver.persistedUriPermissions.firstOrNull { it.uri==tree }
                            if (grant!=null) {
                                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                    (if (grant.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                                resolver.releasePersistableUriPermission(tree,flags)
                            }
                        }.onFailure { Toast.makeText(activity,"无法移除目录授权",Toast.LENGTH_SHORT).show() }
                        roots=activity.scanTrees()
                        rescan()
                    }) { Text("移出扫描范围",color=Muted) }
                }
                Text("移出扫描范围会撤销目录授权，原文件仍保留。",style=MaterialTheme.typography.bodySmall)
            }
        }
    },confirmButton={ TextButton({ choose() }) { Text("添加扫描目录") } },
        dismissButton={ TextButton(close) { Text("关闭") } })
}
