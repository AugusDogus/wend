package dev.augie.wend;

import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Bundle;

/**
 * The posted speed limit and the car's speed, as Google Maps' own speed box shows them beside its
 * map, in Maps' units, as the Maps bridge module reports them. A floating Maps window crops that
 * box out (see {@link FloatingMapCrop}), so Wend draws its own in the window's top left: the
 * limit as a sign, the speed under it, in black and white whatever the speed.
 */
final class RoadSpeed {
    /** What Maps does not know. */
    static final int UNKNOWN = -1;
    /** The badge's measures in a window this wide (Maps' floating window at 240 dpi), scaled with the window. */
    private static final float WINDOW = 290, MARGIN = 8, WIDTH = 40, SIGN = 48, SPEED = 32;

    final int limit, speed;
    final boolean kmh;

    private RoadSpeed(int limit, int speed, boolean kmh) {
        this.limit = limit;
        this.speed = speed;
        this.kmh = kmh;
    }

    /**
     * @param report {@code limit} and {@code speed}, -1 where Maps knows none, and {@code kmh}
     * @return what Maps shows, or null if it knows neither
     */
    static RoadSpeed from(Bundle report) {
        if (report == null) return null;
        int limit = Math.max(UNKNOWN, report.getInt("limit", UNKNOWN)), speed = Math.max(UNKNOWN, report.getInt("speed", UNKNOWN));
        if (limit == UNKNOWN && speed == UNKNOWN) return null;
        return new RoadSpeed(limit, speed, report.getBoolean("kmh"));
    }

    boolean hasLimit() { return limit != UNKNOWN; }

    boolean hasSpeed() { return speed != UNKNOWN; }

    String units() { return kmh ? "km/h" : "mph"; }

    /**
     * Where the badge goes in a floating window at {@code window}: the sign, then the speed under
     * it, in the window's top left. What Maps does not know is set empty and takes no room.
     */
    void badge(Rect window, RectF sign, RectF speed) {
        float scale = window.width() / WINDOW, left = window.left + MARGIN * scale, top = window.top + MARGIN * scale;
        float right = left + WIDTH * scale;
        sign.setEmpty();
        speed.setEmpty();
        if (hasLimit()) {
            sign.set(left, top, right, top + SIGN * scale);
            top = sign.bottom;
        }
        if (hasSpeed()) speed.set(left, top, right, top + SPEED * scale);
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof RoadSpeed)) return false;
        RoadSpeed that = (RoadSpeed) other;
        return limit == that.limit && speed == that.speed && kmh == that.kmh;
    }

    @Override public int hashCode() { return (limit * 31 + speed) * 2 + (kmh ? 1 : 0); }
}
