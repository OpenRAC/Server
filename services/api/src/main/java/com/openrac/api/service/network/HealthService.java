package com.openrac.api.service.network;

import com.openrac.api.database.Storage;
import com.openrac.common.database.settings.SettingsDao;

/**
 * Tells whether the database and the hub answer.
 */

public final class HealthService {
    private static final String UP = "UP";
    private static final String DOWN = "DOWN";
    private static final String MEMORY = "MEMORY";

    private final Storage storage;
    private final NetworkService network;

    /**
     * @param storage The administrative database.
     * @param network Knows when the hub last answered.
     */

    public HealthService(Storage storage, NetworkService network) {
        this.storage = storage;
        this.network = network;
    }

    /**
     * @return UP or DOWN, or MEMORY without PostgreSQL.
     */

    public String getDatabaseState() {
        try {
            new SettingsDao(storage.getSql()).find();
            return storage.isMemory() ? MEMORY : UP;
        } catch (RuntimeException unavailable) {
            return DOWN;
        }
    }

    /**
     * @return UP or DOWN.
     */

    public String getHubState() {
        return network.isOnline() ? UP : DOWN;
    }
}
