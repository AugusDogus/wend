package dev.augie.wend.mapsbridge;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * One frosted glass button in place of Maps' column of map buttons during guidance, which a card
 * this short cuts off. A tap opens it into a capsule, growing to its left, of what the column held:
 * search along the route, report, and sound (which steps through on, alerts only, and muted); the
 * button becomes its close. Each choice presses Maps' own (hidden) button, so Maps does the work.
 *
 * <p>Report grows the capsule up and left into a panel of what can be reported, each with Maps'
 * own icon and name, read from Maps' report sheet, which opens hidden behind it ({@link
 * PanelStyle}); the button stays where it was as the panel's close. A choice presses Maps' own
 * tile, so Maps reports it; a page of more choices replaces the panel's; Maps closing its sheet,
 * as after a report or when it times out, closes the panel.
 *
 * <p>It draws everything itself over the whole card and never lays out while it moves, so opening
 * and closing cost Maps no layout. Touches outside the button pass to the map while it is closed;
 * while it is open, a touch outside closes it, as on iOS.
 */
final class NavMenu extends View {
    /** The button and each choice, a 48 dp circle; its distance from the card's edges, 12 dp. */
    private static final int SLOT_DP = 48;
    private static final long OPEN_MS = 300, CLOSE_MS = 220, IDLE_MS = 5000;
    /** The report panel: its cells at most this big, in dp, and how long Maps' sheet may take to come. */
    private static final int CELL_WIDTH_DP = 104, CELL_HEIGHT_DP = 80, ICON_DP = 32, MAX_COLUMNS = 5;
    /** Two frames this close are steady ones, and the longest the panel waits for them. */
    private static final long STEADY_NS = 25_000_000, STEADY_WAIT_NS = 300_000_000;
    private static final long REPORT_OPEN_MS = 380, REPORT_CLOSE_MS = 260, PAGE_MS = 260, SHEET_WAIT_MS = 1500;

    enum Choice { SEARCH, REPORT, SOUND }

    /** Maps' buttons and its sound selector, which choices press; any may be missing. */
    static final class Targets {
        View search, report, sound;
    }

    /** One thing Maps lets you report: its tile on Maps' (hidden) sheet, and its icon and name. */
    static final class Tile {
        final View target;
        final Drawable icon;
        final String label;

        Tile(View target, Drawable icon, String label) {
            this.target = target;
            this.icon = icon;
            this.label = label;
        }
    }

    /** Where the report panel is: none, waiting for Maps' sheet, or showing its tiles. */
    enum Report { NONE, WAITING, SHOWN }

    private final float density, slot;
    private final PanelStyle.Glass glass;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG), pressedFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path glyph = new Path();
    private final RectF capsule = new RectF(), shape = new RectF(), cell = new RectF();
    private final List<Choice> choices = new ArrayList<>();
    private Targets targets = new Targets();
    private final ValueAnimator motion = ValueAnimator.ofFloat(0, 1);
    /** How open, 0 to 1, as drawn now. */
    private float open;
    private boolean opening;
    /** The button's right and bottom edges in this view, and how far left and up the panel may reach. */
    private float right, bottom, leftmost, topmost;
    private int pressed = NONE;
    private final Runnable closeIdle = () -> setOpen(false);

    private Report report = Report.NONE;
    private final ValueAnimator reportMotion = ValueAnimator.ofFloat(0, 1), pageMotion = ValueAnimator.ofFloat(0, 1);
    /** How far the capsule has become the panel, 0 to 1, and how far the panel has moved to its current page. */
    private float grown, paged = 1;
    private List<Tile> tiles = new ArrayList<>(), leaving = new ArrayList<>();
    private View dismiss;
    /** The panel's shape for the page before, while {@link #paged} moves it to this page's. */
    private final RectF pageFrom = new RectF();
    /** Run as Report is chosen, before Maps' sheet opens (and takes its trip sheet away). */
    Runnable beforeReport;
    /** A picture of Maps' trip sheet, drawn where it was while Maps has it away; null for none. */
    private android.graphics.Bitmap standIn;
    private float standX, standY;
    /** The panel's motion that waits for steady frames, or null; when it began to, and the last frame, in ns of the frame clock (0 before the first). */
    private Runnable waiting;
    private long waitingSince, lastFrame;
    private final android.view.Choreographer.FrameCallback steady = new android.view.Choreographer.FrameCallback() {
        @Override public void doFrame(long now) {
            if (waiting == null) return;
            if (waitingSince == 0) waitingSince = now;
            else if (now - lastFrame < STEADY_NS || now - waitingSince > STEADY_WAIT_NS) {
                Runnable motion = waiting;
                waiting = null;
                motion.run();
                return;
            }
            lastFrame = now;
            android.view.Choreographer.getInstance().postFrameCallback(this);
        }
    };

    /**
     * Starts {@code motion} once frames come steadily: Maps lays its whole sheet out as it opens
     * and closes, which takes several frames' time, and a motion begun before that stuck, then jumped.
     */
    private void whenSteady(Runnable motion) {
        waiting = motion;
        waitingSince = 0;
        android.view.Choreographer.getInstance().removeFrameCallback(steady);
        android.view.Choreographer.getInstance().postFrameCallback(steady);
    }

    private final Runnable sheetLate = () -> {
        if (report == Report.WAITING) endReport();
    };

    NavMenu(Context context, float density) {
        super(context);
        this.density = density;
        slot = SLOT_DP * density;
        glass = new PanelStyle.Glass(slot / 2, slot / 2, density);
        glass.setCallback(this);
        ink.setColor(0xFFFFFFFF);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setStrokeJoin(Paint.Join.ROUND);
        ink.setStrokeWidth(2 * density);
        pressedFill.setColor(0x24FFFFFF);
        label.setColor(0xE6FFFFFF);
        label.setTextAlign(Paint.Align.CENTER);
        label.setTextSize(12 * context.getResources().getDisplayMetrics().scaledDensity);
        motion.addUpdateListener(animation -> {
            open = (float) animation.getAnimatedValue();
            invalidate();
        });
        reportMotion.addUpdateListener(animation -> {
            grown = (float) animation.getAnimatedValue();
            invalidate();
        });
        pageMotion.addUpdateListener(animation -> {
            paged = (float) animation.getAnimatedValue();
            invalidate();
        });
        setContentDescription("Map options");
    }

    /**
     * Places the button so it ends {@code right} and {@code bottom} pixels into this view, the
     * report panel within {@code left} and {@code top}, and finds its choices.
     */
    void update(float right, float bottom, float left, float top, Targets now) {
        targets = now;
        List<Choice> next = new ArrayList<>();
        if (now.search != null) next.add(Choice.SEARCH);
        if (now.report != null) next.add(Choice.REPORT);
        if (now.sound != null) next.add(Choice.SOUND);
        if (right != this.right || bottom != this.bottom || left != leftmost || top != topmost || !next.equals(choices)) {
            this.right = right;
            this.bottom = bottom;
            leftmost = left;
            topmost = top;
            choices.clear();
            choices.addAll(next);
            invalidate();
        }
    }

    /** Whether Maps' report sheet should be open behind this, hidden: from Report's tap until the panel closes. */
    boolean wantsReport() { return report != Report.NONE; }

    /** Whether the panel has shown Maps' sheet's tiles, so the sheet going away means it closed. */
    boolean reportShown() { return report == Report.SHOWN; }

    /**
     * Maps' report sheet's tiles now, and its close; a new page of them moves the panel to it.
     * Their icons are Maps' own drawables, drawn here from copies.
     */
    void showTiles(List<Tile> now, View close) {
        if (report == Report.NONE) return;
        dismiss = close;
        if (sameLabels(now, tiles)) {
            // The same choices, perhaps in new views of Maps': keep the icons copied before.
            List<Tile> kept = new ArrayList<>();
            for (int i = 0; i < now.size(); i++) kept.add(new Tile(now.get(i).target, tiles.get(i).icon, now.get(i).label));
            tiles = kept;
            return;
        }
        List<Tile> copied = new ArrayList<>();
        for (Tile tile : now) {
            Drawable.ConstantState state = tile.icon.getConstantState();
            copied.add(new Tile(tile.target, state == null ? tile.icon : state.newDrawable(getResources()).mutate(), tile.label));
        }
        now = copied;
        removeCallbacks(sheetLate);
        if (report == Report.WAITING) {
            report = Report.SHOWN;
            tiles = now;
            leaving = new ArrayList<>();
            paged = 1;
            whenSteady(() -> animate(reportMotion, grown, 1, REPORT_OPEN_MS, new PathInterpolator(.32f, .72f, 0, 1)));
            return;
        }
        panel(pageFrom);
        leaving = tiles;
        tiles = now;
        animate(pageMotion, 0, 1, PAGE_MS, new PathInterpolator(.32f, .72f, 0, 1));
    }

    /** Maps' sheet is gone (a report made, or it timed out): the panel closes back into the button. */
    void endReport() {
        removeCallbacks(sheetLate);
        if (report == Report.NONE) return;
        report = Report.NONE;
        dismiss = null;
        pressed = NONE;
        whenSteady(() -> {
            setOpen(false);
            animate(reportMotion, grown, 0, REPORT_CLOSE_MS, new PathInterpolator(.4f, 0, .2f, 1));
        });
    }

    void setOpen(boolean wanted) {
        removeCallbacks(closeIdle);
        if (wanted && report == Report.NONE) postDelayed(closeIdle, IDLE_MS);
        if (wanted == opening && (motion.isRunning() || open == (wanted ? 1 : 0))) return;
        opening = wanted;
        // From wherever it is, so a tap mid-motion turns it around smoothly.
        animate(motion, open, wanted ? 1 : 0, wanted ? OPEN_MS : CLOSE_MS,
                wanted ? new PathInterpolator(.23f, 1, .32f, 1) : new PathInterpolator(.4f, 0, .2f, 1));
    }

    private static void animate(ValueAnimator animator, float from, float to, long fullMs, PathInterpolator curve) {
        animator.cancel();
        animator.setFloatValues(from, to);
        animator.setDuration(Math.max(1, Math.round(fullMs * Math.min(1, Math.abs(to - from)))));
        animator.setInterpolator(curve);
        animator.start();
    }

    /** Draws {@code picture} at ({@code x}, {@code y}) under everything else, until {@link #dropStandIn}. */
    void standIn(android.graphics.Bitmap picture, float x, float y) {
        standIn = picture;
        standX = x;
        standY = y;
        invalidate();
    }

    void dropStandIn() {
        if (standIn == null) return;
        standIn = null;
        invalidate();
    }

    /** Closes at once, as when guidance ends. */
    void reset() {
        standIn = null;
        waiting = null;
        removeCallbacks(closeIdle);
        removeCallbacks(sheetLate);
        motion.cancel();
        reportMotion.cancel();
        pageMotion.cancel();
        open = 0;
        grown = 0;
        paged = 1;
        opening = false;
        report = Report.NONE;
        tiles = new ArrayList<>();
        leaving = new ArrayList<>();
        dismiss = null;
        pressed = NONE;
        invalidate();
    }

    private float width() { return slot + open * slot * choices.size(); }

    /** The panel's columns and rows for {@code count} tiles and its close. */
    private int[] grid(int count) {
        int cells = count + 1;
        int columns = Math.max(1, Math.min(cells, Math.min(MAX_COLUMNS, (int) ((right - leftmost) / (slot * 1.5f)))));
        return new int[]{columns, (cells + columns - 1) / columns};
    }

    /** The panel's shape for the current tiles, its bottom right the button's. */
    private void panel(RectF out) {
        int[] grid = grid(tiles.size());
        float w = Math.min(CELL_WIDTH_DP * density, (right - leftmost) / grid[0]);
        float h = Math.min(CELL_HEIGHT_DP * density, (bottom - topmost) / grid[1]);
        out.set(right - w * grid[0], bottom - h * grid[1], right, bottom);
    }

    /**
     * Cell {@code index} of {@code count} tiles and the close (the last) in a panel {@code in}:
     * rows fill from the top, and the last, holding the close at its right, is right-aligned.
     */
    private void cell(RectF in, int count, int index, RectF out) {
        int[] grid = grid(count);
        float w = in.width() / grid[0], h = in.height() / grid[1];
        int cells = count + 1, row = index / grid[0], column = index % grid[0];
        if (row == grid[1] - 1) column += grid[0] * grid[1] - cells; // The last row, pushed right.
        out.set(in.left + column * w, in.top + row * h, in.left + (column + 1) * w, in.top + (row + 1) * h);
    }

    @Override protected void onDraw(Canvas canvas) {
        if (standIn != null) canvas.drawBitmap(standIn, standX, standY, null);
        if (right <= 0) return;
        float w = width();
        capsule.set(right - w, bottom - slot, right, bottom);
        if (grown > 0) {
            panel(shape);
            if (paged < 1) lerp(pageFrom, new RectF(shape), paged, shape);
            lerp(capsule, new RectF(shape), grown, shape);
        } else {
            shape.set(capsule);
        }
        glass.setBounds(Math.round(shape.left), Math.round(shape.top), Math.round(shape.right), Math.round(shape.bottom));
        glass.draw(canvas);
        int save = canvas.save();
        canvas.clipRect(shape);
        // The choices come out of the button one after another, each sliding and fading in; they
        // fade out as the panel grows.
        float menuShown = 1 - clamp(grown / .35f);
        for (int i = 0; i < choices.size() && menuShown > 0; i++) {
            float cx = right - slot * (i + 1.5f), cy = bottom - slot / 2;
            float shown = clamp((open - .1f * i) / .7f) * menuShown;
            if (shown <= 0) continue;
            float slide = (1 - shown) * slot * .35f;
            if (pressed == i + 1 && report == Report.NONE) canvas.drawCircle(cx, cy, slot / 2 - 4 * density, pressedFill);
            ink.setAlpha(Math.round(255 * shown));
            drawChoice(canvas, choices.get(i), cx + slide, cy);
        }
        if (grown > 0) {
            RectF panel = new RectF();
            panel(panel);
            // The panel's contents grow with it from the button, as one, rather than being cut by it.
            float fit = Math.min(1, Math.min(shape.width() / panel.width(), shape.height() / panel.height()));
            canvas.save();
            canvas.scale(fit, fit, right, bottom);
            if (paged < 1) {
                drawTiles(canvas, leaving, pageFrom, (1 - paged) * clamp((grown - .35f) / .65f), true);
            }
            drawTiles(canvas, tiles, panel, clamp((grown - .35f) / .65f) * paged, false);
            canvas.restore();
        }
        canvas.restoreToCount(save);
        // The button: three dots turning into a close as it opens, and staying the panel's close.
        float cx = right - slot / 2, cy = bottom - slot / 2;
        if (pressed == 0) canvas.drawCircle(cx, cy, slot / 2 - 4 * density, pressedFill);
        ink.setAlpha(Math.round(255 * (1 - open)));
        drawDots(canvas, cx, cy);
        ink.setAlpha(Math.round(255 * open));
        canvas.save();
        canvas.rotate(90 * (1 - open), cx, cy);
        drawClose(canvas, cx, cy);
        canvas.restore();
        ink.setAlpha(255);
    }

    /** The tiles of a panel shaped {@code in}, each fading and growing in by its distance from the button. */
    private void drawTiles(Canvas canvas, List<Tile> page, RectF in, float shown, boolean going) {
        if (shown <= 0) return;
        float icon = ICON_DP * density, gap = 6 * density;
        Paint.FontMetrics metrics = label.getFontMetrics();
        float textHeight = metrics.descent - metrics.ascent;
        float reach = (float) Math.hypot(in.width(), in.height());
        for (int i = 0; i < page.size(); i++) {
            cell(in, page.size(), i, cell);
            // Nearer the button comes first.
            float far = (float) Math.hypot(right - cell.centerX(), bottom - cell.centerY()) / reach;
            float t = going ? shown : clamp((shown - .35f * far) / .65f);
            if (t <= 0) continue;
            int alpha = Math.round(255 * t);
            float scale = .92f + .08f * t;
            canvas.save();
            canvas.scale(scale, scale, cell.centerX(), cell.centerY());
            if (pressed == 1000 + i && !going) {
                float inset = 4 * density;
                canvas.drawRoundRect(cell.left + inset, cell.top + inset, cell.right - inset, cell.bottom - inset,
                        12 * density, 12 * density, pressedFill);
            }
            float top = cell.centerY() - (icon + gap + textHeight) / 2;
            Tile tile = page.get(i);
            tile.icon.setBounds(Math.round(cell.centerX() - icon / 2), Math.round(top), Math.round(cell.centerX() + icon / 2), Math.round(top + icon));
            tile.icon.setAlpha(alpha);
            tile.icon.draw(canvas);
            label.setAlpha(Math.round(0xE6 * t));
            CharSequence name = TextUtils.ellipsize(tile.label, label, cell.width() - 8 * density, TextUtils.TruncateAt.END);
            canvas.drawText(name, 0, name.length(), cell.centerX(), top + icon + gap - metrics.ascent, label);
            canvas.restore();
        }
    }

    private static void lerp(RectF from, RectF to, float t, RectF out) {
        out.set(from.left + (to.left - from.left) * t, from.top + (to.top - from.top) * t,
                from.right + (to.right - from.right) * t, from.bottom + (to.bottom - from.bottom) * t);
    }

    private void drawDots(Canvas canvas, float cx, float cy) {
        Paint.Style style = ink.getStyle();
        ink.setStyle(Paint.Style.FILL);
        float r = 2.2f * density, gap = 6.5f * density;
        for (int i = -1; i <= 1; i++) canvas.drawCircle(cx + i * gap, cy, r, ink);
        ink.setStyle(style);
    }

    private void drawClose(Canvas canvas, float cx, float cy) {
        float h = 6 * density;
        canvas.drawLine(cx - h, cy - h, cx + h, cy + h, ink);
        canvas.drawLine(cx - h, cy + h, cx + h, cy - h, ink);
    }

    /** Each choice's glyph, about 22 dp, centered on ({@code cx}, {@code cy}). */
    private void drawChoice(Canvas canvas, Choice choice, float cx, float cy) {
        float u = density;
        glyph.rewind();
        switch (choice) {
            case SEARCH:
                canvas.drawCircle(cx - 2 * u, cy - 2 * u, 6.5f * u, ink);
                canvas.drawLine(cx + 2.8f * u, cy + 2.8f * u, cx + 8 * u, cy + 8 * u, ink);
                return;
            case REPORT:
                glyph.moveTo(cx, cy - 9 * u);
                glyph.lineTo(cx + 9.5f * u, cy + 7.5f * u);
                glyph.lineTo(cx - 9.5f * u, cy + 7.5f * u);
                glyph.close();
                canvas.drawPath(glyph, ink);
                canvas.drawLine(cx, cy - 2 * u, cx, cy + 4.5f * u, ink);
                canvas.drawLine(cx - 3.25f * u, cy + 1.25f * u, cx + 3.25f * u, cy + 1.25f * u, ink);
                return;
            case SOUND:
                String state = soundState();
                float sx = cx - 3 * u;
                glyph.moveTo(sx - 6 * u, cy - 3 * u);
                glyph.lineTo(sx - 2.5f * u, cy - 3 * u);
                glyph.lineTo(sx + 2 * u, cy - 7.5f * u);
                glyph.lineTo(sx + 2 * u, cy + 7.5f * u);
                glyph.lineTo(sx - 2.5f * u, cy + 3 * u);
                glyph.lineTo(sx - 6 * u, cy + 3 * u);
                glyph.close();
                canvas.drawPath(glyph, ink);
                if ("MUTED".equals(state)) {
                    canvas.drawLine(sx + 6 * u, cy - 3.5f * u, sx + 13 * u, cy + 3.5f * u, ink);
                    canvas.drawLine(sx + 6 * u, cy + 3.5f * u, sx + 13 * u, cy - 3.5f * u, ink);
                } else if ("MINIMAL".equals(state)) {
                    // Alerts only: one exclamation mark.
                    canvas.drawLine(sx + 8.5f * u, cy - 6 * u, sx + 8.5f * u, cy + 1.5f * u, ink);
                    canvas.drawPoint(sx + 8.5f * u, cy + 5.5f * u, ink);
                } else {
                    RectF arc = new RectF();
                    arc.set(sx - 1 * u, cy - 5 * u, sx + 9 * u, cy + 5 * u);
                    canvas.drawArc(arc, -50, 100, false, ink);
                    arc.set(sx - 3 * u, cy - 9 * u, sx + 15 * u, cy + 9 * u);
                    canvas.drawArc(arc, -50, 100, false, ink);
                }
                return;
            default:
        }
    }

    /**
     * What a touch at ({@code x}, {@code y}) is on: 0 the button, 1 and up a choice, 1000 and up a
     * tile of the panel, {@link #GLASS} the glass between them, or {@link #OUTSIDE}.
     */
    private int at(float x, float y) {
        float cx = right - slot / 2, cy = bottom - slot / 2;
        if (Math.hypot(x - cx, y - cy) <= slot / 2) return 0;
        if (report == Report.SHOWN) {
            RectF panel = new RectF();
            panel(panel);
            if (!panel.contains(x, y)) return OUTSIDE;
            for (int i = 0; i < tiles.size(); i++) {
                cell(panel, tiles.size(), i, cell);
                if (cell.contains(x, y)) return 1000 + i;
            }
            return GLASS;
        }
        float w = width();
        if (y < bottom - slot || y > bottom || x < right - w || x > right) return OUTSIDE;
        int index = (int) ((right - x) / slot);
        return index <= choices.size() ? index : GLASS;
    }

    /** What {@link #pressed} holds besides a button, choice or tile: nothing, a touch moved off, glass, outside. */
    private static final int NONE = -1, MOVED_OFF = -2, GLASS = -4, OUTSIDE = -3;

    /** While Maps' report sheet is out of sight but there, touches outside the menu go nowhere rather than to it. */
    void blockTouches(boolean block) { blocking = block; }

    private boolean blocking;

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (blocking && report == Report.NONE) return true;
        int on = at(event.getX(), event.getY());
        if (action == MotionEvent.ACTION_DOWN) {
            if (on == OUTSIDE) {
                if (!opening && report == Report.NONE && !blocking) return false; // Closed: the map takes it.
                close();
                return true; // Open: a touch outside only closes it.
            }
            pressed = on;
            invalidate();
            return true;
        }
        if (pressed == NONE) return false;
        if (action == MotionEvent.ACTION_MOVE) {
            if (on != pressed && pressed != MOVED_OFF) {
                pressed = MOVED_OFF; // Moved off: nothing is pressed on lift.
                invalidate();
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            int chosen = pressed;
            pressed = NONE;
            invalidate();
            if (chosen == 0) {
                if (report != Report.NONE || opening) close();
                else setOpen(true);
            } else if (chosen >= 1000 && chosen - 1000 < tiles.size()) {
                tiles.get(chosen - 1000).target.performClick();
            } else if (chosen > 0 && chosen <= choices.size()) {
                choose(choices.get(chosen - 1));
            }
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            pressed = NONE;
            invalidate();
        }
        return true;
    }

    /** Closes the panel, and Maps' sheet behind it, or the capsule. */
    private void close() {
        if (report != Report.NONE) {
            if (dismiss != null) dismiss.performClick();
            endReport();
            return;
        }
        setOpen(false);
    }

    private void choose(Choice choice) {
        switch (choice) {
            case SEARCH:
                setOpen(false);
                if (targets.search != null) targets.search.performClick();
                return;
            case REPORT:
                if (targets.report == null) return;
                // Maps' sheet opens hidden; the panel grows once its tiles are read.
                report = Report.WAITING;
                tiles = new ArrayList<>();
                removeCallbacks(closeIdle);
                postDelayed(sheetLate, SHEET_WAIT_MS);
                if (beforeReport != null) beforeReport.run();
                targets.report.performClick();
                return;
            case SOUND:
                stepSound();
                setOpen(true); // Stays open, so the new state shows; closes after a while.
                invalidate();
                return;
            default:
        }
    }

    private static boolean sameLabels(List<Tile> a, List<Tile> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!a.get(i).label.equals(b.get(i).label)) return false;
        return true;
    }

    /** The sound state's name in Maps (UNMUTED, MINIMAL or MUTED), or null when unknown. */
    private String soundState() {
        Enum<?> state = soundStateOf(targets.sound);
        return state == null ? null : state.name();
    }

    /** Steps Maps' sound setting on: on, then alerts only, then muted, then on again. */
    private void stepSound() {
        View selector = targets.sound;
        if (!(selector instanceof ViewGroup)) return;
        String now = soundState();
        String next = "UNMUTED".equals(now) ? "MINIMAL" : "MINIMAL".equals(now) ? "MUTED" : "UNMUTED";
        ViewGroup group = (ViewGroup) selector;
        for (int i = 0; i < group.getChildCount(); i++) {
            Enum<?> option = soundStateOf(group.getChildAt(i));
            if (option != null && next.equals(option.name())) {
                group.getChildAt(i).performClick();
                return;
            }
        }
    }

    /** The first field of {@code view}'s class holding a sound state (an enum with an UNMUTED constant). */
    private static Enum<?> soundStateOf(View view) {
        if (view == null) return null;
        for (Class<?> type = view.getClass(); type != null && type != View.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (!field.getType().isEnum()) continue;
                Object[] constants = field.getType().getEnumConstants();
                boolean sound = false;
                for (Object constant : constants) if ("UNMUTED".equals(((Enum<?>) constant).name())) sound = true;
                if (!sound) continue;
                field.setAccessible(true);
                try { return (Enum<?>) field.get(view); }
                catch (IllegalAccessException error) { return null; }
            }
        }
        return null;
    }

    private static float clamp(float value) { return value < 0 ? 0 : value > 1 ? 1 : value; }
}
