package app.asplayer

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.LocalActivity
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
    val newId = change.newId ?: id
    val history = Playback.history
    val old = if (history[id] != WatchRecord()) history[id] else history[legacyId]
    if (newId != id && change.newName != null) {
        val time = if (currentMediaItem?.mediaId in listOf(id,legacyId)) currentPosition else old.position
        history.set(newId,old.copy(position=time))
    }
    if (change.newName==null || newId!=id) {
        history.edit(listOf(id,legacyId),WatchEdit.RESET)
    }
    for (i in mediaItemCount-1 downTo 0) {
        val item = getMediaItemAt(i)
        if (item.mediaId != id && item.mediaId != legacyId) continue
        if (change.newName == null) {
            if (currentMediaItemIndex == i) pause()
            removeMediaItem(i)
        } else if (item.mediaMetadata.title != change.newName || newId != id) {
            val active = i == currentMediaItemIndex
            val position = currentPosition
            replaceMediaItem(i,change.source.copy(id=newId,name=change.newName).asItem())
            if (active) seekTo(i,position)
        }
    }
}

@Composable
fun FileTools(
    request: FileRequest, player: Player,
    close: (refresh: Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val files = request.files
    val first = files.first()
    val single = files.size==1
    val label = if (single) first.name else "已选 ${files.size} 项"
    var action by remember { mutableStateOf(request.operation) }
    var destination by remember { mutableStateOf<Uri?>(null) }
    var subfolder by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    val activity = LocalActivity.current as MainActivity
    fun chooseFolder() {
        activity.selectDirectory(destination) { uri ->
            if (uri != null) {
                destination = uri
                subfolder = ""
                action = FileCommand.MOVE
            } else if (destination == null) close(false)
        }
    }
    var permission by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    var busy by remember { mutableStateOf(false) }
    val sender = rememberLauncherForActivityResult(remember { ActivityResultContracts.StartIntentSenderForResult() }) {
        permission?.complete(it.resultCode == Activity.RESULT_OK)
    }
    val legacy = rememberLauncherForActivityResult(remember { ActivityResultContracts.RequestPermission() }) { permission?.complete(it) }
    fun toast(message: String) = Toast.makeText(context,message,Toast.LENGTH_LONG).show()
    fun mark(edit: WatchEdit) {
        val ids = files.map { it.id }
        if (player.currentMediaItem?.mediaId in ids) {
            player.pause()
            player.seekTo(0L)
        }
        Playback.history.edit(ids,edit)
        toast("已更新 ${ids.size} 项")
        close(false)
    }
    fun run(input: String, command: FileCommand = action) {
        if (busy) return
        busy = true
        scope.launch {
            var changed = false
            val applyChange: (ChangedFile) -> Unit = {
                changed = true
                player.applyChange(it)
            }
            try {
                val authorize: suspend (android.content.IntentSender?) -> Boolean = { intent ->
                    val waiting = CompletableDeferred<Boolean>()
                    permission = waiting
                    if (intent == null) legacy.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    else sender.launch(IntentSenderRequest.Builder(intent).build())
                    waiting.await()
                }
                val operation = request.copy(operation=command)
                val result = if (command==FileCommand.MOVE) {
                    context.moveFiles(operation,requireNotNull(destination),subfolder,authorize,
                        { status=it },applyChange)
                } else context.changeFiles(operation,input,authorize,applyChange)
                toast(result)
            } catch (e: CancellationException) { throw e }
            catch (e: java.io.IOException) { toast(e.message ?: "文件读写失败") }
            catch (_: Exception) { toast("无法完成操作，请检查存储权限。") }
            finally { busy=false; close(changed || command==FileCommand.MOVE) }
        }
    }
    val ext = first.name.substringAfterLast('.', "")
    val suffix = if (ext.isEmpty()) "" else ".$ext"
    var name by remember { mutableStateOf(first.name.removeSuffix(suffix)) }
    val path = destination?.let { folderPath(it) }?.let { if (subfolder.isEmpty()) it else "$it/$subfolder" }
    val valid = when (action) {
        FileCommand.RENAME -> validSegment(name) && name+suffix!=first.name
        FileCommand.MOVE -> destination!=null && (subfolder.isEmpty() || validSegment(subfolder)) &&
            !request.parent.equals(path,ignoreCase=true)
        else -> true
    }
    val confirmInSystem = Build.VERSION.SDK_INT >= 30 && files.none { it.document }
    val deleteLabel = "永久删除"
    LaunchedEffect(request) {
        when (request.operation) {
            FileCommand.MOVE -> chooseFolder()
            FileCommand.DELETE -> if (confirmInSystem) run("",FileCommand.DELETE)
            else -> Unit
        }
    }
    if (action == FileCommand.MOVE && destination == null) return
    if (action == FileCommand.DELETE && confirmInSystem) return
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
                if (status.isNotEmpty()) Text(status,Modifier.padding(top=10.dp))
            } else when (action) {
                FileCommand.MENU -> {
                    val history = Playback.history
                    if (files.any { !history[it.id].finished || history[it.id].position>0 }) {
                        TextButton({ mark(WatchEdit.FINISH) }) {
                            Text(if (first.video) "标记为已看完" else "标记为已听完")
                        }
                    }
                    if (files.any { history[it.id] != WatchRecord() }) {
                        TextButton({ mark(WatchEdit.RESET) }) {
                            Text(if (first.video) "标记为未观看" else "标记为未收听")
                        }
                    }
                    if (files.any { history[it.id].position>0 }) {
                        TextButton({ mark(WatchEdit.CLEAR_POSITION) }) { Text("清除播放进度") }
                    }
                    HorizontalDivider()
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
                    TextButton({ action=FileCommand.DETAILS }) { Text("文件信息") }
                }
                FileCommand.RENAME -> {
                    OutlinedTextField(name,{ name=it },singleLine=true,label={ Text("文件名") },suffix={ Text(suffix) })
                    Text("保留扩展名，不覆盖同名文件。")
                }
                FileCommand.MOVE -> {
                    Text(label)
                    Text(folderLabel(requireNotNull(destination)),color=Mint,modifier=Modifier.padding(top=10.dp))
                    TextButton({ chooseFolder() }) { Text("重新选择文件夹") }
                    OutlinedTextField(subfolder,{ subfolder=it },label={ Text("新建子文件夹（可选）") },singleLine=true,
                        isError=subfolder.isNotEmpty() && !validSegment(subfolder),
                        modifier=Modifier.fillMaxWidth().padding(vertical=10.dp))
                    Text(when {
                        request.parent.equals(path,true) -> "已在此目录，请选择其他位置或新建子文件夹。"
                        directMove(request,path) -> "同名文件会跳过。"
                        confirmInSystem -> "复制并校验后，系统将请求永久删除原文件。取消时两份文件都会保留。"
                        else -> "复制并校验后将永久删除原文件。同名文件会跳过。"
                    })
                }
                FileCommand.DELETE -> {
                    Text(label)
                    Text("将永久删除所选原文件。此操作无法撤销。",Modifier.padding(top=10.dp))
                    if (!single) files.forEach { Text(it.name,Modifier.padding(top=6.dp)) }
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
            TextButton(enabled=valid,onClick={ run(if (action==FileCommand.RENAME) name+suffix else "") }) {
                Text(when (action) {
                    FileCommand.MOVE -> "确认移动"
                    FileCommand.RENAME -> "保存"
                    else -> deleteLabel
                })
            }
    },dismissButton={ if (!busy) TextButton({ close(false) }) { Text(if(action==FileCommand.DETAILS) "关闭" else "取消") } })
}
