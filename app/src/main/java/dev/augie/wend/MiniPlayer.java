package dev.augie.wend;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * PROTOTYPE: the media card made small, for Home layouts that give Maps the room: the art, the
 * title over the artist, and play, in one row of glass. It shows what {@link MediaPanel} shows (the
 * panel stays the source, out of sight) and plays through it.
 */
@SuppressLint("ViewConstructor")
final class MiniPlayer extends LinearLayout {
    private final MediaPanel media;
    private final ImageView art;
    private final TextView title, artist;
    private final ImageButton play;
    private Bitmap shown;

    /** @param height the row's height in dp, art and padding included */
    MiniPlayer(Context context, MediaPanel media, int height, int radiusDp, boolean overMap) {
        super(context);
        this.media = media;
        int space = Ui.dp(context, Ui.SPACE_DP), inner = Ui.dp(context, Math.max(8, radiusDp - Ui.SPACE_DP));
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(space, space, space, space);
        setBackground(Ui.glass(context, overMap ? 0xE60B0D1E : Ui.GLASS));
        int side = Ui.dp(context, height - 2 * Ui.SPACE_DP);
        art = new ImageView(context);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), inner);
            }
        });
        art.setClipToOutline(true);
        addView(art, new LayoutParams(side, side));
        LinearLayout words = new LinearLayout(context);
        words.setOrientation(VERTICAL);
        title = Ui.text(context, "", 15, Ui.TEXT);
        title.setTypeface(Ui.medium());
        artist = Ui.text(context, "", 13, Ui.MUTED);
        for (TextView text : new TextView[]{title, artist}) {
            text.setSingleLine(true);
            text.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(text, new LayoutParams(-1, -2));
        }
        LayoutParams wordsLayout = new LayoutParams(0, -2, 1);
        wordsLayout.leftMargin = space;
        wordsLayout.rightMargin = space;
        addView(words, wordsLayout);
        play = Ui.iconButton(context, Ui.Icon.PLAY, "Play", media::togglePlay);
        int round = Ui.dp(context, Math.min(44, height - 2 * Ui.SPACE_DP));
        play.setBackground(Ui.pressable(oval()));
        int glyph = round / 4;
        play.setPadding(glyph, glyph, glyph, glyph);
        addView(play, new LayoutParams(round, round));
        media.onRendered(this::render);
    }

    private static android.graphics.drawable.GradientDrawable oval() {
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        shape.setColor(Ui.TEXT);
        return shape;
    }

    private void render() {
        title.setText(media.nowTitle());
        artist.setText(media.nowArtist());
        Bitmap now = media.nowArt();
        if (now != shown) {
            shown = now;
            if (now != null) art.setImageBitmap(now);
            else art.setImageDrawable(new Ui.Symbol(Ui.Icon.MUSIC, Ui.MUTED));
            art.setBackgroundColor(0x24FFFFFF);
        }
        boolean playing = media.nowPlaying();
        play.setImageDrawable(new Ui.Symbol(playing ? Ui.Icon.PAUSE : Ui.Icon.PLAY, Ui.BACKGROUND));
        play.setContentDescription(playing ? "Pause" : "Play");
    }
}
