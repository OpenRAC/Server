package com.openrac.api.model.telemetry;

import com.openrac.api.net.http.ApiException;

import java.util.Locale;

/**
 * What a metric can be split by.
 */

public enum MetricGroup {
    ALL, GAME, MAP, MODE, REGION, DISC, MOD_SET, REASON, CHANNEL;

    /**
     * @param name A group as requests spell it, empty for no split.
     * @return The group.
     */

    public static MetricGroup parse(String name) {
        if (name.isEmpty()) return ALL;

        for (MetricGroup group : values()) if (group.getLabel().equals(name)) return group;

        throw ApiException.invalid();
    }

    /**
     * @return The group as the database spells it.
     */

    public String getLabel() {
        return name().toLowerCase(Locale.ROOT);
    }
}
