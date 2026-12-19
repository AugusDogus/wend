package dev.augie.wend.grokbridge;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Which of the realtime socket's messages Wend hears: the turns and the words, not the audio, nor
 * the session's settings (the bot's own instructions and tools) or a reply's usage. The
 * bot's audio arrives as many large base64 chunks; only the first of each reply passes, cut to its
 * type and reply id, to say the bot speaks. Types are read by text search, not by parsing, as the
 * audio chunks are too large to parse at their rate. One call's socket; any thread.
 */
final class RealtimeFilter {
    /** Passed as their type and turn alone: a session's events hold the bot's own instructions and tools. */
    private static final Set<String> TYPE_ONLY = new HashSet<>(Arrays.asList(
            "session.created", "session.updated",
            "input_audio_buffer.speech_started", "input_audio_buffer.speech_stopped",
            "response.created", "response.done", "response.cancelled"));
    private static final Set<String> PASS = new HashSet<>(Arrays.asList(
            "conversation.item.input_audio_transcription.delta", "conversation.item.input_audio_transcription.updated",
            "conversation.item.input_audio_transcription.completed",
            "response.output_audio_transcript.delta", "response.output_audio_transcript.done",
            "response.audio_transcript.delta", "response.audio_transcript.done"));
    private static final Set<String> AUDIO = new HashSet<>(Arrays.asList("response.output_audio.delta", "response.audio.delta"));

    private String spokenReply;

    /** Whether a socket to {@code url} is a voice call: xAI's realtime API. */
    static boolean isCall(String url) {
        return url != null && url.startsWith("wss://api.x.ai/") && url.contains("/realtime");
    }

    /** @return what of {@code message} Wend should hear, or null for nothing */
    synchronized String forward(String message) {
        String type = field(message, "type");
        if (type == null) return null;
        if (PASS.contains(type)) return message;
        if (TYPE_ONLY.contains(type)) {
            String item = field(message, "item_id");
            return "{\"type\":\"" + type + "\"" + (item == null ? "" : ",\"item_id\":\"" + item + "\"") + "}";
        }
        if (!AUDIO.contains(type)) return null;
        String reply = field(message, "response_id");
        if (reply != null && reply.equals(spokenReply)) return null;
        spokenReply = reply;
        return "{\"type\":\"" + type + "\",\"response_id\":\"" + (reply == null ? "" : reply) + "\"}";
    }

    /** A top-level string field's value, found by text; null if absent. Event fields hold no escapes. */
    static String field(String json, String name) {
        if (json == null) return null;
        String key = "\"" + name + "\":\"";
        int start = json.indexOf(key);
        if (start < 0) return null;
        start += key.length();
        int end = json.indexOf('"', start);
        return end < 0 ? null : json.substring(start, end);
    }
}
