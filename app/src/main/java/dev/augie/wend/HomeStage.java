package dev.augie.wend;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;

/**
 * Home with Maps the full height of the screen: the real Maps card, media panel and dock in this
 * stage, which places them, with smaller pieces (Wend's own guidance cards, a clock), at rectangles
 * chosen by {@link Variant}. {@link Variant#FUSED_HUG} is Wend's own layout with the Maps bridge
 * ({@link #variant(Context, String)}); the others are prototypes, for {@code debug.wend.home}.
 */
@SuppressLint("ViewConstructor")
final class HomeStage extends ViewGroup implements MapsGuidance.SheetListener, MapsRow.Listener, GrokCalls.Listener {
    enum Variant {
        NONE, HALFDOCK, RAIL, FUSED, FUSED_STRIP, FUSED_HUG, FUSED_CLOCK, CLUSTER, FULLBLEED, ONEBAR, GHOST, TIDE;

        static Variant of(String name) {
            for (Variant variant : values()) if (variant.name().equalsIgnoreCase(name)) return variant;
            return NONE;
        }
    }

    private static final String MAPS_BRIDGE = "dev.augie.wend.mapsbridge";

    /**
     * The layout Home starts with: Hug where the Maps bridge is installed, else {@link Variant#NONE},
     * Home's own with the dock bar under the cards. Hug's row lies over the foot of Maps' card and
     * shows the trip, both of which need the bridge: without it the row would cover Maps' trip sheet,
     * with the arrival time and the button that ends the route.
     *
     * @param asked a prototype's name ({@code none} for Home's own), or empty
     */
    static Variant variant(Context context, String asked) {
        if (!asked.isEmpty()) return Variant.of(asked);
        if (BuildConfig.WINDOWED_MAPS) return Variant.NONE;
        try {
            context.getPackageManager().getPackageInfo(MAPS_BRIDGE, 0);
            return Variant.FUSED_HUG;
        } catch (android.content.pm.PackageManager.NameNotFoundException none) {
            return Variant.NONE;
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
    /** PROTOTYPE: Grok Bot's call, in Hug in the media card's place while it lasts and a moment after it ends. */
    final GrokCallCard grokCard;
    private boolean callShown;
    private static final long ENDED_SHOWN_MS = 4000;
    private final Runnable hideCall = () -> {
        callShown = false;
        requestLayout();
    };
    /** Whether Maps is guiding, so the trip shows. */
    private boolean routed;
    /** Set when the route starts or ends: the next layout moves what it moves from where it was. */
    private boolean routeChanged;
    /** Where the trip was, kept placed there while it fades out after the route ends; or null. */
    private Rect tripLeaving;
    private static final android.animation.TimeInterpolator MOVE = new android.view.animation.PathInterpolator(0.65f, 0, 0.35f, 1),
            EASE_OUT = new android.view.animation.PathInterpolator(0.23f, 1, 0.32f, 1);
    /** The trip grows in once the pins have mostly left its place: a stagger, not a crossing. */
    private static final int MOVE_MS = 260, ENTER_DELAY_MS = 150, ENTER_MS = 200, LEAVE_MS = 160;
    /** How long the trip asks "End route" before it shows the trip again. */
    private static final int ASK_MS = 4000;
    private final Runnable stopAsking = this::showTrip;

    private void showTrip() { trip.askToEnd(false); }
    /** Moves wait this long, so Maps' module has heard of them before they start (as MapsWindowMotion's). */
    private static final int LEAD_MS = (int) MapsWindowMotion.LEAD_MS;
    private final java.util.Map<View, float[]> before = new java.util.HashMap<>();
    /**
     * How each piece of glass over the map last began to move, for Maps' module to move the frost
     * under it alike: from (l, t, r, b) to (l, t, r, b), from and to opacity, delay, duration, curve
     * (0 {@link #MOVE}, 1 {@link #EASE_OUT}), all in this view's pixels and unscaled ms, and when
     * (uptime ms). A piece with none, or one that has since been put elsewhere, stands still.
     */
    private final java.util.Map<View, float[]> glassMotion = new java.util.HashMap<>();
    private final java.util.Map<View, Long> glassSince = new java.util.HashMap<>();
    private Variant variant = Variant.NONE;
    private boolean mapsOnRight = true;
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
        barGlass.setBackground(Ui.glass(context));
        addView(barGlass);
        mini = new MiniPlayer(context, media, 76, Ui.CARD_RADIUS_DP, false);
        pill = new MiniPlayer(context, media, 64, Ui.CARD_RADIUS_DP, true);
        panel = new GuidanceCard(context, GuidanceCard.Shape.PANEL, false);
        tile = new GuidanceCard(context, GuidanceCard.Shape.TILE, true);
        chip = new GuidanceCard(context, GuidanceCard.Shape.CHIP, true);
        trip = new GuidanceCard(context, GuidanceCard.Shape.TRIP, true);
        clockChip = clockIn(context, Dock.clock(context, 24, 13), true);
        bigClock = clockIn(context, Dock.clock(context, 44, 15), false);
        grokCard = new GrokCallCard(context);
        for (View piece : new View[]{mini, pill, panel, tile, chip, trip, clockChip, bigClock, grokCard}) addView(piece);
        chip.changed = this::guidanceChanged;
        // A tap on the trip asks "End route"; a second, while it asks, ends Maps' guidance.
        trip.setForeground(Ui.ripple(context, Ui.CARD_RADIUS_DP));
        trip.setOnClickListener(view -> {
            removeCallbacks(stopAsking);
            if (trip.askingToEnd()) {
                trip.askToEnd(false);
                getContext().sendBroadcast(new android.content.Intent(AgentTools.END_NAVIGATION).setPackage(EmbeddedMaps.PACKAGE));
                return;
            }
            trip.askToEnd(true);
            postDelayed(stopAsking, ASK_MS);
        });
        trip.changed = () -> {
            boolean now = trip.card() != null;
            if (now == routed) return;
            routed = now;
            routeChanged = android.animation.ValueAnimator.areAnimatorsEnabled() && isLaidOut();
            if (!now) {
                removeCallbacks(stopAsking);
                if (trip.askingToEnd()) trip.askToEnd(false);
            }
            if (!now && routeChanged && trip.getVisibility() == VISIBLE) leave();
            if (now && tripLeaving != null) {
                // Back before it was gone: it eases back from where its fade is (moveIn).
                trip.animate().cancel();
                tripLeaving = null;
                trip.hold(false);
            }
            requestLayout();
        };
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        MapsGuidance.listenSheet(this);
        MapsRow.listen(this);
        GrokCalls.listen(this);
    }

    @Override protected void onDetachedFromWindow() {
        MapsGuidance.stopSheet(this);
        MapsRow.stop(this);
        GrokCalls.stop(this);
        super.onDetachedFromWindow();
    }

    /** Maps began or stopped drawing Hug's row: Wend's own pieces go, or come back. */
    @Override public void drawerChanged() { requestLayout(); }

    @Override public void callChanged(GrokCall call) {
        grokCard.show(call);
        removeCallbacks(hideCall);
        boolean live = call.phase() != GrokCall.Phase.NONE;
        if (call.phase() == GrokCall.Phase.ENDED) postDelayed(hideCall, ENDED_SHOWN_MS);
        if (live == callShown) return;
        callShown = live;
        if (live && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            grokCard.setAlpha(0);
            grokCard.animate().alpha(1).setDuration(200).setInterpolator(EASE_OUT).withEndAction(null);
        }
        requestLayout();
    }

    /** Maps' sheet over its card's foot moved: Wend's glass there is cut at its edge. */
    @Override public void changed(int top) {
        removeCallbacks(uncover);
        if (top >= 0) clearSince = -1;
        else if (clearSince < 0) {
            // Maps puts one sheet away and shows the next within moments (as guidance ends):
            // the glass comes back only once nothing has covered it for a while.
            clearSince = android.os.SystemClock.uptimeMillis();
            postDelayed(uncover, CLEAR_MS);
            return;
        }
        underSheet();
    }

    /** Since when no sheet of Maps' covers its card's foot, or -1; how long before Wend's glass shows again. */
    private long clearSince = -1;
    private int lastSheetTop = -1;
    private static final int CLEAR_MS = 400, UNCOVER_MS = 150;
    private final Runnable uncover = this::underSheet;

    /** Where Maps' sheet begins, in this view's pixels, or MAX_VALUE with none (or no map here). */
    private int sheetY() {
        Rect map = placed.get(maps);
        int top = MapsGuidance.sheetTop();
        // A sheet just put away still covers until the glass may show again.
        if (top < 0 && clearSince >= 0 && android.os.SystemClock.uptimeMillis() - clearSince < CLEAR_MS) top = lastSheetTop;
        else if (top >= 0) lastSheetTop = top;
        return map == null || top < 0 || variant == Variant.NONE ? Integer.MAX_VALUE : map.top + top;
    }

    /**
     * Wend's glass over the map goes behind Maps' own sheet: each piece is cut at the sheet's top
     * edge (Maps' module cuts the frost under it alike). A piece the sheet covers whole is hidden,
     * so that touches there are Maps': the map's ActivityView gives Wend's window only what shown
     * views cover of it, as of the last layout, so a change of what shows asks for one.
     */
    private void underSheet() {
        int edge = sheetY();
        boolean hidOrShowed = false;
        Rect map = placed.get(maps);
        for (int i = 0; i < getChildCount(); i++) {
            View piece = getChildAt(i);
            Rect rect = placed.get(piece);
            boolean over = piece != maps && piece != media && rect != null && map != null && Rect.intersects(rect, map);
            Rect clip = !over || edge >= rect.bottom ? null : new Rect(0, 0, rect.width(), Math.max(0, edge - rect.top));
            if (clip == null ? piece.getClipBounds() != null : !clip.equals(piece.getClipBounds())) piece.setClipBounds(clip);
            if (!over || piece.getVisibility() == GONE) continue;
            int shown = clip != null && clip.height() == 0 ? INVISIBLE : VISIBLE;
            if (piece.getVisibility() != shown) {
                piece.setVisibility(shown);
                hidOrShowed = true;
                // Back from under a sheet, it fades in, its frost with it.
                if (shown == VISIBLE && android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    piece.setTransitionAlpha(0);
                    android.animation.ObjectAnimator fade = android.animation.ObjectAnimator.ofFloat(piece, "transitionAlpha", 0, 1);
                    fade.setDuration(UNCOVER_MS);
                    fade.setInterpolator(EASE_OUT);
                    fade.start();
                    moves(piece, new float[]{rect.left, rect.top, rect.right, rect.bottom, rect.left, rect.top, rect.right, rect.bottom,
                            0, 1, 0, UNCOVER_MS, 1});
                }
            }
        }
        if (hidOrShowed && !isInLayout()) requestLayout();
        tellGlass();
    }


    /** The trip fades out where it is, drawing the guidance it last had, then goes. */
    private void leave() {
        tripLeaving = new Rect(trip.getLeft(), trip.getTop(), trip.getRight(), trip.getBottom());
        trip.hold(true);
        trip.setPivotX(0);
        trip.setPivotY(trip.getHeight() / 2f);
        RectF small = shrunk(tripLeaving);
        moves(trip, new float[]{tripLeaving.left, tripLeaving.top, tripLeaving.right, tripLeaving.bottom,
                small.left, small.top, small.right, small.bottom, trip.getAlpha(), 0, LEAD_MS, LEAVE_MS, 1});
        trip.animate().alpha(0).scaleX(.96f).scaleY(.96f).setStartDelay(LEAD_MS).setDuration(LEAVE_MS).setInterpolator(EASE_OUT)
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
        if (glass) holder.setBackground(Ui.glass(context));
        holder.addView(clock, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER));
        return holder;
    }

    /** Moves the real panels in (they must have no parent) and shows {@code next}. */
    void show(Variant next, boolean mapsOnRight) {
        variant = next;
        this.mapsOnRight = mapsOnRight;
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
                // Three pieces of glass along the map's foot, each as wide as it needs: the trip at
                // the start and the time at the end, the pins midway between them, so the gaps either
                // side match; with no route, the pins at the start.
                int column = Math.round((w - 2 * m - g) * .3f), mapWidth = w - 2 * m - g - column;
                int beside = mapsOnRight ? m : w - m - column, left = mapsOnRight ? m + column + g : m;
                if (callShown) {
                    place(grokCard, beside, m, beside + column, h - m);
                    mediaHidden = true;
                } else place(media, beside, m, beside + column, h - m);
                place(maps, left, m, left + mapWidth, h - m);
                int y = h - m - m - bar, start = left + m, end = left + mapWidth - m, tripWidth = dp(150), clockWidth = dp(128);
                int pins = dockView.pinsWidth(), x = (start + tripWidth + end - clockWidth - pins) / 2;
                Rect tripAt = new Rect(start, y, start + tripWidth, y + bar), clockAt = new Rect(end - clockWidth, y, end, y + bar);
                Rect pinsRouted = new Rect(x, y, x + pins, y + bar), pinsAlone = new Rect(start, y, start + pins, y + bar);
                // Maps draws these in its own window, under its cards, when its module can.
                MapsRow.tell(getContext(), new MapsRow.Row(mapWidth, h - 2 * m, inCard(tripAt, left, m), inCard(pinsRouted, left, m),
                        inCard(pinsAlone, left, m), inCard(clockAt, left, m), dockView.pinnedPackages()));
                if (MapsRow.drawnByMaps()) break;
                if (routed) placed.put(trip, tripAt);
                else if (tripLeaving != null) placed.put(trip, new Rect(tripLeaving));
                placed.put(clockChip, clockAt);
                placed.put(dock, routed ? pinsRouted : pinsAlone);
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
        if (variant != Variant.FUSED_HUG) MapsRow.clear(getContext());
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
        underSheet();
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
            child.animate().alpha(1).scaleX(1).scaleY(1).setStartDelay(LEAD_MS + ENTER_DELAY_MS).setDuration(ENTER_MS)
                    .setInterpolator(EASE_OUT).withEndAction(null);
            RectF small = shrunk(rect);
            moves(child, new float[]{small.left, small.top, small.right, small.bottom, rect.left, rect.top, rect.right, rect.bottom,
                    0, 1, LEAD_MS + ENTER_DELAY_MS, ENTER_MS, 1});
            return;
        }
        float dx = was[0] - rect.left, dy = was[1] - rect.top;
        // Partly faded out (the trip, its route back before it was gone), it comes back too.
        float scale = child.getScaleX();
        boolean faded = child.getAlpha() < 1 || scale < 1;
        if (dx == 0 && dy == 0 && !faded) return;
        child.setTranslationX(dx);
        child.setTranslationY(dy);
        child.animate().translationX(0).translationY(0).alpha(1).scaleX(1).scaleY(1).setStartDelay(LEAD_MS).setDuration(MOVE_MS)
                .setInterpolator(MOVE).withEndAction(null);
        // Where it shows now: scaled about its left edge's middle.
        float top = was[1] + rect.height() * (1 - scale) / 2;
        moves(child, new float[]{was[0], top, was[0] + rect.width() * scale, top + rect.height() * scale, rect.left, rect.top, rect.right, rect.bottom,
                child.getAlpha(), 1, LEAD_MS, MOVE_MS, 0});
    }

    private void moves(View piece, float[] motion) {
        glassMotion.put(piece, motion);
        glassSince.put(piece, android.view.animation.AnimationUtils.currentAnimationTimeMillis());
    }

    /** {@code rect} at 96%, about its left edge's middle, as a piece growing in or fading out is. */
    private static RectF shrunk(Rect rect) {
        float w = rect.width() * .96f, h = rect.height() * .96f, cy = rect.exactCenterY();
        return new RectF(rect.left, cy - h / 2, rect.left + w, cy + h / 2);
    }

    /**
     * Tells Maps' module where Wend's glass lies over the map, and how it moves, so it draws the
     * frosted map under each piece ({@code WendGlass} in the module): in the map card's pixels from
     * its top left. Unchanged, it is not told again.
     */
    private void tellGlass() {
        Rect map = placed.get(maps);
        java.util.List<float[]> pieces = new java.util.ArrayList<>();
        long now = android.view.animation.AnimationUtils.currentAnimationTimeMillis();
        float scale = android.animation.ValueAnimator.getDurationScale();
        if (map != null && variant != Variant.NONE && getVisibility() == VISIBLE) {
            for (int i = 0; i < getChildCount(); i++) {
                View piece = getChildAt(i);
                Rect rect = placed.get(piece);
                if (piece == maps || piece == media || rect == null || piece.getVisibility() != VISIBLE
                        || !(piece.getBackground() instanceof SquircleDrawable) || !Rect.intersects(rect, map)) {
                    glassMotion.remove(piece);
                    continue;
                }
                float[] motion = glassMotion.get(piece);
                // A motion that ended elsewhere than the piece is now is over.
                if (motion != null && !(motion[4] == rect.left && motion[5] == rect.top && motion[6] == rect.right && motion[7] == rect.bottom)
                        && !(piece == trip && tripLeaving != null)) {
                    glassMotion.remove(piece);
                    motion = null;
                }
                float[] told = new float[14];
                if (motion == null) {
                    told[0] = told[4] = rect.left;
                    told[1] = told[5] = rect.top;
                    told[2] = told[6] = rect.right;
                    told[3] = told[7] = rect.bottom;
                    told[8] = told[9] = 1;
                    told[12] = 1;
                } else {
                    System.arraycopy(motion, 0, told, 0, 10);
                    long since = glassSince.containsKey(piece) ? glassSince.get(piece) : now;
                    told[11] = motion[10] * scale - (now - since);
                    told[12] = motion[11] * scale;
                    told[13] = motion[12];
                    // Over, it stands where it ended.
                    if (told[11] + told[12] <= 0) {
                        System.arraycopy(told, 4, told, 0, 4);
                        told[8] = told[9];
                        told[11] = 0;
                        told[12] = 1;
                    }
                }
                for (int k = 0; k < 8; k++) told[k] -= k % 2 == 0 ? map.left : map.top;
                told[10] = ((SquircleDrawable) piece.getBackground()).radius();
                pieces.add(told);
            }
        }
        float[] all = new float[pieces.size() * 14];
        for (int k = 0; k < pieces.size(); k++) System.arraycopy(pieces.get(k), 0, all, k * 14, 14);
        if (java.util.Arrays.equals(all, toldGlass)) return;
        toldGlass = all;
        getContext().sendBroadcast(new android.content.Intent("dev.augie.wend.mapsbridge.GLASS").setPackage(EmbeddedMaps.PACKAGE)
                .putExtra("pieces", all).putExtra("start", android.os.SystemClock.uptimeMillis()));
    }

    private float[] toldGlass;


    /** {@code rect} in the map card's pixels from its top left, the card's at ({@code left}, {@code top}). */
    private static Rect inCard(Rect rect, int left, int top) {
        Rect in = new Rect(rect);
        in.offset(-left, -top);
        return in;
    }

    private void place(View view, int left, int top, int right, int bottom) {
        placed.put(view, new Rect(left, top, right, bottom));
    }

    private int dp(int value) { return Ui.dp(getContext(), value); }
}
