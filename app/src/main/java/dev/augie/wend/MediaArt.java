package dev.augie.wend;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;

/**
 * The media card's picture: a square as big as its box allows, centered, with the card's inner
 * corners. It shows the track's art or, with none, a music note on a faint tile, so the card keeps
 * its shape and the music app is named once, by the button under it.
 */
final class MediaArt extends View {
    private final SquircleDrawable tile;
    private final Ui.Symbol note = new Ui.Symbol(Ui.Icon.MUSIC, 0x80F1F6FB);
    private SquircleDrawable picture;
    private Bitmap shown;

    MediaArt(Context context) {
        super(context);
        tile = Ui.inner(context, 0x1AFFFFFF);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** @param art the track's art, or null for the placeholder */
    void show(Bitmap art) {
        if (art == shown) return;
        shown = art;
        picture = art == null ? null : Ui.inner(getContext(), 0).picture(art);
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        int side = Math.min(getWidth(), getHeight());
        if (side <= 0) return;
        int left = (getWidth() - side) / 2, top = (getHeight() - side) / 2;
        if (picture != null) {
            picture.setBounds(left, top, left + side, top + side);
            picture.draw(canvas);
            return;
        }
        tile.setBounds(left, top, left + side, top + side);
        tile.draw(canvas);
        int glyph = Math.round(side * .36f);
        note.setBounds(left + (side - glyph) / 2, top + (side - glyph) / 2, left + (side + glyph) / 2, top + (side + glyph) / 2);
        note.draw(canvas);
    }
}
