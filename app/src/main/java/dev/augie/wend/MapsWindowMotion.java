package dev.augie.wend;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

/**
 * Tells Maps (its Wend module) how its window is about to grow or shrink, so the glass Maps draws
 * at its bottom and right edges rides the window's edges instead of being cut off by them. The
 * window is Maps' surface cropped from its top left at pixel scale one, {@code from} to {@code to}
 * in size. Without the module nothing listens and Maps animates as before.
 */
final class MapsWindowMotion {
    static final String ACTION = "dev.augie.wend.mapsbridge.WINDOW_MOTION";
    /** How long motion waits after it is told, so the message is in Maps before the motion is. */
    static final long LEAD_MS = 48;

    private MapsWindowMotion() { }

    /** The window will move from {@code from} to {@code to}; when, {@link #start} says. */
    static void prepare(Context context, int fromW, int fromH, int toW, int toH) {
        send(context, fromW, fromH, toW, toH, -1, 1, new float[4]);
    }

    /**
     * The window moves from {@code from} to {@code to} over {@code durationMs} (unscaled), eased by
     * the cubic {@code curve}, starting {@link #LEAD_MS} (scaled like animators) from now.
     *
     * @return the start delay to give the animator moving the window
     */
    static long start(Context context, int fromW, int fromH, int toW, int toH, long durationMs, float[] curve) {
        float scale = ValueAnimator.getDurationScale();
        send(context, fromW, fromH, toW, toH, SystemClock.uptimeMillis() + Math.round(LEAD_MS * scale),
                Math.round(durationMs * scale), curve);
        return LEAD_MS;
    }

    private static void send(Context context, int fromW, int fromH, int toW, int toH, long start, long duration, float[] curve) {
        context.sendBroadcast(new Intent(ACTION).setPackage(EmbeddedMaps.PACKAGE)
                .putExtra("from_w", fromW).putExtra("from_h", fromH).putExtra("to_w", toW).putExtra("to_h", toH)
                .putExtra("start", start).putExtra("duration", duration).putExtra("curve", curve));
    }
}
