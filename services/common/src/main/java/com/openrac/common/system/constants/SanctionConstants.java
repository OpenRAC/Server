package com.openrac.common.system.constants;

/**
 * Limits of a moderation action and of the evidence a report carries.
 */

public class SanctionConstants {
    public static final int ACTION_REASON_BYTES = 128; // Longest reason, encoded.
    public static final int ACTION_MAX_SECONDS = 7 * 24 * 60 * 60; // Longest sanction from inside a game: a week.

    public static final int MAX_EVIDENCE = 20; // Most records one report names.
    public static final int EVIDENCE_BYTES = 10_240; // Most bytes those records hold together.
    public static final int EVIDENCE_DIGEST_BYTES = 32; // SHA-256 of one record.
}
