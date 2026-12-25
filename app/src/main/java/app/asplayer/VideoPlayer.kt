package app.asplayer

import androidx.activity.compose.LocalActivity
import android.content.pm.ActivityInfo
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@OptIn(ExperimentalComposeUiApi::class)
@NonSkippableComposable
@Composable
fun VideoPlayer(player: Player, title: String, playing: Boolean, back: () -> Unit, menu: (Sheet) -> Unit) {
    val activity = checkNotNull(LocalActivity.current)
    val view = LocalView.current
    val config = LocalConfiguration.current
    val landscape = config.screenWidthDp > config.screenHeightDp
    var controls by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var fit by remember { mutableIntStateOf(0) }
    var hint by remember { mutableStateOf<String?>(null) }
    var dim by remember { mutableFloatStateOf(0f) }
    val background by Playback.background.collectAsStateWithLifecycle()
    var touch by remember { mutableIntStateOf(0) }
    val gesture = remember(player) {
        VideoGestures(activity,player,{ controls = !controls },{ dim=it },{ hint=it })
    }
    SideEffect { gesture.locked = locked }
    LifecycleStartEffect(gesture) {
        onStopOrDispose { gesture.cancel() }
    }
    DisposableEffect(player.currentMediaItem?.mediaId) {
        onDispose { gesture.cancel() }
    }
    BackHandler(locked) { locked=false; controls=true }
    LaunchedEffect(playing,controls,touch,locked,hint) {
        if (!playing && !locked) controls = true
        if (controls && (playing || locked) && hint == null) {
            delay(3600)
            controls=false
        }
    }
    DisposableEffect(view) {
        val window = activity.window
        val brightness = window.attributes.screenBrightness
        val orientation = activity.requestedOrientation
        val bars = WindowCompat.getInsetsController(window,view)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            window.attributes = window.attributes.apply { screenBrightness = brightness }
            activity.requestedOrientation = orientation
            bars.show(WindowInsetsCompat.Type.systemBars())
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            view.keepScreenOn = false
        }
    }
    SideEffect { view.keepScreenOn = playing }
    val autoRotate by Playback.autoRotate.collectAsStateWithLifecycle()
    val size = player.videoSize
    var rotated by remember(player.currentMediaItem?.mediaId,autoRotate) { mutableStateOf(false) }
    LaunchedEffect(autoRotate,size,rotated) {
        if (!autoRotate && !rotated) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        if (autoRotate && !rotated && size.width>0 && size.height>0) {
            activity.requestedOrientation = if (size.width * size.pixelWidthHeightRatio > size.height)
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
    }
    val modes = listOf(AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioFrameLayout.RESIZE_MODE_ZOOM, AspectRatioFrameLayout.RESIZE_MODE_FILL)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory={ context ->
            PlayerView(context).apply {
                layoutParams=ViewGroup.LayoutParams(-1,-1)
                useController=false
                this.player=player
            }
        },modifier=Modifier.fillMaxSize(),onRelease={ it.player=null },update={
            it.player=player
            it.resizeMode=modes[fit]
        })
        if (dim>0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=dim)))
        var bounds by remember { mutableStateOf(IntSize.Zero) }
        Box(Modifier.fillMaxSize().onSizeChanged { bounds=it }.pointerInteropFilter {
            gesture.handle(it,bounds.width,bounds.height)
        })
        if (player.playbackState == Player.STATE_BUFFERING) CircularProgressIndicator(Modifier.align(Alignment.Center))
        player.playerError?.let {
            Text("无法播放 · ${it.errorCode}",Modifier.align(Alignment.Center).padding(top=112.dp),color=Color.White)
        }
        if (controls && !locked) {
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color(0xCE000000),Color.Transparent)))
                .displayCutoutPadding().padding(horizontal=8.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                IconButton(back) { Glyph(Symbol.Arrow,"返回",Color.White) }
                Text(title,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis,color=Color.White,fontSize=16.sp)
                TextButton({
                    Playback.setBackground(activity,!background)
                    touch++
                },contentPadding=PaddingValues(horizontal=8.dp)) {
                    Text(if (background) "后台开" else "后台关",color=if (background) Mint else Color.White)
                }
                IconButton({ menu(Sheet.Sound) }) { Glyph(Symbol.Tune,"音效",Color.White) }
                IconButton({ menu(Sheet.Timer) }) { Glyph(Symbol.Time,"定时",Color.White) }
                IconButton({ menu(Sheet.Options) }) { Glyph(Symbol.More,"播放选项",Color.White) }
            }
            Row(Modifier.align(Alignment.Center),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(if (landscape) 28.dp else 16.dp)) {
                VideoButton(Symbol.Back,"上一项",player.hasPreviousMediaItem()) { player.seekToPreviousMediaItem() }
                FilledIconButton(onClick={ player.togglePlayback() },modifier=Modifier.size(62.dp),
                    colors=IconButtonDefaults.filledIconButtonColors(containerColor=Color(0x99000000))) {
                    Glyph(if (playing) Symbol.Pause else Symbol.Play,if (playing) "暂停" else "播放",Color.White,34)
                }
                VideoButton(Symbol.Next,"下一项",player.hasNextMediaItem()) { player.seekToNextMediaItem() }
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent,Color(0xEF000000))))
                .displayCutoutPadding().padding(horizontal=16.dp,vertical=6.dp)) {
                VideoSeek(player,player.currentMediaItemIndex,player.duration) { touch++ }
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.SpaceBetween) {
                    IconButton({ locked=true; touch++ }) { Glyph(Symbol.Lock,"锁定手势",Color.White,22) }
                    TextButton({ menu(Sheet.Speed) }) { Text(speedLabel(player.playbackParameters.speed),color=Color.White) }
                    TextButton({ fit=(fit+1)%3; touch++ }) { Text(listOf("适应","裁剪","拉伸")[fit],color=Color.White) }
                    IconButton({ menu(Sheet.Queue) }) { Glyph(Symbol.List,"播放队列",Color.White) }
                    IconButton({
                        rotated=true
                        activity.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                            else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        touch++
                    }) { Glyph(Symbol.Rotate,"切换横竖屏",Color.White) }
                }
            }
        }
        if (locked && controls) {
            Box(Modifier.align(Alignment.CenterStart).padding(20.dp)) {
                VideoButton(Symbol.Unlock,"解锁",true) { locked=false; controls=true }
            }
        }
        hint?.let {
            Text(it,Modifier.align(Alignment.TopCenter).padding(top=72.dp)
                .background(Color(0xCF131923),RoundedCornerShape(20.dp)).padding(horizontal=18.dp,vertical=9.dp),
                color=Mint,fontSize=16.sp)
        }
    }
}

@Composable
private fun VideoButton(icon: Symbol, name: String, enabled: Boolean, click: () -> Unit) {
    IconButton(click,enabled=enabled,modifier=Modifier.background(Color(0x80000000),CircleShape)) {
        Glyph(icon,name,Color.White.copy(alpha=if (enabled) 1f else .38f),27)
    }
}

@Composable
private fun VideoSeek(player: Player, index: Int, duration: Long, touch: () -> Unit) {
    var position by remember(index) { mutableLongStateOf(player.currentPosition) }
    var seeking by remember(index) { mutableStateOf<Float?>(null) }
    LaunchedEffect(index) {
        while (true) { position=player.currentPosition; delay(300) }
    }
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        Text(clock(seeking?.toLong() ?: position),color=Color.White,fontSize=12.sp)
        Slider(seeking ?: position.toFloat(),{ seeking=it; touch() },Modifier.weight(1f),
            enabled=duration>0 && player.isCurrentMediaItemSeekable,valueRange=0f..duration.coerceAtLeast(1).toFloat(),
            onValueChangeFinished={ seeking?.let { player.seekTo(it.toLong()) }; seeking=null; touch() })
        Text(clock(duration),color=Color.White,fontSize=12.sp)
    }
}

@Composable
fun PlaybackSpeed(player: Player, close: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=12.dp)) {
        Text("播放速度",style=MaterialTheme.typography.titleLarge)
        for (speeds in listOf(listOf(.5f,.75f,1f,1.25f),listOf(1.5f,1.75f,2f,3f))) {
            Options(speeds.map(::speedLabel),speeds.indexOf(player.playbackParameters.speed)) {
                player.setPlaybackSpeed(speeds[it])
                close()
            }
        }
    }
}

@Composable
fun PlaybackOptions(player: Player, settings: () -> Unit, close: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=12.dp)) {
        Text("播放选项",style=MaterialTheme.typography.titleLarge)
        TextButton({ player.seekTo(0L); player.play(); close() }) { Text("从头播放") }
        TextButton({ Playback.audioOnly.value=true; close() }) { Text("仅播放声音") }
        TextButton(settings) { Text("手势、后台播放与更新") }
        for (type in listOf(C.TRACK_TYPE_AUDIO,C.TRACK_TYPE_TEXT)) {
            val name = if (type==C.TRACK_TYPE_AUDIO) "音轨" else "字幕"
            val groups = player.currentTracks.groups.filter { it.type==type }
            Text(if (groups.isEmpty()) "无内嵌$name" else name,color=Muted,modifier=Modifier.padding(vertical=6.dp))
            if (groups.isEmpty()) continue
            if (type == C.TRACK_TYPE_TEXT) TextButton({
                player.trackSelectionParameters=player.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(type).setTrackTypeDisabled(type,true).build()
                close()
            }) { Text("关闭字幕") }
            var number=0
            for (group in groups) for (i in 0 until group.length) {
                val format=group.getTrackFormat(i)
                val label=listOfNotNull(format.label,format.language,format.sampleMimeType?.substringAfter('/')).joinToString(" · ")
                val ordinal=++number
                TextButton({
                    player.trackSelectionParameters=player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(type,false)
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup,i)).build()
                    close()
                },enabled=group.isTrackSupported(i)) {
                    Text("$ordinal  $label")
                    if (group.isTrackSelected(i)) Glyph(Symbol.Check,"已选择",Mint,18)
                }
            }
        }
    }
}
