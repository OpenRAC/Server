package com.openrac.api.database;

import com.openrac.api.net.hub.HubClient;
import com.openrac.api.system.constants.HubConstants;
import com.openrac.common.database.Sql;
import com.openrac.common.database.accounts.StoredAccount;
import com.openrac.common.database.identity.IdentitySessions;
import com.openrac.common.database.memory.HubMemory;
import com.openrac.common.database.players.PlayerRow;
import com.openrac.common.net.packets.model.players.DirectoryPlayer;
import com.openrac.common.net.packets.model.players.PlayerDirectory;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Keeps this service's in-memory database in step with a hub that has none either. Every statement then
 * works the same with and without PostgreSQL.
 */

final class AccountMirror {
    private final AccountMirrorDao accounts;
    private final IdentitySessions sessions;
    private final HubMemory localHub; // Null when the hub runs elsewhere.
    private final Set<Long> mirrored = new HashSet<>();
    private HubClient remoteHub; // Null while the hub runs in this process.
    private String remoteBoot;
    private int entries;
    private long refreshed;

    /**
     * @param sql The in-memory database.
     * @param localHub The hub in this process, or null.
     */

    AccountMirror(Sql sql, HubMemory localHub) {
        accounts = new AccountMirrorDao(sql);
        sessions = new IdentitySessions(sql);
        this.localHub = localHub;
    }

    /**
     * Copies what changed since the last call.
     * @param immediately Whether to ask a remote hub even when its last answer is recent.
     */

    synchronized void refresh(boolean immediately) {
        if (remoteHub == null) {
            // A hub with a database has nothing to copy.
            if (localHub != null && localHub.isActive()) copy(localHub);
            return;
        }

        long now = System.currentTimeMillis();
        // One request must not fetch the whole directory for each resource.
        if (immediately || refreshed < now - HubConstants.DIRECTORY_LIFETIME) copy(remoteHub.directory(), now);
    }

    /**
     * @param hub The hub in this process.
     */

    private void copy(HubMemory hub) {
        Set<Long> present = new HashSet<>();
        for (StoredAccount account : hub.findAccounts()) {
            present.add(account.row().id());
            accounts.save(new PlayerRow(account.row().id(), account.row().name(), account.playerKey(), account.created(), account.login()),
                    account.row().passwordHash());
        }
        retainOnly(present);
        append(hub.findIdentityLog());
    }

    /**
     * @param directory The public accounts of a hub elsewhere. It never sends a password.
     * @param now The current time in milliseconds.
     */

    private void copy(PlayerDirectory directory, long now) {
        if (!directory.boot().equals(remoteBoot)) {
            accounts.deleteAll();
            entries = 0;
            remoteBoot = directory.boot();
        }

        Set<Long> present = new HashSet<>();
        for (DirectoryPlayer player : directory.players()) {
            present.add(player.id());
            // The wire has no null, zero means never.
            Instant login = player.login() == 0 ? null : Instant.ofEpochMilli(player.login());
            accounts.save(new PlayerRow(player.id(), player.name(), player.playerKey(), Instant.ofEpochMilli(player.created()), login), null);
        }
        retainOnly(present);
        append(directory.log());
        refreshed = now;
    }

    /**
     * Removes accounts that vanished since the last copy.
     * @param present The accounts the hub has now.
     */

    private void retainOnly(Set<Long> present) {
        mirrored.removeAll(present);
        mirrored.forEach(accounts::delete);
        mirrored.clear();
        mirrored.addAll(present);
    }

    /**
     * Adds what the log gained since the last copy.
     * @param log Every entry, oldest first.
     */

    private void append(List<String> log) {
        while (entries < log.size()) {
            accounts.insertEntry(entries + 1, log.get(entries));
            sessions.follow(log.get(entries));
            entries++;
        }
    }

    /**
     * @param hub The link to a hub that runs elsewhere, also without a database.
     */

    synchronized void setRemoteHub(HubClient hub) {
        remoteHub = hub;
    }
}
