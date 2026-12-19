package dev.augie.wend;

import static org.junit.Assert.assertEquals;

import android.graphics.RectF;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public final class SvgPathTest {
    /** The path's tight bounds, from its flattened points: Android's own bounds include curves' control points. */
    private static RectF bounds(String data) {
        float[] points = SvgPath.parse(data).approximate(.01f);
        RectF bounds = new RectF(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE);
        for (int i = 0; i < points.length; i += 3) bounds.union(points[i + 1], points[i + 2]);
        return bounds;
    }

    private static void assertBounds(RectF expected, RectF actual) {
        assertEquals(expected.left, actual.left, .05f);
        assertEquals(expected.top, actual.top, .05f);
        assertEquals(expected.right, actual.right, .05f);
        assertEquals(expected.bottom, actual.bottom, .05f);
    }

    @Test public void absoluteAndRelativeLinesTraceTheSameSquare() {
        assertBounds(new RectF(10, 10, 30, 30), bounds("M10 10L30 10L30 30L10 30Z"));
        assertBounds(new RectF(10, 10, 30, 30), bounds("m10,10 l20,0 l0,20 l-20,0 z"));
        assertBounds(new RectF(10, 10, 30, 30), bounds("M10 10H30V30H10Z"));
        assertBounds(new RectF(10, 10, 30, 30), bounds("M10 10h20v20h-20z"));
    }

    @Test public void numbersMayRunTogetherAsSvgAllows() {
        // "-" and a second "." each start a new number; a command letter may repeat implicitly.
        assertBounds(new RectF(-5, -5, 5.5f, .5f), bounds("M-5-5L5.5.5"));
        assertBounds(new RectF(0, 0, 20, 20), bounds("M0 0 20 0 20 20Z"));
        assertBounds(new RectF(0, 0, 100, 1000), bounds("M0 0L1e2 1E3"));
    }

    @Test public void curvesEndWhereTheyShould() {
        // A cubic with both controls 10 out peaks at three quarters of that.
        assertBounds(new RectF(0, 0, 10, 7.5f), bounds("M0 0C0 10 10 10 10 0"));
        assertBounds(new RectF(0, -7.5f, 20, 7.5f), bounds("M0 0c0 10 10 10 10 0s10-10 10 0"));
        assertBounds(new RectF(0, 0, 10, 5), bounds("M0 0Q5 10 10 0"));
        assertBounds(new RectF(0, -5, 20, 5), bounds("M0 0q5 10 10 0t10 0"));
    }

    @Test public void aHalfCircleArcBulgesByItsRadius() {
        assertBounds(new RectF(0, -10, 20, 0), bounds("M0 0A10 10 0 0 1 20 0"));
        assertBounds(new RectF(0, 0, 20, 10), bounds("M0 0a10 10 0 0 0 20 0"));
        // A whole circle, as two arcs.
        assertBounds(new RectF(0, -10, 20, 10), bounds("M0 0A10 10 0 1 1 20 0A10 10 0 1 1 0 0Z"));
    }

    @Test public void anArcTooSmallForItsEndsGrowsToReachThem() {
        assertBounds(new RectF(0, -10, 20, 0), bounds("M0 0A1 1 0 0 1 20 0"));
    }

    @Test public void unreadableDataGivesWhatParsedBeforeIt() {
        assertBounds(new RectF(0, 0, 10, 0), bounds("M0 0L10 0Lx"));
    }
}
