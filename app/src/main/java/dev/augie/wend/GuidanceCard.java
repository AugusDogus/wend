package dev.augie.wend;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

/**
 * PROTOTYPE: Maps' guidance drawn by Wend, outside the map, for Home layouts where the Maps card
 * shows only the map (the Maps bridge hides its own turn card and trip sheet). It shows what Maps
 * reports: the turn's arrow, distance and road, the speed limit and speed, and the time, distance
 * and arrival left. Four shapes:
 *
 * <ul>
 *   <li>{@link Shape#PANEL}: an instrument panel, the turn large over the speed and the trip.
 *   <li>{@link Shape#TILE}: one row, the turn and then the trip, for a bar.
 *   <li>{@link Shape#CHIP}: the turn alone, compact, over the map.
 *   <li>{@link Shape#TRIP}: the trip alone (time left large, distance and arrival under it).
 * </ul>
 */
final class GuidanceCard extends View implements MapsGuidance.Listener, MapsGuidance.SpeedListener {
    enum Shape { PANEL, TILE, CHIP, TRIP }

    private final Shape shape;
    private final float density, sp;
    private final TextPaint big = new TextPaint(Paint.ANTI_ALIAS_FLAG), body = new TextPaint(Paint.ANTI_ALIAS_FLAG),
            small = new TextPaint(Paint.ANTI_ALIAS_FLAG), green = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sign = new Paint(Paint.ANTI_ALIAS_FLAG), signEdge = new Paint(Paint.ANTI_ALIAS_FLAG),
            divider = new Paint();
    private NavigationCard card, previous;
    /** Whether to keep drawing the last guidance after Maps' ends, as while the card fades out. */
    private boolean holding;
    private RoadSpeed speed;
    /** Called with the card when Maps' guidance changes, as for layouts that move with the turn. */
    Runnable changed;

    GuidanceCard(Context context, Shape shape, boolean overMap) {
        super(context);
        this.shape = shape;
        density = context.getResources().getDisplayMetrics().density;
        sp = context.getResources().getDisplayMetrics().scaledDensity;
        int radius = shape == Shape.PANEL || shape == Shape.TRIP ? Ui.CARD_RADIUS_DP : shape == Shape.TILE ? Ui.INNER_RADIUS_DP : 22;
        setBackground(new SquircleDrawable(Ui.GLASS, Ui.dp(context, radius))
                .edge(Ui.GLASS_EDGE, Math.max(1, Ui.dp(context, 1) / 2f)));
        for (TextPaint paint : new TextPaint[]{big, body, small, green}) paint.setColor(Ui.TEXT);
        big.setTypeface(Ui.medium());
        body.setTypeface(Ui.medium());
        green.setTypeface(Ui.medium());
        small.setColor(Ui.MUTED);
        green.setColor(0xFF81C995);
        sign.setColor(0xFFFFFFFF);
        signEdge.setColor(0xFF000000);
        signEdge.setStyle(Paint.Style.STROKE);
        divider.setColor(0x17FFFFFF);
    }

    NavigationCard card() { return card; }

    /** How far the trip shows "End route" instead of itself: 0 the trip, 1 the question. */
    private float ending;
    private android.animation.ValueAnimator endingMotion;
    private final TextPaint red = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    /** Shows, or stops showing, "End route" in place of the trip, crossfading. */
    void askToEnd(boolean ask) {
        if (endingMotion != null) endingMotion.cancel();
        float to = ask ? 1 : 0;
        setContentDescription(ask ? "End route" : null);
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
            ending = to;
            invalidate();
            return;
        }
        endingMotion = android.animation.ValueAnimator.ofFloat(ending, to).setDuration(160);
        endingMotion.setInterpolator(new android.view.animation.PathInterpolator(0.23f, 1, 0.32f, 1));
        endingMotion.addUpdateListener(motion -> {
            ending = (float) motion.getAnimatedValue();
            invalidate();
        });
        endingMotion.start();
    }

    boolean askingToEnd() { return ending > .5f; }

    /** Keeps drawing the guidance Maps last gave after it ends, or stops; for a card fading out. */
    void hold(boolean keep) {
        holding = keep;
        invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        MapsGuidance.listen(this);
        MapsGuidance.listenSpeed(this);
        card = MapsGuidance.current();
        speed = MapsGuidance.speed();
    }

    @Override protected void onDetachedFromWindow() {
        MapsGuidance.stop(this);
        MapsGuidance.stopSpeed(this);
        super.onDetachedFromWindow();
    }

    @Override public void changed(NavigationCard now) {
        if (card != null) previous = card;
        card = now;
        invalidate();
        if (changed != null) changed.run();
    }

    @Override public void changed(RoadSpeed now) {
        speed = now;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        float pad = Ui.dp(getContext(), Ui.SPACE_DP);
        NavigationCard now = card;
        if (card == null && holding) card = previous;
        try {
            draw(canvas, w, h, pad);
        } finally {
            card = now;
        }
    }

    private void draw(Canvas canvas, int w, int h, float pad) {
        if (card == null) {
            body.setTextSize(16 * sp);
            String idle = shape == Shape.TRIP ? "" : "No route";
            canvas.drawText(idle, pad + 4 * density, h / 2f - (body.descent() + body.ascent()) / 2, body);
            return;
        }
        switch (shape) {
            case PANEL: panel(canvas, w, h, pad + 8 * density); break;
            case TILE: tile(canvas, w, h, pad); break;
            case CHIP: chip(canvas, w, h, pad); break;
            case TRIP: {
                // The trip, crossfading to "End route" while the driver is asked.
                if (ending < 1) {
                    int save = ending > 0 ? canvas.saveLayerAlpha(0, 0, w, h, Math.round((1 - ending) * 255)) : canvas.save();
                    trip(canvas, pad, w - pad, h / 2f, true);
                    canvas.restoreToCount(save);
                }
                if (ending > 0) {
                    red.setTypeface(Ui.medium());
                    red.setColor(0xFFF28B82);
                    red.setTextSize(20 * sp);
                    red.setAlpha(Math.round(ending * 255));
                    String end = "End route";
                    canvas.drawText(end, (w - red.measureText(end)) / 2, h / 2f - (red.descent() + red.ascent()) / 2, red);
                }
                break;
            }
            default:
        }
    }

    private void panel(Canvas canvas, int w, int h, float pad) {
        float icon = 64 * density, x = pad, y = pad;
        arrow(canvas, x, y, icon);
        big.setTextSize(34 * sp);
        if (card.distance.length() > 0) {
            canvas.drawText(card.distance, 0, card.distance.length(), x + icon + 14 * density, y + icon / 2 - (big.descent() + big.ascent()) / 2, big);
        }
        y += icon + 12 * density;
        // The trip along the foot and the speed above it; the road takes what room is left between.
        float foot = h - pad - 52 * density, speedTop = foot - 24 * density - 52 * density;
        body.setTextSize(22 * sp);
        int lines = Math.max(1, Math.min(3, (int) ((speedTop - 12 * density - y) / (body.getFontSpacing()))));
        StaticLayout road = StaticLayout.Builder.obtain(card.road, 0, card.road.length(), body, Math.max(1, Math.round(w - 2 * pad)))
                .setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END).build();
        canvas.save();
        canvas.translate(x, y);
        road.draw(canvas);
        canvas.restore();
        canvas.drawRect(pad, foot - 12 * density, w - pad, foot - 12 * density + 1, divider);
        speed(canvas, x, speedTop, 52 * density);
        trip(canvas, x, w - pad, foot + 26 * density, false);
    }

    private void tile(Canvas canvas, int w, int h, float pad) {
        float icon = h - 2 * pad, cy = h / 2f;
        arrow(canvas, pad, cy - icon / 2, icon);
        float x = pad + icon + 10 * density;
        big.setTextSize(20 * sp);
        String distance = card.distance.toString();
        canvas.drawText(distance, x, cy - 3 * density, big);
        small.setTextSize(14 * sp);
        CharSequence road = TextUtils.ellipsize(card.road, small, w - x - pad, TextUtils.TruncateAt.END);
        canvas.drawText(road, 0, road.length(), x, cy + 17 * density, small);
    }

    private void chip(Canvas canvas, int w, int h, float pad) {
        float icon = h - 2 * pad, cy = h / 2f;
        arrow(canvas, pad, cy - icon / 2, icon);
        float x = pad + icon + 12 * density;
        big.setTextSize(22 * sp);
        String distance = card.distance.toString();
        canvas.drawText(distance, x, cy - 3 * density, big);
        body.setTextSize(16 * sp);
        CharSequence road = TextUtils.ellipsize(card.road, body, w - x - pad, TextUtils.TruncateAt.END);
        canvas.drawText(road, 0, road.length(), x, cy + 19 * density, body);
    }

    /** The trip: the time left, then the distance and arrival, centered on {@code cy} between left and right. */
    private void trip(Canvas canvas, float left, float right, float cy, boolean centered) {
        String eta = card.eta.toString();
        int cut = eta.indexOf(" · ");
        String time = cut < 0 ? eta : eta.substring(0, cut), rest = cut < 0 ? "" : eta.substring(cut + 3);
        green.setTextSize(24 * sp);
        small.setTextSize(15 * sp);
        if (centered) {
            float mid = (left + right) / 2;
            canvas.drawText(time, mid - green.measureText(time) / 2, cy - 2 * density, green);
            canvas.drawText(rest, mid - small.measureText(rest) / 2, cy + 20 * density, small);
        } else {
            canvas.drawText(time, left, cy - 2 * density, green);
            canvas.drawText(rest, left, cy + 20 * density, small);
        }
    }

    /** The speed limit sign and the speed beside it, {@code size} tall from ({@code x}, {@code y}). */
    private void speed(Canvas canvas, float x, float y, float size) {
        if (speed == null) return;
        if (speed.hasLimit()) {
            RectF box = new RectF(x, y, x + size * .82f, y + size);
            sign.setColor(0xFFFFFFFF);
            canvas.drawRoundRect(box, 6 * density, 6 * density, sign);
            signEdge.setStrokeWidth(2.5f * density);
            RectF inner = new RectF(box);
            inner.inset(3 * density, 3 * density);
            canvas.drawRoundRect(inner, 4 * density, 4 * density, signEdge);
            TextPaint digits = new TextPaint(big);
            digits.setColor(0xFF000000);
            digits.setTextSize(22 * sp);
            String limit = String.valueOf(speed.limit);
            canvas.drawText(limit, box.centerX() - digits.measureText(limit) / 2, box.centerY() - (digits.descent() + digits.ascent()) / 2, digits);
            x = box.right + 12 * density;
        }
        if (speed.hasSpeed()) {
            big.setTextSize(28 * sp);
            String now = String.valueOf(speed.speed);
            big.setColor(speed.hasLimit() && speed.speed > speed.limit + 5 ? 0xFFF28B82 : Ui.TEXT);
            canvas.drawText(now, x, y + size / 2 + 4 * density, big);
            big.setColor(Ui.TEXT);
            small.setTextSize(12 * sp);
            canvas.drawText(speed.units(), x, y + size / 2 + 20 * density, small);
        }
    }

    private void arrow(Canvas canvas, float x, float y, float size) {
        if (card.arrow == null) return;
        Drawable drawn = card.arrow.loadDrawable(getContext());
        if (drawn == null) return;
        drawn.setBounds(Math.round(x), Math.round(y), Math.round(x + size), Math.round(y + size));
        drawn.draw(canvas);
    }
}
