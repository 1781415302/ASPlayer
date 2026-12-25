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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
fun FolderBrowser(
    player: Player,
    queue: List<MediaItem>,
    path: String,
    navigate: (String) -> Unit,
    showPlayer: () -> Unit,
    importing: Boolean,
    pickFiles: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("folders", Context.MODE_PRIVATE) }
    val home = path.isEmpty()
    var video by remember { mutableStateOf(prefs.getBoolean("video", true)) }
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
    val sortKey = if (home) "folderOrder" else if (video) "videoOrder" else "audioOrder"
    var order by remember(sortKey) {
        val fallback = prefs.getString("order",Order.NAME.name)
        mutableStateOf(Order.valueOf(prefs.getString(sortKey, fallback)!!))
    }
    var library by remember { mutableStateOf<MediaLibrary?>(null) }
    var failed by remember { mutableStateOf(false) }
    BackHandler(enabled = !home) { navigate("") }
    LaunchedEffect(refresh, access) {
        failed = false
        if (!access.any) {
            library = null
            if (!home) navigate("")
            return@LaunchedEffect
        }
        try {
            val result = withContext(Dispatchers.IO) { context.mediaFolders(access) }
            if (library == null && home) {
                if (result.videos.size == 1 && result.audio.size > 1) video = false
                if (result.audio.size == 1 && result.videos.size > 1) video = true
                prefs.edit { putBoolean("video", video) }
            }
            library = result
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
            library = null
        }
    }
    val folders = if (video) library?.videos else library?.audio
    val folder = folders?.get(path)
    LaunchedEffect(library, path, video) {
        if (library != null && folder == null) navigate("")
    }
    var reorder by remember(path,video) { mutableStateOf(false) }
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
    val gridState = key(video) { rememberLazyGridState() }
    val listState = key(path,order) { rememberLazyListState() }
    val selected = player.currentMediaItem?.mediaId
    val date = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    val category = if (video) "视频" else "音频"
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal=16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
            if (home) {
                Glyph(Symbol.Moon,color=Mint,size=26)
                Spacer(Modifier.width(8.dp))
            } else {
                IconButton({ navigate("") }) { Glyph(Symbol.Arrow,"返回文件夹") }
            }
            Text(if (home) "ASPlayer" else folder?.name ?: path.substringAfterLast('/'),
                fontSize=22.sp,fontWeight=FontWeight.SemiBold, modifier=Modifier.weight(1f),
                maxLines=1,overflow=TextOverflow.Ellipsis)
            if (access.any) IconButton({ refresh++ }) { Glyph(Symbol.Refresh,"刷新",Muted,21) }
            TextButton(pickFiles,enabled=!importing) { Text(if (importing) "读取中" else "多选文件") }
        }
        if (home) {
            Row(Modifier.fillMaxWidth().background(Panel,RoundedCornerShape(18.dp)).padding(4.dp)) {
                for (isVideo in listOf(true,false)) {
                    val active = video == isVideo
                    Surface(onClick={
                        video = isVideo
                        prefs.edit { putBoolean("video",video) }
                    },modifier=Modifier.weight(1f),shape=RoundedCornerShape(14.dp),
                        color=if (active) Mint else Color.Transparent,contentColor=if (active) Night else Muted) {
                        Row(Modifier.height(46.dp),horizontalArrangement=Arrangement.Center,
                            verticalAlignment=Alignment.CenterVertically) {
                            Glyph(if (isVideo) Symbol.Film else Symbol.Audio,size=21)
                            Spacer(Modifier.width(8.dp))
                            Text(if (isVideo) "视频" else "音频",fontWeight=FontWeight.SemiBold)
                        }
                    }
                }
            }
        } else {
            Text(folder?.location.orEmpty(),fontSize=13.sp,color=Muted,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
        val available = if (video) access.video else access.audio
        if (!available || (video && access.partial)) {
            Row(Modifier.fillMaxWidth().padding(top=12.dp).background(Panel,RoundedCornerShape(16.dp))
                .padding(horizontal=14.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(when {
                    available -> "仅显示已授权的视频"
                    access.any -> "允许访问${category}以显示文件夹"
                    else -> "授权后自动查找音视频文件夹"
                },Modifier.weight(1f),fontSize=14.sp)
                TextButton(onClick={
                    if (requested && !available) {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package",context.packageName,null)))
                    } else permissions.launch(storagePermissions())
                }) {
                    Text(when {
                        available -> "管理范围"
                        requested -> "去设置"
                        else -> "允许访问"
                    })
                }
            }
        }
        if (available) {
            Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
                val count = folder?.count ?: 0
                Text(when {
                    folder == null -> "正在读取"
                    home -> "${folder.children.size} 个文件夹 · $count 个$category"
                    else -> "$count 个$category"
                },color=Muted,fontSize=13.sp,modifier=Modifier.weight(1f))
                SortMenu(order) { next ->
                    if (next != order) {
                        reorder = !home
                        order = next
                        prefs.edit { putString(sortKey, next.name) }
                    }
                }
            }
        }
        val data = listing
        Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {
            when {
                !available -> Glyph(Symbol.Folder,color=Panel,size=112)
                failed -> TextButton({ refresh++ }) { Text("媒体库读取失败，点击重试") }
                data == null -> CircularProgressIndicator()
                data.files.isEmpty() && data.folders.isEmpty() -> Text("没有找到可访问的$category",color=Muted)
                home -> LazyVerticalGrid(GridCells.Adaptive(148.dp),Modifier.fillMaxSize(),state=gridState,
                    horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(12.dp),
                    contentPadding=PaddingValues(bottom=16.dp)) {
                    items(data.folders,key={ it.path }) { dir ->
                        FolderCard(dir,video) { navigate(dir.path) }
                    }
                }
                else -> LazyColumn(Modifier.fillMaxSize(),state=listState) {
                    itemsIndexed(data.files,key={ _,file -> file.id }) { i,file ->
                        val info = listOfNotNull(
                            if (file.modified > 0) date.format(file.modified) else null,
                            Formatter.formatShortFileSize(context,file.bytes)
                        ).joinToString("   ·   ")
                        FileRow(if (file.video) Symbol.Film else Symbol.Audio,file.name,info,selected==file.id) {
                            player.playFolder(data.files,i)
                            showPlayer()
                        }
                    }
                }
            }
        }
        val item = player.currentMediaItem
        if (item != null) {
            Surface(onClick=showPlayer,color=Panel,shape=RoundedCornerShape(18.dp),
                modifier=Modifier.fillMaxWidth().padding(vertical=10.dp)) {
                Row(Modifier.padding(horizontal=16.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                    Glyph(Symbol.Moon,color=Mint)
                    Spacer(Modifier.width(12.dp))
                    Text(item.mediaMetadata.title.toString(),modifier=Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                    val playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playerError == null
                    IconButton(onClick={
                        when {
                            playing -> player.pause()
                            player.playbackState == Player.STATE_ENDED -> player.startAt(0)
                            else -> {
                                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                                player.play()
                            }
                        }
                    }) {
                        Glyph(if (playing) Symbol.Pause else Symbol.Play, if (playing) "暂停" else "继续播放", Mint)
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderCard(folder: MediaFolder, video: Boolean, open: () -> Unit) {
    val tint = if (video) Color(0xFFB9C8FA) else Mint
    Surface(onClick=open,shape=RoundedCornerShape(20.dp),color=Panel) {
        Column(Modifier.fillMaxWidth().padding(15.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.size(54.dp,46.dp)) {
                    Box(Modifier.size(26.dp,16.dp).background(tint.copy(alpha=.50f),RoundedCornerShape(5.dp)))
                    Box(Modifier.fillMaxWidth().height(39.dp).align(Alignment.BottomCenter)
                        .background(tint,RoundedCornerShape(7.dp)),contentAlignment=Alignment.Center) {
                        Glyph(if (video) Symbol.Film else Symbol.Audio,color=Panel,size=22)
                    }
                }
                Spacer(Modifier.weight(1f))
                Text("${folder.count} 项",color=tint,fontSize=13.sp)
            }
            Spacer(Modifier.height(14.dp))
            Text(folder.name,fontSize=17.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(folder.location.substringBeforeLast('/',"存储根目录"),color=Muted,fontSize=12.sp,
                maxLines=1,overflow=TextOverflow.Ellipsis)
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
