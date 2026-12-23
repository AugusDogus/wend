package dev.augie.wend.mapsbridge;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Matrix;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;
import android.view.animation.PathInterpolator;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Keeps Maps' glass on the edges of its window while Wend grows Maps out of its card or shrinks
 * it back. Wend does that by cropping Maps' surface from its top left, at pixel scale one, while
 * Maps keeps the layout of the larger size: without help, what Maps places at its bottom and right
 * (the trip sheet, speed box, menu, compass) is cut off by the shrinking window and comes back
 * only when Maps lays out again at the end. Here those views ride the window's moving edges, and
 * the turn card moves up by the status bar's height as the window leaves fullscreen, so at the
 * card's size Maps' fullscreen layout already sits as its card layout does.
 *
 * <p>Wend says, by broadcast, the window's size before and after, and when its motion starts and
 * how it eases; it starts a few frames later, so the message is here before the motion is. Views
 * move by their animation matrix: no layout, nothing redrawn but where they are composited.
 */
final class WindowMotion {
    static final String ACTION = "dev.augie.wend.mapsbridge.WINDOW_MOTION";
    /** Where views sit: their edges follow the window's. */
    static final int TOP = 1, BOTTOM = 2, RIGHT = 4;
    /** Maps' frame shows a frame after Wend's crop: placed for one frame ahead. */
    private static final long AHEAD_MS = 16;
    /** How long the last shrunk layout is held for Maps to lay out at the new size, at most. */
    private static final long HOLD_MS = 1500;
    /** How long a change in the status bar's height above Maps takes to follow. */
    private static final long INSET_MS = 250;
    private static final String SENDERS = "android.permission.MANAGE_ACTIVITY_STACKS";

    private static final Map<View, Integer> anchored = new WeakHashMap<>();
    private static final Matrix offset = new Matrix();
    private static final PathInterpolator insetCurve = new PathInterpolator(.32f, .72f, 0, 1);
    private static View root;

    /** The motion now, or null: sizes in Maps' window, its start (uptime ms, or -1 until Wend says) and length. */
    private static float fromW, fromH, toW, toH;
    private static long start = -1, duration, ended, told;
    private static PathInterpolator curve;
    private static boolean moving;
    /** The root's size when the motion ended, to see Maps lay out again. */
    private static int endW, endH;

    /** The status bar's height over Maps now (the turn card moves up by it as the window shrinks). */
    private static int lastInset;
    /**
     * Where each view along the top was last laid out, and a jump of it easing out: the status bar
     * comes and goes as Maps moves between Wend's display and the main one, and what sits under it
     * eases to its new place instead of jumping.
     */
    private static final Map<View, Float> laidOutY = new WeakHashMap<>();
    private static final Map<View, float[]> easing = new WeakHashMap<>();
    /** Where views along the top belong in the window, for those {@link #place}d there. */
    private static final Map<View, Float> belongs = new WeakHashMap<>();

    private WindowMotion() { }

    /**
     * Where Maps' window shows now while Wend moves it: the crop's width and height in Maps'
     * pixels, its progress (0 to 1, eased), and whether it grows (toward the screen). Null while
     * the window stands still.
     */
    static final class Crop {
        final float width, height, progress;
        final boolean growing;

        Crop(float width, float height, float progress, boolean growing) {
            this.width = width;
            this.height = height;
            this.progress = progress;
            this.growing = growing;
        }
    }

    private static Crop crop;

    static Crop crop() { return crop; }

    /**
     * Whether Wend is shrinking Maps' window back into its card, from when it says so until Maps
     * has laid out at the card's size: Maps is styled for the card all that time, though it is
     * still laid out under the status bar on the screen.
     */
    static boolean returning() { return moving && (long) toW * toH < (long) fromW * fromH; }

    /** Called each frame the crop is applied, as {@link WendRow} rides it too. Main thread. */
    static Runnable followers;

    static void install(Application maps) {
        Handler main = new Handler(Looper.getMainLooper());
        maps.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                fromW = intent.getIntExtra("from_w", 0);
                fromH = intent.getIntExtra("from_h", 0);
                toW = intent.getIntExtra("to_w", 0);
                toH = intent.getIntExtra("to_h", 0);
                start = intent.getLongExtra("start", -1);
                duration = Math.max(1, intent.getLongExtra("duration", 1));
                float[] c = intent.getFloatArrayExtra("curve");
                curve = c != null && c.length == 4 ? new PathInterpolator(c[0], c[1], c[2], c[3]) : new PathInterpolator(.22f, 1, .36f, 1);
                ended = 0;
                told = SystemClock.uptimeMillis();
                moving = fromW > 0 && fromH > 0 && toW > 0 && toH > 0;
                frame();
                // Heading back to the card: Maps' card styling applies before the first frame of it.
                if (returning() && root != null) root.requestLayout();
            }
        }, new IntentFilter(ACTION), SENDERS, main);
    }

    /**
     * Each of Maps' layouts: the views whose edges follow the window's, with {@link #TOP},
     * {@link #BOTTOM} and {@link #RIGHT}, and the root. Main thread.
     */
    static void anchor(View rootView, Map<View, Integer> views, int topInset) {
        root = rootView;
        for (View view : anchored.keySet()) if (!views.containsKey(view)) view.setAnimationMatrix(null);
        anchored.clear();
        anchored.putAll(views);
        lastInset = topInset;
        long now = SystemClock.uptimeMillis();
        for (Map.Entry<View, Integer> entry : views.entrySet()) {
            if ((entry.getValue() & TOP) == 0) continue;
            View view = entry.getKey();
            float y = restingY(view), shift = easingShift(view, now);
            Float before = laidOutY.put(view, y);
            if (before != null && Math.abs(before - y) > 1 && !moving) easing.put(view, new float[]{before - y + shift, now});
        }
        frame();
    }

    /**
     * {@code view} belongs at {@code y} in the window. Maps can lay it out elsewhere for a pass or
     * more, as the status bar comes, until its margins catch up: it is drawn where it belongs, and
     * eases there and nowhere else.
     */
    static void place(View view, float y) { belongs.put(view, y); }

    /** Where {@code view} belongs, or else is laid out. */
    private static float restingY(View view) {
        Float y = belongs.get(view);
        return y == null ? laidOutY(view) : y;
    }

    /** Where {@code view} is laid out in its window, its translations in but not its animation matrix. */
    private static float laidOutY(View view) {
        float y = 0;
        for (View at = view; at != null; at = at.getParent() instanceof View ? (View) at.getParent() : null) {
            y += at.getTop() + at.getTranslationY();
            if (at == root) break;
        }
        return y;
    }

    /** What is left of a jump of {@code view} easing out, or 0. */
    private static float easingShift(View view, long now) {
        float[] jump = easing.get(view);
        if (jump == null) return 0;
        float t = Math.min(1, (now - jump[1]) / INSET_MS);
        if (t >= 1) {
            easing.remove(view);
            return 0;
        }
        return jump[0] * (1 - insetCurve.getInterpolation(t));
    }

    private static boolean posted;

    private static void frame() {
        // Every time, also while the next frame is posted: what Maps just laid out elsewhere is
        // drawn this frame, and without its shift it would jump there and back.
        apply(SystemClock.uptimeMillis());
        if (!posted && (moving || !easing.isEmpty())) {
            posted = true;
            Choreographer.getInstance().postFrameCallback(nanos -> {
                posted = false;
                frame();
            });
        }
    }

    private static void apply(long now) {
        if (root == null) return;
        int w = root.getWidth(), h = root.getHeight();
        float dx = 0, dyBottom = 0, dyTop = 0;
        crop = null;
        // Told to wait for a start that never came: the motion was called off.
        if (moving && start < 0 && now - told > HOLD_MS) moving = false;
        if (moving) {
            float p = start < 0 ? 0 : curve.getInterpolation(Math.max(0, Math.min(1, (now + AHEAD_MS - start) / (float) duration)));
            if (start >= 0 && now + AHEAD_MS >= start + duration && ended == 0) {
                ended = now;
                endW = w;
                endH = h;
            }
            // Grown to Maps' own size, nothing is left to hold; shrunk, the last frame holds until
            // Maps lays out at the new size.
            boolean full = toW >= w && toH >= h;
            boolean relaidOut = ended != 0 && (full || w != endW || h != endH);
            if (relaidOut || ended != 0 && now - ended > HOLD_MS) {
                moving = false; // Maps has laid out at the new size (or will not): its own layout stands.
            } else {
                float cropW = fromW + (toW - fromW) * p, cropH = fromH + (toH - fromH) * p;
                crop = new Crop(cropW, cropH, p, (long) toW * toH > (long) fromW * fromH);
                // Only while Maps is laid out larger than the window shows it.
                if (cropW < w) dx = cropW - w;
                if (cropH < h) dyBottom = cropH - h;
                float smallest = Math.min(fromH, toH);
                if (lastInset > 0 && h > smallest && cropH < h) dyTop = -lastInset * Math.min(1, (h - cropH) / (h - smallest));
            }
        }
        if (followers != null) followers.run();
        for (Map.Entry<View, Integer> entry : anchored.entrySet()) {
            int at = entry.getValue();
            View view = entry.getKey();
            float x = (at & RIGHT) != 0 ? dx : 0;
            float y = (at & BOTTOM) != 0 ? dyBottom : (at & TOP) != 0 ? dyTop + easingShift(view, now) + restingY(view) - laidOutY(view) : 0;
            if (x == 0 && y == 0) {
                view.setAnimationMatrix(null);
            } else {
                offset.setTranslate(Math.round(x), Math.round(y));
                view.setAnimationMatrix(offset);
            }
        }
    }
}
