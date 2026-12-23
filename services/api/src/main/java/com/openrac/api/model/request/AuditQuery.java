package com.openrac.api.model.request;

import com.openrac.api.net.http.QueryFilters;
import com.openrac.api.net.http.RequestBody;

/**
 * Which audit entries to show.
 * @param actor Who acted, empty for everyone.
 * @param action What they did, empty for everything.
 * @param target Whom or what it was done to, empty for all.
 * @param since The oldest entry, in milliseconds since 1970.
 * @param before Shows only entries with a lower number.
 * @param limit The most entries.
 */

public record AuditQuery(String actor, String action, String target, long since, long before, int limit) {
    /**
     * @param filters A request's filters.
     * @return The query.
     */

    public static AuditQuery parse(QueryFilters filters) {
        // Reading addresses adds an entry, so pages seek below the last one.
        long before = filters.getCursor().isEmpty() ? Long.MAX_VALUE : RequestBody.parseId(filters.getCursor());
        return new AuditQuery(filters.get("actor"), filters.get("action"), filters.get("target"), filters.getTime("from", 0), before, filters.getLimit());
    }
}
