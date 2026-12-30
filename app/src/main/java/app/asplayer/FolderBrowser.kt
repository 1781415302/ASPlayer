package app.asplayer

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@NonSkippableComposable
@Composable
fun FolderBrowser(
    player: Player,
    queue: List<MediaItem>,
    path: String,
    navigate: (String) -> Unit,
    showPlayer: () -> Unit,
    importing: Boolean,
    pickFiles: () -> Unit,
    browsing: Boolean,
    filter: WatchFilter,
    onFilter: (WatchFilter) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("folders", Context.MODE_PRIVATE) }
    val home = path.isEmpty()
    val grid = home && filter == WatchFilter.ALL
    val history = Playback.history
    var video by remember { mutableStateOf(prefs.getBoolean("video", true)) }
    var access by remember { mutableStateOf(context.mediaAccess()) }
    var requested by remember { mutableStateOf(false) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = context.mediaAccess()
        requested = true
    }
    var refresh by remember { mutableIntStateOf(0) }
    var libraryChanged by remember { mutableStateOf(false) }
    var managingScans by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var tools by remember { mutableStateOf<FileRequest?>(null) }
    var checked by remember(path,video) { mutableStateOf(emptySet<String>()) }
    tools?.let { request ->
        FileTools(request,player) { changed ->
            tools=null
            checked=emptySet()
            if (changed) {
                refresh++
            }
        }
    }
    var resumedOnce by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        access = context.mediaAccess()
        // Returning from a picker or consent screen is still part of the edit.
        if (resumedOnce && tools == null && !managingScans) {
            libraryChanged=false
            refresh++
        }
        resumedOnce=true
        onPauseOrDispose {}
    }
    DisposableEffect(context,access) {
        val resolver=context.contentResolver
        val observer=object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                if (tools==null) libraryChanged=true
            }
        }
        if (access.video) resolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,true,observer)
        if (access.audio) resolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,true,observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    LaunchedEffect(libraryChanged,browsing,tools,managingScans) {
        if (libraryChanged && browsing && tools==null && !managingScans) {
            delay(500)
            libraryChanged=false
            refresh++
        }
    }
    val fileSortKey = if (video) "videoOrder" else "audioOrder"
    val sortKey = if (grid) "folderOrder" else fileSortKey
    fun savedOrder(key: String): Order {
        val fallback = prefs.getString("order",Order.NAME.name)
        return Order.valueOf(prefs.getString(key, fallback)!!)
    }
    var order by remember(sortKey) {
        mutableStateOf(savedOrder(sortKey))
    }
    var library by remember { mutableStateOf<MediaLibrary?>(null) }
    if (managingScans) ScanDirectories(library,{ refresh++ },{ managingScans=false })
    var scanning by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    BackHandler(enabled = browsing && !home) { navigate("") }
    LaunchedEffect(refresh, access) {
        failed = false
        scanning=true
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
        } finally {
            scanning=false
        }
    }
    val folders = if (video) library?.videos else library?.audio
    val folder = folders?.get(path)
    LaunchedEffect(library, path, video) {
        if (library != null && folder == null) navigate("")
    }
    var reorder by remember(path,video,filter) { mutableStateOf(false) }
    val latestQueue by rememberUpdatedState(queue)
    val listing by key(video,path,grid) {
        produceState<Listing?>(null,folder,order) {
            if (folder == null) return@produceState
            val sorted = withContext(Dispatchers.Default) { folder.sorted(order,flatten=home && !grid) }
            if (reorder) {
                player.reorderFolder(sorted.files, latestQueue)
                reorder = false
            }
            value = sorted
        }
    }
    val gridState = key(video) { rememberLazyGridState() }
    val listState = key(path,order,filter,video) { rememberLazyListState() }
    val selected = player.currentMediaItem?.mediaId
    var settings by remember { mutableStateOf(false) }
    var searching by remember(path,video) { mutableStateOf(false) }
    var query by remember(path,video) { mutableStateOf("") }
    var focusSearch by remember { mutableStateOf(false) }
    val visibleFiles by remember(listing,query,filter) {
        derivedStateOf { filteredFiles(listing?.files.orEmpty(),filter,query,history::get) }
    }
    val visibleFolders = remember(listing,query) {
        listing?.folders.orEmpty().filter { it.location.contains(query.trim(),ignoreCase=true) }
    }
    // Keep the state above, but dispose the list UI and thumbnail jobs during playback.
    if (!browsing) return
    val selection = remember(visibleFiles,checked) {
        if (checked.isEmpty()) emptyList() else visibleFiles.filter { it.id in checked }
    }
    fun cancelSearch() {
        searching=false
        query=""
    }
    BackHandler(filter!=WatchFilter.ALL) { onFilter(WatchFilter.ALL) }
    BackHandler(searching) { cancelSearch() }
    BackHandler(checked.isNotEmpty()) { checked=emptySet() }
    if (settings) AppSettings { settings=false }
    val date = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    val category = if (video) "视频" else "音频"
    val item = player.currentMediaItem
    val background by Playback.background.collectAsStateWithLifecycle()
    val mini = item != null && background && player.isPlaying
    val last = remember(folder,history) { derivedStateOf { folder?.lastPlayed(history::get) } }.value
    val showResume = !home && !searching && checked.isEmpty() && last != null
    var pendingResume by remember(path,video,filter) { mutableStateOf<LocalFile?>(null) }
    LaunchedEffect(pendingResume,folders) {
        val target = pendingResume ?: return@LaunchedEffect
        val source = folders?.get(target.parent)
        // Use the complete directory and its file order, even when the card
        // grid or a filtered list is showing a different order or subset.
        val fileOrder = if (grid) savedOrder(fileSortKey) else order
        val files = withContext(Dispatchers.Default) { source?.sorted(fileOrder)?.files.orEmpty() }
        val index = files.indexOfFirst { it.id == target.id }
        pendingResume = null
        if (index < 0) {
            Toast.makeText(context,"上次播放的文件已不在此目录",Toast.LENGTH_SHORT).show()
        } else {
            player.playFolder(files,index)
            showPlayer()
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal=16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
            if (checked.isNotEmpty()) {
                IconButton({ checked=emptySet() }) { Glyph(Symbol.Close,"取消选择") }
                Text("已选 ${selection.size} 项",Modifier.weight(1f))
                TextButton({ checked=visibleFiles.map { it.id }.toSet() }) { Text("全选") }
                if (selection.isNotEmpty()) {
                    val parent = selection.first().parent.takeIf { p -> selection.all { it.parent == p } }.orEmpty()
                    FileActions(parent.isNotEmpty()) { tools=FileRequest(selection,parent,it) }
                }
            } else if (searching) {
                val focus=remember { FocusRequester() }
                OutlinedTextField(query,{ query=it },singleLine=true,
                    placeholder={ Text(if (grid) "搜索文件夹或路径" else "搜索文件名") },
                    modifier=Modifier.weight(1f).focusRequester(focus))
                LaunchedEffect(Unit) {
                    if (focusSearch) focus.requestFocus()
                    focusSearch=false
                }
                TextButton({ cancelSearch() }) { Text("取消") }
            } else {
            if (home) {
                Glyph(Symbol.Moon,color=Mint,size=26)
                Spacer(Modifier.width(8.dp))
            } else {
                IconButton({ navigate("") }) { Glyph(Symbol.Arrow,"返回文件夹") }
            }
            Text(if (home) "ASPlayer" else folder?.name ?: path.substringAfterLast('/'),
                fontSize=22.sp,fontWeight=FontWeight.SemiBold, modifier=Modifier.weight(1f),
                maxLines=1,overflow=TextOverflow.Ellipsis)
            if (access.any || (library?.scannedTrees ?: 0)>0) {
                IconButton({ focusSearch=true; searching=true }) { Glyph(Symbol.Search,"搜索",Muted,21) }
                IconButton({ refresh++ },enabled=!scanning) {
                    if (scanning) CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp)
                    else Glyph(Symbol.Refresh,"刷新",Muted,21)
                }
            }
            Box {
                IconButton({ adding=true },enabled=!importing) { Glyph(Symbol.Add,"添加文件或扫描目录",Mint) }
                DropdownMenu(expanded=adding,onDismissRequest={ adding=false }) {
                    DropdownMenuItem(text={ Text("添加扫描目录") },onClick={ adding=false; managingScans=true })
                    DropdownMenuItem(text={ Text("选择文件播放") },onClick={ adding=false; pickFiles() })
                }
            }
            IconButton({ settings=true }) { Glyph(Symbol.Tune,"设置与更新",Mint) }
            }
        }
        if (home) {
            Row(Modifier.fillMaxWidth().background(Panel,RoundedCornerShape(18.dp)).padding(4.dp)) {
                for (isVideo in listOf(true,false)) {
                    val active = video == isVideo
                    Surface(onClick={
                        onFilter(WatchFilter.ALL)
                        video = isVideo
                        prefs.edit { putBoolean("video",video) }
                    },enabled=checked.isEmpty(),modifier=Modifier.weight(1f),shape=RoundedCornerShape(14.dp),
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
        val granted = if (video) access.video else access.audio
        val available = granted || (library?.scannedTrees ?: 0)>0
        if (library?.incomplete == true) {
            TextButton({ managingScans=true }) { Text("有目录未能读取，检查扫描范围") }
        }
        if (!granted || (video && access.partial)) {
            Row(Modifier.fillMaxWidth().padding(top=12.dp).background(Panel,RoundedCornerShape(16.dp))
                .padding(horizontal=14.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(when {
                    available -> "仅显示已授权的媒体"
                    access.any -> "允许访问${category}以显示文件夹"
                    else -> "授权后自动查找音视频文件夹"
                },Modifier.weight(1f),fontSize=14.sp)
                TextButton(onClick={
                    if (requested && !granted) {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package",context.packageName,null)))
                    } else permissions.launch(storagePermissions())
                }) {
                    Text(when {
                        requested && !granted -> "去设置"
                        available -> "管理范围"
                        else -> "允许访问"
                    })
                }
            }
        }
        if (available) {
            WatchFilters(video,filter,checked.isEmpty()) {
                if (home && (grid || it==WatchFilter.ALL)) cancelSearch()
                onFilter(it)
            }
            Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
                val count = if (grid) visibleFolders.sumOf { it.count } else visibleFiles.size
                Text(when {
                    folder == null -> "正在读取"
                    grid -> "${visibleFolders.size} 个文件夹 · $count 个$category"
                    showResume -> "$count 项"
                    else -> "$count 个$category"
                },color=Muted,fontSize=13.sp,modifier=Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                if (showResume) {
                    FolderResumeButton { pendingResume=last }
                    Spacer(Modifier.width(8.dp))
                }
                if (filter==WatchFilter.RECENT) {
                    Text("按播放时间倒序",color=Muted,fontSize=13.sp,modifier=Modifier.padding(vertical=12.dp))
                } else SortMenu(order) { next ->
                    if (next != order) {
                        reorder = !home && filter==WatchFilter.ALL && query.isBlank()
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
                visibleFiles.isEmpty() && visibleFolders.isEmpty() -> Text(when {
                    query.isNotBlank() -> "没有匹配结果"
                    filter==WatchFilter.RECENT -> "还没有播放记录"
                    filter!=WatchFilter.ALL -> "没有符合条件的$category"
                    else -> "没有找到可访问的$category"
                },color=Muted)
                grid -> LazyVerticalGrid(GridCells.Adaptive(148.dp),Modifier.fillMaxSize(),state=gridState,
                    horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(12.dp),
                    contentPadding=PaddingValues(bottom=16.dp)) {
                    items(visibleFolders,key={ it.path }) { dir ->
                        FolderCard(dir,video,{ pendingResume=it }) { navigate(dir.path) }
                    }
                }
                else -> LazyColumn(Modifier.fillMaxSize(),state=listState,contentPadding=PaddingValues(bottom=16.dp)) {
                    itemsIndexed(visibleFiles,key={ _,file -> file.id }) { i,entry ->
                        val file = withDuration(entry)
                        val record = history[file.id]
                        val info = listOfNotNull(
                            if (home) file.parent.substringAfterLast('/') else null,
                            if (!file.video && file.duration>0) clock(file.duration) else null,
                            if (filter==WatchFilter.RECENT) date.format(record.lastPlayed)
                            else if (file.modified > 0) date.format(file.modified).take(10) else null,
                            if (!home) Formatter.formatShortFileSize(context,file.bytes) else null
                        ).joinToString("   ·   ")
                        fun toggle() {
                            checked=if (file.id in checked) checked-file.id else checked+file.id
                        }
                        Row(Modifier.fillMaxWidth().combinedClickable(onLongClick={ toggle() },onClick={
                            if (checked.isNotEmpty()) toggle() else {
                                player.playFolder(visibleFiles,i)
                                showPlayer()
                            }
                        }).padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
                            ProgressCover(file,record)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(file.name,maxLines=2,overflow=TextOverflow.Ellipsis,
                                    color=if (selected==file.id) Mint else LocalContentColor.current)
                                Text(info,color=Muted,fontSize=12.sp,lineHeight=18.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                                ResumeLabel(record,video)
                            }
                            if (checked.isNotEmpty()) Checkbox(file.id in checked,{ toggle() })
                            else FileActions(true) { tools=FileRequest(listOf(file),file.parent,it) }
                        }
                    }
                }
            }
        }
        if (item != null && mini) {
            Surface(onClick=showPlayer,color=Panel,shape=RoundedCornerShape(18.dp),
                modifier=Modifier.fillMaxWidth().padding(vertical=10.dp)) {
                Row(Modifier.padding(horizontal=16.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                    Glyph(Symbol.Moon,color=Mint)
                    Spacer(Modifier.width(12.dp))
                    Text(item.mediaMetadata.title.toString(),modifier=Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                    IconButton(onClick={ player.pause() }) {
                        Glyph(Symbol.Pause, "暂停", Mint)
                    }
                }
            }
        }
    }
}

@Composable
private fun FileActions(canMove: Boolean, open: (FileCommand) -> Unit) {
    if (canMove) IconButton({ open(FileCommand.MOVE) }) {
        Glyph(Symbol.Move,"移动到文件夹",Mint,21)
    }
    IconButton({ open(FileCommand.DELETE) }) {
        Glyph(Symbol.Delete,"永久删除",Color(0xFFF1A7A6),20)
    }
    IconButton({ open(FileCommand.MENU) }) { Glyph(Symbol.More,"更多操作",Muted,21) }
}

@Composable
private fun FolderResumeButton(resume: () -> Unit) {
    FilledTonalButton(onClick=resume,contentPadding=PaddingValues(horizontal=10.dp),
        colors=ButtonDefaults.filledTonalButtonColors(containerColor=Mint.copy(alpha=.14f),contentColor=Mint)) {
        Glyph(Symbol.Resume,size=18)
        Spacer(Modifier.width(4.dp))
        Text("续播",fontSize=13.sp)
    }
}

@Composable
private fun FolderCard(folder: MediaFolder, video: Boolean, resume: (LocalFile) -> Unit, open: () -> Unit) {
    val history = Playback.history
    val done = folder.files.count { history[it.id].finished }
    val last = folder.lastPlayed(history::get)
    val tint = if (video) Color(0xFFB9C8FA) else Mint
    Surface(onClick=open,shape=RoundedCornerShape(20.dp),color=Panel) {
        Column(Modifier.fillMaxWidth().padding(start=14.dp,end=14.dp,top=14.dp,bottom=6.dp)) {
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
            Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { FolderSummary(done,folder.count,video) }
                if (last!=null) FolderResumeButton { resume(last) }
            }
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
