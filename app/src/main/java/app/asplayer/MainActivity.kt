package app.asplayer

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.*
import java.util.concurrent.ExecutionException

class MainActivity : ComponentActivity() {
    companion object {
        const val SHOW_PLAYER = "app.asplayer.SHOW_PLAYER"
    }

    private var browsing by mutableStateOf(true)
    private var folderPath by mutableStateOf("")
    private lateinit var future: ListenableFuture<MediaController>
    private var player by mutableStateOf<MediaController?>(null)
    private var connectionError by mutableStateOf(false)
    private var pending by mutableStateOf(false)
    private var folderResult: ((Uri?) -> Unit)? = null
    private val directoryPicker = registerForActivityResult(LocalDirectory()) { uri ->
        val result = folderResult
        folderResult = null
        result?.invoke(uri)
    }

    fun selectDirectory(initial: Uri?, result: (Uri?) -> Unit) {
        folderResult = result
        try {
            directoryPicker.launch(initial)
        } catch (_: android.content.ActivityNotFoundException) {
            folderResult = null
            result(null)
            Toast.makeText(this,"无法打开系统目录选择器",Toast.LENGTH_LONG).show()
        }
    }

    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        lifecycleScope.launch {
            pending = true
            val entries = withContext(Dispatchers.IO) { uris.mapNotNull(::readItem) }
            pending = false
            if (entries.size < uris.size) Toast.makeText(this@MainActivity, "部分文件无法读取", Toast.LENGTH_LONG).show()
            if (entries.isEmpty()) return@launch
            val p = player ?: run {
                try { withContext(Dispatchers.IO) { future.get() } }
                catch (_: ExecutionException) { return@launch }
            }
            val start = p.mediaItemCount
            val startPlayback = start == 0 || p.playbackState == Player.STATE_ENDED
            p.addMediaItems(entries)
            if (startPlayback) {
                p.seekTo(start, Playback.position(entries.first().mediaId))
                p.prepare()
                p.play()
                browsing = false
            } else {
                Toast.makeText(this@MainActivity, "已添加 ${entries.size} 个文件到队列", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun readItem(uri: Uri): MediaItem? {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Some providers grant access only for the current session.
        }
        return try {
            val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
            track(uri, name ?: uri.lastPathSegment ?: "媒体文件")
        } catch (_: SecurityException) { null }
        catch (_: IllegalArgumentException) { null }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        browsing = intent.action != SHOW_PLAYER
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        future = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java)))
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(controller: MediaController) { connectionError = true }
            }).buildAsync()
        future.addListener({
            if (!future.isCancelled) {
                try { player = future.get() }
                catch (_: ExecutionException) { connectionError = true }
            }
        }, androidx.core.content.ContextCompat.getMainExecutor(this))
        setContent {
            NightTheme {
                val controller = player
                when {
                    connectionError -> ConnectionFailure { recreate() }
                    controller == null -> Loading()
                    else -> PlayerScreen(controller, pending, browsing, { browsing = it }, folderPath, { folderPath = it }) {
                        picker.launch(arrayOf("audio/*", "video/*", "application/ogg", "application/x-matroska"))
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        browsing = intent.action != SHOW_PLAYER
        if (browsing) folderPath = ""
    }

    override fun onStart() {
        super.onStart()
        Playback.foreground.value = true
    }

    override fun onStop() {
        if (!isChangingConfigurations) Playback.foreground.value = false
        super.onStop()
    }

    override fun onDestroy() {
        MediaController.releaseFuture(future)
        super.onDestroy()
    }
}
