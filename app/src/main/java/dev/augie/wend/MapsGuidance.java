package dev.augie.wend;

import android.os.Bundle;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.List;

/**
 * Google Maps' guidance as the Maps bridge module reports it from Maps' own navigation state
 * ({@link MapsTrips}), and its next turn ({@link NavigationCard}) for a floating Maps window and
 * for agents, what Maps' speed box shows ({@link RoadSpeed}), and where Maps' own turn card ends. No notification is involved: without the module, Wend hears no guidance. Main thread,
 * where its listeners are called too.
 */
final class MapsGuidance {
    interface Listener {
        /** @param card the next turn, or null while Maps guides nowhere */
        void changed(NavigationCard card);
    }

    interface SheetListener {
        /** @param top the top of the sheet Maps shows over its card's foot, in its display, or -1 with none */
        void changed(int top);
    }

    private static final List<SheetListener> sheetListeners = new ArrayList<>();
    private static int sheetTop = -1;

    /** The top of Maps' own sheet over its card's foot, or -1 with none. */
    static int sheetTop() { return sheetTop; }

    /** Maps showed, moved or put away a sheet over its card's foot, as the Maps bridge module reports it. */
    static void sheetReportedByMaps(int top) {
        if (top == sheetTop) return;
        sheetTop = top;
        for (SheetListener listener : new ArrayList<>(sheetListeners)) listener.changed(top);
    }

    static void listenSheet(SheetListener listener) { sheetListeners.add(listener); }

    static void stopSheet(SheetListener listener) { sheetListeners.remove(listener); }

    interface CardEdgeListener {
        /** @param bottom the row just below Maps' own turn card in its display, or 0 while it shows none */
        void changed(int bottom);
    }

    interface SpeedListener {
        /** @param speed what Maps' speed box shows, or null while it shows nothing Wend heard of */
        void changed(RoadSpeed speed);
    }

    private static final List<Listener> listeners = new ArrayList<>();
    private static final List<SpeedListener> speedListeners = new ArrayList<>();
    private static RoadSpeed speed;
    private static final List<CardEdgeListener> cardEdgeListeners = new ArrayList<>();
    private static int cardBottom;
    private static NavigationCard current;
    /** When guidance was last seen to end, in uptime ms, or null if it never was. */
    private static Long endedAt;
    /** When guidance last began, in uptime ms, or null if it never did. */
    private static Long beganAt;
    /** The shields Maps' own card last showed, for the turn whose road they name; null for none. */
    private static RoadShields shields;

    private MapsGuidance() { }

    /** @return the next turn, or null while Maps guides nowhere */
    static NavigationCard current() { return current; }

    /** @return whether Maps guides now or stopped within the last {@code ms} */
    static boolean guidedWithin(long ms) {
        return current != null || endedAt != null && SystemClock.uptimeMillis() - endedAt <= ms;
    }

    /** @return when the guidance that runs now, or ran last, began, in uptime ms; null if none ever did */
    static Long began() { return beganAt; }

    /** Maps' navigation state changed, as the Maps bridge module reports it; null says nothing. */
    static void reportedByMaps(Bundle report) {
        if (report == null) return;
        publish(NavigationCard.from(report));
    }

    /**
     * The Maps bridge module rendered the shields Maps' own card draws in the next turn's road
     * ({@link RoadShields}), or null once that card shows none. They join the turn whose road they
     * name, now or when it arrives.
     */
    static void shieldsReportedByMaps(RoadShields reported) {
        shields = reported;
        if (current != null && current.withShields(shields) != current) publish(current);
    }

    /** @return what Maps' speed box shows, or null if Maps reported nothing of it */
    static RoadSpeed speed() { return speed; }

    /** Maps' speed box changed, as the Maps bridge module reports it; null when Maps knows neither number. */
    static void speedReportedByMaps(RoadSpeed reported) {
        if (reported == null ? speed == null : reported.equals(speed)) return;
        speed = reported;
        for (SpeedListener listener : new ArrayList<>(speedListeners)) listener.changed(reported);
    }

    /** @return the row just below Maps' own turn card in its display, or 0 if it shows none */
    static int cardBottom() { return cardBottom; }

    /** Maps' own turn card moved or changed height, as the Maps bridge module reports it. */
    static void cardBottomReportedByMaps(int bottom) {
        bottom = Math.max(0, bottom);
        if (bottom == cardBottom) return;
        cardBottom = bottom;
        for (CardEdgeListener listener : new ArrayList<>(cardEdgeListeners)) listener.changed(bottom);
    }

    /** Maps' process is gone, and its guidance, card and speed box with it. */
    static void mapsGone() {
        if (current != null) publish(null);
        speedReportedByMaps(null);
        cardBottomReportedByMaps(0);
    }

    /** As in a new process: no guidance, and no word from Maps yet. */
    static void forget() {
        shields = null;
        speed = null;
        cardBottom = 0;
        current = null;
        endedAt = null;
        beganAt = null;
    }

    static void listen(Listener listener) { listeners.add(listener); }

    static void stop(Listener listener) { listeners.remove(listener); }

    static void listenSpeed(SpeedListener listener) { speedListeners.add(listener); }

    static void stopSpeed(SpeedListener listener) { speedListeners.remove(listener); }

    static void listenCardEdge(CardEdgeListener listener) { cardEdgeListeners.add(listener); }

    static void stopCardEdge(CardEdgeListener listener) { cardEdgeListeners.remove(listener); }

    private static void publish(NavigationCard card) {
        // Shields of guidance that ended are no turn's of the next.
        if (card == null && current != null) shields = null;
        if (card != null) card = card.withShields(shields);
        if (current != null && card == null) endedAt = SystemClock.uptimeMillis();
        if (current == null && card != null) beganAt = SystemClock.uptimeMillis();
        current = card;
        for (Listener listener : new ArrayList<>(listeners)) listener.changed(card);
    }
}
