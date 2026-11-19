package dev.augie.wend;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class DockLayoutTest {
    @Test public void thePx6ScreenFitsTenPins() {
        // 853 dp wide: the margins, the bar's padding, the clock, Apps and Settings leave room for ten 56 dp slots.
        assertEquals(10, DockLayout.pinCapacity(853));
    }

    @Test public void capacityCountsWholeSlotsOnly() {
        int fixed = 2 * Ui.MARGIN_DP + 2 * DockLayout.PADDING_DP + DockLayout.CLOCK_DP + 2 * DockLayout.SLOT_DP;
        assertEquals(0, DockLayout.pinCapacity(fixed + DockLayout.SLOT_DP - 1));
        assertEquals(1, DockLayout.pinCapacity(fixed + DockLayout.SLOT_DP));
        assertEquals(3, DockLayout.pinCapacity(fixed + 3 * DockLayout.SLOT_DP + DockLayout.SLOT_DP - 1));
    }

    @Test public void aScreenTooNarrowForTheFixedButtonsHasNoPins() {
        assertEquals(0, DockLayout.pinCapacity(200));
        assertEquals(0, DockLayout.pinCapacity(0));
    }
}
