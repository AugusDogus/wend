package dev.augie.wend;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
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
 * The launcher's bar along the bottom of the screen, a glass card like the panels above it: the
 * pinned apps on the left and the clock and date on the right, all {@link Ui#SPACE_DP} in from its
 * edges. A grab handle at its top center opens the app drawer, as does a swipe up anywhere on the
 * bar: the drawer is a sheet that rises from it. Settings is in the drawer's header. Pins draw the
 * catalog's cached icons, cut to the bar's inner corners, and follow installs, removals and pin
 * changes live. A pin whose app is not installed is skipped here but stays stored. If the app list
 * cannot load, the pins come from PackageManager instead (see AppCatalog.pinnedApp).
 */
@SuppressLint("ViewConstructor")
final class Dock extends FrameLayout implements AppCatalog.Listener {
    interface Actions {
        void openApp(String packageName);
        void showApps();
    }

    private static final int FADE_MS = 150;

    private final AppCatalog catalog;
    private final Actions actions;
    private final LinearLayout slots;
    private final Map<String, ImageButton> buttons = new HashMap<>();
    private final int slop;
    private DockPins pins;
    /** The pins are reserved as empty slots until the catalog first loads. */
    private boolean waitingForApps = true;
    /** Where a touch went down, and whether it has become a swipe up that opened the drawer. */
    private float downX, downY;
    private boolean swiped;

    Dock(Context context, AppCatalog catalog, DockPins pins, Actions actions) {
        super(context);
        this.catalog = catalog;
        this.actions = actions;
        this.pins = pins;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        setBackground(Ui.glass(context));
        int space = Ui.dp(context, Ui.SPACE_DP);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        slots = new LinearLayout(context);
        slots.setOrientation(LinearLayout.HORIZONTAL);
        slots.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(slots, new LinearLayout.LayoutParams(-2, -1));
        row.addView(new View(context), new LinearLayout.LayoutParams(0, 1, 1));
        LinearLayout time = new LinearLayout(context);
        time.setOrientation(LinearLayout.VERTICAL);
        time.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        TextClock clock = new TextClock(context);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("HH:mm");
        clock.setTextColor(Ui.TEXT);
        clock.setTextSize(24);
        clock.setTypeface(Ui.medium());
        clock.setIncludeFontPadding(false);
        clock.setGravity(Gravity.END);
        time.addView(clock, new LinearLayout.LayoutParams(-1, -2));
        TextClock date = new TextClock(context);
        date.setFormat12Hour("EEE d MMM");
        date.setFormat24Hour("EEE d MMM");
        date.setTextColor(Ui.MUTED);
        date.setTextSize(12);
        date.setIncludeFontPadding(false);
        date.setGravity(Gravity.END);
        LinearLayout.LayoutParams dateLayout = new LinearLayout.LayoutParams(-1, -2);
        dateLayout.topMargin = Ui.dp(context, 4);
        time.addView(date, dateLayout);
        if (BuildConfig.WINDOWED_MAPS) time.setVisibility(View.GONE);
        row.addView(time, new LinearLayout.LayoutParams(Ui.dp(context, DockLayout.CLOCK_DP), -1));
        LayoutParams rowLayout = new LayoutParams(-1, -1);
        rowLayout.setMargins(space, space, space, space);
        addView(row, rowLayout);
        addView(new Handle(context), new LayoutParams(Ui.dp(context, DockLayout.HANDLE_DP), -1, Gravity.CENTER_HORIZONTAL));
        catalog.addListener(this);
        render();
    }

    /**
     * The drawer's grab handle, as the sheet draws its own: a short pill at the bar's top center.
     * The whole bar's height around it is its touch target; a tap opens the drawer.
     */
    private final class Handle extends View {
        private final Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF shape = new RectF();

        Handle(Context context) {
            super(context);
            pill.setColor(0x66FFFFFF);
            setContentDescription("All apps");
            setFocusable(true);
            setOnClickListener(v -> actions.showApps());
            setBackground(Ui.ripple(context, Ui.INNER_RADIUS_DP));
        }

        @Override protected void onDraw(Canvas canvas) {
            float width = Ui.dp(getContext(), 36), height = Ui.dp(getContext(), 4);
            float top = (Ui.dp(getContext(), Ui.SPACE_DP) - height) / 2;
            shape.set((getWidth() - width) / 2, top, (getWidth() + width) / 2, top + height);
            canvas.drawRoundRect(shape, height / 2, height / 2, pill);
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.Button");
        }
    }

    /** A swipe up anywhere on the bar, even one that starts on a pin, opens the drawer. */
    @Override public boolean onInterceptTouchEvent(MotionEvent event) { return track(event); }

    @Override public boolean onTouchEvent(MotionEvent event) {
        track(event);
        return true;
    }

    private boolean track(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                swiped = false;
                return false;
            case MotionEvent.ACTION_MOVE:
                float up = downY - event.getY(), across = Math.abs(event.getX() - downX);
                if (!swiped && up > 2 * slop && up > across) {
                    swiped = true;
                    actions.showApps();
                }
                return swiped;
            default:
                return swiped;
        }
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
        button.setImageDrawable(new SquircleDrawable(0, Ui.dp(getContext(), Ui.INNER_RADIUS_DP)).picture(app.icon));
        button.setContentDescription(app.label);
    }

    private LinearLayout.LayoutParams slot() {
        int size = Ui.dp(getContext(), DockLayout.BUTTON_DP);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(size, size);
        if (slots.getChildCount() > 0) layout.leftMargin = Ui.dp(getContext(), DockLayout.GAP_DP);
        return layout;
    }
}
