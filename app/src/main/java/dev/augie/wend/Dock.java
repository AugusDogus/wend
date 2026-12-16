package dev.augie.wend;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import java.util.HashMap;
import java.util.Map;

/**
 * The launcher's bar along the bottom of the screen, a glass card like the panels above it, its
 * contents {@link Ui#SPACE_DP} in from its edges: the clock and date at its left end, Settings at
 * its right, and the pinned apps centered between them. A swipe up anywhere on the bar draws the
 * app drawer up under the finger; the drawer carries the grab handle, and the bar has none, as its
 * padding leaves no room for one clear of the icons.
 * Pins draw the catalog's cached icons, cut to the bar's inner corners, and follow installs,
 * removals and pin changes live. A pin whose app is not installed is skipped here but stays
 * stored. If the app list cannot load, the pins come from PackageManager instead (see
 * AppCatalog.pinnedApp).
 */
@SuppressLint("ViewConstructor")
final class Dock extends FrameLayout implements AppCatalog.Listener {
    interface Actions {
        void openApp(String packageName);
        /** Opens the drawer at once, as for accessibility services. */
        void showApps();
        /** A swipe up the bar has gone {@code up} pixels: the drawer follows it. */
        void dragApps(float up);
        /** That swipe ended at {@code upVelocity} pixels a second. */
        void releaseApps(float upVelocity);
        void showSettings();
    }

    private static final int FADE_MS = 150;

    private final AppCatalog catalog;
    private final Actions actions;
    private final LinearLayout slots;
    /** PROTOTYPE: the bar's shape: along the bottom, a rail down the side, or short (no Settings). */
    enum Shape { BAR, RAIL, SHORT, PINS }
    private Shape shape = Shape.BAR;
    private LinearLayout row, time;
    private FrameLayout start, end;
    private TextClock date;
    private float timeShift;
    private final Map<String, ImageButton> buttons = new HashMap<>();
    private final int slop;
    private DockPins pins;
    /** PROTOTYPE: in Hug, an Apps tile after the pins opens the drawer, the row in Maps having no swipe. */
    private ImageButton appsTile;
    /** The pins are reserved as empty slots until the catalog first loads. */
    private boolean waitingForApps = true;
    /** Where a touch went down, whether it has become a swipe up the bar, and how fast it moves. */
    private float downX, downY;
    private boolean swiping;
    private VelocityTracker velocity;

    Dock(Context context, AppCatalog catalog, DockPins pins, Actions actions) {
        super(context);
        this.catalog = catalog;
        this.actions = actions;
        this.pins = pins;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        setBackground(Ui.glass(context));
        int space = Ui.dp(context, Ui.SPACE_DP), side = Ui.dp(context, DockLayout.SIDE_DP);
        row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        // The time centered over the date, one block at the start of an end as wide as the Settings
        // end, so the pins stay centered.
        start = new FrameLayout(context);
        time = clock(context, 24, 13);
        date = (TextClock) time.getChildAt(1);
        timeShift = time.getTranslationY();
        if (BuildConfig.WINDOWED_MAPS) time.setVisibility(View.INVISIBLE);
        // As wide as its wider line, so that line starts on the bar's padding line.
        start.addView(time, new LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));
        row.addView(start, new LinearLayout.LayoutParams(side, -1));
        row.addView(new View(context), new LinearLayout.LayoutParams(0, 1, 1));
        slots = new LinearLayout(context);
        slots.setOrientation(LinearLayout.HORIZONTAL);
        slots.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(slots, new LinearLayout.LayoutParams(-2, -1));
        row.addView(new View(context), new LinearLayout.LayoutParams(0, 1, 1));
        end = new FrameLayout(context);
        int target = Ui.dp(context, DockLayout.BUTTON_DP);
        // A lone glyph in the bar's end: its 48 dp target on the padding line, so the glyph sits as far
        // from the end as from the top and bottom, and the press ripple's 16 dp corner is concentric
        // with the bar's 28 dp one.
        ImageButton settings = Ui.iconButton(context, Ui.Icon.SETTINGS, "Settings", actions::showSettings);
        settings.setBackground(Ui.ripple(context, Ui.INNER_RADIUS_DP));
        end.addView(settings, new LayoutParams(target, target, Gravity.END | Gravity.CENTER_VERTICAL));
        row.addView(end, new LinearLayout.LayoutParams(side, -1));
        LayoutParams rowLayout = new LayoutParams(-1, -1);
        rowLayout.setMargins(space, space, space, space);
        addView(row, rowLayout);
        // Services that cannot swipe open the drawer through this action on the bar.
        setAccessibilityDelegate(new AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.addAction(new AccessibilityNodeInfo.AccessibilityAction(R.id.action_all_apps, "All apps"));
            }

            @Override public boolean performAccessibilityAction(View host, int action, android.os.Bundle arguments) {
                if (action != R.id.action_all_apps) return super.performAccessibilityAction(host, action, arguments);
                actions.showApps();
                return true;
            }
        });
        catalog.addListener(this);
        render();
    }

    /**
     * The time over the date, {@code timeSp} and {@code dateSp} tall, centered by its ink (from the
     * time's cap height to the date's baseline) through its translation, not by its box: the box adds
     * the time's ascent above its capitals and the date's descent below its line. Tabular figures
     * keep its center still as the minutes change; the lines are spaced by baseline, not by padding.
     */
    static LinearLayout clock(Context context, int timeSp, int dateSp) {
        LinearLayout time = new LinearLayout(context);
        time.setOrientation(LinearLayout.VERTICAL);
        time.setGravity(Gravity.CENTER_HORIZONTAL);
        TextClock clock = new TextClock(context);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("HH:mm");
        clock.setTextColor(Ui.TEXT);
        clock.setTextSize(timeSp);
        clock.setTypeface(Ui.medium());
        clock.setFontFeatureSettings("tnum");
        clock.setLetterSpacing(-.01f);
        clock.setIncludeFontPadding(false);
        clock.setLastBaselineToBottomHeight(0);
        time.addView(clock, new LinearLayout.LayoutParams(-2, -2));
        TextClock date = new TextClock(context);
        date.setFormat12Hour("EEE, MMM d");
        date.setFormat24Hour("EEE d MMM");
        date.setTextColor(Ui.MUTED);
        date.setTextSize(dateSp);
        date.setFontFeatureSettings("tnum");
        date.setIncludeFontPadding(false);
        date.setFirstBaselineToTopHeight(Math.round(Ui.dp(context, DockLayout.DATE_BASELINE_DP) * dateSp / 13f));
        time.addView(date, new LinearLayout.LayoutParams(-2, -2));
        Rect cap = new Rect();
        clock.getPaint().getTextBounds("0", 0, 1, cap);
        float above = -clock.getPaint().getFontMetrics().ascent + cap.top;
        float below = date.getPaint().getFontMetrics().descent;
        time.setTranslationY(-(above - below) / 2);
        return time;
    }

    /**
     * PROTOTYPE: the Apps tile, shaped as a pin: a light square in the pins' inner corners, the apps
     * glyph on it at the size Settings' is. Wend's row and the row in Maps both make it here.
     */
    static ImageButton appsTile(Context context) {
        ImageButton tile = new ImageButton(context);
        tile.setScaleType(ImageView.ScaleType.FIT_CENTER);
        tile.setBackground(new SquircleDrawable(0x29FFFFFF, Ui.dp(context, Ui.INNER_RADIUS_DP)).edge(0x1AFFFFFF, Math.max(1, Ui.dp(context, 1) / 2f)));
        tile.setImageDrawable(new Ui.Symbol(Ui.Icon.APPS, Ui.TEXT));
        int padding = Ui.dp(context, 12);
        tile.setPadding(padding, padding, padding, padding);
        tile.setForeground(Ui.ripple(context, Ui.INNER_RADIUS_DP));
        tile.setContentDescription("All apps");
        return tile;
    }

    /** The pinned apps, in order. */
    java.util.List<String> pinnedPackages() { return pins.packages(); }

    /** PROTOTYPE: how wide the bar is as {@link Shape#PINS}, hugging its pins. */
    int pinsWidth() {
        int n = Math.max(1, slots.getChildCount()), space = Ui.dp(getContext(), Ui.SPACE_DP);
        return n * Ui.dp(getContext(), DockLayout.BUTTON_DP) + (n - 1) * Ui.dp(getContext(), DockLayout.GAP_DP) + 2 * space;
    }

    /** A swipe up anywhere on the bar, even one that starts on a pin, draws the drawer up. */
    @Override public boolean onInterceptTouchEvent(MotionEvent event) { return track(event); }

    @Override public boolean onTouchEvent(MotionEvent event) {
        track(event);
        return true;
    }

    private boolean track(MotionEvent event) {
        if (velocity == null) velocity = VelocityTracker.obtain();
        velocity.addMovement(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                swiping = false;
                return false;
            case MotionEvent.ACTION_MOVE: {
                float up = downY - event.getY(), across = Math.abs(event.getX() - downX);
                if (!swiping && up > 2 * slop && up > across) {
                    swiping = true;
                    // The drawer starts where the finger is now, not where it crossed the slop.
                    downY = event.getY() + up;
                }
                if (swiping) actions.dragApps(downY - event.getY());
                return swiping;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                boolean was = swiping;
                if (swiping) {
                    velocity.computeCurrentVelocity(1000);
                    actions.releaseApps(-velocity.getYVelocity());
                }
                swiping = false;
                velocity.recycle();
                velocity = null;
                return was;
            }
            default:
                return swiping;
        }
    }

    void setPins(DockPins next) {
        pins = next;
        render();
    }

    /** The bar's glass frosts what of {@code background} is behind it. */
    void showOver(MovingBackground background) { CardFrost.frost(this, background, Ui.dp(getContext(), Ui.CARD_RADIUS_DP)); }

    void release() { catalog.removeListener(this); }

    @Override public void onAppsChanged(AppCatalog catalog) { render(); }

    private void render() {
        if (catalog.status() == AppCatalog.Status.LOADING) {
            // Before the first load, hold the pins' space so the Apps button does not jump when the
            // icons arrive. A retry after a failed load keeps the buttons already shown until it ends.
            if (waitingForApps) {
                slots.removeAllViews();
                for (int i = 0; i < pins.size() + (shape == Shape.PINS ? 1 : 0); i++) slots.addView(new View(getContext()), slot());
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
        if (shape == Shape.PINS) {
            if (appsTile == null) {
                appsTile = appsTile(getContext());
                appsTile.setOnClickListener(v -> actions.showApps());
            }
            slots.addView(appsTile, slot());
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
        button.setScaleType(ImageView.ScaleType.FIT_XY);
        button.setBackground(null);
        button.setPadding(0, 0, 0, 0);
        button.setForeground(Ui.ripple(getContext(), Ui.INNER_RADIUS_DP));
        button.setOnClickListener(v -> actions.openApp(packageName));
        return button;
    }

    private void bind(ImageButton button, LauncherApp app) {
        button.setTag(app);
        // Every icon in the bar's inner corner shape, whatever shape its app draws.
        button.setImageDrawable(Ui.appIcon(getContext(), app.icon, Ui.dp(getContext(), Ui.INNER_RADIUS_DP)));
        button.setContentDescription(app.label);
    }

    private LinearLayout.LayoutParams slot() {
        int size = Ui.dp(getContext(), DockLayout.BUTTON_DP);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(size, size);
        if (slots.getChildCount() > 0) {
            if (shape == Shape.RAIL) layout.topMargin = Ui.dp(getContext(), DockLayout.GAP_DP);
            else layout.leftMargin = Ui.dp(getContext(), DockLayout.GAP_DP);
        }
        return layout;
    }

    /** PROTOTYPE: lays the bar out along the bottom, down the side, or short. */
    void shape(Shape next) {
        if (next == shape) return;
        shape = next;
        Context context = getContext();
        int side = Ui.dp(context, DockLayout.SIDE_DP), target = Ui.dp(context, DockLayout.BUTTON_DP);
        boolean rail = next == Shape.RAIL;
        row.setOrientation(rail ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        row.setGravity(rail ? Gravity.CENTER_HORIZONTAL : Gravity.CENTER_VERTICAL);
        slots.setOrientation(rail ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        slots.setGravity(rail ? Gravity.CENTER_HORIZONTAL : Gravity.CENTER_VERTICAL);
        date.setFormat12Hour(rail ? "EEE d" : "EEE, MMM d");
        time.setTranslationY(rail ? 0 : timeShift);
        ((LayoutParams) time.getLayoutParams()).gravity = rail ? Gravity.CENTER_HORIZONTAL | Gravity.TOP
                : Gravity.START | Gravity.CENTER_VERTICAL;
        start.setLayoutParams(rail ? new LinearLayout.LayoutParams(-1, -2)
                : next == Shape.SHORT ? new LinearLayout.LayoutParams(-2, -1) : new LinearLayout.LayoutParams(side, -1));
        if (next == Shape.SHORT) ((LinearLayout.LayoutParams) start.getLayoutParams()).rightMargin = Ui.dp(context, Ui.SPACE_DP);
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            if (child == start || child == slots || child == end) continue;
            child.setLayoutParams(rail ? new LinearLayout.LayoutParams(1, 0, 1) : new LinearLayout.LayoutParams(0, 1, 1));
        }
        slots.setLayoutParams(rail ? new LinearLayout.LayoutParams(-2, -2) : new LinearLayout.LayoutParams(-2, -1));
        end.setVisibility(next == Shape.SHORT || next == Shape.PINS ? GONE : VISIBLE);
        start.setVisibility(next == Shape.PINS ? GONE : VISIBLE);
        end.setLayoutParams(rail ? new LinearLayout.LayoutParams(-1, target) : new LinearLayout.LayoutParams(side, -1));
        ((LayoutParams) end.getChildAt(0).getLayoutParams()).gravity = rail ? Gravity.CENTER
                : Gravity.END | Gravity.CENTER_VERTICAL;
        render();
        requestLayout();
    }
}
