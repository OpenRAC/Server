package com.openrac.common.database.telemetry;

import com.openrac.common.database.Sql;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The telemetry_minute table, and telemetry_hour, which is rebuilt from it.
 */

public final class MetricDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool for reads.
     */

    public MetricDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param query Which points to find.
     * @param limit The most rows.
     * @param offset How many rows to skip.
     * @return The points, by time and group.
     */

    public List<MetricPointRow> findAll(MetricQuery query, int limit, int offset) {
        // Only the width's own fixed names enter the statement.
        return sql.queryAll("SELECT " + query.width().getBucket() + ", label, SUM(total), SUM(samples), MAX(peak) FROM " + query.width().getTable()
                + " WHERE metric = ? AND dimension = ? AND bucket >= ? AND bucket < ? AND (? = '' OR label = ?) GROUP BY 1, 2 ORDER BY 1, 2 LIMIT ? OFFSET ?",
                row -> new MetricPointRow(row.getLong(1), row.getString(2), new MetricTotals(row.getDouble(3), row.getLong(4), row.getDouble(5))),
                query.metric(), query.dimension(), query.from(), query.to(), query.label(), query.label(), limit, offset);
    }

    /**
     * Adds a sample to one minute, on top of what earlier samples left there.
     * @param minute The minute's start.
     * @param sample What each series gathered.
     */

    public void add(long minute, Map<MetricKey, MetricTotals> sample) {
        Set<MetricKey> existing = new HashSet<>(sql.queryAll("SELECT metric, dimension, label FROM telemetry_minute WHERE bucket = ?",
                row -> new MetricKey(row.getString(1), row.getString(2), row.getString(3)), minute));

        sample.forEach((key, totals) -> {
            if (existing.contains(key)) update(minute, key, totals);
            else insert(minute, key, totals);
        });
    }

    /**
     * Rebuilds the current hour and the one before, in case a sweep was late or interrupted.
     * @param now The current time.
     */

    public void rollUp(long now) {
        long hour = MetricWidth.HOUR.getMillis();
        long since = now / hour * hour - hour;
        sql.update("DELETE FROM telemetry_hour WHERE bucket >= ?", since);
        sql.update("""
                INSERT INTO telemetry_hour SELECT bucket - MOD(bucket, 3600000), metric, dimension, label, SUM(total), SUM(samples), MAX(peak)
                FROM telemetry_minute WHERE bucket >= ? GROUP BY bucket - MOD(bucket, 3600000), metric, dimension, label
                """, since);
    }

    /**
     * @param time Points from before are forgotten.
     */

    public void deleteBefore(long time) {
        sql.update("DELETE FROM telemetry_minute WHERE bucket < ?", time);
        sql.update("DELETE FROM telemetry_hour WHERE bucket < ?", time);
    }

    /**
     * @param minute The minute's start.
     * @param key A series that has no point there yet.
     * @param totals What it gathered.
     */

    private void insert(long minute, MetricKey key, MetricTotals totals) {
        sql.update("INSERT INTO telemetry_minute VALUES (?, ?, ?, ?, ?, ?, ?)", minute, key.metric(), key.dimension(), key.label(),
                totals.total(), totals.samples(), totals.peak());
    }

    /**
     * @param minute The minute's start.
     * @param key A series that has a point there.
     * @param totals What it gathered since.
     */

    private void update(long minute, MetricKey key, MetricTotals totals) {
        sql.update("""
                UPDATE telemetry_minute SET total = total + ?, samples = samples + ?, peak = GREATEST(peak, ?)
                WHERE bucket = ? AND metric = ? AND dimension = ? AND label = ?
                """, totals.total(), totals.samples(), totals.peak(), minute, key.metric(), key.dimension(), key.label());
    }
}
