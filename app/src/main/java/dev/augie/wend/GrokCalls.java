package dev.augie.wend;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Where the Grok bridge module, inside Grok Bot, reports its voice call's realtime socket (and
 * hands over Grok Bot's face engine, {@link GrokFace}): each
 * connect, open, message (audio left out), close and failure, as method {@code socket} with
 * extras {@code kind} (a {@link GrokCall.Kind} name), {@code id} and {@code data}. Only Grok Bot
 * may report; adb's shell may also replay a scripted call ({@link #replay}). Wend's call is
 * {@link #call}, main thread.
 */
public final class GrokCalls extends ContentProvider {
    static final String GROK = "ai.x.grok.bot";

    interface Listener {
        void callChanged(GrokCall call);
    }

    private static final GrokCall call = new GrokCall();
    private static final List<Listener> listeners = new ArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());

    /** Grok Bot's call as last reported; main thread. */
    static GrokCall call() { return call; }

    static void listen(Listener listener) { listeners.add(listener); }

    static void stop(Listener listener) { listeners.remove(listener); }

    /**
     * Asks the Grok bridge, inside Grok Bot, to press the call's own {@code what}: {@code mute}
     * (which toggles) or {@code hangup}. Only the system may ask; without the bridge nothing happens.
     */
    static void control(android.content.Context context, String what) {
        if ("hangup".equals(what)) {
            if (call.cancelDial(SystemClock.elapsedRealtime())) {
                // Grok Bot has no call to end yet: it is ended as soon as it starts.
                endAtStart = true;
                for (Listener listener : new ArrayList<>(listeners)) listener.callChanged(call);
                return;
            }
            call.hungUp();
        }
        context.sendBroadcast(new android.content.Intent("dev.augie.wend.grokbridge.CONTROL").setPackage(GROK).putExtra("do", what));
    }

    /** Applies one report to the call and tells the listeners if it changed; main thread. */
    static void report(GrokCall.Kind kind, int socket, String data, long now) {
        if (!call.report(kind, socket, data, now)) return;
        for (Listener listener : new ArrayList<>(listeners)) listener.callChanged(call);
    }

    /** How long Grok Bot gets to start a call: longer than its cold start on the unit (11 s). */
    private static final long ANSWER_MS = 25_000;
    /** The driver hung up before Grok Bot started the call. */
    private static boolean endAtStart;
    /** Grok Bot's call bar, whose button ends the call, comes up a moment after the line does. */
    private static final long BAR_UP_MS = 700;
    private static final Runnable noAnswer = () -> {
        if (!call.noAnswer(SystemClock.elapsedRealtime())) return;
        android.util.Log.w("Wend", "Grok Bot did not start the call within " + ANSWER_MS / 1000 + " s of the talk key; press it again to retry");
        for (Listener listener : new ArrayList<>(listeners)) listener.callChanged(call);
    };

    /** The driver asks for a call: Wend shows it at once, and gives up on it if Grok Bot never starts it. */
    static void dial() {
        if (!call.dial()) return;
        endAtStart = false;
        for (Listener listener : new ArrayList<>(listeners)) listener.callChanged(call);
        checks.removeCallbacks(noAnswer);
        checks.postDelayed(noAnswer, ANSWER_MS);
    }

    private static final long ALIVE_CHECK_MS = 3000;
    private static final Handler checks = new Handler(Looper.getMainLooper());
    private static Context appContext;

    /**
     * While a call shows, checks every few seconds that Grok Bot's call service still runs: Grok
     * Bot killed or crashed mid-call says nothing, and Wend would show the call, and take a press
     * of the talk key as its hang-up, forever.
     */
    private static final Runnable aliveCheck = new Runnable() {
        @Override public void run() {
            GrokCall.Phase phase = call.phase();
            if (phase == GrokCall.Phase.NONE || phase == GrokCall.Phase.ENDED || appContext == null) return;
            if (!callServiceRuns(appContext)) {
                android.util.Log.i("Wend", "Grok Bot's call service is gone without saying so; Wend ends the call");
                report(GrokCall.Kind.CLOSED, call.socket(), null, SystemClock.elapsedRealtime());
                report(GrokCall.Kind.CALL_ENDED, -1, null, SystemClock.elapsedRealtime());
                return;
            }
            checks.postDelayed(this, ALIVE_CHECK_MS);
        }
    };

    private static void watchAlive(Context context) {
        appContext = context.getApplicationContext();
        checks.removeCallbacks(aliveCheck);
        checks.postDelayed(aliveCheck, ALIVE_CHECK_MS);
    }

    @SuppressWarnings("deprecation") // Wend runs as the system: it sees every app's services.
    static boolean callServiceRuns(Context context) {
        android.app.ActivityManager manager = context.getSystemService(android.app.ActivityManager.class);
        for (android.app.ActivityManager.RunningServiceInfo service : manager.getRunningServices(Integer.MAX_VALUE)) {
            if (GROK.equals(service.service.getPackageName()) && service.service.getClassName().endsWith("VoiceCallForegroundService")) return true;
        }
        return false;
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        boolean socketReport = "socket".equals(method), replay = "replay".equals(method);
        boolean face = "face".equals(method), faceVersion = "faceVersion".equals(method), wheel = "wheel".equals(method);
        if (!socketReport && !replay && !face && !faceVersion && !wheel) return null;
        Context context = getContext();
        int caller = Binder.getCallingUid();
        if (wheel) {
            // A press of the wheel's voice key, from adb's shell, for an Android without the unit's MCU.
            if (caller != Process.SHELL_UID) throw new SecurityException("Only adb's shell may press the voice key for the wheel; uid " + caller);
            main.post(() -> GrokWheel.press(context));
            return null;
        }
        if (replay) {
            if (caller != Process.SHELL_UID) throw new SecurityException("Only adb's shell may replay a Grok call; uid " + caller);
            replay(arg);
            return null;
        }
        String[] callers = context == null ? null : context.getPackageManager().getPackagesForUid(caller);
        if (callers == null || !Arrays.asList(callers).contains(GROK)) {
            throw new SecurityException("Only " + GROK + " may report Grok Bot's call to Wend; uid " + caller
                    + " is " + Arrays.toString(callers));
        }
        // Grok Bot's face engine, made by the bridge from Grok Bot's own bundle (GrokFace).
        if (faceVersion) {
            Bundle answer = new Bundle();
            answer.putString("version", GrokFace.version(context));
            return answer;
        }
        if (face) {
            GrokFace.store(context, arg, extras == null ? null : extras.getByteArray("gzip"));
            return null;
        }
        GrokCall.Kind kind;
        try {
            kind = GrokCall.Kind.valueOf(extras == null ? "" : extras.getString("kind", ""));
        }
        catch (IllegalArgumentException unknown) {
            throw new IllegalArgumentException("Grok call report has no known kind (CONNECT, OPEN, MESSAGE, CLOSED, FAILED, CALL_STARTED, CALL_ENDED): "
                    + (extras == null ? "no extras" : extras.getString("kind")) + "; the report was dropped");
        }
        int socket = extras.getInt("id", -1);
        String data = extras.getString("data");
        long now = SystemClock.elapsedRealtime();
        main.post(() -> {
            report(kind, socket, data, now);
            if (kind == GrokCall.Kind.CALL_STARTED || kind == GrokCall.Kind.CONNECT) watchAlive(context);
            if (kind == GrokCall.Kind.CONNECT && endAtStart) {
                endAtStart = false;
                main.postDelayed(() -> control(context, "hangup"), BAR_UP_MS);
            }
        });
        return null;
    }

    /**
     * Replays a recorded call, {@code script} being its text in base64 (shell quoting keeps it
     * whole; SELinux keeps Wend from reading adb's files): one report a line, {@code <ms after the
     * previous> <KIND> <socket id> [data]}, the data being the rest of the line.
     */
    private void replay(String script) {
        String text;
        try { text = new String(android.util.Base64.decode(script, android.util.Base64.DEFAULT), java.nio.charset.StandardCharsets.UTF_8); }
        catch (IllegalArgumentException | NullPointerException unreadable) {
            throw new IllegalArgumentException("A Grok call to replay is the script's text in base64, as the call's arg; nothing replayed");
        }
        long at = 0;
        for (String line : text.split("\n")) {
            String[] parts = line.trim().split(" ", 4);
            if (parts.length < 3) continue;
            at += Long.parseLong(parts[0]);
            GrokCall.Kind kind = GrokCall.Kind.valueOf(parts[1]);
            int socket = Integer.parseInt(parts[2]);
            String data = parts.length > 3 ? parts[3] : null;
            main.postDelayed(() -> report(kind, socket, data, SystemClock.elapsedRealtime()), at);
        }
    }

    @Override public boolean onCreate() { return true; }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) { return null; }

    @Override public String getType(Uri uri) { return null; }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }

    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
