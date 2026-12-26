package app.asplayer

import org.junit.Assert.*
import org.junit.Test

class WatchHistoryTest {
    @Test fun bothThresholdsMustBePassedOnExit() {
        assertFalse(nearEnd(98_000,100_000))
        assertTrue(nearEnd(98_001,100_000))
        assertFalse(nearEnd(3_940_000,4_000_000))
        assertTrue(nearEnd(3_940_001,4_000_000))
        assertFalse(nearEnd(123,0))
        assertFalse(nearEnd(123,-1))
    }

    @Test fun replayKeepsCompletedStatusAndNewResumePoint() {
        val replay = WatchRecord(5000,false,10).edit(WatchEdit.FINISH).copy(position=4000)
        assertTrue(WatchFilter.FINISHED.matches(replay))
        assertFalse(WatchFilter.STARTED.matches(replay))
        assertFalse(WatchFilter.NEW.matches(replay))
        assertEquals(4000L,replay.position)
        assertEquals(WatchRecord(0,true,10),replay.edit(WatchEdit.CLEAR_POSITION))
        assertEquals(WatchRecord(),replay.edit(WatchEdit.RESET))
    }

    @Test fun oldProgressDoesNotInventAPlaybackDateOrCompletion() {
        val legacy = WatchRecord(position=1390)
        assertTrue(WatchFilter.STARTED.matches(legacy))
        assertFalse(WatchFilter.RECENT.matches(legacy))
        assertFalse(WatchFilter.FINISHED.matches(legacy))
        assertTrue(WatchFilter.NEW.matches(WatchRecord()))
    }

    @Test fun recentPlaybackIsNewestFirstAndCombinesWithSearch() {
        val files = listOf("sleep1","hall","sleep2","new").map { LocalFile(it,it,0,0,true,100) }
        val marks = mapOf("sleep1" to WatchRecord(20,false,1),"hall" to WatchRecord(10,false,3),
            "sleep2" to WatchRecord(0,true,2))
        fun select(filter: WatchFilter, query: String="") = filteredFiles(files,filter,query) { marks[it] ?: WatchRecord() }.map { it.id }
        assertEquals(listOf("hall","sleep2","sleep1"),select(WatchFilter.RECENT))
        assertEquals(listOf("sleep2","sleep1"),select(WatchFilter.RECENT," SLEEP "))
        assertEquals(listOf("sleep1","hall"),select(WatchFilter.STARTED))
        assertEquals(listOf("new"),select(WatchFilter.NEW))
    }

    @Test fun skipStopsWithoutWrappingAndKeepsTheFirstUnfinishedItem() {
        assertEquals(3,nextUnfinished(0,5) { it==1 || it==2 })
        assertNull(nextUnfinished(2,5) { true })
        assertNull(nextUnfinished(4,5) { false })
    }
}
