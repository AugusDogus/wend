package dev.augie.wend;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.media.AudioAttributes;
import org.junit.Test;

public final class GuidanceVoiceTest {
    @Test public void mapsSpeakingItsGuidanceCounts() {
        assertTrue(GuidanceVoice.speaks(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, GuidanceVoice.STARTED));
    }

    @Test public void aGuidancePlayerHeldOpenBetweenPromptsDoesNot() {
        assertFalse(GuidanceVoice.speaks(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, 3));
        assertFalse(GuidanceVoice.speaks(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, 1));
    }

    @Test public void musicAndTheCallItselfDoNot() {
        assertFalse(GuidanceVoice.speaks(AudioAttributes.USAGE_MEDIA, GuidanceVoice.STARTED));
        assertFalse(GuidanceVoice.speaks(AudioAttributes.USAGE_VOICE_COMMUNICATION, GuidanceVoice.STARTED));
    }

    @Test public void withItsStateUnreadableAGuidancePlayerCounts() {
        assertTrue(GuidanceVoice.speaks(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, -1));
    }
}
