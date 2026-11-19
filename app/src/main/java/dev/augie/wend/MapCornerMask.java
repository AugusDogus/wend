package dev.augie.wend;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;

/**
 * Paints one corner over a separate surface (Maps' or the video's), without covering its touch
 * area: what is behind Wend there, the still gradient or the moving background's own pixels at
 * that spot, and over them the glass of the card the surface sits in, if any. Given a radius, the
 * corner left open is its parent's {@link Squircle} corner; without one, a circle as big as this view.
 */
final class MapCornerMask extends View implements MovingBackground.Watcher {
    enum Corner {
        TOP_LEFT(Gravity.TOP | Gravity.LEFT), BOTTOM_LEFT(Gravity.BOTTOM | Gravity.LEFT),
        TOP_RIGHT(Gravity.TOP | Gravity.RIGHT), BOTTOM_RIGHT(Gravity.BOTTOM | Gravity.RIGHT);
        final int gravity;
        Corner(int gravity) { this.gravity = gravity; }
    }

    private final Corner corner;
    private final View anchor;
    private final Path cutout = new Path();
    private final Drawable wallpaper = Ui.wallpaper();
    private final int[] location = new int[2], behind = new int[2];
    /** The moving background under Wend, or null where only the still gradient is behind. */
    private final MovingBackground background;
    private final Paint pixels = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Matrix placed = new android.graphics.Matrix();
    private android.graphics.BitmapShader shader;
    private android.graphics.Bitmap shaded;
    private final Rect area = new Rect();
    private final RectF at = new RectF();
    /** The parent's corner radius in pixels, or 0 for a circle as big as this view. */
    private final float radius;
    /** The glass the surface sits in, painted over what is behind, or null for none. */
    private final java.util.function.IntSupplier glass;
    private final Paint over = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path();
    private final RectF parentRect = new RectF();
    /** The parent's size and this view's place in it that {@link #cutout} was made for. */
    private int shapeWidth = -1, shapeHeight = -1, shapeLeft, shapeTop;

    MapCornerMask(Context context, Corner corner) {
        this(context, corner, null, null, 0, null);
    }

    MapCornerMask(Context context, Corner corner, View anchor) {
        this(context, corner, anchor, null, 0, null);
    }

    /**
     * @param radius the parent's continuous corner radius, in pixels
     * @param glass the color of the card glass between the background and the surface, or null
     */
    MapCornerMask(Context context, Corner corner, View anchor, MovingBackground background, float radius,
            java.util.function.IntSupplier glass) {
        super(context);
        this.corner = corner;
        this.anchor = anchor;
        this.background = background;
        this.radius = radius;
        this.glass = glass;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** @return how big a mask for a corner of {@code radius} must be: as far as the continuous curve reaches */
    static int size(float radius) { return (int) Math.ceil((1 + Squircle.SMOOTHING) * radius) + 1; }

    @Override public void frame() { invalidate(); }

    @Override protected void onDetachedFromWindow() {
        if (background != null) background.probe(this, new Rect());
        super.onDetachedFromWindow();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        if (this.radius > 0) return;
        float radius = Math.min(width, height);
        boolean left = corner == Corner.TOP_LEFT || corner == Corner.BOTTOM_LEFT;
        boolean top = corner == Corner.TOP_LEFT || corner == Corner.TOP_RIGHT;
        float cx = left ? radius : 0;
        float cy = top ? radius : 0;
        Path circle = new Path();
        circle.addOval(new RectF(cx - radius, cy - radius, cx + radius, cy + radius), Path.Direction.CW);
        cutout.reset();
        cutout.addRect(0, 0, width, height, Path.Direction.CW);
        cutout.op(circle, Path.Op.DIFFERENCE);
    }

    /** The parent's squircle, less this view's square, in this view's coordinates. */
    private void shapeCutout() {
        View parent = (View) getParent();
        if (radius <= 0 || parent == null) return;
        int w = parent.getWidth(), h = parent.getHeight();
        if (w == shapeWidth && h == shapeHeight && getLeft() == shapeLeft && getTop() == shapeTop) return;
        shapeWidth = w;
        shapeHeight = h;
        shapeLeft = getLeft();
        shapeTop = getTop();
        parentRect.set(-getLeft(), -getTop(), w - getLeft(), h - getTop());
        Squircle.path(parentRect, radius, radius, radius, radius, shape);
        cutout.reset();
        cutout.addRect(0, 0, getWidth(), getHeight(), Path.Direction.CW);
        cutout.op(shape, Path.Op.DIFFERENCE);
    }

    @Override protected void onDraw(Canvas canvas) {
        shapeCutout();
        if (background != null && drawBackground(canvas)) {
            paintGlass(canvas);
            return;
        }
        if (anchor == null) getLocationInWindow(location);
        else getLocationOnScreen(location);
        View root = anchor == null ? getRootView() : anchor;
        wallpaper.setBounds(-location[0], -location[1], root.getWidth() - location[0], root.getHeight() - location[1]);
        int save = canvas.save();
        canvas.clipPath(cutout);
        wallpaper.draw(canvas);
        canvas.restoreToCount(save);
        paintGlass(canvas);
    }

    private void paintGlass(Canvas canvas) {
        if (glass == null) return;
        over.setColor(glass.getAsInt());
        canvas.drawPath(cutout, over);
    }

    /** @return whether the moving background's pixels were drawn here; until its first frame they are not */
    private boolean drawBackground(Canvas canvas) {
        getLocationInWindow(location);
        background.getLocationInWindow(behind);
        int x = location[0] - behind[0], y = location[1] - behind[1];
        area.set(x, y, x + getWidth(), y + getHeight());
        background.probe(this, area);
        MovingBackground.Pixels shown = background.probed(this);
        if (shown == null) return false;
        at.set(shown.at);
        at.offset(-x, -y);
        // Drawn through the cutout as a shader, so the curve's edge is antialiased (a clip is not).
        if (shader == null || shaded != shown.bitmap) {
            shaded = shown.bitmap;
            shader = new android.graphics.BitmapShader(shown.bitmap, android.graphics.Shader.TileMode.CLAMP,
                    android.graphics.Shader.TileMode.CLAMP);
            pixels.setShader(shader);
        }
        placed.setRectToRect(new RectF(0, 0, shown.bitmap.getWidth(), shown.bitmap.getHeight()), at,
                android.graphics.Matrix.ScaleToFit.FILL);
        shader.setLocalMatrix(placed);
        canvas.drawPath(cutout, pixels);
        return true;
    }
}
