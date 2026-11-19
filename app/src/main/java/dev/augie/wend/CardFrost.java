package dev.augie.wend;

import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;

/**
 * Frosted glass for a card over the moving background: the background's pixels under the card,
 * blurred ({@link MovingBackground#frost}), drawn under the card's glass tint and cut to its
 * continuous corners. Each of the background's frames brings the card new pixels, matched to the
 * frame on screen, so the frost moves with the background around the card. Until the first frame,
 * and without OpenGL, the card is plain tinted glass.
 */
final class CardFrost implements MovingBackground.Watcher, View.OnLayoutChangeListener, View.OnAttachStateChangeListener {
    private final View card;
    private final MovingBackground background;
    private final int[] cardAt = new int[2], behindAt = new int[2];
    private final Rect area = new Rect();
    private SquircleDrawable glass;

    private CardFrost(View card, MovingBackground background) {
        this.card = card;
        this.background = background;
    }

    /** Frosts {@code card}, whose background is {@code glass}, from now on while it is attached. */
    static CardFrost frost(View card, MovingBackground background, SquircleDrawable glass) {
        CardFrost frost = new CardFrost(card, background);
        frost.glass = glass;
        card.addOnLayoutChangeListener(frost);
        card.addOnAttachStateChangeListener(frost);
        if (card.isAttachedToWindow()) frost.place();
        return frost;
    }

    /** The card's glass was replaced (as when its tint changes): the frost moves to it. */
    void glass(SquircleDrawable next) {
        glass = next;
        frame();
    }

    @Override public void frame() {
        MovingBackground.Pixels shown = background.probed(this);
        if (shown == null) return;
        RectF at = new RectF(shown.at);
        at.offset(-(cardAt[0] - behindAt[0]), -(cardAt[1] - behindAt[1]));
        glass.backdrop(shown.bitmap, at);
    }

    @Override public void onLayoutChange(View view, int left, int top, int right, int bottom,
            int oldLeft, int oldTop, int oldRight, int oldBottom) {
        place();
    }

    @Override public void onViewAttachedToWindow(View view) { place(); }

    @Override public void onViewDetachedFromWindow(View view) { background.frost(this, new Rect()); }

    private void place() {
        card.getLocationInWindow(cardAt);
        background.getLocationInWindow(behindAt);
        int x = cardAt[0] - behindAt[0], y = cardAt[1] - behindAt[1];
        area.set(x, y, x + card.getWidth(), y + card.getHeight());
        background.frost(this, area);
    }
}
