package com.openrac.api.database;

import com.openrac.common.database.Sql;
import com.openrac.common.database.players.PlayerRow;

import java.sql.Timestamp;
import java.time.Instant;

/**
 * Writes the copy of a memory hub's accounts that this service keeps in its own in-memory database.
 * With PostgreSQL the hub alone writes these tables.
 */

final class AccountMirrorDao {
    private final Sql sql;

    /**
     * @param sql The in-memory database.
     */

    AccountMirrorDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * Adds an account, or replaces what is stored of it.
     * @param player The account.
     * @param passwordHash Its password's hash, or null when the hub keeps it to itself.
     */

    void save(PlayerRow player, String passwordHash) {
        sql.update("MERGE INTO accounts KEY(id) VALUES (?, ?, ?, ?, ?, ?)", player.id(), player.name(), passwordHash, player.playerKey(),
                Timestamp.from(player.created()), toTimestamp(player.login()));
    }

    /**
     * @param account An account the hub no longer has.
     */

    void delete(long account) {
        sql.update("DELETE FROM accounts WHERE id = ?", account);
    }

    /**
     * Forgets everything, since a new hub reuses the numbers for other players.
     */

    void deleteAll() {
        sql.update("DELETE FROM accounts");
        sql.update("DELETE FROM identity_log");
    }

    /**
     * @param sequence The entry's place in the hub's log, from 1.
     * @param entry A signed claim, rename or recovery.
     */

    void insertEntry(int sequence, String entry) {
        sql.update("INSERT INTO identity_log VALUES (?, ?)", sequence, entry);
    }

    /**
     * @param time A time, or null.
     * @return It as the database takes it.
     */

    private static Timestamp toTimestamp(Instant time) {
        return time == null ? null : Timestamp.from(time);
    }
}
