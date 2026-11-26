package dev.augie.wend;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

final class Ui {
    static final int BACKGROUND = Color.rgb(17, 29, 42);
    static final int PANEL = Color.rgb(28, 45, 64);
    static final int TEXT = Color.rgb(241, 246, 251);
    static final int MUTED = Color.rgb(168, 185, 204);
    static final int ACCENT = Color.rgb(132, 191, 255);
    /** Pressed-state ripple, an accent tint. */
    static final int RIPPLE = 0x3384BFFF;
    /** A settings card on sheet glass, and the hairlines between its rows. */
    static final int CARD = 0x14FFFFFF;
    static final int DIVIDER = 0x17FFFFFF;
    /**
     * The home screen's one spacing unit and its two corner radii. Cards (Maps, media) and the dock
     * bar sit {@link #SPACE_DP} from the screen's edges and from each other and keep it as their
     * inner padding; containers have continuous corners of {@link #CARD_RADIUS_DP}, and whatever
     * sits inside one, inset by the padding, {@link #INNER_RADIUS_DP}: the same curve, concentric.
     */
    static final int SPACE_DP = 12, CARD_RADIUS_DP = 28, INNER_RADIUS_DP = CARD_RADIUS_DP - SPACE_DP;
    static final int MARGIN_DP = SPACE_DP, CARD_GAP_DP = SPACE_DP;
    /** A free-standing app icon's corner radius as a share of its size, as Apple's icons have it. */
    static final float ICON_CORNER = .2237f;
    /** A card's frosted glass over the background: a deep tint that reads as a panel, and a faint light edge. */
    static final int GLASS = 0x9E0B0D1E, GLASS_EDGE = 0x2EFFFFFF;
    /** Controls that cannot be used right now keep their place at this opacity. */
    static final float DISABLED_ALPHA = 0.38f;

    enum Icon { APPS, SETTINGS, PLAY, PAUSE, PREVIOUS, NEXT, CLOSE, BACK, ADD, REMOVE, UP, DOWN, FORWARD, FULLSCREEN, PIN, MUSIC }

    private Ui() { }

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable surface(Context context, int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, radius));
        return drawable;
    }

    /** A card of glass with continuous {@link #CARD_RADIUS_DP} corners. */
    static SquircleDrawable glass(Context context) { return glass(context, GLASS); }

    /** A card of glass in {@code color}, such as {@link #GLASS} tinted by what the card shows. */
    static SquircleDrawable glass(Context context, int color) {
        return new SquircleDrawable(color, dp(context, CARD_RADIUS_DP)).edge(GLASS_EDGE, Math.max(1, dp(context, 1) / 2f));
    }

    /** @return {@code drawable} drawn into a square bitmap {@code size} pixels wide */
    static android.graphics.Bitmap bitmap(Drawable drawable, int size) {
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(bitmap);
        drawable.setBounds(0, 0, size, size);
        drawable.draw(canvas);
        return bitmap;
    }

    /**
     * An app's icon in continuous corners {@code radius} pixels round, with a faint edge so dark
     * icons (Spotify's, Plex's) keep their shape on the dark glass.
     */
    static SquircleDrawable appIcon(Context context, android.graphics.Bitmap icon, float radius) {
        return new SquircleDrawable(0, radius).picture(icon).edge(0x1AFFFFFF, Math.max(1, dp(context, 1) / 2f));
    }

    /** A shape inside a card, with the card's corners brought in by its padding. */
    static SquircleDrawable inner(Context context, int color) {
        return new SquircleDrawable(color, dp(context, INNER_RADIUS_DP));
    }

    /** @return {@link #GLASS} with a share of {@code tint}'s color in it, its opacity kept */
    static int tintedGlass(int tint, float share) {
        int r = Math.round((GLASS >> 16 & 0xff) * (1 - share) + (tint >> 16 & 0xff) * share);
        int g = Math.round((GLASS >> 8 & 0xff) * (1 - share) + (tint >> 8 & 0xff) * share);
        int b = Math.round((GLASS & 0xff) * (1 - share) + (tint & 0xff) * share);
        return (GLASS & 0xff000000) | r << 16 | g << 8 | b;
    }

    static GradientDrawable wallpaper() {
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF283B45, 0xFF222C36, 0xFF19212A});
    }

    static TextView text(Context context, String value, int size, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setFontFeatureSettings("tnum");
        view.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        view.setIncludeFontPadding(false);
        return view;
    }

    static Typeface medium() { return Typeface.create("sans-serif-medium", Typeface.NORMAL); }

    /** A rounded group of settings rows that clips their press ripples to its corners. */
    static LinearLayout card(Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(inner(context, CARD));
        card.setClipToOutline(true);
        return card;
    }

    /** A small muted heading above a card, aligned with the card's text. */
    static TextView sectionLabel(Context context, String label) {
        TextView view = text(context, label, 14, MUTED);
        view.setTypeface(medium());
        view.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        view.setPaddingRelative(dp(context, SPACE_DP), 0, dp(context, SPACE_DP), 0);
        return view;
    }

    /** A press ripple clipped to a visible shape. */
    static RippleDrawable pressable(Drawable shape) {
        return new RippleDrawable(ColorStateList.valueOf(RIPPLE), shape, null);
    }

    /**
     * A press ripple over a transparent background, clipped to rounded corners. The mask must
     * be explicit: Android masks a ripple by its content, and transparent content hides it.
     */
    static RippleDrawable ripple(Context context, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(RIPPLE), null, surface(context, Color.WHITE, radius));
    }

    static TextView action(Context context, String label, Runnable action) {
        TextView button = text(context, label, 16, ACCENT);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(context, 48));
        button.setBackground(pressable(surface(context, PANEL, 12)));
        button.setOnClickListener(v -> action.run());
        button.setFocusable(true);
        button.setAccessibilityDelegate(new android.view.View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(android.view.View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
        return button;
    }

    static ImageButton iconButton(Context context, Icon icon, String label, Runnable action) {
        ImageButton button = new ImageButton(context);
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.setImageDrawable(new Symbol(icon, TEXT));
        button.setContentDescription(label);
        button.setBackground(ripple(context, 16));
        int padding = dp(context, 12);
        button.setPadding(padding, padding, padding, padding);
        button.setMinimumWidth(dp(context, 48));
        button.setMinimumHeight(dp(context, 48));
        button.setOnClickListener(v -> action.run());
        return button;
    }

    static final class Symbol extends Drawable {
        private final Icon icon;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Symbol(Icon icon, int color) {
            this.icon = icon;
            // Directional glyphs point the other way in right-to-left layouts.
            setAutoMirrored(icon == Icon.BACK || icon == Icon.FORWARD);
            paint.setColor(color);
            paint.setStrokeWidth(2);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override public void draw(Canvas canvas) {
            // A see-through glyph is drawn opaque into a layer that is then made see-through, so
            // where its shapes overlap (a note's stem on its head) it is no darker than elsewhere.
            int alpha = paint.getAlpha();
            if (alpha < 255) {
                canvas.saveLayerAlpha(getBounds().left, getBounds().top, getBounds().right, getBounds().bottom, alpha);
                paint.setAlpha(255);
            } else canvas.save();
            float size = Math.min(getBounds().width(), getBounds().height());
            canvas.translate(getBounds().centerX() - size / 2, getBounds().centerY() - size / 2);
            canvas.scale(size / 24, size / 24);
            if (isAutoMirrored() && getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) canvas.scale(-1, 1, 12, 12);
            paint.setStyle(Paint.Style.FILL);
            switch (icon) {
                case BACK:
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawLine(19, 12, 5, 12, paint);
                    polyline(canvas, 11, 6, 5, 12, 11, 18); break;
                case FORWARD:
                    paint.setStyle(Paint.Style.STROKE);
                    polyline(canvas, 9, 6, 15, 12, 9, 18); break;
                case UP:
                    paint.setStyle(Paint.Style.STROKE);
                    polyline(canvas, 6, 15, 12, 9, 18, 15); break;
                case DOWN:
                    paint.setStyle(Paint.Style.STROKE);
                    polyline(canvas, 6, 9, 12, 15, 18, 9); break;
                case ADD:
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawLine(12, 5, 12, 19, paint);
                    canvas.drawLine(5, 12, 19, 12, paint); break;
                case REMOVE:
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawCircle(12, 12, 8.5f, paint);
                    canvas.drawLine(8, 12, 16, 12, paint); break;
                case CLOSE:
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawLine(6, 6, 18, 18, paint);
                    canvas.drawLine(18, 6, 6, 18, paint); break;
                case FULLSCREEN:
                    paint.setStyle(Paint.Style.STROKE);
                    polyline(canvas, 4, 9, 4, 4, 9, 4);
                    polyline(canvas, 15, 4, 20, 4, 20, 9);
                    polyline(canvas, 20, 15, 20, 20, 15, 20);
                    polyline(canvas, 9, 20, 4, 20, 4, 15); break;
                case PLAY: triangle(canvas, 7, 4, 20, 12, 7, 20); break;
                case PIN: {
                    // A map pin: a round head with a hole, drawn down to a point.
                    Path pin = new Path();
                    pin.moveTo(12, 2);
                    pin.cubicTo(8.13f, 2, 5, 5.13f, 5, 9);
                    pin.cubicTo(5, 14.25f, 12, 22, 12, 22);
                    pin.cubicTo(12, 22, 19, 14.25f, 19, 9);
                    pin.cubicTo(19, 5.13f, 15.87f, 2, 12, 2);
                    pin.close();
                    pin.addCircle(12, 9, 2.5f, Path.Direction.CW);
                    pin.setFillType(Path.FillType.EVEN_ODD);
                    canvas.drawPath(pin, paint);
                    break;
                }
                case MUSIC: {
                    // Two beamed eighth notes.
                    canvas.drawCircle(7.5f, 17.5f, 3, paint);
                    canvas.drawCircle(17, 15.5f, 3, paint);
                    canvas.drawRect(9.5f, 6, 10.5f + .5f, 17.5f, paint);
                    canvas.drawRect(19, 4, 20.5f, 15.5f, paint);
                    Path beam = new Path();
                    beam.moveTo(9.5f, 5.5f);
                    beam.lineTo(20.5f, 3);
                    beam.lineTo(20.5f, 6.5f);
                    beam.lineTo(9.5f, 9);
                    beam.close();
                    canvas.drawPath(beam, paint);
                    break;
                }
                case PAUSE:
                    canvas.drawRoundRect(6, 4, 10, 20, 1, 1, paint);
                    canvas.drawRoundRect(14, 4, 18, 20, 1, 1, paint); break;
                case NEXT:
                    triangle(canvas, 4, 5, 15, 12, 4, 19);
                    canvas.drawRoundRect(17, 5, 20, 19, 1, 1, paint); break;
                case PREVIOUS:
                    triangle(canvas, 20, 5, 9, 12, 20, 19);
                    canvas.drawRoundRect(4, 5, 7, 19, 1, 1, paint); break;
                case APPS:
                    for (int x = 4; x <= 16; x += 6)
                        for (int y = 4; y <= 16; y += 6)
                            canvas.drawRoundRect(x, y, x + 3, y + 3, 1, 1, paint);
                    break;
                case SETTINGS: {
                    // An eight-tooth gear, outlined, with its hub: radial, so its box centre is its visual centre.
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeJoin(Paint.Join.ROUND);
                    Path gear = new Path();
                    for (int tooth = 0; tooth < 8; tooth++) {
                        double at = Math.toRadians(45 * tooth);
                        double[] angles = {-22.5, -12, -12, 12, 12, 22.5};
                        double[] radii = {8, 8, 10, 10, 8, 8};
                        for (int k = 0; k < 6; k++) {
                            double a = at + Math.toRadians(angles[k]);
                            float x = (float) (12 + radii[k] * Math.sin(a)), y = (float) (12 - radii[k] * Math.cos(a));
                            if (tooth == 0 && k == 0) gear.moveTo(x, y);
                            else gear.lineTo(x, y);
                        }
                    }
                    gear.close();
                    canvas.drawPath(gear, paint);
                    canvas.drawCircle(12, 12, 3, paint);
                    break;
                }
            }
            canvas.restore();
            paint.setAlpha(alpha);
        }

        private void polyline(Canvas canvas, float a, float b, float c, float d, float e, float f) {
            Path path = new Path();
            path.moveTo(a, b); path.lineTo(c, d); path.lineTo(e, f);
            canvas.drawPath(path, paint);
        }

        private void triangle(Canvas canvas, float a, float b, float c, float d, float e, float f) {
            Path path = new Path();
            path.moveTo(a, b); path.lineTo(c, d); path.lineTo(e, f); path.close();
            canvas.drawPath(path, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return 24; }
        @Override public int getIntrinsicHeight() { return 24; }
    }
}
