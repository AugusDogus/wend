package dev.augie.wend.grokbridge;

import android.app.Activity;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.File;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * PROTOTYPE: Grok Bot's own call controls and its bot, as its screen shows them, for Wend. Grok
 * Bot labels its call bar's buttons for accessibility ("Mute", "Unmute", "Hang up") and the
 * bot's avatar "<name> avatar"; React Native presses a button on an accessibility click as on a
 * tap. Wend asks for a press with {@link #CONTROL}, sent by the system (its permission); this
 * presses it on Grok Bot's last shown screen, which stays laid out behind Wend. The bot's avatar
 * recipe (shape and color) is read from the app's own roster snapshot. Main thread.
 */
final class CallScreen {
    static final String CONTROL = "dev.augie.wend.grokbridge.CONTROL";
    private static final String ROSTER = "files/mmkv/sand.roster-snapshot";

    /** Made once the app runs: the module loads before its main looper exists. */
    private Handler main;
    private final Consumer<String> tell;
    private WeakReference<Activity> shown = new WeakReference<>(null);
    /** Grok Bot's assistant overlay, kept laid out but unseen while it holds a call Wend shows. */
    private WeakReference<View> overlay = new WeakReference<>(null);
    /** Whether this call is muted, once a press has set it: the button's label lags while Grok Bot is out of sight. */
    private Boolean muted;

    /** @param tell reports a synthetic event to Wend, as the call's socket's are */
    CallScreen(Consumer<String> tell) { this.tell = tell; }

    void shown(Activity activity) { shown = new WeakReference<>(activity); }

    /**
     * Grok Bot's assistant overlay, which started a call over Wend: Wend shows the call, so the
     * overlay's window is made unseen and untouchable, but stays, as its buttons hold the call.
     */
    void overlay(View content, android.view.Window window) {
        overlay = new WeakReference<>(content);
        android.view.WindowManager.LayoutParams params = window.getAttributes();
        params.alpha = 0;
        params.flags |= android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        params.dimAmount = 0;
        window.setAttributes(params);
    }

    /** Takes Wend's presses: {@code do} is {@code mute} (which toggles) or {@code hangup}. */
    void listen(Application app) {
        main = new Handler(Looper.getMainLooper());
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                String what = intent.getStringExtra("do");
                boolean wasMuted = muted != null ? muted : isMuted();
                boolean pressed = "hangup".equals(what) ? press("Hang up") : "mute".equals(what) && (press("Mute") || press("Unmute"));
                android.util.Log.i(GrokBridge.TAG, "Wend asked to " + what + (pressed ? "; pressed" : "; no such button on Grok Bot's last screen"));
                if (pressed && "mute".equals(what)) {
                    muted = !wasMuted;
                    tellMuted(muted);
                }
            }
        }, new IntentFilter(CONTROL), "android.permission.INTERACT_ACROSS_USERS_FULL", main);
    }

    /** As a call starts: which bot it is, from the avatar the call shows, with its avatar recipe. */
    void tellBot(Application app) {
        if (main == null) return;
        main.post(() -> muted = null);
        main.postDelayed(() -> {
            View avatar = find(root(), view -> describedEnding(view, " avatar"));
            if (avatar == null) return;
            String label = avatar.getContentDescription().toString();
            String name = label.substring(0, label.length() - " avatar".length());
            String[] recipe = recipe(app, name);
            try {
                JSONObject bot = new JSONObject().put("type", "wend.bot").put("name", name);
                if (recipe != null) bot.put("id", recipe[0]).put("shape", recipe[1]).put("color", recipe[2]);
                tell.accept(bot.toString());
            } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        }, 300);
    }

    private boolean isMuted() { return find(root(), view -> described(view, "Unmute")) != null; }

    /**
     * Tells Wend whether the call is muted. Grok Bot's button relabels itself only once its screen
     * shows again, so after a press its new state is the one pressed for.
     */
    private void tellMuted(boolean muted) {
        tell.accept("{\"type\":\"wend.muted\",\"muted\":" + muted + "}");
    }

    /** Presses the button Grok Bot labels {@code label}, as accessibility does. */
    private boolean press(String label) {
        View button = find(root(), view -> described(view, label));
        return button != null && button.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null);
    }

    /** Where the call's controls are: the assistant overlay while it is up, else Grok Bot's last screen. */
    private View root() {
        View content = overlay.get();
        if (content != null && content.isAttachedToWindow()) return content.getRootView();
        Activity activity = shown.get();
        return activity == null ? null : activity.getWindow().getDecorView();
    }

    /** The bot's {id, shape, color} in the app's roster snapshot, or null. Grok Bot seeds the bot's face with its id. */
    private static String[] recipe(Context app, String name) {
        try {
            String roster = new String(Files.readAllBytes(new File(app.getApplicationInfo().dataDir, ROSTER).toPath()), StandardCharsets.UTF_8);
            Matcher match = Pattern.compile("\"id\":\"([0-9a-fA-F-]+)\",\"name\":" + Pattern.quote(JSONObject.quote(name))
                    + ",\"description\":\"(?:[^\"\\\\]|\\\\.)*\",\"avatarShape\":\"(\\w+)\",\"avatarColor\":\"(\\w+)\"").matcher(roster);
            return match.find() ? new String[]{match.group(1), match.group(2), match.group(3)} : null;
        } catch (java.io.IOException | RuntimeException unreadable) {
            return null;
        }
    }

    private static boolean described(View view, String label) {
        CharSequence description = view.getContentDescription();
        return description != null && label.contentEquals(description);
    }

    private static boolean describedEnding(View view, String end) {
        CharSequence description = view.getContentDescription();
        return description != null && description.toString().endsWith(end);
    }

    private static View find(View view, java.util.function.Predicate<View> wanted) {
        if (view == null) return null;
        if (wanted.test(view)) return view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View found = find(group.getChildAt(i), wanted);
            if (found != null) return found;
        }
        return null;
    }
}
