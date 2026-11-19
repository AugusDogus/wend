package dev.augie.wend;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.util.Log;
import android.view.Choreographer;
import android.view.TextureView;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/**
 * Wend's home background: NEAT's default animated gradient ({@link NeatScene}). OpenGL draws it on
 * its own thread at a quarter of the view's size (soft gradients lose nothing when the view scales
 * them up) and at most {@link #FPS} frames a second, only while {@link #active}. Without OpenGL the
 * view stays transparent, and whatever is behind it shows.
 *
 * <p>Views that must look like the background where they cover another surface (the corners over
 * Maps' panel, {@link MapCornerMask}) ask for its pixels there ({@link #probe}): each frame copies
 * those few pixels, and the view draws them scaled as this view does. Glass cards are frosted here
 * ({@link #frost}): the background is drawn blurred within their shapes ({@link FrostPass}).
 */
final class MovingBackground extends TextureView implements TextureView.SurfaceTextureListener {
    interface Watcher {
        /** A new frame shows; {@link #probed} has its pixels. Main thread. */
        void frame();
    }

    static final int FPS = 30, SCALE = 4;

    /** Pixels of one probe, with where they belong in this view's pixels and the frame they are from. */
    static final class Pixels {
        final Bitmap bitmap;
        final RectF at;
        /** The frame's presentation time, which the view's texture reports once it shows that frame. */
        final long frame;

        Pixels(Bitmap bitmap, RectF at, long frame) {
            this.bitmap = bitmap;
            this.at = at;
            this.frame = frame;
        }
    }

    /** How many recent frames' pixels are kept, so a probe can match the frame on screen. */
    private static final int KEPT_FRAMES = 4;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<Watcher, Rect> probes = new HashMap<>();
    /** The frosted shapes, in this view's pixels, by who asked. */
    private final Map<Object, android.graphics.Path> frosted = new HashMap<>();
    private final Map<Watcher, java.util.ArrayDeque<Pixels>> probed = new HashMap<>();
    private Renderer renderer;
    private boolean active;

    MovingBackground(Context context) {
        super(context);
        setSurfaceTextureListener(this);
    }

    /** Whether the background moves: only while Wend shows. */
    void active(boolean now) {
        active = now;
        if (renderer != null) renderer.active(now);
    }

    /**
     * Copies the background's pixels under {@code area} (this view's pixels) for {@code watcher}
     * with each frame, from now on; an empty area stops it.
     */
    void probe(Watcher watcher, Rect area) {
        Rect was = probes.get(watcher);
        if (area.isEmpty()) {
            if (probes.remove(watcher) != null) probed.remove(watcher);
        } else if (!area.equals(was)) {
            probes.put(watcher, new Rect(area));
        } else {
            return;
        }
        if (renderer != null) renderer.probes(bufferProbes());
    }

    /**
     * Draws the background frosted within {@code shape} (this view's pixels) for {@code owner}, in
     * place of its previous shape; null stops it.
     */
    void frost(Object owner, android.graphics.Path shape) {
        if (shape == null) {
            if (frosted.remove(owner) == null) return;
        } else {
            frosted.put(owner, new android.graphics.Path(shape));
        }
        if (renderer != null) renderer.frost(mask());
    }

    /** The frosted shapes at the buffer's size, white where frosted; null with none. */
    private Bitmap mask() {
        if (frosted.isEmpty() || getWidth() == 0) return null;
        Bitmap mask = Bitmap.createBitmap(scaled(getWidth()), scaled(getHeight()), Bitmap.Config.ALPHA_8);
        android.graphics.Canvas canvas = new android.graphics.Canvas(mask);
        canvas.scale(mask.getWidth() / (float) getWidth(), mask.getHeight() / (float) getHeight());
        android.graphics.Paint fill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        for (android.graphics.Path shape : frosted.values()) canvas.drawPath(shape, fill);
        return mask;
    }

    /**
     * @return the pixels copied for {@code watcher} from the frame this view shows now (or the
     *     newest before it), so a probe never runs a frame ahead of the background around it; null
     *     before the first frame or without OpenGL
     */
    Pixels probed(Watcher watcher) {
        java.util.ArrayDeque<Pixels> kept = probed.get(watcher);
        if (kept == null || kept.isEmpty()) return null;
        SurfaceTexture texture = getSurfaceTexture();
        long shown = texture == null ? Long.MAX_VALUE : texture.getTimestamp();
        Pixels best = null;
        for (Pixels pixels : kept) {
            if (pixels.frame <= shown && (best == null || pixels.frame > best.frame)) best = pixels;
        }
        return best != null ? best : kept.peekFirst();
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
        texture.setDefaultBufferSize(scaled(width), scaled(height));
        renderer = new Renderer(texture, width, height, this::delivered);
        renderer.probes(bufferProbes());
        renderer.frost(mask());
        renderer.active(active);
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) {
        texture.setDefaultBufferSize(scaled(width), scaled(height));
        if (renderer != null) {
            renderer.resize(width, height);
            renderer.frost(mask());
        }
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        if (renderer != null) renderer.quit();
        renderer = null;
        probed.clear();
        return true;
    }

    /** This view now shows a newer frame: the probes redraw to match it. */
    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {
        for (Watcher watcher : new ArrayList<>(probes.keySet())) watcher.frame();
    }

    /** A frame was drawn with these probes' pixels; it shows with a coming frame of this view. Main thread. */
    private void delivered(Map<Watcher, Pixels> pixels) {
        for (Map.Entry<Watcher, Pixels> entry : pixels.entrySet()) {
            java.util.ArrayDeque<Pixels> kept = probed.get(entry.getKey());
            if (kept == null) probed.put(entry.getKey(), kept = new java.util.ArrayDeque<>());
            kept.addFirst(entry.getValue());
            while (kept.size() > KEPT_FRAMES) kept.removeLast();
        }
        for (Watcher watcher : new ArrayList<>(pixels.keySet())) {
            if (probes.containsKey(watcher)) watcher.frame();
        }
    }

    private Map<Watcher, Rect> bufferProbes() {
        Map<Watcher, Rect> out = new HashMap<>();
        for (Map.Entry<Watcher, Rect> entry : probes.entrySet()) out.put(entry.getKey(), bufferRect(entry.getValue()));
        return out;
    }

    static int scaled(int size) { return Math.max(1, size / SCALE); }

    /**
     * @return the buffer's pixels under {@code area} (this view's pixels), with one more on each
     *     side so the copy scales up as this view does, up to its edges
     */
    static Rect bufferRect(Rect area) {
        return new Rect(Math.max(0, area.left / SCALE - 1), Math.max(0, area.top / SCALE - 1),
                (area.right + SCALE - 1) / SCALE + 1, (area.bottom + SCALE - 1) / SCALE + 1);
    }

    /** @return where the buffer's pixels {@code pixels} show in this view's pixels */
    static RectF viewRect(Rect pixels) {
        return new RectF(pixels.left * SCALE, pixels.top * SCALE, pixels.right * SCALE, pixels.bottom * SCALE);
    }

    /** @return whether a frame {@code sinceLastNanos} after the last one is due at {@link #FPS} */
    static boolean due(long sinceLastNanos) {
        // A little early is fine: vsync comes in steps, and waiting a whole one halves the rate.
        return sinceLastNanos >= 1_000_000_000L / FPS - 4_000_000L;
    }

    interface Delivery { void delivered(Map<Watcher, Pixels> pixels); }

    /** Draws the scene on its own thread, frame by frame with the display while active. */
    private final class Renderer implements Choreographer.FrameCallback {
        private final HandlerThread thread = new HandlerThread("Wend-background", Process.THREAD_PRIORITY_DISPLAY);
        private final Handler handler;
        private final SurfaceTexture texture;
        private final Delivery delivery;
        private final NeatScene scene = new NeatScene();
        private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
        private EGLContext context = EGL14.EGL_NO_CONTEXT;
        private EGLSurface surface = EGL14.EGL_NO_SURFACE;
        private Map<Watcher, Rect> probes = new HashMap<>();
        private final FrostPass frost = new FrostPass();
        /** The view's size, which NEAT lays its picture out for, and the buffer's, a quarter of it. */
        private int viewWidth, viewHeight, width, height;
        private boolean active, scheduled, failed, ready;
        /** The animation's own clock, in seconds while active, and when the last frame was drawn. */
        private float seconds;
        private long lastFrame, frames;

        Renderer(SurfaceTexture texture, int viewWidth, int viewHeight, Delivery delivery) {
            this.texture = texture;
            size(viewWidth, viewHeight);
            this.delivery = delivery;
            thread.start();
            handler = new Handler(thread.getLooper());
            handler.post(this::start);
        }

        void active(boolean now) {
            handler.post(() -> {
                active = now;
                lastFrame = 0;
                if (now) schedule();
                else draw(); // A paused background keeps a frame, drawn once if none was yet.
            });
        }

        void frost(Bitmap mask) {
            handler.post(() -> {
                frost.mask(mask);
                if (!active) draw();
            });
        }

        void probes(Map<Watcher, Rect> now) {
            handler.post(() -> {
                probes = now;
                if (!active) draw();
            });
        }

        void resize(int viewWidth, int viewHeight) {
            handler.post(() -> {
                size(viewWidth, viewHeight);
                draw();
            });
        }

        private void size(int viewWidth, int viewHeight) {
            this.viewWidth = viewWidth;
            this.viewHeight = viewHeight;
            width = scaled(viewWidth);
            height = scaled(viewHeight);
        }

        void quit() {
            handler.post(() -> {
                active = false;
                Choreographer.getInstance().removeFrameCallback(this);
                if (display != EGL14.EGL_NO_DISPLAY) {
                    if (ready) {
                        scene.release();
                        frost.release();
                    }
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                    if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface);
                    if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
                    EGL14.eglTerminate(display);
                }
                display = EGL14.EGL_NO_DISPLAY;
                surface = EGL14.EGL_NO_SURFACE;
            });
            thread.quitSafely();
        }

        private void schedule() {
            if (scheduled || failed || !active) return;
            scheduled = true;
            Choreographer.getInstance().postFrameCallback(this);
        }

        @Override public void doFrame(long frameNanos) {
            scheduled = false;
            if (!active || failed) return;
            long since = lastFrame == 0 ? Long.MAX_VALUE : frameNanos - lastFrame;
            if (due(since)) {
                if (lastFrame != 0) seconds += Math.min(since, 100_000_000L) / 1e9f;
                lastFrame = frameNanos;
                draw();
            }
            schedule();
        }

        private void start() {
            try {
                display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
                int[] version = new int[2];
                if (!EGL14.eglInitialize(display, version, 0, version, 1)) throw new IllegalStateException("eglInitialize");
                EGLConfig[] configs = new EGLConfig[1];
                int[] found = new int[1];
                int[] wanted = {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                        EGL14.EGL_DEPTH_SIZE, 16, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE};
                if (!EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, found, 0) || found[0] == 0) {
                    throw new IllegalStateException("No OpenGL ES 2 configuration");
                }
                context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                        new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
                surface = EGL14.eglCreateWindowSurface(display, configs[0], texture, new int[]{EGL14.EGL_NONE}, 0);
                if (context == EGL14.EGL_NO_CONTEXT || surface == EGL14.EGL_NO_SURFACE
                        || !EGL14.eglMakeCurrent(display, surface, surface, context)) {
                    throw new IllegalStateException("EGL error 0x" + Integer.toHexString(EGL14.eglGetError()));
                }
                scene.init();
                frost.init();
                ready = true;
                draw();
            } catch (RuntimeException error) {
                failed = true;
                Log.w("Wend", "The moving background could not start; Wend shows its still gradient instead", error);
            }
        }

        private void draw() {
            if (failed || !ready || surface == EGL14.EGL_NO_SURFACE) return;
            // The view may hand back its buffer at full size (as after Wend shows again): ask for a
            // quarter again, and draw this frame at whatever size the buffer has.
            int[] size = new int[1];
            EGL14.eglQuerySurface(display, surface, EGL14.EGL_WIDTH, size, 0);
            int bufferWidth = size[0];
            EGL14.eglQuerySurface(display, surface, EGL14.EGL_HEIGHT, size, 0);
            int bufferHeight = size[0];
            if (bufferWidth > 0 && bufferHeight > 0 && (bufferWidth != width || bufferHeight != height)) {
                texture.setDefaultBufferSize(width, height);
            }
            if (bufferWidth <= 0 || bufferHeight <= 0) {
                bufferWidth = width;
                bufferHeight = height;
            }
            if (frost.active()) {
                frost.begin(bufferWidth, bufferHeight);
                scene.draw(bufferWidth, bufferHeight, viewWidth, viewHeight, seconds);
                frost.finish();
            } else {
                scene.draw(bufferWidth, bufferHeight, viewWidth, viewHeight, seconds);
            }
            // Each frame carries its own time, which the view's texture reports once it shows it.
            long frame = ++frames;
            android.opengl.EGLExt.eglPresentationTimeANDROID(display, surface, frame);
            Map<Watcher, Pixels> copied = new HashMap<>();
            // Probes are in quarter-size pixels; only a buffer of that size can serve them.
            boolean quarter = bufferWidth == width && bufferHeight == height;
            for (Map.Entry<Watcher, Rect> probe : quarter ? probes.entrySet() : new HashMap<Watcher, Rect>().entrySet()) {
                Rect pixels = new Rect(probe.getValue());
                if (!pixels.intersect(0, 0, width, height)) continue;
                copied.put(probe.getKey(), new Pixels(read(pixels), viewRect(pixels), frame));
            }
            if (!EGL14.eglSwapBuffers(display, surface)) {
                failed = true;
                Log.w("Wend", "The moving background stopped (EGL error 0x" + Integer.toHexString(EGL14.eglGetError())
                        + "); Wend shows its last frame");
                return;
            }
            if (!copied.isEmpty()) main.post(() -> delivery.delivered(copied));
        }

        /** @return the frame's pixels in {@code area}, counted from the buffer's top as views count them */
        private Bitmap read(Rect area) {
            return Bitmap.createBitmap(pixels(area), area.width(), area.height(), Bitmap.Config.ARGB_8888);
        }

        private int[] pixels(Rect area) {
            int w = area.width(), h = area.height();
            ByteBuffer rgba = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
            GLES20.glReadPixels(area.left, height - area.bottom, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, rgba);
            int[] argb = new int[w * h];
            for (int row = 0; row < h; row++) {
                for (int column = 0; column < w; column++) {
                    int at = ((h - 1 - row) * w + column) * 4; // OpenGL's rows go up.
                    argb[row * w + column] = 0xFF000000 | (rgba.get(at) & 0xff) << 16 | (rgba.get(at + 1) & 0xff) << 8
                            | (rgba.get(at + 2) & 0xff);
                }
            }
            return argb;
        }
    }
}
