package dev.augie.wend;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * A shape with continuous corners ({@link Squircle}): a fill, an optional hairline edge, or a
 * picture cropped to fill it, and optionally a backdrop under the fill (what shows through frosted
 * glass, {@link CardFrost}). Its outline, for clipping ripples, is the nearest round rectangle.
 */
final class SquircleDrawable extends Drawable {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final Matrix matrix = new Matrix();
    private final Paint behind = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix behindMatrix = new Matrix();
    private Bitmap backdrop;
    private final float[] radii;
    private Bitmap picture;
    private int alpha = 255, color;

    /** @param radii top left, top right, bottom right and bottom left, in pixels */
    SquircleDrawable(int color, float... radii) {
        this.radii = radii.length == 1 ? new float[]{radii[0], radii[0], radii[0], radii[0]} : radii;
        this.color = color;
        fill.setColor(color);
        edge.setStyle(Paint.Style.STROKE);
        edge.setColor(0); // No edge unless asked: a new Paint is black.
    }

    /** A hairline along the shape, as on glass. */
    SquircleDrawable edge(int color, float width) {
        edge.setColor(color);
        edge.setStrokeWidth(width);
        return this;
    }

    /** Fills the shape with {@code bitmap}, cropped to cover it, instead of the color. */
    SquircleDrawable picture(Bitmap bitmap) {
        picture = bitmap;
        fill.setShader(bitmap == null ? null : new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        fill.setColor(bitmap == null ? color : 0xFFFFFFFF);
        fill.setFilterBitmap(true);
        onBoundsChange(getBounds());
        invalidateSelf();
        return this;
    }

    /**
     * Draws {@code bitmap} under the fill, stretched over {@code at} (in this drawable's
     * coordinates) and cut to the shape; null for none.
     */
    SquircleDrawable backdrop(Bitmap bitmap, RectF at) {
        if (bitmap != backdrop) {
            backdrop = bitmap;
            behind.setShader(bitmap == null ? null : new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        }
        if (bitmap != null) {
            behindMatrix.setRectToRect(new RectF(0, 0, bitmap.getWidth(), bitmap.getHeight()), at, Matrix.ScaleToFit.FILL);
            behind.getShader().setLocalMatrix(behindMatrix);
        }
        invalidateSelf();
        return this;
    }

    void setColor(int next) {
        color = next;
        if (picture == null) fill.setColor(next);
        invalidateSelf();
    }

    @Override protected void onBoundsChange(Rect bounds) {
        rect.set(bounds);
        // A stroke is centered on the path: inset by half of it, so the edge stays inside.
        float inset = edge.getColor() == 0 ? 0 : edge.getStrokeWidth() / 2;
        rect.inset(inset, inset);
        Squircle.path(rect, radii[0], radii[1], radii[2], radii[3], path);
        if (picture != null && !bounds.isEmpty()) {
            float scale = Math.max(bounds.width() / (float) picture.getWidth(), bounds.height() / (float) picture.getHeight());
            matrix.setScale(scale, scale);
            matrix.postTranslate(bounds.left + (bounds.width() - picture.getWidth() * scale) / 2,
                    bounds.top + (bounds.height() - picture.getHeight() * scale) / 2);
            fill.getShader().setLocalMatrix(matrix);
        }
    }

    @Override public void draw(Canvas canvas) {
        if (backdrop != null) {
            behind.setAlpha(alpha);
            canvas.drawPath(path, behind);
        }
        fill.setAlpha(Math.round((picture == null ? (color >>> 24) : 255) * alpha / 255f));
        canvas.drawPath(path, fill);
        if (edge.getColor() != 0) canvas.drawPath(path, edge);
    }

    @Override public void getOutline(Outline outline) {
        // A round rectangle a little tighter than the squircle's start keeps ripples inside it.
        float radius = Math.max(Math.max(radii[0], radii[1]), Math.max(radii[2], radii[3]));
        outline.setRoundRect(getBounds(), radius);
    }

    @Override public void setAlpha(int next) {
        alpha = next;
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) { fill.setColorFilter(filter); }

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
