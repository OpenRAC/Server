package com.openrac.common.database.telemetry;

/**
 * Which points of a chart to find.
 * @param metric What it measures.
 * @param dimension What it is grouped by.
 * @param label The only group wanted, empty for every one.
 * @param width The time one point covers.
 * @param from The first point's start, in milliseconds since 1970.
 * @param to Points start before this.
 */

public record MetricQuery(String metric, String dimension, String label, MetricWidth width, long from, long to) {}
