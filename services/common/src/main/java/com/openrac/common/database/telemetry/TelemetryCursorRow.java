package com.openrac.common.database.telemetry;

/**
 * How far the API has read the hub's events.
 * @param boot The hub's run the number belongs to, empty before the first one.
 * @param sequence The last event it stored.
 */

public record TelemetryCursorRow(String boot, long sequence) {}
