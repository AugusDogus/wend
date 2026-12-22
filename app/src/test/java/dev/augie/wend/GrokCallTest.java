package dev.augie.wend;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
public final class GrokCallTest {
    private final GrokCall call = new GrokCall();
    private long now = 1_000;

    private boolean message(int socket, String json) { return call.report(GrokCall.Kind.MESSAGE, socket, json, now); }

    @Test public void oneExchangeGoesThroughEveryPhaseWithBothSidesTranscribedInOrder() {
        assertEquals(GrokCall.Phase.NONE, call.phase());
        call.report(GrokCall.Kind.CONNECT, 7, null, now);
        assertEquals(GrokCall.Phase.CONNECTING, call.phase());
        call.report(GrokCall.Kind.OPEN, 7, null, now);
        assertEquals("Live once the session is set up, not at the socket's open", GrokCall.Phase.CONNECTING, call.phase());
        message(7, "{\"type\":\"session.updated\",\"session\":{}}");
        assertEquals(GrokCall.Phase.LISTENING, call.phase());

        message(7, "{\"type\":\"input_audio_buffer.speech_started\",\"item_id\":\"u1\",\"audio_start_ms\":10}");
        assertEquals(GrokCall.Phase.LISTENING, call.phase());
        message(7, "{\"type\":\"input_audio_buffer.speech_stopped\",\"item_id\":\"u1\"}");
        assertEquals(GrokCall.Phase.THINKING, call.phase());
        message(7, "{\"type\":\"response.created\",\"response\":{\"id\":\"r1\"}}");
        assertEquals(GrokCall.Phase.THINKING, call.phase());
        message(7, "{\"type\":\"response.output_audio.delta\",\"response_id\":\"r1\"}");
        assertEquals(GrokCall.Phase.SPEAKING, call.phase());
        message(7, "{\"type\":\"response.output_audio_transcript.delta\",\"item_id\":\"b1\",\"delta\":\"Done.\"}");
        message(7, "{\"type\":\"response.output_audio_transcript.delta\",\"item_id\":\"b1\",\"delta\":\" Your 10:00\"}");
        // The caller's words are transcribed after the bot has begun answering, but read first.
        message(7, "{\"type\":\"conversation.item.input_audio_transcription.completed\",\"item_id\":\"u1\","
                + "\"transcript\":\"I'm running late. Move my 10 to 10:30.\"}");
        message(7, "{\"type\":\"response.output_audio_transcript.done\",\"item_id\":\"b1\",\"transcript\":\"Done. Your 10:00 is now 10:30.\"}");
        message(7, "{\"type\":\"response.done\",\"response\":{\"id\":\"r1\"}}");
        assertEquals(GrokCall.Phase.LISTENING, call.phase());

        List<GrokCall.Line> lines = call.lines();
        assertEquals(2, lines.size());
        assertEquals(GrokCall.Speaker.YOU, lines.get(0).speaker);
        assertEquals("I'm running late. Move my 10 to 10:30.", lines.get(0).text);
        assertTrue(lines.get(0).done);
        assertEquals(GrokCall.Speaker.GROK, lines.get(1).speaker);
        assertEquals("Done. Your 10:00 is now 10:30.", lines.get(1).text);

        call.report(GrokCall.Kind.CLOSED, 7, null, now);
        assertEquals(GrokCall.Phase.ENDED, call.phase());
        assertEquals("The transcript stays to read once the call ends", 2, call.lines().size());
    }

    @Test public void theBotsWordsBuildUpAsTheyArrive() {
        call.report(GrokCall.Kind.CONNECT, 7, null, now);
        message(7, "{\"type\":\"response.output_audio_transcript.delta\",\"item_id\":\"b1\",\"delta\":\"Your 10:00\"}");
        assertEquals(GrokCall.Phase.SPEAKING, call.phase());
        assertEquals("Your 10:00", call.lines().get(0).text);
        assertFalse(call.lines().get(0).done);
    }

    @Test public void theCallersPartialWordsShowBeforeTheyAreFinal() {
        call.report(GrokCall.Kind.CONNECT, 7, null, now);
        message(7, "{\"type\":\"input_audio_buffer.speech_started\",\"item_id\":\"u1\"}");
        message(7, "{\"type\":\"conversation.item.input_audio_transcription.delta\",\"item_id\":\"u1\",\"delta\":\"I'm running\"}");
        assertEquals("I'm running", call.lines().get(0).text);
        message(7, "{\"type\":\"conversation.item.input_audio_transcription.updated\",\"item_id\":\"u1\",\"transcript\":\"I'm running late\"}");
        assertEquals("I'm running late", call.lines().get(0).text);
    }

    @Test public void speakingOverTheBotInterruptsItAndListens() {
        call.report(GrokCall.Kind.CONNECT, 7, null, now);
        message(7, "{\"type\":\"response.output_audio.delta\",\"response_id\":\"r1\"}");
        message(7, "{\"type\":\"input_audio_buffer.speech_started\",\"item_id\":\"u2\"}");
        assertEquals(GrokCall.Phase.LISTENING, call.phase());
    }

    @Test public void anotherSocketOfTheAppIsNotTheCall() {
        call.report(GrokCall.Kind.CONNECT, 7, null, now);
        assertFalse(message(8, "{\"type\":\"session.updated\"}"));
        assertFalse(call.report(GrokCall.Kind.CLOSED, 8, null, now));
        assertEquals(GrokCall.Phase.CONNECTING, call.phase());
    }

    @Test public void aRedialKeepsTheTranscriptButANewCallStartsClean() {
        call.report(GrokCall.Kind.CONNECT, 7, null, now);
        message(7, "{\"type\":\"response.output_audio_transcript.done\",\"item_id\":\"b1\",\"transcript\":\"Hi.\"}");
        call.report(GrokCall.Kind.CLOSED, 7, null, now);
        now += GrokCall.REDIAL_MS - 1;
        call.report(GrokCall.Kind.CONNECT, 9, null, now);
        assertEquals(1, call.lines().size());
        call.report(GrokCall.Kind.CLOSED, 9, null, now);
        now += GrokCall.REDIAL_MS + 1;
        call.report(GrokCall.Kind.CONNECT, 11, null, now);
        assertEquals(0, call.lines().size());
    }

    @Test public void aCallTheDriverHungUpIsNotRedialedByTheNext() {
        call.report(GrokCall.Kind.CONNECT, 7, null, now);
        message(7, "{\"type\":\"response.output_audio_transcript.done\",\"item_id\":\"b1\",\"transcript\":\"Hi.\"}");
        call.hungUp();
        call.report(GrokCall.Kind.CLOSED, 7, null, now);
        now += 1000;
        call.report(GrokCall.Kind.CONNECT, 9, null, now);
        assertEquals(0, call.lines().size());
    }

    @Test public void aDroppedLineWhileGrokBotsCallLastsIsAReconnectNotAnEnd() {
        call.report(GrokCall.Kind.CALL_STARTED, -1, null, now);
        call.report(GrokCall.Kind.CONNECT, 7, null, now);
        message(7, "{\"type\":\"session.updated\"}");
        message(7, "{\"type\":\"response.output_audio_transcript.done\",\"item_id\":\"b1\",\"transcript\":\"Hi.\"}");
        call.report(GrokCall.Kind.CLOSED, 7, null, now);
        assertEquals(GrokCall.Phase.RECONNECTING, call.phase());
        now += GrokCall.REDIAL_MS * 3;
        call.report(GrokCall.Kind.CONNECT, 8, null, now);
        assertEquals(GrokCall.Phase.CONNECTING, call.phase());
        assertEquals("However long the reconnect, the transcript stays", 1, call.lines().size());
        message(8, "{\"type\":\"session.updated\"}");
        assertEquals(GrokCall.Phase.LISTENING, call.phase());
    }

    @Test public void theCallEndsWhenGrokBotsCallEnds() {
        call.report(GrokCall.Kind.CALL_STARTED, -1, null, now);
        call.report(GrokCall.Kind.CONNECT, 7, null, now);
        call.report(GrokCall.Kind.CLOSED, 7, null, now);
        call.report(GrokCall.Kind.CALL_ENDED, -1, null, now);
        assertEquals(GrokCall.Phase.ENDED, call.phase());
    }

    @Test public void grokBotsCallStartingShowsTheCallBeforeItsLineConnects() {
        call.report(GrokCall.Kind.CALL_STARTED, -1, null, now);
        assertEquals(GrokCall.Phase.CONNECTING, call.phase());
        call.report(GrokCall.Kind.CONNECT, 7, null, now);
        assertEquals(GrokCall.Phase.CONNECTING, call.phase());
    }

    @Test public void aCallShowsAsSoonAsTheDriverAsksAndGoesOnAsGrokBotStartsIt() {
        assertTrue(call.dial());
        assertEquals(GrokCall.Phase.CONNECTING, call.phase());
        assertTrue(call.dialing());
        call.report(GrokCall.Kind.CALL_STARTED, -1, null, now);
        assertFalse(call.dialing());
        assertEquals(GrokCall.Phase.CONNECTING, call.phase());
        call.report(GrokCall.Kind.CONNECT, 7, null, now);
        message(7, "{\"type\":\"session.updated\"}");
        assertEquals(GrokCall.Phase.LISTENING, call.phase());
        assertFalse("A late timeout leaves a started call alone", call.noAnswer(now));
        assertFalse("No second call during one", call.dial());
    }

    @Test public void hangingUpBeforeGrokBotStartsTheCallEndsItWithoutBlamingGrok() {
        assertFalse("Nothing asked for", call.cancelDial(now));
        call.dial();
        assertTrue(call.cancelDial(now));
        assertEquals(GrokCall.Phase.ENDED, call.phase());
        assertFalse(call.unanswered());
    }

    @Test public void aCallGrokBotNeverStartsEndsUnansweredAndCanBeRetried() {
        call.dial();
        assertTrue(call.noAnswer(now));
        assertEquals(GrokCall.Phase.ENDED, call.phase());
        assertTrue(call.unanswered());
        assertTrue(call.dial());
        assertFalse(call.unanswered());
    }

    @Test public void onlyTheLatestLinesAreKept() {
        call.report(GrokCall.Kind.CONNECT, 7, null, now);
        for (int i = 0; i < GrokCall.MAX_LINES + 3; i++) {
            message(7, "{\"type\":\"response.output_audio_transcript.done\",\"item_id\":\"b" + i + "\",\"transcript\":\"" + i + "\"}");
        }
        assertEquals(GrokCall.MAX_LINES, call.lines().size());
        assertEquals(String.valueOf(GrokCall.MAX_LINES + 2), call.lines().get(GrokCall.MAX_LINES - 1).text);
    }

    @Test public void theBridgeSaysWhichBotIsCalledAndWhetherTheCallIsMuted() {
        call.report(GrokCall.Kind.CONNECT, 7, null, now);
        assertTrue(message(7, "{\"type\":\"wend.bot\",\"name\":\"Juno\",\"id\":\"9f1c\",\"shape\":\"cloud\",\"color\":\"orange\"}"));
        assertEquals("Juno", call.bot().name);
        assertEquals("9f1c", call.bot().id);
        assertEquals("cloud", call.bot().shape);
        assertEquals("orange", call.bot().color);
        assertFalse(call.muted());
        assertTrue(message(7, "{\"type\":\"wend.muted\",\"muted\":true}"));
        assertTrue(call.muted());
    }

    @Test public void aNewCallForgetsTheLastOnesBotAndMute() {
        call.report(GrokCall.Kind.CONNECT, 7, null, now);
        message(7, "{\"type\":\"wend.bot\",\"name\":\"Juno\"}");
        message(7, "{\"type\":\"wend.muted\",\"muted\":true}");
        call.report(GrokCall.Kind.CLOSED, 7, null, now);
        now += GrokCall.REDIAL_MS + 1;
        call.report(GrokCall.Kind.CONNECT, 8, null, now);
        assertEquals(null, call.bot());
        assertFalse(call.muted());
    }

    @Test public void unreadableMessagesChangeNothing() {
        call.report(GrokCall.Kind.CONNECT, 7, null, now);
        assertFalse(message(7, "not json"));
        assertFalse(message(7, "{\"type\":\"rate_limits.updated\"}"));
        assertEquals(GrokCall.Phase.CONNECTING, call.phase());
    }
}
