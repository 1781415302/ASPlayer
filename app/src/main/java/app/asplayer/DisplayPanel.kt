package app.asplayer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt

@Composable
internal fun RotationOptions() {
    val context = LocalContext.current
    val choice by Playback.rotation.collectAsStateWithLifecycle()
    val mode = choice.mode
    Text("屏幕旋转",color=MaterialTheme.colorScheme.onSurface)
    Options(VideoRotation.entries.map { it.label },mode.ordinal) {
        Playback.setRotation(context,choice.select(VideoRotation.entries[it]))
    }
    Text(when (mode) {
        VideoRotation.SENSOR -> "跟随手机方向，横屏、竖屏都能自动切换。"
        VideoRotation.MEMORY -> "保持上次的横屏或竖屏。用右下角旋转按钮切换，换片和重启后仍记住。"
        VideoRotation.SYSTEM -> "遵循手机系统的自动旋转设置。"
    },color=Muted,fontSize=13.sp,lineHeight=18.sp)
}

@Composable
internal fun PrivacyMask(frame: Rect, display: VideoDisplay, outline: Boolean) {
    Canvas(Modifier.fillMaxSize()) {
        val clear = display.area.bounds(frame)
        val radius = CornerRadius(12.dp.toPx())
        val mask = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(0f,0f,size.width,size.height))
            if (!clear.isEmpty) addRoundRect(RoundRect(clear,radius))
        }
        drawPath(mask,Color.Black.copy(alpha=display.opacity))
        if (outline && !clear.isEmpty) drawRoundRect(
            Mint.copy(alpha=.55f),clear.topLeft,clear.size,radius,style=Stroke(1.dp.toPx())
        )
    }
}

@Composable
internal fun DisplayPanel(
    display: VideoDisplay, modifier: Modifier, close: () -> Unit
) {
    var page by remember { mutableIntStateOf(if (display.privateMode) 1 else 0) }
    DisposableEffect(display) {
        display.panelVisible(true)
        onDispose { display.panelVisible(false) }
    }
    Surface(modifier.widthIn(max=320.dp).fillMaxWidth(),color=Panel.copy(alpha=.98f),
        shape=RoundedCornerShape(20.dp),tonalElevation=0.dp) {
        Column(Modifier.padding(horizontal=16.dp,vertical=8.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    Options(listOf("亮度","防窥","旋转"),page) { page=it }
                }
                IconButton(close) { Glyph(Symbol.Close,"关闭显示设置",Muted,19) }
            }
            key(page) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom=6.dp)) {
                    when (page) {
                        0 -> {
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Text("视频亮度",Modifier.weight(1f))
                                TextButton({ display.adjust(null); display.save() }) {
                                    Text(if (display.brightness==null) "正跟随系统" else "跟随系统")
                                }
                            }
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                fun nudge(step: Int) {
                                    display.adjust((display.percent()+step).coerceIn(0,100)/100f)
                                    display.save()
                                }
                                OutlinedButton({ nudge(-1) }) { Text("−1%") }
                                Box(Modifier.weight(1f),contentAlignment=Alignment.Center) {
                                    Text("${display.percent()}%",color=Color.White,fontSize=22.sp)
                                }
                                OutlinedButton({ nudge(1) }) { Text("+1%") }
                            }
                            Slider(display.level(),{ display.adjust((it*100).roundToInt()/100f) },
                                onValueChangeFinished=display::save)
                            Text("自动记住上次调节的亮度。0% 时画面全黑，左侧上滑恢复。",color=Muted,fontSize=13.sp,lineHeight=18.sp)
                        }
                        1 -> {
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Text("局部防窥",Modifier.weight(1f))
                                Switch(display.privateMode,onCheckedChange={
                                    display.privateMode=it
                                    display.save()
                                })
                            }
                            if (display.privateMode) {
                                MaskSlider("外围遮暗",display.opacity,.4f..1f,display::save) { display.opacity=it }
                                MaskSlider("可视区大小",display.area.size,.2f.. .85f,display::save) {
                                    display.area=display.area.copy(size=it)
                                }
                                TextButton({ display.area=display.area.copy(x=.5f,y=.5f); display.save() }) {
                                    Text("可视区居中")
                                }
                            }
                            Text("关闭面板后拖动亮区，或在暗区滑动调亮度和音量。可视区内的内容仍可能被旁人看见。",color=Muted,fontSize=13.sp,lineHeight=18.sp)
                        }
                        2 -> RotationOptions()
                    }
                }
            }
        }
    }
}

@Composable
private fun MaskSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>,
                       onFinish: () -> Unit, change: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        Text(label,fontSize=14.sp)
        Text("${(value*100).roundToInt()}%",color=Mint,fontSize=14.sp)
    }
    Slider(value,change,valueRange=range,onValueChangeFinished=onFinish)
}
