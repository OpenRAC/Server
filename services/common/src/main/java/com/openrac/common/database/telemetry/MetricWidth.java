package com.openrac.common.database.telemetry;

import java.time.Duration;

/**
 * How much time one point of a chart covers, and which table holds it.
 */

public enum MetricWidth {
    MINUTE("telemetry_minute", "bucket", Duration.ofMinutes(1)),
    HOUR("telemetry_hour", "bucket", Duration.ofHours(1)),
    DAY("telemetry_hour", "bucket - MOD(bucket, 86400000)", Duration.ofDays(1));

    private final String table;
    private final String bucket;
    private final long millis;

    /**
     * @param table The table with points at least as fine.
     * @param bucket What gives a point's start in it.
     * @param length The time one point covers.
     */

    MetricWidth(String table, String bucket, Duration length) {
        this.table = table;
        this.bucket = bucket;
        millis = length.toMillis();
    }

    /**
     * @return The table with points at least as fine.
     */

    String getTable() {
        return table;
    }

    /**
     * @return What gives a point's start in the table.
     */

    String getBucket() {
        return bucket;
    }

    /**
     * @return The time one point covers, in milliseconds.
     */

    public long getMillis() {
        return millis;
    }
}
