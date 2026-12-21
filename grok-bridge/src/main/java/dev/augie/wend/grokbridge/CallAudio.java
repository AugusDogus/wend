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
 * lower, under the call.</li>
 * <li>While Wend says Google Maps speaks its guidance, the microphone hears silence (and for a
 * moment after), so Grok does not take Maps' voice for the driver's.</li>
 * </ul>
 */
final class CallAudio {
    private static final int GAIN_TRANSIENT = 2, GAIN_TRANSIENT_MAY_DUCK = 3;
    /** Maps' voice echoes in the car a moment after its playback ends. */
    private static final long TAIL_MS = 400;
    private static volatile boolean deaf;
    private static volatile long deafUntil;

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

    /** Wend says whether Maps speaks its guidance now. */
    static void deaf(boolean now) {
        if (now != deaf) android.util.Log.i(GrokBridge.TAG, now ? "Maps speaks: Grok's microphone hears silence" : "Maps is done: Grok's microphone hears again");
        if (now) deaf = true;
        else if (deaf) {
            deaf = false;
            deafUntil = SystemClock.uptimeMillis() + TAIL_MS;
        }
    }

    private static boolean deafNow() { return deaf || SystemClock.uptimeMillis() < deafUntil; }
}
