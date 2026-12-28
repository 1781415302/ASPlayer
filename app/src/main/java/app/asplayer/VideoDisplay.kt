package app.asplayer

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.provider.Settings
import android.view.OrientationEventListener
import android.view.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalView
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.pow
import kotlin.math.roundToInt

enum class VideoRotation(val label: String) {
    SENSOR("感应"), MEMORY("记忆"), SYSTEM("系统")
}

data class OrientationChoice(
    val mode: VideoRotation = VideoRotation.SENSOR,
    val lastLandscape: Boolean? = null,
    val manual: Boolean = false
) {
    fun requestedOrientation() = when {
        (manual || mode == VideoRotation.MEMORY) && lastLandscape == true ->
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        (manual || mode == VideoRotation.MEMORY) && lastLandscape == false ->
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        mode == VideoRotation.SENSOR -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    fun select(next: VideoRotation) = copy(mode=next,manual=false)
    fun flip(landscape: Boolean) = copy(lastLandscape=!landscape,manual=true)
    fun follow(isLandscape: Boolean) = if (manual || (mode == VideoRotation.MEMORY && lastLandscape!=null))
        this else copy(lastLandscape=isLandscape)
}

internal fun sensorLandscape(angle: Int, naturalLandscape: Boolean): Boolean? {
    if (angle !in 0..359) return null
    val distance = angle % 180
    return when {
        distance <= 25 || distance >= 155 -> naturalLandscape
        distance in 65..115 -> !naturalLandscape
        else -> null
    }
}

@Composable
internal fun videoOrientation(activity: Activity, landscape: Boolean): () -> Unit {
    val choice by Playback.rotation.collectAsStateWithLifecycle()
    val view = LocalView.current
    LaunchedEffect(choice,landscape) {
        val requested = choice.requestedOrientation()
        if (activity.requestedOrientation != requested) activity.requestedOrientation = requested
        Playback.setRotation(activity,choice.follow(landscape))
    }
    // A manual flip can be used while lying down. Hand control back to the
    // sensor once the device itself reaches the requested direction.
    DisposableEffect(choice,landscape) {
        if (choice.manual && choice.mode == VideoRotation.SENSOR && choice.lastLandscape == landscape) {
            val rotation = view.display?.rotation
            val naturalLandscape = landscape != (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270)
            val listener = object : OrientationEventListener(activity) {
                override fun onOrientationChanged(orientation: Int) {
                    if (sensorLandscape(orientation,naturalLandscape) == landscape && Playback.rotation.value == choice)
                        Playback.setRotation(activity,choice.copy(manual=false))
                }
            }
            if (listener.canDetectOrientation()) listener.enable()
            onDispose { listener.disable() }
        } else onDispose {}
    }
    return { Playback.setRotation(activity,choice.flip(landscape)) }
}

private const val DIM_RANGE = .2f

// The lowest fifth controls the video overlay. Above it a quadratic curve
// gives more precision around the panel's minimum luminance.
fun displayBrightness(level: Float): Pair<Float,Float> {
    val physical = ((level - DIM_RANGE)/(1f-DIM_RANGE)).coerceIn(0f,1f)
    return physical * physical to (1f - level/DIM_RANGE).coerceIn(0f,1f)
}

// The video and the HUD share one window backlight. During adjustment hold
// the backlight up and compensate on the video layer below the readout.
internal fun brightnessPreview(level: Float, held: Float): Pair<Float, Float> {
    val (target, dim) = displayBrightness(level)
    val backlight = maxOf(held, target, 0.12f)
    val transmission = ((target + .005f) / (backlight + .005f)).pow(1f / 2.2f)
    return backlight to (1f - (1f - dim) * transmission)
}

internal fun levelForHardware(hardware: Float) =
    DIM_RANGE + hardware.coerceIn(0f,1f).pow(.5f) * (1f-DIM_RANGE)

internal fun dragBrightness(start: Float, deltaY: Float, screenHeight: Int, density: Float, slop: Float): Float {
    val travel = maxOf(screenHeight.toFloat(), 520f * density)
    val movement = deltaY - deltaY.coerceIn(-slop,slop)
    return (start + movement / travel * .9f).coerceIn(0f,1f)
}

internal data class PrivacyArea(val size: Float = .55f, val x: Float = .5f, val y: Float = .5f) {
    fun bounds(frame: Rect): Rect {
        val w = frame.width * size
        val h = frame.height * size
        return Rect(Offset(frame.left + x*(frame.width-w),frame.top + y*(frame.height-h)),Size(w,h))
    }

    fun move(frame: Rect, dx: Float, dy: Float) = copy(
        x=(x + dx / (frame.width*(1-size)).coerceAtLeast(1f)).coerceIn(0f,1f),
        y=(y + dy / (frame.height*(1-size)).coerceAtLeast(1f)).coerceIn(0f,1f)
    )
}

internal fun visibleVideo(width: Int, height: Int, aspect: Float, zoom: VideoZoom): Rect {
    val w = width.toFloat()
    val h = height.toFloat()
    val screen = Rect(0f,0f,w,h)
    if (aspect<=0 || w<=0 || h<=0) return screen
    val dx = minOf(w,h*aspect) * zoom.scale / 2
    val dy = minOf(h,w/aspect) * zoom.scale / 2
    val cx = w/2 + zoom.x
    val cy = h/2 + zoom.y
    return Rect(cx-dx,cy-dy,cx+dx,cy+dy).intersect(screen)
}

internal class VideoDisplay(private val activity: Activity) {
    private val prefs = activity.getSharedPreferences("videoDisplay", Context.MODE_PRIVATE)
    private val original = activity.window.attributes.screenBrightness
    var brightness by mutableStateOf(prefs.getFloat("brightness",-1f).takeIf { it in 0f..1f })
        private set
    var videoDim by mutableFloatStateOf(brightness?.let { displayBrightness(it).second } ?: 0f)
        private set
    var swiping by mutableStateOf(false)
        private set
    var showReadout by mutableStateOf(false)
        private set
    private var panelOpen = false
    private var heldLight = 0f
    private var active = false
    var privateMode by mutableStateOf(prefs.getBoolean("privateMode",false))
    var opacity by mutableFloatStateOf(prefs.getFloat("opacity",.92f))
    var area by mutableStateOf(PrivacyArea(prefs.getFloat("size",.55f),prefs.getFloat("x",.5f),prefs.getFloat("y",.5f)))

    fun level(): Float {
        brightness?.let { return it }
        val system = original.takeIf { it >= 0 }
            ?: (Settings.System.getInt(activity.contentResolver,Settings.System.SCREEN_BRIGHTNESS,128)/255f)
        return levelForHardware(system)
    }

    fun percent() = if (brightness==0f) 0 else (level()*100).roundToInt().coerceAtLeast(1)

    fun adjust(value: Float?) {
        brightness = value?.coerceIn(0f,1f)
        syncLight()
    }

    fun beginSwipe() {
        swiping = true
        showReadout = true
        syncLight()
    }

    fun endSwipe() { swiping = false }

    fun dismissReadout() {
        swiping = false
        showReadout = false
        syncLight()
    }

    fun panelVisible(visible: Boolean) {
        panelOpen = visible
        syncLight()
    }

    fun activate() {
        active = true
        syncLight()
    }

    private fun syncLight() {
        if (!active) return
        if (showReadout || panelOpen) {
            val (light,dim) = brightnessPreview(level(),heldLight)
            heldLight = light
            videoDim = dim
            applyWindow(light)
        } else {
            heldLight = 0f
            val output = brightness?.let(::displayBrightness)
            videoDim = output?.second ?: 0f
            applyWindow(output?.first ?: original)
        }
    }

    private fun applyWindow(value: Float) {
        val window = activity.window
        if (window.attributes.screenBrightness != value) {
            window.attributes = window.attributes.apply { screenBrightness = value }
        }
    }

    fun save() {
        prefs.edit {
            putFloat("brightness",brightness ?: -1f)
            putBoolean("privateMode",privateMode)
            putFloat("opacity",opacity)
            putFloat("size",area.size)
            putFloat("x",area.x)
            putFloat("y",area.y)
        }
    }

    fun release() {
        active = false
        save()
        applyWindow(original)
    }
}
