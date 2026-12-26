package app.asplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun WatchFilters(video: Boolean, current: WatchFilter, enabled: Boolean, select: (WatchFilter) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top=10.dp),
        horizontalArrangement=Arrangement.spacedBy(3.dp)) {
        WatchFilter.entries.forEach { filter ->
            val active = filter == current
            Surface(onClick={ select(filter) },enabled=enabled,modifier=Modifier.semantics { selected=active },
                color=if (active) Mint.copy(alpha=.14f) else Color.Transparent,
                contentColor=if (active) Mint else Muted,shape=RoundedCornerShape(13.dp)) {
                Text(filter.label(video),Modifier.padding(horizontal=9.dp,vertical=8.dp),fontSize=13.sp)
            }
        }
    }
}

@Composable
fun FolderSummary(done: Int, total: Int, video: Boolean) {
    val complete = total>0 && total==done
    Row(Modifier.padding(top=6.dp),verticalAlignment=Alignment.CenterVertically) {
        if (complete) Glyph(Symbol.Check,color=Mint,size=16)
        Text(when {
            complete -> if (video) "全部看完" else "全部听完"
            video -> "已看 $done / $total"
            else -> "已听 $done / $total"
        },color=if (done>0) Mint else Muted,fontSize=12.sp)
    }
}

@Composable
fun ProgressCover(file: LocalFile, record: WatchRecord) {
    Box {
        Cover(file)
        if (record.position>0 && file.duration>0) {
            val ratio=(record.position.toFloat()/file.duration).coerceIn(0f,1f)
            Box(Modifier.align(Alignment.BottomCenter).width(if (file.video) 80.dp else 48.dp)
                .height(3.dp).background(Color(0x77000000))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(ratio).background(Mint))
            }
        }
    }
}

@Composable
fun ResumeLabel(record: WatchRecord, video: Boolean) {
    if (!record.finished && record.position==0L) return
    Row(verticalAlignment=Alignment.CenterVertically) {
        if (record.finished) {
            Glyph(Symbol.Check,color=Mint,size=15)
            Text(WatchFilter.FINISHED.label(video),color=Mint,fontSize=12.sp)
            Spacer(Modifier.width(6.dp))
        }
        if (record.position>0) {
            Text((if (record.finished) "重播至 " else "上次播放至 ") + clock(record.position),
                color=Mint,fontSize=12.sp)
        }
    }
}
