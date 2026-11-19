package dev.augie.wend;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class DockLayoutTest {
    @Test public void thePx6ScreenFitsSixPinsInTheBarsLeftHalf() {
        // 853 dp wide: inside the margins and padding the bar has 805 dp; half of it, clear of the
        // 48 dp handle and a gap, leaves room for six 48 dp icons with 12 dp between them.
        assertEquals(6, DockLayout.pinCapacity(853));
    }

    @Test public void theBarIsAnIconTallPlusItsPaddingAboveAndBelow() {
        assertEquals(DockLayout.BUTTON_DP + 2 * Ui.SPACE_DP, DockLayout.BAR_DP);
        assertEquals("The same gap between icons as around them", Ui.SPACE_DP, DockLayout.GAP_DP);
    }

    @Test public void narrowerScreensFitFewerAndTinyOnesNone() {
        assertEquals(4, DockLayout.pinCapacity(600));
        assertEquals(0, DockLayout.pinCapacity(150));
        assertEquals(0, DockLayout.pinCapacity(0));
    }
}
