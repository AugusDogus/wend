package dev.augie.wend.mapsbridge;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import java.lang.ref.WeakReference;

/**
 * The frosted map under Wend's own glass where it lies over Maps' card (a dock, a trip, a clock):
 * Wend draws its glass's tint and edge, and this draws, in Maps' window, the blurred map
 * ({@link MapFrost}) in each piece's shape. It is the last of Maps' views, as the map's surface
 * clears the window where it shows, and what Maps draws there is under Wend's glass anyway; so Wend's glass over the map is the same
 * glass as Maps' styled panels and as Wend's cards over its background.
 *
 * <p>Wend tells where its pieces are, in the card's pixels from its top left, and how they move:
 * each from one rounded rectangle and opacity to another over a time on the uptime clock both
 * processes share, so the frost moves with Wend's views. Only in Wend's card; fullscreen, there is
 * none of Wend's glass over Maps.
 */
final class WendGlass extends View {
    static final String ACTION = "dev.augie.wend.mapsbridge.GLASS";
    private static final String SENDERS = "android.permission.MANAGE_ACTIVITY_STACKS";
    /** Floats a piece: from (l, t, r, b), to (l, t, r, b), from and to opacity, corner radius, delay and duration in ms, curve. */
    static final int STRIDE = 14;
    private static final PathInterpolator MOVE = new PathInterpolator(0.65f, 0, 0.35f, 1), EASE_OUT = new PathInterpolator(0.23f, 1, 0.32f, 1);

    private static float[] pieces = new float[0];
    private static long start;
    private static WeakReference<WendGlass> shown = new WeakReference<>(null);

    /** What {@link MapFrost} draws for, and invalidates as new frames of the map are copied. */
    private final Drawable shape = new Drawable() {
        @Override public void draw(Canvas canvas) { }
        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter filter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    };
    private final Path path = new Path();
    private final RectF rect = new RectF();

    private WendGlass(Context context) {
        super(context);
        shape.setCallback(this);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    static void install(Application maps) {
        maps.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                float[] told = intent.getFloatArrayExtra("pieces");
                pieces = told == null || told.length % STRIDE != 0 ? new float[0] : told;
                start = intent.getLongExtra("start", SystemClock.uptimeMillis());
                WendGlass glass = shown.get();
                if (glass != null) glass.postInvalidateOnAnimation();
            }
        }, new IntentFilter(ACTION), SENDERS, new Handler(Looper.getMainLooper()));
    }

    /** Puts the glass last in Maps' content; each of Maps' layouts. */
    static void attach(View root) {
        ViewGroup content = root.findViewById(android.R.id.content);
        if (content == null) return;
        WendGlass glass = shown.get();
        if (glass == null || glass.getContext() != root.getContext()) {
            glass = new WendGlass(root.getContext());
            shown = new WeakReference<>(glass);
        }
        if (glass.getParent() != content || content.indexOfChild(glass) != content.getChildCount() - 1) {
            if (glass.getParent() instanceof ViewGroup) ((ViewGroup) glass.getParent()).removeView(glass);
            content.addView(glass, new ViewGroup.LayoutParams(-1, -1));
        }
    }

    /** Maps' sheet over the card's foot moved: the frost is cut at its edge again. */
    static void edgeMoved() {
        WendGlass glass = shown.get();
        if (glass != null) glass.invalidate();
    }

    @Override protected boolean verifyDrawable(Drawable who) { return who == shape || super.verifyDrawable(who); }

    @Override protected void onDraw(Canvas canvas) {
        float[] now = pieces;
        if (now.length == 0) return;
        android.view.WindowInsets insets = getRootWindowInsets();
        if (insets != null && insets.getSystemWindowInsetTop() > 0) return;
        int[] at = new int[2];
        getLocationInWindow(at);
        long t = SystemClock.uptimeMillis() - start;
        boolean moving = false;
        // Wend's glass is behind Maps' own sheet: none of its frost shows below the sheet's edge.
        int edge = PanelStyle.sheetEdge;
        canvas.save();
        if (edge >= 0) canvas.clipRect(0, 0, getWidth(), edge - at[1]);
        for (int i = 0; i + STRIDE <= now.length; i += STRIDE) {
            long delay = (long) now[i + 11], duration = Math.max(1, (long) now[i + 12]);
            float f = Math.max(0, Math.min(1, (t - delay) / (float) duration));
            if (f < 1) moving = true;
            float e = (now[i + 13] == 1 ? EASE_OUT : MOVE).getInterpolation(f);
            float alpha = now[i + 8] + (now[i + 9] - now[i + 8]) * e;
            if (alpha <= 0) continue;
            // The card's top left is the window's: the card shows Maps' display from its top left.
            rect.set(lerp(now[i], now[i + 4], e) - at[0], lerp(now[i + 1], now[i + 5], e) - at[1],
                    lerp(now[i + 2], now[i + 6], e) - at[0], lerp(now[i + 3], now[i + 7], e) - at[1]);
            PanelStyle.squircle(rect, now[i + 10], path);
            int save = alpha < 1 ? canvas.saveLayerAlpha(rect, Math.round(alpha * 255)) : canvas.save();
            MapFrost.draw(canvas, shape, path);
            canvas.restoreToCount(save);
        }
        canvas.restore();
        if (moving) postInvalidateOnAnimation();
    }

    private static float lerp(float a, float b, float f) { return a + (b - a) * f; }
}
