package dev.augie.wend;

import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Hug's row along the map card's foot (the trip, the dock's pins, the clock), which the Maps
 * bridge module draws in Maps' own window, under Maps' cards, from Wend's own drawing code. Wend
 * tells the module where the pieces go and what is pinned; the module says whether it draws the
 * row, and Wend draws its own until it does, or whenever it cannot. Main thread, but for
 * {@link #current}, which Wend's provider answers.
 */
final class MapsRow {
    interface Listener {
        /** Maps began or stopped drawing the row: Wend's own pieces go or come. */
        void drawerChanged();
    }

    /** What the row's pieces are, as told: in the map card's pixels from its top left. */
    static final class Row {
        /** The card's size, then each piece's place in it. */
        final int width, height;
        final Rect trip, pinsRouted, pinsAlone, clock;
        final List<String> packages;

        Row(int width, int height, Rect trip, Rect pinsRouted, Rect pinsAlone, Rect clock, List<String> packages) {
            this.width = width;
            this.height = height;
            this.trip = trip;
            this.pinsRouted = pinsRouted;
            this.pinsAlone = pinsAlone;
            this.clock = clock;
            this.packages = packages;
        }

        Bundle extras() {
            Bundle extras = new Bundle();
            extras.putIntArray("card", new int[]{width, height});
            extras.putIntArray("trip", ltrb(trip));
            extras.putIntArray("pins", ltrb(pinsRouted));
            extras.putIntArray("pinsAlone", ltrb(pinsAlone));
            extras.putIntArray("clock", ltrb(clock));
            extras.putStringArray("packages", packages.toArray(new String[0]));
            // Dies with Wend: Android then moves Maps to the screen, and the module hides the row first.
            extras.putBinder("alive", ALIVE);
            return extras;
        }

        private static int[] ltrb(Rect rect) { return new int[]{rect.left, rect.top, rect.right, rect.bottom}; }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Row)) return false;
            Row row = (Row) other;
            return width == row.width && height == row.height && trip.equals(row.trip) && pinsRouted.equals(row.pinsRouted) && pinsAlone.equals(row.pinsAlone)
                    && clock.equals(row.clock) && packages.equals(row.packages);
        }

        @Override public int hashCode() { return Arrays.hashCode(new Object[]{width, height, trip, pinsRouted, pinsAlone, clock, packages}); }
    }

    private static final android.os.Binder ALIVE = new android.os.Binder();

    /** Wend's row as last told, or null outside Hug. */
    private static volatile Row told;
    private static boolean drawnByMaps;
    private static final List<Listener> listeners = new ArrayList<>();
    private static final Handler main = new Handler(Looper.getMainLooper());
    /** The move to the screen waiting for the module to hide the row, and how long it waits at most. */
    private static Runnable waiting;
    private static final long HIDE_WAIT_MS = 150;
    private static final Runnable stopWaiting = MapsRow::moveNow;

    private MapsRow() { }

    /** Whether the Maps bridge draws the row, so Wend draws none of its own. */
    static boolean drawnByMaps() { return drawnByMaps; }

    /** Tells the module Hug's row, if it changed. */
    static void tell(Context context, Row row) {
        if (row.equals(told)) return;
        told = row;
        heard = true;
        context.sendBroadcast(new Intent(Bridge.ROW).setPackage(EmbeddedMaps.PACKAGE).putExtras(row.extras()));
    }

    /** Whether the module has heard from this Wend: until then it may hold the row of one before it. */
    private static boolean heard;

    /** Outside Hug: the module draws no row, and Maps keeps its own trip sheet. */
    static void clear(Context context) {
        if (told == null && heard) return;
        told = null;
        heard = true;
        context.sendBroadcast(new Intent(Bridge.ROW).setPackage(EmbeddedMaps.PACKAGE));
    }

    /** The row as last told, for the module starting with Maps; null outside Hug. Any thread. */
    static Bundle current() {
        Row row = told;
        return row == null ? null : row.extras();
    }

    /**
     * The module says whether it draws the row. When it does, Wend's own pieces go, and once a
     * frame without them is drawn, the module hears it may show its row: no frame shows both.
     */
    static void reportedByMaps(Context context, boolean drawn) {
        if (drawn != drawnByMaps) {
            drawnByMaps = drawn;
            for (Listener listener : new ArrayList<>(listeners)) listener.drawerChanged();
        }
        if (!drawn) return;
        // The frame laid out without Wend's pieces is queued by the next frame's start.
        android.view.Choreographer.getInstance().postFrameCallback(first -> android.view.Choreographer.getInstance().postFrameCallback(
                second -> context.sendBroadcast(new Intent(Bridge.ASIDE).setPackage(EmbeddedMaps.PACKAGE))));
    }

    /** Maps' process is gone, and the row it drew with it. */
    static void mapsGone() {
        if (drawnByMaps) {
            drawnByMaps = false;
            for (Listener listener : new ArrayList<>(listeners)) listener.drawerChanged();
        }
        moveNow();
    }

    /**
     * Runs {@code move}, which moves Maps to the screen, once the module has drawn Maps' window
     * without the row, so no frame of the moved window shows it: at once when Maps draws no row,
     * and after {@link #HIDE_WAIT_MS} at most.
     */
    static void hideThen(Context context, Runnable move) {
        moveNow();
        if (!drawnByMaps) {
            move.run();
            return;
        }
        waiting = move;
        context.sendBroadcast(new Intent(Bridge.HIDE).setPackage(EmbeddedMaps.PACKAGE).putExtra("hidden", true));
        main.postDelayed(stopWaiting, HIDE_WAIT_MS);
    }

    /** The module drew Maps' window without the row. */
    static void hiddenByMaps() { moveNow(); }

    /** A move that was to come did not: the row shows again. */
    static void show(Context context) {
        if (drawnByMaps) context.sendBroadcast(new Intent(Bridge.HIDE).setPackage(EmbeddedMaps.PACKAGE).putExtra("hidden", false));
    }

    private static void moveNow() {
        main.removeCallbacks(stopWaiting);
        Runnable move = waiting;
        waiting = null;
        if (move != null) move.run();
    }

    static void listen(Listener listener) { listeners.add(listener); }

    static void stop(Listener listener) { listeners.remove(listener); }

    /** The module's broadcasts. */
    private static final class Bridge {
        static final String ROW = "dev.augie.wend.mapsbridge.ROW", HIDE = "dev.augie.wend.mapsbridge.ROW_HIDE",
                ASIDE = "dev.augie.wend.mapsbridge.ROW_ASIDE";
    }
}
