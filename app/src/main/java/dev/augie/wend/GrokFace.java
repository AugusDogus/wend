package dev.augie.wend;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Path;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import app.cash.quickjs.QuickJs;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.GZIPInputStream;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Grok Bot's own face engine, run in Wend. The Grok bridge makes it from Grok Bot's installed
 * bundle (its worklets and what they hold, as one script) whenever Grok Bot changes, and hands it
 * to Wend ({@link #store}); Wend keeps it in its files, never in its APK. One face runs the script
 * in QuickJS on its own thread, 30 frames a second, through the script's {@code GrokFace} API, and
 * hands each frame's layers (SVG paths in pixels, with their paint) to the main thread.
 */
final class GrokFace {
    private static final String TAG = "Wend", SCRIPT = "grok-face.js", VERSION = "grok-face.version";
    private static final long FRAME_MS = 33;
    private static final List<Runnable> changes = new ArrayList<>();

    /** One filled shape of a frame, drawn in order. */
    static final class Layer {
        final Path path;
        final int color;
        final Matrix matrix;

        Layer(Path path, int color, Matrix matrix) {
            this.path = path;
            this.color = color;
            this.matrix = matrix;
        }
    }

    interface Frames {
        /** A new frame, main thread. */
        void frame(List<Layer> layers);
    }

    private final Handler worker, main = new Handler(Looper.getMainLooper());
    private final HandlerThread thread;
    private final Frames frames;
    private QuickJs js;
    private int face = -1;
    private long last;
    private boolean running;

    private GrokFace(Context context, String shape, String color, String seed, int sizePx, Frames frames) throws IOException {
        this.frames = frames;
        String script = new String(Files.readAllBytes(new File(context.getFilesDir(), SCRIPT).toPath()), StandardCharsets.UTF_8);
        thread = new HandlerThread("grok-face");
        thread.start();
        worker = new Handler(thread.getLooper());
        worker.post(() -> {
            try {
                js = QuickJs.create();
                js.evaluate(script, SCRIPT);
                face = ((Number) js.evaluate("GrokFace.create(" + JSONObject.quote(shape) + "," + JSONObject.quote(color) + ","
                        + JSONObject.quote(seed) + "," + sizePx + ")", "create")).intValue();
            } catch (RuntimeException broken) {
                Log.w(TAG, "Grok Bot's face engine did not start (" + shape + ", " + color + "); the call card shows the bot still", broken);
                release();
            }
        });
    }

    /** A running face for this bot, or null when Grok Bot's engine is not made yet or cannot be read. */
    static GrokFace start(Context context, String shape, String color, String seed, int sizePx, Frames frames) {
        if (!new File(context.getFilesDir(), SCRIPT).isFile()) return null;
        try { return new GrokFace(context, shape, color, seed, sizePx, frames); }
        catch (IOException unreadable) {
            Log.w(TAG, "Could not read Grok Bot's face engine from Wend's files; the call card shows the bot still", unreadable);
            return null;
        }
    }

    /** One of the engine's states: idle, listening, thinking, working, resting. */
    void state(String state) {
        worker.post(() -> {
            if (js == null || face < 0) return;
            try { js.evaluate("GrokFace.setState(" + face + "," + JSONObject.quote(state) + ")", "state"); }
            catch (RuntimeException broken) { Log.w(TAG, "Grok Bot's face engine refused the state " + state, broken); }
        });
    }

    /** Frames come until {@link #pause} or {@link #release}. */
    void resume() {
        worker.post(() -> {
            if (running) return;
            running = true;
            last = SystemClock.uptimeMillis();
            worker.post(tick);
        });
    }

    void pause() { worker.post(() -> running = false); }

    void release() {
        worker.post(() -> {
            running = false;
            if (js != null) {
                try { if (face >= 0) js.evaluate("GrokFace.destroy(" + face + ")", "destroy"); }
                catch (RuntimeException ignored) { /* closing anyway */ }
                js.close();
                js = null;
            }
            thread.quitSafely();
        });
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running || js == null || face < 0) return;
            long now = SystemClock.uptimeMillis();
            try {
                Object json = js.evaluate("GrokFace.frame(" + face + "," + (now - last) + ")", "frame");
                List<Layer> layers = layers(String.valueOf(json));
                main.post(() -> frames.frame(layers));
            } catch (RuntimeException | JSONException broken) {
                Log.w(TAG, "Grok Bot's face engine failed a frame; its face stops", broken);
                running = false;
                return;
            }
            last = now;
            worker.postAtTime(this, now + FRAME_MS);
        }
    };

    /** A frame's {@code {"layers":[{"d","fill","opacity","transform"}]}} as paths with their paint. */
    static List<Layer> layers(String json) throws JSONException {
        JSONArray layers = new JSONObject(json).getJSONArray("layers");
        List<Layer> out = new ArrayList<>(layers.length());
        for (int i = 0; i < layers.length(); i++) {
            JSONObject layer = layers.getJSONObject(i);
            int color = Color.parseColor(layer.optString("fill", "#FFFFFF"));
            int alpha = Math.round(255 * (float) layer.optDouble("opacity", 1));
            color = (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, alpha)) << 24);
            JSONArray t = layer.optJSONArray("transform");
            Matrix matrix = null;
            if (t != null && t.length() == 6) {
                matrix = new Matrix();
                matrix.setValues(new float[]{(float) t.getDouble(0), (float) t.getDouble(2), (float) t.getDouble(4),
                        (float) t.getDouble(1), (float) t.getDouble(3), (float) t.getDouble(5), 0, 0, 1});
            }
            out.add(new Layer(SvgPath.parse(layer.getString("d")), color, matrix));
        }
        return Collections.unmodifiableList(out);
    }

    /** Which Grok Bot bundle the stored engine was made from, or null for none. */
    static String version(Context context) {
        try { return new String(Files.readAllBytes(new File(context.getFilesDir(), VERSION).toPath()), StandardCharsets.UTF_8); }
        catch (IOException none) { return null; }
    }

    /** Keeps the engine the bridge made from Grok Bot's bundle {@code version}, gzipped, in place of the last. */
    static void store(Context context, String version, byte[] gzip) {
        if (version == null || gzip == null) throw new IllegalArgumentException("A Grok face engine needs its bundle version and its gzipped script; none was stored");
        try {
            byte[] script = gunzip(gzip);
            File dir = context.getFilesDir(), temp = new File(dir, SCRIPT + ".new");
            try (FileOutputStream out = new FileOutputStream(temp)) { out.write(script); }
            if (!temp.renameTo(new File(dir, SCRIPT))) throw new IOException("Could not move " + temp + " into place");
            try (FileOutputStream out = new FileOutputStream(new File(dir, VERSION))) { out.write(version.getBytes(StandardCharsets.UTF_8)); }
            Log.i(TAG, "Grok Bot's face engine stored from its bundle " + version + " (" + script.length + " bytes)");
        } catch (IOException failed) {
            throw new IllegalStateException("Could not store Grok Bot's face engine (bundle " + version + "); Wend keeps the last one, if any", failed);
        }
        new Handler(Looper.getMainLooper()).post(() -> { for (Runnable change : new ArrayList<>(changes)) change.run(); });
    }

    /** {@code change} runs on the main thread when a new engine is stored. */
    static void listen(Runnable change) { changes.add(change); }

    static void stop(Runnable change) { changes.remove(change); }

    private static byte[] gunzip(byte[] gzip) throws IOException {
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(gzip)); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }
}
