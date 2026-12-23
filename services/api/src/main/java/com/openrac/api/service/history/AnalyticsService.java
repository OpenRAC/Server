package com.openrac.api.service.history;

import com.openrac.api.model.message.history.MetricPointResponse;
import com.openrac.api.model.request.AnalyticsQuery;
import com.openrac.api.model.telemetry.Metric;
import com.openrac.api.model.telemetry.MetricGroup;
import com.openrac.api.net.http.PageRequest;
import com.openrac.api.utils.GameNames;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.database.Sql;
import com.openrac.common.database.telemetry.MetricDao;
import com.openrac.common.database.telemetry.MetricPointRow;
import com.openrac.common.database.telemetry.MetricQuery;

import java.util.List;

/**
 * Charts what the service counted over time.
 */

public final class AnalyticsService {
    static final String EVERYTHING = "ALL"; // The one label of a metric that is not split.
    static final String MISMATCH = "MISMATCH";

    private static final String ANY_LABEL = "";

    /**
     * @param sql The request's transaction.
     * @param query What to chart.
     * @param page Which part of the points.
     * @return The points in order, and one more when there are.
     */

    public List<MetricPointResponse> getPoints(Sql sql, AnalyticsQuery query, PageRequest page) {
        boolean failures = query.metric() == Metric.INTEGRITY_FAILURES;
        // Older totals also counted missing answers, so sum the mismatches instead.
        boolean summed = failures && query.group() == MetricGroup.ALL;
        MetricGroup dimension = summed ? MetricGroup.REASON : query.group();
        MetricQuery points = new MetricQuery(query.metric().getLabel(), dimension.getLabel(), failures ? MISMATCH : ANY_LABEL, query.width(),
                query.from(), query.to());
        return new MetricDao(sql).findAll(points, page.getProbe(), page.offset()).stream().map(point -> describe(query, point, summed)).toList();
    }

    /**
     * @param query What to chart.
     * @param point One stored point.
     * @param summed Whether it stands for everything, whatever its own label.
     * @return It as staff see it.
     */

    private static MetricPointResponse describe(AnalyticsQuery query, MetricPointRow point, boolean summed) {
        return new MetricPointResponse(TimeUtils.toIso(point.time()), summed ? EVERYTHING : point.label(), query.metric().summarize(point.totals()),
                point.totals().samples(), GameNames.getGroupName(query.group(), point.label()));
    }
}
