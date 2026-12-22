package dev.augie.wend.grokbridge;

import android.media.AudioRecord;
import android.os.SystemClock;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.nio.ByteBuffer;

/**
 * How Grok Bot's call sounds in the car, by Android's own audio calls in its process:
 * <ul>
 * <li>The call asks for the audio as {@code AUDIOFOCUS_GAIN_TRANSIENT}, which pauses the music; it
 * asks to duck it instead ({@code AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK}), so the music plays on,
 * lower, under the call. From when the driver stops talking until Grok answers, the call gives
 * the audio back, and the music plays at its full volume while the driver waits
 * ({@link Ducking}).</li>
 * <li>Another app asking the call to duck, as Google Maps does for each spoken direction, is not
 * passed on: Grok Bot would stop the call's sound and its microphone until it is told the audio is
 * back, and end the call after 25 s without that. It is never told when this class gives the audio
 * back and takes it again during the direction. An app that takes the audio outright, as a phone
 * call does, is passed on, and this class leaves the audio alone until the call has it back.</li>
 * <li>While Wend says Google Maps speaks its guidance, the microphone hears silence (and for a
 * moment after), so Grok does not take Maps' voice for the driver's.</li>
 * </ul>
 */
final class CallAudio {
    private static final int GAIN_TRANSIENT = 2, GAIN_TRANSIENT_MAY_DUCK = 3;
    /** Maps' voice echoes in the car a moment after its playback ends. */
    private static final long TAIL_MS = 400;
    private static volatile boolean deaf;
    /** The call's own focus request and its manager, as Grok Bot made them; null between calls. */
    private static android.media.AudioFocusRequest focus;
    private static android.media.AudioManager audio;
    /** Whether the call holds the audio now (the music ducked), and whether this class is the caller. */
    private static boolean holding, ours;
    private static volatile long deafUntil;
    /** Whether the music should be ducked now; {@link #holding} follows once Maps is done speaking. */
    private static boolean wanted = true;
    /** Whether another app took the audio from the call outright, and has not given it back. */
    private static boolean taken;

    private CallAudio() { }

    static void hook(ClassLoader app) {
        try {
            XposedBridge.hookAllConstructors(android.media.AudioFocusRequest.Builder.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args.length == 1 && param.args[0] instanceof Integer && (Integer) param.args[0] == GAIN_TRANSIENT) {
                        param.args[0] = GAIN_TRANSIENT_MAY_DUCK;
                    }
                }
            });
        } catch (Throwable error) {
            XposedBridge.log(GrokBridge.TAG + ": could not make Grok's calls duck the music; they pause it, as without the bridge: " + error);
        }
        try {
            XposedBridge.hookAllMethods(android.media.AudioFocusRequest.Builder.class, "setOnAudioFocusChangeListener", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    android.media.AudioAttributes attributes = (android.media.AudioAttributes)
                            de.robv.android.xposed.XposedHelpers.getObjectField(param.thisObject, "mAttr");
                    if (attributes == null || attributes.getUsage() != android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION) return;
                    if (param.args[0] != null) param.args[0] = new UnduckedListener((android.media.AudioManager.OnAudioFocusChangeListener) param.args[0]);
                }
            });
        } catch (Throwable error) {
            XposedBridge.log(GrokBridge.TAG + ": could not keep Maps' directions from interrupting Grok's calls; one can end the call: " + error);
        }
        try {
            // The call's own focus request, to give the audio back and take it again.
            XposedBridge.hookAllMethods(android.media.AudioManager.class, "requestAudioFocus", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (ours || param.args.length != 1 || !(param.args[0] instanceof android.media.AudioFocusRequest)) return;
                    synchronized (CallAudio.class) {
                        focus = (android.media.AudioFocusRequest) param.args[0];
                        audio = (android.media.AudioManager) param.thisObject;
                        holding = true;
                        wanted = true;
                        taken = false;
                    }
                }
            });
            XposedBridge.hookAllMethods(android.media.AudioManager.class, "abandonAudioFocusRequest", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (ours) return;
                    // Grok Bot gives the audio up itself: the call ends, and this class leaves it alone.
                    synchronized (CallAudio.class) {
                        if (param.args[0] == focus) {
                            focus = null;
                            audio = null;
                            holding = false;
                        }
                    }
                }
            });
        } catch (Throwable error) {
            XposedBridge.log(GrokBridge.TAG + ": could not follow Grok's audio focus; the music stays ducked for the whole call: " + error);
        }
        try {
            XposedBridge.hookAllMethods(AudioRecord.class, "read", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!deafNow() || !(param.getResult() instanceof Integer)) return;
                    int read = (Integer) param.getResult();
                    if (read <= 0) return;
                    Object into = param.args[0];
                    int offset = param.args.length >= 3 && !(into instanceof ByteBuffer) ? (Integer) param.args[1] : 0;
                    if (into instanceof byte[]) java.util.Arrays.fill((byte[]) into, offset, offset + read, (byte) 0);
                    else if (into instanceof short[]) java.util.Arrays.fill((short[]) into, offset, offset + read, (short) 0);
                    else if (into instanceof float[]) java.util.Arrays.fill((float[]) into, offset, offset + read, 0f);
                    else if (into instanceof ByteBuffer) {
                        ByteBuffer buffer = (ByteBuffer) into;
                        for (int i = 0; i < read; i++) buffer.put(i, (byte) 0);
                    }
                }
            });
        } catch (Throwable error) {
            XposedBridge.log(GrokBridge.TAG + ": could not quiet Grok's microphone while Maps speaks; it hears Maps: " + error);
        }
    }

    /** A realtime event of the call's: the music ducks or comes back up for it. Any thread. */
    static void turn(String type) {
        Boolean duck = Ducking.after(type);
        if (duck == null) return;
        synchronized (CallAudio.class) { wanted = duck; }
        settle();
    }

    /** Ducks or raises the music as wanted, but takes no audio from Maps while it speaks: that waits until it is done. */
    private static void settle() {
        synchronized (CallAudio.class) {
            boolean duck = wanted;
            if (focus == null || audio == null || duck == holding || taken || duck && deaf) return;
            ours = true;
            try {
                if (duck) audio.requestAudioFocus(focus);
                else audio.abandonAudioFocusRequest(focus);
                holding = duck;
            } catch (RuntimeException failed) {
                android.util.Log.w(GrokBridge.TAG, "Could not " + (duck ? "duck" : "raise") + " the music for Grok's call", failed);
            } finally {
                ours = false;
            }
        }
    }

    /** Wend says whether Maps speaks its guidance now. */
    static void deaf(boolean now) {
        if (now != deaf) android.util.Log.i(GrokBridge.TAG, now ? "Maps speaks: Grok's microphone hears silence" : "Maps is done: Grok's microphone hears again");
        if (now) deaf = true;
        else if (deaf) {
            deaf = false;
            deafUntil = SystemClock.uptimeMillis() + TAIL_MS;
            settle();
        }
    }

    /** The call's focus listener, less another app's asking it to duck and that app's being done. */
    private static final class UnduckedListener implements android.media.AudioManager.OnAudioFocusChangeListener {
        private final android.media.AudioManager.OnAudioFocusChangeListener call;
        private boolean ducked;

        UnduckedListener(android.media.AudioManager.OnAudioFocusChangeListener call) { this.call = call; }

        @Override public void onAudioFocusChange(int change) {
            if (change == android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                if (!ducked) android.util.Log.i(GrokBridge.TAG, "Another app speaks over Grok's call; the call goes on");
                ducked = true;
                return;
            }
            boolean back = ducked && change == android.media.AudioManager.AUDIOFOCUS_GAIN;
            ducked = false;
            if (back) return;
            synchronized (CallAudio.class) { taken = change != android.media.AudioManager.AUDIOFOCUS_GAIN; }
            call.onAudioFocusChange(change);
            settle();
        }
    }

    private static boolean deafNow() { return deaf || SystemClock.uptimeMillis() < deafUntil; }
}
