package dev.augie.wend.mapsbridge;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/**
 * PROTOTYPE: guidance laid out to leave Maps more map. Maps' own turn card and trip sheet are made
 * see-through (and their touches taken here); their live parts (the maneuver arrow, the lanes, the
 * buttons) are drawn here in new places, with their text, in Wend's glass. Two layouts:
 *
 * <ul>
 *   <li>{@link Mode#COMPACT}: one slim bar along the top (arrow, distance, street, lanes) and one
 *       along the bottom (close, time, distance and arrival, routes).
 *   <li>{@link Mode#COLUMN}: both stacked in a column at the card's left, the map running full
 *       height beside it, as in CarPlay and Maps' own fullscreen.
 * </ul>
 *
 * {@link Mode#TOP} while Wend's row, which shows the trip, lies over Maps' card ({@link
 * WendRow#overCard}), else Maps' own; the system property {@code debug.wend.maps.layout} chooses
 * another.
 */
final class GuidanceLayout extends View {
    /**
     * STOCK Maps' own; COMPACT a bar along the top and one along the bottom; COLUMN a sidebar;
     * TOP the top bar alone (Wend shows the trip); BARE nothing (Wend shows all guidance).
     */
    enum Mode { STOCK, COMPACT, COLUMN, TOP, BARE }

    static Mode mode() {
        String value;
        try {
            value = (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class, String.class)
                    .invoke(null, "debug.wend.maps.layout", "");
        } catch (ReflectiveOperationException | RuntimeException error) {
            return Mode.STOCK;
        }
        if ("compact".equals(value)) return Mode.COMPACT;
        if ("column".equals(value)) return Mode.COLUMN;
        if ("top".equals(value)) return Mode.TOP;
        if ("bare".equals(value)) return Mode.BARE;
        return value.isEmpty() && WendRow.overCard() ? Mode.TOP : Mode.STOCK;
    }

    /** Maps' views this draws from, found by {@link PanelStyle} each pass; any may be null. */
    static final class Parts {
        View turnCard, sheet, maneuver, lanes, close, routes;
        CharSequence cue, distance, time, trip;
        int timeColor = 0xFF81C995;
    }

    private final float density, space;
    private final PanelStyle.Glass top, bottom;
    private final TextPaint big = new TextPaint(Paint.ANTI_ALIAS_FLAG), body = new TextPaint(Paint.ANTI_ALIAS_FLAG),
            small = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF topRect = new RectF(), bottomRect = new RectF(), closeRect = new RectF(), routesRect = new RectF(), panel = new RectF();
    private final PanelStyle.Glass sidebar;
    private final Paint divider = new Paint();
    private Mode mode = Mode.STOCK;
    private Parts parts = new Parts();
    /** Where Maps' hidden turn card and sheet are, whose touches are taken here. */
    private final RectF hiddenCard = new RectF(), hiddenSheet = new RectF();

    GuidanceLayout(Context context, float density) {
        super(context);
        this.density = density;
        space = 12 * density;
        top = new PanelStyle.Glass(16 * density, 16 * density, density);
        bottom = new PanelStyle.Glass(16 * density, 16 * density, density);
        top.setCallback(this);
        bottom.setCallback(this);
        sidebar = new PanelStyle.Glass(0, 0, density);
        sidebar.setCallback(this);
        divider.setColor(0x17FFFFFF);
        float sp = context.getResources().getDisplayMetrics().scaledDensity;
        big.setColor(0xFFFFFFFF);
        big.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        big.setTextSize(24 * sp);
        body.setColor(0xFFFFFFFF);
        body.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        body.setTextSize(20 * sp);
        small.setColor(0xB3FFFFFF);
        small.setTextSize(15 * sp);
    }

    Mode current() { return mode; }

    /** The top of what this draws along the card's bottom, in this view, or NaN. */
    float bottomTop() { return mode == Mode.STOCK ? Float.NaN : bottomRect.top; }

    /** The bottom of what this draws along the card's top (for the compass), or NaN. */
    float topBottom() { return mode == Mode.COMPACT || mode == Mode.TOP ? topRect.bottom : Float.NaN; }

    /** The right edge of the column, or NaN outside {@link Mode#COLUMN}. */
    float columnRight() { return mode == Mode.COLUMN ? panel.right : Float.NaN; }

    void update(Mode now, Parts found) {
        mode = now;
        parts = found;
        if (now == Mode.STOCK) {
            invalidate();
            return;
        }
        int w = getWidth(), h = getHeight();
        bounds(parts.turnCard, hiddenCard);
        bounds(parts.sheet, hiddenSheet);
        float bar = 56 * density;
        topRect.setEmpty();
        bottomRect.setEmpty();
        panel.setEmpty();
        if (now == Mode.COMPACT || now == Mode.TOP) {
            topRect.set(space, space, w - space, space + bar);
            if (now == Mode.COMPACT) bottomRect.set(space, h - space - bar, w - space, h - space);
        } else if (now == Mode.COLUMN) {
            // A sidebar the card's full height, flush with its left edge: the turn at its top, the trip at its foot.
            float column = Math.round(w * .4f);
            float trip = 80 * density;
            topRect.set(0, 0, column, h - trip);
            bottomRect.set(0, h - trip, column, h);
            panel.set(0, 0, column, h);
        }
        float button = 40 * density, inset = (bottomRect.height() - button) / 2;
        closeRect.set(bottomRect.left + inset, bottomRect.top + inset, bottomRect.left + inset + button, bottomRect.bottom - inset);
        routesRect.set(bottomRect.right - inset - button, bottomRect.top + inset, bottomRect.right - inset, bottomRect.bottom - inset);
        invalidate();
    }

    private void bounds(View view, RectF out) {
        out.setEmpty();
        if (view == null || view.getWidth() == 0) return;
        int[] at = new int[2], origin = new int[2];
        view.getLocationInWindow(at);
        getLocationInWindow(origin);
        out.set(at[0] - origin[0], at[1] - origin[1], at[0] - origin[0] + view.getWidth(), at[1] - origin[1] + view.getHeight());
    }

    private StaticLayout cueLayout(float width) {
        CharSequence cue = parts.cue == null ? "" : parts.cue;
        return StaticLayout.Builder.obtain(cue, 0, cue.length(), body, Math.max(1, Math.round(width)))
                .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).build();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (mode == Mode.STOCK) return;
        // The distance as Maps' card shows it, which leaves it out when it is not worth saying.
        CharSequence distance = parts.distance == null || parts.distance.length() == 0 ? null : parts.distance;
        if (mode == Mode.BARE) return;
        // Along the top: the turn.
        boolean bar = mode == Mode.COMPACT || mode == Mode.TOP;
        if (bar) glass(canvas, top, topRect);
        else glass(canvas, sidebar, panel);
        if (bar) {
            float icon = 40 * density, x = topRect.left + 10 * density, cy = topRect.centerY();
            drawScaled(canvas, parts.maneuver, x, cy - icon / 2, icon, icon);
            x += icon + 12 * density;
            float lanesWidth = drawLanes(canvas, topRect.right - 12 * density, cy, 32 * density, true);
            float room = topRect.right - 12 * density - lanesWidth - (lanesWidth > 0 ? 12 * density : 0) - x;
            // Spanned, so Maps' road shields and exit numbers draw as Maps draws them.
            android.text.SpannableStringBuilder line = new android.text.SpannableStringBuilder();
            if (distance != null) line.append(distance).append("  ");
            if (parts.cue != null) line.append(parts.cue);
            StaticLayout one = StaticLayout.Builder.obtain(line, 0, line.length(), body, Math.max(1, Math.round(room)))
                    .setMaxLines(1).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).build();
            canvas.save();
            canvas.translate(x, cy - one.getHeight() / 2f);
            one.draw(canvas);
            canvas.restore();
        } else {
            float pad = 20 * density, icon = 64 * density, x = topRect.left + pad, y = topRect.top + pad;
            drawScaled(canvas, parts.maneuver, x, y, icon, icon);
            if (distance != null) {
                big.setTextSize(30 * getResources().getDisplayMetrics().scaledDensity);
                canvas.drawText(distance, 0, distance.length(), x + icon + 14 * density, y + icon / 2 - (big.descent() + big.ascent()) / 2, big);
                big.setTextSize(24 * getResources().getDisplayMetrics().scaledDensity);
            }
            y += icon + 12 * density;
            StaticLayout cue = cueLayout(topRect.width() - 2 * pad);
            canvas.save();
            canvas.translate(x, y);
            cue.draw(canvas);
            canvas.restore();
            y += cue.getHeight() + 16 * density;
            if (parts.lanes != null && parts.lanes.getWidth() > 0) drawLanes(canvas, x, y + 20 * density, 40 * density, false);
            canvas.drawRect(bottomRect.left + space, bottomRect.top, bottomRect.right - space, bottomRect.top + 1, divider);
        }
        if (mode == Mode.TOP) return;
        // Along the bottom: the trip.
        if (mode == Mode.COMPACT) glass(canvas, bottom, bottomRect);
        drawButton(canvas, parts.close, closeRect);
        drawButton(canvas, parts.routes, routesRect);
        if (parts.close != null) closeGlyph(canvas, closeRect);
        if (parts.routes != null) routesGlyph(canvas, routesRect);
        float mid = bottomRect.centerX(), cy = bottomRect.centerY();
        CharSequence time = parts.time == null ? "" : parts.time;
        // Maps colors the time by traffic in spans of its text, which its layout draws.
        big.setColor(parts.timeColor);
        StaticLayout timeLayout = StaticLayout.Builder.obtain(time, 0, time.length(), big,
                Math.max(1, (int) Math.ceil(Layout.getDesiredWidth(time, big)))).setIncludePad(false).build();
        big.setColor(0xFFFFFFFF);
        float timeWidth = timeLayout.getWidth(), timeBaseline = timeLayout.getLineBaseline(0);
        if (mode == Mode.COMPACT) {
            String rest = parts.trip == null ? "" : "  ·  " + parts.trip;
            float x = mid - (timeWidth + small.measureText(rest)) / 2;
            float baseline = cy - (big.descent() + big.ascent()) / 2;
            canvas.save();
            canvas.translate(x, baseline - timeBaseline);
            timeLayout.draw(canvas);
            canvas.restore();
            small.setColor(0xB3FFFFFF);
            canvas.drawText(rest, x + timeWidth, cy - (small.descent() + small.ascent()) / 2, small);
        } else {
            canvas.save();
            canvas.translate(mid - timeWidth / 2, cy - 4 * density - timeBaseline);
            timeLayout.draw(canvas);
            canvas.restore();
            String trip = parts.trip == null ? "" : parts.trip.toString();
            CharSequence fit = TextUtils.ellipsize(trip, small, routesRect.left - closeRect.right - 16 * density, TextUtils.TruncateAt.END);
            canvas.drawText(fit, 0, fit.length(), mid - small.measureText(fit, 0, fit.length()) / 2, cy + 18 * density, small);
        }
    }

    private void glass(Canvas canvas, PanelStyle.Glass glass, RectF rect) {
        glass.setBounds(Math.round(rect.left), Math.round(rect.top), Math.round(rect.right), Math.round(rect.bottom));
        glass.draw(canvas);
    }

    /**
     * Maps' lanes, {@code height} tall, centered on {@code cy}, ending at {@code edge} (from the
     * right) or starting there (from the left).
     *
     * @return the width drawn, or 0 with no lanes
     */
    private float drawLanes(Canvas canvas, float edge, float cy, float height, boolean fromRight) {
        View lanes = parts.lanes;
        if (lanes == null || lanes.getWidth() == 0 || lanes.getHeight() == 0) return 0;
        float scale = height / lanes.getHeight(), width = lanes.getWidth() * scale;
        drawScaled(canvas, lanes, fromRight ? edge - width : edge, cy - height / 2, width, height);
        return width;
    }

    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    {
        stroke.setColor(0xFFFFFFFF);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
    }

    private void closeGlyph(Canvas canvas, RectF box) {
        float h = 6.5f * density, cx = box.centerX(), cy = box.centerY();
        stroke.setStrokeWidth(2.2f * density);
        canvas.drawLine(cx - h, cy - h, cx + h, cy + h, stroke);
        canvas.drawLine(cx - h, cy + h, cx + h, cy - h, stroke);
    }

    /** Two roads forking up, each with an arrowhead: alternate routes. */
    private void routesGlyph(Canvas canvas, RectF box) {
        float u = density, cx = box.centerX(), cy = box.centerY();
        stroke.setStrokeWidth(2.2f * u);
        android.graphics.Path path = new android.graphics.Path();
        path.moveTo(cx, cy + 9 * u);
        path.lineTo(cx, cy + 1 * u);
        path.lineTo(cx - 6 * u, cy - 6 * u);
        path.moveTo(cx, cy + 1 * u);
        path.lineTo(cx + 6 * u, cy - 6 * u);
        path.moveTo(cx - 9.5f * u, cy - 5 * u);
        path.lineTo(cx - 6.5f * u, cy - 8.5f * u);
        path.lineTo(cx - 2.5f * u, cy - 6.5f * u);
        path.moveTo(cx + 9.5f * u, cy - 5 * u);
        path.lineTo(cx + 6.5f * u, cy - 8.5f * u);
        path.lineTo(cx + 2.5f * u, cy - 6.5f * u);
        canvas.drawPath(path, stroke);
    }

    /**
     * One of the trip sheet's round buttons, whose icon is a sibling of its circle: the view around
     * both is drawn, placed and scaled so the circle fills {@code box}, and cut to it.
     */
    private static void drawButton(Canvas canvas, View circle, RectF box) {
        if (circle == null || circle.getWidth() == 0 || !(circle.getParent() instanceof View)) return;
        View holder = (View) circle.getParent();
        float scale = box.width() / circle.getWidth();
        canvas.save();
        canvas.clipRect(box);
        canvas.translate(box.left - circle.getLeft() * scale, box.top - circle.getTop() * scale);
        canvas.scale(scale, scale);
        holder.draw(canvas);
        canvas.restore();
    }

    /** {@code view} drawn as it draws itself, fitted into the box at ({@code x}, {@code y}). */
    private static void drawScaled(Canvas canvas, View view, float x, float y, float w, float h) {
        if (view == null || view.getWidth() == 0 || view.getHeight() == 0) return;
        float scale = Math.min(w / view.getWidth(), h / view.getHeight());
        canvas.save();
        canvas.translate(x + (w - view.getWidth() * scale) / 2, y + (h - view.getHeight() * scale) / 2);
        canvas.scale(scale, scale);
        view.draw(canvas);
        canvas.restore();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (mode == Mode.STOCK) return false;
        float x = event.getX(), y = event.getY();
        // A sheet of Maps' over the hidden trip sheet, as an alert with its Dismiss, takes its own touches.
        int sheet = PanelStyle.sheetEdge;
        int[] at = new int[2];
        getLocationInWindow(at);
        if (sheet >= 0 && y + at[1] >= sheet) return false;
        boolean ours = (mode == Mode.COLUMN && panel.contains(x, y)) || topRect.contains(x, y) || bottomRect.contains(x, y) || hiddenCard.contains(x, y) || hiddenSheet.contains(x, y);
        if (!ours) return false;
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            if (closeRect.contains(x, y) && parts.close != null) parts.close.performClick();
            else if (routesRect.contains(x, y) && parts.routes != null) parts.routes.performClick();
        }
        return true;
    }

    /** The visible text views in {@code group}, top to bottom; for the trip sheet's time and trip lines. */
    static java.util.List<TextView> texts(View group) {
        java.util.List<TextView> found = new java.util.ArrayList<>();
        java.util.ArrayDeque<View> queue = new java.util.ArrayDeque<>();
        queue.add(group);
        while (!queue.isEmpty()) {
            View view = queue.poll();
            if (view.getVisibility() != View.VISIBLE || view.getWidth() == 0) continue;
            if (view instanceof TextView && ((TextView) view).length() > 0) found.add((TextView) view);
            if (view instanceof ViewGroup) {
                ViewGroup parent = (ViewGroup) view;
                for (int i = 0; i < parent.getChildCount(); i++) queue.add(parent.getChildAt(i));
            }
        }
        return found;
    }

    /** The first view in {@code group}, drawn (not gone, laid out), whose id is {@code id}. */
    static View drawn(View group, int id) {
        if (group == null || id == 0) return null;
        java.util.ArrayDeque<View> queue = new java.util.ArrayDeque<>();
        queue.add(group);
        while (!queue.isEmpty()) {
            View view = queue.poll();
            if (view.getVisibility() != View.VISIBLE || view.getWidth() == 0) continue;
            if (view.getId() == id) return view;
            if (view instanceof ViewGroup) {
                ViewGroup parent = (ViewGroup) view;
                for (int i = 0; i < parent.getChildCount(); i++) queue.add(parent.getChildAt(i));
            }
        }
        return null;
    }
}
