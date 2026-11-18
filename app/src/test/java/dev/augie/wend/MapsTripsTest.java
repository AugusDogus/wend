package dev.augie.wend;

import android.content.Intent;
import android.os.Bundle;
import android.net.Uri;
import android.os.Looper;
import android.os.SystemClock;
import java.time.Duration;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowBinder;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class MapsTripsTest {
    private static final String MAPS = "com.google.android.apps.maps";
    private static final String MOTEL = "Motel 6 Ukiah, CA - North, 1340 N State St, Ukiah, CA 95482";
    private static final int MAPS_UID = 10111, OTHER_UID = 10200;
    private final MapsTrips trips = Robolectric.buildContentProvider(MapsTrips.class).create("dev.augie.wend.mapstrips").get();

    @Before public void installMaps() {
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).setPackagesForUid(MAPS_UID, MAPS);
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).setPackagesForUid(OTHER_UID, "com.example.other");
    }

    @After public void forget() { MapsTrips.forget(); ShadowBinder.reset(); }

    /** The Maps bridge module, inside Maps, tells Wend where each trip goes as it starts. */
    @Test public void aTripMapsReportsBecomesTheLinkThatNavigatesThereAgain() {
        ShadowBinder.setCallingUid(MAPS_UID);
        trips.call("trip", MOTEL, null);
        Intent link = MapsTrips.navigation(SystemClock.uptimeMillis(), MAPS);
        assertNotNull(link);
        assertEquals(Intent.ACTION_VIEW, link.getAction());
        assertEquals(MAPS, link.getPackage());
        assertEquals("google.navigation", link.getData().getScheme());
        assertEquals("q=" + MOTEL, Uri.decode(link.getData().getEncodedSchemeSpecificPart()));
    }

    /**
     * Maps' "navigate" link takes no stops (it went straight to the motel past a Chevron it was
     * given). Its directions link does, and opens the route with Start, which Wend presses.
     */
    @Test public void aTripWithStopsAheadReopensAsDirectionsThroughThem() {
        ShadowBinder.setCallingUid(MAPS_UID);
        Bundle extras = new Bundle();
        extras.putStringArray("stops", new String[]{"Chevron, 50 W Lake Mendocino Dr, Ukiah, CA 95482", "39.200000,-123.200000"});
        trips.call("trip", MOTEL, extras);
        Uri link = MapsTrips.navigation(SystemClock.uptimeMillis(), MAPS).getData();
        assertEquals("https://www.google.com/maps/dir/", link.buildUpon().clearQuery().build().toString());
        assertEquals("1", link.getQueryParameter("api"));
        assertEquals(MOTEL, link.getQueryParameter("destination"));
        assertEquals("Chevron, 50 W Lake Mendocino Dr, Ukiah, CA 95482|39.200000,-123.200000", link.getQueryParameter("waypoints"));
        assertEquals("driving", link.getQueryParameter("travelmode"));
        assertNull("\"navigate\" would drop the stops", link.getQueryParameter("dir_action"));
    }

    @Test public void onlyMapsMayReportATrip() {
        ShadowBinder.setCallingUid(OTHER_UID);
        assertThrows(SecurityException.class, () -> trips.call("trip", "Somewhere else", null));
        assertNull(MapsTrips.navigation(SystemClock.uptimeMillis(), MAPS));
    }

    /**
     * Maps also saves directions the driver only looked at. A trip counts for the guidance that
     * died only if Maps reported it while that guidance ran, or within the 30 s before it began.
     */
    @Test public void aTripReportedBeforeThisGuidanceIsNotItsTrip() {
        ShadowBinder.setCallingUid(MAPS_UID);
        trips.call("trip", MOTEL, null);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(20));
        assertNotNull("Guidance began 20 s after the report", MapsTrips.navigation(SystemClock.uptimeMillis(), MAPS));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(20));
        assertNull("Guidance began 40 s after the report", MapsTrips.navigation(SystemClock.uptimeMillis(), MAPS));
        assertNull("Guidance never began", MapsTrips.navigation(null, MAPS));
    }

    /** The module also hands over Maps' navigation state, as Maps' own guidance holds it. */
    @Test public void guidanceMapsReportsReachesTheTurnCard() {
        Bundle extras = GuidanceReports.guiding("0.4 mi", "US-101 S");
        ShadowBinder.setCallingUid(OTHER_UID);
        assertThrows(SecurityException.class, () -> trips.call("guidance", null, extras));
        ShadowBinder.setCallingUid(MAPS_UID);
        trips.call("guidance", null, extras);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("US-101 S", MapsGuidance.current().road.toString());
        trips.call("guidance", null, GuidanceReports.off());
        shadowOf(Looper.getMainLooper()).idle();
        assertNull(MapsGuidance.current());
        MapsGuidance.forget();
    }

    @Test public void shieldsMapsReportsReachTheTurnCard() {
        Bundle guidance = GuidanceReports.guiding("0 ft", "CA-20 W");
        Bundle shields = RoadShieldsTest.reported("CA-20 W WEST", new int[]{0}, new int[]{7}, RoadShieldsTest.shield());
        ShadowBinder.setCallingUid(OTHER_UID);
        assertThrows(SecurityException.class, () -> trips.call("shields", null, shields));
        ShadowBinder.setCallingUid(MAPS_UID);
        trips.call("guidance", null, guidance);
        trips.call("shields", null, shields);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("CA-20 W WEST", MapsGuidance.current().shields.text);
        trips.call("shields", null, new Bundle());
        shadowOf(Looper.getMainLooper()).idle();
        assertNull("Maps' card shows no shield any more", MapsGuidance.current().shields);
        MapsGuidance.forget();
    }

    @Test public void mapsSpeedBoxReachesWend() {
        ShadowBinder.setCallingUid(OTHER_UID);
        assertThrows(SecurityException.class, () -> trips.call("speed", null, RoadSpeedTest.reported(65, 58, false)));
        ShadowBinder.setCallingUid(MAPS_UID);
        trips.call("speed", null, RoadSpeedTest.reported(65, 58, false));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(58, MapsGuidance.speed().speed);
        trips.call("speed", null, RoadSpeedTest.reported(-1, -1, false));
        shadowOf(Looper.getMainLooper()).idle();
        assertNull("Maps knows neither now", MapsGuidance.speed());
        MapsGuidance.forget();
    }

    @Test public void whereMapsCardEndsReachesWend() {
        Bundle card = new Bundle();
        card.putInt("bottom", 273);
        ShadowBinder.setCallingUid(OTHER_UID);
        assertThrows(SecurityException.class, () -> trips.call("card", null, card));
        ShadowBinder.setCallingUid(MAPS_UID);
        trips.call("card", null, card);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(273, MapsGuidance.cardBottom());
        trips.call("card", null, new Bundle());
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("No card shows", 0, MapsGuidance.cardBottom());
        MapsGuidance.forget();
    }

    @Test public void nothingReportedIsNoTrip() {
        assertNull(MapsTrips.navigation(SystemClock.uptimeMillis(), MAPS));
        ShadowBinder.setCallingUid(MAPS_UID);
        trips.call("trip", " ", null);
        trips.call("something else", MOTEL, null);
        assertNull(MapsTrips.navigation(SystemClock.uptimeMillis(), MAPS));
    }
}
