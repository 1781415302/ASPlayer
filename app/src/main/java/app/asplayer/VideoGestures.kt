package app.asplayer

import android.app.Activity
import android.media.AudioManager
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.media3.common.C
import androidx.media3.common.Player
import kotlin.math.abs
import kotlin.math.hypot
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

// Coordinates are relative to the centre of the viewport. Limit each axis
// separately so a pan cannot expose more letterboxing than the original fit.
internal data class VideoZoom(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    fun transform(
        factor: Float, oldX: Float, oldY: Float, focusX: Float, focusY: Float,
        width: Float, height: Float, imageWidth: Float, imageHeight: Float
    ): VideoZoom {
        val zoom = (scale * factor).coerceIn(1f, 4f)
        if (zoom <= 1.01f) return VideoZoom()
        val maxX = ((imageWidth * zoom - width) / 2).coerceAtLeast(0f)
        val maxY = ((imageHeight * zoom - height) / 2).coerceAtLeast(0f)
        val ratio = zoom / scale
        return VideoZoom(zoom,
            (focusX + (x - oldX) * ratio).coerceIn(-maxX,maxX),
            (focusY + (y - oldY) * ratio).coerceIn(-maxY,maxY))
    }
}

internal class VideoGestures(
    private val activity: Activity,
    private val player: Player,
    private val tap: () -> Unit,
    private val display: VideoDisplay,
    private val transform: (VideoZoom) -> Unit,
    private val hint: (String?) -> Unit
) : GestureDetector.SimpleOnGestureListener() {
    private val audio = activity.getSystemService(AudioManager::class.java)
    private val detector = GestureDetector(activity,this)
    private var originalSpeed: Float? = null
    private var seek: Long? = null
    private var width = 1
    private var height = 1
    private var volume = 0
    private val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()
    private val density = activity.resources.displayMetrics.density
    var videoFrame = Rect.Zero
    private var originalArea = PrivacyArea()
    private var position = 0L
    private var drag = Drag.NONE
    private enum class Drag { NONE, SEEK, LIGHT, VOLUME, WINDOW }
    var locked = false
    private var active = false
    private var multi = false
    private var distance = 0f
    private var focusX = 0f
    private var focusY = 0f
    private var zoom = VideoZoom()
    var fitToScreen = true

    fun resetZoom() {
        zoom = VideoZoom()
        transform(zoom)
    }

    private fun pinch(event: MotionEvent) {
        if (event.pointerCount != 2 || locked) return
        val x = (event.getX(0) + event.getX(1) - width) / 2
        val y = (event.getY(0) + event.getY(1) - height) / 2
        val span = hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0))
        if (distance > 1f && span > 1f) {
            val size = player.videoSize
            val w = width.toFloat()
            val h = height.toFloat()
            val aspect = if (fitToScreen && size.width > 0 && size.height > 0)
                size.width * size.pixelWidthHeightRatio / size.height else w/h
            zoom = zoom.transform(span/distance,focusX,focusY,x,y,w,h,minOf(w,h*aspect),minOf(h,w/aspect))
            transform(zoom)
            hint("缩放  ${(zoom.scale*100).roundToInt()}%")
        }
        focusX = x
        focusY = y
        distance = span
    }

    fun handle(event: MotionEvent, w: Int, h: Int): Boolean {
        width = w.coerceAtLeast(1)
        height = h.coerceAtLeast(1)
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            // Cancel the first finger's pending seek or long press before zooming.
            val end = MotionEvent.obtain(event)
            end.action = MotionEvent.ACTION_CANCEL
            detector.onTouchEvent(end)
            end.recycle()
            cancel()
            multi = true
        }
        if (multi) {
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_DOWN -> pinch(event)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> cancel()
                MotionEvent.ACTION_POINTER_UP -> distance = 0f
            }
            return true
        }
        detector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_UP -> {
                seek?.let { player.seekTo(it) }
                cancel()
            }
            MotionEvent.ACTION_CANCEL -> cancel()
        }
        return true
    }

    override fun onDown(e: MotionEvent): Boolean {
        if (display.showReadout) display.dismissReadout()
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
        val firstMove = drag == Drag.NONE
        if (firstMove) {
            originalArea = display.area
            drag = when {
                display.privateMode && display.brightness != 0f &&
                    originalArea.bounds(videoFrame).contains(Offset(first.x,first.y)) -> Drag.WINDOW
                abs(x) > abs(y) -> Drag.SEEK
                first.x < width/2 -> Drag.LIGHT
                else -> Drag.VOLUME
            }
            if (drag == Drag.VOLUME) volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        }
        when (drag) {
            Drag.WINDOW -> display.area = originalArea.move(videoFrame,x,-y)
            Drag.SEEK -> {
                val duration = player.duration
                if (duration == C.TIME_UNSET || duration <= 0 || !player.isCurrentMediaItemSeekable) return false
                val span = (duration / 3).coerceIn(30000L,180000L)
                val target = (position + (x / width * span).toLong()).coerceIn(0,duration)
                seek = target
                hint("${clock(target)}  /  ${clock(duration)}    ${if (target>=position) "+" else "−"}${abs(target-position)/1000}s")
            }
            Drag.LIGHT -> {
                if (firstMove) display.beginSwipe()
                // Subsequent moves start at the clamped level so reversing at 0% or 100% responds immediately.
                val value = if (firstMove) dragBrightness(display.level(),y,height,density,touchSlop)
                    else dragBrightness(display.level(),dy,height,density,0f)
                display.adjust(value)
            }
            Drag.VOLUME -> {
                val delta = y / height * 1.45f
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
        if (drag == Drag.LIGHT) display.endSwipe()
        if (drag == Drag.LIGHT || drag == Drag.WINDOW) display.save()
        multi = false
        distance = 0f
        active = false
        originalSpeed?.let { player.setPlaybackSpeed(it) }
        originalSpeed = null
        drag = Drag.NONE
        seek = null
        hint(null)
    }
}

fun speedLabel(speed: Float) = speed.toString().removeSuffix(".0") + "×"
