package app.asplayer

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

private const val repo = "1781415302/ASPlayer"
private const val releases = "https://github.com/$repo/releases"
private data class Update(val tag: String, val notes: String, val url: String, val size: Long, val digest: String)

private fun <T> request(url: String, read: (HttpsURLConnection) -> T): T {
    val connection = URL(url).openConnection() as HttpsURLConnection
    try {
        connection.setRequestProperty("User-Agent", "ASPlayer/" + BuildConfig.VERSION_NAME)
        connection.connectTimeout = 12000
        connection.readTimeout = 25000
        connection.instanceFollowRedirects = true
        if (connection.responseCode != 200) throw IOException("GitHub HTTP ${connection.responseCode}")
        return read(connection)
    } finally {
        connection.disconnect()
    }
}

private fun checkReleases(): Update? {
    val current = requireNotNull(ReleaseVersion.parse(BuildConfig.VERSION_NAME))
    val json = request("https://api.github.com/repos/$repo/releases?per_page=30") {
        JSONArray(it.inputStream.bufferedReader().use { reader -> reader.readText() })
    }
    val candidates = (0 until json.length()).mapNotNull { i ->
        val release = json.getJSONObject(i)
        if (release.optBoolean("draft")) return@mapNotNull null
        val tag = release.getString("tag_name")
        val version = ReleaseVersion.parse(tag) ?: return@mapNotNull null
        if (version <= current) return@mapNotNull null
        version to release
    }
    val latest = candidates.maxByOrNull { it.first }?.second ?: return null
    val tag = latest.getString("tag_name")
    val name = "ASPlayer-${tag.removePrefix("v")}.apk"
    val assets = latest.getJSONArray("assets")
    val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
        .firstOrNull { it.optString("name") == name && it.optString("state") == "uploaded" }
        ?: throw IOException("新版还没有可用的安装包")
    val url = apk.getString("browser_download_url")
    val digest = apk.optString("digest").removePrefix("sha256:")
    val size = apk.getLong("size")
    require(url == "$releases/download/$tag/$name" && size in 1L..268435456L && digest.matches(Regex("[a-f0-9]{64}")))
    val summary = latest.optString("body").substringBefore("## 安装")
        .replace("**","").replace("## ","").trim().take(380)
    return Update(tag, summary, url, size, digest)
}

@Suppress("DEPRECATION")
private fun Context.checkPackage(file: File, tag: String) {
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val installed = packageManager.getPackageInfo(packageName,flags)
    val archive = requireNotNull(packageManager.getPackageArchiveInfo(file.absolutePath, flags))
    require(archive.packageName == packageName && archive.versionName == tag.removePrefix("v"))
    require(PackageInfoCompat.getLongVersionCode(archive) > PackageInfoCompat.getLongVersionCode(installed))
    val old = if (Build.VERSION.SDK_INT >= 28) installed.signingInfo?.apkContentsSigners else installed.signatures
    val new = if (Build.VERSION.SDK_INT >= 28) archive.signingInfo?.apkContentsSigners else archive.signatures
    require(!old.isNullOrEmpty() && old.toSet() == new?.toSet())
}

private suspend fun Context.download(update: Update, report: (Int) -> Unit): File {
    val dir = File(cacheDir, "updates").apply { mkdirs() }
    val temp = File.createTempFile("download-", ".apk", dir)
    val job = currentCoroutineContext()
    try {
        val hash = MessageDigest.getInstance("SHA-256")
        var total = 0L
        request(update.url) { connection ->
            connection.inputStream.use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        job.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        require(total <= update.size)
                        output.write(buffer,0,n)
                        hash.update(buffer,0,n)
                        report((100*total/update.size).toInt())
                    }
                }
            }
        }
        require(total == update.size && hash.digest().joinToString("") { "%02x".format(it) } == update.digest)
        checkPackage(temp,update.tag)
        val target = File(dir,"ASPlayer.apk")
        if (!temp.renameTo(target)) throw IOException("保存失败")
        return target
    } finally {
        temp.delete()
    }
}

@Composable
fun AppSettings(close: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("player",Context.MODE_PRIVATE) }
    val background by Playback.background.collectAsStateWithLifecycle()
    val hold by Playback.holdSpeed.collectAsStateWithLifecycle()
    val autoRotate by Playback.autoRotate.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var update by remember { mutableStateOf<Update?>(null) }
    var apk by remember { mutableStateOf<File?>(null) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(-1) }
    fun install() {
        val file = apk ?: return
        if (!context.packageManager.canRequestPackageInstalls()) {
            message = "允许安装后，请再点一次安装。"
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(context, context.packageName+".updates",file)
            context.startActivity(Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri,"application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.onFailure { message = "无法打开系统安装器，请从发布页下载。" }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { install() }
    fun perform(block: suspend () -> Unit) {
        busy = true
        message = ""
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: IllegalArgumentException) { message="安装包信息或签名校验失败，已停止更新。" }
            catch (_: Exception) { message="无法获取更新，请检查网络能否访问 GitHub，或打开发布页。" }
            finally { busy=false; progress=-1 }
        }
    }
    AlertDialog(onDismissRequest=close,title={ Text("播放设置") },text={
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("后台播放",Modifier.weight(1f),color=MaterialTheme.colorScheme.onSurface)
                Switch(background,onCheckedChange={
                    Playback.background.value=it
                    prefs.edit { putBoolean("background",it) }
                })
            }
            Text("关闭后，切换应用、锁屏或退出应用会暂停播放。",style=MaterialTheme.typography.bodySmall)
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("按视频方向全屏",Modifier.weight(1f),color=MaterialTheme.colorScheme.onSurface)
                Switch(autoRotate,onCheckedChange={
                    Playback.autoRotate.value=it
                    prefs.edit { putBoolean("autoRotate",it) }
                })
            }
            Spacer(Modifier.height(18.dp))
            Text("长按临时倍速",color=MaterialTheme.colorScheme.onSurface)
            val speeds = listOf(1.5f,2f,2.5f,3f)
            Options(listOf("1.5×","2×","2.5×","3×"),speeds.indexOf(hold)) {
                Playback.holdSpeed.value=speeds[it]
                prefs.edit { putFloat("holdSpeed",speeds[it]) }
            }
            Text("视频双击暂停或继续，横滑定位，左侧上下调亮度，右侧上下调音量。",style=MaterialTheme.typography.bodySmall)
            HorizontalDivider(Modifier.padding(vertical=16.dp))
            Text("ASPlayer  ${BuildConfig.VERSION_NAME}",color=Mint)
            val next = update
            if (next != null) {
                Text("发现新版 ${next.tag}",Modifier.padding(top=8.dp))
            } else Text("手动检查 GitHub 更新，包含测试版。",style=MaterialTheme.typography.bodySmall)
            if (message.isNotBlank()) Text(message,Modifier.padding(vertical=6.dp))
            if (busy) {
                if (progress<0) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical=12.dp))
                else Text("正在下载并校验  $progress%")
            }
            Button(onClick={
                when {
                    apk != null -> if (context.packageManager.canRequestPackageInstalls()) install() else {
                        message = "请允许 ASPlayer 安装更新，返回后由系统确认安装。"
                        runCatching { permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            "package:${context.packageName}".toUri())) }.onFailure { message="请在系统设置中允许安装。" }
                    }
                    next == null -> perform {
                        update = withContext(Dispatchers.IO) { checkReleases() }
                        if (update == null) message="已是最新版本"
                    }
                    else -> perform {
                        progress = 0
                        apk = withContext(Dispatchers.IO) { context.download(next) { progress=it } }
                        message = "版本、文件完整性和签名已验证"
                    }
                }
            }, enabled=!busy,modifier=Modifier.padding(top=8.dp)) {
                Text(when { apk != null -> "安装更新"; next != null -> "下载更新"; else -> "检查更新" })
            }
            if (next != null) Text(next.notes,Modifier.padding(top=8.dp),style=MaterialTheme.typography.bodySmall)
        }
    },confirmButton={ TextButton(close) { Text(if (busy) "取消" else "完成") } },
        dismissButton={ TextButton({
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW,releases.toUri())) }
                .onFailure { message="无法打开浏览器" }
        }) { Text("发布页") } })
}
