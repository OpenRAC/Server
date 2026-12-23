package com.openrac.common.net.packets.model.moderation;

/**
 * A recipient-bound record retained for a moderation report.
 * @param id The record's number on its server.
 * @param time When it was received, in Unix milliseconds.
 * @param digest Its SHA-256 in hex, as the reporter named it.
 * @param record What it holds.
 */

public record ReportEvidence(long id, long time, String digest, String record) {}
