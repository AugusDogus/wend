package dev.augie.wend;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import java.util.Arrays;

/**
 * Where Google Maps is navigating to, as Maps itself reports it through the optional Maps bridge
 * module (an LSPosed module that runs inside Maps; see {@code maps-bridge/README.md}), with Maps'
 * guidance. Maps restores no route for a trip that is nearly over, so without this Wend cannot
 * resume such a trip after Maps' process dies.
 *
 * <p>The module calls {@code trip} on this provider with the destination as the argument and the
 * stops still ahead as the extra {@code stops}, as a trip starts and whenever Maps saves its
 * directions again, and {@code guidance} with Maps' navigation state each time it changes
 * ({@link MapsGuidance#reportedByMaps}), and {@code shields} with the route shields Maps' own card draws in the next turn's road
 * ({@link RoadShields}; none once it shows none), and {@code stop} with whether Maps added the stop
 * an agent asked for ({@link AgentTools}).
 * Only Maps may call it. Both stay in memory. Without the module nothing is ever reported, and
 * Wend hears no guidance.
 */
public final class MapsTrips extends ContentProvider {
    /**
     * Maps saves the directions of a trip up to 3 s after it starts guiding, and also directions
     * the driver only looked at: a report counts for a guidance from this long before it began.
     */
    private static final long BEFORE_GUIDANCE_MS = 30_000;
    private static volatile Trip last;
    private final Handler main = new Handler(Looper.getMainLooper());

    static final class Trip {
        final String destination;
        /** The stops still ahead on the way there, in order. */
        final String[] stops;
        /** When Maps reported it, in uptime ms. */
        final long reportedAt;

        Trip(String destination, String[] stops, long reportedAt) {
            this.destination = destination;
            this.stops = stops;
            this.reportedAt = reportedAt;
        }
    }

    /**
     * @param guidanceBegan when the guidance to resume began, in uptime ms, or null if none did
     * @return the link that takes {@code mapsPackage} to that guidance's destination, or null if
     *     Maps did not report one for it. Without stops ahead it is Maps' navigation link, and a
     *     Maps opened by it guides at once. That link takes no stops, so with stops ahead it is
     *     Maps' directions link through them, which opens the route with Start ({@link GuidanceResume}).
     */
    static Intent navigation(Long guidanceBegan, String mapsPackage) {
        Trip trip = of(guidanceBegan);
        if (trip == null) return null;
        Uri link = trip.stops.length == 0 ? Uri.parse("google.navigation:q=" + Uri.encode(trip.destination))
                : Uri.parse("https://www.google.com/maps/dir/").buildUpon().appendQueryParameter("api", "1")
                        .appendQueryParameter("destination", trip.destination)
                        .appendQueryParameter("waypoints", TextUtils.join("|", trip.stops))
                        .appendQueryParameter("travelmode", "driving").build();
        return new Intent(Intent.ACTION_VIEW, link).setPackage(mapsPackage).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /**
     * @param guidanceBegan when the guidance began, in uptime ms, or null if none did
     * @return where that guidance goes, as Maps reported it, or null if it reported nothing for it
     */
    static Trip of(Long guidanceBegan) {
        Trip trip = last;
        if (trip == null || guidanceBegan == null || trip.reportedAt < guidanceBegan - BEFORE_GUIDANCE_MS) return null;
        return trip;
    }

    /** Maps reported where it is going, with no stops ahead. */
    static void reported(String destination) { reported(destination, new String[0]); }

    /** Maps reported where it is going and by which stops; nothing usable forgets nothing. */
    static void reported(String destination, String[] stops) {
        if (!TextUtils.isEmpty(destination) && !destination.trim().isEmpty()) {
            last = new Trip(destination, stops, SystemClock.uptimeMillis());
        }
    }

    static void forget() { last = null; }

    /**
     * Asks a running Maps to report again: a Wend that has just started has heard nothing yet, and
     * Maps posts no new guidance while the car stands still. Without the module nothing answers.
     */
    static void ask(Context context) {
        context.sendBroadcast(new Intent("dev.augie.wend.mapsbridge.TRIP").setPackage(EmbeddedMaps.PACKAGE));
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        boolean trip = "trip".equals(method), guidance = "guidance".equals(method), shields = "shields".equals(method),
                stop = "stop".equals(method), speed = "speed".equals(method), card = "card".equals(method),
                sheet = "sheet".equals(method), row = "row".equals(method), rowAsk = "rowAsk".equals(method),
                rowHidden = "rowHidden".equals(method), open = "open".equals(method), apps = "apps".equals(method);
        if (!trip && !guidance && !shields && !stop && !speed && !card && !sheet && !row && !rowAsk && !rowHidden && !open && !apps) return null;
        Context context = getContext();
        int caller = Binder.getCallingUid();
        String[] callers = context == null ? null : context.getPackageManager().getPackagesForUid(caller);
        if (callers == null || !Arrays.asList(callers).contains(EmbeddedMaps.PACKAGE)) {
            throw new SecurityException("Only " + EmbeddedMaps.PACKAGE + " may report its trip and guidance to Wend; uid " + caller
                    + " is " + Arrays.toString(callers));
        }
        if (trip) {
            String[] stops = extras == null ? null : extras.getStringArray("stops");
            reported(arg, stops == null ? new String[0] : stops);
        }
        else if (stop) AgentTools.stopReported(extras);
        // Hug's row, drawn in Maps by the module: whether it draws it, Wend's row for it as it
        // starts, that it hid it for a move to the screen, and a tap on a pin.
        else if (row) {
            boolean drawn = extras != null && extras.getBoolean("drawn");
            main.post(() -> MapsRow.reportedByMaps(context, drawn));
        }
        else if (rowAsk) return MapsRow.current();
        else if (rowHidden) main.post(MapsRow::hiddenByMaps);
        else if (open) {
            if (arg != null && DockPins.isPackageName(arg)) {
                main.post(() -> context.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                        .setClass(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(CarControls.OPEN_APP, arg)));
            }
        }
        else if (apps) {
            main.post(() -> context.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setClass(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(CarControls.SHOW_APPS, true)));
        }
        else if (sheet) {
            int top = extras == null ? -1 : extras.getInt("top", -1);
            main.post(() -> MapsGuidance.sheetReportedByMaps(top));
        }
        else if (card) {
            int bottom = extras == null ? 0 : extras.getInt("bottom");
            main.post(() -> MapsGuidance.cardBottomReportedByMaps(bottom));
        }
        else if (speed) {
            RoadSpeed reported = RoadSpeed.from(extras);
            main.post(() -> MapsGuidance.speedReportedByMaps(reported));
        }
        else if (shields) {
            RoadShields reported = RoadShields.from(extras);
            main.post(() -> MapsGuidance.shieldsReportedByMaps(reported));
        }
        else {
            // Maps' navigation state, as the module read it from Maps.
            main.post(() -> MapsGuidance.reportedByMaps(extras));
        }
        return null;
    }

    /**
     * Wend's process started, for its home screen or not (an agent's call, say): a Maps already
     * running has reported nothing to it yet, so it is asked as it is when the home screen opens.
     */
    @Override public boolean onCreate() {
        if (getContext() != null) ask(getContext());
        return true;
    }
    // Not a store of anything: only call() is answered.
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
