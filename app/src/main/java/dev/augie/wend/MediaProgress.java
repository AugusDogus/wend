package dev.augie.wend;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.media.session.PlaybackState;
import android.view.View;

/** A thin line under the media card's title showing how far the track has played. */
final class MediaProgress extends View {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), played = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bar = new RectF();
    private float fraction;

    MediaProgress(Context context) {
        super(context);
        track.setColor(0x33FFFFFF);
        played.setColor(Ui.TEXT);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void show(float now) {
        if (now == fraction) return;
        fraction = now;
        invalidate();
    }

    /**
     * @param durationMs the track's length, 0 or less if the session gives none
     * @param nowMs {@code SystemClock.elapsedRealtime()}
     * @return how much of the track has played, 0 to 1, from where the session last said it was
     *     and how fast it plays; -1 when that is not known
     */
    static float played(PlaybackState state, long durationMs, long nowMs) {
        if (state == null || durationMs <= 0 || state.getPosition() < 0) return -1;
        long position = state.getPosition();
        if (state.getState() == PlaybackState.STATE_PLAYING && state.getLastPositionUpdateTime() > 0) {
            position += (long) ((nowMs - state.getLastPositionUpdateTime()) * state.getPlaybackSpeed());
        }
        return Math.max(0, Math.min(1, position / (float) durationMs));
    }

    @Override protected void onDraw(Canvas canvas) {
        float height = getHeight(), radius = height / 2;
        bar.set(0, 0, getWidth(), height);
        canvas.drawRoundRect(bar, radius, radius, track);
        bar.right = getWidth() * fraction;
        if (bar.right > 0) canvas.drawRoundRect(bar, radius, radius, played);
    }
}
