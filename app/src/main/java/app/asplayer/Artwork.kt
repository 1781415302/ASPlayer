package app.asplayer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import kotlin.math.*
import kotlin.random.Random

val Mint = Color(0xFFA5E3D3)
val Muted = Color(0xFF9EAABF)
val Night = Color(0xFF0C1019)
val Panel = Color(0xFF181F2D)

@Composable
fun NightTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(
        primary = Mint, onPrimary = Night, background = Night, onBackground = Color(0xFFF1F4FC),
        surface = Panel, onSurface = Color(0xFFF1F4FC), surfaceVariant = Color(0xFF293345),
        onSurfaceVariant = Muted, outline = Color(0xFF485064)
    )) { Surface(Modifier.fillMaxSize(), color = Night, content = content) }
}

enum class Symbol(val path: String, val filled: Boolean = false) {
    Move("M20 9V7H11L9 4H3Q2 4 2 5V18Q2 20 4 20H11M10 14H22M18 10L22 14L18 18"),
    Delete("M4 6H20M9 6V3H15V6M6 6L7 20Q7 21 8 21H16Q17 21 17 20L18 6M10 10V17M14 10V17"),
    Resume("M4 9A9 9 0 1 1 4 16M4 4V9H9M10 8.5L15.5 12L10 15.5Z"),
    Sun("M16 12A4 4 0 1 1 8 12A4 4 0 1 1 16 12M12 2V4M12 20V22M2 12H4M20 12H22M5 5L6.4 6.4M17.6 17.6L19 19M5 19L6.4 17.6M17.6 6.4L19 5"),
    Privacy("M3 3L21 21M9 5.5Q16 3 22 12Q21 14 18 16M6 7Q3 9 2 12Q8 21 16 18M9 10A3.5 3.5 0 0 0 14 15"),
    More("M5 10a2 2 0 1 0 0 4a2 2 0 1 0 0 -4M12 10a2 2 0 1 0 0 4a2 2 0 1 0 0 -4M19 10a2 2 0 1 0 0 4a2 2 0 1 0 0 -4",true),
    Search("M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10M15 15L21 21"),
    Lock("M5 10H19V21H5ZM8 10V7A4 4 0 0 1 16 7V10M12 14V17"),
    Unlock("M5 10H19V21H5ZM8 10V7A4 4 0 0 1 16 7M12 14V17"),
    Rotate("M9 3L21 15L15 21L3 9ZM15 3Q21 3 21 9M18 7L21 9L23 6M9 21Q3 21 3 15M1 18L3 15L6 17"),
    SkipBack("M12 1.5L8 5L12 8M8 5H13A8.5 8.5 0 1 1 4 11"),
    SkipAhead("M12 1.5L16 5L12 8M16 5H11A8.5 8.5 0 1 0 20 11"),
    Fit("M3 6H21V18H3ZM7 10V14M17 10V14"),
    Crop("M3 6H21V18H3ZM7 12H17M10 9L7 12L10 15M14 9L17 12L14 15"),
    Stretch("M3 5H21V19H3ZM7 10L7 8H10M14 16H17V14M7 8L17 16"),
    Folder("M3 5Q3 4 4 4H9L12 7H20Q21 7 21 8V18Q21 20 19 20H5Q3 20 3 18ZM4 9H20"),
    Arrow("M14 5L7 12L14 19"),
    Sort("M3 6H15M3 12H12M3 18H9M18 5V19M14 15L18 19L22 15"),
    Refresh("M20 5V10H15M20 10A8 8 0 1 0 19 16"),
    Film("M3 5H21V19H3ZM10 9L15 12L10 15Z"),
    Add("M12 4V20M4 12H20"),
    Tune("M3 6H8M12 6H21M3 12H14M18 12H21M3 18H6M10 18H21M8 4V8M16 10V14M8 16V20"),
    List("M3 5H21M3 11H14M3 17H11M17 13L22 16.5L17 20Z"),
    Time("M21 12A9 9 0 1 1 12 3A9 9 0 0 1 21 12M12 7V12L15.5 14.5"),
    Back("M5 5H7.5V19H5ZM19 5V19L8 12Z",true),
    Next("M19 5H16.5V19H19ZM5 5V19L16 12Z",true),
    Play("M6 4Q6 2 8 3L21 11Q22.5 12 21 13L8 21Q6 22 6 20Z", true),
    Pause("M5 4H10V20H5ZM14 4H19V20H14Z", true),
    Rewind("M9 3L5 7L9 11M5 7H14A6 6 0 0 1 14 19H9"),
    Forward("M15 3L19 7L15 11M19 7H10A6 6 0 0 0 10 19H15"),
    Expand("M4 9V4H9M15 4H20V9M20 15V20H15M9 20H4V15"),
    Close("M5 5L19 19M19 5L5 19"),
    Moon("M12 3A9 9 0 1 0 21 12A7.5 7.5 0 0 1 12 3Z",true),
    Check("M4 12L10 18L21 6"),
    Audio("M3 14V12A9 9 0 0 1 21 12V14M3 13H7V20H5Q3 20 3 18ZM21 13H17V20H19Q21 20 21 18Z")
}

@Composable
fun Glyph(icon: Symbol, description: String? = null, color: Color = LocalContentColor.current, size: Int = 24) {
    val path = remember(icon) { PathParser().parsePathString(icon.path).toPath() }
    Canvas(Modifier.size(size.dp), contentDescription = description.orEmpty()) {
        scale(this.size.width / 24, pivot = Offset.Zero) {
            drawPath(path, color, style = if (icon.filled) Fill else Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
fun Landscape(modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val moon = Offset(w*.66f, h*.33f)
        val radius = min(w,h)*.103f
        val random = Random(26)
        drawRect(Brush.verticalGradient(listOf(Color(0xFF162039), Color(0xFF435878), Color(0xFFB4ABC1), Color(0xFF345164)), endY=h*.85f))
        repeat(86) {
            val p = Offset(random.nextFloat()*w, random.nextFloat()*h*.55f)
            drawCircle(Color.White.copy(alpha=random.nextFloat()*.6f+.18f), random.nextFloat()*w*.0021f+w*.0007f,p)
        }
        drawCircle(Brush.radialGradient(listOf(Color(0x80FFEDCC), Color.Transparent),moon,radius*3.4f),radius*3.4f,moon)
        drawCircle(Color(0xFFFFF1D8),radius,moon)
        for (layer in 0..3) {
            val path = Path().apply {
                moveTo(0f,h)
                for (i in 0..200) {
                    val x = i/200f
                    val ridge = sin(x*12+layer*3)*.035f + sin(x*32+layer*1.8f)*.015f
                    val height = .54f + layer*.049f - abs(x-.61f)*.29f + ridge + random.nextFloat()*.012f
                    lineTo(x*w,height*h)
                }
                lineTo(w,h)
                close()
            }
            drawPath(path,listOf(0xFF62718B,0xFF445675,0xFF2A405B,0xFF1D334A)[layer].let { Color(it) })
        }
        val lake = h*.68f
        drawRect(Brush.verticalGradient(listOf(Color(0xFF748F9E),Color(0xFF253C56),Color(0xFF111E32)),startY=lake),Offset(0f,lake),androidx.compose.ui.geometry.Size(w,h-lake))
        repeat(220) {
            val y = random.nextFloat()
            val x = moon.x + (random.nextFloat()-.5f)*radius*(1.5f+y*2)
            val length = (random.nextFloat()+.1f)*radius*.7f
            drawLine(Color(0xFFFFE1AC).copy(alpha=(1-y)*.42f), Offset(x-length*.5f,lake+y*(h-lake)),Offset(x+length*.5f,lake+y*(h-lake)),h*.003f)
        }
        for (side in listOf(0,1)) {
            val near = Color(0xFF101E30)
            val width = if (side == 0) .47f else .26f
            val shore = Path().apply { moveTo(if (side==0) 0f else w,h) }
            for (i in 0..58) {
                val f = i / 58f
                val x = if (side==0) w*width*f else w*(1-width*f)
                val base = h*(.91f-.18f*f+.014f*sin(10*f))
                val top = base - h*(1-f)*(.14f+.20f*random.nextFloat())
                shore.lineTo(x,base-h*(1-f)*.1f)
                drawLine(near,Offset(x,top),Offset(x,base),w*.003f)
                for (j in 1..6) {
                    val r = (base-top)*.027f*j
                    val y = top+(base-top)*j/6
                    drawPath(Path().apply {
                        moveTo(x, y-(base-top)*.35f)
                        lineTo(x-r,y)
                        lineTo(x+r,y)
                        close()
                    },near)
                }
            }
            shore.lineTo(if (side==0) 0f else w,h)
            shore.close()
            drawPath(shore,near)
        }
    }
}

@Composable
fun Loading() = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }

@Composable
fun ConnectionFailure(retry: () -> Unit) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Button(onClick = retry) { Text("重新连接播放服务") }
}
