package dev.augie.wend;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SquircleTest {
    @Test public void aSmoothCornerStartsFurtherOutThanItsRadiusAndItsPartsAddUp() {
        Squircle.Corner corner = new Squircle.Corner(28, Squircle.SMOOTHING, 100);
        assertEquals("(1 + 0.6) x 28", 44.8f, corner.extent, 1e-4f);
        // Along the edge, the curve's parts (two handles, the last offsets and the arc's leg) span the extent.
        assertEquals(corner.extent, corner.a + corner.b + corner.c + corner.d + corner.arc, 1e-3f);
        assertEquals("The circle keeps 36 of its 90 degrees", 36f, corner.sweep, 1e-4f);
    }

    @Test public void withoutRoomTheSmoothingGivesWayAndACapsuleStaysRound() {
        // A 48 dp tall capsule: radius 24 leaves no room to smooth, so its ends are half circles.
        Squircle.Corner capsule = new Squircle.Corner(24, Squircle.SMOOTHING, 24);
        assertEquals(24f, capsule.extent, 1e-4f);
        assertEquals(90f, capsule.sweep, 1e-4f);
        assertEquals(0f, capsule.d, 1e-4f);
    }

    @Test public void concentricCornersDifferByThePadding() {
        assertEquals(Ui.CARD_RADIUS_DP - Ui.SPACE_DP, Ui.INNER_RADIUS_DP);
        assertTrue(Ui.INNER_RADIUS_DP > 0);
    }
}
