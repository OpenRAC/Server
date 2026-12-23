package com.openrac.api.model.request;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.PageRequest;
import com.openrac.api.net.http.QueryFilters;
import com.openrac.api.system.constants.HistoryConstants;
import com.openrac.common.database.history.MatchFilter;
import com.openrac.common.system.constants.DatabaseConstants;

/**
 * Which finished matches to show.
 * @param filter The matches.
 * @param page Which part of the list.
 */

public record MatchQuery(MatchFilter filter, PageRequest page) {
    private static final String NUMBER_PATTERN = "[0-9]{1,9}"; // Nine digits always fit an int.

    /**
     * @param filters A request's filters.
     * @return The query. Without a range it covers everything so far.
     */

    public static MatchQuery parse(QueryFilters filters) {
        long from = filters.getTime("from", 0);
        long to = filters.getTime("to", System.currentTimeMillis() + 1);
        PageRequest page = filters.getPage();
        if (to <= from || page.offset() > HistoryConstants.MAX_MATCH_OFFSET) throw ApiException.invalid();

        return new MatchQuery(new MatchFilter(0, filters.get("game"), readNumber(filters, "map"), readNumber(filters, "mode"), from, to, 0), page);
    }

    /**
     * @param filters A request's filters.
     * @param name A map or mode filter.
     * @return Its number, or any when it was not sent.
     */

    private static int readNumber(QueryFilters filters, String name) {
        String value = filters.get(name);
        if (value.isEmpty()) return DatabaseConstants.ANY;
        if (!value.matches(NUMBER_PATTERN)) throw ApiException.invalid();

        return Integer.parseInt(value);
    }
}
