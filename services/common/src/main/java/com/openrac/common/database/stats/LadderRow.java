package com.openrac.common.database.stats;

/**
 * One account on a ladder page.
 * @param position Its position, from 1. Ties share one.
 * @param accountId The account.
 * @param name The account's name.
 * @param stats Its ladder values.
 */

public record LadderRow(int position, long accountId, String name, int[] stats) {}
