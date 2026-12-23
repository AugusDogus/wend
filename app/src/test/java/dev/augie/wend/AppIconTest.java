package dev.augie.wend;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.OvalShape;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AppIconTest {
    private static final int SIZE = 100;

    @Test public void legacyArtThatLeavesTheShapeEmptySitsOnAWhiteTile() {
        ShapeDrawable round = new ShapeDrawable(new OvalShape());
        round.getPaint().setColor(Color.RED);

        Bitmap icon = AppIcon.render(round, SIZE);

        // Inside the squircle but outside the round art: the tile, not a hollow corner.
        assertEquals(Color.WHITE, icon.getPixel(4, SIZE / 2));
        assertEquals(Color.RED, icon.getPixel(SIZE / 2, SIZE / 2));
    }

    @Test public void legacyArtThatFillsTheShapeIsShownWhole() {
        Bitmap icon = AppIcon.render(new ColorDrawable(Color.BLUE), SIZE);

        assertEquals(Color.BLUE, icon.getPixel(4, SIZE / 2));
    }

    @Test public void wendsIconIsADayScene() {
        assertTrue("A cream sky", Color.luminance(wendsSky()) > .6f);
    }

    @Test @Config(qualifiers = "night") public void wendsIconIsANightSceneInDarkMode() {
        assertTrue("A dark green sky", Color.luminance(wendsSky()) < .1f);
    }

    /** The top middle of Wend's own icon; adaptive, or Android shrinks it onto a white tile. */
    private static int wendsSky() {
        Drawable icon = RuntimeEnvironment.getApplication().getDrawable(R.mipmap.ic_launcher);
        assertTrue(icon instanceof AdaptiveIconDrawable);
        return AppIcon.render(icon, SIZE).getPixel(SIZE / 2, 4);
    }
}
