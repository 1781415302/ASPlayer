package app.asplayer

import android.app.PendingIntent
import android.content.Intent
import androidx.core.content.edit
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import org.json.JSONArray

fun track(uri: Uri, name: String) = MediaItem.Builder()
    .setUri(uri)
    .setMediaId(uri.toString())
    .setMediaMetadata(MediaMetadata.Builder().setTitle(name).build())
    .build()

object Playback {
    lateinit var history: WatchHistory
    fun position(id: String) = history[id].position
    fun setBackground(context: android.content.Context, enabled: Boolean) {
        background.value = enabled
        context.getSharedPreferences("player",android.content.Context.MODE_PRIVATE).edit {
            putBoolean("background",enabled)
        }
    }
    val deadline = MutableStateFlow(0L)
    val audioOnly = MutableStateFlow(false)
    val visible = MutableStateFlow(false)
    val foreground = MutableStateFlow(false)
    val background = MutableStateFlow(false)
    val holdSpeed = MutableStateFlow(2f)
    val rotation = MutableStateFlow(OrientationChoice())
    fun setRotation(context: android.content.Context, choice: OrientationChoice) {
        if (rotation.value == choice) return
        rotation.value = choice
        context.getSharedPreferences("player",android.content.Context.MODE_PRIVATE).edit {
            putString("rotation",choice.mode.name)
            putBoolean("manualOrientation",choice.manual)
            choice.lastLandscape?.let { putBoolean("lastLandscape",it) }
        }
    }
    fun timer(minutes: Int) {
        deadline.value = if (minutes > 0) SystemClock.elapsedRealtime() + minutes * 60000L else 0
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private lateinit var session: MediaSession
    private lateinit var player: ExoPlayer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs by lazy { getSharedPreferences("player", MODE_PRIVATE) }
    private val history get() = Playback.history
    private var playedId: String? = null
    private var lastDuration = C.TIME_UNSET

    override fun onCreate() {
        super.onCreate()
        Playback.history = WatchHistory(getSharedPreferences("positions", MODE_PRIVATE))
        Playback.background.value = prefs.getBoolean("background", false)
        Playback.holdSpeed.value = prefs.getFloat("holdSpeed", 2f)
        val mode = VideoRotation.entries.firstOrNull { it.name == prefs.getString("rotation",null) }
            ?: if (prefs.getBoolean("autoRotate",true)) VideoRotation.SENSOR else VideoRotation.SYSTEM
        Playback.rotation.value = OrientationChoice(mode,
            if (prefs.contains("lastLandscape")) prefs.getBoolean("lastLandscape",false) else null,
            prefs.getBoolean("manualOrientation",false))
        Mixer.sound.value = Sound(
            prefs.getInt("mode", 2), prefs.getInt("noise", 6), prefs.getInt("hum", 0),
            prefs.getInt("bass", 20), prefs.getInt("ceiling", -9)
        )
        player = ExoPlayer.Builder(this, NightRenderers(this))
            .setHandleAudioBecomingNoisy(true)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setSeekBackIncrementMs(10000)
            .setSeekForwardIncrementMs(10000)
            .build()
        val openApp = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .setAction(MainActivity.SHOW_PLAYER)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        session = MediaSession.Builder(this, player).setSessionActivity(openApp).build()
        restore()
        player.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) saveQueue()
                updateBoundary()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                Mixer.clearSample()
                playedId = null
                lastDuration = player.duration
                if (player.isPlaying) recordStart()
                updateBoundary()
                savePosition()
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                val oldId = oldPosition.mediaItem?.mediaId
                if (oldId != null && oldId == playedId) {
                    if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                        finishItem(oldId)
                    } else if (oldId != newPosition.mediaItem?.mediaId && reason != Player.DISCONTINUITY_REASON_REMOVE) {
                        if (nearEnd(oldPosition.positionMs,lastDuration)) finishItem(oldId)
                        else history.set(oldId,history[oldId].copy(position=oldPosition.positionMs.coerceAtLeast(0)))
                    }
                }
                if (reason == Player.DISCONTINUITY_REASON_SEEK) savePosition()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                    advancePastFinished()
                    return
                }
                if (!playWhenReady) savePosition()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) savePosition()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && !Playback.foreground.value && !Playback.background.value) player.pause()
                if (isPlaying) recordStart()
                if (!isPlaying) savePosition()
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                prefs.edit().putInt("repeat", repeatMode).apply()
                updateBoundary()
            }
        })
        scope.launch {
            history.completionChanges.collect { updateBoundary() }
        }
        scope.launch {
            Playback.visible.collect { visible ->
                if (!visible && !player.playWhenReady) savePosition()
            }
        }
        scope.launch {
            kotlinx.coroutines.flow.combine(Playback.foreground, Playback.background) { foreground, background ->
                foreground || background
            }.collect { allowed -> if (!allowed) player.pause() }
        }
        scope.launch {
            while (isActive) {
                delay(5000)
                if (player.isPlaying) savePosition()
            }
        }
        scope.launch {
            Mixer.sound.collect { s ->
                prefs.edit().putInt("mode", s.mode).putInt("noise", s.noise).putInt("hum", s.hum)
                    .putInt("bass", s.bass).putInt("ceiling", s.ceiling).apply()
            }
        }
        scope.launch {
            kotlinx.coroutines.flow.combine(Playback.visible, Playback.audioOnly) { visible, audioOnly ->
                !visible || audioOnly
            }.collect { disabled ->
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, disabled).build()
            }
        }
        scope.launch {
            Playback.deadline.collectLatest { finish ->
                player.volume = 1f
                if (finish == 0L) return@collectLatest
                delay((finish - SystemClock.elapsedRealtime() - 10000).coerceAtLeast(0))
                while (true) {
                    val remaining = finish - SystemClock.elapsedRealtime()
                    if (remaining <= 0) break
                    player.volume = (remaining / 10000f).coerceAtMost(1f)
                    delay(100)
                }
                player.pause()
                Playback.timer(0)
            }
        }
    }

    private fun recordStart() {
        val id = player.currentMediaItem?.mediaId ?: return
        playedId = id
        lastDuration = player.duration
        history.set(id,history[id].copy(lastPlayed=System.currentTimeMillis()))
    }

    private fun finishItem(id: String) {
        history.set(id,history[id].edit(WatchEdit.FINISH))
        playedId = null
    }

    private fun finishedAt(index: Int) = history[player.getMediaItemAt(index).mediaId].finished

    // Only hold a boundary if the next item needs skipping. Other transitions stay gapless.
    private fun updateBoundary() {
        val next = player.currentMediaItemIndex + 1
        val skip = history.skipFinished && player.repeatMode == Player.REPEAT_MODE_OFF &&
            next < player.mediaItemCount && finishedAt(next)
        if (player.pauseAtEndOfMediaItems != skip) player.pauseAtEndOfMediaItems = skip
    }

    private fun advancePastFinished() {
        val id = player.currentMediaItem?.mediaId ?: return
        finishItem(id)
        val index = player.currentMediaItemIndex
        val next = nextUnfinished(index,player.mediaItemCount,::finishedAt)
        if (next == null) {
            player.seekTo(0L)
        } else {
            player.seekToDefaultPosition(next)
            player.play()
        }
        savePosition()
    }

    private fun saveQueue() {
        val list = JSONArray()
        for (i in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(i)
            list.put(JSONArray().put(item.mediaId).put(item.mediaMetadata.title.toString()))
        }
        prefs.edit().putString("queue", list.toString()).apply()
        savePosition()
    }

    private fun savePosition() {
        val ended = player.playbackState == Player.STATE_ENDED
        var time = resumeTime(player.currentPosition,player.duration,ended)
        player.currentMediaItem?.let { item ->
            val id = item.mediaId
            if (player.playerError == null && playedId == id) {
                if (player.duration>0) lastDuration = player.duration
                val leaving = !Playback.visible.value && !player.playWhenReady
                if (ended || (leaving && nearEnd(player.currentPosition,lastDuration))) {
                    finishItem(id)
                    time = 0
                    if (!ended) player.seekTo(0L)
                } else {
                    history.set(id,history[id].copy(position=time))
                }
            }
        }
        prefs.edit().putInt("index", player.currentMediaItemIndex)
            .putLong("position", time)
            .apply()
    }

    private fun restore() {
        player.repeatMode = prefs.getInt("repeat", Player.REPEAT_MODE_OFF)
        val list = JSONArray(prefs.getString("queue", "[]"))
        val entries = List(list.length()) { i ->
            val row = list.getJSONArray(i)
            track(Uri.parse(row.getString(0)), row.getString(1))
        }
        if (entries.isNotEmpty()) {
            val index = prefs.getInt("index", 0).coerceIn(entries.indices)
            val time = prefs.getLong("position", 0)
            player.setMediaItems(entries, index, time)
            player.prepare()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!Playback.background.value) player.pause()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        savePosition()
        scope.cancel()
        Playback.timer(0)
        session.release()
        player.release()
        super.onDestroy()
    }
}
