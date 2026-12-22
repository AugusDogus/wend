package dev.augie.wend.grokbridge;

import android.app.Application;
import android.app.Instrumentation;
import android.content.ContentProviderClient;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.RemoteException;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;
import java.util.HashSet;
import java.util.Set;

/**
 * LSPosed entry point, for Grok Bot's main process. Grok Bot's voice call is a WebSocket to xAI's
 * realtime API, opened through React Native's {@code WebSocketModule}, whose names React Native
 * keeps for its JavaScript. This watches that module's {@code connect} for the call's socket and
 * its {@code sendEvent} for the socket's open, messages, close and failure, and reports them to
 * Wend's {@code dev.augie.wend.grokcall} provider (see Wend's {@code GrokCalls}), audio left out
 * ({@link RealtimeFilter}); with them, which bot is called and whether the call is muted, and it
 * presses the call's own mute and hang-up for Wend ({@link CallScreen}). It changes nothing else.
 */
public final class GrokBridge implements IXposedHookLoadPackage {
    static final String TAG = "wend-grok-bridge";
    private static final String GROK = "ai.x.grok.bot", WEND = "dev.augie.wend.grokcall";
    private static final String SOCKETS = "com.facebook.react.modules.websocket.WebSocketModule";

    private final Set<Integer> calls = new HashSet<>();
    private final RealtimeFilter filter = new RealtimeFilter();
    private Handler worker;
    private Application app;
    private boolean failureLogged;
    /** The socket of the call now, for the screen's reports. */
    private volatile int callSocket = -1;
    private final CallScreen screen = new CallScreen(event -> {
        int socket = callSocket;
        if (socket >= 0) report("MESSAGE", socket, event);
    });

    @Override public void handleLoadPackage(LoadPackageParam lpparam) {
        if (!GROK.equals(lpparam.packageName) || !GROK.equals(lpparam.processName)) return;
        CallAudio.hook(lpparam.classLoader);
        try {
            XposedHelpers.findAndHookMethod(Instrumentation.class, "callApplicationOnCreate", Application.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    app = (Application) param.args[0];
                    screen.listen(app);
                    preload(app);
                    Application started = app;
                    new Thread(() -> FaceMaker.make(started), "wend-grok-face").start();
                }
            });
            // Grok Bot's assistant overlay (a voice interaction session) sets its content as it shows.
            XposedHelpers.findAndHookMethod(android.service.voice.VoiceInteractionSession.class, "setContentView", android.view.View.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    android.app.Dialog dialog = ((android.service.voice.VoiceInteractionSession) param.thisObject).getWindow();
                    if (dialog != null && dialog.getWindow() != null) screen.overlay((android.view.View) param.args[0], dialog.getWindow());
                }
            });
            de.robv.android.xposed.XposedBridge.hookAllMethods(Instrumentation.class, "execStartActivity", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    for (Object arg : param.args) {
                        if (!(arg instanceof android.content.Intent) || !screen.opensItself((android.content.Intent) arg)) continue;
                        android.util.Log.i(TAG, "Grok Bot wanted its own app in front around a call; it stays behind");
                        param.setResult(null);
                        return;
                    }
                }
            });
            // Home closes the assistant's session, and with it the (unseen) call bar whose buttons
            // Wend presses: while a call lasts, the session stays, so Wend can still hang up.
            XposedHelpers.findAndHookMethod(android.service.voice.VoiceInteractionSession.class, "doHide", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (screen.inCall()) param.setResult(null);
                }
            });
            XposedHelpers.findAndHookMethod(android.app.Activity.class, "onResume", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) { screen.shown((android.app.Activity) param.thisObject); }
            });
            XposedHelpers.findAndHookMethod(SOCKETS, lpparam.classLoader, "connect", String.class,
                    "com.facebook.react.bridge.ReadableArray", "com.facebook.react.bridge.ReadableMap", double.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (!RealtimeFilter.isCall((String) param.args[0])) return;
                    int socket = (int) (double) (Double) param.args[3];
                    synchronized (calls) { calls.add(socket); }
                    callSocket = socket;
                    report("CONNECT", socket, null);
                    if (app != null) screen.tellBot(app);
                }
            });
            XposedHelpers.findAndHookMethod(SOCKETS, lpparam.classLoader, "sendEvent", String.class,
                    "com.facebook.react.bridge.ReadableMap", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    try { screen.react(XposedHelpers.callMethod(param.thisObject, "getReactApplicationContext")); }
                    catch (Throwable none) { /* hang-up by link is off */ }
                    socketEvent((String) param.args[0], param.args[1]);
                }
            });
            XposedBridge.log(TAG + ": watching Grok Bot's call socket for Wend");
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": React Native's WebSocketModule was not found or changed; Wend shows no Grok call, Grok Bot works as without it: " + error);
        }
        try {
            // Grok Bot's call service runs from a call's start to its end, through the line's
            // reconnects: Wend tells a dropped line from a finished call by it. It is started
            // once a call, and again with each update to its notification.
            String service = "expo.modules.voicecall.VoiceCallForegroundService";
            XposedHelpers.findAndHookMethod(service, lpparam.classLoader, "onStartCommand", android.content.Intent.class, int.class, int.class,
                    new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    android.content.Intent intent = (android.content.Intent) param.args[0];
                    report("CALL_STARTED", -1, null);
                    if (app != null && intent != null) screen.callStarted(app, intent.getStringExtra("title"));
                }
            });
            XposedHelpers.findAndHookMethod(service, lpparam.classLoader, "onDestroy", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    report("CALL_ENDED", -1, null);
                    screen.callEnded();
                }
            });
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": Grok Bot's call service was not found or changed; Wend shows a dropped line as the call's end: " + error);
        }
    }

    /**
     * Loads Grok Bot's JavaScript as its process starts, as its first screen would: Android starts
     * that process with the car, for Grok Bot's assistant service, but the JavaScript otherwise
     * waits for the first press of the talk key, which then waits for it. React Native keeps the
     * names of {@code ReactHostImpl} and its {@code start}.
     */
    private static void preload(Application app) {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                Class<?> host = app.getClassLoader().loadClass("com.facebook.react.runtime.ReactHostImpl");
                for (java.lang.reflect.Method method : app.getClass().getMethods()) {
                    Class<?> type = method.getReturnType();
                    if (method.getParameterCount() != 0 || type == Object.class || !type.isInterface() || !type.isAssignableFrom(host)
                            || !type.getName().startsWith("com.facebook.react.")) continue;
                    XposedHelpers.callMethod(method.invoke(app), "start");
                    android.util.Log.i(TAG, "Loading Grok Bot's JavaScript ahead of the first call");
                    return;
                }
                android.util.Log.w(TAG, "Grok Bot's React host was not found; its first call waits for its JavaScript to load");
            } catch (Throwable error) {
                android.util.Log.w(TAG, "Could not load Grok Bot's JavaScript early; its first call waits for it", error);
            }
        });
    }

    /** One of WebSocketModule's events to JavaScript, if it is about the call's socket. */
    private void socketEvent(String name, Object params) {
        String kind;
        switch (name) {
            case "websocketOpen": kind = "OPEN"; break;
            case "websocketMessage": kind = "MESSAGE"; break;
            case "websocketClosed": kind = "CLOSED"; break;
            case "websocketFailed": kind = "FAILED"; break;
            default: return;
        }
        int socket;
        try { socket = (int) XposedHelpers.callMethod(params, "getInt", "id"); }
        catch (Throwable unreadable) { return; }
        boolean call, last = "CLOSED".equals(kind) || "FAILED".equals(kind);
        synchronized (calls) { call = last ? calls.remove(socket) : calls.contains(socket); }
        if (!call) return;
        String data = null;
        if ("MESSAGE".equals(kind)) {
            try {
                if (!(boolean) XposedHelpers.callMethod(params, "hasKey", "data")) return;
                data = filter.forward((String) XposedHelpers.callMethod(params, "getString", "data"));
            } catch (Throwable unreadable) { return; }
            if (data == null) return;
            CallAudio.turn(RealtimeFilter.field(data, "type"));
        }
        report(kind, socket, data);
    }

    /** Tells Wend, in order, from one thread, through an unstable connection so Wend's death never takes Grok Bot. */
    private void report(String kind, int socket, String data) {
        Application context = app;
        if (context == null) return;
        synchronized (this) {
            if (worker == null) {
                HandlerThread thread = new HandlerThread("wend-grok-bridge");
                thread.start();
                worker = new Handler(thread.getLooper());
            }
        }
        // PROTOTYPE: which events Wend hears, by type only: their words are the user's own.
        android.util.Log.i(TAG, kind + " " + socket + (data == null ? "" : " " + RealtimeFilter.field(data, "type")));
        Bundle extras = new Bundle();
        extras.putString("kind", kind);
        extras.putInt("id", socket);
        if (data != null) extras.putString("data", data);
        worker.post(() -> {
            try (ContentProviderClient wend = context.getContentResolver().acquireUnstableContentProviderClient(WEND)) {
                if (wend == null) throw new IllegalStateException("No provider " + WEND);
                wend.call("socket", null, extras);
                failureLogged = false;
            } catch (RemoteException | RuntimeException error) {
                if (failureLogged) return;
                failureLogged = true;
                XposedBridge.log(TAG + ": could not tell Wend about Grok Bot's call (" + kind + "); the call goes on, Wend just doesn't show it."
                        + " Logged once until a report gets through: " + error);
            }
        });
    }
}
