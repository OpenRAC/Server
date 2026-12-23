package com.openrac.api.model.telemetry;

import com.openrac.api.net.http.ApiException;
import com.openrac.common.database.telemetry.MetricTotals;

import java.util.Locale;

/**
 * Everything the service counts over time.
 */

public enum Metric {
    CONCURRENCY(Summary.AVERAGE), PEAK_PLAYERS(Summary.PEAK), MATCHES(Summary.TOTAL), MATCH_LENGTH(Summary.AVERAGE), NEW_PLAYERS(Summary.TOTAL),
    RETURNING_PLAYERS(Summary.TOTAL), RETENTION(Summary.AVERAGE), RTT(Summary.AVERAGE), UDP_FALLBACK_RATE(Summary.AVERAGE), REFUSALS(Summary.TOTAL),
    INTEGRITY_FAILURES(Summary.TOTAL), HOST_MIGRATIONS(Summary.TOTAL), OFFLINE_CONVERSIONS(Summary.TOTAL), CRASHES(Summary.TOTAL),
    DISCONNECTS(Summary.TOTAL), DISC_MIX(Summary.TOTAL), REGION_MIX(Summary.TOTAL), MOD_SET_MIX(Summary.TOTAL), CHAT(Summary.TOTAL),
    VOICE(Summary.TOTAL), PINGS(Summary.TOTAL);

    private final Summary summary;

    /**
     * @param summary How the samples of a longer time become one number.
     */

    Metric(Summary summary) {
        this.summary = summary;
    }

    /**
     * @param name A metric as addresses spell it, with dashes.
     * @return The metric.
     */

    public static Metric parse(String name) {
        String label = name.toLowerCase(Locale.ROOT).replace('-', '_');
        for (Metric metric : values()) if (metric.getLabel().equals(label)) return metric;

        throw ApiException.missing();
    }

    /**
     * @return The metric as the database spells it.
     */

    public String getLabel() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param totals What was counted within some time.
     * @return The one number that stands for it.
     */

    public double summarize(MetricTotals totals) {
        return switch (summary) {
            case TOTAL -> totals.total();
            case PEAK -> totals.peak();
            case AVERAGE -> totals.total() / Math.max(1, totals.samples());
        };
    }

    /**
     * How the samples of a longer time become one number.
     */

    private enum Summary {
        TOTAL, AVERAGE, PEAK
    }
}
