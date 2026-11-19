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
 * Paints one corner over ActivityView's separate surface, without covering its touch area: what is
 * behind Wend there, the still gradient or the moving background's own pixels at that spot.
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
    private final Paint pixels = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect area = new Rect();
    private final RectF at = new RectF();

    MapCornerMask(Context context, Corner corner) {
        this(context, corner, null, null);
    }

    MapCornerMask(Context context, Corner corner, View anchor) {
        this(context, corner, anchor, null);
    }

    MapCornerMask(Context context, Corner corner, View anchor, MovingBackground background) {
        super(context);
        this.corner = corner;
        this.anchor = anchor;
        this.background = background;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override public void frame() { invalidate(); }

    @Override protected void onDetachedFromWindow() {
        if (background != null) background.probe(this, new Rect());
        super.onDetachedFromWindow();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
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

    @Override protected void onDraw(Canvas canvas) {
        if (background != null && drawBackground(canvas)) return;
        if (anchor == null) getLocationInWindow(location);
        else getLocationOnScreen(location);
        View root = anchor == null ? getRootView() : anchor;
        wallpaper.setBounds(-location[0], -location[1], root.getWidth() - location[0], root.getHeight() - location[1]);
        int save = canvas.save();
        canvas.clipPath(cutout);
        wallpaper.draw(canvas);
        canvas.restoreToCount(save);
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
        int save = canvas.save();
        canvas.clipPath(cutout);
        canvas.drawBitmap(shown.bitmap, null, at, pixels);
        canvas.restoreToCount(save);
        return true;
    }
}
