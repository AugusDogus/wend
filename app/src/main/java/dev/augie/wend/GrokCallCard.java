package dev.augie.wend;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

/**
 * PROTOTYPE: Grok Bot's voice call as a card of Wend's glass, in place of the media card while
 * the call lasts: what the bot is doing, the bot itself ({@link GrokAvatar}), the call's latest
 * words (the caller's muted, the bot's bright), and the call's mute and hang-up, which press Grok
 * Bot's own. Its type is xAI's, from the installed Grok Bot, or Wend's without it. Main thread.
 */
@SuppressLint("ViewConstructor")
final class GrokCallCard extends FrameLayout {
    /** How many of the latest lines show, oldest faintest. */
    private static final int SHOWN = 2;
    private static final int RED = 0xFFFF3B30, KEY = 0x33FFFFFF;
    private final TextView status;
    private final GrokAvatar avatar;
    private final TextView[] words = new TextView[SHOWN];
    private final ImageButton mute, hangUp;
    private final Glyph micGlyph;
    private final Typeface medium, regular;

    GrokCallCard(Context context) {
        super(context);
        setBackground(Ui.glass(context));
        medium = xaiType(context, "xvf_medium", Ui.medium());
        regular = xaiType(context, "xvf_regular", Typeface.DEFAULT);
        int space = Ui.dp(context, Ui.SPACE_DP);
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        // Grok Bot's face overhangs its box as it moves; the card's glass still ends at its edge.
        column.setClipChildren(false);
        column.setPadding(space * 2, space * 2, space * 2, space * 2);
        status = new TextView(context);
        status.setTextColor(Ui.TEXT);
        status.setTextSize(19);
        status.setTypeface(medium);
        status.setGravity(Gravity.CENTER);
        status.setSingleLine();
        column.addView(status, new LinearLayout.LayoutParams(-1, -2));
        avatar = new GrokAvatar(context);
        int size = Ui.dp(context, 150);
        LinearLayout.LayoutParams avatarAt = new LinearLayout.LayoutParams(size, size);
        avatarAt.topMargin = space;
        avatarAt.bottomMargin = space;
        column.addView(avatar, avatarAt);
        for (int i = 0; i < SHOWN; i++) {
            TextView line = new TextView(context);
            line.setTextSize(16);
            line.setGravity(Gravity.CENTER);
            line.setMaxLines(3);
            line.setEllipsize(TextUtils.TruncateAt.START);
            line.setLineSpacing(0, 1.1f);
            LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(-1, -2);
            at.topMargin = i == 0 ? 0 : Ui.dp(context, 8);
            column.addView(line, at);
            words[i] = line;
        }
        // Mute and hang up, side by side, as CarPlay and Grok Bot's own call bar place them.
        LinearLayout keys = new LinearLayout(context);
        keys.setOrientation(LinearLayout.HORIZONTAL);
        keys.setGravity(Gravity.CENTER);
        micGlyph = new Glyph(false, Ui.dp(context, 24));
        mute = key(context, micGlyph, KEY, "Mute", () -> GrokCalls.control(getContext(), "mute"));
        hangUp = key(context, new Glyph(true, Ui.dp(context, 26)), RED, "Hang up", () -> GrokCalls.control(getContext(), "hangup"));
        int keyHeight = Ui.dp(context, 52), keyWidth = Ui.dp(context, 88);
        keys.addView(mute, new LinearLayout.LayoutParams(keyWidth, keyHeight));
        LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(keyWidth, keyHeight);
        second.leftMargin = space;
        keys.addView(hangUp, second);
        addView(column, new LayoutParams(-1, -1, Gravity.TOP));
        LayoutParams keysAt = new LayoutParams(-1, keyHeight, Gravity.BOTTOM);
        keysAt.bottomMargin = space * 2;
        addView(keys, keysAt);
    }

    /** The card's glass frosts what of {@code background} is behind it, as the media card's does. */
    void showOver(MovingBackground background) { CardFrost.frost(this, background, Ui.dp(getContext(), Ui.CARD_RADIUS_DP)); }

    void show(GrokCall call) {
        GrokCall.Phase phase = call.phase();
        String name = call.bot() == null || call.bot().name.isEmpty() ? "Grok" : call.bot().name;
        status.setText(phase == GrokCall.Phase.CONNECTING ? "Calling " + name
                : phase == GrokCall.Phase.THINKING ? name + " is thinking"
                : phase == GrokCall.Phase.SPEAKING ? name + " is speaking"
                : phase == GrokCall.Phase.RECONNECTING ? "Reconnecting"
                : phase == GrokCall.Phase.ENDED ? call.unanswered() ? "Grok didn't answer" : "Call ended"
                : call.muted() ? "You're muted" : name + " is listening");
        avatar.bot(call.bot());
        avatar.phase(phase);
        boolean live = phase != GrokCall.Phase.ENDED;
        mute.setEnabled(live);
        hangUp.setEnabled(live);
        mute.setAlpha(live ? 1 : .4f);
        hangUp.setAlpha(live ? 1 : .4f);
        micGlyph.muted = call.muted();
        // Muted, the key turns light, as Grok Bot's and iOS's do.
        ((android.graphics.drawable.GradientDrawable) mute.getBackground()).setColor(call.muted() ? 0xFFF1F6FB : KEY);
        mute.setContentDescription(call.muted() ? "Unmute" : "Mute");
        mute.invalidate();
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
            boolean bot = said.speaker == GrokCall.Speaker.GROK;
            line.setTextColor(bot ? Ui.TEXT : Ui.MUTED);
            line.setTypeface(bot ? medium : regular);
            line.setAlpha(i == SHOWN - 1 ? 1 : .55f);
        }
    }

    @Override protected void onDetachedFromWindow() {
        avatar.phase(GrokCall.Phase.NONE);
        super.onDetachedFromWindow();
    }

    private static ImageButton key(Context context, Drawable glyph, int color, String label, Runnable press) {
        ImageButton key = new ImageButton(context);
        android.graphics.drawable.GradientDrawable pill = new android.graphics.drawable.GradientDrawable();
        pill.setColor(color);
        pill.setCornerRadius(Ui.dp(context, 26));
        key.setBackground(pill);
        key.setForeground(Ui.ripple(context, 26));
        key.setImageDrawable(glyph);
        key.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        key.setPadding(0, 0, 0, 0);
        key.setContentDescription(label);
        key.setOnClickListener(view -> press.run());
        return key;
    }

    /** One of xAI's typefaces from the installed Grok Bot, or {@code fallback}. */
    private static Typeface xaiType(Context context, String name, Typeface fallback) {
        try {
            Resources grok = context.createPackageContext(GrokCalls.GROK, 0).getResources();
            int id = grok.getIdentifier(name, "font", GrokCalls.GROK);
            if (id != 0) return grok.getFont(id);
        } catch (Exception unreadable) {
            Log.w("Wend", "Could not read Grok Bot's " + name + " typeface; the call card uses Wend's", unreadable);
        }
        return fallback;
    }

    /** A microphone (struck through when muted) or a hung-up handset, white, in a 24-unit box. */
    private static final class Glyph extends Drawable {
        private final boolean handset;
        private final int size;
        boolean muted;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        Glyph(boolean handset, int size) {
            this.handset = handset;
            this.size = size;
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override public void draw(Canvas canvas) {
            float u = getBounds().width() / 24f;
            canvas.save();
            canvas.translate(getBounds().left, getBounds().top);
            canvas.scale(u, u);
            int ink = !handset && muted ? 0xFF111111 : 0xFFFFFFFF;
            paint.setColor(ink);
            if (handset) {
                // A receiver laid down: a broad arc with its ends turned down.
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(3.2f);
                rect.set(3, 8, 21, 22);
                canvas.drawArc(rect, 200, 140, false, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(2, 11.5f, 7.5f, 16, 1.6f, 1.6f, paint);
                canvas.drawRoundRect(16.5f, 11.5f, 22, 16, 1.6f, 1.6f, paint);
            } else {
                paint.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(9, 3, 15, 15, 3, 3, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.8f);
                rect.set(6, 6, 18, 17.5f);
                canvas.drawArc(rect, 0, 180, false, paint);
                canvas.drawLine(12, 17.5f, 12, 21, paint);
                if (muted) {
                    paint.setStrokeWidth(2.2f);
                    canvas.drawLine(5, 4, 19, 20, paint);
                }
            }
            canvas.restore();
        }

        @Override public int getIntrinsicWidth() { return size; }

        @Override public int getIntrinsicHeight() { return size; }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }

        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
