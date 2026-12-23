package com.openrac.api.model.message;

import java.util.List;

/**
 * One page of a list.
 * @param items The rows.
 * @param nextCursor Where the next page starts, null on the last page.
 * @param <T> What a row is.
 */

public record PageResponse<T>(List<T> items, String nextCursor) implements MessageResponse {}
