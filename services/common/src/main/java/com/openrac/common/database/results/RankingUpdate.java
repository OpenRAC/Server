package com.openrac.common.database.results;

import java.util.List;

/**
 * What a result changes on the ladder.
 * @param complete Whether these rows replace the whole ladder.
 * @param rows The changed rows, or every row.
 */

public record RankingUpdate(boolean complete, List<RankingRow> rows) {}
