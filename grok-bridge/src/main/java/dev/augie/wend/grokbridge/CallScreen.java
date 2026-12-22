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
    /** The bot in the call now (from the call service's title), its id for the call link; null between calls. */
    private volatile String botId;
    /** What Wend was told of that bot, told again as the call's line connects: before that Wend has no line to hear it on. */
    private String botTold;
    /** Grok Bot's React context, to hand its JavaScript a link as Android would, without its screen. */
    private volatile Object react;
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
                if ("deaf".equals(what) || "hear".equals(what)) {
                    CallAudio.deaf("deaf".equals(what));
                    return;
                }
                boolean wasMuted = muted != null ? muted : isMuted();
                boolean pressed = "hangup".equals(what) ? press("Hang up") : "mute".equals(what) && (press("Mute") || press("Unmute"));
                // No call bar up (its overlay gone, as after a dropped line): Grok Bot's own call
                // link, sent again for a live call, ends it.
                boolean linked = !pressed && "hangup".equals(what) && link("grokbot://app/v1/voice-call?id=" + botId);
                android.util.Log.i(GrokBridge.TAG, "Wend asked to " + what + (pressed ? "; pressed" : linked ? "; sent the call's link"
                        : "; no such button on Grok Bot's last screen, and no call link to send"));
                if (pressed && "mute".equals(what)) {
                    muted = !wasMuted;
                    tellMuted(muted);
                }
            }
        }, new IntentFilter(CONTROL), "android.permission.INTERACT_ACROSS_USERS_FULL", main);
    }

    /** As a call starts: which bot it is, from the avatar the call shows, with its avatar recipe. */
    void react(Object context) { if (react == null) react = context; }

    /**
     * Grok Bot's call service starts, titled with the bot's name: Wend hears which bot, with its
     * avatar recipe from the roster, before any screen shows it. A repeat start (the service is
     * started again to update its notification) is ignored.
     */
    void callStarted(Application app, String title) {
        if (main == null || title == null || title.isEmpty()) return;
        main.post(() -> {
            String[] recipe = recipe(app, title);
            String id = recipe == null ? null : recipe[0];
            if (id != null && id.equals(botId)) return;
            botId = id;
            muted = null;
            try {
                JSONObject bot = new JSONObject().put("type", "wend.bot").put("name", title);
                if (recipe != null) bot.put("id", recipe[0]).put("shape", recipe[1]).put("color", recipe[2]);
                botTold = bot.toString();
                tell.accept(botTold);
            } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        });
    }

    void callEnded() {
        endedAt = android.os.SystemClock.uptimeMillis();
        if (main != null) main.post(() -> botId = null);
    }

    private volatile long endedAt = Long.MIN_VALUE / 2;

    /**
     * Whether Grok Bot opening its own app now is its doing, not the driver's: around a call, to
     * show why it ended. Wend shows the call and its end, over whatever the driver has in front.
     */
    boolean opensItself(Intent intent) {
        return intent != null && Intent.ACTION_MAIN.equals(intent.getAction()) && intent.hasCategory(Intent.CATEGORY_LAUNCHER)
                && (inCall() || android.os.SystemClock.uptimeMillis() - endedAt < 10_000);
    }

    /** Whether a call is under way, as Grok Bot's call service says. */
    boolean inCall() { return botId != null; }

    /** Hands Grok Bot's JavaScript {@code url} as Android does a link (React Native's "url" event). */
    private boolean link(String url) {
        Object context = react;
        if (context == null || botId == null) return false;
        try {
            ClassLoader loader = context.getClass().getClassLoader();
            Object map = loader.loadClass("com.facebook.react.bridge.Arguments").getMethod("createMap").invoke(null);
            map.getClass().getMethod("putString", String.class, String.class).invoke(map, "url", url);
            de.robv.android.xposed.XposedHelpers.callMethod(context, "emitDeviceEvent", "url", map);
            return true;
        } catch (Throwable failed) {
            android.util.Log.w(GrokBridge.TAG, "Could not hand Grok Bot its call link; the call goes on", failed);
            return false;
        }
    }

    void tellBot(Application app) {
        if (main == null) return;
        main.postDelayed(() -> {
            if (botId != null) {
                // The call service has said which bot, maybe before this line was there to say it on.
                if (botTold != null) tell.accept(botTold);
                return;
            }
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
