package app.asplayer

import org.junit.Assert.*
import org.junit.Test

class LibraryTest {
    @Test fun releasesAreComparedNumerically() {
        val versions = listOf("v0.1.0-beta.3", "0.2.0-beta.1", "v0.2.0-beta.10", "v0.2.0", "0.10.0-beta.2")
        versions.zipWithNext().forEach { (a,b) ->
            assertTrue(ReleaseVersion.parse(a)!! < ReleaseVersion.parse(b)!!)
        }
        assertNull(ReleaseVersion.parse("0.2.0-beta.1/another"))
        assertNull(ReleaseVersion.parse("latest"))
    }
    @Test fun pathsStayInsideVolume() {
        listOf("Movies/ASMR", "Music/晚安 2", "DCIM").forEach { assertTrue(validFolder(it)) }
        listOf("","/sdcard/Movies","..","Music/../Movies","Music//test","Music/./file","Movies/a:b","Movies/a\\b"," Music").forEach {
            assertFalse(it,validFolder(it))
        }
        assertFalse(validSegment("a/b.mp4"))
    }
    @Test fun mixedFoldersKeepIndependentCounts() {
        val library = MediaLibrary()
        val a = LocalFile("audio","sample.mp3",123,16,false,300)
        val v = LocalFile("video","sample.mp4",456,2048,true,300)
        val path = "external_primary/Download/ASMR"
        library.add(path,a)
        library.add(path,v)
        library.add("second/Download/ASMR",a.copy(id="second"))
        assertEquals(listOf(v),library.videos.getValue(path).files)
        assertEquals(1,library.videos.getValue("").count)
        assertEquals(2,library.audio.getValue("").children.size)
        assertEquals(32,library.audio.getValue("").bytes)
    }
}
