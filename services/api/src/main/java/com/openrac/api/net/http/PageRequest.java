package com.openrac.api.net.http;

import com.openrac.api.model.message.PageResponse;

import java.util.List;

/**
 * Which rows of a list the caller asked for.
 * @param offset The rows before the page.
 * @param limit The most rows on it.
 */

public record PageRequest(int offset, int limit) {

    /**
     * Cuts the page out of a complete list.
     * @param rows Every row.
     * @param <T> What a row is.
     * @return The page.
     */

    public <T> PageResponse<T> cut(List<T> rows) {
        int start = Math.min(offset, rows.size());
        return toResponse(rows.subList(start, Math.min(start + getProbe(), rows.size())));
    }

    /**
     * Answers with rows a query already limited to getProbe().
     * @param rows The page's rows, and one more when another page follows.
     * @param <T> What a row is.
     * @return The page.
     */

    public <T> PageResponse<T> toResponse(List<T> rows) {
        // Without the probe row this is the last page.
        if (rows.size() <= limit) return new PageResponse<>(rows, null);

        return new PageResponse<>(rows.subList(0, limit), Integer.toString(offset + limit));
    }

    /**
     * @return The rows to fetch: the page and one more, which proves another page follows.
     */

    public int getProbe() {
        return limit + 1;
    }
}
