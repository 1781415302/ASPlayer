package app.asplayer

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.C
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import java.util.Locale

val profiles = listOf("原声", "轻柔", "舒适", "深睡")
enum class Sheet { Queue, Sound, Timer, Options, Speed, Settings }

fun clock(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    val hours = s / 3600
    val tail = String.format(Locale.ROOT, "%02d:%02d", s / 60 % 60, s % 60)
    return if (hours > 0) "$hours:$tail" else tail
}

fun Player.startAt(index: Int, resume: Boolean = false) {
    val saved = if (resume) Playback.position(getMediaItemAt(index).mediaId) else 0L
    if (!resume || currentMediaItemIndex != index || playbackState == Player.STATE_ENDED) seekTo(index,saved)
    if (playbackState == Player.STATE_IDLE) prepare()
    play()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    player: Player,
    importing: Boolean,
    browsing: Boolean,
    browse: (Boolean) -> Unit,
    folderPath: String,
    navigate: (String) -> Unit,
    open: () -> Unit
) {
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) { revision++ }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LifecycleStartEffect(browsing) {
        Playback.visible.value = !browsing
        onStopOrDispose { Playback.visible.value = false }
    }
    val timeline = remember(revision) { player.currentTimeline }
    val list = remember(timeline) { List(player.mediaItemCount) { player.getMediaItemAt(it) } }
    var filter by remember(folderPath) { mutableStateOf(WatchFilter.ALL) }
    // Retain the media index, sorted result and scroll state while the player is open.
    FolderBrowser(player, list, folderPath, navigate, { browse(false) }, importing, open,browsing,filter) { filter=it }
    if (browsing) return
    val index = player.currentMediaItemIndex
    val audioOnly by Playback.audioOnly.collectAsStateWithLifecycle()
    val sound by Mixer.sound.collectAsStateWithLifecycle()
    val finish by Playback.deadline.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var videoTrack by remember(player.currentMediaItem?.mediaId) {
        val current = player.currentMediaItem
        val id = current?.mediaId.orEmpty()
        mutableStateOf(id.contains("/video/media/") ||
            (id.contains("/tree/") && isVideoFile(current?.mediaMetadata?.title.toString(),"") == true))
    }
    if (player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) videoTrack = true
    val video = !audioOnly && videoTrack
    val playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playerError == null
    val title = list.getOrNull(index)?.mediaMetadata?.title?.toString()
    val hasItems = list.isNotEmpty()
    val landscape = LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp
    val error = player.playerError
    fun leave() {
        if (!Playback.background.value) player.pause()
        browse(true)
    }
    BackHandler { leave() }
    if (video) {
        VideoPlayer(player,title.orEmpty(),playing,{ leave() }) { sheet=it }
    } else Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max=520.dp).fillMaxWidth().padding(horizontal=24.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(vertical=14.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph(Symbol.Moon, color=Mint, size=26)
                Spacer(Modifier.width(8.dp))
                Text("ASPlayer",fontSize=22.sp, fontWeight=FontWeight.SemiBold,letterSpacing=(-.6).sp)
                Spacer(Modifier.weight(1f))
                IconButton({ sheet=Sheet.Settings }) { Glyph(Symbol.More,"播放设置") }
                FilledTonalButton(onClick = { leave() }, enabled = !importing,
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = Panel,contentColor = Mint),
                    contentPadding = PaddingValues(horizontal=16.dp)) {
                    Glyph(Symbol.Folder,size=18)
                    Spacer(Modifier.width(5.dp))
                    Text(if (importing) "读取中" else "文件夹")
                }
            }
            val ratio = if (landscape) 16f/9f else if (LocalConfiguration.current.screenHeightDp < 780) 1.55f else 1.18f
            Box(Modifier.fillMaxWidth().aspectRatio(ratio).clip(RoundedCornerShape(26.dp)),contentAlignment=Alignment.Center) {
                AudioArt(player.currentMediaItem?.mediaId)
                if (player.playbackState == Player.STATE_BUFFERING || importing) CircularProgressIndicator()
            }
            Spacer(Modifier.height(24.dp))
            Text(title ?: "今晚听点什么？",fontSize=22.sp,fontWeight=FontWeight.SemiBold,maxLines=1,
                textAlign=TextAlign.Center, overflow=TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            Text(when {
                error != null -> "无法播放，请检查文件权限或编码 · ${error.errorCode}"
                !hasItems -> "打开文件夹，点选文件即可顺序播放"
                else -> "队列  ${index+1} / ${list.size}    ·    " +
                    if (audioOnly) "纯音频" else "音频"
            },color=if (error == null) Muted else Color(0xFFFFB4A2), fontSize=14.sp)
            Spacer(Modifier.height(12.dp))
            Seek(player, index, player.duration)
            Row(Modifier.fillMaxWidth().padding(vertical=14.dp), horizontalArrangement=Arrangement.SpaceBetween,
                verticalAlignment=Alignment.CenterVertically) {
                IconButton({ player.seekToPreviousMediaItem() },enabled=player.hasPreviousMediaItem()) {
                    Glyph(Symbol.Back,"上一首", size=28)
                }
                Jump(false,hasItems) { player.seekBack() }
                FilledIconButton(onClick = {
                    when {
                        !hasItems -> browse(true)
                        playing -> player.pause()
                        player.playbackState == Player.STATE_ENDED -> player.startAt(0)
                        else -> { if (player.playbackState == Player.STATE_IDLE) player.prepare(); player.play() }
                    }
                }, modifier=Modifier.size(76.dp), enabled=!importing) {
                    Glyph(if (playing) Symbol.Pause else Symbol.Play,
                        if (playing) "暂停" else if (hasItems) "播放" else "选择文件",size=35)
                }
                Jump(true,hasItems) { player.seekForward() }
                IconButton({ player.seekToNextMediaItem() },enabled=player.hasNextMediaItem()) {
                    Glyph(Symbol.Next,"下一首",size=28)
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(23.dp)).background(Panel)) {
                Action(Symbol.List, "队列", if (hasItems) "${list.size} 个文件" else "空队列") { sheet=Sheet.Queue }
                Action(Symbol.Tune, "音效", profiles[sound.mode]) { sheet=Sheet.Sound }
                val countdown = if (finish > 0) remaining(finish) else "未开启"
                Action(Symbol.Time, "定时",countdown) { sheet=Sheet.Timer }
            }
            Row(Modifier.fillMaxWidth().padding(vertical=12.dp), verticalAlignment=Alignment.CenterVertically) {
                Glyph(Symbol.Audio, color=Muted, size=20)
                Spacer(Modifier.width(10.dp))
                Text("纯音频播放",color=Muted,fontSize=14.sp)
                Spacer(Modifier.weight(1f))
                TextButton({ sheet=Sheet.Speed }) { Text(speedLabel(player.playbackParameters.speed)) }
                Switch(audioOnly, onCheckedChange={ Playback.audioOnly.value=it })
            }
        }
    }
    sheet?.let { activeSheet ->
        val dismiss = { sheet = null }
        if (activeSheet == Sheet.Settings) AppSettings(dismiss) else ModalBottomSheet(onDismissRequest=dismiss, sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),
            containerColor=Panel) {
            when (activeSheet) {
                Sheet.Sound -> SoundControls(sound, player.isPlaying)
                Sheet.Queue -> Queue(player,list,index,player.repeatMode,dismiss) { dismiss(); open() }
                Sheet.Timer -> Timer(finish,dismiss)
                Sheet.Speed -> PlaybackSpeed(player,dismiss)
                Sheet.Options -> PlaybackOptions(player,{ sheet=Sheet.Settings },{ sheet=Sheet.Timer },dismiss)
                Sheet.Settings -> Unit
            }
        }
    }
}

@Composable
fun remaining(end: Long): String {
    var now by remember(end) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(end) {
        while (now < end) { delay(500); now = SystemClock.elapsedRealtime() }
    }
    return clock(end - now + 999)
}

@Composable
private fun RowScope.Action(icon: Symbol, label: String, detail: String, onClick: () -> Unit) {
    Column(Modifier.weight(1f).clickable(onClick=onClick).padding(vertical=16.dp),
        horizontalAlignment=Alignment.CenterHorizontally) {
        Glyph(icon,color=Mint)
        Spacer(Modifier.height(6.dp))
        Text(label,fontWeight=FontWeight.Medium,fontSize=15.sp)
        Text(detail,color=Muted,fontSize=12.sp)
    }
}

@Composable
private fun Jump(forward: Boolean, enabled: Boolean, action: () -> Unit) {
    IconButton(action,enabled=enabled) {
        Column(horizontalAlignment=Alignment.CenterHorizontally) {
            Glyph(if (forward) Symbol.Forward else Symbol.Rewind, if (forward) "前进十秒" else "后退十秒")
            Text("10",fontSize=10.sp, lineHeight=11.sp)
        }
    }
}

@Composable
private fun Seek(player: Player, index: Int, duration: Long) {
    var position by remember(index) { mutableLongStateOf(player.currentPosition) }
    var pending by remember(index) { mutableStateOf<Float?>(null) }
    LaunchedEffect(player,index) {
        while (true) {
            position = player.currentPosition
            delay(300)
        }
    }
    val current = pending?.toLong() ?: position
    Slider(if (duration > 0) pending ?: current.toFloat() else 0f, { pending=it }, enabled=duration>0 && player.isCurrentMediaItemSeekable,
        valueRange=0f..duration.coerceAtLeast(1).toFloat(), onValueChangeFinished={
            pending?.let { position=it.toLong(); player.seekTo(position) }
            pending=null
        })
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        Text(clock(current), color=Muted, fontSize=12.sp)
        Text(if (duration > 0) clock(duration) else "--:--", color=Muted, fontSize=12.sp)
    }
}
