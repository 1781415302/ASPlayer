package app.asplayer

import org.junit.Assert.*
import org.junit.Test

class PlayerShortcutsTest {
    @Test fun lastPlaybackUsesRealRecencyRatherThanQueueOrderOrManualMarks() {
        val folder = MediaFolder("Night")
        for (id in listOf("a","b","c","d")) folder.files.add(LocalFile(id,"$id.mp4",0,0,true,60000))
        val records = linkedMapOf(
            "a" to WatchRecord(position=450),
            "b" to WatchRecord(finished=true)
        )
        fun latest() = folder.lastPlayed { records[it] ?: WatchRecord() }?.id
        assertNull(latest())
        records["c"] = WatchRecord(position=2500,lastPlayed=30)
        records["d"] = WatchRecord(position=2000,lastPlayed=10)
        assertEquals("c",latest())
        folder.files.reverse()
        assertEquals("c",latest())
        records["c"] = records.getValue("c").edit(WatchEdit.FINISH)
        assertEquals("c",latest())
        records["c"] = records.getValue("c").edit(WatchEdit.RESET)
        assertEquals("d",latest())
        folder.files.clear()
        assertNull(latest())
    }

    @Test fun resumeIsIsolatedByFullPathAndTypeEvenWithIdenticalNames() {
        val library=MediaLibrary()
        val first=LocalFile("movie","1.mp4",0,225,true,10000,"a/Night")
        val second=first.copy(id="other",parent="b/Night")
        val audio=first.copy(id="sound",name="1.mp3",video=false)
        val unplayed=first.copy(id="new",parent="c/Night")
        listOf(first,second,audio,unplayed).forEach { library.add(it.parent,it) }
        val history=mapOf("movie" to WatchRecord(4000,false,1),"other" to WatchRecord(5000,false,2),
            "sound" to WatchRecord(1000,false,3))
        fun resume(dir: MediaFolder) = dir.lastPlayed { history[it] ?: WatchRecord() }
        assertEquals(first,resume(library.videos.getValue(first.parent)))
        assertEquals(second,resume(library.videos.getValue(second.parent)))
        assertNull(resume(library.videos.getValue(unplayed.parent)))
        assertEquals(audio,resume(library.audio.getValue(first.parent)))
    }

    @Test fun removingLatestFileFallsBackOnlyInsideTheFolder() {
        val folder=MediaFolder("A")
        val first=LocalFile("old","old.mp4",0,0,true,20000,"A")
        val latest=first.copy(id="recent",name="recent.mp4")
        folder.files.addAll(listOf(first,latest))
        val marks=mapOf("old" to WatchRecord(4000,false,1),"recent" to WatchRecord(1000,false,2),
            "elsewhere" to WatchRecord(8000,false,3))
        assertEquals(latest,folder.lastPlayed(marks::getValue))
        folder.files.remove(latest)
        assertEquals(first,folder.lastPlayed(marks::getValue))
    }

    @Test fun readoutHoldsItsLightWhileVideoCanGoAllTheWayToBlack() {
        val initial=brightnessPreview(.75f,0f).first
        val reduced=brightnessPreview(.4f,initial)
        val low=brightnessPreview(.1f,initial)
        val black=brightnessPreview(0f,initial)
        assertEquals(initial,reduced.first)
        assertEquals(initial,low.first)
        assertEquals(initial,black.first)
        assertTrue(reduced.second > 0 && low.second > reduced.second)
        assertEquals(1f,black.second,0f)
        assertTrue(brightnessPreview(0f,0f).first>0)
        assertEquals(0f,displayBrightness(0f).first,0f)
    }
}
