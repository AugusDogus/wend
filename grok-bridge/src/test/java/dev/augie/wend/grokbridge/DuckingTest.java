package dev.augie.wend.grokbridge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public final class DuckingTest {
    @Test public void theMusicDucksWhileTheDriverTalks() {
        assertEquals(Boolean.TRUE, Ducking.after("input_audio_buffer.speech_started"));
    }

    @Test public void itComesBackUpWhileTheDriverWaitsForTheReply() {
        assertEquals(Boolean.FALSE, Ducking.after("input_audio_buffer.speech_stopped"));
        assertEquals(Boolean.FALSE, Ducking.after("response.created"));
    }

    @Test public void itDucksAgainAsGrokAnswersAndWhileItListensAfter() {
        assertEquals(Boolean.TRUE, Ducking.after("response.output_audio.delta"));
        assertEquals(Boolean.TRUE, Ducking.after("response.audio.delta"));
        assertEquals(Boolean.TRUE, Ducking.after("response.done"));
        assertEquals(Boolean.TRUE, Ducking.after("response.cancelled"));
    }

    @Test public void otherEventsLeaveItAsItIs() {
        assertNull(Ducking.after("response.output_audio_transcript.delta"));
        assertNull(Ducking.after("session.updated"));
        assertNull(Ducking.after(null));
    }
}
