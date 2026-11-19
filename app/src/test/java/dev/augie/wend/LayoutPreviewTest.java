package dev.augie.wend;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class LayoutPreviewTest {
    // Screen dp: the cards' row runs inside the screen's margin on the 853.33 dp screen, with a gap between the cards.
    private static final float CONTENT_START = Ui.MARGIN_DP;
    private static final float CONTENT_WIDTH = 853.33f - 2 * Ui.MARGIN_DP;
    private static final float GAP = Ui.CARD_GAP_DP;

    @Test public void mapOnTheLeftSitsAtTheRowsStart() {
        assertEquals(CONTENT_START, LayoutPreview.mapStart(0, 0.7f), 0.01f);
    }

    @Test public void mapOnTheRightEndsAtTheScreensMargin() {
        float width = LayoutPreview.mapWidth(0.6f);
        assertEquals(853.33f - Ui.MARGIN_DP, LayoutPreview.mapStart(1, 0.6f) + width, 0.01f);
    }

    @Test public void widthsAreTheirShareOfTheRowLessTheGap() {
        assertEquals((CONTENT_WIDTH - GAP) * 0.6f, LayoutPreview.mapWidth(0.6f), 0.01f);
        assertEquals((CONTENT_WIDTH - GAP) * 0.7f, LayoutPreview.mapWidth(0.7f), 0.01f);
    }

    @Test public void halfwayThroughASideChangeTheMapIsCenteredInTheRow() {
        float start = LayoutPreview.mapStart(0.5f, 0.7f);
        float end = start + LayoutPreview.mapWidth(0.7f);
        assertEquals(start - CONTENT_START, CONTENT_START + CONTENT_WIDTH - end, 0.01f);
    }
}
