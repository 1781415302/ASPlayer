package app.asplayer

import android.app.Activity
import android.media.AudioManager
import android.provider.Settings
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.media3.common.C
import androidx.media3.common.Player
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun Player.togglePlayback() {
    when {
        playbackState == Player.STATE_ENDED -> startAt(0)
        playWhenReady && playerError == null -> pause()
        else -> {
            if (playbackState == Player.STATE_IDLE) prepare()
            play()
        }
    }
}

internal class VideoGestures(
    private val activity: Activity,
    private val player: Player,
    private val tap: () -> Unit,
    private val dim: (Float) -> Unit,
    private val hint: (String?) -> Unit
) : GestureDetector.SimpleOnGestureListener() {
    private val audio = activity.getSystemService(AudioManager::class.java)
    private val detector = GestureDetector(activity,this)
    private var originalSpeed: Float? = null
    private var seek: Long? = null
    private var width = 1
    private var height = 1
    private var volume = 0
    private var brightness = 0f
    private var level: Float? = null
    private var position = 0L
    private var drag = Drag.NONE
    private enum class Drag { NONE, SEEK, LIGHT, VOLUME }
    var locked = false
    private var active = false

    fun handle(event: MotionEvent, w: Int, h: Int): Boolean {
        width = w.coerceAtLeast(1)
        height = h.coerceAtLeast(1)
        detector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_UP -> {
                seek?.let { player.seekTo(it) }
                cancel()
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> cancel()
        }
        return true
    }

    override fun onDown(e: MotionEvent): Boolean {
        active = true
        position = player.currentPosition
        drag = Drag.NONE
        return true
    }

    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
        tap()
        return true
    }

    override fun onDoubleTap(e: MotionEvent): Boolean {
        if (locked) tap() else player.togglePlayback()
        return true
    }

    override fun onLongPress(e: MotionEvent) {
        if (!active || locked || !player.isPlaying || drag != Drag.NONE || originalSpeed != null) return
        originalSpeed = player.playbackParameters.speed
        val speed = Playback.holdSpeed.value
        player.setPlaybackSpeed(speed)
        hint("快放  ${speedLabel(speed)}")
    }

    override fun onScroll(first: MotionEvent?, current: MotionEvent, dx: Float, dy: Float): Boolean {
        if (first == null || locked || !active || originalSpeed != null) return false
        val x = current.x - first.x
        val y = first.y - current.y
        if (drag == Drag.NONE) {
            drag = when {
                abs(x) > abs(y) -> Drag.SEEK
                first.x < width/2 -> Drag.LIGHT
                else -> Drag.VOLUME
            }
            volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            val initial = activity.window.attributes.screenBrightness.takeIf { it >= 0 }
                ?: (Settings.System.getInt(activity.contentResolver,Settings.System.SCREEN_BRIGHTNESS,128)/255f)
            brightness = level ?: (DIM_RANGE + initial.coerceIn(0f,1f)*(1f-DIM_RANGE))
        }
        val delta = y / height * 1.45f
        when (drag) {
            Drag.SEEK -> {
                val duration = player.duration
                if (duration == C.TIME_UNSET || duration <= 0 || !player.isCurrentMediaItemSeekable) return false
                val span = (duration / 3).coerceIn(30000L,180000L)
                val target = (position + (x / width * span).toLong()).coerceIn(0,duration)
                seek = target
                hint("${clock(target)}  /  ${clock(duration)}    ${if (target>=position) "+" else "−"}${abs(target-position)/1000}s")
            }
            Drag.LIGHT -> {
                val value = (brightness+delta).coerceIn(0f,1f)
                level = value
                val (hardware,overlay) = displayBrightness(value)
                activity.window.attributes = activity.window.attributes.apply { screenBrightness = hardware }
                dim(overlay)
                hint(if (value==0f) "亮度 0% · 左侧上滑恢复" else "亮度  ${(value*100).roundToInt().coerceAtLeast(1)}%")
            }
            Drag.VOLUME -> {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val next = (volume + delta*max).roundToInt().coerceIn(0,max)
                try {
                    if (!audio.isVolumeFixed && next != audio.getStreamVolume(AudioManager.STREAM_MUSIC))
                        audio.setStreamVolume(AudioManager.STREAM_MUSIC,next,0)
                    hint("音量  ${audio.getStreamVolume(AudioManager.STREAM_MUSIC)*100/max}%")
                } catch (_: SecurityException) {
                    hint("请使用设备音量键")
                }
            }
            Drag.NONE -> Unit
        }
        return true
    }

    fun cancel() {
        active = false
        originalSpeed?.let { player.setPlaybackSpeed(it) }
        originalSpeed = null
        drag = Drag.NONE
        seek = null
        hint(null)
    }
}

fun speedLabel(speed: Float) = speed.toString().removeSuffix(".0") + "×"

private const val DIM_RANGE = 0.2f

// Below the panel's minimum, attenuate just the video. Touch controls stay reachable.
fun displayBrightness(level: Float): Pair<Float, Float> =
    ((level - DIM_RANGE) / (1f-DIM_RANGE)).coerceIn(0f,1f) to
        (1f - level / DIM_RANGE).coerceIn(0f,1f)
