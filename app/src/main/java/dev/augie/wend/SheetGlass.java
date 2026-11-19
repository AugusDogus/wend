package dev.augie.wend;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * A sheet's frosted surface. The blurred screen capture is drawn at display coordinates,
 * so it stays aligned with the content beneath while the sheet slides or is dragged.
 * Until the blur arrives, a denser tint keeps moving map detail from showing through.
 */
final class SheetGlass extends Drawable {
    /** How much of the blurred screen shows through the tint once it arrives. */
    enum Density {
        /** For icon grids: the launcher stays recognizable through the glass, as on the cards. */
        LIGHT(Ui.GLASS >>> 24),
        /** For reading: over bright map tiles, muted text keeps about 5:1 contrast. */
        DENSE(0xE0);

        final int frostedAlpha;

        Density(int frostedAlpha) { this.frostedAlpha = frostedAlpha; }
    }

    private static final int CLEAR_ALPHA = 0xEE;
    private final int frostedAlpha;
    private final int displayWidth;
    private final int displayHeight;
    private final Paint image = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint tint = new Paint();
    private final Paint edge = new Paint();
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** The sheet's shape: continuous top corners, square at the bottom, which stays off screen. */
    private final android.graphics.Path shape = new android.graphics.Path();
    private final android.graphics.Matrix placed = new android.graphics.Matrix();
    private final float corner;
    private Bitmap shaded;
    private Bitmap backdrop;
    private float frost;
    private float screenTop;

    /** @param corner the top corners' continuous radius, in pixels */
    SheetGlass(int displayWidth, int displayHeight, Density density, float corner) {
        frostedAlpha = density.frostedAlpha;
        this.displayWidth = displayWidth;
        this.displayHeight = displayHeight;
        this.corner = corner;
        image.setAntiAlias(true);
        tint.setAntiAlias(true);
        edge.setAntiAlias(true);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(1);
        edge.setColor(0x1FFFFFFF);
    }

    /** A display-proportioned blurred capture, or null for plain tinted glass. */
    void setBackdrop(Bitmap bitmap) {
        backdrop = bitmap;
        invalidateSelf();
    }

    /** 0 shows plain tinted glass; 1 shows the blurred capture under a lighter tint. */
    void setFrost(float value) {
        frost = value;
        invalidateSelf();
    }

    /** The sheet's top edge in display coordinates. */
    void setScreenTop(float top) {
        if (top == screenTop) return;
        screenTop = top;
        if (backdrop != null && frost > 0) invalidateSelf();
    }

    @Override protected void onBoundsChange(Rect bounds) {
        sheen.setShader(new android.graphics.LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                0x28FFFFFF, Ui.GLASS & 0xFFFFFF | 0x24000000, android.graphics.Shader.TileMode.CLAMP));
        RectF inside = new RectF(bounds);
        inside.inset(.5f, .5f);
        Squircle.path(inside, corner, corner, 0, 0, shape);
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (backdrop != null && frost > 0) {
            // The blurred capture fills the sheet's shape, placed at display coordinates.
            if (shaded != backdrop) {
                shaded = backdrop;
                image.setShader(new android.graphics.BitmapShader(backdrop, android.graphics.Shader.TileMode.CLAMP,
                        android.graphics.Shader.TileMode.CLAMP));
            }
            image.setAlpha(Math.round(255 * frost));
            float top = bounds.top - screenTop;
            placed.setScale(displayWidth / (float) backdrop.getWidth(), displayHeight / (float) backdrop.getHeight());
            placed.postTranslate(bounds.left, top);
            image.getShader().setLocalMatrix(placed);
            canvas.drawPath(shape, image);
        }
        int alpha = Math.round(CLEAR_ALPHA + (frostedAlpha - CLEAR_ALPHA) * frost);
        tint.setColor(Ui.GLASS & 0xFFFFFF | alpha << 24); // The cards' glass color.
        canvas.drawPath(shape, tint);
        canvas.drawPath(shape, sheen);
        canvas.drawPath(shape, edge);
    }

    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(ColorFilter filter) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
