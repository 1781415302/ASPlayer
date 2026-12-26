package app.asplayer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val images = object : LruCache<String,Bitmap>(20*1024*1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
}
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private val decoder = Dispatchers.IO.limitedParallelism(2)
private val durations = LruCache<String,Long>(512)

// Document providers generally omit duration. Read it only for visible rows,
// instead of opening every file while enumerating a directory.
@Composable
fun withDuration(file: LocalFile): LocalFile {
    if (!file.document || file.duration>0) return file
    val context = LocalContext.current.applicationContext
    val id = "${file.id}/${file.bytes}/${file.modified}"
    val duration by key(id) {
        produceState(durations.get(id)) {
            if (value == null) value = withContext(decoder) {
                val reader = MediaMetadataRetriever()
                try {
                    reader.setDataSource(context,file.id.toUri())
                    reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                        ?.also { durations.put(id,it) }
                } catch (_: Exception) { null }
                finally { runCatching { reader.release() } }
            }
        }
    }
    return duration?.let { file.copy(duration=it) } ?: file
}

private fun Context.readArt(id: String, video: Boolean, edge: Int): Bitmap? {
    val uri = id.toUri()
    if (video && Build.VERSION.SDK_INT >= 29) {
        try { return contentResolver.loadThumbnail(uri,Size(edge,edge),null) }
        catch (_: Exception) { /* Some providers expose only the video stream. */ }
    }
    val reader = MediaMetadataRetriever()
    try {
        reader.setDataSource(this,uri)
        if (video) {
            val w = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: edge
            val h = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: edge
            val scale = edge.toFloat()/maxOf(w,h,1)
            return if (Build.VERSION.SDK_INT>=27) reader.getScaledFrameAtTime(-1,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,(scale*w).toInt().coerceAtLeast(1),(scale*h).toInt().coerceAtLeast(1))
            else reader.frameAtTime?.let { Bitmap.createScaledBitmap(it,(scale*w).toInt().coerceAtLeast(1),(scale*h).toInt().coerceAtLeast(1),true) }
        }
        val bytes = reader.embeddedPicture ?: return null
        val options = BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
        val longest = maxOf(options.outWidth,options.outHeight)
        options.inJustDecodeBounds=false
        options.inSampleSize=1
        while (longest / options.inSampleSize > edge*2) options.inSampleSize *= 2
        return BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
    } finally { reader.release() }
}

@Composable
private fun artwork(id: String?, video: Boolean, edge: Int, modified: Long): Bitmap? {
    val context = LocalContext.current.applicationContext
    val key = "$id/$edge/$modified/$video"
    return key(key) {
        val bitmap by produceState<Bitmap?>(images.get(key)) {
            if (id != null && value == null) {
                value = withContext(decoder) {
                    try { context.readArt(id,video,edge)?.also { images.put(key,it) } }
                    catch (_: Exception) { null }
                }
            }
        }
        bitmap
    }
}

@Composable
fun AudioArt(id: String?) {
    val image = artwork(id,false,768,0)
    if (image == null) Landscape(Modifier.fillMaxSize())
    else Image(image.asImageBitmap(),"专辑封面",Modifier.fillMaxSize().background(Panel),contentScale=ContentScale.Fit)
}

@Composable
fun Cover(file: LocalFile) {
    val image = artwork(file.id,file.video,256,file.modified)
    Box(Modifier.size(if (file.video) 92.dp else 58.dp,58.dp).clip(RoundedCornerShape(10.dp)).background(Panel),
        contentAlignment=Alignment.Center) {
        if (image != null) Image(image.asImageBitmap(),if (file.video) "视频缩略图" else "专辑封面",
            Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        else Glyph(if (file.video) Symbol.Film else Symbol.Audio,color=Muted)
        if (file.video && file.duration>0) Text(clock(file.duration),color=Color.White,fontSize=10.sp,lineHeight=14.sp,
            modifier=Modifier.align(Alignment.BottomEnd).padding(3.dp).background(Color(0xAB000000),
                RoundedCornerShape(4.dp)).padding(horizontal=4.dp))
    }
}
