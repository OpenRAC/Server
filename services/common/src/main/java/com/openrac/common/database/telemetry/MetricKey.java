package com.openrac.common.database.telemetry;

/**
 * One series, whatever the time.
 * @param metric What it measures.
 * @param dimension What it is grouped by.
 * @param label The group.
 */

public record MetricKey(String metric, String dimension, String label) {}
