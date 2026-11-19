package dev.augie.wend;

import android.graphics.Path;
import android.graphics.RectF;

/**
 * Continuous ("squircle") corners, as Apple draws them and Figma's corner smoothing reproduces
 * them: each corner eases from the straight edge into a shorter circular arc through two cubic
 * Béziers, so the curvature grows gradually instead of jumping as it does where a circular
 * corner meets its edges. With smoothing {@code s}, a corner of radius {@code r} starts
 * {@code (1 + s) r} from its corner point; the arc keeps {@code 90 (1 - s)} of the circle's
 * 90 degrees. Apple's icons use about 0.6.
 *
 * <p>The math is figma-squircle's (MIT, Phamfoo), from Figma's "Desperately seeking squircles".
 * When a side is too short for the full corner, the smoothing gives way first, as there: a
 * capsule's ends stay circular.
 */
final class Squircle {
    /** Apple's corner smoothing. */
    static final float SMOOTHING = .6f;

    private Squircle() { }

    /** One corner's measures. */
    static final class Corner {
        /** The circle's radius, and how far from the corner point the curve leaves each edge. */
        final float radius, extent;
        /** The Bézier handles' spans along the edge (a, b), the last handle's offsets (c, d), and the arc's chord legs. */
        final float a, b, c, d, arc;
        /** The arc's sweep in degrees. */
        final float sweep;

        Corner(float radius, float smoothing, float budget) {
            float r = Math.max(0, Math.min(radius, budget));
            float s = Math.max(0, smoothing);
            float p = (1 + s) * r;
            if (p > budget) {
                // Too little room: keep the radius and give up smoothing until it fits.
                p = budget;
                s = r == 0 ? 0 : Math.max(0, p / r - 1);
            }
            float measure = 90 * (1 - s);
            float arcLength = (float) (Math.sin(Math.toRadians(measure / 2)) * r * Math.sqrt(2));
            float alpha = (90 - measure) / 2;
            float p3ToP4 = (float) (r * Math.tan(Math.toRadians(alpha / 2)));
            float beta = 45 * s;
            float cc = (float) (p3ToP4 * Math.cos(Math.toRadians(beta)));
            float dd = (float) (cc * Math.tan(Math.toRadians(beta)));
            float bb = (p - arcLength - cc - dd) / 3;
            this.radius = r;
            this.extent = p;
            this.a = 2 * bb;
            this.b = bb;
            this.c = cc;
            this.d = dd;
            this.arc = arcLength;
            this.sweep = measure;
        }
    }

    /** @return {@code bounds} with every corner continuous at {@code radius} */
    static Path path(RectF bounds, float radius) { return path(bounds, radius, radius, radius, radius, new Path()); }

    /**
     * Writes into {@code out} the outline of {@code bounds} with continuous corners of these radii
     * (0 for a square corner), clockwise from the top edge.
     */
    static Path path(RectF bounds, float topLeft, float topRight, float bottomRight, float bottomLeft, Path out) {
        out.reset();
        float w = bounds.width(), h = bounds.height(), x = bounds.left, y = bounds.top;
        float budget = Math.min(w, h) / 2;
        Corner tl = new Corner(topLeft, SMOOTHING, budget), tr = new Corner(topRight, SMOOTHING, budget);
        Corner br = new Corner(bottomRight, SMOOTHING, budget), bl = new Corner(bottomLeft, SMOOTHING, budget);
        RectF oval = new RectF();
        out.moveTo(x + w - tr.extent, y);
        if (tr.radius > 0) {
            out.rCubicTo(tr.a, 0, tr.a + tr.b, 0, tr.a + tr.b + tr.c, tr.d);
            arc(out, oval, x + w - tr.radius, y + tr.radius, tr, 270);
            out.rCubicTo(tr.d, tr.c, tr.d, tr.b + tr.c, tr.d, tr.a + tr.b + tr.c);
        } else {
            out.lineTo(x + w, y);
        }
        out.lineTo(x + w, y + h - br.extent);
        if (br.radius > 0) {
            out.rCubicTo(0, br.a, 0, br.a + br.b, -br.d, br.a + br.b + br.c);
            arc(out, oval, x + w - br.radius, y + h - br.radius, br, 0);
            out.rCubicTo(-br.c, br.d, -(br.b + br.c), br.d, -(br.a + br.b + br.c), br.d);
        } else {
            out.lineTo(x + w, y + h);
        }
        out.lineTo(x + bl.extent, y + h);
        if (bl.radius > 0) {
            out.rCubicTo(-bl.a, 0, -(bl.a + bl.b), 0, -(bl.a + bl.b + bl.c), -bl.d);
            arc(out, oval, x + bl.radius, y + h - bl.radius, bl, 90);
            out.rCubicTo(-bl.d, -bl.c, -bl.d, -(bl.b + bl.c), -bl.d, -(bl.a + bl.b + bl.c));
        } else {
            out.lineTo(x, y + h);
        }
        out.lineTo(x, y + tl.extent);
        if (tl.radius > 0) {
            out.rCubicTo(0, -tl.a, 0, -(tl.a + tl.b), tl.d, -(tl.a + tl.b + tl.c));
            arc(out, oval, x + tl.radius, y + tl.radius, tl, 180);
            out.rCubicTo(tl.c, -tl.d, tl.b + tl.c, -tl.d, tl.a + tl.b + tl.c, -tl.d);
        } else {
            out.lineTo(x, y);
        }
        out.close();
        return out;
    }

    /**
     * The corner's circular part: the middle {@code sweep} degrees of the quarter circle centered
     * at ({@code cx}, {@code cy}) that starts at {@code quarter} degrees (Android's angles, clockwise).
     */
    private static void arc(Path out, RectF oval, float cx, float cy, Corner corner, float quarter) {
        oval.set(cx - corner.radius, cy - corner.radius, cx + corner.radius, cy + corner.radius);
        out.arcTo(oval, quarter + (90 - corner.sweep) / 2, corner.sweep, false);
    }
}
