package app.asplayer

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow

enum class WatchFilter {
    ALL, NEW, STARTED, FINISHED, RECENT;

    fun label(video: Boolean) = when (this) {
        ALL -> "全部"
        NEW -> if (video) "未观看" else "未收听"
        STARTED -> if (video) "观看中" else "收听中"
        FINISHED -> if (video) "已看完" else "已听完"
        RECENT -> "最近播放"
    }

    fun matches(record: WatchRecord) = when (this) {
        ALL -> true
        NEW -> !record.finished && record.position == 0L
        STARTED -> !record.finished && record.position > 0
        FINISHED -> record.finished
        RECENT -> record.lastPlayed > 0
    }
}

enum class WatchEdit { FINISH, RESET, CLEAR_POSITION }

data class WatchRecord(val position: Long = 0, val finished: Boolean = false, val lastPlayed: Long = 0) {
    fun edit(action: WatchEdit) = when (action) {
        WatchEdit.FINISH -> copy(position=0, finished=true)
        WatchEdit.RESET -> WatchRecord()
        WatchEdit.CLEAR_POSITION -> copy(position=0)
    }
}

fun nearEnd(position: Long, duration: Long): Boolean {
    if (duration <= 0 || position <= 0 || position > duration) return false
    val remaining = duration - position
    return remaining < 60_000 && remaining * 50 < duration
}

fun nextUnfinished(index: Int, count: Int, finished: (Int) -> Boolean): Int? =
    (index + 1 until count).firstOrNull { !finished(it) }

fun filteredFiles(
    files: List<LocalFile>, filter: WatchFilter, query: String, lookup: (String) -> WatchRecord
): List<LocalFile> {
    val needle = query.trim()
    val matches = files.filter { file -> file.name.contains(needle,ignoreCase=true) &&
        (filter == WatchFilter.ALL || filter.matches(lookup(file.id))) }
    return if (filter == WatchFilter.RECENT) matches.sortedByDescending { lookup(it.id).lastPlayed } else matches
}

// The original position keys are retained so upgrading never guesses completion from a missing seek point.
class WatchHistory(private val prefs: SharedPreferences) {
    private val records = mutableStateMapOf<String,WatchRecord>()
    val latestId by derivedStateOf { latestPlayed(records) }
    val completionChanges = MutableStateFlow(0)
    var skipFinished by mutableStateOf(prefs.getBoolean("skipFinished",false))
        private set

    init {
        val saved = prefs.all
        val ids = saved.keys.filter { it != "skipFinished" }.mapTo(mutableSetOf()) {
            it.removePrefix("done:").removePrefix("last:")
        }
        for (id in ids) {
            records[id] = WatchRecord(saved[id] as? Long ?: 0L, saved["done:$id"] == true, saved["last:$id"] as? Long ?: 0L)
        }
    }

    operator fun get(id: String) = records[id] ?: WatchRecord()

    fun skip(enabled: Boolean) {
        skipFinished = enabled
        prefs.edit { putBoolean("skipFinished",enabled) }
        completionChanges.value++
    }

    fun edit(ids: Collection<String>, action: WatchEdit) = update(ids) { it.edit(action) }

    fun set(id: String, record: WatchRecord) = update(listOf(id)) { record }

    private fun update(ids: Collection<String>, change: (WatchRecord) -> WatchRecord) {
        var statusChanged = false
        prefs.edit {
            for (id in ids) {
                val previous = get(id)
                val next = change(previous)
                if (previous == next) continue
                if (next == WatchRecord()) records.remove(id) else records[id] = next
                if (next.position > 0) putLong(id,next.position) else remove(id)
                if (next.finished) putBoolean("done:$id",true) else remove("done:$id")
                if (next.lastPlayed > 0) putLong("last:$id",next.lastPlayed) else remove("last:$id")
                if (next.finished != previous.finished) statusChanged = true
            }
        }
        if (statusChanged) completionChanges.value++
    }
}

internal fun latestPlayed(records: Map<String,WatchRecord>): String? =
    records.maxByOrNull { it.value.lastPlayed }?.takeIf { it.value.lastPlayed > 0 }?.key
