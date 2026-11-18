package dev.augie.wend.mapsbridge;

import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewTreeObserver;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Runs inside Google Maps. Hands Wend where Maps' own next-turn card ends on Maps' display, which
 * changes with what the card says: one road line, two, lane arrows, or the "then" row. Maps' card
 * is a {@code TurnCardContainerLayout} (its name is kept in Maps' code), which shows one of its
 * status ({@code status_container}), trip pager ({@code trip_pager_container}) or step
 * ({@code current_step_container}) and tells Maps how tall that one looks: its height, or its
 * {@code getApparentHeight()}. This takes the same one, the same way, before each frame Maps draws
 * the card in, and its top on the display.
 *
 * <p>Each report is a call of {@code card} on Wend's provider with the extra {@link #BOTTOM}: the
 * row just below the card, in the display's pixels, or 0 while no card shows.
 */
final class TurnCardEdge {
    static final String BOTTOM = "bottom";
    private static final String CONTAINER = "com.google.android.libraries.geo.navcore.turncard.views.TurnCardContainerLayout";
    /** In the order Maps' card picks the one it measures. */
    private static final String[] SHOWN = {"status_container", "trip_pager_container", "current_step_container"};
    private final TripReporter reporter;
    /** Main thread only: the cards being watched, what was last reported, and where on the display a view is. */
    private final Map<View, Boolean> watched = new WeakHashMap<>();
    private int reported = -1;
    private final int[] at = new int[2];
    /** The ids of {@link #SHOWN} in Maps, once looked up; and each part's apparent height method. */
    private int[] ids;
    private final Map<Class<?>, Method> heights = new java.util.HashMap<>();
    private boolean logged;

    private TurnCardEdge(TripReporter reporter) { this.reporter = reporter; }

    static TurnCardEdge install(TripReporter reporter, ClassLoader maps) {
        TurnCardEdge edge = new TurnCardEdge(reporter);
        XposedHelpers.findAndHookMethod(CONTAINER, maps, "onLayout", boolean.class, int.class, int.class, int.class, int.class,
                new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) { edge.laidOut((View) param.thisObject); }
                });
        return edge;
    }

    /** Maps laid its card out: it is watched from now on, before each frame, as it moves or changes. */
    private void laidOut(View card) {
        if (!watched.containsKey(card)) {
            watched.put(card, true);
            card.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    measure();
                    return true;
                }
            });
        }
        measure();
    }

    /** Reports the bottom of the card that shows, if it moved; Maps keeps one card per screen it made. */
    private void measure() {
        int bottom = 0;
        try {
            for (View card : watched.keySet()) {
                if (card == null || !card.isShown()) continue;
                bottom = Math.max(bottom, bottom(card));
            }
        } catch (ReflectiveOperationException | RuntimeException error) {
            if (!logged) {
                logged = true;
                Log.w(MapsBridge.TAG, "Could not measure Maps' turn card; Wend keeps its usual crop. Logged once", error);
            }
            return;
        }
        if (bottom == reported) return;
        reported = bottom;
        Bundle extras = new Bundle();
        extras.putInt(BOTTOM, bottom);
        reporter.tellWend("card", null, extras);
    }

    /** @return the row just below {@code card} on its display, or 0 if it shows none of its parts */
    private int bottom(View card) throws ReflectiveOperationException {
        if (ids == null) {
            ids = new int[SHOWN.length];
            for (int i = 0; i < SHOWN.length; i++) {
                ids[i] = card.getResources().getIdentifier(SHOWN[i], "id", card.getContext().getPackageName());
            }
        }
        for (int i = 0; i < ids.length; i++) {
            View part = ids[i] == 0 ? null : card.findViewById(ids[i]);
            if (part == null || part.getVisibility() != View.VISIBLE) continue;
            // Maps measures its status by its height, and the others by how tall they look.
            int height = i == 0 ? part.getHeight() : apparentHeight(part);
            if (height <= 0) return 0;
            part.getLocationOnScreen(at);
            return at[1] + height;
        }
        return 0;
    }

    private int apparentHeight(View part) throws ReflectiveOperationException {
        Method apparent = heights.get(part.getClass());
        if (apparent == null) {
            apparent = part.getClass().getMethod("getApparentHeight");
            heights.put(part.getClass(), apparent);
        }
        return ((Number) apparent.invoke(part)).intValue();
    }

    /** Wend asked again, as it does when it starts. */
    void again() {
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        main.post(() -> {
            if (reported < 0) return;
            Bundle extras = new Bundle();
            extras.putInt(BOTTOM, reported);
            reporter.tellWend("card", null, extras);
        });
    }
}
