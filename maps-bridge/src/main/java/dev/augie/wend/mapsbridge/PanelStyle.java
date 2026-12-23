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
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Runs inside Google Maps, which Wend shows in its card and opens fullscreen. It fits Maps' home
 * screen into Wend's card: the Explore / You / Contribute tabs and, when
 * not navigating, the explore sheet go; the search bar becomes a 16 dp continuous-corner shape of
 * Wend's glass, 12 dp in from the card's edges (Wend's spacing unit, and 28 − 12, concentric with
 * the card's 28 dp corners), without the Lens chip; and the map buttons' column moves 12 dp in
 * from the card's right edge. Each view is found by its resource name, which Maps' code keeps.
 * Fullscreen looks the same, so nothing changes look as Maps grows out of the card or back into
 * it. Maps re-lays out and re-shows its views often, so this applies after each layout.
 */
final class PanelStyle implements Application.ActivityLifecycleCallbacks {
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    /** Wend's spacing unit and inner corner radius, in dp. */
    private static final int SPACE_DP = 12, INNER_RADIUS_DP = 16, CARD_RADIUS_DP = 28;
    /** Wend's glass (#0B0D1E, with its hairline), opaque enough to read over the map. */
    private static final int GLASS = 0xFC0B0D1E, GLASS_EDGE = 0x2EFFFFFF;
    /** The tint over the frosted map ({@link MapFrost}): Wend's cards' glass. */
    private static final int FROSTED = 0x9E0B0D1E;
    /** A secondary button's fill on glass, as on Wend's media card. */
    private static final int ON_GLASS = 0x24FFFFFF;
    /** Wend's round button, in dp. */
    private static final int BUTTON_DP = 48;
    /** Wend's hairline divider, and its sheets' grab handle (36 x 4 dp). */
    private static final int DIVIDER = 0x17FFFFFF, HANDLE = 0x66FFFFFF, HANDLE_WIDTH_DP = 36, HANDLE_HEIGHT_DP = 4;

    /** What a view looked like before it was styled, to put it back. */
    private static final class Before {
        final float translationX, translationY, elevation;
        final Drawable background;
        final int imageAlpha;

        Before(View view) {
            translationX = view.getTranslationX();
            translationY = view.getTranslationY();
            elevation = view.getElevation();
            background = view.getBackground();
            imageAlpha = view instanceof android.widget.ImageView ? ((android.widget.ImageView) view).getImageAlpha() : -1;
        }

        void restore(View view) {
            view.setTranslationX(translationX);
            view.setTranslationY(translationY);
            view.setElevation(elevation);
            // The background Maps last asked for, if it asked while this one was held.
            painted.remove(view);
            Drawable last = asked.containsKey(view) ? asked.remove(view) : background;
            applying = true;
            view.setBackground(last);
            applying = false;
            if (imageAlpha >= 0) ((android.widget.ImageView) view).setImageAlpha(imageAlpha);
        }
    }

    private final Map<View, Before> styled = new WeakHashMap<>();
    /** Wend's button in place of Maps' map buttons in guidance; made once Maps shows in the card. */
    private NavMenu menu;
    /** Chips whose fill is recolored. */
    private final java.util.Set<View> tinted = java.util.Collections.newSetFromMap(new WeakHashMap<>());
    private final Map<Activity, ViewTreeObserver.OnGlobalLayoutListener> watching = new WeakHashMap<>();
    private boolean logged;

    /**
     * The views hidden here, and the visibility Maps last asked of each: Maps keeps showing and
     * hiding them, so its own calls are held to hidden while they are hidden here and remembered,
     * and the view gets what Maps last asked when it is given back ({@link #release}).
     */
    private static final Map<View, Integer> hidden = new WeakHashMap<>(), wanted = new WeakHashMap<>();
    /**
     * The same for backgrounds: those painted here, held (Maps sets some again often, as the
     * compass on each turn), and the one Maps last asked for each.
     */
    private static final Map<View, Drawable> painted = new WeakHashMap<>(), asked = new WeakHashMap<>();

    /**
     * PROTOTYPE: the part of the map Wend's glass leaves clear while guiding, in the map's own
     * pixels, or null to leave Maps' own. Maps places the car in what its UI leaves clear
     * ({@code MainLayout}'s visible-map rectangle); this narrows that to what Wend leaves clear.
     */
    static volatile Rect clearArea;

    /** Hooks Maps' visible-map rectangle: the one method of its main layout taking (int, boolean) and returning a Rect. */
    private static void hookClearArea(ClassLoader classes) {
        try {
            Class<?> layout = classes.loadClass("com.google.android.apps.gmm.base.layout.MainLayout");
            java.lang.reflect.Method found = null;
            for (java.lang.reflect.Method method : layout.getDeclaredMethods()) {
                Class<?>[] types = method.getParameterTypes();
                if (method.getReturnType() == Rect.class && types.length == 2 && types[0] == int.class && types[1] == boolean.class) {
                    if (found != null) throw new NoSuchMethodException("Maps' main layout has two visible-map rectangles");
                    found = method;
                }
            }
            if (found == null) throw new NoSuchMethodException("Maps' main layout has no visible-map rectangle");
            de.robv.android.xposed.XposedBridge.hookMethod(found, new de.robv.android.xposed.XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    Rect clear = clearArea, maps = (Rect) param.getResult();
                    if (clear == null || maps == null) return;
                    // Maps' own (see-through) cards and sheet no longer count, on any side (in a
                    // wide window Maps keeps a column at its left for them): Wend's glass does.
                    maps.left = clear.left;
                    maps.right = Math.max(clear.left, clear.right);
                    maps.top = clear.top;
                    maps.bottom = Math.max(clear.top, clear.bottom);
                }
            });
            Log.i(MapsBridge.TAG, "Maps places its car clear of Wend's glass (" + found.getName() + ")");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            Log.w(MapsBridge.TAG, "Maps places its car by its own UI only; Wend's glass can cover it", error);
        }
    }

    static void install(Application maps) {
        hookClearArea(maps.getClassLoader());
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
        de.robv.android.xposed.XposedHelpers.findAndHookMethod(View.class, "setBackgroundDrawable", Drawable.class,
                new de.robv.android.xposed.XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        View view = (View) param.thisObject;
                        if (applying || !painted.containsKey(view)) return;
                        Drawable held = painted.get(view);
                        if (param.args[0] == held) return;
                        asked.put(view, (Drawable) param.args[0]);
                        param.args[0] = held;
                    }
                });
        maps.registerActivityLifecycleCallbacks(new PanelStyle());
    }

    /** Set while this class changes a visibility or background itself, which is not Maps asking. */
    private static boolean applying;

    @Override public void onActivityResumed(Activity activity) {
        if (!MAPS_ACTIVITY.equals(activity.getClass().getName()) || watching.containsKey(activity)) return;
        View root = activity.getWindow().getDecorView();
        ViewTreeObserver.OnGlobalLayoutListener listener = () -> apply(activity, root);
        watching.put(activity, listener);
        root.getViewTreeObserver().addOnGlobalLayoutListener(listener);
        // Maps' sheets slide without laying out: their top edge is followed each frame.
        ViewTreeObserver.OnPreDrawListener sheet = () -> {
            followSheet(root);
            releaseScrims();
            return true;
        };
        following.put(activity, sheet);
        root.getViewTreeObserver().addOnPreDrawListener(sheet);
        apply(activity, root);
    }

    private final Map<Activity, ViewTreeObserver.OnPreDrawListener> following = new WeakHashMap<>();

    /**
     * The top of the sheet Maps shows over its card's foot (a place, a route to start, the arrival
     * card), in its window's pixels, or -1 with none: Wend's own glass along that foot goes behind
     * it, cut at this edge, as does the frost under that glass ({@link WendGlass}).
     */
    static volatile int sheetEdge = -1;

    private static void followSheet(View root) {
        int edge = -1, height = root.getHeight();
        android.view.WindowInsets insets = root.getRootWindowInsets();
        // Fullscreen, none of Wend's glass is over Maps.
        if (height > 0 && (insets == null || insets.getSystemWindowInsetTop() == 0)) {
            int[] origin = new int[2];
            root.getLocationInWindow(origin);
            float top = Float.NaN;
            View slider = find(root, "custom_slider_container"), footer = find(root, "footer_container");
            for (View group : new View[]{slider, footer}) {
                if (group == null || !group.isShown()) continue;
                float y = shownTop(group, origin, group == footer);
                if (!Float.isNaN(y) && y < height - 1) top = Float.isNaN(top) ? y : Math.min(top, y);
            }
            if (!Float.isNaN(top)) edge = Math.max(0, Math.round(top));
        }
        if (edge == sheetEdge) return;
        sheetEdge = edge;
        WendGlass.edgeMoved();
        TripReporter reporter = TripReporter.current();
        if (reporter == null) return;
        android.os.Bundle extras = new android.os.Bundle();
        extras.putInt("top", edge);
        reporter.tellWend("sheet", null, extras);
    }

    /**
     * The top of what shows of {@code group}: its glass (a sheet's), or with {@code whole} itself,
     * leaving out what is see-through (the trip sheet {@link GuidanceLayout} draws instead) and
     * what is slid away; NaN with none.
     */
    private static float shownTop(View group, int[] origin, boolean whole) {
        int[] at = new int[2];
        if (whole) {
            if (group.getAlpha() == 0 || group.getHeight() == 0) return Float.NaN;
            group.getLocationInWindow(at);
            return at[1] - origin[1];
        }
        float top = Float.NaN;
        java.util.ArrayDeque<View> queue = new java.util.ArrayDeque<>();
        queue.add(group);
        while (!queue.isEmpty()) {
            View view = queue.poll();
            if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0) continue;
            if (view.getBackground() instanceof Glass) {
                view.getLocationInWindow(at);
                float y = at[1] - origin[1];
                top = Float.isNaN(top) ? y : Math.min(top, y);
                continue;
            }
            if (view instanceof ViewGroup) {
                ViewGroup parent = (ViewGroup) view;
                for (int i = 0; i < parent.getChildCount(); i++) queue.add(parent.getChildAt(i));
            }
        }
        return top;
    }

    @Override public void onActivityDestroyed(Activity activity) {
        ViewTreeObserver.OnPreDrawListener sheet = following.remove(activity);
        if (sheet != null) activity.getWindow().getDecorView().getViewTreeObserver().removeOnPreDrawListener(sheet);
        ViewTreeObserver.OnGlobalLayoutListener listener = watching.remove(activity);
        if (listener != null) activity.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(listener);
    }

    /** This pass's views whose edges follow Maps' window as Wend resizes it ({@link WindowMotion}). */
    private final Map<View, Integer> anchors = new java.util.HashMap<>();

    private void anchor(View view, int edges) {
        if (view != null) anchors.put(view, edges);
    }

    private void apply(Activity activity, View root) {
        anchors.clear();
        try {
            View frame = find(root, "map_frame");
            View surface = frame instanceof ViewGroup && ((ViewGroup) frame).getChildCount() > 0 ? ((ViewGroup) frame).getChildAt(0) : null;
            MapFrost.map(surface instanceof android.view.SurfaceView ? (android.view.SurfaceView) surface : null);
            float density = root.getResources().getDisplayMetrics().density;
            int space = Math.round(SPACE_DP * density);
            scan(root);
            // Only Maps' home screen, its explore sheet and the Explore / You / Contribute tabs
            // under it, goes: a place's sheet (with Directions and Start), search results and a
            // route being planned (Start in the footer) stay.
            View explore = find(root, "explore_tab_home_title_card");
            View footer = find(root, "footer_container");
            // The tabs with Explore selected say so too, before Maps has its explore card (the car
            // wakes without it), or they cover Wend's row. On You and Contribute the tabs stay, as
            // the way back.
            boolean exploring = explore != null && explore.isAttachedToWindow() || exploreTabs(footer);
            if (exploring) hold(footer, View.INVISIBLE);
            else release(footer);
            // The explore sheet stays shown, as Maps hides its map buttons without it, but slides
            // below the card, out of sight and out of reach.
            View sheet = find(root, "custom_slider_container");
            if (sheet != null && !GuidanceState.guiding && exploring) {
                remember(sheet);
                if (sheet.getTranslationY() != root.getHeight()) sheet.setTranslationY(root.getHeight());
            } else if (sheet != null && sheet.getTranslationY() == root.getHeight()) {
                restore(sheet);
            }
            hold(find(root, "search_omnibox_live_view_entry_layout"), View.GONE);
            styleSearch(root, space, density);
            styleNavigation(root, space, density);
            styleRoundButtons(root, space, density);
            styleGuidanceLayout(root, density);
            WendGlass.attach(root);
            WendRow.attach(activity, root);
            // The map buttons (layers, compass, directions, location) go: the card is the map alone.
            hide(root, "map_controls_container");
            hide(root, "on_map_secondary_action_button_container");
            anchor(find(root, "custom_slider_container"), WindowMotion.BOTTOM);
            if (footer != null && footer.isShown()) anchor(footer, WindowMotion.BOTTOM);
            if (menu != null) anchor(menu, WindowMotion.BOTTOM | WindowMotion.RIGHT);
            WindowMotion.anchor(root, anchors, topInset(root));
            anchors.clear();
        } catch (RuntimeException error) {
            if (!logged) {
                logged = true;
                Log.w(MapsBridge.TAG, "Could not fit Maps' panel to Wend's card; Maps keeps its own layout. Logged once", error);
            }
        }
    }

    /**
     * The search bar, or the route's start and end while planning one: the first child of Maps'
     * card around it in Wend's glass and a continuous 16 dp shape, as wide as Wend's card less
     * 12 dp each side and its top left 12 dp from the card's; the card around it goes clear.
     * Fullscreen, Maps keeps it in a column with its category chips beside it: it ends where the
     * column does, which would cut off anything wider.
     */
    private void styleSearch(View root, int space, float density) {
        View omnibox = find(root, "mod_search_omnibox_layout");
        if (omnibox != null && omnibox.isShown()) styleCard(root, cardAround(omnibox), find(root, "search_omnibox_container"), space, density);
        alignChips(root, omnibox);
        View header = find(root, "header_container");
        if (header != null && header.isShown()) {
            styleCard(root, findClass(header, "com.google.android.material.card.MaterialCardView"), header, space, density);
        }
    }

    /** Fullscreen, Maps' category chips beside the search bar: centered on it, where {@link #styleCard} moved it. */
    private void alignChips(View root, View omnibox) {
        View chips = find(root, "below_search_omnibox_container"), bar = find(root, "search_omnibox_container");
        if (chips == null || bar == null) return;
        float y = 0;
        if (omnibox != null && omnibox.isShown() && chips.isShown() && chips.getHeight() > 0 && chips.getLeft() >= bar.getRight()) {
            int[] at = new int[2];
            omnibox.getLocationInWindow(at);
            float middle = at[1] + omnibox.getHeight() / 2f;
            chips.getLocationInWindow(at);
            y = Math.round(middle - (at[1] - chips.getTranslationY() + chips.getHeight() / 2f));
        }
        if (chips.getTranslationY() != y) chips.setTranslationY(y);
    }

    private void styleCard(View root, View card, View column, int space, float density) {
        if (!(card instanceof ViewGroup) || ((ViewGroup) card).getChildCount() == 0 || card.getWidth() == 0) return;
        View pill = ((ViewGroup) card).getChildAt(0);
        remember(card);
        remember(pill);
        if (!(pill.getBackground() instanceof Glass)) {
            card.setBackground(null);
            card.setElevation(0);
            pill.setBackground(new Glass(INNER_RADIUS_DP * density, INNER_RADIUS_DP * density, density));
        }
        // Maps paints its own capsule on layers inside the pill: those go clear, so only Wend's shape shows.
        clearInner(pill, pill.getWidth() * 3 / 4);
        int[] at = new int[2], origin = new int[2];
        root.getLocationInWindow(origin);
        // As wide as the card less its padding on both sides, now that no buttons sit beside it.
        int right = root.getWidth() - space;
        if (column != null && column.getWidth() > 0) {
            column.getLocationInWindow(at);
            right = Math.min(right, at[0] - origin[0] + column.getWidth());
        }
        int width = right - space + (card.getWidth() - pill.getWidth());
        ViewGroup.LayoutParams size = card.getLayoutParams();
        if (size != null && size.width != width && width > 0) {
            size.width = width;
            card.setLayoutParams(size);
        }
        pill.getLocationInWindow(at);
        float left = at[0] - origin[0] - card.getTranslationX(), top = at[1] - origin[1] - card.getTranslationY();
        card.setTranslationX(space - left);
        card.setTranslationY(space + topInset(root) - top);
        anchor(card, WindowMotion.TOP);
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

    /**
     * Navigation's own shapes in Wend's corners: the turn card a 16 dp continuous shape 12 dp in
     * from the card's edges (concentric with its 28 dp corners), the trip sheet's top corners the
     * card's 28 dp, and the speedometer 16 dp, each in Wend's glass in place of Maps'
     * surface. Maps' contents and their colors stay. Fullscreen, under the status bar, the turn
     * card is as wide as the sheet's column ({@link #alignColumn}).
     */
    private void styleNavigation(View root, int space, float density) {
        View slider = find(root, "custom_slider_container");
        float column = alignColumn(root, slider, space);
        View turnCard = seen.turnCard;
        if (turnCard != null && turnCard.getWidth() > 0) {
            // Measured, as its parents add padding of their own: its top left goes 12 dp from the card's.
            int[] at = new int[2], origin = new int[2];
            turnCard.getLocationInWindow(at);
            root.getLocationInWindow(origin);
            int left = at[0] - origin[0], top = at[1] - origin[1];
            int right = origin[0] + root.getWidth() - (at[0] + turnCard.getWidth());
            int wantTop = space + topInset(root), wantRight = Float.isNaN(column) ? space : Math.round(root.getWidth() - column);
            ViewGroup.LayoutParams size = turnCard.getLayoutParams();
            if (size instanceof ViewGroup.MarginLayoutParams && (left != space || top != wantTop || right != wantRight)) {
                ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) size;
                margins.setMargins(margins.leftMargin + space - left, margins.topMargin + wantTop - top,
                        margins.rightMargin + wantRight - right, margins.bottomMargin);
                turnCard.setLayoutParams(margins);
            }
            glassWide(turnCard, density, INNER_RADIUS_DP * density, INNER_RADIUS_DP * density);
            WindowMotion.place(turnCard, wantTop);
            anchor(turnCard, WindowMotion.TOP);
            checkGlass(turnCard);
        }
        // The trip sheet's background is drawn by the slider around it.
        if (slider != null && slider.getTranslationY() == 0) glassWide(slider, density, CARD_RADIUS_DP * density, 0);
        if (slider != null && GuidanceState.guiding) fillRoundButtons(root, slider, density);
        if (slider != null && slider.getTranslationY() == 0) styleHandles(slider, density);
        // Planning a route, the footer with Start covers the route sheet's scrolling bottom: in the
        // glass's color, opaque, as the sheet's own fills under it are cleared. Guiding, a prompt
        // of Maps' (an alert, a faster route) is a sheet of its own there, over Wend's row. On
        // arrival, where it lies over the arrival sheet's foot, the footer keeps Maps' own.
        View footer = find(root, "footer_container");
        boolean planning = footer != null && footer.isShown() && !GuidanceState.guiding, prompting = prompt(root) != null;
        if (planning && !(footer.getBackground() instanceof Cover)) paint(footer, new Cover());
        else if (prompting && !(footer.getBackground() instanceof Glass)) paint(footer, new Glass(CARD_RADIUS_DP * density, 0, density));
        else if (!planning && !prompting && footer != null
                && (footer.getBackground() instanceof Cover || footer.getBackground() instanceof Glass)) restore(footer);
        // Its own fills go clear over the cover; it counts as the surface.
        if (footer != null && footer.isShown()) themeWide(footer, density, 0, 0, true);
        View speed = find(root, "speedometer");
        if (speed != null && speed.getWidth() > 0) {
            // The box holds the speed and, beside it in some Maps builds, the speed limit sign: the
            // nearest view around both, and any around it no wider and only its padding taller.
            View limit = find(root, "speed_limit"), box = speed;
            while (limit != null && box.getParent() instanceof View && !contains(box, limit)) box = (View) box.getParent();
            if (limit == null || !contains(box, limit)) box = speed;
            while (box.getParent() instanceof View && box.getParent() != root) {
                View parent = (View) box.getParent();
                if (parent.getWidth() != box.getWidth() || parent.getHeight() > box.getHeight() + 8 * density) break;
                box = parent;
            }
            // All of it Wend's glass: Maps' fills in it go, but for the sign's own.
            if (!(box.getBackground() instanceof Glass)) {
                box.setElevation(0);
                paint(box, new Glass(INNER_RADIUS_DP * density, INNER_RADIUS_DP * density, density));
            }
            clearFills(box, limit);
            pinAboveSheet(root, box, space);
        }
        // Re-center, shown in the speed box's place once the map is moved: its pill (the first
        // view around its label with a fill) becomes a capsule of Wend's glass there; its icon and
        // label stay Maps' own.
        View recenter = seen.described.get("RECENTER_FOLLOW_MODE");
        while (recenter != null && recenter.getBackground() == null && recenter.getParent() instanceof View && recenter.getParent() != root) {
            recenter = (View) recenter.getParent();
        }
        if (recenter != null && recenter.getBackground() != null && recenter.getHeight() > 0) {
            if (!(recenter.getBackground() instanceof Glass)) {
                recenter.setElevation(0);
                paint(recenter, new Glass(recenter.getHeight() / 2f, recenter.getHeight() / 2f, density));
            }
            pinAboveSheet(root, recenter, space);
        }
    }

    /**
     * The footer while it shows a prompt of Maps' over guidance, as a weather alert, or null; not
     * for Maps' report sheet, which the menu's panel shows instead.
     */
    private View prompt(View root) {
        if (!GuidanceState.guiding || heldFooter != null || menu != null && menu.wantsReport()) return null;
        View footer = find(root, "footer_container"), prompt = find(root, "navigation_prompt");
        return footer != null && prompt != null && prompt.isShown() && contains(footer, prompt) ? footer : null;
    }

    /** Moves {@code box} so its left edge is 12 dp in from the card's and its bottom 12 dp above the trip sheet. */
    private void pinAboveSheet(View root, View box, int space) {
        float sheetTop = sheetTop(root);
        int[] at = new int[2], origin = new int[2];
        box.getLocationInWindow(at);
        root.getLocationInWindow(origin);
        float left = layoutMode() == GuidanceLayout.Mode.COLUMN ? guidanceLayout.columnRight() + space : space;
        float x = Math.round(left - (at[0] - origin[0] - box.getTranslationX()));
        pinnedRight = left + box.getWidth();
        anchor(box, WindowMotion.BOTTOM);
        remember(box);
        if (box.getTranslationX() != x) box.setTranslationX(x);
        if (!Float.isNaN(sheetTop)) {
            float y = Math.round(sheetTop - space - (at[1] - origin[1] - box.getTranslationY() + box.getHeight()));
            if (box.getTranslationY() != y) box.setTranslationY(y);
        }
        for (View at2 = box; at2.getParent() instanceof ViewGroup && at2 != root; at2 = (View) at2.getParent()) {
            ViewGroup parent = (ViewGroup) at2.getParent();
            if (parent.getClipChildren()) parent.setClipChildren(false);
            if (parent == root) break;
        }
    }

    /**
     * Fullscreen, Maps puts its sheet in a column at the screen's left, 8 dp in: it moves 12 dp in,
     * as the turn card and speed box are. In the card the sheet spans it and keeps its place.
     *
     * @return the column's right edge in {@code root}, or NaN when the sheet spans it
     */
    private float alignColumn(View root, View slider, int space) {
        View sheet = slider == null ? null : firstGlass(slider);
        // Maps takes the sheet away under its report sheet: the column stays as it was.
        if (sheet == null) return settling || menu != null && menu.wantsReport() ? lastColumn : Float.NaN;
        lastColumn = columnOf(root, slider, sheet, space);
        return lastColumn;
    }

    private float lastColumn = Float.NaN;

    private float columnOf(View root, View slider, View sheet, int space) {
        if (sheet.getWidth() >= root.getWidth() * 9 / 10) {
            Before was = styled.get(slider);
            if (was != null && slider.getTranslationX() != was.translationX) slider.setTranslationX(was.translationX);
            return Float.NaN;
        }
        int[] at = new int[2], origin = new int[2];
        sheet.getLocationInWindow(at);
        root.getLocationInWindow(origin);
        float left = at[0] - origin[0] - slider.getTranslationX();
        remember(slider);
        if (slider.getTranslationX() != space - left) slider.setTranslationX(space - left);
        return space + sheet.getWidth();
    }

    /** The first view, shown, in {@code group} that draws Wend's glass, or null. */
    private static View firstGlass(View group) {
        java.util.ArrayDeque<View> queue = new java.util.ArrayDeque<>();
        queue.add(group);
        while (!queue.isEmpty()) {
            View view = queue.poll();
            if (!view.isShown()) continue;
            if (view.getBackground() instanceof Glass) return view;
            if (view instanceof ViewGroup) {
                ViewGroup parent = (ViewGroup) view;
                for (int i = 0; i < parent.getChildCount(); i++) queue.add(parent.getChildAt(i));
            }
        }
        return null;
    }

    /**
     * How much of the card's bottom Wend covers with its row over the map, so what sits on the map's
     * bottom edge stays above it: the row's 72 dp with 12 dp under and over it, or
     * {@code debug.wend.maps.bottom}, in dp.
     */
    private static int bottomInset(View root) { return inset(root, "debug.wend.maps.bottom", WendRow.overCard() ? ROW_DP : 0); }

    private static final int ROW_DP = 96;

    /** The status bar's height over Maps, fullscreen; none in the card. */
    private static int topInset(View root) {
        android.view.WindowInsets insets = root.getRootWindowInsets();
        return insets == null ? 0 : insets.getSystemWindowInsetTop();
    }

    /** PROTOTYPE: guidance redrawn to leave more map ({@link GuidanceLayout}); null until guiding. */
    private GuidanceLayout guidanceLayout;
    private final java.util.List<View> tripButtons = new java.util.ArrayList<>();
    private View tripTimes;
    /** Maps' views made see-through for {@link #guidanceLayout}, to put back. */
    private final java.util.Set<View> faded = java.util.Collections.newSetFromMap(new WeakHashMap<>());

    private GuidanceLayout.Mode layoutMode() {
        return guidanceLayout == null || !GuidanceState.guiding ? GuidanceLayout.Mode.STOCK : guidanceLayout.current();
    }

    /** {@code y} in {@code view} as a y in {@code root}; NaN stays NaN. */
    private static float inRoot(View root, View view, float y) {
        if (Float.isNaN(y) || view == null) return Float.NaN;
        int[] at = new int[2], origin = new int[2];
        view.getLocationInWindow(at);
        root.getLocationInWindow(origin);
        return at[1] - origin[1] + y;
    }

    /** Since when Maps, guiding, has shown no turn, or -1; and how long that lasts before its sheet shows. */
    private long noTurnSince = -1;
    private static final long NO_TURN_MS = 700;

    private void styleGuidanceLayout(View root, float density) {
        // Only in Wend's card, which shows the rest of the guidance: fullscreen, Maps keeps its own.
        // Shrinking back into the card, Maps is in it already, though still under the status bar.
        boolean inCard = topInset(root) == 0 || WindowMotion.returning();
        GuidanceLayout.Mode mode = GuidanceState.guiding && inCard ? GuidanceLayout.mode() : GuidanceLayout.Mode.STOCK;
        View card = seen.turnCard;
        // Nothing of a turn to show, as on arrival: Maps' own card and sheet say what it says then.
        // Only once it has lasted: as guidance ends, the turn goes a moment before the guidance
        // does, and Maps' own sheet would flash up for that moment.
        boolean noTurn = mode != GuidanceLayout.Mode.STOCK && (card == null || !card.isShown()
                || (GuidanceLayout.drawn(card, id(root, "maneuver_image")) == null
                && GuidanceLayout.drawn(card, id(root, "top_cue_text")) == null));
        long now = android.os.SystemClock.uptimeMillis();
        if (!noTurn) noTurnSince = -1;
        else if (noTurnSince < 0) {
            noTurnSince = now;
            root.postDelayed(root::requestLayout, NO_TURN_MS + 16);
        }
        if (noTurn && now - noTurnSince >= NO_TURN_MS) mode = GuidanceLayout.Mode.STOCK;
        if (guidanceLayout == null) {
            if (mode == GuidanceLayout.Mode.STOCK) return;
            ViewGroup content = root.findViewById(android.R.id.content);
            if (content == null) return;
            guidanceLayout = new GuidanceLayout(root.getContext(), density);
            content.addView(guidanceLayout, menu == null ? content.getChildCount() : content.indexOfChild(menu),
                    new ViewGroup.LayoutParams(-1, -1));
            return;
        }
        View slider = find(root, "custom_slider_container");
        View sheet = slider == null ? null : firstGlass(slider);
        for (View view : new java.util.ArrayList<>(faded)) {
            if (mode == GuidanceLayout.Mode.STOCK || (view != card && view != sheet)) {
                view.setAlpha(1);
                faded.remove(view);
            }
        }
        View frame = find(root, "map_frame");
        if (mode == GuidanceLayout.Mode.STOCK) {
            guidanceLayout.update(mode, new GuidanceLayout.Parts());
            shiftMap(frame, 0);
            setClearArea(root, null);
            return;
        }
        for (View view : new View[]{card, sheet}) {
            if (view == null) continue;
            if (view.getAlpha() != 0) view.setAlpha(0);
            faded.add(view);
        }
        GuidanceLayout.Parts parts = new GuidanceLayout.Parts();
        parts.turnCard = card;
        parts.sheet = sheet;
        parts.maneuver = GuidanceLayout.drawn(card, id(root, "maneuver_image"));
        parts.lanes = GuidanceLayout.drawn(card, id(root, "lane_guidance_list"));
        View top = GuidanceLayout.drawn(card, id(root, "top_cue_text")), bottom = GuidanceLayout.drawn(card, id(root, "bottom_cue_text"));
        // Spanned, as Maps draws road shields and exit numbers into its text as spans.
        android.text.SpannableStringBuilder cue = new android.text.SpannableStringBuilder();
        if (top instanceof android.widget.TextView) cue.append(((android.widget.TextView) top).getText());
        if (bottom instanceof android.widget.TextView) cue.append(cue.length() > 0 ? " " : "").append(((android.widget.TextView) bottom).getText());
        parts.cue = cue;
        View distance = GuidanceLayout.drawn(card, id(root, "distance_text"));
        parts.distance = distance instanceof android.widget.TextView ? ((android.widget.TextView) distance).getText() : null;
        View left = null, right = null;
        int leftX = Integer.MAX_VALUE, rightX = Integer.MIN_VALUE;
        int[] at = new int[2];
        for (View button : tripButtons) {
            if (!button.isAttachedToWindow()) continue;
            button.getLocationInWindow(at);
            if (at[0] < leftX) { left = button; leftX = at[0]; }
            if (at[0] > rightX) { right = button; rightX = at[0]; }
        }
        parts.close = left;
        parts.routes = right != left ? right : null;
        if (tripTimes != null && tripTimes.isAttachedToWindow()) {
            java.util.List<android.widget.TextView> texts = GuidanceLayout.texts(tripTimes);
            if (!texts.isEmpty()) {
                // The time left is Maps' largest line here; the rest is the distance and arrival.
                android.widget.TextView time = texts.get(0);
                for (android.widget.TextView text : texts) if (text.getTextSize() > time.getTextSize()) time = text;
                parts.time = time.getText();
                parts.timeColor = time.getCurrentTextColor();
                StringBuilder rest = new StringBuilder();
                for (android.widget.TextView text : texts) {
                    if (text != time) rest.append(rest.length() > 0 ? "  ·  " : "").append(text.getText());
                }
                parts.trip = rest;
            }
        }
        guidanceLayout.update(mode, parts);
        guidanceLayout.invalidate();
        shiftMap(frame, 0);
        // What Wend's glass leaves clear, in the map's pixels: Maps puts the car there.
        float gap = SPACE_DP * density, column = guidanceLayout.columnRight();
        float clearTop = inRoot(root, guidanceLayout, guidanceLayout.topBottom());
        float clearBottom = mode == GuidanceLayout.Mode.COMPACT ? inRoot(root, guidanceLayout, guidanceLayout.bottomTop())
                : prompt(root) != null ? sheetTop(root) : root.getHeight() - bottomInset(root);
        Rect clear = new Rect(Float.isNaN(column) ? 0 : Math.round(column), Float.isNaN(clearTop) ? topInset(root) + inset(root, "debug.wend.maps.top", 0)
                : Math.round(clearTop + gap), root.getWidth(), Math.round(clearBottom - gap));
        if (frame != null) {
            int[] frameAt = new int[2], rootAt = new int[2];
            frame.getLocationInWindow(frameAt);
            root.getLocationInWindow(rootAt);
            clear.offset(rootAt[0] - frameAt[0], rootAt[1] - frameAt[1]);
        }
        setClearArea(root, clear);
    }

    private void setClearArea(View root, Rect clear) {
        if (clear == null ? clearArea == null : clear.equals(clearArea)) return;
        clearArea = clear;
        Log.i("wend-probe", "clear area now " + clear);
        // Maps works out where its car goes as it lays out.
        View layout = find(root, "mainmap_container");
        if (layout != null) layout.requestLayout();
    }

    /** An inset of the card Wend covers, from the system property {@code name} or else {@code usual}, in dp, as pixels. */
    private static int inset(View root, String name, int usual) {
        // Wend's glass is over the card only, not over Maps fullscreen; shrinking back into the
        // card, Maps is in it already, though still under the status bar.
        if (topInset(root) > 0 && !WindowMotion.returning()) return 0;
        try {
            String value = (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class, String.class)
                    .invoke(null, name, "");
            return Math.round((value.isEmpty() ? usual : Integer.parseInt(value)) * root.getResources().getDisplayMetrics().density);
        } catch (ReflectiveOperationException | RuntimeException none) {
            return 0;
        }
    }

    private void shiftMap(View frame, float x) {
        View surface = frame instanceof ViewGroup && ((ViewGroup) frame).getChildCount() > 0 ? ((ViewGroup) frame).getChildAt(0) : null;
        if (surface != null && surface.getTranslationX() != x) surface.setTranslationX(x);
    }

    /** When the turn card was last found shown without glass, and logged (once a minute at most). */
    private long bareLogged;

    /**
     * Logs the turn card's views when it shows without Wend's glass behind it, as seen once on the
     * head unit (an exit card with a shield and three lines, over bare map), so the cause can be
     * read from the unit's log: each view's class, id, size, whether it shows, and its background.
     */
    private void checkGlass(View card) {
        if (!card.isShown() || card.getHeight() == 0) return;
        java.util.ArrayDeque<View> queue = new java.util.ArrayDeque<>();
        queue.add(card);
        while (!queue.isEmpty()) {
            View view = queue.poll();
            if (!view.isShown()) continue;
            if (view.getBackground() instanceof Glass && view.getHeight() > card.getHeight() / 3) return;
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) queue.add(group.getChildAt(i));
            }
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (bareLogged != 0 && now - bareLogged < 60_000) return;
        bareLogged = now;
        StringBuilder tree = new StringBuilder("The turn card shows without glass; its views:");
        describe(card, 0, tree);
        Log.w(MapsBridge.TAG, tree.toString());
    }

    private void describe(View view, int depth, StringBuilder out) {
        String id;
        try { id = view.getId() == View.NO_ID ? "" : view.getResources().getResourceEntryName(view.getId()); }
        catch (RuntimeException unnamed) { id = "?"; }
        Drawable background = view.getBackground();
        out.append('\n');
        for (int i = 0; i < Math.min(depth, 20); i++) out.append("  ");
        out.append(view.getClass().getName()).append('#').append(id)
                .append(' ').append(view.getWidth()).append('x').append(view.getHeight())
                .append(" vis=").append(view.getVisibility()).append(" shown=").append(view.isShown()).append(" a=").append(view.getAlpha())
                .append(" bg=").append(background == null ? "-" : background.getClass().getName())
                .append(painted.containsKey(view) ? " held" : "")
                .append(asked.containsKey(view) ? " asked=" + asked.get(view) : "")
                .append(styled.containsKey(view) ? " before=" + styled.get(view).background : "");
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) describe(group.getChildAt(i), depth + 1, out);
        }
    }

    /** Whether {@code view} is {@code group} or inside it. */
    private static boolean contains(View group, View view) {
        for (View at = view; at != null; at = at.getParent() instanceof View ? (View) at.getParent() : null) {
            if (at == group) return true;
        }
        return false;
    }

    /** Clears the fills and shadows of {@code group}'s descendants, but for those in {@code kept}. */
    private void clearFills(View group, View kept) {
        if (!(group instanceof ViewGroup) || group == kept) return;
        ViewGroup parent = (ViewGroup) group;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child == kept) continue;
            if (child.getBackground() != null || child.getElevation() != 0) {
                remember(child);
                child.setElevation(0);
                if (child.getBackground() != null) paint(child, null);
            }
            clearFills(child, kept);
        }
    }

    /**
     * Gives {@code group} Wend's glass in place of Maps' own surface: of it and its descendants
     * nearly as wide as it, the first to draw a background (the surface) gets glass shaped with
     * {@code top} and {@code bottom} corners; the others' fills and shadows go clear, so only the
     * glass shows, while hairline dividers stay and press ripples become plain, unfilled ones. All
     * lose their elevation, whose shadow would follow a round rectangle, not the shape.
     */
    private void glassWide(View group, float density, float top, float bottom) {
        themeWide(group, density, top, bottom, false);
    }

    private void themeWide(View group, float density, float top, float bottom, boolean surface) {
        int wide = group.getWidth() * 9 / 10, hairline = Math.round(2 * density);
        // Strips narrower than the surface but filled in its color, like the route sheet's tabs, go too.
        Integer surfaceColor = null;
        java.util.ArrayDeque<View> queue = new java.util.ArrayDeque<>();
        queue.add(group);
        while (!queue.isEmpty()) {
            View view = queue.poll();
            // A hidden view keeps the size it last had: the glass must not go to one (as to the
            // turn card's hidden status strip), leaving the card shown beside it bare.
            if (view.getVisibility() != View.VISIBLE) continue;
            Drawable background = view.getBackground();
            // A fill this cleared earlier, as for a page then behind another, still counts as one.
            boolean cleared = background == null && painted.containsKey(view) && painted.get(view) == null;
            if (cleared) background = cleared(view);
            boolean filled = background instanceof android.graphics.drawable.ColorDrawable;
            int color = filled ? ((android.graphics.drawable.ColorDrawable) background).getColor() : 0;
            if (view.getWidth() < wide && !(filled && surfaceColor != null && color == surfaceColor)) continue;
            if (background instanceof Glass) {
                surface = true;
                surfaceColor = ((Glass) background).replaced;
            } else if (background instanceof Press || background instanceof Cover || (filled && color >>> 24 == 0)) {
                // Already themed, or clear.
            } else if (background instanceof Hairline) {
                // Already themed.
            } else if (background != null && view.getHeight() <= hairline) {
                // A divider: Wend's hairline, inset like Wend's.
                paint(view, new Hairline(Math.round(SPACE_DP * density)));
            } else if (background != null) {
                remember(view);
                view.setElevation(0);
                if (background instanceof android.graphics.drawable.RippleDrawable) {
                    paint(view, new Press());
                } else if (!surface) {
                    surface = true;
                    if (filled) surfaceColor = color;
                    paint(view, new Glass(top, bottom, density).replacing(surfaceColor));
                } else {
                    paint(view, null);
                }
            }
            if (view instanceof ViewGroup) {
                ViewGroup parent = (ViewGroup) view;
                if (parent.getParent() instanceof View
                        && "androidx.viewpager2.widget.ViewPager2".equals(((View) parent.getParent()).getClass().getName())) {
                    // A pager's pages (Maps' turn card keeps the next step's beside the current
                    // one): each is a surface of its own, or one page's glass leaves the others bare.
                    for (int i = 0; i < parent.getChildCount(); i++) themeWide(parent.getChildAt(i), density, top, bottom, surface);
                    continue;
                }
                for (int i = 0; i < parent.getChildCount(); i++) queue.add(parent.getChildAt(i));
            }
        }
    }

    /** The fill {@code view} had before this cleared it, or null. */
    private Drawable cleared(View view) {
        Drawable asked = PanelStyle.asked.get(view);
        if (asked != null) return asked;
        Before before = styled.get(view);
        return before == null ? null : before.background;
    }

    /**
     * Maps' round buttons in Wend's: the compass, over the map, becomes Wend's 48 dp glass button,
     * its right edge 12 dp in from the card's like the turn card's (search along the route, whose
     * circle is part of its picture, goes, as the other map buttons do); the round buttons on the
     * route sheet (options, share, close) take the fill Wend's buttons have on glass.
     */
    private void styleRoundButtons(View root, int space, float density) {
        View compass = find(root, "base_compass_button");
        if (compass != null && compass.isShown()) {
            float under = turnCardBottom(root, seen.turnCard);
            if (layoutMode() == GuidanceLayout.Mode.COMPACT || layoutMode() == GuidanceLayout.Mode.TOP) {
                under = inRoot(root, guidanceLayout, guidanceLayout.topBottom());
            } else if (layoutMode() == GuidanceLayout.Mode.COLUMN || layoutMode() == GuidanceLayout.Mode.BARE) under = topInset(root);
            round(root, compass, space, Math.round(BUTTON_DP * density), density, under);
        }
        styleMenu(root, space, density);
        hide(root, "nav_search_fab_button");
        for (View divider : seen.dividers) themeDivider(root, divider, density);
        for (View chip : seen.chips) {
            Drawable background = chip.getBackground();
            if (background != null && chip.getWidth() > 0 && chip.getWidth() == chip.getHeight() && !tinted.contains(chip)) {
                recolorFill(chip, background);
            }
        }
    }

    /** What one walk of Maps' views found, for this pass of styling: shown views by class, and views by description. */
    private static final class Seen {
        View turnCard;
        final java.util.List<View> chips = new java.util.ArrayList<>(), dividers = new java.util.ArrayList<>();
        /** The first view, not gone, with each of {@link #DESCRIBED}'s descriptions. */
        final Map<String, View> described = new java.util.HashMap<>();
    }

    /** Maps' strings for the views found by their descriptions, or for {@link #LABELLED}, by its text. */
    private static final String[] DESCRIBED = {"ADD_REPORT_TITLE", "MENU_SHOW_REPORT_INCIDENT",
            "MUTE_BUTTON_UNMUTED_SELECTED_CONTENT_DESCRIPTION", "MUTE_BUTTON_MUTE_SELECTED_CONTENT_DESCRIPTION",
            "MUTE_BUTTON_MINIMAL_SELECTED_CONTENT_DESCRIPTION", "RECENTER_FOLLOW_MODE"};
    /** Re-center's label: its view has no description. */
    private static final String LABELLED = "RECENTER_FOLLOW_MODE";
    private Seen seen = new Seen();
    /** Each of {@link #DESCRIBED}'s texts, by name, read once. */
    private Map<String, String> describedTexts;

    /**
     * Walks Maps' views once for everything a pass of styling looks for across the whole window,
     * so a pass costs one walk (Maps lays out several times a second while guiding).
     */
    private void scan(View root) {
        if (describedTexts == null) {
            describedTexts = new java.util.HashMap<>();
            for (String name : DESCRIBED) {
                int id = root.getResources().getIdentifier(name, "string", root.getContext().getPackageName());
                if (id != 0) describedTexts.put(root.getResources().getString(id), name);
            }
        }
        Seen found = new Seen();
        java.util.ArrayDeque<View> views = new java.util.ArrayDeque<>();
        java.util.ArrayDeque<Boolean> shownAt = new java.util.ArrayDeque<>();
        views.add(root);
        shownAt.add(root.getVisibility() == View.VISIBLE);
        while (!views.isEmpty()) {
            View view = views.poll();
            boolean shown = shownAt.poll() && view.getVisibility() == View.VISIBLE;
            if (view.getVisibility() == View.GONE) continue;
            String type = view.getClass().getName();
            if (shown) {
                if (found.turnCard == null && type.equals(TURN_CARD)) found.turnCard = view;
                else if (type.equals("com.google.android.material.chip.Chip")) found.chips.add(view);
                else if (type.equals("com.google.android.material.divider.MaterialDivider")) found.dividers.add(view);
            }
            CharSequence description = view.getContentDescription();
            String name = description == null ? null : describedTexts.get(description.toString());
            if (name == null && view instanceof android.widget.TextView) {
                String text = describedTexts.get(((android.widget.TextView) view).getText().toString());
                if (LABELLED.equals(text)) name = text;
            }
            if (name != null && !found.described.containsKey(name)) found.described.put(name, view);
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    views.add(group.getChildAt(i));
                    shownAt.add(shown);
                }
            }
        }
        seen = found;
    }

    private static final String TURN_CARD = "com.google.android.libraries.geo.navcore.turncard.views.TurnCardContainerLayout";

    /**
     * Gives a round chip the fill Wend's buttons have on glass. A chip draws its fill and glyph in
     * one drawable, its own way, and takes no tint; so its fill is read from a drawing of it (near
     * its top, clear of the glyph), and the chip is drawn through a filter mapping that fill to
     * Wend's and white, its glyph's color, to white.
     */
    private void recolorFill(View chip, Drawable background) {
        int w = chip.getWidth(), h = chip.getHeight();
        android.graphics.Bitmap drawn = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
        background.draw(new Canvas(drawn));
        int fill = drawn.getPixel(w / 2, h / 8);
        drawn.recycle();
        if (android.graphics.Color.alpha(fill) < 0xF0) return; // Not an opaque fill: leave it.
        float share = android.graphics.Color.alpha(ON_GLASS) / 255f;
        float[] matrix = new float[20];
        int[] from = {android.graphics.Color.red(fill), android.graphics.Color.green(fill), android.graphics.Color.blue(fill)};
        int[] glass = {android.graphics.Color.red(GLASS), android.graphics.Color.green(GLASS), android.graphics.Color.blue(GLASS)};
        for (int c = 0; c < 3; c++) {
            float to = glass[c] + (255 - glass[c]) * share;
            float scale = from[c] >= 255 ? 1 : (255 - to) / (255 - from[c]);
            matrix[c * 5 + c] = scale;
            matrix[c * 5 + 4] = 255 - 255 * scale;
        }
        matrix[18] = 1;
        Paint layer = new Paint();
        layer.setColorFilter(new android.graphics.ColorMatrixColorFilter(matrix));
        chip.setLayerType(View.LAYER_TYPE_HARDWARE, layer);
        tinted.add(chip);
    }

    /**
     * A divider Maps draws (not a background) in Wend's: its own setters, which Maps keeps, take
     * Wend's color and 1 px; one across the card is inset 12 dp each side. Maps sets its color
     * again at times, so this holds on every pass.
     */
    private void themeDivider(View root, View divider, float density) {
        if ((int) de.robv.android.xposed.XposedHelpers.callMethod(divider, "getDividerColor") == DIVIDER) return;
        de.robv.android.xposed.XposedHelpers.callMethod(divider, "setDividerColor", DIVIDER);
        de.robv.android.xposed.XposedHelpers.callMethod(divider, "setDividerThickness", 1);
        if (divider.getWidth() >= root.getWidth() * 9 / 10) {
            int space = Math.round(SPACE_DP * density);
            de.robv.android.xposed.XposedHelpers.callMethod(divider, "setDividerInsetStart", space);
            de.robv.android.xposed.XposedHelpers.callMethod(divider, "setDividerInsetEnd", space);
        }
        divider.invalidate();
    }

    /**
     * In guidance, Maps' map buttons beside the trip sheet (search along the route, report, sound),
     * which its column cuts off in a card this short, become one button of Wend's ({@link NavMenu})
     * 12 dp above the sheet and 12 dp in from the card's right edge; Maps' own go out of sight and
     * the menu presses them. Its voice button goes too.
     */
    private void styleMenu(View root, int space, float density) {
        hide(root, "navigation_microphone");
        View sheet = find(root, "custom_slider_container");
        float sheetTop = sheet == null || !GuidanceState.guiding ? Float.NaN : sheetTop(root);
        if (!Float.isNaN(sheetTop) && layoutMode() == GuidanceLayout.Mode.COLUMN) sheetTop = root.getHeight();
        if (Float.isNaN(sheetTop) && GuidanceState.guiding && menu != null && (menu.wantsReport() || heldFooter != null)) {
            // Maps hides the trip sheet under its report sheet: the menu stays where it was.
            styleReport(root);
            return;
        }
        if (Float.isNaN(sheetTop)) {
            if (menu != null && menu.getVisibility() != View.GONE) {
                menu.reset();
                menu.setVisibility(View.GONE);
            }
            restoreList();
            return;
        }
        NavMenu.Targets targets = new NavMenu.Targets();
        targets.search = find(root, "nav_search_fab_button");
        targets.report = described("ADD_REPORT_TITLE", "MENU_SHOW_REPORT_INCIDENT");
        View sound = described("MUTE_BUTTON_UNMUTED_SELECTED_CONTENT_DESCRIPTION",
                "MUTE_BUTTON_MUTE_SELECTED_CONTENT_DESCRIPTION", "MUTE_BUTTON_MINIMAL_SELECTED_CONTENT_DESCRIPTION");
        targets.sound = sound != null && sound.getParent() instanceof View ? (View) sound.getParent() : null;
        hold(targets.report, View.INVISIBLE);
        hold(targets.sound, View.INVISIBLE);
        if (menu == null) {
            ViewGroup content = root.findViewById(android.R.id.content);
            if (content == null) return;
            menu = new NavMenu(root.getContext(), density);
            menu.beforeReport = () -> standIn(root);
            content.addView(menu, new ViewGroup.LayoutParams(-1, -1));
            return; // Placed on the layout its addition brings.
        }
        if (menu.getVisibility() != View.VISIBLE) menu.setVisibility(View.VISIBLE);
        int[] at = new int[2], origin = new int[2];
        menu.getLocationInWindow(at);
        root.getLocationInWindow(origin);
        // Its report panel reaches up to 12 dp under the turn card, and left to 12 dp short of
        // the speed box (or Re-center) beside it.
        float under = turnCardBottom(root, seen.turnCard);
        float top = (Float.isNaN(under) ? topInset(root) : under) + space;
        menu.update(origin[0] - at[0] + root.getWidth() - space, origin[1] - at[1] + sheetTop - space,
                origin[0] - at[0] + pinnedRight + space, origin[1] - at[1] + top, targets);
        styleReport(root);
    }

    /** When the panel closed while Maps' sheet was still leaving, and how long it may take to. */
    private long reportEnded;
    private static final long SHEET_LEAVE_MS = 2000;
    /**
     * The footer around Maps' report sheet, cut to nothing while the menu's panel shows the sheet
     * (and until Maps has put the sheet away), the menu taking every touch meanwhile, so none
     * reaches the sheet's unseen tiles.
     */
    private View heldFooter;
    /** Maps' report sheet's list, laid out whole while the menu's panel shows it, and its height before. */
    private View grownList;
    private int listHeight;
    /** Maps' word for its sheets' close button, read once. */
    private String dismissText;

    /**
     * While the menu's report panel wants Maps' report sheet, the sheet opens hidden (its footer
     * held invisible, in {@link #apply}) and its tiles go to the panel, its list laid out whole so
     * the panel has them all. When Maps closes the sheet (a report made, or timed out) the panel
     * closes, and the list and footer go back.
     */
    private void styleReport(View root) {
        View prompt = find(root, "navigation_prompt");
        if (!menu.wantsReport()) {
            // Closed from the panel, Maps' sheet slides away and its scrim fades: still out of
            // sight until Maps has hidden them (or a moment has passed).
            boolean leaving = heldFooter != null && prompt != null && prompt.isAttachedToWindow()
                    && prompt.getVisibility() == View.VISIBLE && asked(heldFooter) == View.VISIBLE;
            if (leaving && reportEnded == 0) reportEnded = android.os.SystemClock.uptimeMillis();
            if (!leaving || android.os.SystemClock.uptimeMillis() - reportEnded > SHEET_LEAVE_MS) {
                reportEnded = 0;
                restoreList();
            }
            return;
        }
        reportEnded = 0;
        // Maps has more than one footer; the sheet's is the one around it.
        View footer = prompt;
        while (footer != null && footer.getId() != id(root, "footer_container")) {
            footer = footer.getParent() instanceof View ? (View) footer.getParent() : null;
        }
        if (footer != null && footer != heldFooter) {
            unclipFooter();
            // Cut to nothing rather than hidden: Maps, seeing its footer hidden, works every frame.
            heldFooter = footer;
            footer.setClipBounds(new Rect());
            menu.blockTouches(true);
        }
        View list = prompt == null ? null : prompt.findViewById(id(root, "recycler_view"));
        java.util.List<NavMenu.Tile> tiles = list instanceof ViewGroup ? tiles((ViewGroup) list) : new java.util.ArrayList<>();
        boolean open = footer != null && asked(footer) == View.VISIBLE && prompt.isAttachedToWindow()
                && prompt.getVisibility() == View.VISIBLE && !tiles.isEmpty();
        if (open) {
            holdScrim(root);
            growList(list);
            menu.showTiles(tiles, dismissIn(prompt));
        } else if (menu.reportShown()) {
            menu.endReport();
            restoreList();
        }
    }

    /** The report sheet's tiles, in order: each clickable child of its list with Maps' name for it and its icon. */
    private static java.util.List<NavMenu.Tile> tiles(ViewGroup list) {
        java.util.List<View> children = new java.util.ArrayList<>();
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if (child.isClickable() && child.getContentDescription() != null && child.getVisibility() == View.VISIBLE) children.add(child);
        }
        children.sort((a, b) -> a.getTop() != b.getTop() ? Integer.compare(a.getTop(), b.getTop()) : Integer.compare(a.getLeft(), b.getLeft()));
        java.util.List<NavMenu.Tile> tiles = new java.util.ArrayList<>();
        for (View child : children) {
            Drawable icon = shownIcon(child);
            if (icon != null) tiles.add(new NavMenu.Tile(child, icon, child.getContentDescription().toString()));
        }
        return tiles;
    }

    /** The picture of the first image in {@code view} with no hidden view on the way to it (Maps keeps a hidden copy). */
    private static Drawable shownIcon(View view) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof android.widget.ImageView) return ((android.widget.ImageView) view).getDrawable();
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            Drawable icon = shownIcon(group.getChildAt(i));
            if (icon != null) return icon;
        }
        return null;
    }

    /** The sheet's close: the clickable view Maps describes as its word for dismiss, or null. */
    private View dismissIn(View prompt) {
        if (dismissText == null) {
            int id = prompt.getResources().getIdentifier("DISMISS", "string", prompt.getContext().getPackageName());
            dismissText = id == 0 ? "" : prompt.getResources().getString(id);
        }
        java.util.ArrayDeque<View> queue = new java.util.ArrayDeque<>();
        queue.add(prompt);
        while (!queue.isEmpty()) {
            View view = queue.poll();
            if (view.isClickable() && dismissText.contentEquals(String.valueOf(view.getContentDescription()))) return view;
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) queue.add(group.getChildAt(i));
            }
        }
        return null;
    }

    /** Lays the list out tall enough for every tile (it shows a few and scrolls), keeping its height to put back. */
    private void growList(View list) {
        if (list == grownList) return;
        // The list alone: the footer stays cut away, or Maps' sheet would show for a frame.
        shrinkList();
        ViewGroup.LayoutParams size = list.getLayoutParams();
        if (size == null) return;
        grownList = list;
        listHeight = size.height;
        size.height = list.getResources().getDisplayMetrics().heightPixels * 4;
        list.setLayoutParams(size);
    }

    /** Gives the footer back its drawing, and the map its touches, which the cut-away sheet would take. */
    private void unclipFooter() {
        if (heldFooter == null) return;
        heldFooter.setClipBounds(null);
        heldFooter = null;
        menu.blockTouches(false);
    }

    /**
     * Maps dims the map under its sheet with a scrim, a layer of 60% black among its fullscreen
     * views: the panel is glass over the map, so the scrim goes while it shows.
     */
    private void holdScrim(View root) {
        View group = find(root, "fullscreens_group");
        if (!(group instanceof ViewGroup)) return;
        scrimsLeft = 0;
        ViewGroup layers = (ViewGroup) group;
        for (int i = 0; i < layers.getChildCount(); i++) {
            View layer = layers.getChildAt(i);
            if (!(layer instanceof ViewGroup) || ((ViewGroup) layer).getChildCount() == 0 || heldScrims.contains(layer)) continue;
            Drawable fill = ((ViewGroup) layer).getChildAt(0).getBackground();
            if (fill instanceof android.graphics.drawable.ColorDrawable && (((android.graphics.drawable.ColorDrawable) fill).getColor() & 0xFFFFFF) == 0) {
                heldScrims.add(layer);
                hold(layer, View.INVISIBLE);
            }
        }
    }

    private final java.util.List<View> heldScrims = new java.util.ArrayList<>();
    /** Since when the report sheet the held scrims were under is gone, or 0 while it is there. */
    private long scrimsLeft;

    /**
     * Before each frame: gives a held scrim back once Maps has put it away itself, which it does a
     * frame after its sheet (given back with the sheet, it darkened the card for that frame), or
     * once a moment has passed.
     */
    private void releaseScrims() {
        if (scrimsLeft == 0) return;
        boolean late = android.os.SystemClock.uptimeMillis() - scrimsLeft > SHEET_LEAVE_MS;
        for (View scrim : new java.util.ArrayList<>(heldScrims)) {
            if (!late && asked(scrim) == View.VISIBLE) continue;
            release(scrim);
            heldScrims.remove(scrim);
        }
        if (heldScrims.isEmpty()) scrimsLeft = 0;
    }

    private void restoreList() {
        unclipFooter();
        if (!heldScrims.isEmpty() && scrimsLeft == 0) {
            scrimsLeft = android.os.SystemClock.uptimeMillis();
            View any = heldScrims.get(0);
            any.getRootView().postDelayed(any.getRootView()::invalidate, SHEET_LEAVE_MS + 16);
        }
        shrinkList();
    }

    /** Gives the list {@link #growList} grew its height back. */
    private void shrinkList() {
        if (grownList == null) return;
        ViewGroup.LayoutParams size = grownList.getLayoutParams();
        if (size != null) {
            size.height = listHeight;
            grownList.setLayoutParams(size);
        }
        grownList = null;
    }

    /** What visibility Maps last asked of {@code view}, held here or not. */
    private static int asked(View view) {
        Integer wish = hidden.containsKey(view) ? wanted.get(view) : null;
        return wish != null ? wish : view.getVisibility();
    }



    /**
     * The trip sheet's top in the window, or NaN with none. Maps takes the sheet away under its
     * report sheet: while the menu's panel shows that, the sheet's top stays where it was, so
     * nothing placed above it moves.
     */
    private float sheetTop(View root) {
        View prompt = prompt(root);
        if (prompt != null) {
            // Where the prompt comes to rest, as Maps slides it in.
            return inRoot(root, prompt, -prompt.getTranslationY());
        }
        if (layoutMode() == GuidanceLayout.Mode.COMPACT) return inRoot(root, guidanceLayout, guidanceLayout.bottomTop());
        if (layoutMode() == GuidanceLayout.Mode.COLUMN) return root.getHeight();
        if (layoutMode() == GuidanceLayout.Mode.TOP || layoutMode() == GuidanceLayout.Mode.BARE) {
            return root.getHeight() - bottomInset(root);
        }
        View sheet = find(root, "custom_slider_container");
        float live = sheet == null ? Float.NaN : glassTop(root, sheet);
        boolean reporting = menu != null && (menu.wantsReport() || heldFooter != null);
        if (reporting) {
            settling = true;
            settleSince = 0;
        }
        if (settling) {
            // After the report, Maps slides its sheet back in from below: until it is back where
            // it was (or a moment has passed), what sits on it stays, and the menu's picture of
            // the sheet covers it.
            long now = android.os.SystemClock.uptimeMillis();
            if (!reporting && settleSince == 0) settleSince = now;
            boolean back = !Float.isNaN(live) && Math.abs(live - lastSheetTop) <= 1;
            if (Float.isNaN(lastSheetTop) || !reporting && (back || now - settleSince > SHEET_LEAVE_MS)) {
                settling = false;
                settleSince = 0;
                if (menu != null) menu.dropStandIn();
            } else {
                return lastSheetTop;
            }
        }
        lastSheetTop = live;
        return live;
    }

    private float lastSheetTop = Float.NaN;
    /** Whether Maps' sheet is away for a report or settling back after one, and since when it has been settling (0 before). */
    private boolean settling;
    private long settleSince;

    /**
     * A picture of the trip sheet, which the menu draws where the sheet was while Maps takes the
     * sheet away under its report sheet, so the card's bottom does not empty when Report is tapped.
     */
    private void standIn(View root) {
        View sheet = find(root, "custom_slider_container");
        View glass = sheet == null ? null : firstGlass(sheet);
        if (glass == null || sheet.getWidth() == 0) return;
        // Only the sheet's own part, its glass's top down, so as little as can be is drawn again each frame.
        int[] at = new int[2], top = new int[2], origin = new int[2];
        sheet.getLocationInWindow(at);
        glass.getLocationInWindow(top);
        menu.getLocationInWindow(origin);
        int skip = Math.max(0, top[1] - at[1]), height = sheet.getHeight() - skip;
        if (height <= 0) return;
        android.graphics.Bitmap picture = android.graphics.Bitmap.createBitmap(sheet.getWidth(), height, android.graphics.Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(picture);
        canvas.translate(0, -skip);
        sheet.draw(canvas);
        menu.standIn(picture, at[0] - origin[0], at[1] - origin[1] + skip);
    }
    /** The right edge, in the card, of what was last pinned above the sheet at its left (the speed box or Re-center). */
    private float pinnedRight;

    /** The top of the highest glass shown in {@code group}, in the window, or NaN with none. */
    private static float glassTop(View root, View group) {
        int[] at = new int[2], origin = new int[2];
        root.getLocationInWindow(origin);
        float top = Float.NaN;
        java.util.ArrayDeque<View> queue = new java.util.ArrayDeque<>();
        queue.add(group);
        while (!queue.isEmpty()) {
            View view = queue.poll();
            if (!view.isShown()) continue;
            if (view.getBackground() instanceof Glass) {
                view.getLocationInWindow(at);
                float y = at[1] - origin[1];
                top = Float.isNaN(top) ? y : Math.min(top, y);
            }
            if (view instanceof ViewGroup) {
                ViewGroup parent = (ViewGroup) view;
                for (int i = 0; i < parent.getChildCount(); i++) queue.add(parent.getChildAt(i));
            }
        }
        return top;
    }

    /** The first view, not gone, whose description is one of Maps' strings {@code names}, as {@link #scan} found, or null. */
    private View described(String... names) {
        for (String name : names) {
            View view = seen.described.get(name);
            if (view != null) return view;
        }
        return null;
    }

    /** The bottom of the turn card's glass, in the window, or NaN with no turn card shown. */
    private static float turnCardBottom(View root, View card) {
        if (card == null) return Float.NaN;
        int[] at = new int[2], origin = new int[2];
        root.getLocationInWindow(origin);
        float bottom = Float.NaN;
        java.util.ArrayDeque<View> queue = new java.util.ArrayDeque<>();
        queue.add(card);
        while (!queue.isEmpty()) {
            View view = queue.poll();
            if (!view.isShown()) continue;
            if (view.getBackground() instanceof Glass) {
                view.getLocationInWindow(at);
                float end = at[1] - origin[1] + view.getHeight();
                bottom = Float.isNaN(bottom) ? end : Math.max(bottom, end);
            }
            if (view instanceof ViewGroup) {
                ViewGroup parent = (ViewGroup) view;
                for (int i = 0; i < parent.getChildCount(); i++) queue.add(parent.getChildAt(i));
            }
        }
        return bottom;
    }

    /**
     * {@code button} in a glass circle, moved so the circle's right edge is 12 dp in and, under a
     * turn card ending at {@code under} (NaN for none), its top 12 dp below it.
     */
    private void round(View root, View button, int space, int diameter, float density, float under) {
        View moved = button, surface = button;
        if (surface.getWidth() == 0) return;
        if (!(surface.getBackground() instanceof Round)) {
            surface.setElevation(0);
            paint(surface, new Round(diameter, density, GLASS, GLASS_EDGE));
        }
        int[] at = new int[2], origin = new int[2];
        surface.getLocationInWindow(at);
        root.getLocationInWindow(origin);
        float right = at[0] - origin[0] - moved.getTranslationX() + (surface.getWidth() + diameter) / 2f;
        float shift = root.getWidth() - space - right;
        remember(moved);
        if (moved.getTranslationX() != shift) moved.setTranslationX(shift);
        anchor(moved, WindowMotion.TOP | WindowMotion.RIGHT);
        float down = styled.get(moved).translationY;
        if (!Float.isNaN(under)) {
            float top = at[1] - origin[1] - moved.getTranslationY() + (surface.getHeight() - diameter) / 2f;
            down = Math.round(under + space - top);
        }
        if (moved.getTranslationY() != down) moved.setTranslationY(down);
        // Moved up, it reaches above its row (Maps' compass container): its parents must not cut it.
        for (View at2 = moved; at2.getParent() instanceof ViewGroup && at2 != root; at2 = (View) at2.getParent()) {
            ViewGroup parent = (ViewGroup) at2.getParent();
            if (parent.getClipChildren()) parent.setClipChildren(false);
            if (parent == root) break;
        }
    }

    /** A centered circle {@code diameter} pixels across, filled and edged. */
    private static final class Round extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path circle = new Path();
        private final float diameter;

        /** @param edgeColor the hairline's color, or 0 for none */
        Round(float diameter, float density, int fillColor, int edgeColor) {
            this.diameter = diameter;
            fill.setColor(fillColor);
            tint.setColor(FROSTED);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(Math.max(1, density / 2));
            edge.setColor(edgeColor);
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            float radius = Math.min(diameter, Math.min(bounds.width(), bounds.height())) / 2;
            // Glass over the map frosts it; a button on a sheet's glass keeps its own fill.
            circle.rewind();
            circle.addCircle(bounds.exactCenterX(), bounds.exactCenterY(), radius, Path.Direction.CW);
            if (fill.getColor() == GLASS && MapFrost.draw(canvas, this, circle)) canvas.drawPath(circle, tint);
            else canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(), radius, fill);
            if (edge.getColor() != 0) canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(), radius - edge.getStrokeWidth() / 2, edge);
        }

        @Override public void getOutline(Outline outline) {
            Rect bounds = getBounds();
            int r = Math.round(Math.min(diameter, Math.min(bounds.width(), bounds.height())) / 2);
            outline.setOval(bounds.centerX() - r, bounds.centerY() - r, bounds.centerX() + r, bounds.centerY() + r);
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter filter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** The glass's color, opaque, for what must hide what scrolls under it. */
    private static final class Cover extends Drawable {
        private final Paint fill = new Paint(), tint = new Paint();
        private final Path rect = new Path();

        Cover() {
            fill.setColor(GLASS | 0xFF000000);
            tint.setColor(FROSTED);
        }

        @Override protected void onBoundsChange(Rect bounds) {
            rect.rewind();
            rect.addRect(new RectF(bounds), Path.Direction.CW);
        }

        @Override public void draw(Canvas canvas) {
            // The frosted map is opaque, so it hides what scrolls under it as well as the fill would.
            if (MapFrost.draw(canvas, this, rect)) canvas.drawPath(rect, tint);
            else canvas.drawPath(rect, fill);
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter filter) { }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    /**
     * The trip sheet's round buttons (close, routes) are outlined circles: they take the fill
     * Wend's buttons have on glass instead, at their own size and place (56 dp, as Wend's play
     * button, their outer edges already 12 dp in).
     */
    private void fillRoundButtons(View root, View sheet, float density) {
        tripButtons.clear();
        int largest = Math.round(64 * density);
        java.util.ArrayDeque<View> queue = new java.util.ArrayDeque<>();
        queue.add(sheet);
        while (!queue.isEmpty()) {
            View view = queue.poll();
            if (!view.isShown()) continue;
            int side = view.getWidth();
            if (side > 0 && side <= largest && side == view.getHeight()
                    && view.getBackground() instanceof android.graphics.drawable.GradientDrawable) {
                paint(view, new Round(side, density, ON_GLASS, 0));
                centerTripBar(root, view, density);
            }
            if (side > 0 && side <= largest && side == view.getHeight() && view.getBackground() instanceof Round) tripButtons.add(view);
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) queue.add(group.getChildAt(i));
            }
        }
    }

    /**
     * Maps lays the trip bar's buttons and times out for a sheet that runs on below the screen, so
     * in the card they sit low, 6 px over its bottom. The round buttons move to the middle of the
     * bar, which ends at the card's bottom; the times, by their ink (the first line's capitals to
     * the last line's baseline), to the middle of what is below the grab handle, which stays. All
     * measured in the bar's own layout, not on screen: Maps slides the sheet in without laying it
     * out again, so a measure taken mid-slide would stay.
     */
    private void centerTripBar(View root, View circle, float density) {
        if (!(circle.getParent() instanceof View) || !(((View) circle.getParent()).getParent() instanceof ViewGroup)) return;
        View holder = (View) circle.getParent();
        ViewGroup bar = (ViewGroup) holder.getParent();
        float bottom = bar.getHeight();
        float center = holder.getTop() + circle.getTop() + circle.getHeight() / 2f;
        float shift = Math.round(bottom / 2 - center);
        int thin = Math.round(HANDLE_HEIGHT_DP * 2 * density);
        View handle = null, times = null;
        for (int i = 0; i < bar.getChildCount(); i++) {
            View child = bar.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) continue;
            if (child.getHeight() <= thin) handle = child;
            else if (child.getWidth() >= bar.getWidth() / 2) times = child;
        }
        for (int i = 0; i < bar.getChildCount(); i++) {
            View child = bar.getChildAt(i);
            if (child == handle || child == times || child.getVisibility() != View.VISIBLE || child.getTranslationY() == shift) continue;
            remember(child);
            child.setTranslationY(shift);
        }
        if (times != null) tripTimes = times;
        if (handle == null || times == null) return;
        float below = handle.getBottom();
        float[] ink = ink(bar, times);
        if (ink == null) return;
        float moved = Math.round((below + bottom) / 2 - (ink[0] + ink[1]) / 2);
        if (times.getTranslationY() == moved) return;
        remember(times);
        times.setTranslationY(moved);
    }

    /**
     * The top of the first line's capitals and the last line's baseline of the text in
     * {@code group}, in {@code bar}'s layout (translations left out); null without text.
     */
    private static float[] ink(ViewGroup bar, View group) {
        float top = Float.MAX_VALUE, bottom = -Float.MAX_VALUE;
        android.graphics.Rect cap = new android.graphics.Rect(), at = new android.graphics.Rect();
        java.util.ArrayDeque<View> queue = new java.util.ArrayDeque<>();
        queue.add(group);
        while (!queue.isEmpty()) {
            View view = queue.poll();
            if (view.getVisibility() != View.VISIBLE) continue;
            if (view instanceof android.widget.TextView && ((android.widget.TextView) view).length() > 0) {
                android.widget.TextView text = (android.widget.TextView) view;
                text.getPaint().getTextBounds("H", 0, 1, cap);
                at.set(0, 0, 0, 0);
                bar.offsetDescendantRectToMyCoords(text, at);
                float y = at.top;
                android.text.Layout layout = text.getLayout();
                float last = layout == null ? text.getBaseline()
                        : text.getExtendedPaddingTop() + layout.getLineBaseline(layout.getLineCount() - 1);
                top = Math.min(top, y + text.getBaseline() + cap.top);
                bottom = Math.max(bottom, y + last);
            }
            if (view instanceof ViewGroup) {
                ViewGroup parent = (ViewGroup) view;
                for (int i = 0; i < parent.getChildCount(); i++) queue.add(parent.getChildAt(i));
            }
        }
        return top == Float.MAX_VALUE ? null : new float[]{top, bottom};
    }

    /** The sheets' grab handles (short, thin bars near their tops) in Wend's. */
    private void styleHandles(View sheet, float density) {
        int[] at = new int[2], origin = new int[2];
        sheet.getLocationInWindow(origin);
        java.util.ArrayDeque<View> queue = new java.util.ArrayDeque<>();
        queue.add(sheet);
        while (!queue.isEmpty()) {
            View view = queue.poll();
            if (!view.isShown()) continue;
            int w = view.getWidth(), h = view.getHeight();
            if (h >= 2 * density && h <= 6 * density && w >= 16 * density && w <= 48 * density) {
                view.getLocationInWindow(at);
                if (at[0] - origin[0] > sheet.getWidth() / 3 && at[0] - origin[0] + w < sheet.getWidth() * 2 / 3) {
                    if (!(view.getBackground() instanceof Handle)) {
                        remember(view);
                        if (view instanceof android.widget.ImageView) ((android.widget.ImageView) view).setImageAlpha(0);
                        paint(view, new Handle(density));
                    }
                    // At least as wide as Wend's handle, which would be clipped otherwise; it is
                    // centered in its parent, so it stays centered.
                    int wide = Math.round(HANDLE_WIDTH_DP * density);
                    ViewGroup.LayoutParams size = view.getLayoutParams();
                    if (size != null && w < wide) {
                        size.width = wide;
                        view.setLayoutParams(size);
                    }
                }
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) queue.add(group.getChildAt(i));
            }
        }
    }

    /** Wend's grab handle, centered in its bounds. */
    private static final class Handle extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float width, height;

        Handle(float density) {
            fill.setColor(HANDLE);
            width = HANDLE_WIDTH_DP * density;
            height = HANDLE_HEIGHT_DP * density;
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            float x = b.exactCenterX(), y = b.exactCenterY();
            canvas.drawRoundRect(x - width / 2, y - height / 2, x + width / 2, y + height / 2, height / 2, height / 2, fill);
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter filter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Wend's divider: a one pixel line along the top, {@code inset} pixels in from each side. */
    private static final class Hairline extends Drawable {
        private final Paint line = new Paint();
        private final int inset;

        Hairline(int inset) {
            this.inset = inset;
            line.setColor(DIVIDER);
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            canvas.drawRect(b.left + inset, b.top, b.right - inset, b.top + 1, line);
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter filter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** A press ripple with no fill of its own, over the glass. */
    private static final class Press extends android.graphics.drawable.RippleDrawable {
        Press() {
            super(android.content.res.ColorStateList.valueOf(0x1FFFFFFF), null,
                    new android.graphics.drawable.ColorDrawable(0xFFFFFFFF));
        }
    }

    private static View findClass(View root, String name) {
        java.util.ArrayDeque<View> queue = new java.util.ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty()) {
            View view = queue.poll();
            if (view.getClass().getName().equals(name) && view.isShown()) return view;
            if (view instanceof ViewGroup) {
                ViewGroup parent = (ViewGroup) view;
                for (int i = 0; i < parent.getChildCount(); i++) queue.add(parent.getChildAt(i));
            }
        }
        return null;
    }

    private static View cardAround(View view) {
        for (View at = view; at != null && at.getParent() instanceof View; at = (View) at.getParent()) {
            if (at.getClass().getName().endsWith("CardView")) return at;
        }
        return null;
    }

    /** Whether {@code footer} holds Maps' Explore / You / Contribute tabs, as Maps shows them, with Explore selected. */
    private static boolean exploreTabs(View footer) {
        View tabs = footer == null ? null : find(footer, "bottom_nav");
        if (tabs == null) return false;
        for (View view = tabs; view != footer; view = (View) view.getParent()) if (view.getVisibility() != View.VISIBLE) return false;
        View explore = find(tabs, "explore_tab_strip_button");
        return explore != null && explore.isSelected();
    }

    private void hide(View root, String name) { hold(find(root, name), View.INVISIBLE); }

    /** Holds {@code view} at {@code visibility}, whatever Maps asks, until {@link #release}. */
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

    /** Gives {@code view} back to Maps: the visibility it last asked, and no longer held. */
    private void release(View view) {
        if (view == null || !hidden.containsKey(view)) return;
        hidden.remove(view);
        Integer asked = wanted.remove(view);
        if (asked != null && view.getVisibility() != asked) {
            applying = true;
            view.setVisibility(asked);
            applying = false;
        }
    }

    /** Gives {@code view} {@code background} (null for none), held against Maps setting its own. */
    private void paint(View view, Drawable background) {
        remember(view);
        painted.put(view, background);
        applying = true;
        view.setBackground(background);
        applying = false;
    }

    private void remember(View view) {
        if (!styled.containsKey(view)) styled.put(view, new Before(view));
    }

    private void restore(View view) {
        if (view == null) return;
        Before before = styled.remove(view);
        if (before != null) before.restore(view);
    }

    private static View find(View root, String name) {
        int id = id(root, name);
        return id == 0 ? null : root.findViewById(id);
    }

    /** Maps' id named {@code name}, or 0. */
    private static int id(View root, String name) {
        Integer id = IDS.get(name);
        if (id == null) {
            id = root.getResources().getIdentifier(name, "id", root.getContext().getPackageName());
            IDS.put(name, id);
        }
        return id;
    }

    /** Maps' view ids by name, looked up once (a lookup by name is slow). */
    private static final Map<String, Integer> IDS = new java.util.HashMap<>();

    /** Wend's glass in continuous corners: the same curve Wend draws, from figma-squircle's math. */
    static final class Glass extends Drawable {
        private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final float top, bottom;
        /** The color of the fill this replaced, if a plain color: strips in it are the same surface. */
        Integer replaced;

        /** Top and bottom corners' radii, in pixels; the hairline is half a dp. */
        Glass(float top, float bottom, float density) {
            this.top = top;
            this.bottom = bottom;
            fill.setColor(GLASS);
            tint.setColor(FROSTED);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(Math.max(1, density / 2));
            edge.setColor(GLASS_EDGE);
        }

        Glass replacing(Integer color) {
            replaced = color;
            return this;
        }

        @Override protected void onBoundsChange(Rect bounds) {
            RectF inside = new RectF(bounds);
            inside.inset(edge.getStrokeWidth() / 2, edge.getStrokeWidth() / 2);
            squircle(inside, top, bottom, path);
        }

        @Override public void draw(Canvas canvas) {
            if (MapFrost.draw(canvas, this, path)) canvas.drawPath(path, tint);
            else canvas.drawPath(path, fill);
            if (bottom > 0 || top == 0) {
                canvas.drawPath(path, edge);
                return;
            }
            // A sheet, against the card's sides and bottom: its hairline runs along its top and
            // ends where its corners meet its sides, as Wend's sheets' do.
            Rect b = getBounds();
            canvas.save();
            canvas.clipRect(b.left, b.top, b.right, b.top + top * 1.6f);
            canvas.drawPath(path, edge);
            canvas.restore();
        }

        @Override public void getOutline(Outline outline) { outline.setRoundRect(getBounds(), Math.max(top, bottom)); }
        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter filter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Continuous corners (smoothing 0.6) all round {@code r}; see Wend's {@code Squircle}. */
    static void squircle(RectF r, float radius, Path out) { squircle(r, radius, radius, out); }

    /** The same, with the top corners {@code top} and the bottom ones {@code bottom} (0 for square). */
    static void squircle(RectF r, float top, float bottom, Path out) {
        out.reset();
        corners(r, new float[]{top, top, bottom, bottom}, out);
    }

    /** One continuous corner's measures, as in Wend's {@code Squircle.Corner}. */
    private static final class Corner {
        final float r, p, a, b, c, d, measure;

        Corner(float radius, float budget) {
            float rad = Math.max(0, Math.min(radius, budget)), s = .6f;
            float extent = (1 + s) * rad;
            if (extent > budget) {
                extent = budget;
                s = rad == 0 ? 0 : Math.max(0, extent / rad - 1);
            }
            float m = 90 * (1 - s);
            float arc = (float) (Math.sin(Math.toRadians(m / 2)) * rad * Math.sqrt(2));
            float p34 = (float) (rad * Math.tan(Math.toRadians((90 - m) / 4)));
            float cc = (float) (p34 * Math.cos(Math.toRadians(45 * s)));
            float dd = (float) (cc * Math.tan(Math.toRadians(45 * s)));
            float bb = (extent - arc - cc - dd) / 3;
            r = rad;
            p = extent;
            a = 2 * bb;
            b = bb;
            c = cc;
            d = dd;
            measure = m;
        }
    }

    /** Clockwise from the top edge: top left, top right, bottom right, bottom left; 0 for a square corner. */
    private static void corners(RectF r, float[] radii, Path out) {
        float w = r.width(), h = r.height(), budget = Math.min(w, h) / 2, x = r.left, y = r.top;
        Corner tl = new Corner(radii[0], budget), tr = new Corner(radii[1], budget);
        Corner br = new Corner(radii[2], budget), bl = new Corner(radii[3], budget);
        RectF oval = new RectF();
        out.moveTo(x + w - tr.p, y);
        if (tr.r > 0) {
            out.rCubicTo(tr.a, 0, tr.a + tr.b, 0, tr.a + tr.b + tr.c, tr.d);
            oval.set(x + w - 2 * tr.r, y, x + w, y + 2 * tr.r);
            out.arcTo(oval, 270 + (90 - tr.measure) / 2, tr.measure, false);
            out.rCubicTo(tr.d, tr.c, tr.d, tr.b + tr.c, tr.d, tr.a + tr.b + tr.c);
        } else {
            out.lineTo(x + w, y);
        }
        out.lineTo(x + w, y + h - br.p);
        if (br.r > 0) {
            out.rCubicTo(0, br.a, 0, br.a + br.b, -br.d, br.a + br.b + br.c);
            oval.set(x + w - 2 * br.r, y + h - 2 * br.r, x + w, y + h);
            out.arcTo(oval, (90 - br.measure) / 2, br.measure, false);
            out.rCubicTo(-br.c, br.d, -(br.b + br.c), br.d, -(br.a + br.b + br.c), br.d);
        } else {
            out.lineTo(x + w, y + h);
        }
        out.lineTo(x + bl.p, y + h);
        if (bl.r > 0) {
            out.rCubicTo(-bl.a, 0, -(bl.a + bl.b), 0, -(bl.a + bl.b + bl.c), -bl.d);
            oval.set(x, y + h - 2 * bl.r, x + 2 * bl.r, y + h);
            out.arcTo(oval, 90 + (90 - bl.measure) / 2, bl.measure, false);
            out.rCubicTo(-bl.d, -bl.c, -bl.d, -(bl.b + bl.c), -bl.d, -(bl.a + bl.b + bl.c));
        } else {
            out.lineTo(x, y + h);
        }
        out.lineTo(x, y + tl.p);
        if (tl.r > 0) {
            out.rCubicTo(0, -tl.a, 0, -(tl.a + tl.b), tl.d, -(tl.a + tl.b + tl.c));
            oval.set(x, y, x + 2 * tl.r, y + 2 * tl.r);
            out.arcTo(oval, 180 + (90 - tl.measure) / 2, tl.measure, false);
            out.rCubicTo(tl.c, -tl.d, tl.b + tl.c, -tl.d, tl.a + tl.b + tl.c, -tl.d);
        } else {
            out.lineTo(x, y);
        }
        out.close();
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) { }
    @Override public void onActivityStarted(Activity activity) { }
    @Override public void onActivityPaused(Activity activity) { }
    @Override public void onActivityStopped(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
}
