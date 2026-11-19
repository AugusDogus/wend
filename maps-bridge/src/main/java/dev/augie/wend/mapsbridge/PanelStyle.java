package dev.augie.wend.mapsbridge;

import android.app.Activity;
import android.app.Application;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.util.Log;
import android.view.Display;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Runs inside Google Maps. While Maps sits in Wend's panel (on Wend's own display, not the main
 * one) it fits Maps' home screen into Wend's card: the Explore / You / Contribute tabs and, when
 * not navigating, the explore sheet go; the search bar becomes a 16 dp continuous-corner shape of
 * Wend's glass, 12 dp in from the card's edges (Wend's spacing unit, and 28 − 12, concentric with
 * the card's 28 dp corners), without the Lens chip; and the map buttons' column moves 12 dp in
 * from the card's right edge. Each view is found by its resource name, which Maps' code keeps, and
 * is put back as it was when Maps moves to the main display, as when it opens fullscreen. Maps
 * re-lays out and re-shows its views often, so this applies after each layout.
 */
final class PanelStyle implements Application.ActivityLifecycleCallbacks {
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    /** Wend's spacing unit and inner corner radius, in dp. */
    private static final int SPACE_DP = 12, INNER_RADIUS_DP = 16;
    /** Wend's glass, opaque enough to read over the map. */
    private static final int GLASS = 0xF0141828, GLASS_EDGE = 0x2EFFFFFF;

    /** What a view looked like before it was styled, to put it back. */
    private static final class Before {
        final float translationX, translationY, elevation;
        final Drawable background;

        Before(View view) {
            translationX = view.getTranslationX();
            translationY = view.getTranslationY();
            elevation = view.getElevation();
            background = view.getBackground();
        }

        void restore(View view) {
            view.setTranslationX(translationX);
            view.setTranslationY(translationY);
            view.setElevation(elevation);
            view.setBackground(background);
        }
    }

    private final Map<View, Before> styled = new WeakHashMap<>();
    /** Widths changed, to put back. */
    private final Map<View, Integer> widths = new WeakHashMap<>();
    private final Map<Activity, ViewTreeObserver.OnGlobalLayoutListener> watching = new WeakHashMap<>();
    private boolean logged;

    /**
     * The views hidden here, and the visibility Maps last asked of each: Maps keeps showing and
     * hiding them, so its own calls are held to hidden while the panel is styled and remembered,
     * and the view gets what Maps last asked when the styling ends.
     */
    private static final Map<View, Integer> hidden = new WeakHashMap<>(), wanted = new WeakHashMap<>();

    static void install(Application maps) {
        de.robv.android.xposed.XposedHelpers.findAndHookMethod(View.class, "setVisibility", int.class,
                new de.robv.android.xposed.XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        View view = (View) param.thisObject;
                        Integer held = hidden.get(view);
                        if (held == null || applying) return;
                        wanted.put(view, (Integer) param.args[0]);
                        param.args[0] = held;
                    }
                });
        maps.registerActivityLifecycleCallbacks(new PanelStyle());
    }

    /** Set while this class changes a visibility itself, which is not Maps asking. */
    private static boolean applying;

    @Override public void onActivityResumed(Activity activity) {
        if (!MAPS_ACTIVITY.equals(activity.getClass().getName()) || watching.containsKey(activity)) return;
        View root = activity.getWindow().getDecorView();
        ViewTreeObserver.OnGlobalLayoutListener listener = () -> apply(activity, root);
        watching.put(activity, listener);
        root.getViewTreeObserver().addOnGlobalLayoutListener(listener);
        apply(activity, root);
    }

    @Override public void onActivityDestroyed(Activity activity) {
        ViewTreeObserver.OnGlobalLayoutListener listener = watching.remove(activity);
        if (listener != null) activity.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(listener);
    }

    private void apply(Activity activity, View root) {
        try {
            @SuppressWarnings("deprecation")
            Display display = activity.getWindowManager().getDefaultDisplay();
            boolean inPanel = display != null && display.getDisplayId() != Display.DEFAULT_DISPLAY;
            if (!inPanel) {
                restoreAll();
                return;
            }
            float density = root.getResources().getDisplayMetrics().density;
            int space = Math.round(SPACE_DP * density);
            hide(root, "footer_container");
            // The explore sheet stays shown, as Maps hides its map buttons without it, but slides
            // below the card, out of sight and out of reach.
            View sheet = find(root, "custom_slider_container");
            if (sheet != null && !GuidanceState.guiding) {
                remember(sheet);
                if (sheet.getTranslationY() != root.getHeight()) sheet.setTranslationY(root.getHeight());
            } else {
                restore(sheet);
            }
            hold(find(root, "search_omnibox_live_view_entry_layout"), View.GONE);
            styleSearch(root, space, density);
            // The map buttons (layers, compass, directions, location) go: the card is the map alone.
            hide(root, "map_controls_container");
            hide(root, "on_map_secondary_action_button_container");
        } catch (RuntimeException error) {
            if (!logged) {
                logged = true;
                Log.w(MapsBridge.TAG, "Could not fit Maps' panel to Wend's card; Maps keeps its own layout. Logged once", error);
            }
        }
    }

    /**
     * The search bar: its pill (the first child of Maps' card around it) in Wend's glass and a
     * continuous 16 dp shape, its top left 12 dp from the card's; the card around it goes clear.
     */
    private void styleSearch(View root, int space, float density) {
        View omnibox = find(root, "mod_search_omnibox_layout");
        View card = omnibox == null ? null : cardAround(omnibox);
        if (!(card instanceof ViewGroup) || ((ViewGroup) card).getChildCount() == 0 || card.getWidth() == 0) return;
        View pill = ((ViewGroup) card).getChildAt(0);
        remember(card);
        remember(pill);
        if (!(pill.getBackground() instanceof Glass)) {
            card.setBackground(null);
            card.setElevation(0);
            pill.setBackground(new Glass(INNER_RADIUS_DP * density, Math.max(1, density / 2)));
        }
        // Maps paints its own capsule on layers inside the pill: those go clear, so only Wend's shape shows.
        clearInner(pill, pill.getWidth() * 3 / 4);
        // As wide as the card less its padding on both sides, now that no buttons sit beside it.
        int width = root.getWidth() - 2 * space + (card.getWidth() - pill.getWidth());
        ViewGroup.LayoutParams size = card.getLayoutParams();
        if (size != null && size.width != width && width > 0) {
            if (!widths.containsKey(card)) widths.put(card, size.width);
            size.width = width;
            card.setLayoutParams(size);
        }
        int[] at = new int[2], origin = new int[2];
        pill.getLocationInWindow(at);
        root.getLocationInWindow(origin);
        float left = at[0] - origin[0] - card.getTranslationX(), top = at[1] - origin[1] - card.getTranslationY();
        card.setTranslationX(space - left);
        card.setTranslationY(space - top);
        if (card.getParent() instanceof ViewGroup) ((ViewGroup) card.getParent()).setClipChildren(false);
    }

    /** Clears the backgrounds of {@code group}'s descendants at least {@code wide} pixels wide, remembering them. */
    private void clearInner(View group, int wide) {
        if (!(group instanceof ViewGroup)) return;
        ViewGroup parent = (ViewGroup) group;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child.getWidth() >= wide && child.getBackground() != null) {
                remember(child);
                child.setBackground(null);
            }
            clearInner(child, wide);
        }
    }

    private static View cardAround(View view) {
        for (View at = view; at != null && at.getParent() instanceof View; at = (View) at.getParent()) {
            if (at.getClass().getName().endsWith("CardView")) return at;
        }
        return null;
    }

    private void hide(View root, String name) { hold(find(root, name), View.INVISIBLE); }

    /** Holds {@code view} at {@code visibility}, whatever Maps asks, until the styling ends. */
    private void hold(View view, int visibility) {
        if (view == null) return;
        if (!hidden.containsKey(view)) wanted.put(view, view.getVisibility());
        hidden.put(view, visibility);
        if (view.getVisibility() != visibility) {
            applying = true;
            view.setVisibility(visibility);
            applying = false;
        }
    }

    private void remember(View view) {
        if (!styled.containsKey(view)) styled.put(view, new Before(view));
    }

    private void restore(View view) {
        if (view == null) return;
        Before before = styled.remove(view);
        if (before != null) before.restore(view);
    }

    private void restoreAll() {
        for (Map.Entry<View, Integer> entry : new WeakHashMap<>(hidden).entrySet()) {
            View view = entry.getKey();
            Integer asked = wanted.remove(view);
            hidden.remove(view);
            if (asked != null) {
                applying = true;
                view.setVisibility(asked);
                applying = false;
            }
        }
        for (Map.Entry<View, Integer> entry : new WeakHashMap<>(widths).entrySet()) {
            ViewGroup.LayoutParams size = entry.getKey().getLayoutParams();
            if (size != null) {
                size.width = entry.getValue();
                entry.getKey().setLayoutParams(size);
            }
        }
        widths.clear();
        if (styled.isEmpty()) return;
        for (Map.Entry<View, Before> entry : new WeakHashMap<>(styled).entrySet()) entry.getValue().restore(entry.getKey());
        styled.clear();
    }

    private static View find(View root, String name) {
        int id = root.getResources().getIdentifier(name, "id", root.getContext().getPackageName());
        return id == 0 ? null : root.findViewById(id);
    }

    /** Wend's glass in continuous corners: the same curve Wend draws, from figma-squircle's math. */
    private static final class Glass extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final float radius;

        Glass(float radius, float edgeWidth) {
            this.radius = radius;
            fill.setColor(GLASS);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(edgeWidth);
            edge.setColor(GLASS_EDGE);
        }

        @Override protected void onBoundsChange(Rect bounds) {
            RectF inside = new RectF(bounds);
            inside.inset(edge.getStrokeWidth() / 2, edge.getStrokeWidth() / 2);
            squircle(inside, radius, path);
        }

        @Override public void draw(Canvas canvas) {
            canvas.drawPath(path, fill);
            canvas.drawPath(path, edge);
        }

        @Override public void getOutline(Outline outline) { outline.setRoundRect(getBounds(), radius); }
        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter filter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Continuous corners (smoothing 0.6) all round {@code r}; see Wend's {@code Squircle}. */
    static void squircle(RectF r, float radius, Path out) {
        out.reset();
        float w = r.width(), h = r.height(), budget = Math.min(w, h) / 2, rad = Math.min(radius, budget), s = .6f;
        float p = (1 + s) * rad;
        if (p > budget) {
            p = budget;
            s = rad == 0 ? 0 : Math.max(0, p / rad - 1);
        }
        float measure = 90 * (1 - s);
        float arc = (float) (Math.sin(Math.toRadians(measure / 2)) * rad * Math.sqrt(2));
        float alpha = (90 - measure) / 2;
        float p34 = (float) (rad * Math.tan(Math.toRadians(alpha / 2)));
        float beta = 45 * s;
        float c = (float) (p34 * Math.cos(Math.toRadians(beta))), d = (float) (c * Math.tan(Math.toRadians(beta)));
        float b = (p - arc - c - d) / 3, a = 2 * b;
        float x = r.left, y = r.top;
        RectF oval = new RectF();
        out.moveTo(x + w - p, y);
        out.rCubicTo(a, 0, a + b, 0, a + b + c, d);
        oval.set(x + w - 2 * rad, y, x + w, y + 2 * rad);
        out.arcTo(oval, 270 + (90 - measure) / 2, measure, false);
        out.rCubicTo(d, c, d, b + c, d, a + b + c);
        out.lineTo(x + w, y + h - p);
        out.rCubicTo(0, a, 0, a + b, -d, a + b + c);
        oval.set(x + w - 2 * rad, y + h - 2 * rad, x + w, y + h);
        out.arcTo(oval, (90 - measure) / 2, measure, false);
        out.rCubicTo(-c, d, -(b + c), d, -(a + b + c), d);
        out.lineTo(x + p, y + h);
        out.rCubicTo(-a, 0, -(a + b), 0, -(a + b + c), -d);
        oval.set(x, y + h - 2 * rad, x + 2 * rad, y + h);
        out.arcTo(oval, 90 + (90 - measure) / 2, measure, false);
        out.rCubicTo(-d, -c, -d, -(b + c), -d, -(a + b + c));
        out.lineTo(x, y + p);
        out.rCubicTo(0, -a, 0, -(a + b), d, -(a + b + c));
        oval.set(x, y, x + 2 * rad, y + 2 * rad);
        out.arcTo(oval, 180 + (90 - measure) / 2, measure, false);
        out.rCubicTo(c, -d, b + c, -d, a + b + c, -d);
        out.close();
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) { }
    @Override public void onActivityStarted(Activity activity) { }
    @Override public void onActivityPaused(Activity activity) { }
    @Override public void onActivityStopped(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
}
