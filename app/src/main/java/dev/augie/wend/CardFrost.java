package dev.augie.wend;

import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * Frosted glass for a card over the moving background: the background draws itself blurred within
 * the card's continuous-corner shape ({@link MovingBackground#frost}), under the card's own tint.
 * The shape follows the card's layout; without OpenGL the card is plain tinted glass.
 */
final class CardFrost implements View.OnLayoutChangeListener, View.OnAttachStateChangeListener {
    private final View card;
    private final MovingBackground background;
    private final float radius;
    private final int[] cardAt = new int[2], behindAt = new int[2];
    private final RectF bounds = new RectF();
    private final Path shape = new Path();

    private CardFrost(View card, MovingBackground background, float radius) {
        this.card = card;
        this.background = background;
        this.radius = radius;
    }

    /** Frosts {@code card}, with corners {@code radius} pixels round, while it is attached. */
    static void frost(View card, MovingBackground background, float radius) {
        CardFrost frost = new CardFrost(card, background, radius);
        card.addOnLayoutChangeListener(frost);
        card.addOnAttachStateChangeListener(frost);
        if (card.isAttachedToWindow()) frost.place();
    }

    @Override public void onLayoutChange(View view, int left, int top, int right, int bottom,
            int oldLeft, int oldTop, int oldRight, int oldBottom) {
        place();
    }

    @Override public void onViewAttachedToWindow(View view) { place(); }

    @Override public void onViewDetachedFromWindow(View view) { background.frost(this, null); }

    private void place() {
        if (card.getWidth() == 0) return;
        card.getLocationInWindow(cardAt);
        background.getLocationInWindow(behindAt);
        float x = cardAt[0] - behindAt[0], y = cardAt[1] - behindAt[1];
        bounds.set(x, y, x + card.getWidth(), y + card.getHeight());
        Squircle.path(bounds, radius, radius, radius, radius, shape);
        background.frost(this, shape);
    }
}
