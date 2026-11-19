package dev.augie.wend;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.drawable.BitmapDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import java.util.HashMap;
import java.util.Map;

/**
 * The launcher's bar along the bottom of the screen, a glass card like the panels above it: the
 * pinned apps and the fixed Apps button on the left, the fixed Settings button and the clock and
 * date on the right. Pins draw the catalog's cached icons and follow installs, removals and
 * pin changes live. A pin whose app is not installed is skipped here but stays stored. If the
 * app list cannot load, the pins come from PackageManager instead (see AppCatalog.pinnedApp).
 */
@SuppressLint("ViewConstructor")
final class Dock extends LinearLayout implements AppCatalog.Listener {
    interface Actions {
        void openApp(String packageName);
        void showApps();
        void showSettings();
    }

    private static final int FADE_MS = 150;

    private final AppCatalog catalog;
    private final Actions actions;
    private final LinearLayout slots;
    private final Map<String, ImageButton> buttons = new HashMap<>();
    private DockPins pins;
    /** The pins are reserved as empty slots until the catalog first loads. */
    private boolean waitingForApps = true;

    Dock(Context context, AppCatalog catalog, DockPins pins, Actions actions) {
        super(context);
        this.catalog = catalog;
        this.actions = actions;
        this.pins = pins;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        int padding = Ui.dp(context, DockLayout.PADDING_DP);
        setPadding(padding, 0, padding, 0);
        setBackground(Ui.glass(context));
        slots = new LinearLayout(context);
        slots.setOrientation(HORIZONTAL);
        slots.setGravity(Gravity.CENTER_VERTICAL);
        addView(slots, new LayoutParams(-2, -1));
        addView(Ui.iconButton(context, Ui.Icon.APPS, "Apps", actions::showApps), slot());
        addView(new View(context), new LayoutParams(0, 1, 1));
        addView(Ui.iconButton(context, Ui.Icon.SETTINGS, "Settings", actions::showSettings), slot());
        LinearLayout time = new LinearLayout(context);
        time.setOrientation(VERTICAL);
        time.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        TextClock clock = new TextClock(context);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("HH:mm");
        clock.setTextColor(Ui.TEXT);
        clock.setTextSize(22);
        clock.setTypeface(Ui.medium());
        clock.setGravity(Gravity.END);
        time.addView(clock, new LayoutParams(-1, -2));
        TextClock date = new TextClock(context);
        date.setFormat12Hour("EEE d MMM");
        date.setFormat24Hour("EEE d MMM");
        date.setTextColor(Ui.MUTED);
        date.setTextSize(12);
        date.setGravity(Gravity.END);
        time.addView(date, new LayoutParams(-1, -2));
        if (BuildConfig.WINDOWED_MAPS) time.setVisibility(View.GONE);
        addView(time, new LayoutParams(Ui.dp(context, DockLayout.CLOCK_DP), -1));
        catalog.addListener(this);
        render();
    }

    void setPins(DockPins next) {
        pins = next;
        render();
    }

    void release() { catalog.removeListener(this); }

    @Override public void onAppsChanged(AppCatalog catalog) { render(); }

    private void render() {
        if (catalog.status() == AppCatalog.Status.LOADING) {
            // Before the first load, hold the pins' space so the Apps button does not jump when the
            // icons arrive. A retry after a failed load keeps the buttons already shown until it ends.
            if (waitingForApps) {
                slots.removeAllViews();
                for (int i = 0; i < pins.size(); i++) slots.addView(new View(getContext()), slot());
            }
            return;
        }
        slots.removeAllViews();
        Map<String, ImageButton> previous = new HashMap<>(buttons);
        buttons.clear();
        for (String packageName : pins.packages()) {
            LauncherApp app = catalog.pinnedApp(packageName);
            if (app == null) continue;
            ImageButton button = previous.remove(packageName);
            if (button == null) button = button(packageName);
            if (button.getTag() != app) bind(button, app);
            buttons.put(packageName, button);
            slots.addView(button, slot());
        }
        if (waitingForApps) {
            waitingForApps = false;
            if (ValueAnimator.areAnimatorsEnabled()) {
                slots.setAlpha(0);
                slots.animate().alpha(1).setDuration(FADE_MS);
            }
        }
    }

    private ImageButton button(String packageName) {
        ImageButton button = new ImageButton(getContext());
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.setBackground(Ui.ripple(getContext(), 16));
        int padding = Ui.dp(getContext(), 4);
        button.setPadding(padding, padding, padding, padding);
        button.setOnClickListener(v -> actions.openApp(packageName));
        return button;
    }

    private void bind(ImageButton button, LauncherApp app) {
        button.setTag(app);
        button.setImageDrawable(new BitmapDrawable(getResources(), app.icon));
        button.setContentDescription(app.label);
    }

    private LayoutParams slot() {
        int size = Ui.dp(getContext(), DockLayout.BUTTON_DP);
        LayoutParams layout = new LayoutParams(size, size);
        layout.leftMargin = Ui.dp(getContext(), DockLayout.GAP_DP);
        return layout;
    }
}
