package app.asplayer

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.os.Build
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.media3.common.Player
import kotlinx.coroutines.*

private fun Player.applyChange(change: ChangedFile) {
    val id = change.source.id
    val legacyId = id.replace("/external_primary/","/external/")
    for (i in mediaItemCount-1 downTo 0) {
        val item = getMediaItemAt(i)
        if (item.mediaId != id && item.mediaId != legacyId) continue
        if (change.newName == null) {
            if (currentMediaItemIndex == i) pause()
            removeMediaItem(i)
        } else if (item.mediaMetadata.title != change.newName) {
            replaceMediaItem(i,change.source.copy(name=change.newName).asItem())
        }
    }
}

@Composable
fun FileTools(
    request: FileRequest, player: Player, destinations: List<String>,
    close: (refresh: Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val files = request.files
    val first = files.first()
    val single = files.size==1
    val label = if (single) first.name else "已选 ${files.size} 项"
    val folder = request.parent.substringAfter('/',"")
    var action by remember { mutableStateOf(request.operation) }
    var permission by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    var busy by remember { mutableStateOf(false) }
    val sender = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        permission?.complete(it.resultCode == Activity.RESULT_OK)
    }
    val legacy = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permission?.complete(it) }
    fun toast(message: String) = Toast.makeText(context,message,Toast.LENGTH_LONG).show()
    fun run(input: String) {
        busy = true
        scope.launch {
            try {
                val result = context.changeFiles(request.copy(operation=action),input,{ intent ->
                    val waiting = CompletableDeferred<Boolean>()
                    permission = waiting
                    if (intent == null) legacy.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    else sender.launch(IntentSenderRequest.Builder(intent).build())
                    waiting.await()
                }) { player.applyChange(it) }
                toast(result)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { toast("无法完成操作，请检查存储权限。") }
            finally { busy=false; close(true) }
        }
    }
    val ext = first.name.substringAfterLast('.', "")
    val suffix = if (ext.isEmpty()) "" else ".$ext"
    var name by remember { mutableStateOf(first.name.removeSuffix(suffix)) }
    val defaultRoot = if (first.video) "Movies" else "Music"
    var destination by remember { mutableStateOf(defaultRoot + "/ASMR") }
    val valid = when (action) {
        FileCommand.RENAME -> validSegment(name) && name+suffix!=first.name
        FileCommand.MOVE -> validFolder(destination) && !folder.equals(destination,ignoreCase=true)
        else -> true
    }
    val trash = Build.VERSION.SDK_INT >= 30
    val deleteLabel = if (trash) "移入回收站" else "永久删除"
    AlertDialog(onDismissRequest={ if (!busy) close(false) },title={
        Text(when(action) {
            FileCommand.MENU -> label
            FileCommand.RENAME -> "重命名"
            FileCommand.DELETE -> deleteLabel
            FileCommand.MOVE -> "移动到"
            FileCommand.DETAILS -> "文件信息"
        },maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    },text={
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else when (action) {
                FileCommand.MENU -> {
                    TextButton({
                        val start = if (player.mediaItemCount>0) player.currentMediaItemIndex+1 else 0
                        player.addMediaItems(start,files.map { it.asItem() })
                        if (start==0) player.prepare()
                        toast("已加入下一项播放")
                        close(false)
                    }) { Text("下一项播放") }
                    TextButton({
                        player.addMediaItems(files.map { it.asItem() })
                        if (player.playbackState==Player.STATE_IDLE) player.prepare()
                        toast("已添加到队尾")
                        close(false)
                    }) { Text("添加到队尾") }
                    TextButton({
                        val uris = ArrayList(files.map { it.id.toUri() })
                        val share = Intent(if (single) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
                            type = if (first.video) "video/*" else "audio/*"
                            if (single) putExtra(Intent.EXTRA_STREAM,uris.first())
                            else putParcelableArrayListExtra(Intent.EXTRA_STREAM,uris)
                            clipData = ClipData.newUri(context.contentResolver,"媒体",uris.first()).apply {
                                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
                            }
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        runCatching { context.startActivity(Intent.createChooser(share,"分享文件")) }
                            .onFailure { toast("无法分享文件") }
                        close(false)
                    }) { Text("分享") }
                    if (single) TextButton({ action=FileCommand.RENAME }) { Text("重命名") }
                    TextButton({ action=FileCommand.MOVE }) { Text("移动到文件夹") }
                    TextButton({ action=FileCommand.DETAILS }) { Text("文件信息") }
                    TextButton({ action=FileCommand.DELETE }) { Text(deleteLabel,color=MaterialTheme.colorScheme.error) }
                }
                FileCommand.RENAME -> {
                    OutlinedTextField(name,{ name=it },singleLine=true,label={ Text("文件名") },suffix={ Text(suffix) })
                    Text("保留扩展名，不覆盖同名文件。")
                }
                FileCommand.MOVE -> {
                    Text("同一存储空间内移动，可选择已有目录，或输入新目录路径。")
                    OutlinedTextField(destination,{ destination=it },label={ Text("目标目录") },singleLine=true,
                        modifier=Modifier.fillMaxWidth().padding(vertical=10.dp))
                    (listOf(defaultRoot)+destinations).distinct().filter { it.isNotEmpty() && it!=folder }.forEach { path ->
                        TextButton({ destination=path }) { Text(path) }
                    }
                }
                FileCommand.DELETE -> {
                    Text(label)
                    Text(if (trash) "所选原文件将移入系统回收站，同时从播放队列中移除。" else
                        "将永久删除所选原文件。此操作无法撤销。",Modifier.padding(top=10.dp))
                }
                FileCommand.DETAILS -> {
                    Text(request.parent.replaceFirst("external_primary","内部存储"))
                    Text(Formatter.formatFileSize(context,files.sumOf { it.bytes })+" · "+clock(files.sumOf { it.duration.coerceAtLeast(0) }))
                    files.forEach { Text(it.name,Modifier.padding(top=8.dp)) }
                }
            }
        }
    },confirmButton={
        if (!busy && action!=FileCommand.MENU && action!=FileCommand.DETAILS)
            TextButton(enabled=valid,onClick={ run(if (action==FileCommand.RENAME) name+suffix else destination) }) {
                Text(when (action) {
                    FileCommand.MOVE -> "确认移动"
                    FileCommand.RENAME -> "保存"
                    else -> deleteLabel
                })
            }
    },dismissButton={ if (!busy) TextButton({ close(false) }) { Text(if(action==FileCommand.DETAILS) "关闭" else "取消") } })
}
