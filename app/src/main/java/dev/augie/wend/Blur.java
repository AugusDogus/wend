package dev.augie.wend;

/**
 * A soft blur for frosted glass: three box blurs across and three down, which together come close
 * to a Gaussian. Edges repeat their outermost pixels, so a blurred region does not darken toward
 * its sides. Opaque colors only; small images (a card's area of a quarter-size frame).
 */
final class Blur {
    private Blur() { }

    /** Blurs {@code pixels} (opaque ARGB, {@code w} by {@code h}) in place, each pass {@code radius} pixels each way. */
    static void box(int[] pixels, int w, int h, int radius) {
        if (radius <= 0 || w <= 0 || h <= 0) return;
        int[] spare = new int[pixels.length];
        for (int pass = 0; pass < 3; pass++) {
            line(pixels, spare, w, h, radius, true);
            line(spare, pixels, w, h, radius, false);
        }
    }

    /** One box blur from {@code from} into {@code to}, along rows ({@code across}) or columns. */
    private static void line(int[] from, int[] to, int w, int h, int radius, boolean across) {
        int lines = across ? h : w, length = across ? w : h, step = across ? 1 : w, size = 2 * radius + 1;
        for (int l = 0; l < lines; l++) {
            int start = across ? l * w : l, r = 0, g = 0, b = 0;
            // The window around the first pixel, edges repeated.
            for (int i = -radius; i <= radius; i++) {
                int pixel = from[start + clamp(i, length) * step];
                r += pixel >> 16 & 0xFF;
                g += pixel >> 8 & 0xFF;
                b += pixel & 0xFF;
            }
            for (int i = 0; i < length; i++) {
                to[start + i * step] = 0xFF000000 | (r / size) << 16 | (g / size) << 8 | b / size;
                int out = from[start + clamp(i - radius, length) * step], in = from[start + clamp(i + radius + 1, length) * step];
                r += (in >> 16 & 0xFF) - (out >> 16 & 0xFF);
                g += (in >> 8 & 0xFF) - (out >> 8 & 0xFF);
                b += (in & 0xFF) - (out & 0xFF);
            }
        }
    }

    private static int clamp(int i, int length) { return i < 0 ? 0 : i >= length ? length - 1 : i; }
}
