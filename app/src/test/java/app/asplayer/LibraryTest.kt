package app.asplayer

import org.junit.Assert.*
import org.junit.Test

class LibraryTest {
    @Test fun supplementalScanKeepsDistinctPathsWithoutDuplicatingTheIndex() {
        val library=MediaLibrary()
        val movie=LocalFile("indexed","scene.mp4",111,123,true,456)
        library.add("primary/A",movie)
        library.add("primary/A",movie.copy(id="tree",document=true))
        library.add("primary/B",movie.copy(id="tree2",document=true))
        assertEquals(1,library.addedByFolder)
        assertEquals(2,library.videos.getValue("").count)
        assertEquals("indexed",library.videos.getValue("primary/A").files.single().id)
        assertFalse(directMove(FileRequest(listOf(movie.copy(document=true)),"primary/A"),"primary/Movies/B"))
    }

    @Test fun detectFilesEvenWhenProviderOmitsType() {
        assertEquals(true,isVideoFile("vid.MKV","application/octet-stream"))
        assertEquals(false,isVideoFile("耳语.Opus",""))
        assertEquals(false,isVideoFile("recording","audio/flac"))
        assertNull(isVideoFile(".nomedia",""))
        assertNull(isVideoFile(".trashed-657.mp4","video/mp4"))
        assertNull(isVideoFile("cover.jpg","image/jpeg"))
    }
    @Test fun resumeOnlyUnfinishedItems() {
        assertEquals(42000L,resumeTime(42000,60000,false))
        assertEquals(2000L,resumeTime(2000,0,false))
        assertEquals(0L,resumeTime(60000,60000,false))
        assertEquals(0L,resumeTime(31000,60000,true))
        assertEquals(0L,resumeTime(-1,60000,false))
    }
    @Test fun darknessExtendsBelowHardwareMinimum() {
        assertEquals(0f to 1f, displayBrightness(0f))
        assertEquals(0f to .5f,displayBrightness(.1f))
        assertEquals(0f to 0f,displayBrightness(.2f))
        assertEquals(1f to 0f,displayBrightness(1f))
    }
    @Test fun movesRespectVolumesAndMediaCategories() {
        val request = FileRequest(listOf(LocalFile("id","A.mp4",1,2,true,3)),"external_primary/Movies/A")
        assertTrue(directMove(request,"external_primary/Movies/B"))
        assertFalse(directMove(request,"other/Movies/B"))
        assertFalse(directMove(request,"external_primary/Documents/B"))
        assertFalse(directMove(request,null))
    }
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
