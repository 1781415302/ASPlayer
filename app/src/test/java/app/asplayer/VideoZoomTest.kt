package app.asplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoZoomTest {
    private fun VideoZoom.move(factor: Float, x: Float, y: Float, toX: Float=x, toY: Float=y) =
        transform(factor,x,y,toX,toY,1200f,540f,960f,540f)

    @Test fun pinchKeepsTheTouchedPointUnderTheFingers() {
        val zoom = VideoZoom().move(2f,100f,-50f)
        assertEquals(VideoZoom(2f,-100f,50f),zoom)
        assertEquals(VideoZoom(2f,0f,100f),zoom.move(1f,100f,-50f,200f,0f))
    }

    @Test fun panStopsAtVideoEdgesEvenWithLetterboxing() {
        val small = VideoZoom().move(1.125f,0f,0f,500f,-500f)
        assertEquals(0f,small.x,0f)
        assertEquals(-33.75f,small.y,0f)
        assertEquals(VideoZoom(2f,360f,-270f),VideoZoom().move(2f,0f,0f,999f,-999f))
    }

    @Test fun zoomLimitsAndReset() {
        val zoom = VideoZoom().move(5f,0f,0f,100f,100f)
        assertEquals(4f,zoom.scale,0f)
        assertEquals(VideoZoom(),zoom.move(.2f,-40f,70f))
    }
}
