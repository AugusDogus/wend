package dev.augie.wend;

/**
 * The dock bar's measures, in dp. The bar runs along the bottom of the screen inside its margins,
 * {@link Ui#SPACE_DP} padding all round: 48 dp icons with as much between them, centered between
 * two ends as wide as each other: the clock and date on the left, Settings on the right.
 */
final class DockLayout {
    static final int BUTTON_DP = 48;
    static final int GAP_DP = Ui.SPACE_DP;
    static final int SLOT_DP = BUTTON_DP + GAP_DP;
    static final int BAR_DP = BUTTON_DP + 2 * Ui.SPACE_DP;
    /** Each end: wide enough for the clock and date, so the pins between them are centered. */
    static final int SIDE_DP = 112;
    /** The clock's block (time centered over date), and its date's baseline below the time's. */
    static final int CLOCK_DP = 80, DATE_BASELINE_DP = 18;

    private DockLayout() { }

    /** How many pinned apps fit between the bar's ends on a screen this wide, a gap clear of each. */
    static int pinCapacity(int screenWidthDp) {
        int room = screenWidthDp - 2 * Ui.MARGIN_DP - 2 * Ui.SPACE_DP - 2 * SIDE_DP - 2 * GAP_DP;
        return Math.max(0, (room + GAP_DP) / SLOT_DP);
    }
}
