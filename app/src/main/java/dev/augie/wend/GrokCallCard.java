package dev.augie.wend;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

/**
 * PROTOTYPE: Grok Bot's voice call as a card of Wend's glass, in place of the media card while
 * the call lasts: what the bot is doing over an orb that moves with it, and the call's latest words,
 * the caller's muted, the bot's bright. Main thread.
 */
@SuppressLint("ViewConstructor")
final class GrokCallCard extends FrameLayout {
    /** How many of the latest lines show, oldest faintest. */
    private static final int SHOWN = 3;
    private final TextView status;
    private final Orb orb;
    private final TextView[] words = new TextView[SHOWN];

    GrokCallCard(Context context) {
        super(context);
        setBackground(Ui.glass(context));
        int space = Ui.dp(context, Ui.SPACE_DP);
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setPadding(space * 2, space * 2, space * 2, space * 2);
        status = new TextView(context);
        status.setTextColor(Ui.TEXT);
        status.setTextSize(20);
        status.setTypeface(Ui.medium());
        status.setGravity(Gravity.CENTER);
        column.addView(status, new LinearLayout.LayoutParams(-1, -2));
        orb = new Orb(context);
        int size = Ui.dp(context, 112);
        LinearLayout.LayoutParams orbAt = new LinearLayout.LayoutParams(size, size);
        orbAt.topMargin = space * 2;
        orbAt.bottomMargin = space * 2;
        column.addView(orb, orbAt);
        for (int i = 0; i < SHOWN; i++) {
            TextView line = new TextView(context);
            line.setTextSize(17);
            line.setGravity(Gravity.CENTER);
            line.setMaxLines(3);
            line.setEllipsize(TextUtils.TruncateAt.START);
            LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(-1, -2);
            at.topMargin = i == 0 ? 0 : Ui.dp(context, 6);
            column.addView(line, at);
            words[i] = line;
        }
        addView(column, new LayoutParams(-1, -1, Gravity.TOP));
    }

    /** The card's glass frosts what of {@code background} is behind it, as the media card's does. */
    void showOver(MovingBackground background) { CardFrost.frost(this, background, Ui.dp(getContext(), Ui.CARD_RADIUS_DP)); }

    void show(GrokCall call) {
        GrokCall.Phase phase = call.phase();
        status.setText(phase == GrokCall.Phase.CONNECTING ? "Calling Grok…"
                : phase == GrokCall.Phase.THINKING ? "Grok is thinking…"
                : phase == GrokCall.Phase.SPEAKING ? "Grok is speaking"
                : phase == GrokCall.Phase.ENDED ? "Call ended" : "Grok is listening");
        orb.phase(phase);
        List<GrokCall.Line> lines = call.lines();
        for (int i = 0; i < SHOWN; i++) {
            int index = lines.size() - SHOWN + i;
            TextView line = words[i];
            if (index < 0 || lines.get(index).text.isEmpty()) {
                line.setVisibility(View.GONE);
                continue;
            }
            GrokCall.Line said = lines.get(index);
            line.setVisibility(View.VISIBLE);
            line.setText(said.text);
            line.setTextColor(said.speaker == GrokCall.Speaker.GROK ? Ui.TEXT : Ui.MUTED);
            line.setTypeface(said.speaker == GrokCall.Speaker.GROK ? Ui.medium() : android.graphics.Typeface.DEFAULT);
            // The newest line reads full; older ones step back.
            line.setAlpha(i == SHOWN - 1 ? 1 : i == SHOWN - 2 ? .7f : .4f);
        }
    }

    @Override protected void onDetachedFromWindow() {
        orb.phase(GrokCall.Phase.NONE);
        super.onDetachedFromWindow();
    }

    /**
     * A warm orb that breathes slowly while the bot listens, shows three beats while it thinks, and
     * swells quickly while it speaks; still while connecting or ended.
     */
    private static final class Orb extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ValueAnimator clock = ValueAnimator.ofFloat(0, 1);
        private GrokCall.Phase phase = GrokCall.Phase.NONE;

        Orb(Context context) {
            super(context);
            dot.setColor(0xFFFFB066);
            clock.setRepeatCount(ValueAnimator.INFINITE);
            clock.setInterpolator(new LinearInterpolator());
            clock.addUpdateListener(animation -> invalidate());
        }

        void phase(GrokCall.Phase next) {
            if (next == phase) return;
            phase = next;
            boolean moving = next == GrokCall.Phase.LISTENING || next == GrokCall.Phase.THINKING || next == GrokCall.Phase.SPEAKING;
            clock.cancel();
            if (moving) {
                clock.setDuration(next == GrokCall.Phase.SPEAKING ? 700 : next == GrokCall.Phase.THINKING ? 1200 : 2600);
                clock.start();
            }
            invalidate();
        }

        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            paint.setShader(new RadialGradient(w * .4f, h * .35f, w * .6f, 0xFFFFC27A, 0xFFF26A1B, Shader.TileMode.CLAMP));
        }

        @Override protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(cx, cy) * .78f;
            Object value = clock.getAnimatedValue();
            float t = value == null ? 0 : (float) value;
            double wave = Math.sin(t * 2 * Math.PI);
            if (phase == GrokCall.Phase.THINKING) {
                // Three dots, each in turn the brightest.
                for (int i = 0; i < 3; i++) {
                    float lit = (float) Math.max(0, Math.cos((t * 3 - i) / 3 * 2 * Math.PI));
                    dot.setAlpha(Math.round(90 + 165 * lit));
                    canvas.drawCircle(cx + (i - 1) * r * .55f, cy, r * .16f, dot);
                }
                return;
            }
            float swell = phase == GrokCall.Phase.SPEAKING ? .10f : phase == GrokCall.Phase.LISTENING ? .04f : 0;
            paint.setAlpha(phase == GrokCall.Phase.ENDED || phase == GrokCall.Phase.CONNECTING ? 150 : 255);
            canvas.drawCircle(cx, cy, r * (1 - swell + swell * (float) wave), paint);
        }
    }
}
