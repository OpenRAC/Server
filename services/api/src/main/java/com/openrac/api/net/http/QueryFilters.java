package com.openrac.api.net.http;

import com.openrac.api.system.constants.HttpConstants;
import com.openrac.api.utils.TextUtils;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The decoded query string: the route's filters, the page, and whether the reader asked for
 * addresses with reveal=true. Without it they stay masked and nothing is audited.
 */

public final class QueryFilters {
    private static final String REVEAL = "reveal";
    private static final String CURSOR = "cursor";
    private static final String LIMIT = "limit";

    private final Map<String, List<String>> values;
    private final boolean revealing;

    /**
     * @param parameters The decoded parameters, as they repeat in the query.
     */

    QueryFilters(Map<String, List<String>> parameters) {
        values = new LinkedHashMap<>(parameters);
        List<String> reveal = values.remove(REVEAL);
        // Any other spelling is a mistake worth reporting.
        if (reveal != null && !reveal.equals(List.of("true"))) throw ApiException.invalid();

        revealing = reveal != null;
        if (values.size() > HttpConstants.MAX_FILTERS || !values.values().stream().allMatch(QueryFilters::isSingle)) throw ApiException.invalid();
    }

    /**
     * @param occurrences Every value of one filter.
     * @return Whether it appears once and is clean.
     */

    private static boolean isSingle(List<String> occurrences) {
        return occurrences.size() == 1 && TextUtils.isClean(occurrences.getFirst(), HttpConstants.MAX_FILTER_LENGTH);
    }

    /**
     * Refuses any filter but the page and those a route takes.
     * @param allowed The route's filters.
     */

    void requireOnly(Set<String> allowed) {
        for (String name : values.keySet())
            if (!name.equals(CURSOR) && !name.equals(LIMIT) && !allowed.contains(name)) throw ApiException.invalid();
    }

    /**
     * @return Whether no filter was sent.
     */

    public boolean isEmpty() {
        return values.isEmpty();
    }

    /**
     * @return Whether the reader asked for addresses.
     */

    public boolean isRevealing() {
        return revealing;
    }

    /**
     * @param name A filter.
     * @return Its value, empty when absent.
     */

    public String get(String name) {
        return values.getOrDefault(name, List.of("")).getFirst();
    }

    /**
     * @param name A filter.
     * @param allowed The values it may take besides none.
     * @return Its value, empty when absent.
     */

    public String getChoice(String name, Set<String> allowed) {
        String value = get(name);
        // An unknown choice would silently match nothing.
        if (!value.isEmpty() && !allowed.contains(value)) throw ApiException.invalid();

        return value;
    }

    /**
     * @param name A filter holding an id.
     * @return Its value, zero when absent.
     */

    public long getId(String name) {
        return get(name).isEmpty() ? 0 : RequestBody.parseId(get(name));
    }

    /**
     * @param name A filter holding an ISO 8601 instant.
     * @param fallback What an absent filter reads as.
     * @return Milliseconds since 1970, or the fallback.
     */

    public long getTime(String name, long fallback) {
        if (get(name).isEmpty()) return fallback;

        try {
            long millis = Instant.parse(get(name)).toEpochMilli();
            // Nothing here happened before 1970.
            if (millis < 0) throw ApiException.invalid();

            return millis;
        } catch (DateTimeParseException | ArithmeticException invalid) {
            throw ApiException.invalid();
        }
    }

    /**
     * @return The page asked for, the first one by default.
     */

    public PageRequest getPage() {
        return new PageRequest(getOffset(), getLimit());
    }

    /**
     * @return The raw cursor, for lists that seek by id instead of counting rows.
     */

    public String getCursor() {
        return get(CURSOR);
    }

    /**
     * @return The most rows the caller wants.
     */

    public int getLimit() {
        String limit = get(LIMIT);
        if (limit.isEmpty()) return HttpConstants.DEFAULT_PAGE_SIZE;
        // One page never holds more than a hundred rows.
        if (!limit.matches("[1-9][0-9]?|100")) throw ApiException.invalid();

        return Integer.parseInt(limit);
    }

    /**
     * @return The rows before the page.
     */

    private int getOffset() {
        String cursor = getCursor();
        if (cursor.isEmpty()) return 0;
        // Nine digits always fit an int.
        if (!cursor.matches("[0-9]{1,9}")) throw ApiException.invalid();

        return Integer.parseInt(cursor);
    }
}
