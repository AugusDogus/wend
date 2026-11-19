package dev.augie.wend.mapsbridge;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * One frosted glass button in place of Maps' column of map buttons during guidance, which a card
 * this short cuts off. A tap opens it into a capsule, growing to its left, of what the column held:
 * search along the route, report, and sound (which steps through on, alerts only, and muted); the
 * button becomes its close. Each choice presses Maps' own (hidden) button, so Maps does the work.
 *
 * <p>It draws everything itself over the whole card and never lays out while it moves, so opening
 * and closing cost Maps no layout. Touches outside the button pass to the map while it is closed;
 * while it is open, a touch outside closes it, as on iOS.
 */
final class NavMenu extends View {
    /** The button and each choice, a 48 dp circle; its distance from the card's edges, 12 dp. */
    private static final int SLOT_DP = 48;
    private static final long OPEN_MS = 300, CLOSE_MS = 220, IDLE_MS = 5000;

    enum Choice { SEARCH, REPORT, SOUND }

    /** Maps' buttons and its sound selector, which choices press; any may be missing. */
    static final class Targets {
        View search, report, sound;
    }

    private final float density, slot;
    private final PanelStyle.Glass glass;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG), pressedFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path glyph = new Path();
    private final RectF capsule = new RectF();
    private final List<Choice> choices = new ArrayList<>();
    private Targets targets = new Targets();
    private final ValueAnimator motion = ValueAnimator.ofFloat(0, 1);
    /** How open, 0 to 1, as drawn now. */
    private float open;
    private boolean opening;
    /** The button's right and bottom edges in this view. */
    private float right, bottom;
    private int pressed = -1;
    private final Runnable closeIdle = () -> setOpen(false);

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
        motion.addUpdateListener(animation -> {
            open = (float) animation.getAnimatedValue();
            invalidate();
        });
        setContentDescription("Map options");
    }

    /** Places the button so it ends {@code right} and {@code bottom} pixels into this view, and finds its choices. */
    void update(float right, float bottom, Targets now) {
        targets = now;
        List<Choice> next = new ArrayList<>();
        if (now.search != null) next.add(Choice.SEARCH);
        if (now.report != null) next.add(Choice.REPORT);
        if (now.sound != null) next.add(Choice.SOUND);
        if (right != this.right || bottom != this.bottom || !next.equals(choices)) {
            this.right = right;
            this.bottom = bottom;
            choices.clear();
            choices.addAll(next);
            invalidate();
        }
    }

    void setOpen(boolean wanted) {
        removeCallbacks(closeIdle);
        if (wanted) postDelayed(closeIdle, IDLE_MS);
        if (wanted == opening && (motion.isRunning() || open == (wanted ? 1 : 0))) return;
        opening = wanted;
        motion.cancel();
        // From wherever it is, so a tap mid-motion turns it around smoothly.
        motion.setFloatValues(open, wanted ? 1 : 0);
        motion.setDuration(Math.round((wanted ? OPEN_MS : CLOSE_MS) * Math.abs((wanted ? 1 : 0) - open)));
        motion.setInterpolator(wanted ? new PathInterpolator(.23f, 1, .32f, 1) : new PathInterpolator(.4f, 0, .2f, 1));
        motion.start();
    }

    /** Closes at once, as when guidance ends. */
    void reset() {
        removeCallbacks(closeIdle);
        motion.cancel();
        open = 0;
        opening = false;
        pressed = -1;
        invalidate();
    }

    private float width() { return slot + open * slot * choices.size(); }

    @Override protected void onDraw(Canvas canvas) {
        if (right <= 0) return;
        float w = width();
        capsule.set(right - w, bottom - slot, right, bottom);
        glass.setBounds(Math.round(capsule.left), Math.round(capsule.top), Math.round(capsule.right), Math.round(capsule.bottom));
        glass.draw(canvas);
        int save = canvas.save();
        canvas.clipRect(capsule);
        // The choices come out of the button one after another, each sliding and fading in.
        for (int i = 0; i < choices.size(); i++) {
            float cx = right - slot * (i + 1.5f), cy = bottom - slot / 2;
            float shown = clamp((open - .1f * i) / .7f);
            if (shown <= 0) continue;
            float slide = (1 - shown) * slot * .35f;
            if (pressed == i + 1) canvas.drawCircle(cx, cy, slot / 2 - 4 * density, pressedFill);
            ink.setAlpha(Math.round(255 * shown));
            drawChoice(canvas, choices.get(i), cx + slide, cy);
        }
        canvas.restoreToCount(save);
        // The button: three dots turning into a close as it opens.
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

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        float w = width();
        boolean inside = event.getY() >= bottom - slot && event.getY() <= bottom
                && event.getX() >= right - w && event.getX() <= right;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (!inside) {
                if (!opening) return false; // Closed: the map takes it.
                setOpen(false);
                return true; // Open: a touch outside only closes it.
            }
            pressed = (int) ((right - event.getX()) / slot);
            invalidate();
            return true;
        }
        if (pressed < 0) return false;
        if (action == MotionEvent.ACTION_MOVE) {
            int now = inside ? (int) ((right - event.getX()) / slot) : -1;
            if (now != pressed) {
                pressed = -2; // Moved off: nothing is pressed on lift.
                invalidate();
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            int chosen = pressed;
            pressed = -1;
            invalidate();
            if (chosen == 0) setOpen(!opening);
            else if (chosen > 0 && chosen <= choices.size()) choose(choices.get(chosen - 1));
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            pressed = -1;
            invalidate();
        }
        return true;
    }

    private void choose(Choice choice) {
        switch (choice) {
            case SEARCH:
                setOpen(false);
                if (targets.search != null) targets.search.performClick();
                return;
            case REPORT:
                setOpen(false);
                if (targets.report != null) targets.report.performClick();
                return;
            case SOUND:
                stepSound();
                setOpen(true); // Stays open, so the new state shows; closes after a while.
                invalidate();
                return;
            default:
        }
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
