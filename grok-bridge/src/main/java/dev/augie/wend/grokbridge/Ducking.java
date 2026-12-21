package dev.augie.wend.grokbridge;

/** When the music ducks under Grok's call, by the call's realtime events. */
final class Ducking {
    private Ducking() { }

    /**
     * Whether the music ducks after a realtime event of {@code type}: while the driver talks, while
     * Grok answers and while it listens for the next turn; not while the driver waits for the
     * reply. Null for an event that changes nothing.
     */
    static Boolean after(String type) {
        if (type == null) return null;
        switch (type) {
            case "input_audio_buffer.speech_started":
            case "response.output_audio.delta":
            case "response.audio.delta":
            case "response.done":
            case "response.cancelled":
                return true;
            case "input_audio_buffer.speech_stopped":
            case "response.created":
                return false;
            default:
                return null;
        }
    }
}
