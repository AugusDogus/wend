package dev.augie.wend;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.animation.LinearInterpolator;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.json.JSONObject;

/**
 * A Grok bot's avatar. With Grok Bot's own face engine ({@link GrokFace}) it is Grok Bot's,
 * frame for frame, in the state Grok Bot's call screen gives each phase of the call. Until the
 * Grok bridge has handed that engine over, an approximation: its body is the bot's shape from Grok
 * Bot's own geometry ({@code assets/babygrok-geometry.json}, read from the installed app) in the
 * bot's color as the app's dark scheme gives it, and on it two eyes that live with the call:
 * they blink and drift while the bot listens, look up while it thinks, bounce as it speaks, and
 * close happily when the call ends. Without Grok Bot's geometry the body is a circle.
 */
final class GrokAvatar extends View {
    private static final String TAG = "Wend";
    /** Grok Bot's geometry, read once: shapes in a 259-unit box around the head's center. */
    private static JSONObject geometry;
    private static boolean geometryTried;

    private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG), eye = new Paint(Paint.ANTI_ALIAS_FLAG), layerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path(), scaled = new Path();
    private final android.graphics.Matrix matrix = new android.graphics.Matrix();
    private final RectF pill = new RectF();
    private final ValueAnimator clock = ValueAnimator.ofFloat(0, 1);
    private GrokCall.Phase phase = GrokCall.Phase.NONE;
    private String shapeName, colorName;
    private float headCenter = 114.27f, unitsAcross = 259, minUnit = -15;
    private long nextBlink, blinkStart = -1;
    /** Grok Bot's engine for this bot at this size, and its latest frame; null without it. */
    private GrokFace face;
    private String faceFor;
    private GrokFace.Frame layers;
    private String seed = "";
    private final Runnable engineChanged = this::restartFace;

    GrokAvatar(Context context) {
        super(context);
        eye.setStyle(Paint.Style.FILL);
        clock.setDuration(1000);
        clock.setRepeatCount(ValueAnimator.INFINITE);
        clock.setInterpolator(new LinearInterpolator());
        clock.addUpdateListener(animation -> invalidate());
        bot(null);
    }

    /**
     * The bot's avatar recipe. Until the call says which bot it is (the bridge reads it from the
     * call's screen a moment after the call starts), the bot of the last call: a call from the
     * steering wheel is to the main bot every time, so its face starts right away and stays. With
     * no call before, Grok Bot's default, a black blob.
     */
    void bot(GrokCall.Bot called) {
        GrokCall.Bot bot = called != null ? called : lastBot(getContext());
        if (called != null && called.id != null) rememberBot(getContext(), called);
        String nextShape = bot == null || bot.shape == null ? "blob" : bot.shape;
        String nextColor = bot == null || bot.color == null ? "black" : bot.color;
        // Grok Bot seeds a bot's face with its id, so its moves here are the app's.
        String nextSeed = bot == null ? "" : bot.id != null ? bot.id : bot.name;
        if (nextShape.equals(shapeName) && nextColor.equals(colorName) && nextSeed.equals(seed)) return;
        seed = nextSeed;
        shapeName = nextShape;
        colorName = nextColor;
        shape.reset();
        JSONObject geometry = geometry(getContext());
        int fill = Color.WHITE;
        if (geometry != null) {
            headCenter = (float) geometry.optDouble("headCenter", headCenter);
            JSONObject box = geometry.optJSONObject("viewBox");
            if (box != null) {
                unitsAcross = (float) box.optDouble("width", unitsAcross);
                minUnit = (float) box.optDouble("minX", minUnit);
            }
            JSONObject shapes = geometry.optJSONObject("shapes");
            JSONObject entry = shapes == null ? null : shapes.optJSONObject(shapeName);
            if (entry != null) parse(entry.optString("path"), shape);
            JSONObject gradient = geometry.optJSONObject("gradients") == null ? null : geometry.optJSONObject("gradients").optJSONObject(colorName);
            JSONObject dark = gradient == null ? null : gradient.optJSONObject("dark");
            if (dark != null) fill = Color.parseColor(dark.optString("from", "#FFFFFF"));
        }
        if (shape.isEmpty()) shape.addCircle(headCenter, headCenter, 120, Path.Direction.CW);
        body.setColor(fill);
        // Light eyes on a dark body, dark eyes on a light one (the black bot is white in the dark).
        eye.setColor(luminance(fill) > .6f ? 0xFF111111 : Color.WHITE);
        restartFace();
        invalidate();
    }

    void phase(GrokCall.Phase next) {
        if (next == phase) return;
        phase = next;
        boolean live = next != GrokCall.Phase.NONE;
        if (face != null) {
            face.state(engineState(next));
            if (live && isAttachedToWindow()) face.resume();
            else face.pause();
        } else if (live && !clock.isStarted() && isAttachedToWindow()) clock.start();
        if (!live) clock.cancel();
        invalidate();
    }

    /** The engine's state for a phase, as Grok Bot's own call screen maps its call's states. */
    private static String engineState(GrokCall.Phase phase) {
        switch (phase) {
            case LISTENING: return "listening";
            case THINKING: return "thinking";
            case SPEAKING: return "working";
            case ENDED: return "resting";
            default: return "idle";
        }
    }

    /** Starts Grok Bot's engine for this bot at this size, if it is here and not already running. */
    private void restartFace() {
        int size = Math.min(getWidth(), getHeight());
        String key = shapeName + "|" + colorName + "|" + seed + "|" + size;
        if (size <= 0 || !isAttachedToWindow() || !isShown() || key.equals(faceFor) && face != null) return;
        // The last frame stays up until the new face's first: no blank between the two.
        if (face != null) face.release();
        faceFor = key;
        face = GrokFace.start(getContext(), shapeName, colorName, seed, size, next -> {
            layers = next;
            invalidate();
        });
        if (face == null) return;
        clock.cancel();
        face.state(engineState(phase));
        if (phase != GrokCall.Phase.NONE) face.resume();
    }

    /** Out of sight (the card hidden after the call), the engine and its process go; back in sight, they start again. */
    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (visible) {
            restartFace();
            return;
        }
        if (face != null) face.release();
        face = null;
        faceFor = null;
        layers = null;
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        restartFace();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        GrokFace.listen(engineChanged);
        restartFace();
        if (face == null && phase != GrokCall.Phase.NONE) clock.start();
    }

    @Override protected void onDetachedFromWindow() {
        GrokFace.stop(engineChanged);
        clock.cancel();
        if (face != null) face.release();
        face = null;
        faceFor = null;
        layers = null;
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (face != null) {
            // Grok Bot's own frame: its canvas overhangs the box, which is centered in the view.
            GrokFace.Frame frame = layers;
            if (frame == null) return;
            int size = Math.min(getWidth(), getHeight());
            canvas.save();
            canvas.translate((getWidth() - size) / 2f + frame.offset, (getHeight() - size) / 2f + frame.offset);
            boolean inHead = false;
            for (GrokFace.Layer layer : frame.layers) {
                // The head's layers (body, eyes) fade together, as one group.
                if (layer.head && !inHead && frame.headOpacity < 1) {
                    // Bounded to the engine's whole canvas, which overhangs the view: unbounded, the layer would cut it at the view's edge.
                    canvas.saveLayerAlpha(-size, -size, 2 * size, 2 * size, Math.round(255 * frame.headOpacity));
                    inHead = true;
                } else if (!layer.head && inHead) {
                    canvas.restore();
                    inHead = false;
                }
                layerPaint.setColor(layer.color);
                canvas.save();
                if (layer.matrix != null) canvas.concat(layer.matrix);
                if (layer.clip != null) canvas.clipPath(layer.clip);
                canvas.drawPath(layer.path, layerPaint);
                canvas.restore();
            }
            if (inHead) canvas.restore();
            canvas.restore();
            return;
        }
        float size = Math.min(getWidth(), getHeight()), scale = size / unitsAcross;
        float t = SystemClock.uptimeMillis() / 1000f;
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        boolean speaking = phase == GrokCall.Phase.SPEAKING;
        // The body breathes, and sways a little faster and wider as it speaks.
        float breathe = (float) Math.sin(t * (speaking ? 7 : 1.6)) * (speaking ? .025f : .012f);
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(1 + breathe, 1 - breathe);
        canvas.rotate((float) Math.sin(t * .9) * (speaking ? 3 : 1.5f));
        matrix.setTranslate(-(headCenter), -(headCenter));
        matrix.postScale(scale, scale);
        shape.transform(matrix, scaled);
        canvas.drawPath(scaled, body);
        drawEyes(canvas, 120 * scale, t);
        canvas.restore();
    }

    /** Two eyes about the head's center, {@code r} the head's radius in pixels. */
    private void drawEyes(Canvas canvas, float r, float t) {
        if (phase == GrokCall.Phase.ENDED) {
            // Closed, content: two arcs.
            eye.setStyle(Paint.Style.STROKE);
            eye.setStrokeWidth(r * .09f);
            eye.setStrokeCap(Paint.Cap.ROUND);
            for (int side = -1; side <= 1; side += 2) {
                pill.set(side * r * .2f - r * .12f, -r * .14f, side * r * .2f + r * .12f, r * .06f);
                canvas.drawArc(pill, 200, 140, false, eye);
            }
            eye.setStyle(Paint.Style.FILL);
            return;
        }
        // Where the eyes look: drifting about while it listens, up and aside while it thinks.
        float lookX = phase == GrokCall.Phase.THINKING ? r * .09f : (float) Math.sin(t * .7) * r * .04f;
        float lookY = phase == GrokCall.Phase.THINKING ? -r * .1f : (float) Math.sin(t * .5 + 1) * r * .025f;
        float open = blink(t);
        float w = r * .17f, h = r * (phase == GrokCall.Phase.SPEAKING ? .38f : phase == GrokCall.Phase.CONNECTING ? .34f : .28f);
        float tilt = phase == GrokCall.Phase.CONNECTING ? 28 : -12;
        for (int side = -1; side <= 1; side += 2) {
            float bounce = phase == GrokCall.Phase.SPEAKING ? 1 + .12f * (float) Math.sin(t * 9 + (side > 0 ? 1.6 : 0)) : 1;
            float eh = h * open * bounce;
            canvas.save();
            canvas.translate(side * r * .21f + lookX, -r * (side > 0 ? .12f : .04f) + lookY);
            canvas.rotate(tilt);
            pill.set(-w / 2, -eh / 2, w / 2, eh / 2);
            canvas.drawRoundRect(pill, w / 2, Math.min(w, eh) / 2, eye);
            canvas.restore();
        }
    }

    /** How open the eyes are, 1 to nearly shut, blinking every few seconds. */
    private float blink(float t) {
        long now = SystemClock.uptimeMillis();
        if (phase == GrokCall.Phase.CONNECTING || phase == GrokCall.Phase.SPEAKING) return 1;
        if (blinkStart < 0 && now >= nextBlink) blinkStart = now;
        if (blinkStart < 0) return 1;
        float f = (now - blinkStart) / 160f;
        if (f >= 1) {
            blinkStart = -1;
            nextBlink = now + 2500 + (long) (Math.random() * 2500);
            return 1;
        }
        return 1 - .9f * (float) Math.sin(f * Math.PI);
    }

    private static final String LAST_BOT = "grok-last-bot";

    /** The bot of the last call, kept across restarts; null before the first. */
    private static GrokCall.Bot lastBot(Context context) {
        android.content.SharedPreferences stored = context.getSharedPreferences(LAST_BOT, Context.MODE_PRIVATE);
        String id = stored.getString("id", null);
        return id == null ? null : new GrokCall.Bot(stored.getString("name", ""), id, stored.getString("shape", null), stored.getString("color", null));
    }

    private static void rememberBot(Context context, GrokCall.Bot bot) {
        context.getSharedPreferences(LAST_BOT, Context.MODE_PRIVATE).edit().putString("name", bot.name).putString("id", bot.id)
                .putString("shape", bot.shape).putString("color", bot.color).apply();
    }

    private static float luminance(int color) {
        return (.299f * Color.red(color) + .587f * Color.green(color) + .114f * Color.blue(color)) / 255f;
    }

    /** Grok Bot's avatar geometry from its installed APK, or null when it cannot be read. */
    private static JSONObject geometry(Context context) {
        if (geometryTried) return geometry;
        geometryTried = true;
        try (InputStream in = context.createPackageContext(GrokCalls.GROK, 0).getAssets().open("babygrok-geometry.json")) {
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            for (int n; (n = in.read(buffer)) > 0; ) bytes.write(buffer, 0, n);
            geometry = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
        } catch (Exception unreadable) {
            Log.w(TAG, "Could not read Grok Bot's avatar geometry from its app; Grok's avatar is drawn as a circle", unreadable);
        }
        return geometry;
    }

    /** An SVG path of straight lines only (M, L, Z), as Grok Bot's shapes are. */
    static void parse(String data, Path into) {
        String[] tokens = data.trim().split("(?=[MLZmlz])");
        for (String token : tokens) {
            if (token.isEmpty()) continue;
            char command = token.charAt(0);
            if (command == 'Z' || command == 'z') {
                into.close();
                continue;
            }
            String[] numbers = token.substring(1).trim().split("[\\s,]+");
            for (int i = 0; i + 1 < numbers.length; i += 2) {
                float x = Float.parseFloat(numbers[i]), y = Float.parseFloat(numbers[i + 1]);
                if (command == 'M' && i == 0) into.moveTo(x, y);
                else into.lineTo(x, y);
            }
        }
    }
}
