package app.asplayer

import org.junit.Assert.*
import org.junit.Test

class PlayerShortcutsTest {
    @Test fun lastPlaybackUsesRealRecencyRatherThanQueueOrderOrManualMarks() {
        assertNull(latestPlayed(emptyMap()))
        val records = linkedMapOf(
            "a" to WatchRecord(position=450),
            "b" to WatchRecord(finished=true)
        )
        assertNull(latestPlayed(records))
        records["c"] = WatchRecord(position=2500,lastPlayed=30)
        records["d"] = WatchRecord(position=2000,lastPlayed=10)
        assertEquals("c",latestPlayed(records))
        records["c"] = records.getValue("c").edit(WatchEdit.FINISH)
        assertEquals("c",latestPlayed(records))
        records["c"] = records.getValue("c").edit(WatchEdit.RESET)
        assertEquals("d",latestPlayed(records))
    }

    @Test fun clearedQueueCanResolveAudioOrVideoAcrossFolders() {
        val library=MediaLibrary()
        val first=LocalFile("movie","1.mp4",0,225,true,10000)
        val second=LocalFile("sound","2.mp3",0,128,false,22000)
        library.add("a",first)
        library.add("b",second)
        assertEquals(first,library.find("movie"))
        assertEquals(second,library.find("sound"))
        assertNull(library.find("removed"))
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
