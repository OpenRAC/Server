package com.openrac.common.database.stats;

import java.util.List;

/**
 * A page of a ladder.
 * @param total How many accounts the ladder holds.
 * @param rows The page's rows, in order.
 */

public record LadderPage(int total, List<LadderRow> rows) {}
