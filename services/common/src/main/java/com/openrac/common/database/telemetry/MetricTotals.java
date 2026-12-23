package com.openrac.common.database.telemetry;

/**
 * What a series gathered in one stretch of time. The total and its samples stay apart, so averages of
 * averages stay right.
 * @param total The sum of its values.
 * @param samples What the total is divided by.
 * @param peak The highest single value.
 */

public record MetricTotals(double total, long samples, double peak) {}
