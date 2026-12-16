package dev.augie.wend.mapsbridge;

import android.app.Activity;
import android.app.Application;
import android.content.res.Resources;
import android.graphics.Rect;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * PROTOTYPE: hides Maps' sponsored entries from its search results list. In Wend's card an ad's
 * entry can show a photo strip or an ad banner where a place's shows Directions and Start.
 *
 * Maps draws a results entry in Litho, in a row of its results list ({@code search_list_layout}).
 * An ad's first line is Maps' "Sponsored" label ({@code AD_LABEL_V2}, in Maps' language), which
 * Litho mounts as a host view described by that label. A row holding a view described or reading
 * so is collapsed: it keeps its size (so it is still laid out, and read again when the list reuses
 * it for another entry) but a negative bottom margin of its height means the list gives it no room,
 * and it is hidden, so it takes no taps. A row that stops holding the label is given back.
 */
final class SponsoredResults implements Application.ActivityLifecycleCallbacks {
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    private static final String LIST = "search_list_layout";
    /** Maps' labels for an ad: shown, and read out for an ad with AI-generated content. */
    private static final String[] LABELS = {"AD_LABEL_V2", "AD_LABEL_AI_GENERATED_ACCESSIBILITY"};

    /** How a collapsed row was before, to give it back. */
    private static final class Before {
        final int visibility, bottomMargin;

        Before(View row, ViewGroup.MarginLayoutParams params) {
            visibility = row.getVisibility();
            bottomMargin = params.bottomMargin;
        }
    }

    private final Map<View, Before> collapsed = new WeakHashMap<>();
    private final Map<Activity, Boolean> watching = new WeakHashMap<>();
    /** Maps' ad labels in its language, once read; an entry is null where Maps has no such label. */
    private String[] labels;
    private int listId;
    /** Set when a layout collapsed or gave back a row: that frame is skipped, and the next drawn. */
    private boolean changed;
    private boolean logged;

    private SponsoredResults() { }

    static void install(Application maps) {
        maps.registerActivityLifecycleCallbacks(new SponsoredResults());
    }

    @Override public void onActivityResumed(Activity activity) {
        if (!MAPS_ACTIVITY.equals(activity.getClass().getName()) || watching.containsKey(activity)) return;
        watching.put(activity, Boolean.TRUE);
        View root = activity.getWindow().getDecorView();
        ViewTreeObserver observer = root.getViewTreeObserver();
        observer.addOnGlobalLayoutListener(() -> apply(root));
        // A row collapsed in a layout would otherwise draw once in its old place.
        observer.addOnPreDrawListener(() -> {
            if (!changed) return true;
            changed = false;
            return false;
        });
    }

    private void apply(View root) {
        if (labels == null) {
            Resources resources = root.getResources();
            String maps = root.getContext().getPackageName();
            labels = new String[LABELS.length];
            for (int i = 0; i < LABELS.length; i++) {
                int id = resources.getIdentifier(LABELS[i], "string", maps);
                labels[i] = id == 0 ? null : resources.getString(id);
            }
            listId = resources.getIdentifier(LIST, "id", maps);
            if (labels[0] == null || listId == 0) {
                Log.w(MapsBridge.TAG, "Maps has no " + (listId == 0 ? "view " + LIST : "string " + LABELS[0])
                        + "; its sponsored search results show");
            }
        }
        if (labels[0] == null || listId == 0) return;
        View found = root.findViewById(listId);
        if (!(found instanceof ViewGroup)) return;
        ViewGroup list = (ViewGroup) found;
        for (int i = 0; i < list.getChildCount(); i++) {
            View row = list.getChildAt(i);
            if (!(row.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) continue;
            Before before = collapsed.get(row);
            if (holdsLabel(row)) collapse(row, before);
            else if (before != null) giveBack(row, before);
        }
    }

    private void collapse(View row, Before before) {
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) row.getLayoutParams();
        if (before == null) {
            collapsed.put(row, new Before(row, params));
            if (!logged) {
                logged = true;
                Log.i(MapsBridge.TAG, "Hiding Maps' sponsored search results (\"" + labels[0] + "\")");
            }
        }
        Rect decor = decorInsets(params);
        int margin = -row.getHeight() - params.topMargin - (decor == null ? 0 : decor.top + decor.bottom);
        if (params.bottomMargin != margin) {
            params.bottomMargin = margin;
            row.setLayoutParams(params);
            changed = true;
        }
        if (row.getVisibility() != View.INVISIBLE) {
            row.setVisibility(View.INVISIBLE);
            changed = true;
        }
    }

    /**
     * The room the list's decorations (its dividers) take around a row, kept in the row's layout
     * params as their one Rect ({@code RecyclerView.LayoutParams.mDecorInsets}, renamed in Maps),
     * or null if there is none.
     */
    private static Rect decorInsets(ViewGroup.MarginLayoutParams params) {
        for (Class<?> type = params.getClass(); type != ViewGroup.MarginLayoutParams.class && type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getType() != Rect.class || Modifier.isStatic(field.getModifiers())) continue;
                try {
                    field.setAccessible(true);
                    return (Rect) field.get(params);
                } catch (ReflectiveOperationException | RuntimeException error) {
                    return null;
                }
            }
        }
        return null;
    }

    private void giveBack(View row, Before before) {
        collapsed.remove(row);
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) row.getLayoutParams();
        params.bottomMargin = before.bottomMargin;
        row.setLayoutParams(params);
        row.setVisibility(before.visibility);
        changed = true;
    }

    /** Whether {@code view} or a view in it is described by, or reads, one of Maps' ad labels. */
    private boolean holdsLabel(View view) {
        if (isLabel(view.getContentDescription())) return true;
        if (view instanceof TextView && isLabel(((TextView) view).getText())) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) if (holdsLabel(group.getChildAt(i))) return true;
        }
        return false;
    }

    private boolean isLabel(CharSequence text) {
        if (text == null || text.length() == 0) return false;
        String shown = text.toString().trim();
        for (String label : labels) if (label != null && shown.equals(label)) return true;
        return false;
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) { }
    @Override public void onActivityStarted(Activity activity) { }
    @Override public void onActivityPaused(Activity activity) { }
    @Override public void onActivityStopped(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
    @Override public void onActivityDestroyed(Activity activity) { }
}
