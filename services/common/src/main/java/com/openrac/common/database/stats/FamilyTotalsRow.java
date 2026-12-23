package com.openrac.common.database.stats;

/**
 * An account's totals next to the family they belong to.
 * @param family The game family.
 * @param totals The totals.
 */

public record FamilyTotalsRow(String family, TotalsRow totals) {}
