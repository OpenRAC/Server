package com.openrac.server.system.constants;

/**
 * Party and lobby voice: how many may speak at once and how fast one speaker's frames may come.
 */

public class VoiceConstants {
    public static final int MAX_SPEAKERS = 4; // Of one audience at once.
    public static final long SILENCE_NANOS = 400_000_000L; // A speaker this quiet gives its place up.
    public static final long STATUS_INTERVAL_NANOS = 400_000_000L; // Between waiting or muted notices.
    public static final int MAX_FRAMES = 30; // In any window of one speaker.
    public static final long FRAME_WINDOW_NANOS = 1_000_000_000L;
}
