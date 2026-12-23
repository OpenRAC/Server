package com.openrac.api.model.request;

import com.openrac.api.model.telemetry.Metric;
import com.openrac.api.model.telemetry.MetricGroup;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.QueryFilters;
import com.openrac.common.database.telemetry.MetricWidth;

/**
 * What to chart.
 * @param metric What was counted.
 * @param group What to split it by.
 * @param width How much time each point covers.
 * @param from The first point, in milliseconds since 1970.
 * @param to The end, itself not included.
 */

public record AnalyticsQuery(Metric metric, MetricGroup group, MetricWidth width, long from, long to) {
    /**
     * @param metric The metric in the address.
     * @param filters A request's filters.
     * @return The query. Without a range it covers the last day in hours.
     */

    public static AnalyticsQuery parse(String metric, QueryFilters filters) {
        Metric counted = Metric.parse(metric);
        MetricGroup group = MetricGroup.parse(filters.get("group"));
        MetricWidth width = switch (filters.get("bucket")) {
            case "minute", "1m" -> MetricWidth.MINUTE;
            case "hour", "1h", "" -> MetricWidth.HOUR;
            case "day", "1d" -> MetricWidth.DAY;
            default -> throw ApiException.invalid();
        };
        long to = filters.getTime("to", System.currentTimeMillis() + 1);
        long from = filters.getTime("from", Math.max(0, to - MetricWidth.DAY.getMillis()));
        if (to <= from) throw ApiException.invalid();

        // A point that began earlier still covers the start.
        return new AnalyticsQuery(counted, group, width, from / width.getMillis() * width.getMillis(), to);
    }
}
