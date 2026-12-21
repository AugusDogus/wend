package dev.augie.wend;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.lang.reflect.Method;
import java.util.List;

/**
 * When Google Maps speaks its turn-by-turn guidance, which Wend sees as the system sees every
 * app's playback: the Grok bridge then quiets Grok Bot's microphone, so a call does not take
 * Maps' voice for the driver's. Main thread.
 */
final class GuidanceVoice {
    private static final String TAG = "Wend";
    /** {@code AudioPlaybackConfiguration.PLAYER_STATE_STARTED}, a system API. */
    static final int STARTED = 2;
    private static boolean started, speaking;
    private static Method playerState;

    private GuidanceVoice() { }

    static void start(Context context) {
        if (started) return;
        started = true;
        Context app = context.getApplicationContext();
        try { playerState = AudioPlaybackConfiguration.class.getMethod("getPlayerState"); }
        catch (NoSuchMethodException none) { playerState = null; }
        app.getSystemService(AudioManager.class).registerAudioPlaybackCallback(new AudioManager.AudioPlaybackCallback() {
            @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
                boolean now = false;
                for (AudioPlaybackConfiguration config : configs) {
                    if (speaks(config.getAudioAttributes().getUsage(), state(config))) now = true;
                }
                if (now == speaking) return;
                speaking = now;
                GrokCalls.control(app, now ? "deaf" : "hear");
            }
        }, new Handler(Looper.getMainLooper()));
    }

    /** Whether a player is guidance speaking: its usage is navigation guidance and it plays (or its state is unknown). */
    static boolean speaks(int usage, int state) {
        return usage == AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE && (state == STARTED || state < 0);
    }

    private static int state(AudioPlaybackConfiguration config) {
        if (playerState == null) return -1;
        try { return (int) playerState.invoke(config); }
        catch (ReflectiveOperationException | RuntimeException unreadable) {
            Log.w(TAG, "Could not read a player's state; Maps' guidance counts as speaking while its player exists", unreadable);
            playerState = null;
            return -1;
        }
    }
}
