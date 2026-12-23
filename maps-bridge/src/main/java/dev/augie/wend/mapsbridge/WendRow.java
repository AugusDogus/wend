package dev.augie.wend.mapsbridge;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.Display;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Wend's row along its map card's foot in Hug (the trip, the dock's pins, the clock), drawn in
 * Maps' own window, just after Maps' map frame: above the map and below every card of Maps', so a
 * card Maps slides up covers the row in the very frame Maps draws it, however fast a finger moves.
 * The pieces are Wend's own views, made by Wend's code ({@link WendCode}); under each, the frosted
 * map ({@link MapFrost}) in its shape, as {@link WendGlass} draws it under Wend's own pieces.
 *
 * <p>Wend tells where the pieces go in its card and which apps are pinned ({@link #ACTION}); the
 * trip follows Maps' guidance as this bridge reads it, and the clock keeps its own time. Wend
 * draws its own row instead until this says it draws it, and whenever it cannot (a Maps whose
 * layout this does not know, a Wend whose code does not load): a call of {@code row} on Wend's
 * provider says which.
 *
 * <p>Fullscreen, there is no row: Wend has it hidden before it moves Maps to the screen
 * ({@link #HIDE}), and it rides the window's edges as Wend shrinks Maps back ({@link WindowMotion}).
 */
final class WendRow extends FrameLayout {
    /** Wend's row: its pieces' places and its pins, or none outside Hug. */
    static final String ACTION = "dev.augie.wend.mapsbridge.ROW";
    /** Hide the row now ({@code hidden} true), acknowledged by {@code rowHidden} once drawn so; or show it again. */
    static final String HIDE = "dev.augie.wend.mapsbridge.ROW_HIDE";
    /** Wend drew a frame without its own row, after hearing this draws it: this row may show. */
    static final String ASIDE = "dev.augie.wend.mapsbridge.ROW_ASIDE";
    private static final String SENDERS = "android.permission.MANAGE_ACTIVITY_STACKS";
    /** Wend's route motion: the pins move, the trip grows in after them, or fades where it was. */
    private static final PathInterpolator MOVE = new PathInterpolator(0.65f, 0, 0.35f, 1), EASE_OUT = new PathInterpolator(0.23f, 1, 0.32f, 1);
    private static final int MOVE_MS = 260, ENTER_DELAY_MS = 150, ENTER_MS = 200, LEAVE_MS = 160;
    /** How long the trip asks "End route" before it shows the trip again. */
    private static final int ASK_MS = 4000;
    /** Hidden for a move to the screen that has not come within this, the row shows again. */
    private static final long HIDE_MS = 2000;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Application maps;
    /** What Wend last told: its row, or null outside Hug. */
    private static Told told;
    /** Maps' guidance as last reported to Wend, for a trip card made later. */
    private static Bundle guidance;
    private static WendCode code;
    /** Whether Wend has heard that this draws the row, and why not, if not; null until told. */
    private static Boolean toldDrawn;
    private static String failure;
    /** Set when Wend's code failed to load (until Wend tells its row again) or Maps' layout refused the row (for good). */
    private static boolean codeFailed, layoutRefused;
    /** Whether Wend has put its own row away since it last heard this draws it: until then, this one shows nothing, so no frame has both. */
    private static boolean wendAside;
    /** Set the moment Wend's process dies, as Android then moves Maps to the screen itself: no row until Wend tells it again. */
    private static volatile boolean wendDead;
    private static android.os.IBinder watched;
    private static WeakReference<View> root = new WeakReference<>(null);
    private static WeakReference<Activity> mapsActivity = new WeakReference<>(null);
    private static WeakReference<WendRow> shown = new WeakReference<>(null);
    /**
     * Hidden as Maps heads to the screen (Wend grows its window, or says it will move it): since
     * when (uptime ms, or -1), whether Wend said so, and whether Maps got there.
     */
    private static long leavingAt = -1;
    private static boolean wendHid, reachedScreen;

    private final WendCode wend;
    private final View trip, clock;
    private View pins;
    private Told placed;
    private WeakReference<View> frame = new WeakReference<>(null);
    private final int[] at = new int[2];
    private final Drawable shape = new Drawable() {
        @Override public void draw(Canvas canvas) { }
        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter filter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    };
    private final Path path = new Path();
    private final RectF rect = new RectF();
    /** Whether Maps guides (the trip shows), and whether the trip is fading out after a route ended. */
    private boolean routed, tripLeaving;
    /** Whether Maps has drawn a frame with the row in it yet. */
    private boolean drawnOnce;
    private final Runnable stopAsking = this::stopAsking;
    /** How much of the row shows (0 fullscreen) and how far it rides the window's edges, this frame. */
    private float shownNow = 1, rideX, rideY;
    /** The piece a finger went down on: a pin's index, {@link #TRIP}, {@link #CLOCK}, or {@link #NONE}. */
    private int pressed = NONE;
    private static final int NONE = -1, TRIP = -2, CLOCK = -3;
    /** Where the finger went down, and whether it has swiped up the row, which opens Wend's drawer, as a swipe up Wend's dock does. */
    private float downX, downY;
    private boolean swiped;

    /** Wend's row as it tells it: in its card's pixels from the card's top left. */
    static final class Told {
        /** The card's size, then each piece's place in it. */
        final int width, height;
        final Rect trip, pinsRouted, pinsAlone, clock;
        final List<String> packages;

        Told(int width, int height, Rect trip, Rect pinsRouted, Rect pinsAlone, Rect clock, List<String> packages) {
            this.width = width;
            this.height = height;
            this.trip = trip;
            this.pinsRouted = pinsRouted;
            this.pinsAlone = pinsAlone;
            this.clock = clock;
            this.packages = packages;
        }

        /** Wend's broadcast, or null when it holds no row (outside Hug) or none readable. */
        static Told from(Bundle extras) {
            if (extras == null) return null;
            Rect trip = rect(extras.getIntArray("trip")), pins = rect(extras.getIntArray("pins")),
                    alone = rect(extras.getIntArray("pinsAlone")), clock = rect(extras.getIntArray("clock"));
            String[] packages = extras.getStringArray("packages");
            int[] card = extras.getIntArray("card");
            if (card == null || card.length != 2 || trip == null || pins == null || alone == null || clock == null || packages == null) return null;
            return new Told(card[0], card[1], trip, pins, alone, clock, Arrays.asList(packages));
        }

        private static Rect rect(int[] ltrb) { return ltrb == null || ltrb.length != 4 ? null : new Rect(ltrb[0], ltrb[1], ltrb[2], ltrb[3]); }
    }

    private WendRow(Context context, WendCode wend) throws ReflectiveOperationException {
        super(context);
        this.wend = wend;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        shape.setCallback(this);
        trip = wend.tripCard();
        clock = wend.clockChip();
        addPiece(trip, -1);
        addPiece(clock, -1);
        routed = wend.routed(trip);
        trip.setVisibility(routed ? VISIBLE : GONE);
        wend.onTripChanged(trip, this::guidanceChanged);
        setWillNotDraw(false);
    }

    /** Listens for Wend's row and its hiding; asks Wend for its row, as Maps starts. */
    static void install(Application app, TripReporter reporter) {
        maps = app;
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) { told(intent.getExtras()); }
        }, new IntentFilter(ACTION), SENDERS, main);
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) { hide(intent.getBooleanExtra("hidden", false)); }
        }, new IntentFilter(HIDE), SENDERS, main);
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                wendAside = true;
                WendRow row = shown.get();
                if (row != null) row.invalidate();
            }
        }, new IntentFilter(ASIDE), SENDERS, main);
        reporter.askWend("rowAsk", answer -> main.post(() -> told(answer)));
    }

    /** Whether Wend's Home is Hug: its row, with the trip in it, lies over the foot of Maps' card. Main thread. */
    static boolean overCard() { return told != null; }

    /** Wend told its row (or that it holds none): placed again, from Wend's code as installed now. */
    private static void told(Bundle extras) {
        boolean was = overCard();
        told = Told.from(extras);
        watch(extras == null ? null : extras.getBinder("alive"));
        // Wend may have started again, knowing nothing of this: it hears again who draws.
        toldDrawn = null;
        codeFailed = false;
        if (code != null) {
            try {
                if (WendCode.installed(maps) != code.installed) {
                    Log.i(MapsBridge.TAG, "Wend was installed again; its row in Maps is made from its new code");
                    code = null;
                    WendRow row = shown.get();
                    if (row != null && row.getParent() instanceof ViewGroup) ((ViewGroup) row.getParent()).removeView(row);
                    shown = new WeakReference<>(null);
                }
            } catch (PackageManager.NameNotFoundException gone) {
                code = null;
            }
        }
        View at = root.get();
        Activity activity = mapsActivity.get();
        if (at != null && activity != null) attach(activity, at);
        // Maps' guidance is laid out for the card with the row, or without.
        if (at != null && was != overCard()) at.requestLayout();
    }

    /** Watches Wend's process through a binder of its own, to hide the row the moment it dies. */
    private static void watch(android.os.IBinder alive) {
        if (alive == watched) return;
        watched = alive;
        wendDead = false;
        if (alive == null) return;
        try {
            alive.linkToDeath(() -> {
                wendDead = true;
                main.postAtFrontOfQueue(() -> {
                    WendRow row = shown.get();
                    if (row != null) row.invalidate();
                });
            }, 0);
        } catch (android.os.RemoteException gone) {
            wendDead = true;
        }
    }

    /** Maps' guidance as this bridge reports it to Wend; main thread. */
    static void guidanceReported(Bundle report) {
        guidance = report;
        if (code != null) code.guidance(report);
    }

    /**
     * Each of Maps' layouts: the row just after Maps' map frame while Wend has one, Wend's code
     * loads and Maps' layout takes it; otherwise none, and Wend draws its own.
     */
    static void attach(Activity activity, View at) {
        root = new WeakReference<>(at);
        mapsActivity = new WeakReference<>(activity);
        WendRow row = shown.get();
        if (told == null || codeFailed || layoutRefused) {
            remove(row);
            drawn(false, null);
            return;
        }
        int id = at.getResources().getIdentifier("map_frame", "id", at.getContext().getPackageName());
        View frame = id == 0 ? null : at.findViewById(id);
        if (frame == null || !(frame.getParent() instanceof ViewGroup)) return;
        ViewGroup parent = (ViewGroup) frame.getParent();
        try {
            if (code == null) {
                code = WendCode.load(maps);
                if (guidance != null) code.guidance(guidance);
            }
            if (row == null || row.getContext() != at.getContext()) {
                remove(row);
                row = new WendRow(at.getContext(), code);
                shown = new WeakReference<>(row);
            }
        } catch (ReflectiveOperationException | PackageManager.NameNotFoundException | RuntimeException | LinkageError error) {
            code = null;
            codeFailed = true;
            remove(row);
            drawn(false, "Wend's code did not load in Maps (" + error + "); Wend draws its own row");
            return;
        }
        row.frame = new WeakReference<>(frame);
        if (row.placed != told) row.place(told);
        // Just after the map frame: not in it, as Maps' MapViewContainer insists on its one child
        // (the map) at each configuration change, which each resize of Maps' window by Wend is.
        int want = parent.indexOfChild(frame) + 1;
        if (row.getParent() != parent || parent.indexOfChild(row) != want) {
            remove(row);
            if (!wrap(parent, row)) {
                layoutRefused = true;
                drawn(false, "Maps' main layout here is not the one Wend's row was made for; Wend draws its own row");
                return;
            }
            parent.addView(row, parent.indexOfChild(frame) + 1);
        }
        row.fit(frame);
        claimTouches(activity);
        // Wend's own row stays until Maps has drawn a frame with this one (not its starting window).
        if (row.drawnOnce) drawn(true, null);
    }

    private static void remove(View row) {
        if (row != null && row.getParent() instanceof ViewGroup) ((ViewGroup) row.getParent()).removeView(row);
    }

    /** Tells Wend whether this draws its row, when that changes or Wend has not heard; a failure is logged once. */
    private static void drawn(boolean drawing, String why) {
        if (why != null && !why.equals(failure)) {
            failure = why;
            Log.w(MapsBridge.TAG, why + ". Logged once");
        }
        if (toldDrawn != null && toldDrawn == drawing) return;
        TripReporter reporter = TripReporter.current();
        if (reporter == null) return;
        toldDrawn = drawing;
        // Wend draws its own row until it hears this, and says when it has put it away.
        if (drawing) wendAside = false;
        Bundle extras = new Bundle();
        extras.putBoolean("drawn", drawing);
        reporter.tellWend("row", null, extras);
    }

    /**
     * Maps' main layout ({@code oag} in Maps 26.43) takes only children it holds a wrapper for,
     * by id, made by its own maker: the row gets an id of its own and a wrapper made the same way.
     * Without one, Maps hands the row the wrapper of a view with no id instead, or throws.
     *
     * @return false in a Maps whose main layout is not this one
     */
    private static boolean wrap(ViewGroup parent, View row) {
        try {
            Field field = null;
            for (Class<?> type = parent.getClass(); type != null && field == null; type = type.getSuperclass()) {
                try { field = type.getDeclaredField("bu"); } catch (NoSuchFieldException none) { }
            }
            if (field == null || !Map.class.isAssignableFrom(field.getType())) throw new NoSuchFieldException("wrappers in " + parent.getClass());
            field.setAccessible(true);
            @SuppressWarnings("unchecked") Map<Integer, Object> wrappers = (Map<Integer, Object>) field.get(parent);
            Object model = wrappers.get(View.NO_ID);
            if (model == null) throw new IllegalStateException("no wrapper to copy in " + parent.getClass());
            if (row.getId() == View.NO_ID) row.setId(View.generateViewId());
            if (!wrappers.containsKey(row.getId())) {
                Method make = null;
                for (Method method : field.getDeclaringClass().getDeclaredMethods()) {
                    Class<?>[] params = method.getParameterTypes();
                    if (params.length == 1 && params[0] == int.class && method.getReturnType() == model.getClass()) make = method;
                }
                if (make == null) throw new NoSuchMethodException("wrapper maker in " + field.getDeclaringClass());
                make.setAccessible(true);
                make.invoke(parent, row.getId());
            }
            return true;
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w(MapsBridge.TAG, "Maps' main layout could not take Wend's row", error);
            return false;
        }
    }

    // --- Placing the pieces ---

    /** Takes Wend's row: the pins made again if they changed, every piece placed. */
    private void place(Told next) {
        if (pins == null || placed == null || !placed.packages.equals(next.packages)) {
            View made;
            try {
                made = wend.dock(next.packages);
            } catch (ReflectiveOperationException error) {
                throw new IllegalStateException("Wend's dock could not be made in Maps", error);
            }
            if (pins != null) removeView(pins);
            pins = made;
            addPiece(pins, 1);
        }
        placed = next;
        requestLayout();
        invalidate();
    }

    /**
     * Each piece in a layer of its own, as Wend's are in Wend's window: drawn on nothing, then laid
     * over the frosted map, so their edges blend with it as Wend's pieces blend over Maps' window.
     */
    private void addPiece(View piece, int index) {
        piece.setLayerType(LAYER_TYPE_HARDWARE, null);
        addView(piece, index, new LayoutParams(0, 0));
    }

    /** Where {@code piece} lies in Wend's card now, or null. */
    private Rect target(View piece) {
        if (placed == null) return null;
        if (piece == clock) return placed.clock;
        if (piece == trip) return placed.trip;
        if (piece == pins) return routed ? placed.pinsRouted : placed.pinsAlone;
        return null;
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        View over = frame.get();
        int w = over == null ? MeasureSpec.getSize(widthSpec) : over.getWidth(), h = over == null ? MeasureSpec.getSize(heightSpec) : over.getHeight();
        setMeasuredDimension(w, h);
        for (int i = 0; i < getChildCount(); i++) {
            View piece = getChildAt(i);
            Rect to = target(piece);
            if (to == null) continue;
            piece.measure(MeasureSpec.makeMeasureSpec(to.width(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(to.height(), MeasureSpec.EXACTLY));
        }
    }

    /** Wherever Maps' layout puts it, the row lies over the map frame; each piece where Wend's card has it. */
    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        View over = frame.get();
        if (over != null && (l != over.getLeft() || t != over.getTop() || r != over.getRight() || b != over.getBottom())) {
            setLeft(over.getLeft());
            setTop(over.getTop());
            setRight(over.getRight());
            setBottom(over.getBottom());
        }
        layoutPieces();
    }

    private void layoutPieces() {
        // Wend's card shows Maps' window from its top left: the card's pixels are the window's.
        getLocationInWindow(at);
        for (int i = 0; i < getChildCount(); i++) {
            View piece = getChildAt(i);
            Rect to = target(piece);
            if (to == null) continue;
            if (piece.isLayoutRequested() || piece.getMeasuredWidth() != to.width() || piece.getMeasuredHeight() != to.height()) {
                piece.measure(MeasureSpec.makeMeasureSpec(to.width(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(to.height(), MeasureSpec.EXACTLY));
            }
            piece.layout(to.left - at[0], to.top - at[1], to.right - at[0], to.bottom - at[1]);
        }
    }

    /**
     * A piece's words changed (the clock's minute, wider at 10:00 than at 9:59): laid out again here
     * by the next frame, as Maps' layout may not come to the row for it, and its size stays the same.
     */
    @Override public void requestLayout() {
        super.requestLayout();
        if (isAttachedToWindow()) postOnAnimation(() -> {
            View over = frame.get();
            if (over != null && isLayoutRequested()) fit(over);
        });
    }

    /** Lays the row over the map frame, at each of Maps' layouts. */
    private void fit(View frame) {
        if (isLayoutRequested() || getWidth() != frame.getWidth() || getHeight() != frame.getHeight() || getLeft() != frame.getLeft() || getTop() != frame.getTop()) {
            measure(MeasureSpec.makeMeasureSpec(frame.getWidth(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(frame.getHeight(), MeasureSpec.EXACTLY));
            layout(frame.getLeft(), frame.getTop(), frame.getRight(), frame.getBottom());
        }
        invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        WindowMotion.followers = this::invalidate;
    }

    @Override protected void onDetachedFromWindow() {
        if (shown.get() == this) WindowMotion.followers = null;
        removeCallbacks(stopAsking);
        super.onDetachedFromWindow();
    }

    // --- Fullscreen ---

    /** The status bar came or went: drawn again at once, not at Maps' next layout. */
    @Override public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        invalidate();
        return super.onApplyWindowInsets(insets);
    }

    /** Maps moved between Wend's display and the screen: drawn again for that frame. */
    @Override protected void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        invalidate();
    }

    /**
     * Whether Maps is on the screen, not in Wend's card: on the main display (known before Maps'
     * first frame there, while its layout and status bar inset still lag), or laid out under the
     * status bar.
     */
    private boolean onScreen() {
        Display display = getDisplay();
        if (display != null && display.getDisplayId() == Display.DEFAULT_DISPLAY) return true;
        WindowInsets insets = getRootWindowInsets();
        return insets != null && insets.getSystemWindowInsetTop() > 0;
    }

    /** Wend hides the row before it moves Maps to the screen; acknowledged once a frame without it is drawn. */
    private static void hide(boolean hidden) {
        WendRow row = shown.get();
        leavingAt = hidden ? SystemClock.uptimeMillis() : -1;
        wendHid = hidden;
        reachedScreen = false;
        if (row == null || !row.isAttachedToWindow()) {
            if (hidden) acknowledge();
            return;
        }
        row.invalidate();
        if (!hidden) return;
        row.postDelayed(row::invalidate, HIDE_MS);
        // The frame drawn without the row is queued by the next frame's start.
        Choreographer.getInstance().postFrameCallback(first -> Choreographer.getInstance().postFrameCallback(second -> acknowledge()));
    }

    private static void acknowledge() {
        TripReporter reporter = TripReporter.current();
        if (reporter != null) reporter.tellWend("rowHidden", null, new Bundle());
    }

    /** How much of the row shows this frame, and how far it rides the window's moving edges. */
    private void motion() {
        WindowMotion.Crop crop = WindowMotion.crop();
        long now = SystemClock.uptimeMillis();
        boolean screen = onScreen(), growing = crop != null && crop.growing, shrinking = crop != null && !crop.growing;
        // A window growing is Maps heading to the screen: hidden once grown, until it is back.
        if (growing) {
            leavingAt = now;
            reachedScreen = false;
        }
        if (leavingAt >= 0) {
            if (screen) reachedScreen = true;
            // Back in the card, or the move never came: the hiding is over.
            if (reachedScreen ? !screen || shrinking : !growing && now - leavingAt > HIDE_MS) {
                leavingAt = -1;
                wendHid = false;
            }
        }
        rideX = 0;
        rideY = 0;
        if (shrinking || growing && !screen && !wendHid) {
            // The pieces stand where Wend's card has them, Maps' window cropped from its top left
            // to the card's size: as the crop is larger, they keep to its right and bottom edges.
            if (placed != null) {
                rideX = crop.width - placed.width;
                rideY = crop.height - placed.height;
            }
            // Never half there: gone as the window grows, and whole, riding its edges, over the
            // last half of its shrinking, once the window no longer nearly fills the screen.
            shownNow = crop.growing || crop.progress < .5f ? 0 : 1;
        } else {
            shownNow = screen || leavingAt >= 0 ? 0 : 1;
        }
        if (!wendAside || wendDead) {
            shownNow = 0;
            rideX = 0;
            rideY = 0;
        }
    }

    /** How far {@code piece} rides the window's edges: the clock its right, the pins (between trip and clock) half that. */
    private float rideX(View piece) { return piece == clock ? rideX : piece == pins && routed ? rideX / 2 : 0; }

    // --- Drawing ---

    @Override protected boolean verifyDrawable(Drawable who) { return who == shape || super.verifyDrawable(who); }

    /** Where {@code piece} shows now, in this view: laid out, moved by its own motion, riding the window's edges. */
    private RectF shownRect(View piece, RectF out) {
        out.set(0, 0, piece.getWidth(), piece.getHeight());
        piece.getMatrix().mapRect(out);
        out.offset(piece.getLeft() + rideX(piece), piece.getTop() + rideY);
        return out;
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        if (!drawnOnce) {
            drawnOnce = true;
            post(() -> { if (shown.get() == this && isAttachedToWindow()) drawn(true, null); });
        }
        motion();
        if (shownNow <= 0) {
            // Drawn cut to nothing, so the pieces still pass on their changes (the clock's minute).
            int save = canvas.save();
            canvas.clipRect(0, 0, 0, 0);
            super.dispatchDraw(canvas);
            canvas.restoreToCount(save);
            return;
        }
        int whole = shownNow < 1 ? canvas.saveLayerAlpha(0, 0, getWidth(), getHeight(), Math.round(shownNow * 255)) : canvas.save();
        // Under each piece, the frosted map in its shape, as WendGlass draws it under Wend's own.
        for (int i = 0; i < getChildCount(); i++) {
            View piece = getChildAt(i);
            if (piece.getVisibility() != VISIBLE || piece.getWidth() == 0 || piece.getAlpha() <= 0) continue;
            shownRect(piece, rect);
            PanelStyle.squircle(rect, wend.cardRadius, path);
            int save = piece.getAlpha() < 1 ? canvas.saveLayerAlpha(rect, Math.round(piece.getAlpha() * 255)) : canvas.save();
            MapFrost.draw(canvas, shape, path);
            canvas.restoreToCount(save);
        }
        super.dispatchDraw(canvas);
        canvas.restoreToCount(whole);
    }

    @Override protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
        float x = rideX(child);
        if (x == 0 && rideY == 0) return super.drawChild(canvas, child, drawingTime);
        int save = canvas.save();
        canvas.translate(x, rideY);
        boolean more = super.drawChild(canvas, child, drawingTime);
        canvas.restoreToCount(save);
        return more;
    }

    // --- The route starting and ending ---

    /** Maps' guidance changed: as the route starts or ends, the pieces move as Wend's do. */
    private void guidanceChanged() {
        boolean now = wend.routed(trip);
        if (now == routed) return;
        boolean animate = ValueAnimator.areAnimatorsEnabled() && isLaidOut();
        Map<View, float[]> before = new java.util.HashMap<>();
        for (int i = 0; i < getChildCount(); i++) {
            View piece = getChildAt(i);
            if (piece.getVisibility() == VISIBLE) before.put(piece, new float[]{piece.getX(), piece.getY()});
        }
        routed = now;
        if (!now) {
            removeCallbacks(stopAsking);
            if (wend.askingToEnd(trip)) wend.askToEnd(trip, false);
        }
        if (!now && animate && trip.getVisibility() == VISIBLE) leave();
        else if (!now) trip.setVisibility(GONE);
        if (now && tripLeaving) {
            // Back before it was gone: it eases back from where its fade is.
            trip.animate().cancel();
            tripLeaving = false;
            wend.hold(trip, false);
        }
        if (now) trip.setVisibility(VISIBLE);
        layoutPieces();
        if (animate) {
            for (int i = 0; i < getChildCount(); i++) moveIn(getChildAt(i), before.get(getChildAt(i)));
        }
        invalidate();
    }

    /**
     * After the route starts or ends: what moved slides from where it was drawn to its new place,
     * and what was not shown (the trip, as the route starts) grows in from its left edge.
     */
    private void moveIn(View piece, float[] was) {
        if (piece.getVisibility() != VISIBLE || piece == trip && tripLeaving) return;
        if (was == null) {
            piece.setPivotX(0);
            piece.setPivotY(piece.getHeight() / 2f);
            piece.setAlpha(0);
            piece.setScaleX(.96f);
            piece.setScaleY(.96f);
            piece.animate().alpha(1).scaleX(1).scaleY(1).setStartDelay(ENTER_DELAY_MS).setDuration(ENTER_MS)
                    .setInterpolator(EASE_OUT).setUpdateListener(frame -> invalidate()).withEndAction(this::invalidate);
            return;
        }
        float dx = was[0] - piece.getLeft(), dy = was[1] - piece.getTop();
        // Partly faded out (the trip, its route back before it was gone), it comes back too.
        boolean faded = piece.getAlpha() < 1 || piece.getScaleX() < 1;
        if (dx == 0 && dy == 0 && !faded) return;
        piece.setTranslationX(dx);
        piece.setTranslationY(dy);
        piece.animate().translationX(0).translationY(0).alpha(1).scaleX(1).scaleY(1).setStartDelay(0).setDuration(MOVE_MS)
                .setInterpolator(MOVE).setUpdateListener(frame -> invalidate()).withEndAction(this::invalidate);
    }

    /** The trip fades out where it is, drawing the guidance it last had, then goes. */
    private void leave() {
        tripLeaving = true;
        wend.hold(trip, true);
        trip.setPivotX(0);
        trip.setPivotY(trip.getHeight() / 2f);
        trip.animate().alpha(0).scaleX(.96f).scaleY(.96f).setStartDelay(0).setDuration(LEAVE_MS).setInterpolator(EASE_OUT)
                .setUpdateListener(frame -> invalidate())
                .withEndAction(() -> {
                    tripLeaving = false;
                    wend.hold(trip, false);
                    trip.setAlpha(1);
                    trip.setScaleX(1);
                    trip.setScaleY(1);
                    if (!routed) trip.setVisibility(GONE);
                    invalidate();
                });
    }

    // --- Taps ---

    /**
     * The row's touches come from Maps' window ({@link Touches}), ahead of Maps' views: while
     * guiding, Maps lays views over the whole map that take every touch, the row's too.
     */
    @Override public boolean dispatchTouchEvent(MotionEvent event) { return false; }

    /** Whether a finger going down at window ({@code x}, {@code y}) is the row's: on a piece shown, under no card of Maps'. */
    private boolean takes(float x, float y) {
        if (!isAttachedToWindow() || !isShown()) return false;
        int sheet = PanelStyle.sheetEdge;
        if (sheet >= 0 && y >= sheet) return false;
        getLocationInWindow(at);
        return hit(x - at[0], y - at[1]) != NONE;
    }

    /** A touch of the row's, in window coordinates. */
    private void touched(MotionEvent event) {
        getLocationInWindow(at);
        MotionEvent local = MotionEvent.obtain(event);
        local.offsetLocation(-at[0], -at[1]);
        onTouchEvent(local);
        local.recycle();
    }

    /** Puts {@link Touches} before Maps' own handling of its window's touches, once. */
    private static void claimTouches(Activity activity) {
        Window window = activity.getWindow();
        Window.Callback callback = window.getCallback();
        if (callback == null || Proxy.isProxyClass(callback.getClass()) && Proxy.getInvocationHandler(callback) instanceof Touches) return;
        window.setCallback((Window.Callback) Proxy.newProxyInstance(Window.Callback.class.getClassLoader(),
                new Class<?>[]{Window.Callback.class}, new Touches(callback)));
    }

    /** Maps' window's callback, but for gestures that go down on the row, which go to the row whole. */
    private static final class Touches implements InvocationHandler {
        private final Window.Callback maps;
        private boolean rowGesture;

        Touches(Window.Callback maps) { this.maps = maps; }

        @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if ("dispatchTouchEvent".equals(method.getName()) && args != null && args.length == 1 && args[0] instanceof MotionEvent) {
                MotionEvent event = (MotionEvent) args[0];
                WendRow row = shown.get();
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) rowGesture = row != null && row.takes(event.getX(), event.getY());
                if (rowGesture) {
                    if (row != null) row.touched(event);
                    if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) rowGesture = false;
                    return true;
                }
            }
            try {
                return method.invoke(maps, args);
            } catch (InvocationTargetException thrown) {
                throw thrown.getCause();
            }
        }
    }

    /** Which piece shows at (x, y): a pin's index, {@link #TRIP}, {@link #CLOCK}, or {@link #NONE}. */
    private int hit(float x, float y) {
        motion();
        if (shownNow < 1) return NONE;
        if (trip.getVisibility() == VISIBLE && !tripLeaving && shownRect(trip, rect).contains(x, y)) return TRIP;
        if (shownRect(clock, rect).contains(x, y)) return CLOCK;
        if (pins == null || !shownRect(pins, rect).contains(x, y)) return NONE;
        LinearLayout slots = WendCode.slots(pins);
        float left = rect.left;
        for (int i = 0; i < slots.getChildCount(); i++) {
            View pin = slots.getChildAt(i);
            float pinLeft = left + slotLeft(pin);
            if (x >= pinLeft - wend.gap / 2f && x < pinLeft + pin.getWidth() + wend.gap / 2f) return i;
        }
        return NONE;
    }

    /** {@code pin}'s left edge in its dock. */
    private static float slotLeft(View pin) {
        float x = 0;
        for (View at = pin; at != null && !(at.getParent() instanceof WendRow); at = (View) at.getParent()) x += at.getLeft();
        return x;
    }

    /** The view a finger presses on {@code piece}: its pin button, the trip, or none. */
    private View pressable(int piece) {
        if (piece == TRIP) return trip;
        if (piece >= 0 && pins != null && piece < WendCode.slots(pins).getChildCount()) return WendCode.slots(pins).getChildAt(piece);
        return null;
    }

    private void press(int piece, float x, float y, boolean down) {
        View view = pressable(piece);
        if (view == null) return;
        if (down) {
            shownRect(piece == TRIP ? trip : pins, rect);
            float left = rect.left + (piece == TRIP ? 0 : slotLeft(view)), top = rect.top + (piece == TRIP ? 0 : (pins.getHeight() - view.getHeight()) / 2f);
            view.drawableHotspotChanged(x - left, y - top);
        }
        view.setPressed(down);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX(), y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x;
                downY = y;
                swiped = false;
                pressed = hit(x, y);
                if (pressed == NONE) return false;
                press(pressed, x, y, true);
                return true;
            case MotionEvent.ACTION_MOVE: {
                float up = downY - y, across = Math.abs(x - downX), slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
                if (!swiped && up > 2 * slop && up > across) {
                    swiped = true;
                    if (pressed != NONE) press(pressed, x, y, false);
                    pressed = NONE;
                    TripReporter reporter = TripReporter.current();
                    if (reporter != null) reporter.tellWend("apps", null, new Bundle());
                }
                if (pressed != NONE && hit(x, y) != pressed) {
                    press(pressed, x, y, false);
                    pressed = NONE;
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
                if (pressed != NONE) {
                    press(pressed, x, y, false);
                    if (hit(x, y) == pressed) tapped(pressed);
                }
                pressed = NONE;
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (pressed != NONE) press(pressed, x, y, false);
                pressed = NONE;
                return true;
            default:
                return true;
        }
    }

    /**
     * A pin opens its app as Wend's dock does, through Wend, which opens apps on the car's
     * screen; the trip asks "End route", and a second tap while it asks ends Maps' guidance.
     */
    private void tapped(int piece) {
        if (piece == TRIP) {
            removeCallbacks(stopAsking);
            if (wend.askingToEnd(trip)) {
                wend.askToEnd(trip, false);
                TripStops.endGuidance();
                return;
            }
            wend.askToEnd(trip, true);
            postDelayed(stopAsking, ASK_MS);
            return;
        }
        if (piece < 0 || pins == null) return;
        Object name = WendCode.slots(pins).getChildAt(piece).getTag();
        TripReporter reporter = TripReporter.current();
        if (reporter == null) return;
        if (name == WendCode.APPS) reporter.tellWend("apps", null, new Bundle());
        else if (name instanceof String) reporter.tellWend("open", (String) name, new Bundle());
    }

    private void stopAsking() { wend.askToEnd(trip, false); }
}
