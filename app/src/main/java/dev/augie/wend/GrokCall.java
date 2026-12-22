package dev.augie.wend;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Grok Bot's voice call, from what the Grok bridge module sees of its realtime socket (xAI's
 * realtime API, OpenAI-style JSON events): which phase the call is in, and what each side said, in
 * the order they spoke. Only the call's socket counts; the app's other sockets are ignored.
 * Main thread.
 */
final class GrokCall {
    /** What the bridge reports of a socket: it connects, opens, gets a message, closes or fails. */
    /**
     * What the bridge reports: a socket connects, opens, gets a message, closes or fails; or Grok
     * Bot's call (its foreground service, which lasts through reconnects) starts or ends, for no socket.
     */
    enum Kind { CONNECT, OPEN, MESSAGE, CLOSED, FAILED, CALL_STARTED, CALL_ENDED }

    /** NONE before any call; LISTENING while the bot waits for the caller or hears them. */
    enum Phase { NONE, CONNECTING, LISTENING, THINKING, SPEAKING, RECONNECTING, ENDED }

    enum Speaker { YOU, GROK }

    /** One turn's words; {@code done} once its transcript is final. */
    static final class Line {
        final String item;
        final Speaker speaker;
        final String text;
        final boolean done;

        Line(String item, Speaker speaker, String text, boolean done) {
            this.item = item;
            this.speaker = speaker;
            this.text = text;
            this.done = done;
        }
    }

    /** The bot called, as the Grok bridge reads it from the call's screen: its id (its face's seed), shape and color may be null. */
    static final class Bot {
        final String name, id, shape, color;

        Bot(String name, String id, String shape, String color) {
            this.name = name;
            this.id = id;
            this.shape = shape;
            this.color = color;
        }
    }

    /** A call that reconnects within this keeps its transcript; a later one starts clean. */
    static final long REDIAL_MS = 10_000;
    static final int MAX_LINES = 6;

    private Phase phase = Phase.NONE;
    /** The driver ended this call: the next one is new, however soon, not this one redialed. */
    private boolean hungUp;
    /** Grok Bot's call service runs: a socket closing is then its reconnect, not the call's end. */
    private boolean calling;
    /** The driver asked for this call and Grok Bot has not started it yet. */
    private boolean dialing, unanswered;
    private int socket = -1;
    private long endedAt;
    private final List<Line> lines = new ArrayList<>();
    private Bot bot;
    private boolean muted;

    Phase phase() { return phase; }

    /** The call's socket now, or -1. */
    int socket() { return socket; }

    List<Line> lines() { return Collections.unmodifiableList(lines); }

    /** The driver hangs up (Wend's button, the wheel's key). */
    void hungUp() { hungUp = true; }

    /** The bot called, or null until the bridge says. */
    Bot bot() { return bot; }

    boolean muted() { return muted; }

    /** @return whether the phase or the transcript changed */
    /** The driver asks for a call: it shows at once, before Grok Bot has started it. @return false during a call */
    boolean dial() {
        if (calling || phase != Phase.NONE && phase != Phase.ENDED) return false;
        lines.clear();
        bot = null;
        muted = false;
        hungUp = false;
        unanswered = false;
        dialing = true;
        socket = -1;
        phase = Phase.CONNECTING;
        return true;
    }

    /** Whether the call the driver asked for has yet to start in Grok Bot. */
    boolean dialing() { return dialing; }

    /** Whether the last call ended because Grok Bot never started it. */
    boolean unanswered() { return unanswered; }

    /** The driver hangs up on a call Grok Bot has not started. @return whether there was one */
    boolean cancelDial(long now) {
        if (!noAnswer(now)) return false;
        unanswered = false;
        return true;
    }

    /** Grok Bot did not start the call in time. @return whether that ended it */
    boolean noAnswer(long now) {
        if (!dialing) return false;
        dialing = false;
        unanswered = true;
        phase = Phase.ENDED;
        endedAt = now;
        return true;
    }

    boolean report(Kind kind, int socket, String data, long now) {
        if (kind == Kind.CALL_STARTED || kind == Kind.CONNECT) {
            dialing = false;
            unanswered = false;
        }
        if (kind == Kind.CALL_STARTED) {
            boolean fresh = !calling && (phase == Phase.NONE || phase == Phase.ENDED);
            calling = true;
            if (!fresh) return false;
            lines.clear();
            bot = null;
            muted = false;
            hungUp = false;
            this.socket = -1;
            phase = Phase.CONNECTING;
            return true;
        }
        if (kind == Kind.CALL_ENDED) {
            calling = false;
            if (phase == Phase.NONE || phase == Phase.ENDED) return false;
            phase = Phase.ENDED;
            endedAt = now;
            return true;
        }
        if (kind == Kind.CONNECT) {
            if (!calling && (phase == Phase.ENDED && (hungUp || now - endedAt > REDIAL_MS) || phase == Phase.NONE)) {
                lines.clear();
                bot = null;
                muted = false;
            }
            this.socket = socket;
            hungUp = false;
            phase = Phase.CONNECTING;
            return true;
        }
        if (socket != this.socket || phase == Phase.NONE || phase == Phase.ENDED || phase == Phase.RECONNECTING) return false;
        switch (kind) {
            case OPEN: return false;
            case CLOSED:
            case FAILED:
                // While Grok Bot's call lasts, it dials the line again itself.
                phase = calling ? Phase.RECONNECTING : Phase.ENDED;
                endedAt = now;
                return true;
            default: return message(data);
        }
    }

    private boolean message(String data) {
        JSONObject event;
        try { event = new JSONObject(data); }
        catch (JSONException | NullPointerException unreadable) { return false; }
        String type = event.optString("type"), item = event.optString("item_id");
        switch (type) {
            case "wend.bot":
                bot = new Bot(event.optString("name"), event.optString("id", null), event.optString("shape", null), event.optString("color", null));
                return true;
            case "wend.muted":
                muted = event.optBoolean("muted");
                return true;
            case "session.created":
            case "session.updated":
                return phase == Phase.CONNECTING && to(Phase.LISTENING);
            case "input_audio_buffer.speech_started":
                // The caller speaks, over the bot too: their line starts here, in turn order.
                line(item, Speaker.YOU, null, false, false);
                to(Phase.LISTENING);
                return true;
            case "input_audio_buffer.speech_stopped":
            case "response.created":
                return to(Phase.THINKING);
            case "response.output_audio.delta":
            case "response.audio.delta":
                return to(Phase.SPEAKING);
            case "response.output_audio_transcript.delta":
            case "response.audio_transcript.delta":
                line(item, Speaker.GROK, event.optString("delta"), true, false);
                to(Phase.SPEAKING);
                return true;
            case "response.output_audio_transcript.done":
            case "response.audio_transcript.done":
                line(item, Speaker.GROK, event.optString("transcript"), false, true);
                return true;
            case "conversation.item.input_audio_transcription.delta":
                line(item, Speaker.YOU, event.optString("delta"), true, false);
                return true;
            case "conversation.item.input_audio_transcription.updated":
                if (event.has("delta")) line(item, Speaker.YOU, event.optString("delta"), true, false);
                else line(item, Speaker.YOU, event.optString("transcript"), false, false);
                return true;
            case "conversation.item.input_audio_transcription.completed":
                line(item, Speaker.YOU, event.optString("transcript"), false, true);
                return true;
            case "response.done":
            case "response.cancelled":
                return to(Phase.LISTENING);
            default:
                return false;
        }
    }

    private boolean to(Phase next) {
        if (phase == next) return false;
        phase = next;
        return true;
    }

    /**
     * Sets or extends {@code item}'s line, which is added at the end if new: null {@code text}
     * only places it. A final line keeps its text against late deltas.
     */
    private void line(String item, Speaker speaker, String text, boolean append, boolean done) {
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            if (!line.item.equals(item)) continue;
            if (text == null || line.done && !done) return;
            lines.set(i, new Line(item, speaker, append ? line.text + text : text, done));
            return;
        }
        lines.add(new Line(item, speaker, text == null ? "" : text, done));
        while (lines.size() > MAX_LINES) lines.remove(0);
    }
}
