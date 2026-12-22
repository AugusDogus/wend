package dev.augie.wend;

import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;
import android.view.KeyEvent;

/**
 * The steering wheel's talk key talks to Grok Bot. This car's talk key is learned in the unit's
 * wheel setup as Mute (code 258), so it mutes the unit; Wend sends it to a code nothing handles
 * (326, the unit's unused "speech" key) through Hal9k's own key remap, so it shows in Hal9k's
 * settings, and hears that code. Only the wheel's key frames are remapped: Android's own mute
 * (the volume panel's) reaches the unit another way and still mutes. A press starts a call to the main Grok bot through Grok Bot's assistant, which
 * starts it without leaving Wend (the Grok bridge keeps its overlay unseen, and Wend shows the
 * call); a press during a call hangs up. Wend makes Grok Bot the unit's assistant for this.
 */
final class GrokWheel {
    private static final String TAG = "Wend";
    static final int TALK = 258, SPARE = 326;
    private static final int SLOTS = 10;
    private static final String[] ASSISTANT = {"GrokBotVoiceInteractionService", "GrokBotVoiceInteractionSessionService",
            "GrokBotRecognitionService", "AssistTrampolineActivity"};
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Handler keys;
    /** How long Android takes to bind a newly chosen assistant before it answers the assist key. */
    private static final long NEW_ASSISTANT_MS = 1500;
    private enum Assistant { MISSING, READY, JUST_MADE }
    private static boolean started;

    private GrokWheel() { }

    /** Hears the wheel's voice key from {@code mcu}, once; without the unit's MCU, nothing. */
    static void start(Context context, HeadUnit.Mcu mcu) {
        if (started || mcu == null) return;
        started = true;
        Context app = context.getApplicationContext();
        int slot = remap(app.getContentResolver());
        Log.i(TAG, slot > 0 ? "The wheel's talk key (" + TALK + ") comes to Wend as " + SPARE + " through Hal9k's key remap " + slot
                : "The wheel's talk key is remapped by the driver in Hal9k's settings, or every remap slot is taken; it stays as it is");
        // Grok Bot the assistant from the start: Android then runs it with the car, ready for the first press.
        main.post(() -> assistant(app));
        mcu.listen("KeyDown", (type, report) -> {
            int key = report.getInt("value", -1);
            Log.i(TAG, "Wheel key " + key + " (" + report + ")");
            if (key == SPARE) main.post(() -> press(app));
        });
    }

    /** A press of the voice key: a call starts, or the one under way ends. */
    static void press(Context context) {
        GrokCall.Phase phase = GrokCalls.call().phase();
        // Pressed again while Grok Bot still starts the call: it is on its way.
        if (GrokCalls.call().dialing()) return;
        if (phase != GrokCall.Phase.NONE && phase != GrokCall.Phase.ENDED) {
            GrokCalls.control(context, "hangup");
            return;
        }
        Assistant ready = assistant(context);
        if (ready == Assistant.MISSING) return;
        GrokCalls.dial();
        // Grok Bot's assistant answers the assist key over whatever is in front: Wend stays.
        synchronized (GrokWheel.class) {
            if (keys == null) {
                HandlerThread thread = new HandlerThread("wend-keys");
                thread.start();
                keys = new Handler(thread.getLooper());
            }
        }
        keys.postDelayed(() -> new Instrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_ASSIST),
                ready == Assistant.JUST_MADE ? NEW_ASSISTANT_MS : 0);
    }

    /**
     * Makes Grok Bot the unit's assistant, as its own assistant setting would: its assistant
     * parts on (Grok Bot ships them off) and the assistant role. Android takes the role back when
     * Grok Bot is force-stopped, so this runs at each press. @return whether Grok Bot is there, and
     * whether it has just been made the assistant
     */
    private static Assistant assistant(Context context) {
        PackageManager pm = context.getPackageManager();
        try { pm.getApplicationInfo(GrokCalls.GROK, 0); }
        catch (PackageManager.NameNotFoundException none) {
            Log.w(TAG, "The wheel's talk key wants Grok Bot, which is not installed; install it from Play");
            return Assistant.MISSING;
        }
        for (String part : ASSISTANT) {
            ComponentName name = new ComponentName(GrokCalls.GROK, "expo.modules.nativehelpers." + part);
            try {
                if (pm.getComponentEnabledSetting(name) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                    pm.setComponentEnabledSetting(name, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
                }
            } catch (IllegalArgumentException | SecurityException failed) {
                Log.w(TAG, "Could not turn on Grok Bot's assistant part " + part + "; the voice key may open the old assistant", failed);
            }
        }
        String service = GrokCalls.GROK + "/expo.modules.nativehelpers.GrokBotVoiceInteractionService";
        if (service.equals(Settings.Secure.getString(context.getContentResolver(), "voice_interaction_service"))) return Assistant.READY;
        {
            try {
                Object roles = context.getSystemService("role");
                Class<?> type = Class.forName("android.app.role.RoleManager");
                type.getMethod("addRoleHolderAsUser", String.class, String.class, int.class, android.os.UserHandle.class,
                        java.util.concurrent.Executor.class, java.util.function.Consumer.class)
                        .invoke(roles, "android.app.role.ASSISTANT", GrokCalls.GROK, 0, Process.myUserHandle(), context.getMainExecutor(),
                                (java.util.function.Consumer<Boolean>) done -> Log.i(TAG, "Grok Bot is " + (done ? "" : "not ") + "the unit's assistant"));
            } catch (ReflectiveOperationException | RuntimeException failed) {
                Log.w(TAG, "Could not make Grok Bot the unit's assistant; the voice key may open the old assistant", failed);
            }
        }
        return Assistant.JUST_MADE;
    }

    /**
     * Sends the talk key to {@link #SPARE} in Hal9k's key remap (its ten from/to slots), in Wend's
     * own slot (the one sending a key to {@link #SPARE}) or else the first free one, keeping the
     * driver's own remaps. @return the slot, or -1 when the driver already sends the talk key
     * elsewhere or every slot is taken
     */
    static int remap(ContentResolver settings) {
        int free = -1, own = -1;
        for (int slot = 1; slot <= SLOTS; slot++) {
            int from = number(Settings.System.getString(settings, "hal_key_replacement_from" + slot));
            int to = number(Settings.System.getString(settings, "hal_key_replacement_to" + slot));
            if (from == TALK) return to == SPARE ? slot : -1;
            if (to == SPARE && own < 0) own = slot;
            if (from <= 0 && free < 0) free = slot;
        }
        // Wend's slot from before, for another key, takes the talk key.
        if (own > 0) free = own;
        if (free < 0) return -1;
        Settings.System.putString(settings, "hal_key_replacement_from" + free, String.valueOf(TALK));
        Settings.System.putString(settings, "hal_key_replacement_to" + free, String.valueOf(SPARE));
        return free;
    }

    private static int number(String text) {
        if (text == null) return 0;
        try { return Integer.parseInt(text.trim()); }
        catch (NumberFormatException unreadable) { return 0; }
    }
}
