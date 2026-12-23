package com.openrac.common.database.social;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Social homes in memory, sealed all the same.
 */

public final class MemoryHomeDao implements HomeDao {
    private final Map<String, String> homes = new HashMap<>();

    /**
     * @return Every sealed record.
     */

    @Override
    public synchronized List<HomeRow> findAll() {
        return homes.entrySet().stream().map(home -> new HomeRow(home.getKey(), home.getValue())).toList();
    }

    /**
     * Writes records that belong together, replacing older ones in the same slots.
     * @param rows The records.
     */

    @Override
    public synchronized void saveAll(List<HomeRow> rows) {
        for (HomeRow row : rows) homes.put(row.slot(), row.sealed());
    }
}
