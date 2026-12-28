package dev.sharerr

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test

class PhotoGesturesTest {
    @Test fun longPhotoScrollsFromTopToBottomWithoutSidewaysDrift() {
        val view=PhotoViewport(1000f,2000f,.1f)
        val state=PhotoGestureState(view)
        assertEquals(1000f,view.fittedWidth*view.baseScale,.01f)
        assertEquals(4000f,state.offset.y,.01f)
        state.transform(view.center,1f,Offset(80f,-300f))
        assertEquals(0f,state.offset.x,.01f)
        assertEquals(3700f,state.offset.y,.01f)
        state.transform(view.center,1f,Offset(0f,-12000f))
        assertEquals(-4000f,state.offset.y,.01f)
        state.reset()
        assertEquals(view.start,state.offset)
    }

    @Test fun thresholdAndTallScreen() {
        for(aspect in listOf(0f,.5f,1.5f)) {
            val view=PhotoViewport(1000f,2200f,aspect)
            assertFalse(view.long)
            assertEquals(Offset.Zero,view.start)
            assertEquals(1f,view.baseScale,0f)
        }
        val view=PhotoViewport(1000f,2200f,1f/2.1f)
        assertTrue(view.long)
        assertEquals(-50f,view.start.y,.01f)
        assertEquals(view.start,view.clamp(Offset.Zero,1f))
    }

    @Test fun pinchKeepsSamePixelUnderMovingFingers() {
        val view=PhotoViewport(1000f,2000f,.2f)
        val state=PhotoGestureState(view)
        val point=Offset(350f,600f)
        val delta=Offset(20f,40f)
        val pixel=point-view.center-state.offset
        state.transform(point,2f,delta)
        assertEquals(point+delta,view.center+state.offset+pixel*state.zoom)
        state.transform(point,20f,Offset.Zero)
        assertEquals(6f,state.zoom,0f)
        state.transform(point,.01f,Offset.Zero)
        assertEquals(1f,state.zoom,0f)
    }
}
