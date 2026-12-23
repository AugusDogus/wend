package dev.augie.wend.mapsbridge;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Frosted glass over Maps' map, as Wend's cards are over its background: the map, which Maps
 * draws on a SurfaceView, is copied an eighth of its size about {@link #FPS} times a second
 * ({@link PixelCopy}), blurred once, and every glass shape of {@link PanelStyle} draws its own part
 * of that copy under its tint. Copies run only while a shape that draws them shows. Before the
 * first copy, and if copying fails, the shapes draw their opaque glass instead.
 */
final class MapFrost {
    /** Copies a second, and how much smaller than the map they are. */
    private static final int FPS = 15, SHRINK = 8;
    /** The blur, in copied pixels a pass (of three): about 23 dp at {@link #SHRINK}, like Wend's cards. */
    private static final int BLUR = 3;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Set<Drawable> shapes = Collections.newSetFromMap(new WeakHashMap<>());
    private static WeakReference<SurfaceView> map = new WeakReference<>(null);
    /** What the map is copied into, never drawn: a frame of Maps' could catch it before its blur. */
    private static Bitmap copy;
    /** The blurred copy shapes draw, and the one the next is blurred into. */
    private static Bitmap shown, next;
    private static boolean running, copying;
    private static final Paint pixels = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private static final Matrix placed = new Matrix();
    private static final int[] at = new int[2], mapAt = new int[2];

    private MapFrost() { }

    /** The map's surface, found again with each of Maps' layouts; null while there is none. */
    static void map(SurfaceView surface) {
        if (surface != map.get()) {
            map = new WeakReference<>(surface);
            shown = null;
        }
        if (surface != null) start();
    }

    /**
     * Draws {@code shape}'s part of the frosted map, cut to {@code path} (in its coordinates).
     *
     * @return false with no copy to draw yet, when the caller draws opaque glass instead
     */
    static boolean draw(Canvas canvas, Drawable shape, Path path) {
        shapes.add(shape);
        start();
        SurfaceView surface = map.get();
        Bitmap frost = shown;
        if (frost == null || surface == null || !(shape.getCallback() instanceof View)) return false;
        View host = (View) shape.getCallback();
        host.getLocationInWindow(at);
        surface.getLocationInWindow(mapAt);
        placed.setScale(surface.getWidth() / (float) frost.getWidth(), surface.getHeight() / (float) frost.getHeight());
        placed.postTranslate(mapAt[0] - at[0], mapAt[1] - at[1]);
        BitmapShader shader = new BitmapShader(frost, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        shader.setLocalMatrix(placed);
        pixels.setShader(shader);
        canvas.drawPath(path, pixels);
        return true;
    }

    private static void start() {
        if (running) return;
        running = true;
        main.post(MapFrost::tick);
    }

    private static void tick() {
        if (!running) return;
        SurfaceView surface = map.get();
        if (surface == null || !anyShown()) {
            running = false; // Starts again when a shape draws.
            return;
        }
        main.postDelayed(MapFrost::tick, 1000 / FPS);
        if (copying || surface.getWidth() == 0 || !surface.getHolder().getSurface().isValid()) return;
        int w = Math.max(1, surface.getWidth() / SHRINK), h = Math.max(1, surface.getHeight() / SHRINK);
        if (copy == null || copy.getWidth() != w || copy.getHeight() != h) copy = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Bitmap from = copy;
        copying = true;
        try {
            PixelCopy.request(surface, from, result -> {
                copying = false;
                if (result != PixelCopy.SUCCESS) return;
                Bitmap into = next != null && next.getWidth() == w && next.getHeight() == h ? next : Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                blur(from, into);
                next = shown;
                shown = into;
                for (Drawable shape : shapes.toArray(new Drawable[0])) shape.invalidateSelf();
            }, main);
        } catch (IllegalArgumentException gone) {
            copying = false; // The surface went away between the check and the copy.
        }
    }

    private static boolean anyShown() {
        for (Drawable shape : shapes.toArray(new Drawable[0])) {
            if (shape.getCallback() instanceof View && ((View) shape.getCallback()).isShown()) return true;
        }
        return false;
    }

    /** Three box blurs of {@code from} across and down into {@code to}, edges repeated, as Wend's {@code Blur}. */
    private static void blur(Bitmap from, Bitmap to) {
        int w = from.getWidth(), h = from.getHeight();
        int[] a = new int[w * h], b = new int[w * h];
        from.getPixels(a, 0, w, 0, 0, w, h);
        for (int pass = 0; pass < 3; pass++) {
            line(a, b, w, h, true);
            line(b, a, w, h, false);
        }
        to.setPixels(a, 0, w, 0, 0, w, h);
    }

    private static void line(int[] from, int[] to, int w, int h, boolean across) {
        int lines = across ? h : w, length = across ? w : h, step = across ? 1 : w, size = 2 * BLUR + 1;
        for (int l = 0; l < lines; l++) {
            int start = across ? l * w : l, r = 0, g = 0, b = 0;
            for (int i = -BLUR; i <= BLUR; i++) {
                int p = from[start + clamp(i, length) * step];
                r += p >> 16 & 0xFF;
                g += p >> 8 & 0xFF;
                b += p & 0xFF;
            }
            for (int i = 0; i < length; i++) {
                to[start + i * step] = 0xFF000000 | (r / size) << 16 | (g / size) << 8 | b / size;
                int out = from[start + clamp(i - BLUR, length) * step], in = from[start + clamp(i + BLUR + 1, length) * step];
                r += (in >> 16 & 0xFF) - (out >> 16 & 0xFF);
                g += (in >> 8 & 0xFF) - (out >> 8 & 0xFF);
                b += (in & 0xFF) - (out & 0xFF);
            }
        }
    }

    private static int clamp(int i, int length) { return i < 0 ? 0 : i >= length ? length - 1 : i; }
}
