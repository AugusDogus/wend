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
 * in Hermes, the engine Grok Bot runs it in: {@code libfacepump.so}, an executable in Wend's
 * native libraries (built outside this repo), which serves the script's {@code GrokFace} API a
 * line at a time. Its thread asks for 30 frames a second and hands each one's layers (SVG paths in
 * pixels, with their paint) to the main thread.
 */
final class GrokFace {
    private static final String TAG = "Wend", SCRIPT = "grok-face.js", VERSION = "grok-face.version";
    private static final long FRAME_MS = 33;
    /** The engine's paper, which shows through as the eyes: white, as in Grok Bot and on CarPlay. */
    private static final String PAPER = "#FFFFFF";
    private static final List<Runnable> changes = new ArrayList<>();

    /**
     * One filled shape of a frame, drawn in order: in {@code matrix} (null for none), clipped to
     * {@code clip} (the body, for an eye; null for none) in the same matrix, and part of the head,
     * whose run of layers fades as one group.
     */
    static final class Layer {
        final Path path, clip;
        final int color;
        final Matrix matrix;
        final boolean head;

        Layer(Path path, int color, Matrix matrix, Path clip, boolean head) {
            this.path = path;
            this.color = color;
            this.matrix = matrix;
            this.clip = clip;
            this.head = head;
        }
    }

    /** A frame: its layers on a canvas placed {@code offset} pixels from the box's corner (it overhangs the box), and the head's opacity. */
    static final class Frame {
        final float offset, headOpacity;
        final List<Layer> layers;

        Frame(float offset, float headOpacity, List<Layer> layers) {
            this.offset = offset;
            this.headOpacity = headOpacity;
            this.layers = layers;
        }
    }

    interface Frames {
        /** A new frame, main thread. */
        void frame(Frame frame);
    }

    private final Handler worker, main = new Handler(Looper.getMainLooper());
    private final HandlerThread thread;
    private final Frames frames;
    private Process pump;
    private java.io.BufferedWriter requests;
    private java.io.BufferedReader replies;
    private boolean started;
    private long last;
    private boolean running;

    private GrokFace(Context context, String shape, String color, String seed, int sizePx, Frames frames) {
        this.frames = frames;
        File script = new File(context.getFilesDir(), SCRIPT);
        File runner = new File(context.getApplicationInfo().nativeLibraryDir, "libfacepump.so");
        thread = new HandlerThread("grok-face");
        thread.start();
        worker = new Handler(thread.getLooper());
        worker.post(() -> {
            try {
                if (!runner.canExecute()) throw new IOException("Wend has no face pump at " + runner + "; build it into Wend's jniLibs");
                pump = new ProcessBuilder(runner.getPath(), script.getPath()).start();
                requests = new java.io.BufferedWriter(new java.io.OutputStreamWriter(pump.getOutputStream(), StandardCharsets.UTF_8));
                replies = new java.io.BufferedReader(new java.io.InputStreamReader(pump.getInputStream(), StandardCharsets.UTF_8));
                String seedKey = android.util.Base64.encodeToString(seed.getBytes(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
                ask("create face " + shape + " " + color + " " + seedKey + " " + sizePx);
                started = true;
            } catch (IOException broken) {
                Log.w(TAG, "Grok Bot's face engine did not start (" + shape + ", " + color + "); the call card shows the bot still", broken);
                release();
            }
        });
    }

    /** Sends one request and reads its one-line reply. */
    private String ask(String request) throws IOException {
        requests.write(request);
        requests.write('\n');
        requests.flush();
        String reply = replies.readLine();
        if (reply == null) throw new IOException("The face pump ended at: " + request);
        if (reply.startsWith("err ")) throw new IOException("The face pump refused " + request.split(" ")[0] + ": " + reply.substring(4));
        return reply;
    }

    /** A running face for this bot, or null when Grok Bot's engine is not made yet or cannot be read. */
    static GrokFace start(Context context, String shape, String color, String seed, int sizePx, Frames frames) {
        if (!new File(context.getFilesDir(), SCRIPT).isFile()) return null;
        return new GrokFace(context, shape, color, seed, sizePx, frames);
    }

    /** One of the engine's states: idle, listening, thinking, working, resting. */
    void state(String state) {
        worker.post(() -> {
            if (!started) return;
            try { ask("state face " + state); }
            catch (IOException broken) { Log.w(TAG, "Grok Bot's face engine refused the state " + state, broken); }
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
            started = false;
            if (pump != null) {
                try {
                    requests.write("quit\n");
                    requests.flush();
                } catch (IOException gone) { /* ending anyway */ }
                pump.destroy();
                pump = null;
            }
            thread.quitSafely();
        });
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running || !started) return;
            long now = SystemClock.uptimeMillis();
            try {
                Frame frame = frame(ask("frame face " + (now - last)));
                main.post(() -> frames.frame(frame));
            } catch (IOException | RuntimeException | JSONException broken) {
                Log.w(TAG, "Grok Bot's face engine failed a frame; its face stops", broken);
                running = false;
                return;
            }
            last = now;
            worker.postAtTime(this, now + FRAME_MS);
        }
    };

    /**
     * A frame as the engine gives it: {@code {"offset","headOpacity","layers":[{"d","fill","opacity",
     * "transform":[a,b,c,d,e,f]|null,"clip":[d...],"head"}]}}.
     */
    static Frame frame(String json) throws JSONException {
        JSONObject frame = new JSONObject(json);
        JSONArray layers = frame.getJSONArray("layers");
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
            JSONArray clips = layer.optJSONArray("clip");
            Path clip = null;
            if (clips != null && clips.length() > 0) {
                // The union of the body's paths, each filled nonzero.
                clip = SvgPath.parse(clips.getString(0));
                for (int c = 1; c < clips.length(); c++) clip.op(SvgPath.parse(clips.getString(c)), Path.Op.UNION);
            }
            out.add(new Layer(SvgPath.parse(layer.getString("d")), color, matrix, clip, layer.optBoolean("head")));
        }
        return new Frame((float) frame.optDouble("offset", 0), (float) frame.optDouble("headOpacity", 1), Collections.unmodifiableList(out));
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
            // The pump's compiled copy of the last script; it would notice the change, but need not keep it.
            new File(dir, SCRIPT + ".hbc").delete();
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
