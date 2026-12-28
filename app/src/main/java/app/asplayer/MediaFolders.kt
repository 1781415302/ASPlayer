package app.asplayer

import android.Manifest.permission
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.icu.text.Collator
import android.icu.text.RuleBasedCollator
import android.icu.util.ULocale
import android.os.Build
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

fun storagePermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(permission.READ_MEDIA_AUDIO, permission.READ_MEDIA_VIDEO,
        permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(permission.READ_MEDIA_AUDIO, permission.READ_MEDIA_VIDEO)
    else -> arrayOf(permission.READ_EXTERNAL_STORAGE)
}

data class MediaAccess(val audio: Boolean, val video: Boolean, val partial: Boolean) {
    val any get() = audio || video
    val full get() = audio && video && !partial
}

fun Context.mediaAccess(): MediaAccess {
    fun granted(name: String) = checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED
    if (Build.VERSION.SDK_INT < 33) {
        val all = granted(permission.READ_EXTERNAL_STORAGE)
        return MediaAccess(all, all, false)
    }
    val video = granted(permission.READ_MEDIA_VIDEO)
    val partial = !video && Build.VERSION.SDK_INT >= 34 && granted(permission.READ_MEDIA_VISUAL_USER_SELECTED)
    return MediaAccess(granted(permission.READ_MEDIA_AUDIO), video || partial, partial)
}

data class LocalFile(
    val id: String,
    val name: String,
    val modified: Long,
    val bytes: Long,
    val video: Boolean,
    val duration: Long,
    val parent: String = "",
    val document: Boolean = false
)

class MediaFolder(val path: String) {
    val name = when (path) {
        "" -> "文件夹"
        "external_primary" -> "内部存储"
        else -> path.substringAfterLast('/')
    }
    val location = path.replaceFirst(Regex("^external_primary(?=/|$)"), "内部存储")
    val children = mutableListOf<MediaFolder>()
    val files = mutableListOf<LocalFile>()
    var count = 0
    var modified = 0L
    var bytes = 0L

    fun include(file: LocalFile) {
        count++
        modified = maxOf(modified, file.modified)
        bytes += file.bytes
    }
}

class MediaLibrary {
    val videos = mutableMapOf("" to MediaFolder(""))
    val audio = mutableMapOf("" to MediaFolder(""))
    private val locations = hashSetOf<Pair<String,String>>()
    var incomplete = false
    var addedByFolder = 0
    var scannedTrees = 0

    fun find(id: String): LocalFile? = sequenceOf(videos,audio)
        .flatMap { it.values.asSequence() }
        .flatMap { it.files.asSequence() }
        .firstOrNull { it.id == id }

    // Only folders containing files appear on the home screen, regardless of depth.
    fun add(path: String, file: LocalFile) {
        if (!locations.add(path to file.name)) return
        if (file.document) addedByFolder++
        val category = if (file.video) videos else audio
        val root = category.getValue("")
        val folder = category.getOrPut(path) { MediaFolder(path).also { root.children.add(it) } }
        folder.files.add(file)
        folder.include(file)
        root.include(file)
    }
}

suspend fun Context.mediaFolders(access: MediaAccess): MediaLibrary {
    val library = MediaLibrary()
    for (video in listOf(false,true)) {
        if ((video && !access.video) || (!video && !access.audio)) continue
        try {
            readMediaCollection(library,video)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { library.incomplete=true }
    }
    readScanDirectories(library)
    return library
}

@Suppress("DEPRECATION")
private suspend fun Context.readMediaCollection(library: MediaLibrary,video: Boolean) {
    val modern = Build.VERSION.SDK_INT >= 29
    val legacyRoot = Regex("^/storage/emulated/[0-9]+")
    val columns = arrayOf(MediaColumns._ID, MediaColumns.DISPLAY_NAME, MediaColumns.DATE_MODIFIED, MediaColumns.SIZE) +
        if (modern) arrayOf(MediaColumns.RELATIVE_PATH, MediaColumns.VOLUME_NAME, "duration") else arrayOf(MediaColumns.DATA, "duration")
    val job = currentCoroutineContext()
    val uri = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val cursor = contentResolver.query(uri, columns, null, null, null)
        ?: throw java.io.IOException("无法读取媒体库")
    cursor.use {
        while (it.moveToNext()) {
            job.ensureActive()
            val name = it.getString(1) ?: continue
            val collection = if (Build.VERSION.SDK_INT >= 29) {
                val volume = it.getString(5) ?: "external_primary"
                if (video) MediaStore.Video.Media.getContentUri(volume) else MediaStore.Audio.Media.getContentUri(volume)
            } else uri
            val path = if (modern) {
                val volume = it.getString(5) ?: "external_primary"
                volume + "/" + it.getString(4).orEmpty()
            } else {
                val parent = it.getString(4)?.substringBeforeLast('/') ?: continue
                parent.replaceFirst(legacyRoot, "external_primary")
                    .removePrefix("/storage/").trimStart('/')
            }
            val folder = path.trim('/').ifEmpty { "external_primary" }
            val file = LocalFile(ContentUris.withAppendedId(collection, it.getLong(0)).toString(),
                name, it.getLong(2)*1000L, it.getLong(3).coerceAtLeast(0), video, it.getLong(columns.lastIndex),folder)
            library.add(folder, file)
        }
    }
}

enum class Order(val label: String, val descending: Boolean) {
    NAME("文件名 · 正序", false), NAME_DESC("文件名 · 倒序", true),
    NEW("修改日期 · 最新在前", true), OLD("修改日期 · 最早在前", false),
    LARGE("文件大小 · 从大到小", true), SMALL("文件大小 · 从小到大", false)
}

data class Listing(val folders: List<MediaFolder>, val files: List<LocalFile>)

fun MediaFolder.sorted(order: Order, flatten: Boolean = false): Listing {
    val words = Collator.getInstance(ULocale("zh_Hans_CN@collation=pinyin")) as RuleBasedCollator
    words.numericCollation = true
    words.strength = Collator.SECONDARY
    fun <T> byField(name: (T) -> String, modified: (T) -> Long, size: (T) -> Long): Comparator<T> {
        val names = Comparator<T> { a, b -> words.compare(name(a), name(b)) }.thenBy(name)
        val cmp = when (order) {
            Order.NAME, Order.NAME_DESC -> names
            Order.NEW, Order.OLD -> compareBy(modified)
            Order.LARGE, Order.SMALL -> compareBy(size)
        }
        return (if (order.descending) cmp.reversed() else cmp).then(names)
    }
    val source = if (flatten) children.flatMap { it.files } else files
    return Listing(
        if (flatten) emptyList() else children.sortedWith(byField<MediaFolder>({ it.name }, { it.modified }, { it.bytes }).thenBy { it.path }),
        source.sortedWith(byField<LocalFile>({ it.name }, { it.modified }, { it.bytes }).thenBy { it.id })
    )
}

fun LocalFile.asItem() = track(id.toUri(), name)

// Reuse the live queue when possible. A completed last item restarts itself,
// rather than restarting the entire playlist at index zero.
internal fun Player.resumeLast(id: String, library: MediaLibrary?): Boolean {
    val same = currentMediaItem?.mediaId == id
    val target = if (same) currentMediaItemIndex else (0 until mediaItemCount)
        .firstOrNull { getMediaItemAt(it).mediaId == id }
    if (target == null) {
        val file = library?.find(id) ?: return false
        val next = mediaItemCount
        addMediaItem(file.asItem())
        seekTo(next,resumeTime(Playback.position(id),file.duration,false))
    } else if (!same || playbackState == Player.STATE_ENDED || currentPosition == 0L) {
        seekTo(target,Playback.position(id))
    }
    if (playbackState == Player.STATE_IDLE) prepare()
    play()
    return true
}
fun resumeTime(position: Long, duration: Long, ended: Boolean): Long =
    if (ended || position <= 0 || (duration > 0 && position >= duration)) 0 else position

fun Player.playFolder(files: List<LocalFile>, start: Int) {
    val selected = files[start]
    val same = currentMediaItem?.mediaId == selected.id
    // Replacing the entire queue reports REMOVE rather than a normal track change.
    if (!same && isPlaying) {
        currentMediaItem?.mediaId?.let { id ->
            val record = Playback.history[id]
            val position = currentPosition
            Playback.history.set(id, if (nearEnd(position,duration)) record.edit(WatchEdit.FINISH)
                else record.copy(position=resumeTime(position,duration,false)))
        }
    }
    val time = if (same && playerError == null && currentPosition > 0) resumeTime(currentPosition,duration,playbackState == Player.STATE_ENDED)
        else resumeTime(Playback.position(selected.id),selected.duration,false)
    repeatMode = Player.REPEAT_MODE_OFF
    shuffleModeEnabled = false
    if (same && (time == 0L || currentPosition>0) && playbackState != Player.STATE_ENDED && currentMediaItemIndex == start &&
        files.size == mediaItemCount && files.indices.all { getMediaItemAt(it).mediaId == files[it].id }) {
        if (playbackState == Player.STATE_IDLE) prepare()
        play()
        return
    }
    setMediaItems(files.map { it.asItem() }, start, time)
    prepare()
    play()
}

// Only update an intact queue from this directory. Keep the active MediaItem
// in place so sorting doesn't flush its decoder, DSP or playback position.
fun Player.reorderFolder(files: List<LocalFile>, queue: List<MediaItem>) {
    if (files.size != queue.size || files.size < 2) return
    val ids = files.map { it.id }.toHashSet()
    if (queue.any { !ids.remove(it.mediaId) }) return
    val old = currentMediaItemIndex
    val next = files.indexOfFirst { it.id == currentMediaItem?.mediaId }
    if (next < 0 || old !in queue.indices) return
    val items = files.map { it.asItem() }
    replaceMediaItems(old+1, queue.size, items.subList(next+1, items.size))
    replaceMediaItems(0, old, items.subList(0, next))
}
