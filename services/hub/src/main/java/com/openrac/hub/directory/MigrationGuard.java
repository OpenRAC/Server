package com.openrac.hub.directory;

import at.favre.lib.crypto.bcrypt.BCrypt;

import com.openrac.common.database.accounts.AccountRow;
import com.openrac.hub.database.HubStorage;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.system.constants.AuthConstants;
import com.openrac.hub.system.constants.DirectoryConstants;

import java.util.LinkedHashMap;

/**
 * Lets a key take over an old password account or a website name, for the right password. Failures
 * are charged to the spelling across all source addresses.
 */

final class MigrationGuard {
    private final HubStorage storage;
    private final LinkedHashMap<String, Attempts> attempts = new LinkedHashMap<>(); // By skeleton, oldest first.

    /**
     * @param storage The hub's accounts.
     */

    MigrationGuard(HubStorage storage) {
        this.storage = storage;
    }

    /**
     * @param change The signed migration, whose text is the account's name.
     * @param before The profile that signed it, or null.
     * @param password The old account's password.
     * @param now Epoch second.
     * @return The account it takes over.
     */

    AccountBinding verify(Change change, Profile before, String password, long now) {
        // A password grants only the existing account with the same name.
        Refusal.OWNER.unless(before != null && before.devices().contains(change.author()) && before.id() == 0);
        String name = change.getText();

        takeAttempt(name, now);

        AccountRow account = storage.getAccounts().find(name);

        Refusal.PASSWORD.unless(account != null);

        // Website passwords can bind only a previously unbound account.
        String credential = account.passwordHash() == null ? storage.getReservations().findCredential(account.id()) : null;
        String hash = credential == null ? account.passwordHash() : credential;

        // Website passwords have their own minimum independent of legacy settings.
        Refusal.PASSWORD.unless((credential != null || password.length() >= AuthConstants.MIN_PASSWORD_LENGTH) && hash != null
                && name.equals(account.name()) && BCrypt.verifyer().verify(password.toCharArray(), hash).verified);

        return new AccountBinding(account.id(), credential);
    }

    /**
     * @param name The account's name.
     * @param now Epoch second.
     */

    private void takeAttempt(String name, long now) {
        String skeleton = Names.getSkeleton(name);

        // The oldest windows end first.
        while (!attempts.isEmpty() && attempts.firstEntry().getValue().expires <= now) attempts.pollFirstEntry();

        // Invented names must never close migration for a new player.
        if (attempts.size() >= DirectoryConstants.MAX_MIGRATION_NAMES && !attempts.containsKey(skeleton)) attempts.pollFirstEntry();

        Attempts window = attempts.computeIfAbsent(skeleton, ignored -> new Attempts(now + DirectoryConstants.MIGRATION_WINDOW_SECONDS));

        Refusal.BUSY.unless(window.count < DirectoryConstants.MIGRATION_ATTEMPTS);
        window.count++;
    }

    /**
     * One name's throttle window.
     */

    private static final class Attempts {
        private final long expires;
        private int count;

        /**
         * @param expires When the count starts over.
         */

        private Attempts(long expires) {
            this.expires = expires;
        }
    }
}
