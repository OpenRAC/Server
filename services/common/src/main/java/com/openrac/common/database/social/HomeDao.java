package com.openrac.common.database.social;

import java.util.List;

/**
 * Players' social homes, sealed by the hub before they get here.
 */

public interface HomeDao {
    /**
     * @return Every sealed record.
     */

    List<HomeRow> findAll();

    /**
     * Writes records that belong together, replacing older ones in the same slots.
     * @param rows The records.
     */

    void saveAll(List<HomeRow> rows);
}
