package app.asplayer

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlin.math.roundToInt

@Composable
private fun Heading(text: String) = Text(text, fontSize=21.sp,fontWeight=FontWeight.SemiBold)

@Composable
fun Options(labels: List<String>, active: Int, select: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical=8.dp), horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        labels.forEachIndexed { i,label ->
            Surface(onClick={ select(i) },modifier=Modifier.weight(1f),shape=RoundedCornerShape(14.dp),
                color=if (active==i) Mint else Color(0xFF273144), contentColor=if (active==i) Night else Color.White) {
                Box(Modifier.heightIn(min=46.dp),contentAlignment=Alignment.Center) {
                    Text(label,fontSize=14.sp, fontWeight=FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun Setting(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(top=14.dp), horizontalArrangement=Arrangement.SpaceBetween) {
        Text(label,fontWeight=FontWeight.Medium)
        Text(value,color=Mint,fontSize=14.sp)
    }
}

@Composable
fun SoundControls(sound: Sound, playing: Boolean) {
    val progress by Mixer.sampleProgress.collectAsStateWithLifecycle()
    val sampling by Mixer.sampling.collectAsStateWithLifecycle()
    var confirmRaw by remember { mutableStateOf(false) }
    fun update(next: Sound) {
        if (next.mode == 0 || next.noise == 0 || next.bass != sound.bass || next.hum != sound.hum) {
            Mixer.clearSample()
        }
        Mixer.sound.value = next
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=22.dp).padding(bottom=26.dp)) {
        Heading("音效")
        Setting("响度均衡", if (sound.mode==0) "已旁路" else "双耳联动")
        Options(profiles,sound.mode) {
            if (it == 0 && sound.mode != 0) confirmRaw = true else update(sound.copy(mode=it))
        }
        if (confirmRaw) AlertDialog(
            onDismissRequest={ confirmRaw = false },
            title={ Text("切换到原声？") },
            text={ Text("原声会关闭峰值保护，声音可能突然变大。请先调低耳机音量。") },
            confirmButton={ TextButton({ confirmRaw = false; update(sound.copy(mode=0)) }) { Text("切换原声") } },
            dismissButton={ TextButton({ confirmRaw = false }) { Text("取消") } }
        )
        if (sound.mode==0) {
            Text("均衡、降噪和峰值保护已关闭。", color=Muted)
            return@Column
        }
        Setting("峰值上限", "${sound.ceiling} dBFS")
        Slider(sound.ceiling.toFloat(), { update(sound.copy(ceiling=it.roundToInt())) }, valueRange=-18f..-3f, steps=14)
        Text("数值越低，突响越轻。实际耳机音量还取决于系统设置。",color=Muted,fontSize=13.sp)
        Setting("底噪抑制", if (sound.noise==0) "关闭" else "最多 ${sound.noise} dB")
        Slider(sound.noise.toFloat(),{ update(sound.copy(noise=it.roundToInt())) },valueRange=0f..18f,steps=17)
        if (sound.noise > 0) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text(when { progress==100 -> "已应用噪声样本"
                    sampling -> "采样中  $progress%"
                    else -> "自适应估计" },color=Mint,fontSize=14.sp)
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick={
                    if (sampling) Mixer.clearSample() else Mixer.sampling.value = true
                },enabled=playing || sampling) {
                    Text(if (sampling) "恢复自动" else "采集 3 秒底噪")
                }
            }
            Text("在只有底噪的片段播放时采样。跳转、切歌或更换滤波器后恢复自动。",color=Muted,fontSize=13.sp)
        }
        Setting("电流声消除","基频与谐波")
        val hum = listOf(0,-1,50,60)
        Options(listOf("关闭","自动","50 Hz","60 Hz"),hum.indexOf(sound.hum)) { update(sound.copy(hum=hum[it])) }
        Setting("低频过滤","高通")
        val bass = listOf(0,20,35,60)
        Options(listOf("关闭","20 Hz","35 Hz","60 Hz"),bass.indexOf(sound.bass)) { update(sound.copy(bass=bass[it])) }
        TextButton({ update(Sound()) },Modifier.align(Alignment.CenterHorizontally)) { Text("恢复默认音效") }
    }
}

@Composable
fun SkipFinishedSwitch() {
    val history = Playback.history
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text("顺序连播跳过已看完 / 已听完",Modifier.weight(1f),color=MaterialTheme.colorScheme.onSurface)
        Switch(history.skipFinished,onCheckedChange=history::skip)
    }
}

@Composable
fun Queue(player: Player, files: List<MediaItem>, index: Int, repeat: Int, dismiss: () -> Unit, add: () -> Unit) {
    var clearing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal=20.dp).padding(bottom=24.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Heading("播放队列")
            Spacer(Modifier.weight(1f))
            if (files.isNotEmpty()) TextButton({ clearing=true }) { Text("清空",color=Muted) }
            TextButton(add) { Text("添加文件") }
        }
        Options(listOf("顺序播放","单曲循环","列表循环"),repeat) { player.repeatMode=it }
        if (repeat == Player.REPEAT_MODE_OFF) SkipFinishedSwitch()
        if (files.isEmpty()) Text("队列为空",Modifier.padding(vertical=24.dp),color=Muted)
        LazyColumn(Modifier.heightIn(max=440.dp),state=rememberLazyListState(index.coerceAtLeast(0))) {
            itemsIndexed(files) { i,file ->
                Row(Modifier.fillMaxWidth().clickable { player.startAt(i,resume=true); dismiss() }.padding(vertical=5.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Text("${i+1}",Modifier.width(36.dp),color=if (i==index) Mint else Muted)
                    Text(file.mediaMetadata.title?.toString().orEmpty(), Modifier.weight(1f),
                        maxLines=2,overflow=TextOverflow.Ellipsis,color=if(i==index) Mint else Color.White)
                    if (Playback.history[file.mediaId].finished) Glyph(Symbol.Check,"已完成",Mint,17)
                    IconButton({ player.removeMediaItem(i) }) { Glyph(Symbol.Close,"移出队列",Muted,19) }
                }
            }
        }
    }
    if (clearing) AlertDialog(onDismissRequest={ clearing=false },title={ Text("清空播放队列？") },
        text={ Text("将停止播放，保留原始文件。") },
        confirmButton={ TextButton({ player.pause(); player.clearMediaItems(); clearing=false }) { Text("清空") } },
        dismissButton={ TextButton({ clearing=false }) { Text("取消") } })
}

@Composable
fun Timer(finish: Long, dismiss: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal=22.dp).padding(bottom=24.dp)) {
        Heading("定时停止")
        Spacer(Modifier.height(12.dp))
        Text(if (finish>0) "剩余 ${remaining(finish)}" else "结束前 10 秒渐出", color=Muted)
        listOf(15,30,45,60,90,120).forEach { minutes ->
            Row(Modifier.fillMaxWidth().clickable { Playback.timer(minutes); dismiss() }.padding(vertical=14.dp)) {
                Text("$minutes 分钟")
            }
        }
        if (finish>0) TextButton({ Playback.timer(0); dismiss() }) { Text("取消定时") }
    }
}
