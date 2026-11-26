package dev.augie.wend;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;

/**
 * The media card's picture, with the card's inner corners: a square centered in a box wider than
 * tall; in a taller box, as wide as the box and on its top edge, so the card's padding above it is
 * the same as beside it, and up to a quarter taller than wide (the art cropped to fill it). It shows the track's art or, with none, a music note on a faint tile, so the card keeps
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
        int w = getWidth(), h = getHeight(), side = Math.min(w, h);
        if (side <= 0) return;
        int left = (w - side) / 2, top = 0, width = side, height = side;
        if (h > w) {
            left = 0;
            height = Math.min(h, Math.round(w * 1.25f));
        }
        if (picture != null) {
            picture.setBounds(left, top, left + width, top + height);
            picture.draw(canvas);
            return;
        }
        tile.setBounds(left, top, left + width, top + height);
        tile.draw(canvas);
        int glyph = Math.round(side * .36f), cx = left + width / 2, cy = top + height / 2;
        note.setBounds(cx - glyph / 2, cy - glyph / 2, cx + glyph / 2, cy + glyph / 2);
        note.draw(canvas);
    }
}
