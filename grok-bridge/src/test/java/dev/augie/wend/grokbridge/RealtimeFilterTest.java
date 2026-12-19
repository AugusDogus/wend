package dev.augie.wend.grokbridge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public final class RealtimeFilterTest {
    private final RealtimeFilter filter = new RealtimeFilter();

    @Test public void theCallsSocketIsXaisRealtimeApi() {
        assertEquals(true, RealtimeFilter.isCall("wss://api.x.ai/v1/realtime?model=grok-voice"));
        assertEquals(false, RealtimeFilter.isCall("wss://api.x.ai/v1/other"));
        assertEquals(false, RealtimeFilter.isCall("wss://example.com/v1/realtime"));
        assertEquals(false, RealtimeFilter.isCall(null));
    }

    @Test public void wordsPassAsTheyAreAndTurnsAsTheirTypeAndItem() {
        String delta = "{\"type\":\"response.output_audio_transcript.delta\",\"item_id\":\"b1\",\"delta\":\"Done.\"}";
        assertEquals(delta, filter.forward(delta));
        assertEquals("{\"type\":\"input_audio_buffer.speech_started\",\"item_id\":\"u1\"}",
                filter.forward("{\"event_id\":\"e1\",\"type\":\"input_audio_buffer.speech_started\",\"item_id\":\"u1\"}"));
    }

    @Test public void theBotsAudioIsLeftOutButItsFirstChunkSaysItSpeaks() {
        String audio = "{\"type\":\"response.output_audio.delta\",\"response_id\":\"r1\",\"delta\":\"AAAABBBB\"}";
        assertEquals("{\"type\":\"response.output_audio.delta\",\"response_id\":\"r1\"}", filter.forward(audio));
        assertNull("Once a reply", filter.forward(audio));
        String next = "{\"type\":\"response.output_audio.delta\",\"response_id\":\"r2\",\"delta\":\"CCCC\"}";
        assertEquals("{\"type\":\"response.output_audio.delta\",\"response_id\":\"r2\"}", filter.forward(next));
    }

    @Test public void sessionAndResponseEventsPassAsTheirTypeAlone() {
        // A session's event holds the bot's own instructions and tools; a response's, its usage.
        assertEquals("{\"type\":\"session.updated\"}",
                filter.forward("{\"type\":\"session.updated\",\"session\":{\"instructions\":\"## Role\",\"tools\":[]}}"));
        assertEquals("{\"type\":\"response.done\"}",
                filter.forward("{\"type\":\"response.done\",\"response\":{\"id\":\"r1\",\"usage\":{}}}"));
        assertEquals("{\"type\":\"input_audio_buffer.speech_stopped\",\"item_id\":\"u1\"}",
                filter.forward("{\"type\":\"input_audio_buffer.speech_stopped\",\"audio_end_ms\":900,\"item_id\":\"u1\"}"));
    }

    @Test public void eventsWendDoesNotUseAreDropped() {
        assertNull(filter.forward("{\"type\":\"rate_limits.updated\"}"));
        assertNull(filter.forward("{\"type\":\"response.function_call_arguments.delta\",\"delta\":\"{\"}"));
        assertNull(filter.forward("not json"));
        assertNull(filter.forward(null));
    }
}
