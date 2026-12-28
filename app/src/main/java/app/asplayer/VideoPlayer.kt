package app.asplayer

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.interaction.MutableInteractionSource
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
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
    var scrubbing by remember { mutableStateOf(false) }
    var zoom by remember { mutableStateOf(VideoZoom()) }
    var notice by remember { mutableStateOf<String?>(null) }
    var locked by remember { mutableStateOf(false) }
    var fit by remember { mutableIntStateOf(0) }
    var hint by remember { mutableStateOf<String?>(null) }
    val display = remember(activity) { VideoDisplay(activity) }
    var panel by remember { mutableStateOf(false) }
    val dim = display.videoDim
    val size = player.videoSize
    val aspect = if (size.height>0 && size.width>0) size.width*size.pixelWidthHeightRatio/size.height else 0f
    val rotate = videoOrientation(activity,landscape)
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    val frame = visibleVideo(bounds.width,bounds.height,if (fit==0) aspect else 0f,zoom)
    val background by Playback.background.collectAsStateWithLifecycle()
    var touch by remember { mutableIntStateOf(0) }
    val gesture = remember(player) {
        VideoGestures(activity,player,{ controls = !controls },display,{ zoom=it },{ hint=it })
    }
    SideEffect {
        gesture.locked = locked
        gesture.fitToScreen = fit == 0
        gesture.videoFrame = frame
    }
    LifecycleStartEffect(gesture) {
        onStopOrDispose { gesture.cancel(); display.dismissReadout(); display.save() }
    }
    DisposableEffect(player.currentMediaItem?.mediaId,landscape) {
        gesture.resetZoom()
        onDispose { gesture.cancel() }
    }
    BackHandler(locked) { locked=false; controls=true }
    fun closePanel() {
        display.save()
        panel=false
        touch++
    }
    BackHandler(panel) { closePanel() }
    LaunchedEffect(playing) { if (!playing && !locked) controls = true }
    LaunchedEffect(display.swiping,display.showReadout) {
        if (!display.swiping && display.showReadout) {
            delay(700)
            display.dismissReadout()
        }
    }
    LaunchedEffect(playing,controls,touch,locked,hint,scrubbing,panel,display.showReadout) {
        if (controls && !panel && !display.showReadout && (playing || locked) && hint == null && !scrubbing) {
            delay(2800)
            controls=false
        }
    }
    LaunchedEffect(notice,touch) {
        if (notice != null) {
            delay(950)
            notice = null
        }
    }
    DisposableEffect(view) {
        display.activate()
        val orientation = activity.requestedOrientation
        val bars = WindowCompat.getInsetsController(activity.window,view)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            display.release()
            activity.requestedOrientation = orientation
            bars.show(WindowInsetsCompat.Type.systemBars())
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            view.keepScreenOn = false
        }
    }
    SideEffect { view.keepScreenOn = playing }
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
            // Transform the frame as well as its surface so it can fill the letterbox area.
            it.findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame).apply {
                scaleX=zoom.scale
                scaleY=zoom.scale
                translationX=zoom.x
                translationY=zoom.y
            }
            it.subtitleView?.apply {
                scaleX=1f/zoom.scale
                scaleY=1f/zoom.scale
                translationX= -zoom.x/zoom.scale
                translationY= -zoom.y/zoom.scale
            }
        })
        if (dim>0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=dim)))
        if (display.privateMode && dim<1f) PrivacyMask(frame,display,controls || panel)
        Box(Modifier.fillMaxSize().onSizeChanged { bounds=it }.pointerInteropFilter {
            gesture.handle(it,bounds.width,bounds.height)
        })
        if (player.playbackState == Player.STATE_BUFFERING) CircularProgressIndicator(Modifier.align(Alignment.Center))
        player.playerError?.let {
            Text("无法播放 · ${it.errorCode}",Modifier.align(Alignment.Center).padding(top=112.dp),color=Color.White)
        }
        if (controls && !locked && !panel && !display.showReadout) {
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .background(Brush.verticalGradient(0f to Color(0xBB000000),.54f to Color(0x88000000),1f to Color.Transparent))
                .displayCutoutPadding().padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically) {
                IconButton(back) { Glyph(Symbol.Arrow,"返回",Color.White,22) }
                Text(if (display.privateMode) "防窥" else title,Modifier.weight(1f),maxLines=1,
                    overflow=TextOverflow.Ellipsis,color=Color.White,fontSize=15.sp)
                TextButton({
                    Playback.setBackground(activity,!background)
                    touch++
                },contentPadding=PaddingValues(horizontal=6.dp)) {
                    Text(if (background) "后台开" else "后台关",color=if (background) Mint else Color.White,fontSize=13.sp)
                }
                IconButton({ panel=true }) {
                    Glyph(if (display.privateMode) Symbol.Privacy else Symbol.Sun,"亮度、防窥与旋转",
                        if (display.privateMode) Mint else Color.White,22)
                }
                IconButton({ menu(Sheet.Sound) }) { Glyph(Symbol.Tune,"音效",Color.White,21) }
                if (config.screenWidthDp >= 480) {
                    IconButton({ menu(Sheet.Timer) }) { Glyph(Symbol.Time,"定时",Color.White,21) }
                }
                IconButton({ menu(Sheet.Queue) }) { Glyph(Symbol.List,"播放队列",Color.White,22) }
                IconButton({ menu(Sheet.Options) }) { Glyph(Symbol.More,"播放选项",Color.White,22) }
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(72.dp)
                    .background(Brush.verticalGradient(0f to Color.Transparent,.25f to Color(0x80000000),1f to Color(0xBB000000))))
                Column(Modifier.fillMaxWidth().displayCutoutPadding().padding(horizontal=8.dp)) {
                    Box(Modifier.padding(horizontal=6.dp)) {
                        VideoTimeline(player,player.duration,player.isCurrentMediaItemSeekable,
                            !display.privateMode && dim<1f,{ scrubbing=it }) { touch++ }
                    }
                    TransportBar(
                        player=player, playing=playing, speed=player.playbackParameters.speed,
                        previous=player.hasPreviousMediaItem(),next=player.hasNextMediaItem(),
                        fit=fit,zoomed=zoom.scale>1f,
                        lock={ locked=true; touch++ },
                        speedMenu={ menu(Sheet.Speed) },
                        resize={
                            if (zoom.scale>1f) gesture.resetZoom() else fit=(fit+1)%3
                            notice=listOf("适应屏幕","裁剪填满","拉伸填满")[fit]
                            touch++
                        },
                        rotate={
                            rotate()
                            touch++
                        },
                        interact={ touch++ }
                    )
                }
            }
        }
        if (locked && controls) {
            IconButton({ locked=false; controls=true; touch++ },Modifier.align(Alignment.CenterStart)
                .padding(20.dp).background(Color(0x80000000),RoundedCornerShape(24.dp))) {
                Glyph(Symbol.Unlock,"解锁",Color.White)
            }
        }
        val darkHint = if (dim==1f && controls && !panel && !locked) "亮度 0% · 左侧上滑恢复" else null
        if (display.showReadout && !panel) {
            Text("亮度  ${display.percent()}%",Modifier.align(Alignment.TopCenter).padding(top=56.dp)
                .background(Color.Black,RoundedCornerShape(20.dp)).padding(horizontal=20.dp,vertical=9.dp),
                color=Color.White,fontSize=18.sp,fontWeight=androidx.compose.ui.text.font.FontWeight.SemiBold)
        } else (hint ?: notice ?: darkHint)?.let {
            Text(it,Modifier.align(Alignment.TopCenter).padding(top=56.dp)
                .background(Color(0xCF131923),RoundedCornerShape(20.dp)).padding(horizontal=16.dp,vertical=7.dp),
                color=Mint,fontSize=14.sp)
        }
        if (panel) {
            Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() },null) { closePanel() })
            DisplayPanel(display,Modifier.align(if (landscape) Alignment.CenterEnd else Alignment.BottomCenter)
                .displayCutoutPadding().padding(12.dp),{ closePanel() })
        }
    }
}

@Composable
private fun TransportBar(
    player: Player, playing: Boolean, speed: Float, previous: Boolean, next: Boolean,
    fit: Int, zoomed: Boolean, lock: () -> Unit, speedMenu: () -> Unit,
    resize: () -> Unit, rotate: () -> Unit, interact: () -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(48.dp)) {
        val wide = maxWidth >= 512.dp
        val button = Modifier.width(minOf(48.dp,maxWidth / 7))
        Row(Modifier.align(Alignment.CenterStart)) {
            IconButton(lock,button) { Glyph(Symbol.Lock,"锁定手势",Color.White,20) }
            IconButton(speedMenu,button) {
                Text(speedLabel(speed),fontSize=13.sp,color=if (speed==1f) Color.White else Mint,maxLines=1)
            }
        }
        Row(Modifier.align(Alignment.Center),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(if (wide) 10.dp else 0.dp)) {
            IconButton({ player.seekToPreviousMediaItem(); interact() },button,enabled=previous) {
                Glyph(Symbol.Back,"上一项",Color.White.copy(alpha=if (previous) 1f else .4f),22)
            }
            if (wide) JumpButton(false) { player.seekBack(); interact() }
            IconButton({ player.togglePlayback(); interact() },button) {
                Glyph(if (playing) Symbol.Pause else Symbol.Play,if (playing) "暂停" else "播放",Color.White,32)
            }
            if (wide) JumpButton(true) { player.seekForward(); interact() }
            IconButton({ player.seekToNextMediaItem(); interact() },button,enabled=next) {
                Glyph(Symbol.Next,"下一项",Color.White.copy(alpha=if (next) 1f else .4f),22)
            }
        }
        Row(Modifier.align(Alignment.CenterEnd)) {
            IconButton(resize,button) {
                if (zoomed) Text("复位",fontSize=13.sp,color=Mint)
                else Glyph(listOf(Symbol.Fit,Symbol.Crop,Symbol.Stretch)[fit],
                    listOf("画面适应","画面裁剪","画面拉伸")[fit],Color.White,23)
            }
            IconButton(rotate,button) { Glyph(Symbol.Rotate,"切换横竖屏",Color.White,20) }
        }
    }
}

@Composable
private fun JumpButton(forward: Boolean, action: () -> Unit) {
    IconButton(action) {
        Box(contentAlignment=Alignment.Center) {
            Glyph(if (forward) Symbol.SkipAhead else Symbol.SkipBack,if (forward) "前进十秒" else "后退十秒",Color.White,26)
            Text("10",Modifier.offset(y=2.dp),fontSize=9.sp,lineHeight=11.sp,color=Color.White)
        }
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
fun PlaybackOptions(player: Player, settings: () -> Unit, timer: () -> Unit, close: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=12.dp)) {
        Text("播放选项",style=MaterialTheme.typography.titleLarge)
        TextButton({ player.seekTo(0L); player.play(); close() }) { Text("从头播放") }
        TextButton({ Playback.audioOnly.value=true; close() }) { Text("仅播放声音") }
        if (LocalConfiguration.current.screenWidthDp < 480) TextButton(timer) { Text("定时停止") }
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
