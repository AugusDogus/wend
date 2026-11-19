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
 * its right, and the pinned apps centered between them. A grab handle at its top center shows that
 * the app drawer is under it: a swipe up anywhere on the bar draws the drawer up under the finger.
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
    private final Map<String, ImageButton> buttons = new HashMap<>();
    private final int slop;
    private final Paint handle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF handleShape = new RectF();
    private DockPins pins;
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
        setWillNotDraw(false);
        handle.setColor(0x66FFFFFF);
        int space = Ui.dp(context, Ui.SPACE_DP), side = Ui.dp(context, DockLayout.SIDE_DP);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        // The clock and date, left-aligned and as wide as the Settings end, so the pins stay centered.
        LinearLayout time = new LinearLayout(context);
        time.setOrientation(LinearLayout.VERTICAL);
        time.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        TextClock clock = new TextClock(context);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("HH:mm");
        clock.setTextColor(Ui.TEXT);
        clock.setTextSize(22);
        clock.setTypeface(Ui.medium());
        clock.setIncludeFontPadding(false);
        time.addView(clock, new LinearLayout.LayoutParams(-2, -2));
        TextClock date = new TextClock(context);
        date.setFormat12Hour("EEE, MMM d");
        date.setFormat24Hour("EEE d MMM");
        date.setTextColor(Ui.MUTED);
        date.setTextSize(13);
        date.setIncludeFontPadding(false);
        LinearLayout.LayoutParams dateLayout = new LinearLayout.LayoutParams(-2, -2);
        dateLayout.topMargin = Ui.dp(context, 4);
        time.addView(date, dateLayout);
        if (BuildConfig.WINDOWED_MAPS) time.setVisibility(View.INVISIBLE);
        row.addView(time, new LinearLayout.LayoutParams(side, -1));
        row.addView(new View(context), new LinearLayout.LayoutParams(0, 1, 1));
        slots = new LinearLayout(context);
        slots.setOrientation(LinearLayout.HORIZONTAL);
        slots.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(slots, new LinearLayout.LayoutParams(-2, -1));
        row.addView(new View(context), new LinearLayout.LayoutParams(0, 1, 1));
        FrameLayout end = new FrameLayout(context);
        int target = Ui.dp(context, DockLayout.BUTTON_DP);
        ImageButton settings = Ui.iconButton(context, Ui.Icon.SETTINGS, "Settings", actions::showSettings);
        settings.setBackground(Ui.ripple(context, Ui.INNER_RADIUS_DP));
        // Its glyph, not its 48 dp target, lines up with the bar's padding, as the clock's text does.
        LayoutParams settingsLayout = new LayoutParams(target, target, Gravity.END | Gravity.CENTER_VERTICAL);
        settingsLayout.rightMargin = -settings.getPaddingRight();
        end.addView(settings, settingsLayout);
        end.setClipChildren(false);
        row.setClipChildren(false);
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

    /** The drawer's grab handle, as the sheet draws its own: a short pill in the bar's top padding. */
    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        float width = Ui.dp(getContext(), 36), height = Ui.dp(getContext(), 4);
        float top = (Ui.dp(getContext(), Ui.SPACE_DP) - height) / 2;
        handleShape.set((getWidth() - width) / 2, top, (getWidth() + width) / 2, top + height);
        canvas.drawRoundRect(handleShape, height / 2, height / 2, handle);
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
