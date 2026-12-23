package com.openrac.api.service.history;

import com.openrac.api.model.telemetry.Metric;
import com.openrac.api.model.telemetry.MetricGroup;
import com.openrac.common.database.telemetry.MetricDao;
import com.openrac.common.database.telemetry.MetricKey;
import com.openrac.common.database.telemetry.MetricTotals;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Adds one poll's counts up, so each metric is written once.
 */

final class MetricBatch {
    private final Map<MetricKey, MetricTotals> totals = new LinkedHashMap<>();

    /**
     * Counts something as a whole and under one label.
     * @param metric What was counted.
     * @param group What the label is.
     * @param label The label.
     * @param value How much.
     * @param weight Out of how much, one for plain counts.
     */

    void observe(Metric metric, MetricGroup group, String label, long value, long weight) {
        add(metric, MetricGroup.ALL, AnalyticsService.EVERYTHING, value, weight);
        add(metric, group, label, value, weight);
    }

    /**
     * Counts something under one label only.
     * @param metric What was counted.
     * @param group What the label is.
     * @param label The label.
     * @param value How much.
     * @param weight Out of how much, one for plain counts.
     */

    void add(Metric metric, MetricGroup group, String label, long value, long weight) {
        totals.merge(new MetricKey(metric.getLabel(), group.getLabel(), label), new MetricTotals(value, weight, value),
                (sum, sample) -> new MetricTotals(sum.total() + sample.total(), sum.samples() + sample.samples(), Math.max(sum.peak(), sample.peak())));
    }

    /**
     * @param metrics Where to store it.
     * @param minute The minute it belongs to, in milliseconds since 1970.
     */

    void store(MetricDao metrics, long minute) {
        metrics.add(minute, totals);
    }
}
