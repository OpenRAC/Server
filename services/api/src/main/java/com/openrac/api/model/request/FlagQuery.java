package com.openrac.api.model.request;

import com.openrac.api.net.http.QueryFilters;
import com.openrac.api.system.constants.TelemetryConstants;
import com.openrac.common.system.constants.EvidenceConstants;

import java.util.Set;

/**
 * Which fair play flags to show.
 * @param source Which check raised them, empty for all.
 * @param server The server's registration, zero for all.
 * @param since The oldest flag, in milliseconds since 1970.
 */

public record FlagQuery(String source, long server, long since) {
    private static final Set<String> sources = Set.of("", EvidenceConstants.GAP, EvidenceConstants.CLAIM, EvidenceConstants.IDLE,
            TelemetryConstants.INTEGRITY_SOURCE);

    /**
     * @param filters A request's filters.
     * @return The query.
     */

    public static FlagQuery parse(QueryFilters filters) {
        return new FlagQuery(filters.getChoice("source", sources), filters.getId("server"), filters.getTime("from", 0));
    }
}
