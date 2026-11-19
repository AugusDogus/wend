package dev.augie.wend;

/**
 * The dock bar's horizontal budget, in dp. The bar runs along the bottom of the screen, inside
 * the screen's margins: from left to right the pinned apps and the fixed Apps button, a flexible
 * gap, then the fixed Settings button and the clock and date.
 */
final class DockLayout {
    static final int BAR_DP = 64;
    static final int BUTTON_DP = 48;
    /** Space before each button. */
    static final int GAP_DP = 8;
    static final int SLOT_DP = BUTTON_DP + GAP_DP;
    /** The bar's own padding at each end, and the clock and date at its right end. */
    static final int PADDING_DP = 8, CLOCK_DP = 96;

    private DockLayout() { }

    /** How many pinned apps fit in a bar along a screen this wide beside the Apps and Settings buttons. */
    static int pinCapacity(int screenWidthDp) {
        int free = screenWidthDp - 2 * Ui.MARGIN_DP - 2 * PADDING_DP - CLOCK_DP - 2 * SLOT_DP;
        return Math.max(0, free / SLOT_DP);
    }
}
