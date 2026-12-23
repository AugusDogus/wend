package dev.augie.wend;

import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.PathInterpolator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A small drawing of the car screen: the media and map cards and the dock bar with its pinned
 * icons below them, or in Hug, cards as tall as the screen with the trip, the pins and the clock
 * over the map's foot. When the map side or width changes, the map slides and resizes into place and the
 * media panel is revealed around it, so the change reads before the sheet is closed.
 * Geometry is in screen dp (853 x 480 on the PX6) and scaled to the view; it never mirrors,
 * because Left and Right are physical positions in the car.
 */
@SuppressLint("ViewConstructor")
final class LayoutPreview extends View {
    private static final float SCREEN_W = 853.33f;
    private static final float SCREEN_H = 480;
    private static final float CONTENT_X = Ui.MARGIN_DP;
    private static final float CONTENT_W = SCREEN_W - 2 * Ui.MARGIN_DP;
    /** The cards' top and bottom: inside the screen's margin, above the dock bar. */
    private static final float CARD_TOP = Ui.MARGIN_DP;
    private final float cardBottom;
    /** Hug's trip and clock, as wide as {@link HomeStage} places them. */
    private static final float TRIP_W = 150, CLOCK_W = 128;
    private static final float BAR_TOP = SCREEN_H - Ui.MARGIN_DP - DockLayout.BAR_DP;
    static final int MORPH_MS = 280;
    // Ease-in-out: the map travels across the screen rather than entering or leaving it.
    private static final TimeInterpolator EASE_IN_OUT = new PathInterpolator(0.65f, 0, 0.35f, 1);

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private List<Bitmap> dockIcons = Collections.emptyList();
    /** 0 places the map against the dock, 1 against the screen's right edge. */
    private float side;
    /** The map's share of the content width. */
    private float share;
    private ValueAnimator morph;
    private LinearGradient wallpaper;

    private final boolean hug;

    LayoutPreview(Context context, LauncherSettings.MapSide side, LauncherSettings.MapWidth width, boolean hug) {
        super(context);
        this.hug = hug;
        cardBottom = SCREEN_H - Ui.MARGIN_DP - (hug ? 0 : DockLayout.BAR_DP + Ui.CARD_GAP_DP);
        this.side = target(side);
        this.share = width.percent / 100f;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        describe(side, width);
    }

    /** The installed dock apps' icons, left to right. */
    void setDockIcons(List<Bitmap> icons) {
        dockIcons = new ArrayList<>(icons);
        invalidate();
    }

    void show(LauncherSettings.MapSide nextSide, LauncherSettings.MapWidth nextWidth) {
        describe(nextSide, nextWidth);
        float toSide = target(nextSide);
        float toShare = nextWidth.percent / 100f;
        boolean moving = morph != null && morph.isRunning();
        if (!moving && side == toSide && share == toShare) return;
        if (morph != null) morph.cancel();
        if (!isLaidOut() || !ValueAnimator.areAnimatorsEnabled()) {
            side = toSide;
            share = toShare;
            invalidate();
            return;
        }
        float fromSide = side;
        float fromShare = share;
        morph = ValueAnimator.ofFloat(0, 1);
        morph.setDuration(MORPH_MS);
        morph.setInterpolator(EASE_IN_OUT);
        morph.addUpdateListener(animation -> {
            float t = (float) animation.getAnimatedValue();
            side = fromSide + (toSide - fromSide) * t;
            share = fromShare + (toShare - fromShare) * t;
            invalidate();
        });
        morph.start();
    }

    private static float target(LauncherSettings.MapSide side) {
        return side == LauncherSettings.MapSide.RIGHT ? 1 : 0;
    }

    /** The map card's width in screen dp: its share of the row, less the gap between the cards. */
    static float mapWidth(float share) { return share * (CONTENT_W - Ui.CARD_GAP_DP); }

    /**
     * The map's left edge in screen dp. {@code side} is 0 at the row's left end and 1 at its
     * right end; values between are frames of the slide.
     */
    static float mapStart(float side, float share) { return CONTENT_X + side * (CONTENT_W - mapWidth(share)); }

    private void describe(LauncherSettings.MapSide side, LauncherSettings.MapWidth width) {
        setContentDescription(getContext().getString(side == LauncherSettings.MapSide.RIGHT
                ? R.string.preview_map_right : R.string.preview_map_left, width.percent));
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        wallpaper = new LinearGradient(0, 0, width, height, new int[]{0xFF283B45, 0xFF222C36, 0xFF19212A},
                null, Shader.TileMode.CLAMP);
    }

    @Override protected void onDraw(Canvas canvas) {
        float scale = getWidth() / SCREEN_W;
        canvas.save();
        canvas.scale(scale, scale);
        float unit = 1 / scale; // One device pixel, in screen dp.
        // The screen, its corners concentric with the settings card's: 16 dp less its 12 dp inset.
        rect.set(0, 0, SCREEN_W, SCREEN_H);
        float corner = (Ui.INNER_RADIUS_DP - Ui.SPACE_DP) * getResources().getDisplayMetrics().density / scale;
        Squircle.path(rect, corner, corner, corner, corner, path);
        canvas.save();
        canvas.clipPath(path);
        fill.setShader(wallpaper);
        canvas.save();
        canvas.scale(1 / scale, 1 / scale);
        canvas.drawRect(0, 0, getWidth(), getHeight(), fill);
        canvas.restore();
        fill.setShader(null);
        if (!hug) drawDock(canvas);
        float mapW = mapWidth(share);
        float mapX = mapStart(side, share);
        drawMedia(canvas, CONTENT_X, mapX - Ui.CARD_GAP_DP);
        drawMedia(canvas, mapX + mapW + Ui.CARD_GAP_DP, CONTENT_X + CONTENT_W);
        drawMap(canvas, mapX, mapW, unit);
        if (hug) drawRow(canvas, mapX + Ui.SPACE_DP, mapX + mapW - Ui.SPACE_DP);
        canvas.restore();
        stroke.setStrokeWidth(unit);
        stroke.setColor(0x33FFFFFF);
        rect.set(unit / 2, unit / 2, SCREEN_W - unit / 2, SCREEN_H - unit / 2);
        // The bezel's hairline follows the same corners, half a pixel in.
        float edge = Math.max(0, corner - unit / 2);
        canvas.drawPath(Squircle.path(rect, edge, edge, edge, edge, path), stroke);
        canvas.restore();
    }

    private void glass(Canvas canvas, float left, float top, float right, float bottom) {
        rect.set(left, top, right, bottom);
        fill.setColor(Ui.GLASS);
        canvas.drawPath(Squircle.path(rect, Ui.CARD_RADIUS_DP), fill);
    }

    private void drawDock(Canvas canvas) {
        glass(canvas, CONTENT_X, BAR_TOP, CONTENT_X + CONTENT_W, BAR_TOP + DockLayout.BAR_DP);
        float middle = BAR_TOP + DockLayout.BAR_DP / 2f;
        float left = CONTENT_X + Ui.SPACE_DP, right = CONTENT_X + CONTENT_W - Ui.SPACE_DP;
        // The time centered over the date at the left end, as in Dock.
        float clock = left + DockLayout.CLOCK_DP / 2f;
        fill.setColor(0xCCF1F6FB);
        bar(canvas, clock - 26, middle - 14, 52, 15);
        fill.setColor(0x80A8B9CC);
        bar(canvas, clock - 32, middle + 6, 64, 8);
        // Pins centered between the ends, each cut to the bar's inner corners.
        int count = dockIcons.size();
        float width = count * DockLayout.BUTTON_DP + Math.max(0, count - 1) * DockLayout.GAP_DP;
        float x = CONTENT_X + (CONTENT_W - width) / 2;
        for (Bitmap bitmap : dockIcons) {
            rect.set(x, middle - DockLayout.BUTTON_DP / 2f, x + DockLayout.BUTTON_DP, middle + DockLayout.BUTTON_DP / 2f);
            canvas.save();
            canvas.clipPath(Squircle.path(rect, Ui.INNER_RADIUS_DP));
            canvas.drawBitmap(bitmap, null, rect, icon);
            canvas.restore();
            x += DockLayout.SLOT_DP;
        }
        // Settings, a gear, centered in its 48 dp target at the right end.
        float settings = right - DockLayout.BUTTON_DP / 2f;
        stroke.setColor(0xCCF1F6FB);
        stroke.setStrokeWidth(2);
        canvas.drawCircle(settings, middle, 9, stroke);
        canvas.drawCircle(settings, middle, 3, stroke);
    }

    /** Hug's row over the map's foot: the trip, the pins with the Apps tile after them midway, the clock. */
    private void drawRow(Canvas canvas, float start, float end) {
        float bottom = cardBottom - Ui.SPACE_DP, top = bottom - DockLayout.BAR_DP, middle = (top + bottom) / 2;
        glass(canvas, start, top, start + TRIP_W, bottom);
        fill.setColor(0xFF81C995);
        bar(canvas, start + TRIP_W / 2 - 30, middle - 15, 60, 15);
        fill.setColor(0x80A8B9CC);
        bar(canvas, start + TRIP_W / 2 - 46, middle + 7, 92, 8);
        glass(canvas, end - CLOCK_W, top, end, bottom);
        fill.setColor(0xCCF1F6FB);
        bar(canvas, end - CLOCK_W / 2 - 26, middle - 15, 52, 15);
        fill.setColor(0x80A8B9CC);
        bar(canvas, end - CLOCK_W / 2 - 32, middle + 7, 64, 8);
        int tiles = dockIcons.size() + 1;
        float width = tiles * DockLayout.BUTTON_DP + (tiles - 1) * DockLayout.GAP_DP + 2 * Ui.SPACE_DP;
        float left = (start + TRIP_W + end - CLOCK_W - width) / 2, x = left + Ui.SPACE_DP;
        glass(canvas, left, top, left + width, bottom);
        for (int i = 0; i < tiles; i++, x += DockLayout.SLOT_DP) {
            rect.set(x, middle - DockLayout.BUTTON_DP / 2f, x + DockLayout.BUTTON_DP, middle + DockLayout.BUTTON_DP / 2f);
            Squircle.path(rect, Ui.INNER_RADIUS_DP, Ui.INNER_RADIUS_DP, Ui.INNER_RADIUS_DP, Ui.INNER_RADIUS_DP, path);
            if (i == dockIcons.size()) {
                fill.setColor(0x33FFFFFF);
                canvas.drawPath(path, fill);
                continue;
            }
            canvas.save();
            canvas.clipPath(path);
            canvas.drawBitmap(dockIcons.get(i), null, rect, icon);
            canvas.restore();
        }
    }

    /** The media card, its art, text and controls centered, revealed within whatever width it has. */
    private void drawMedia(Canvas canvas, float start, float end) {
        if (end - start < 1) return;
        glass(canvas, start, CARD_TOP, end, cardBottom);
        canvas.save();
        canvas.clipRect(start, CARD_TOP, end, cardBottom);
        // Sized for the card's settled width, so a sliding map reveals it instead of squeezing it.
        float width = (1 - share) * (CONTENT_W - Ui.CARD_GAP_DP);
        float center = start + width / 2;
        fill.setColor(0x33F1F6FB);
        if (hug) rect.set(start + Ui.SPACE_DP, CARD_TOP + Ui.SPACE_DP, start + width - Ui.SPACE_DP, CARD_TOP + Ui.SPACE_DP + 237);
        else rect.set(center - 56, 60, center + 56, 172);
        canvas.drawPath(Squircle.path(rect, Ui.INNER_RADIUS_DP), fill);
        // Under the taller picture, the rest stands lower.
        if (hug) canvas.translate(0, 80);
        fill.setColor(0xD9F1F6FB);
        bar(canvas, center - width * 0.3f, 198, width * 0.6f, 18);
        fill.setColor(0x80A8B9CC);
        bar(canvas, center - width * 0.22f, 224, width * 0.44f, 11);
        fill.setColor(0x4DF1F6FB);
        bar(canvas, start + 28, 252, width - 56, 3);
        fill.setColor(0x99F1F6FB);
        canvas.drawCircle(center - 52, 286, 9, fill);
        canvas.drawCircle(center + 52, 286, 9, fill);
        fill.setColor(0xF2F1F6FB);
        canvas.drawCircle(center, 286, 20, fill);
        fill.setColor(0x26FFFFFF);
        rect.set(center - width * 0.3f, 330, center + width * 0.3f, 362);
        canvas.drawRoundRect(rect, 16, 16, fill);
        canvas.restore();
    }

    private void drawMap(Canvas canvas, float x, float width, float unit) {
        // A card with continuous corners, as in the launcher.
        rect.set(x, CARD_TOP, x + width, cardBottom);
        Squircle.path(rect, Ui.CARD_RADIUS_DP, Ui.CARD_RADIUS_DP, Ui.CARD_RADIUS_DP, Ui.CARD_RADIUS_DP, path);
        canvas.save();
        canvas.clipPath(path);
        fill.setColor(0xFF223C3F);
        canvas.drawRect(rect, fill);
        // A few streets and the route, in the map's own proportions.
        stroke.setColor(0xFF3B5A5C);
        stroke.setStrokeWidth(16);
        path.reset();
        path.moveTo(x - 10, 330);
        path.cubicTo(x + width * 0.35f, 300, x + width * 0.55f, 170, x + width + 10, 150);
        canvas.drawPath(path, stroke);
        stroke.setStrokeWidth(10);
        canvas.drawLine(x + width * 0.3f, -10, x + width * 0.44f, SCREEN_H + 10, stroke);
        canvas.drawLine(x - 10, 90, x + width * 0.62f, 60, stroke);
        stroke.setColor(Ui.ACCENT);
        stroke.setStrokeWidth(9);
        path.reset();
        path.moveTo(x + width * 0.36f, SCREEN_H + 10);
        path.lineTo(x + width * 0.38f, 316);
        path.cubicTo(x + width * 0.5f, 270, x + width * 0.58f, 190, x + width * 0.82f, 158);
        canvas.drawPath(path, stroke);
        float puckX = x + width * 0.38f;
        fill.setColor(0xFFFFFFFF);
        canvas.drawCircle(puckX, 316, 15, fill);
        fill.setColor(Ui.ACCENT);
        canvas.drawCircle(puckX, 316, 9, fill);
        // The search bar floating over the map.
        fill.setColor(0x40FFFFFF);
        rect.set(x + 24, 22, x + Math.min(width - 24, 420), 70);
        canvas.drawRoundRect(rect, 24, 24, fill);
        canvas.restore();
        stroke.setStrokeWidth(unit);
    }

    private void bar(Canvas canvas, float left, float top, float width, float height) {
        rect.set(left, top, left + width, top + height);
        canvas.drawRoundRect(rect, height / 2, height / 2, fill);
    }
}
