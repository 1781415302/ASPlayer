package app.asplayer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
fun FolderBrowser(player: Player, queue: List<MediaItem>, onClose: () -> Unit, pickFiles: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("folders", Context.MODE_PRIVATE) }
    var access by remember { mutableStateOf(context.mediaAccess()) }
    var requested by remember { mutableStateOf(false) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = context.mediaAccess()
        requested = true
    }
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        access = context.mediaAccess()
        refresh++
        onPauseOrDispose {}
    }
    var path by remember { mutableStateOf(prefs.getString("path","").orEmpty()) }
    var order by remember { mutableStateOf(Order.valueOf(prefs.getString("order",Order.NAME.name)!!)) }
    var index by remember { mutableStateOf<Map<String,MediaFolder>?>(null) }
    var failed by remember { mutableStateOf(false) }
    fun navigate(target: String) {
        path = target
        prefs.edit { putString("path", target) }
    }
    fun up() {
        if (path.isEmpty() || !access.any) onClose() else navigate(path.substringBeforeLast('/', ""))
    }
    BackHandler { up() }
    LaunchedEffect(refresh, access) {
        failed = false
        index = null
        if (!access.any) return@LaunchedEffect
        try {
            val found = withContext(Dispatchers.IO) { context.mediaFolders(access) }
            if (!found.containsKey(path)) navigate("")
            index = found
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val folder = index?.get(path)
    var reorder by remember(path) { mutableStateOf(false) }
    val latestQueue by rememberUpdatedState(queue)
    val listing by key(folder, order) {
        produceState<Listing?>(null) {
            if (folder == null) return@produceState
            val sorted = withContext(Dispatchers.Default) { folder.sorted(order) }
            if (reorder) {
                player.reorderFolder(sorted.files, latestQueue)
                reorder = false
            }
            value = sorted
        }
    }
    val listState = key(path, order) { rememberLazyListState() }
    val selected = player.currentMediaItem?.mediaId
    val date = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal=16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
            IconButton({ up() }) { Glyph(Symbol.Arrow,"返回") }
            Text("文件夹",fontSize=22.sp,fontWeight=FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            if (access.any) IconButton({ refresh++ }) { Glyph(Symbol.Refresh,"刷新",Muted,21) }
            if (access.any) TextButton(pickFiles) { Text("多选文件") }
        }
        if (!access.any) {
            Box(Modifier.fillMaxWidth().weight(1f).padding(bottom=16.dp)) {
                Landscape(Modifier.fillMaxSize())
            }
        }
        if (!access.full) {
            Surface(shape=RoundedCornerShape(20.dp),color=Panel,modifier=Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Glyph(Symbol.Folder,color=Mint,size=23)
                        Spacer(Modifier.width(10.dp))
                        Text(if (access.any) "仅显示已授权的媒体" else "浏览手机存储", fontWeight=FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(7.dp))
                    Text(if (access.any) "可扩大访问范围，显示其他音频和视频。"
                        else "允许读取音频和视频后，点开一个文件就能按顺序连播同目录的内容。",color=Muted,fontSize=14.sp)
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Button(onClick={ permissions.launch(storagePermissions()) }) {
                            Text(if (access.any) "管理访问范围" else "允许访问")
                        }
                        if (requested) TextButton({
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package",context.packageName,null)))
                        }) { Text("系统设置") }
                    }
                }
            }
        }
        if (access.any) {
            Breadcrumbs(path, index.orEmpty()) { navigate(it) }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text(if (folder == null) "存储空间" else "${folder.children.size} 个文件夹 · ${folder.files.size} 个文件",
                    color=Muted, fontSize=13.sp, modifier=Modifier.weight(1f))
                SortMenu(order) { next ->
                    if (next != order) {
                        reorder = true
                        order = next
                        prefs.edit { putString("order", next.name) }
                    }
                }
            }
        }
        val data = listing
        if (!access.any) {
            TextButton(pickFiles,Modifier.fillMaxWidth().padding(vertical=6.dp)) { Text("仅选择文件播放") }
        } else Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {
            when {
                failed -> TextButton({ refresh++ }) { Text("媒体库读取失败，点击重试") }
                data == null -> CircularProgressIndicator()
                data.files.isEmpty() && data.folders.isEmpty() -> Text("没有找到可访问的音视频",color=Muted)
                else -> LazyColumn(Modifier.fillMaxSize(),state=listState) {
                    items(data.folders,key={ it.path }) { dir ->
                        FileRow(Symbol.Folder,dir.name,"${dir.count} 个媒体文件",false) { navigate(dir.path) }
                    }
                    itemsIndexed(data.files,key={ _,file -> file.id }) { i,file ->
                        val info = listOfNotNull(
                            if (file.modified > 0) date.format(file.modified) else null,
                            Formatter.formatShortFileSize(context,file.bytes)
                        ).joinToString("   ·   ")
                        FileRow(if (file.video) Symbol.Film else Symbol.Audio,file.name,info,selected==file.id) {
                            player.playFolder(data.files,i)
                            onClose()
                        }
                    }
                }
            }
        }
        val item = player.currentMediaItem
        if (item != null) {
            Surface(onClick=onClose, color=Panel, shape=RoundedCornerShape(18.dp),
                modifier=Modifier.fillMaxWidth().padding(vertical=10.dp)) {
                Row(Modifier.padding(16.dp),verticalAlignment=Alignment.CenterVertically) {
                    Glyph(Symbol.Moon,color=Mint)
                    Spacer(Modifier.width(12.dp))
                    Text(item.mediaMetadata.title.toString(),modifier=Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                    Spacer(Modifier.width(10.dp))
                    Text("返回播放页",color=Mint,fontSize=13.sp)
                }
            }
        }
    }
}

@Composable
private fun Breadcrumbs(path: String, index: Map<String,MediaFolder>, navigate: (String)->Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(path,scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(Modifier.horizontalScroll(scroll),verticalAlignment=Alignment.CenterVertically) {
        val nodes = if (path.isEmpty()) listOf("") else path.split('/').runningFold("") { parent, part ->
            if (parent.isEmpty()) part else "$parent/$part"
        }
        nodes.forEachIndexed { i,key ->
            if (i > 0) Text("/", color=Muted)
            Text(index[key]?.name ?: if (key.isEmpty()) "存储空间" else key.substringAfterLast('/'),
                Modifier.clickable { navigate(key) }.padding(horizontal=9.dp,vertical=13.dp),
                color=if (key==path) Mint else Muted, fontSize=15.sp)
        }
    }
}

@Composable
private fun SortMenu(order: Order, select: (Order)->Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton({ expanded=true }) {
            Glyph(Symbol.Sort,"排序",size=19)
            Spacer(Modifier.width(6.dp))
            Text(order.label,fontSize=13.sp)
        }
        DropdownMenu(expanded=expanded,onDismissRequest={ expanded=false }) {
            Order.entries.forEach { option ->
                DropdownMenuItem(text={ Text(option.label) },trailingIcon={
                    if (order==option) Glyph(Symbol.Check,color=Mint,size=19)
                },onClick={ select(option); expanded=false })
            }
        }
    }
}

@Composable
private fun FileRow(icon: Symbol, name: String, info: String, selected: Boolean, click: ()->Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick=click).padding(vertical=12.dp,horizontal=6.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).background(Panel,RoundedCornerShape(14.dp)),contentAlignment=Alignment.Center) {
            Glyph(icon,color=if (icon==Symbol.Folder || selected) Mint else Muted)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(name,maxLines=2,overflow=TextOverflow.Ellipsis, color=if (selected) Mint else LocalContentColor.current)
            Text(info,color=Muted,fontSize=12.sp)
        }
        if (selected) Glyph(Symbol.Audio, "当前曲目",Mint,19)
    }
}
