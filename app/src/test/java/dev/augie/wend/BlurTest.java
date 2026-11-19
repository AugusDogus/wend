package dev.augie.wend;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class BlurTest {
    private static final int BLACK = 0xFF000000, WHITE = 0xFFFFFFFF;

    @Test public void anEvenColorStaysThatColorUpToTheEdges() {
        int[] pixels = filled(20, 10, 0xFF336699);

        Blur.box(pixels, 20, 10, 4);

        for (int pixel : pixels) assertEquals(0xFF336699, pixel);
    }

    @Test public void aHardEdgeBecomesAGradualOneCenteredOnIt() {
        int w = 40, h = 3;
        int[] pixels = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) pixels[y * w + x] = x < w / 2 ? BLACK : WHITE;

        Blur.box(pixels, w, h, 4);

        int row = w; // The middle row.
        assertEquals(BLACK, pixels[row]);
        assertEquals(WHITE, pixels[row + w - 1]);
        int left = red(pixels[row + w / 2 - 1]), right = red(pixels[row + w / 2]);
        assertTrue("softened on the dark side: " + left, left > 60 && left < 128);
        assertTrue("softened on the light side: " + right, right > 128 && right < 195);
        assertEquals("symmetric about the edge", 255, left + right, 2);
        for (int x = 1; x < w; x++) assertTrue("never darker further right", red(pixels[row + x]) >= red(pixels[row + x - 1]));
    }

    @Test public void colorsStayOpaque() {
        int[] pixels = {BLACK, WHITE, BLACK, WHITE};

        Blur.box(pixels, 2, 2, 1);

        for (int pixel : pixels) assertEquals(0xFF, pixel >>> 24);
    }

    private static int[] filled(int w, int h, int color) {
        int[] pixels = new int[w * h];
        java.util.Arrays.fill(pixels, color);
        return pixels;
    }

    private static int red(int pixel) { return pixel >> 16 & 0xFF; }
}
