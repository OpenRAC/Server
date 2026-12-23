package com.openrac.common.database.telemetry;

/**
 * One point of a chart.
 * @param time The start of its stretch of time, in milliseconds since 1970.
 * @param label The group.
 * @param totals What it gathered.
 */

public record MetricPointRow(long time, String label, MetricTotals totals) {}
