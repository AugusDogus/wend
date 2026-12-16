package dev.augie.wend.mapsbridge;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.ContentProviderClient;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Bundle;
import android.os.FileObserver;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.RemoteException;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/**
 * Runs inside Google Maps. Maps saves the directions it navigates by in its own files, which no
 * other app can read, within seconds of a trip starting. This reads their destination and
 *
 * <ul>
 * <li>tells Wend each time they change, and once as Maps starts: a call of {@code trip} on Wend's
 *     provider {@code content://dev.augie.wend.mapstrips}, with the destination as its argument
 *     and {@link #STOPS}, {@link #LATITUDE}, {@link #LONGITUDE} and {@link #SAVED_AT} as extras;
 * <li>answers the broadcast {@link #ASK} from any sender that may manage activity stacks (Wend, or
 *     {@code adb shell}): it tells Wend again, and an ordered broadcast gets result code 1, the
 *     destination as result data, and the same extras.
 * </ul>
 *
 * It also carries {@link GuidanceState}'s, {@link MapsSpeed}'s, {@link TurnCardEdge}'s, {@link ShieldReporter}'s and {@link TripStops}'s reports to Wend, off Maps' own threads.
 */
final class TripReporter {
    static final String ASK = "dev.augie.wend.mapsbridge.TRIP";
    static final String LATITUDE = "latitude", LONGITUDE = "longitude", SAVED_AT = "savedAt";
    /** The stops still ahead, in order, each named as the destination is. */
    static final String STOPS = "stops";
    private static final Uri WEND = Uri.parse("content://dev.augie.wend.mapstrips");
    private static final String ASKERS = "android.permission.MANAGE_ACTIVITY_STACKS";
    /** Maps writes both as a trip starts; the second again whenever its route or stops change. */
    private static final String[] FILES = {"saved_directions.data.cs", "directions_as_changed_in_navigation.data.cs"};
    /** Maps writes the two files together: one report for both. */
    private static final int SETTLE_MS = 300;
    /** Kept so the observer is not collected. */
    private static TripReporter started;

    private final Context maps;
    private final File directory;
    private final Handler worker;
    private final Handler main = new Handler(android.os.Looper.getMainLooper());
    private final FileObserver observer;
    /** Touched on the worker thread only. */
    private boolean failureLogged;
    private final Runnable report = this::report;
    private volatile GuidanceState guidance;
    private volatile MapsSpeed speed;
    private ShieldReporter shields;
    private TurnCardEdge card;

    private TripReporter(Context maps) {
        this.maps = maps;
        directory = maps.getFilesDir();
        HandlerThread thread = new HandlerThread("wend-maps-bridge");
        thread.start();
        worker = new Handler(thread.getLooper());
        observer = new FileObserver(directory, FileObserver.CLOSE_WRITE | FileObserver.MOVED_TO) {
            @Override public void onEvent(int event, String path) {
                for (String name : FILES) {
                    if (!name.equals(path)) continue;
                    worker.removeCallbacks(report);
                    worker.postDelayed(report, SETTLE_MS);
                }
            }
        };
    }

    /**
     * @param navigation Maps' navigation, for {@link TripStops}, or null if it was not found
     * @param why what went wrong finding it, when {@code navigation} is null
     */
    static synchronized void start(Application maps, MapsNavigation navigation, String why) {
        if (started != null) return;
        TripReporter reporter = new TripReporter(maps);
        maps.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) { reporter.answer(this); }
        }, new IntentFilter(ASK), ASKERS, reporter.worker);
        reporter.observer.startWatching();
        reporter.shields = ShieldReporter.install(reporter);
        try { WendGlass.install(maps); }
        catch (RuntimeException error) { Log.w(MapsBridge.TAG, "Could not listen for Wend's glass over Maps' card; it shows the map unfrosted", error); }
        try { WindowMotion.install(maps); }
        catch (RuntimeException error) { Log.w(MapsBridge.TAG, "Maps' glass will not follow its window as Wend resizes it", error); }
        try { WendRow.install(maps, reporter); }
        catch (RuntimeException error) { Log.w(MapsBridge.TAG, "Could not listen for Wend's row; Wend draws its own over Maps' card", error); }
        try { PanelStyle.install(maps); }
        catch (RuntimeException | LinkageError error) {
            Log.w(MapsBridge.TAG, "Maps' panel was not fitted to Wend's card; Maps keeps its own layout", error);
        }
        try { SponsoredResults.install(maps); }
        catch (RuntimeException error) { Log.w(MapsBridge.TAG, "Maps' sponsored search results will show", error); }
        try { ListStart.install(maps); }
        catch (RuntimeException | LinkageError error) { Log.w(MapsBridge.TAG, "Maps' search results get no Start", error); }
        try { reporter.card = TurnCardEdge.install(reporter, maps.getClassLoader()); }
        catch (RuntimeException | LinkageError error) {
            Log.w(MapsBridge.TAG, "Maps' turn card was not found in this Maps; Wend keeps floating Maps' usual crop", error);
        }
        // A first search of a Maps build takes seconds; Maps guides on meanwhile, unreported.
        reporter.worker.post(() -> {
            try { reporter.guidance = GuidanceState.install(reporter, maps, maps.getApplicationInfo().sourceDir); }
            catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                Log.w(MapsBridge.TAG, "Maps' navigation state was not found in this Maps; Wend hears no guidance from it", error);
            }
            try { reporter.speed = MapsSpeed.install(reporter, maps, maps.getApplicationInfo().sourceDir); }
            catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                Log.w(MapsBridge.TAG, "Maps' speed box was not found in this Maps; Wend shows no speed limit", error);
            }
            try { MapsNight.install(maps, maps.getApplicationInfo().sourceDir); }
            catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                Log.w(MapsBridge.TAG, "Maps' night colors could not be held in Wend's card; Maps switches to day colors in daylight", error);
            }
        });
        TripStops.install(maps, reporter, navigation, why);
        if (navigation != null) navigation.stopped = reporter::guidanceEnded;
        reporter.worker.post(reporter.report);
        started = reporter;
        Log.i(MapsBridge.TAG, "Reporting Maps' destination to Wend from " + reporter.directory);
    }

    /** The newer of Maps' saved directions that holds a trip, or null. */
    private Saved saved() {
        Saved newest = null;
        for (String name : FILES) {
            File file = new File(directory, name);
            long at = file.lastModified();
            if (at == 0 || newest != null && at <= newest.at) continue;
            try {
                Trip trip = TripFile.destination(Files.readAllBytes(file.toPath()));
                if (trip != null) newest = new Saved(trip, at);
            } catch (IOException | RuntimeException error) {
                Log.w(MapsBridge.TAG, "Could not read " + file + "; reporting Maps' other saved directions, if any", error);
            }
        }
        return newest;
    }

    private void report() {
        Saved saved = saved();
        if (saved == null) return;
        tellWend("trip", saved.trip.destination, saved.extras());
    }

    /** Calls {@code method} on Wend's provider from this reporter's thread, in the order asked. Maps survives Wend. */
    /** The reporter running in Maps' process, or null before it starts. */
    static synchronized TripReporter current() { return started; }

    void tellWend(String method, String argument, Bundle extras) {
        // Wend's row in Maps shows the trip Wend's would, from the same report.
        if ("guidance".equals(method) && extras != null) {
            Bundle copy = new Bundle(extras);
            main.post(() -> WendRow.guidanceReported(copy));
        }
        worker.post(() -> {
            // An unstable connection: Android kills an app that holds a stable one to a provider
            // whose process dies, which would take Maps down with every death of Wend.
            try (ContentProviderClient wend = maps.getContentResolver().acquireUnstableContentProviderClient(WEND)) {
                if (wend == null) throw new IllegalStateException("No provider " + WEND);
                wend.call(method, argument, extras);
                failureLogged = false;
            } catch (RemoteException | RuntimeException error) {
                // Wend is not installed, or is an older Wend without the provider.
                if (failureLogged) return;
                failureLogged = true;
                Log.w(MapsBridge.TAG, "Could not tell Wend Maps' " + method + "; Wend works as without this module."
                        + " Logged once until a report gets through", error);
            }
        });
    }

    /**
     * Calls {@code method} on Wend's provider from this reporter's thread and hands its answer,
     * which may be null, to {@code answer} there; nothing when Wend cannot be reached.
     */
    void askWend(String method, java.util.function.Consumer<Bundle> answer) {
        worker.post(() -> {
            try (ContentProviderClient wend = maps.getContentResolver().acquireUnstableContentProviderClient(WEND)) {
                if (wend == null) throw new IllegalStateException("No provider " + WEND);
                answer.accept(wend.call(method, null, null));
            } catch (RemoteException | RuntimeException error) {
                Log.w(MapsBridge.TAG, "Could not ask Wend for its " + method + "; Wend tells it again as it lays out", error);
            }
        });
    }

    /** Maps updated its guidance: its card's shields may have changed, or finished loading. */
    /** Maps stopped guiding; its navigation state, which says so otherwise, may not. */
    void guidanceEnded() {
        GuidanceState state = guidance;
        if (state != null) state.ended();
    }

    void guidanceUpdated() {
        if (shields != null) shields.soon();
    }

    private void answer(BroadcastReceiver asked) {
        Saved saved = saved();
        if (saved != null) tellWend("trip", saved.trip.destination, saved.extras());
        if (guidance != null) guidance.again();
        if (speed != null) speed.again();
        if (shields != null) shields.again();
        if (card != null) card.again();
        if (!asked.isOrderedBroadcast()) return;
        if (saved == null) { asked.setResultCode(0); return; }
        asked.setResult(1, saved.trip.destination, saved.extras());
    }

    private static final class Saved {
        final Trip trip;
        /** When Maps wrote it, in wall-clock ms. */
        final long at;

        Saved(Trip trip, long at) { this.trip = trip; this.at = at; }

        Bundle extras() {
            Bundle extras = new Bundle();
            if (!Double.isNaN(trip.latitude)) {
                extras.putDouble(LATITUDE, trip.latitude);
                extras.putDouble(LONGITUDE, trip.longitude);
            }
            extras.putStringArray(STOPS, trip.stops.toArray(new String[0]));
            extras.putLong(SAVED_AT, at);
            return extras;
        }
    }
}
