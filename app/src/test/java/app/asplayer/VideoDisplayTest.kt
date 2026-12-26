package app.asplayer

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.*
import org.junit.Test

class VideoDisplayTest {
    @Test fun anExplicitPortraitChoiceSurvivesANewLandscapeLayout() {
        val portrait = OrientationChoice().flip(landscape=true)
        assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
            portrait.follow(true).requestedOrientation())
        assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR,
            portrait.select(VideoRotation.SENSOR).requestedOrientation())
    }

    @Test fun rememberedDirectionChangesOnlyByRequest() {
        val remembered = OrientationChoice().follow(false).select(VideoRotation.MEMORY)
        assertEquals(false,remembered.follow(true).lastLandscape)
        assertEquals(true,remembered.flip(false).follow(false).lastLandscape)
        assertEquals(true,remembered.select(VideoRotation.SENSOR).follow(true).lastLandscape)
    }

    @Test fun manualScaleStartsAtTheCurrentOutputWithoutABrightnessJump() {
        for (i in 0..100) {
            val brightness=i/100f
            val (actual,overlay)=displayBrightness(levelForHardware(brightness))
            assertEquals(brightness,actual,.00001f)
            assertEquals(0f,overlay,.00001f)
        }
        assertEquals(.25f,displayBrightness(.6f).first,.00001f)
        assertEquals(0f to 1f,displayBrightness(-.1f))
        assertEquals(1f to 0f,displayBrightness(1.2f))
    }

    @Test fun slowSwipesIgnoreTouchSlopAndHaveFinerStepsInLandscape() {
        assertEquals(.5f,dragBrightness(.5f,8f,400,1f,8f),0f)
        val value = dragBrightness(.5f,18f,400,1f,8f)
        assertTrue(value in .51f.. .52f)
        assertEquals(value,dragBrightness(.5f,54f,1200,3f,24f),.00001f)
        assertEquals(.5f,dragBrightness(value,-18f,400,1f,8f),.00001f)
        assertEquals(0f,dragBrightness(.5f,-5000f,400,1f,8f),0f)
    }

    @Test fun privacyAreaFollowsVideoAndStaysInsideItAfterRotationAndZoom() {
        val landscape=visibleVideo(1200,540,16f/9,VideoZoom())
        val portrait=visibleVideo(540,1200,16f/9,VideoZoom())
        assertEquals(Rect(120f,0f,1080f,540f),landscape)
        val initial=PrivacyArea(.5f)
        assertEquals(Rect(360f,135f,840f,405f),initial.bounds(landscape))
        val moved=initial.move(landscape,10000f,-10000f)
        for (frame in listOf(landscape,portrait,visibleVideo(1200,540,16f/9,VideoZoom(2f,60f,15f)))) {
            val area=moved.bounds(frame)
            assertEquals(frame.right,area.right,.001f)
            assertEquals(frame.top,area.top,.001f)
        }
    }

    @Test fun releaseManualFlipOnlyAfterTurningThePhone() {
        for (angle in listOf(0,5,175,180,359)) assertEquals(false,sensorLandscape(angle,false))
        for (angle in listOf(90,270)) assertEquals(true,sensorLandscape(angle,false))
        assertEquals(true,sensorLandscape(0,true))
        assertEquals(false,sensorLandscape(90,true))
        assertNull(sensorLandscape(-1,false))
        assertNull(sensorLandscape(45,false))
    }
}
