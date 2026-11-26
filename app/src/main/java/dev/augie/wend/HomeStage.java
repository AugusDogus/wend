package dev.augie.wend;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;

/**
 * PROTOTYPE: Home laid out another way, to give Maps more of the screen. The real Maps card, media
 * panel and dock move into this stage, which places them, with smaller pieces (a mini player,
 * Wend's own guidance cards), at rectangles chosen by {@link Variant}. Chosen by the system property
 * {@code debug.wend.home}; the Maps bridge's {@code debug.wend.maps.layout} says what Maps keeps of
 * its own guidance.
 */
@SuppressLint("ViewConstructor")
final class HomeStage extends ViewGroup {
    enum Variant {
        NONE, HALFDOCK, RAIL, FUSED, FUSED_STRIP, FUSED_HUG, FUSED_CLOCK, CLUSTER, FULLBLEED, ONEBAR, GHOST, TIDE;

        static Variant of(String name) {
            for (Variant variant : values()) if (variant.name().equalsIgnoreCase(name)) return variant;
            return NONE;
        }
    }

    /** Tide's state: far from the turn, nearing it, at it. */
    private enum Tide { CRUISE, APPROACH, TURN }

    private final View maps, media, dock;
    private final Dock dockView;
    private final MiniPlayer mini, pill;
    private final GuidanceCard panel, tile, chip, trip;
    private final View barGlass;
    /** Fused's clocks: one in glass over the map, one large over the media card. */
    private final View clockChip, bigClock;
    /** Whether Maps is guiding, so the trip shows. */
    private boolean routed;
    /** Set when the route starts or ends: the next layout moves what it moves from where it was. */
    private boolean routeChanged;
    /** Where the trip was, kept placed there while it fades out after the route ends; or null. */
    private Rect tripLeaving;
    private static final android.animation.TimeInterpolator MOVE = new android.view.animation.PathInterpolator(0.65f, 0, 0.35f, 1),
            EASE_OUT = new android.view.animation.PathInterpolator(0.23f, 1, 0.32f, 1);
    private static final int MOVE_MS = 260, ENTER_DELAY_MS = 60, LEAVE_MS = 160;
    private final java.util.Map<View, float[]> before = new java.util.HashMap<>();
    private Variant variant = Variant.NONE;
    private Tide tide = Tide.CRUISE;
    /** Where each child goes this pass; children left out are gone (the media panel only out of sight). */
    private final java.util.Map<View, Rect> placed = new java.util.HashMap<>();
    private final java.util.Map<View, android.graphics.drawable.Drawable> backgrounds = new java.util.HashMap<>();

    HomeStage(Context context, View maps, MediaPanel media, Dock dock) {
        super(context);
        this.maps = maps;
        this.media = media;
        this.dock = dock;
        this.dockView = dock;
        barGlass = new View(context);
        barGlass.setBackground(Ui.glass(context, 0xE60B0D1E));
        addView(barGlass);
        mini = new MiniPlayer(context, media, 76, Ui.CARD_RADIUS_DP, false);
        pill = new MiniPlayer(context, media, 64, Ui.CARD_RADIUS_DP, true);
        panel = new GuidanceCard(context, GuidanceCard.Shape.PANEL, false);
        tile = new GuidanceCard(context, GuidanceCard.Shape.TILE, true);
        chip = new GuidanceCard(context, GuidanceCard.Shape.CHIP, true);
        trip = new GuidanceCard(context, GuidanceCard.Shape.TRIP, true);
        clockChip = clockIn(context, Dock.clock(context, 24, 13), true);
        bigClock = clockIn(context, Dock.clock(context, 44, 15), false);
        for (View piece : new View[]{mini, pill, panel, tile, chip, trip, clockChip, bigClock}) addView(piece);
        chip.changed = this::guidanceChanged;
        trip.changed = () -> {
            boolean now = trip.card() != null;
            if (now == routed) return;
            routed = now;
            routeChanged = android.animation.ValueAnimator.areAnimatorsEnabled() && isLaidOut();
            if (!now && routeChanged && trip.getVisibility() == VISIBLE) leave();
            requestLayout();
        };
    }

    Variant variant() { return variant; }

    /** The trip fades out where it is, drawing the guidance it last had, then goes. */
    private void leave() {
        tripLeaving = new Rect(trip.getLeft(), trip.getTop(), trip.getRight(), trip.getBottom());
        trip.hold(true);
        trip.setPivotX(0);
        trip.setPivotY(trip.getHeight() / 2f);
        trip.animate().alpha(0).scaleX(.96f).scaleY(.96f).setStartDelay(0).setDuration(LEAVE_MS).setInterpolator(EASE_OUT)
                .withEndAction(() -> {
                    tripLeaving = null;
                    trip.hold(false);
                    trip.setAlpha(1);
                    trip.setScaleX(1);
                    trip.setScaleY(1);
                    requestLayout();
                });
    }

    private static View clockIn(Context context, View clock, boolean glass) {
        android.widget.FrameLayout holder = new android.widget.FrameLayout(context);
        if (glass) holder.setBackground(Ui.glass(context, 0xE60B0D1E));
        holder.addView(clock, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER));
        return holder;
    }

    /** Moves the real panels in (they must have no parent) and shows {@code next}. */
    void show(Variant next) {
        variant = next;
        tide = Tide.CRUISE;
        if (maps.getParent() == null) addView(maps, 1);
        if (media.getParent() == null) addView(media, 1);
        if (dock.getParent() == null) addView(dock);
        // The bar's glass above the map, for Strip's bar over it.
        removeView(barGlass);
        addView(barGlass, indexOfChild(maps) + 1);
        routed = trip.card() != null;
        routeChanged = false;
        if (tripLeaving != null) trip.animate().cancel();
        dockView.shape(next == Variant.RAIL ? Dock.Shape.RAIL
                : next == Variant.FUSED || next == Variant.FUSED_HUG || next == Variant.FUSED_CLOCK ? Dock.Shape.PINS
                : next == Variant.HALFDOCK || next == Variant.CLUSTER || next == Variant.FULLBLEED
                || next == Variant.ONEBAR || next == Variant.FUSED_STRIP ? Dock.Shape.SHORT : Dock.Shape.BAR);
        // One Bar and Strip: their pieces lose their own glass to the bar's.
        boolean oneGlass = next == Variant.ONEBAR || next == Variant.FUSED_STRIP;
        for (View piece : new View[]{tile, trip, pill, dock}) {
            if (!backgrounds.containsKey(piece)) backgrounds.put(piece, piece.getBackground());
            piece.setBackground(oneGlass ? null : backgrounds.get(piece));
        }
        guidanceChanged();
        requestLayout();
    }

    /** Takes the real panels back out, for Home's own layout. */
    void release() {
        dockView.shape(Dock.Shape.BAR);
        for (java.util.Map.Entry<View, android.graphics.drawable.Drawable> entry : backgrounds.entrySet()) {
            entry.getKey().setBackground(entry.getValue());
        }
        for (View panel : new View[]{maps, media, dock}) {
            panel.setVisibility(VISIBLE);
            if (panel.getParent() == this) removeView(panel);
        }
    }

    private void guidanceChanged() {
        if (variant != Variant.TIDE) return;
        NavigationCard card = chip.card();
        Tide now = card == null || card.metersToTurn < 0 || card.metersToTurn > 1600 ? Tide.CRUISE
                : card.metersToTurn > 160 ? Tide.APPROACH : Tide.TURN;
        if (now == tide) return;
        tide = now;
        requestLayout();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l, h = b - t, m = dp(Ui.MARGIN_DP), g = dp(Ui.CARD_GAP_DP), bar = dp(DockLayout.BAR_DP);
        placed.clear();
        boolean mediaHidden = false;
        switch (variant) {
            case HALFDOCK: {
                int column = Math.round((w - 2 * m - g) * .45f);
                place(media, m, m, m + column, h - m - g - bar);
                place(dock, m, h - m - bar, m + column, h - m);
                place(maps, m + column + g, m, w - m, h - m);
                break;
            }
            case RAIL: {
                int rest = w - 2 * m - 2 * g - bar, mapWidth = Math.round(rest * .62f);
                place(dock, m, m, m + bar, h - m);
                place(maps, m + bar + g, m, m + bar + g + mapWidth, h - m);
                place(media, m + bar + 2 * g + mapWidth, m, w - m, h - m);
                break;
            }
            case FUSED: {
                int column = Math.round((w - 2 * m - g) * .3f);
                place(media, m, m, m + column, h - m);
                int left = m + column + g;
                place(maps, left, m, w - m, h - m);
                int y = h - m - m - bar, tripWidth = routed ? dp(150) + g : 0;
                if (routed) place(trip, left + m, y, left + m + tripWidth - g, y + bar);
                place(dock, left + m + tripWidth, y, w - m - m, y + bar);
                break;
            }
            case FUSED_STRIP: {
                // One bar of glass along the map's foot: the time, the pins centered, the trip.
                int column = Math.round((w - 2 * m - g) * .3f), left = m + column + g;
                place(media, m, m, m + column, h - m);
                place(maps, left, m, w - m, h - m);
                int y = h - m - m - bar, right = w - m - m, tripWidth = dp(150);
                place(barGlass, left + m, y, right, y + bar);
                if (routed) place(trip, right - tripWidth, y, right, y + bar);
                place(dock, left + m, y, routed ? right - tripWidth : right, y + bar);
                break;
            }
            case FUSED_HUG: {
                // Three pieces of glass along the map's foot, each as wide as it needs: the trip and
                // the pins from the start (the pins first with no route), the time at the end.
                int column = Math.round((w - 2 * m - g) * .3f), left = m + column + g;
                place(media, m, m, m + column, h - m);
                place(maps, left, m, w - m, h - m);
                int y = h - m - m - bar, start = left + m, end = w - m - m, tripWidth = dp(150), clockWidth = dp(128);
                if (routed) place(trip, start, y, start + tripWidth, y + bar);
                else if (tripLeaving != null) placed.put(trip, new Rect(tripLeaving));
                place(clockChip, end - clockWidth, y, end, y + bar);
                int x = routed ? start + tripWidth + g : start, pins = dockView.pinsWidth();
                place(dock, x, y, x + pins, y + bar);
                break;
            }
            case FUSED_CLOCK: {
                // The time large over the media card; the trip and the pins at the map's foot's ends.
                int column = Math.round((w - 2 * m - g) * .3f), left = m + column + g, clockHeight = dp(84);
                place(bigClock, m, m, m + column, m + clockHeight);
                place(media, m, m + clockHeight, m + column, h - m);
                place(maps, left, m, w - m, h - m);
                int y = h - m - m - bar, end = w - m - m, tripWidth = dp(150), pins = dockView.pinsWidth();
                if (routed) place(trip, left + m, y, left + m + tripWidth, y + bar);
                place(dock, end - pins, y, end, y + bar);
                break;
            }
            case CLUSTER: {
                int column = Math.round((w - 2 * m - g) * .42f), miniHeight = dp(76);
                int dockTop = h - m - bar, miniTop = dockTop - g - miniHeight;
                place(panel, m, m, m + column, miniTop - g);
                place(mini, m, miniTop, m + column, miniTop + miniHeight);
                place(dock, m, dockTop, m + column, h - m);
                place(maps, m + column + g, m, w - m, h - m);
                mediaHidden = true;
                break;
            }
            case FULLBLEED: {
                place(maps, 0, 0, w, h);
                int pillHeight = dp(64), y = h - m - pillHeight;
                int pillWidth = dp(300), tripWidth = dp(150);
                place(pill, m, y, m + pillWidth, h - m);
                place(trip, m + pillWidth + g, y, m + pillWidth + g + tripWidth, h - m);
                place(dock, m + pillWidth + 2 * g + tripWidth, h - m - bar, w - m, h - m);
                mediaHidden = true;
                break;
            }
            case ONEBAR: {
                int barHeight = dp(76), top = h - m - barHeight;
                place(maps, m, m, w - m, top - g);
                place(barGlass, m, top, w - m, h - m);
                int x = m, tileWidth = dp(220), tripWidth = dp(120), miniWidth = dp(215);
                place(tile, x, top, x += tileWidth, h - m);
                place(trip, x, top, x += tripWidth, h - m);
                place(pill, x, top, x += miniWidth, h - m);
                place(dock, x, top, w - m, h - m);
                mediaHidden = true;
                break;
            }
            case GHOST: {
                place(maps, 0, 0, w, h);
                int chipWidth = dp(330), chipHeight = dp(72);
                place(chip, m, m, m + chipWidth, m + chipHeight);
                int pillHeight = dp(64), y = h - m - pillHeight;
                place(pill, m, y, m + dp(280), h - m);
                place(trip, w - m - dp(150), y, w - m, h - m);
                mediaHidden = true;
                break;
            }
            case TIDE: {
                int dockTop = h - m - bar;
                place(dock, m, dockTop, w - m, h - m);
                int bottom = dockTop - g;
                if (tide == Tide.TURN) {
                    place(maps, m, m, w - m, bottom);
                    place(chip, m + m, m + m, m + m + dp(330), m + m + dp(72));
                    mediaHidden = true;
                } else {
                    int column = Math.round((w - 2 * m - g) * .32f);
                    place(maps, m + column + g, m, w - m, bottom);
                    if (tide == Tide.CRUISE) {
                        place(chip, m, m, m + column, m + dp(72));
                        place(media, m, m + dp(72) + g, m + column, bottom);
                    } else {
                        int miniHeight = dp(76);
                        place(panel, m, m, m + column, bottom - g - miniHeight);
                        place(mini, m, bottom - miniHeight, m + column, bottom);
                        mediaHidden = true;
                    }
                    place(trip, w - m - m - dp(150), m + m, w - m - m, m + m + dp(64));
                }
                break;
            }
            default:
        }
        // Out of sight but alive, when the smaller players show it.
        if (mediaHidden) placed.put(media, new Rect(0, 0, dp(300), dp(400)));
        // Where each shown child is drawn now, to move it on from there when the route changes.
        before.clear();
        if (routeChanged) {
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == VISIBLE) before.put(child, new float[]{child.getX(), child.getY()});
            }
        }
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            Rect rect = placed.get(child);
            int visibility = rect == null ? GONE : child == media && mediaHidden ? INVISIBLE : VISIBLE;
            if (child.getVisibility() != visibility) child.setVisibility(visibility);
            if (rect == null) continue;
            child.measure(MeasureSpec.makeMeasureSpec(rect.width(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(rect.height(), MeasureSpec.EXACTLY));
            child.layout(rect.left, rect.top, rect.right, rect.bottom);
        }
        if (routeChanged) {
            routeChanged = false;
            for (java.util.Map.Entry<View, Rect> entry : placed.entrySet()) moveIn(entry.getKey(), entry.getValue());
        }
    }

    /**
     * After the route starts or ends: what moved slides from where it was drawn to its new place,
     * and what was not shown (the trip, as the route starts) grows in from its left edge.
     */
    private void moveIn(View child, Rect rect) {
        if (child.getVisibility() != VISIBLE || child == trip && tripLeaving != null) return;
        float[] was = before.get(child);
        if (was == null) {
            child.setPivotX(0);
            child.setPivotY(rect.height() / 2f);
            child.setAlpha(0);
            child.setScaleX(.96f);
            child.setScaleY(.96f);
            child.animate().alpha(1).scaleX(1).scaleY(1).setStartDelay(ENTER_DELAY_MS).setDuration(MOVE_MS)
                    .setInterpolator(EASE_OUT).withEndAction(null);
            return;
        }
        float dx = was[0] - rect.left, dy = was[1] - rect.top;
        if (dx == 0 && dy == 0) return;
        child.setTranslationX(dx);
        child.setTranslationY(dy);
        child.animate().translationX(0).translationY(0).setStartDelay(0).setDuration(MOVE_MS).setInterpolator(MOVE)
                .withEndAction(null);
    }

    private void place(View view, int left, int top, int right, int bottom) {
        placed.put(view, new Rect(left, top, right, bottom));
    }

    private int dp(int value) { return Ui.dp(getContext(), value); }
}
