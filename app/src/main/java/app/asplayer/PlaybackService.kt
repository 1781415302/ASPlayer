package app.asplayer

import android.app.PendingIntent
import android.content.Intent
import android.content.SharedPreferences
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
    lateinit var positions: SharedPreferences
    fun rememberPosition(id: String, time: Long) {
        positions.edit {
            if (time > 0) putLong(id,time) else remove(id)
        }
    }
    fun position(id: String) = positions.getLong(id,0L)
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
    val autoRotate = MutableStateFlow(true)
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

    override fun onCreate() {
        super.onCreate()
        Playback.positions = getSharedPreferences("positions", MODE_PRIVATE)
        Playback.background.value = prefs.getBoolean("background", false)
        Playback.holdSpeed.value = prefs.getFloat("holdSpeed", 2f)
        Playback.autoRotate.value = prefs.getBoolean("autoRotate", true)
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
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                Mixer.clearSample()
                savePosition()
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                val oldId = oldPosition.mediaItem?.mediaId
                if (oldId != null && reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                    Playback.rememberPosition(oldId, 0)
                } else if (oldId != null && oldId != newPosition.mediaItem?.mediaId &&
                    oldPosition.positionMs > 0 && reason != Player.DISCONTINUITY_REASON_REMOVE) {
                    Playback.rememberPosition(oldId, oldPosition.positionMs)
                }
                if (reason == Player.DISCONTINUITY_REASON_SEEK) savePosition()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) savePosition()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) savePosition()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && !Playback.foreground.value && !Playback.background.value) player.pause()
                if (!isPlaying) savePosition()
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                prefs.edit().putInt("repeat", repeatMode).apply()
            }
        })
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
        val time = resumeTime(player.currentPosition,player.duration,player.playbackState == Player.STATE_ENDED)
        player.currentMediaItem?.let { item ->
            if (player.playerError == null) Playback.rememberPosition(item.mediaId,time)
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
            if (time > 0) Playback.rememberPosition(entries[index].mediaId,time)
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
