package dev.augie.wend;

import android.graphics.Rect;
import android.graphics.RectF;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class MovingBackgroundTest {
    @Test public void drawsAtMostThirtyFramesASecondOnASixtyHertzDisplay() {
        long vsync = 16_666_667L;
        assertFalse("One vsync after a frame", MovingBackground.due(vsync));
        assertTrue("Two vsyncs after it", MovingBackground.due(2 * vsync));
        assertTrue("A vsync that comes a little early", MovingBackground.due(2 * vsync - 2_000_000L));
    }

    @Test public void drawsAtAQuarterOfTheViewsSize() {
        assertEquals(320, MovingBackground.scaled(1280));
        assertEquals(180, MovingBackground.scaled(720));
        assertEquals("Never an empty buffer", 1, MovingBackground.scaled(2));
    }

    @Test public void aProbeCopiesTheBufferPixelsUnderItWithOneMoreEachSide() {
        // A 30 px corner of Maps' panel at x 447 on the 1280 x 720 screen.
        Rect pixels = MovingBackground.bufferRect(new Rect(447, 0, 477, 30));
        assertEquals(new Rect(110, 0, 121, 9), pixels);
        RectF shown = MovingBackground.viewRect(pixels);
        assertTrue("The copy covers the corner", shown.contains(new RectF(447, 0, 477, 30)));
        assertEquals("Each buffer pixel spans four of the view's", new RectF(440, 0, 484, 36), shown);
    }

    @Test public void theGradientsMeshFollowsTheScreensSizeAndFitsItsIndices() {
        assertEquals(53, NeatScene.segmentsFor(1280, 720));
        assertEquals("Turned, the same mesh", 53, NeatScene.segmentsFor(720, 1280));
        assertEquals("Never coarser than this", 24, NeatScene.segmentsFor(1, 1));
        int most = NeatScene.segmentsFor(100_000, 100_000);
        assertTrue("Every vertex has a 16-bit index", (most + 1) * (most + 1) <= 1 << 16);
    }
}
