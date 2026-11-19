package dev.augie.wend;

/**
 * The dock bar's measures, in dp. The bar runs along the bottom of the screen inside its margins,
 * {@link Ui#SPACE_DP} padding all round: 48 dp icons with as much between them, and the clock and
 * date at the right end. The drawer's grab handle takes the middle, so the pins keep to the left half.
 */
final class DockLayout {
    static final int BUTTON_DP = 48;
    static final int GAP_DP = Ui.SPACE_DP;
    static final int SLOT_DP = BUTTON_DP + GAP_DP;
    static final int BAR_DP = BUTTON_DP + 2 * Ui.SPACE_DP;
    static final int CLOCK_DP = 96, HANDLE_DP = 48;

    private DockLayout() { }

    /** How many pinned apps fit in the left half of a bar along a screen this wide, clear of the handle. */
    static int pinCapacity(int screenWidthDp) {
        int inner = screenWidthDp - 2 * Ui.MARGIN_DP - 2 * Ui.SPACE_DP;
        int room = inner / 2 - HANDLE_DP / 2 - GAP_DP;
        return Math.max(0, (room + GAP_DP) / SLOT_DP);
    }
}
