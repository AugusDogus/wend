package dev.augie.wend;

import android.graphics.Path;

/**
 * SVG path data ({@code d}) as an Android {@link Path}: every command, absolute and relative,
 * arcs drawn as cubic curves, numbers run together as SVG allows. Data that stops making sense
 * ends the path there, keeping what came before.
 */
final class SvgPath {
    private final String data;
    private int at;

    private SvgPath(String data) { this.data = data; }

    static Path parse(String data) {
        Path path = new Path();
        try { new SvgPath(data).into(path); }
        catch (NumberFormatException | IndexOutOfBoundsException unreadable) { /* the path so far */ }
        return path;
    }

    private void into(Path path) {
        float x = 0, y = 0, startX = 0, startY = 0, controlX = 0, controlY = 0;
        char command = 0, last = 0;
        while (true) {
            skipSpace();
            if (at >= data.length()) return;
            char next = data.charAt(at);
            if (Character.isLetter(next) && next != 'e' && next != 'E') {
                command = next;
                at++;
            } else if (command == 0) {
                throw new NumberFormatException("SVG path data starts with a number");
            } else if (command == 'M') command = 'L';
            else if (command == 'm') command = 'l';
            boolean relative = Character.isLowerCase(command);
            float ox = relative ? x : 0, oy = relative ? y : 0;
            switch (Character.toUpperCase(command)) {
                case 'M':
                    x = ox + number();
                    y = oy + number();
                    path.moveTo(x, y);
                    startX = x;
                    startY = y;
                    break;
                case 'L':
                    x = ox + number();
                    y = oy + number();
                    path.lineTo(x, y);
                    break;
                case 'H':
                    x = ox + number();
                    path.lineTo(x, y);
                    break;
                case 'V':
                    y = oy + number();
                    path.lineTo(x, y);
                    break;
                case 'C': {
                    float x1 = ox + number(), y1 = oy + number();
                    controlX = ox + number();
                    controlY = oy + number();
                    x = ox + number();
                    y = oy + number();
                    path.cubicTo(x1, y1, controlX, controlY, x, y);
                    break;
                }
                case 'S': {
                    boolean smooth = "CcSs".indexOf(last) >= 0;
                    float x1 = smooth ? 2 * x - controlX : x, y1 = smooth ? 2 * y - controlY : y;
                    controlX = ox + number();
                    controlY = oy + number();
                    x = ox + number();
                    y = oy + number();
                    path.cubicTo(x1, y1, controlX, controlY, x, y);
                    break;
                }
                case 'Q':
                    controlX = ox + number();
                    controlY = oy + number();
                    x = ox + number();
                    y = oy + number();
                    path.quadTo(controlX, controlY, x, y);
                    break;
                case 'T': {
                    boolean smooth = "QqTt".indexOf(last) >= 0;
                    controlX = smooth ? 2 * x - controlX : x;
                    controlY = smooth ? 2 * y - controlY : y;
                    x = ox + number();
                    y = oy + number();
                    path.quadTo(controlX, controlY, x, y);
                    break;
                }
                case 'A': {
                    float rx = Math.abs(number()), ry = Math.abs(number()), rotation = number();
                    boolean large = flag(), sweep = flag();
                    float toX = ox + number(), toY = oy + number();
                    arc(path, x, y, toX, toY, rx, ry, rotation, large, sweep);
                    x = toX;
                    y = toY;
                    break;
                }
                case 'Z':
                    path.close();
                    x = startX;
                    y = startY;
                    break;
                default:
                    throw new NumberFormatException("Unknown SVG path command " + command);
            }
            last = command;
        }
    }

    private void skipSpace() {
        while (at < data.length() && (Character.isWhitespace(data.charAt(at)) || data.charAt(at) == ',')) at++;
    }

    /** An arc's flag, which SVG lets run into the next number ("A1 1 0 1120 0"). */
    private boolean flag() {
        skipSpace();
        char c = data.charAt(at++);
        if (c != '0' && c != '1') throw new NumberFormatException("SVG arc flag is " + c);
        return c == '1';
    }

    private float number() {
        skipSpace();
        int start = at;
        if (at < data.length() && (data.charAt(at) == '-' || data.charAt(at) == '+')) at++;
        boolean dot = false, digits = false;
        while (at < data.length()) {
            char c = data.charAt(at);
            if (Character.isDigit(c)) digits = true;
            else if (c == '.' && !dot) dot = true;
            else break;
            at++;
        }
        if (at < data.length() && (data.charAt(at) == 'e' || data.charAt(at) == 'E') && digits) {
            at++;
            if (at < data.length() && (data.charAt(at) == '-' || data.charAt(at) == '+')) at++;
            while (at < data.length() && Character.isDigit(data.charAt(at))) at++;
        }
        return Float.parseFloat(data.substring(start, at));
    }

    /** SVG's endpoint arc as cubic curves, per the SVG spec's conversion to center form. */
    private static void arc(Path path, float x0, float y0, float x, float y, float rx, float ry, float degrees, boolean large, boolean sweep) {
        if (rx == 0 || ry == 0) {
            path.lineTo(x, y);
            return;
        }
        double phi = Math.toRadians(degrees), cos = Math.cos(phi), sin = Math.sin(phi);
        double dx = (x0 - x) / 2.0, dy = (y0 - y) / 2.0;
        double x1 = cos * dx + sin * dy, y1 = -sin * dx + cos * dy;
        double lambda = x1 * x1 / (rx * rx) + y1 * y1 / (ry * ry);
        if (lambda > 1) {
            rx *= Math.sqrt(lambda);
            ry *= Math.sqrt(lambda);
        }
        double num = rx * rx * ry * ry - rx * rx * y1 * y1 - ry * ry * x1 * x1;
        double den = rx * rx * y1 * y1 + ry * ry * x1 * x1;
        double coef = (large == sweep ? -1 : 1) * Math.sqrt(Math.max(0, num / den));
        double cx1 = coef * rx * y1 / ry, cy1 = -coef * ry * x1 / rx;
        double cx = cos * cx1 - sin * cy1 + (x0 + x) / 2.0, cy = sin * cx1 + cos * cy1 + (y0 + y) / 2.0;
        double start = Math.atan2((y1 - cy1) / ry, (x1 - cx1) / rx);
        double end = Math.atan2((-y1 - cy1) / ry, (-x1 - cx1) / rx);
        double sweepAngle = end - start;
        if (sweep && sweepAngle < 0) sweepAngle += 2 * Math.PI;
        if (!sweep && sweepAngle > 0) sweepAngle -= 2 * Math.PI;
        int segments = (int) Math.ceil(Math.abs(sweepAngle) / (Math.PI / 2));
        double step = sweepAngle / segments, k = 4.0 / 3.0 * Math.tan(step / 4);
        double a = start;
        for (int i = 0; i < segments; i++) {
            double b = a + step;
            double ca = Math.cos(a), sa = Math.sin(a), cb = Math.cos(b), sb = Math.sin(b);
            double p1x = ca - k * sa, p1y = sa + k * ca, p2x = cb + k * sb, p2y = sb - k * cb;
            path.cubicTo(
                    (float) (cx + rx * (cos * p1x) - ry * (sin * p1y)), (float) (cy + rx * (sin * p1x) + ry * (cos * p1y)),
                    (float) (cx + rx * (cos * p2x) - ry * (sin * p2y)), (float) (cy + rx * (sin * p2x) + ry * (cos * p2y)),
                    (float) (cx + rx * (cos * cb) - ry * (sin * sb)), (float) (cy + rx * (sin * cb) + ry * (cos * sb)));
            a = b;
        }
    }
}
