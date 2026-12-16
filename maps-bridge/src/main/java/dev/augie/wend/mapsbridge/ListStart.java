package dev.augie.wend.mapsbridge;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.TextView;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * PROTOTYPE: a Start button first in each row of Maps' search results that has Directions, so a
 * result can be driven to straight from the list.
 *
 * <p>Maps keeps a row's place out of reach of its views, so Start does what the driver would: it
 * presses the row's own Directions, and when Maps' route preview offers its Start
 * ({@code trip_details_footer_layout}), presses that. Maps routes to its own place for that row,
 * and guides under the place's name.
 *
 * <p>Maps draws its rows two ways: Android views (the actions a horizontal RecyclerView of chips)
 * or Litho (a horizontal scroll view of Litho hosts). Both are found the same way: the row's
 * Directions is the view described by Maps' {@code NAVIGATION} label or its
 * {@code ACCESSIBILITY_DIRECTIONS_TO} description, and its strip is the horizontal scroller
 * holding it. Litho takes no foreign views, so Start goes in the nearest plain FrameLayout above
 * the strip, over the strip's start; the strip is padded by Start's width so the chips begin after
 * it, and Start rides just before Directions as the strip scrolls. It looks like Maps' own Start:
 * its fill and ink ({@code colorPrimaryGoogle}, {@code colorOnPrimaryGoogle}), its navigation arrow
 * ({@code gs_navigation_vd_theme_24}) and its word ({@code START_NAVIGATION_BUTTON}), in the
 * chips' height, type and pill shape.
 */
final class ListStart implements Application.ActivityLifecycleCallbacks {
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    private static final String LIST = "search_list_layout", FOOTER = "trip_details_footer_layout";
    /** How long Start waits for Maps' route preview to offer its own Start, in ms. */
    private static final long WAIT_MS = 20_000;
    /** Maps' spacing between action chips, in dp. */
    private static final int GAP_DP = 8;

    /** A strip of a row's actions that Start was put before. */
    private static final class Strip {
        /** The strip's own start padding. */
        final int padding;
        /** The padding added for Start. */
        int added;
        /** Set when the strip was padded: it is scrolled back to its start once laid out so. */
        boolean rewind;
        /** The strip's Directions, which Start rides in front of as the strip scrolls. */
        java.lang.ref.WeakReference<View> directions = new java.lang.ref.WeakReference<>(null);

        Strip(int padding) {
            this.padding = padding;
        }
    }

    private final Map<View, Strip> strips = new WeakHashMap<>();
    /** Each strip's Start, in its host. */
    private final Map<View, TextView> starts = new WeakHashMap<>();
    private final Map<Activity, Boolean> watching = new WeakHashMap<>();
    private Labels labels;
    /** When Start was pressed and Maps' route preview is awaited: until this uptime, else 0. */
    private long waitingUntil;
    /** Set when a layout moved Start or a strip: that frame is skipped, and the next drawn. */
    private boolean changed;
    private boolean logged;

    /** Maps' labels this reads and shows, in its language. */
    private static final class Labels {
        final String directions, start;
        /** "Directions to %s" split at the place. */
        final String directionsToBefore, directionsToAfter;
        final String[] footerStarts;
        final int list, footer, icon, textAppearance, primary, onPrimary;

        Labels(Context maps) {
            Resources resources = maps.getResources();
            String pkg = maps.getPackageName();
            directions = string(resources, pkg, "NAVIGATION");
            start = string(resources, pkg, "START_NAVIGATION_BUTTON");
            String to = string(resources, pkg, "ACCESSIBILITY_DIRECTIONS_TO");
            int at = to == null ? -1 : to.indexOf("%");
            int end = at < 0 ? -1 : to.indexOf('s', at);
            directionsToBefore = end < 0 ? null : to.substring(0, at);
            directionsToAfter = end < 0 ? null : to.substring(end + 1);
            footerStarts = new String[]{string(resources, pkg, "PERSISTENT_FOOTER_START_BUTTON"),
                    string(resources, pkg, "ROUTE_START_NAV"), start};
            list = resources.getIdentifier(LIST, "id", pkg);
            footer = resources.getIdentifier(FOOTER, "id", pkg);
            icon = resources.getIdentifier("gs_navigation_vd_theme_24", "drawable", pkg);
            textAppearance = resources.getIdentifier("textAppearanceLabelLarge", "attr", pkg);
            primary = resources.getIdentifier("colorPrimaryGoogle", "attr", pkg);
            onPrimary = resources.getIdentifier("colorOnPrimaryGoogle", "attr", pkg);
        }

        /** What Start needs of Maps, or null if it has all of it. */
        String missing() {
            if (directions == null) return "string NAVIGATION";
            if (start == null) return "string START_NAVIGATION_BUTTON";
            if (list == 0) return "view " + LIST;
            if (footer == 0) return "view " + FOOTER;
            return null;
        }

        boolean isDirections(CharSequence described) {
            if (described == null) return false;
            String text = described.toString();
            if (text.equals(directions)) return true;
            return directionsToBefore != null && text.length() > directionsToBefore.length() + directionsToAfter.length()
                    && text.startsWith(directionsToBefore) && text.endsWith(directionsToAfter);
        }

        boolean isFooterStart(CharSequence described) {
            if (described == null) return false;
            String text = described.toString();
            for (String label : footerStarts) if (text.equals(label)) return true;
            return false;
        }

        private static String string(Resources resources, String pkg, String name) {
            int id = resources.getIdentifier(name, "string", pkg);
            return id == 0 ? null : resources.getString(id);
        }
    }

    private ListStart() { }

    static void install(Application maps) {
        ListStart listStart = new ListStart();
        // A touch anywhere but Start gives the driver back the route preview Start opens.
        XposedHelpers.findAndHookMethod(Activity.class, "dispatchTouchEvent", MotionEvent.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (((MotionEvent) param.args[0]).getActionMasked() == MotionEvent.ACTION_DOWN) listStart.waitingUntil = 0;
            }
        });
        maps.registerActivityLifecycleCallbacks(listStart);
    }

    @Override public void onActivityResumed(Activity activity) {
        if (!MAPS_ACTIVITY.equals(activity.getClass().getName()) || watching.containsKey(activity)) return;
        watching.put(activity, Boolean.TRUE);
        View root = activity.getWindow().getDecorView();
        ViewTreeObserver observer = root.getViewTreeObserver();
        observer.addOnGlobalLayoutListener(() -> apply(root));
        // Start and the chips it moves would otherwise draw once each in their old places.
        observer.addOnPreDrawListener(() -> {
            if (waitingUntil != 0 && labels != null) pressFooterStart(root);
            // A strip scrolls without laying out: Start follows its Directions each frame.
            for (Map.Entry<View, TextView> entry : starts.entrySet()) place(entry.getKey(), entry.getValue());
            if (!changed) return true;
            changed = false;
            return false;
        });
    }

    private void apply(View root) {
        if (labels == null) {
            labels = new Labels(root.getContext());
            String missing = labels.missing();
            if (missing != null) Log.w(MapsBridge.TAG, "Maps has no " + missing + "; its search results get no Start");
        }
        if (labels.missing() != null) return;
        View found = root.findViewById(labels.list);
        if (!(found instanceof ViewGroup)) return;
        ViewGroup list = (ViewGroup) found;
        for (int i = 0; i < list.getChildCount(); i++) {
            View row = list.getChildAt(i);
            if (row instanceof ViewGroup && row.getVisibility() == View.VISIBLE) fit((ViewGroup) row);
        }
    }

    /** Puts Start before the row's Directions, or takes it away from a row that has none now. */
    private void fit(ViewGroup row) {
        View directions = findDirections(row);
        View strip = directions == null ? null : stripOf(directions, row);
        // A reused row may hold Start from its last result, in a strip with no Directions now.
        for (Map.Entry<View, TextView> entry : starts.entrySet()) {
            View other = entry.getKey();
            if (other != strip && isWithin(other, row)) giveBack(other, entry.getValue());
        }
        if (strip == null) return;
        ViewGroup host = hostOf(strip, row);
        if (host == null) return;
        Strip state = strips.get(strip);
        if (state == null) {
            state = new Strip(strip.getPaddingLeft());
            strips.put(strip, state);
        }
        state.directions = new java.lang.ref.WeakReference<>(directions);
        View face = directions;
        TextView start = starts.get(strip);
        if (start == null || start.getParent() != host) {
            if (start != null && start.getParent() instanceof ViewGroup) ((ViewGroup) start.getParent()).removeView(start);
            start = newStart(host.getContext(), face.getHeight(), directions);
            host.addView(start, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, face.getHeight(), Gravity.TOP | Gravity.START));
            starts.put(strip, start);
            changed = true;
            if (!logged) {
                logged = true;
                Log.i(MapsBridge.TAG, "Adding Start to Maps' search results (\"" + labels.start + "\")");
            }
            return; // Measured in the next layout.
        }
        start.setVisibility(View.VISIBLE);
        if (state.rewind) {
            // A list of chips keeps its first chip where it was as its padding grows, scrolled.
            state.rewind = false;
            strip.scrollBy(-Math.max(strip.getWidth(), 1) * 10, 0);
        }
        int added = start.getWidth() == 0 ? 0 : start.getWidth() + dp(strip, GAP_DP);
        if (added == 0) return;
        if (state.added != added || strip.getPaddingLeft() != state.padding + added) {
            state.added = added;
            // The chips scroll out under Start's room, as they scrolled out at the strip's edge.
            if (strip instanceof ViewGroup) ((ViewGroup) strip).setClipToPadding(false);
            strip.setPadding(state.padding + added, strip.getPaddingTop(), strip.getPaddingRight(), strip.getPaddingBottom());
            state.rewind = true;
            changed = true;
        }
        place(strip, start);
    }

    /** Puts Start just before its strip's Directions, where the strip has scrolled it. */
    private void place(View strip, TextView start) {
        Strip state = strips.get(strip);
        View directions = state == null ? null : state.directions.get();
        if (directions == null || start.getVisibility() != View.VISIBLE || !(start.getParent() instanceof View)) return;
        View host = (View) start.getParent();
        if (!directions.isAttachedToWindow() || !isWithin(directions, strip)) {
            // Its Directions scrolled out of the strip's reach: Start is out of sight with it.
            if (start.getTranslationX() != -start.getWidth()) start.setTranslationX(-start.getWidth());
            return;
        }
        float x = leftIn(directions, host) - state.added;
        float y = topIn(directions, host);
        if (start.getTranslationX() != x || start.getTranslationY() != y) {
            // Set before this frame draws, so it needs no frame of its own.
            start.setTranslationX(x);
            start.setTranslationY(y);
        }
    }

    private void giveBack(View strip, TextView start) {
        Strip state = strips.get(strip);
        if (state != null && state.added != 0) {
            strip.setPadding(state.padding, strip.getPaddingTop(), strip.getPaddingRight(), strip.getPaddingBottom());
            state.added = 0;
            changed = true;
        }
        if (start.getVisibility() != View.GONE) {
            start.setVisibility(View.GONE);
            changed = true;
        }
    }

    /** Maps' Start in its route preview, pressed once it shows while Start waits. */
    private void pressFooterStart(View root) {
        if (SystemClock.uptimeMillis() > waitingUntil) {
            waitingUntil = 0;
            Log.i(MapsBridge.TAG, "Maps' route preview offered no Start in time; it is left to the driver");
            return;
        }
        View footer = root.findViewById(labels.footer);
        View label = footer == null || !footer.isShown() ? null : find(footer, view -> view.isShown()
                && (labels.isFooterStart(view.getContentDescription()) || view instanceof TextView && labels.isFooterStart(((TextView) view).getText())));
        View start = label == null ? null : clickableOf(label, footer);
        if (start == null || !start.isEnabled()) return;
        waitingUntil = 0;
        Log.i(MapsBridge.TAG, "Starting guidance from Maps' search results");
        start.post(start::performClick);
    }

    private TextView newStart(Context context, int height, View directions) {
        Button start = new Button(context);
        TypedValue value = new TypedValue();
        if (labels.textAppearance != 0 && context.getTheme().resolveAttribute(labels.textAppearance, value, true)) {
            start.setTextAppearance(value.resourceId);
        }
        if (directions instanceof TextView) {
            // A chip's own text, as Maps sets it.
            start.setTypeface(((TextView) directions).getTypeface());
            start.setTextSize(TypedValue.COMPLEX_UNIT_PX, ((TextView) directions).getTextSize());
        }
        int fill = color(context, labels.primary, 0xFF58B9CA), ink = color(context, labels.onPrimary, 0xFF002025);
        start.setAllCaps(false);
        start.setText(labels.start);
        start.setTextColor(ink);
        start.setContentDescription(labels.start);
        start.setGravity(Gravity.CENTER_VERTICAL);
        start.setMinWidth(0);
        start.setMinimumWidth(0);
        start.setMinHeight(0);
        start.setMinimumHeight(0);
        start.setStateListAnimator(null);
        start.setPadding(dp(directions, 12), 0, dp(directions, 16), 0);
        start.setCompoundDrawablePadding(dp(directions, 8));
        Drawable icon = labels.icon == 0 ? null : context.getDrawable(labels.icon);
        if (icon != null) {
            icon = icon.mutate();
            icon.setTint(ink);
            int size = dp(directions, 18);
            icon.setBounds(0, 0, size, size);
            start.setCompoundDrawablesRelative(icon, null, null, null);
        }
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(fill);
        pill.setCornerRadius(height / 2f);
        start.setBackground(new RippleDrawable(ColorStateList.valueOf((ink & 0x00FFFFFF) | 0x33000000), pill, null));
        start.setOnClickListener(pressed -> {
            ViewGroup row = rowOf(pressed);
            View now = findDirections(row);
            View target = now == null ? null : clickableOf(now, row);
            if (target == null) return;
            waitingUntil = SystemClock.uptimeMillis() + WAIT_MS;
            target.performClick();
        });
        return start;
    }

    /** The row of Maps' results list that holds {@code view}. */
    private ViewGroup rowOf(View view) {
        View at = view;
        while (at.getParent() instanceof View) {
            View parent = (View) at.getParent();
            if (parent.getId() == labels.list) return at instanceof ViewGroup ? (ViewGroup) at : null;
            at = parent;
        }
        return null;
    }

    private View findDirections(ViewGroup row) {
        if (row == null) return null;
        return find(row, view -> labels.isDirections(view.getContentDescription()) && stripOf(view, row) != null && clickableOf(view, row) != null);
    }

    /** The horizontal scroller in {@code row} holding {@code view}, or null. */
    private static View stripOf(View view, View row) {
        for (View at = view; at != row && at.getParent() instanceof View; at = (View) at.getParent()) {
            if (at instanceof HorizontalScrollView || isRecyclerView(at.getClass())) return at;
        }
        return null;
    }

    /** The nearest plain FrameLayout above {@code strip} in {@code row}, which takes Start. */
    private static ViewGroup hostOf(View strip, View row) {
        for (View at = strip; at != row && at.getParent() instanceof View; ) {
            at = (View) at.getParent();
            if (at instanceof FrameLayout && !(at instanceof HorizontalScrollView) && !(at instanceof ScrollView)) return (ViewGroup) at;
        }
        return null;
    }

    /** What takes a chip's taps: the chip, or the touch target around it. */
    private static View clickableOf(View chip, View row) {
        for (View at = chip; at != row && at instanceof View; at = at.getParent() instanceof View ? (View) at.getParent() : row) {
            if (at.isClickable()) return at;
        }
        return null;
    }

    private static boolean isRecyclerView(Class<?> type) {
        for (Class<?> at = type; at != null && at != View.class; at = at.getSuperclass()) {
            String name = at.getName();
            if (name.equals("android.support.v7.widget.RecyclerView") || name.equals("androidx.recyclerview.widget.RecyclerView")) return true;
        }
        return false;
    }

    private static boolean isWithin(View view, View ancestor) {
        for (View at = view; at != null; at = at.getParent() instanceof View ? (View) at.getParent() : null) {
            if (at == ancestor) return true;
        }
        return false;
    }

    /** Where {@code view} shows, left of {@code ancestor}'s start, in pixels. */
    private static int leftIn(View view, View ancestor) {
        int[] a = new int[2], b = new int[2];
        view.getLocationInWindow(a);
        ancestor.getLocationInWindow(b);
        return a[0] - b[0];
    }

    private static int topIn(View view, View ancestor) {
        int[] a = new int[2], b = new int[2];
        view.getLocationInWindow(a);
        ancestor.getLocationInWindow(b);
        return a[1] - b[1];
    }

    private interface Test { boolean matches(View view); }

    private static View find(View view, Test test) {
        if (test.matches(view)) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = find(group.getChildAt(i), test);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static int color(Context context, int attr, int otherwise) {
        TypedValue value = new TypedValue();
        if (attr == 0 || !context.getTheme().resolveAttribute(attr, value, true)) return otherwise;
        if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT && value.type <= TypedValue.TYPE_LAST_COLOR_INT) return value.data;
        if (value.resourceId != 0) {
            try { return context.getColor(value.resourceId); }
            catch (Resources.NotFoundException notColor) { return otherwise; }
        }
        return otherwise;
    }

    private static int dp(View view, int dp) {
        return Math.round(dp * view.getResources().getDisplayMetrics().density);
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) { }
    @Override public void onActivityStarted(Activity activity) { }
    @Override public void onActivityPaused(Activity activity) { }
    @Override public void onActivityStopped(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
    @Override public void onActivityDestroyed(Activity activity) { }
}
