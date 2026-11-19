package dev.augie.wend;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class DockLayoutTest {
    @Test public void thePx6ScreenFitsNinePinsBetweenTheBarsEnds() {
        // 853 dp: inside the margins and padding the bar has 805 dp; two 112 dp ends and a 12 dp gap
        // beside each leave 557, room for nine 48 dp icons with 12 dp between them.
        assertEquals(9, DockLayout.pinCapacity(853));
    }

    @Test public void theBarIsAnIconTallPlusItsPaddingAboveAndBelow() {
        assertEquals(DockLayout.BUTTON_DP + 2 * Ui.SPACE_DP, DockLayout.BAR_DP);
        assertEquals("The same gap between icons as around them", Ui.SPACE_DP, DockLayout.GAP_DP);
    }

    @Test public void narrowerScreensFitFewerAndTinyOnesNone() {
        assertEquals(5, DockLayout.pinCapacity(600));
        assertEquals(0, DockLayout.pinCapacity(300));
        assertEquals(0, DockLayout.pinCapacity(0));
    }
}
