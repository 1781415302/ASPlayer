package app.asplayer

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.view.LayoutInflater
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.media3.common.Player
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.TimeBar
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.conflate

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun VideoTimeline(
    player: Player,
    duration: Long,
    canSeek: Boolean,
    showFrame: Boolean,
    scrubbing: (Boolean) -> Unit,
    interaction: () -> Unit
) {
    val mediaId = player.currentMediaItem?.mediaId
    var remaining by remember { mutableStateOf(false) }
    var position by remember(mediaId) { mutableLongStateOf(player.currentPosition) }
    var buffered by remember(mediaId) { mutableLongStateOf(player.bufferedPosition) }
    var target by remember(mediaId) { mutableStateOf<Long?>(null) }
    val currentScrubbing by rememberUpdatedState(scrubbing)
    val currentInteraction by rememberUpdatedState(interaction)
    LaunchedEffect(player,mediaId) {
        while (true) {
            position = player.currentPosition
            buffered = player.bufferedPosition
            delay(250)
        }
    }
    DisposableEffect(mediaId) {
        onDispose { currentScrubbing(false) }
    }
    val shown = target ?: position
    val end = when {
        duration <= 0 -> "--:--"
        remaining -> "−" + clock(duration - shown)
        else -> clock(duration)
    }
    Box(Modifier.fillMaxWidth().height(40.dp)) {
        Row(Modifier.fillMaxWidth().height(40.dp),verticalAlignment=Alignment.Bottom) {
            Text(clock(shown),color=Color.White,fontSize=12.sp,lineHeight=16.sp,
                modifier=Modifier.padding(end=4.dp),maxLines=1)
            key(mediaId) {
                AndroidView(
                    factory = { context ->
                        // AndroidView supplies the layout bounds, not an XML parent.
                        @SuppressLint("InflateParams")
                        val bar = LayoutInflater.from(context).inflate(R.layout.video_timeline,null) as DefaultTimeBar
                        bar.setKeyTimeIncrement(10000)
                        bar.addListener(object : TimeBar.OnScrubListener {
                            override fun onScrubStart(timeBar: TimeBar, position: Long) {
                                currentScrubbing(true)
                                target = position
                            }
                            override fun onScrubMove(timeBar: TimeBar, position: Long) {
                                target = position
                            }
                            override fun onScrubStop(timeBar: TimeBar, positionMs: Long, canceled: Boolean) {
                                if (!canceled && player.currentMediaItem?.mediaId == mediaId) {
                                    player.seekTo(positionMs)
                                    position = positionMs
                                }
                                target = null
                                currentScrubbing(false)
                                currentInteraction()
                            }
                        })
                        bar
                    },
                    update = { bar ->
                        bar.setDuration(duration)
                        bar.setBufferedPosition(buffered)
                        bar.setPosition(position)
                        bar.isEnabled = duration > 0 && canSeek
                    },
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }
            Box(Modifier.fillMaxHeight().wrapContentWidth().clickable(enabled=duration>0) {
                remaining = !remaining
                interaction()
            }.semantics { contentDescription = if (remaining) "显示总时长" else "显示剩余时间" }
                .padding(start=4.dp),contentAlignment=Alignment.BottomCenter) {
                Text(end,color=Color.White,fontSize=12.sp,lineHeight=16.sp,maxLines=1)
            }
        }
        if (target != null && duration>0) {
            ScrubPreview(if (showFrame) mediaId else null,shown,modifier=Modifier.align(Alignment.BottomCenter)
                .offset(y=(-26).dp).wrapContentHeight(Alignment.Bottom,unbounded=true))
        }
    }
}

// Keep only the newest requested time. Seeking the playback decoder on every
// movement would interrupt sound and cause visible stalls on long GOP videos.
@Composable
private fun ScrubPreview(mediaId: String?, time: Long, modifier: Modifier) {
    val context = LocalContext.current.applicationContext
    val latest by rememberUpdatedState(time)
    var frame by remember(mediaId) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(mediaId) {
        if (mediaId == null || Build.VERSION.SDK_INT < 27) return@LaunchedEffect
        delay(120)
        withContext(Dispatchers.IO) {
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(context,mediaId.toUri())
                snapshotFlow { latest / 250 }.conflate().collect { tick ->
                    val image = reader.getScaledFrameAtTime(tick*250000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,256,144)
                    ensureActive()
                    if (image != null) frame = image
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Providers without frame extraction still get the time preview.
            } finally {
                runCatching { reader.release() }
            }
        }
    }
    Column(modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xEC10151D)).padding(4.dp),
        horizontalAlignment=Alignment.CenterHorizontally) {
        frame?.let {
            Image(it.asImageBitmap(),null,Modifier.size(116.dp,65.dp).clip(RoundedCornerShape(5.dp)),
                contentScale=ContentScale.Fit)
        }
        Text(clock(time),Modifier.padding(horizontal=10.dp,vertical=2.dp),
            fontWeight=FontWeight.Medium,fontSize=13.sp,color=Color.White)
    }
}
