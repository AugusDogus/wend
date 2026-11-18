package dev.augie.wend;

import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Bundle;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class RoadSpeedTest {
    static Bundle reported(int limit, int speed, boolean kmh) {
        Bundle report = new Bundle();
        report.putInt("limit", limit);
        report.putInt("speed", speed);
        report.putBoolean("kmh", kmh);
        return report;
    }

    @Test public void mapsSpeedBoxAsReported() {
        RoadSpeed speed = RoadSpeed.from(reported(65, 58, false));
        assertEquals(65, speed.limit);
        assertEquals(58, speed.speed);
        assertEquals("mph", speed.units());
        assertEquals("km/h", RoadSpeed.from(reported(100, 90, true)).units());
    }

    @Test public void whatMapsDoesNotKnowIsLeftOut() {
        RoadSpeed noLimit = RoadSpeed.from(reported(-1, 58, false));
        assertFalse(noLimit.hasLimit());
        assertTrue(noLimit.hasSpeed());
        RoadSpeed standing = RoadSpeed.from(reported(65, -1, false));
        assertTrue(standing.hasLimit());
        assertFalse(standing.hasSpeed());
        assertNull("Maps knows neither", RoadSpeed.from(reported(-1, -1, false)));
        assertNull(RoadSpeed.from(new Bundle()));
        assertNull(RoadSpeed.from(null));
    }

    @Test public void theSignSitsAboveTheSpeedInTheWindowsTopLeftScaledWithIt() {
        RectF sign = new RectF(), speed = new RectF();
        RoadSpeed.from(reported(65, 58, false)).badge(new Rect(100, 50, 390, 412), sign, speed);
        assertEquals(new RectF(108, 58, 148, 106), sign);
        assertEquals(new RectF(108, 106, 148, 138), speed);
        RoadSpeed.from(reported(65, 58, false)).badge(new Rect(0, 0, 580, 724), sign, speed);
        assertEquals("Twice the window, twice the badge", new RectF(16, 16, 96, 112), sign);
    }

    @Test public void whatIsUnknownTakesNoRoom() {
        RectF sign = new RectF(), speed = new RectF();
        RoadSpeed.from(reported(-1, 58, false)).badge(new Rect(0, 0, 290, 362), sign, speed);
        assertTrue(sign.isEmpty());
        assertEquals(new RectF(8, 8, 48, 40), speed);
        RoadSpeed.from(reported(65, -1, false)).badge(new Rect(0, 0, 290, 362), sign, speed);
        assertEquals(new RectF(8, 8, 48, 56), sign);
        assertTrue(speed.isEmpty());
    }
}
