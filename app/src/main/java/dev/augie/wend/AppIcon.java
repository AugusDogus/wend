package dev.augie.wend;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;

/**
 * The app artwork fills one squircle. Legacy artwork that would leave the squircle partly empty
 * (a round clock, a freeform shape) sits smaller on a white tile, as Android's own launchers show it,
 * so every icon is the same shape.
 */
final class AppIcon {
    /** Below this share of the square covered, legacy artwork gets a tile. */
    private static final float FULL_BLEED = .9f;
    /** Legacy artwork's size on a tile. */
    private static final float ON_TILE = .8f;

    private AppIcon() { }

    /** Renders artwork once into an antialiased squircle that any number of views can share. */
    static Bitmap render(Drawable source, int size) {
        Drawable artwork = source.mutate();
        artwork.setBounds(0, 0, size, size);
        Bitmap layers = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(layers);
        if (artwork instanceof AdaptiveIconDrawable) {
            // Adaptive layers extend a quarter of the size past each edge of the visible mask.
            AdaptiveIconDrawable adaptive = (AdaptiveIconDrawable) artwork;
            int inset = Math.round(size * 0.25f);
            Rect expanded = new Rect(-inset, -inset, size + inset, size + inset);
            drawLayer(adaptive.getBackground(), expanded, canvas);
            drawLayer(adaptive.getForeground(), expanded, canvas);
        } else {
            artwork.draw(canvas);
            if (coverage(layers) < FULL_BLEED) {
                layers.eraseColor(Color.WHITE);
                int inset = Math.round(size * (1 - ON_TILE) / 2);
                artwork.setBounds(inset, inset, size - inset, size - inset);
                artwork.draw(canvas);
            }
        }
        Bitmap masked = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        paint.setShader(new BitmapShader(layers, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        // The continuous corners every icon is shown in, so no shape shows a different curve.
        new Canvas(masked).drawPath(Squircle.path(new RectF(0, 0, size, size), size * Ui.ICON_CORNER), paint);
        layers.recycle();
        return masked;
    }

    /** The share of the bitmap's pixels at least half opaque. */
    private static float coverage(Bitmap bitmap) {
        int[] pixels = new int[bitmap.getWidth() * bitmap.getHeight()];
        bitmap.getPixels(pixels, 0, bitmap.getWidth(), 0, 0, bitmap.getWidth(), bitmap.getHeight());
        int covered = 0;
        for (int pixel : pixels) if (Color.alpha(pixel) >= 128) covered++;
        return covered / (float) pixels.length;
    }

    private static void drawLayer(Drawable layer, Rect bounds, Canvas canvas) {
        if (layer == null) return;
        layer.setBounds(bounds);
        layer.draw(canvas);
    }
}
