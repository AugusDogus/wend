package dev.augie.wend;

import android.media.session.PlaybackState;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class MediaProgressTest {
    private static PlaybackState state(int state, long position, long updatedAt) {
        return new PlaybackState.Builder().setState(state, position, 1f, updatedAt).build();
    }

    @Test public void aPlayingTrackMovesOnFromWhereTheSessionLastSaidItWas() {
        PlaybackState playing = state(PlaybackState.STATE_PLAYING, 30_000, 1_000);
        assertEquals(.25f, MediaProgress.played(playing, 120_000, 1_000), 1e-6f);
        assertEquals("Thirty seconds later", .5f, MediaProgress.played(playing, 120_000, 31_000), 1e-6f);
        assertEquals("Never past the end", 1f, MediaProgress.played(playing, 120_000, 999_000), 1e-6f);
    }

    @Test public void aPausedTrackStaysWhereItStopped() {
        PlaybackState paused = state(PlaybackState.STATE_PAUSED, 60_000, 1_000);
        assertEquals(.5f, MediaProgress.played(paused, 120_000, 61_000), 1e-6f);
    }

    @Test public void withoutALengthOrAPositionThereIsNoLine() {
        assertEquals(-1f, MediaProgress.played(state(PlaybackState.STATE_PLAYING, 0, 0), 0, 5_000), 0);
        assertEquals(-1f, MediaProgress.played(null, 120_000, 5_000), 0);
        assertEquals(-1f, MediaProgress.played(state(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 0),
                120_000, 5_000), 0);
    }
}
