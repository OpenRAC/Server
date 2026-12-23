package com.openrac.hub.controllers;

import at.favre.lib.crypto.bcrypt.BCrypt;
import io.netty.channel.Channel;

import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.model.policy.ServerPolicy;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.net.packets.out.HubPacket;
import com.openrac.common.system.constants.AccountConstants;
import com.openrac.common.utils.AccountUtils;
import com.openrac.common.utils.HashUtils;
import com.openrac.common.utils.auth.LoginProof;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.database.HubStorage;
import com.openrac.hub.database.MemoryHubStorage;
import com.openrac.hub.directory.Directory;
import com.openrac.hub.system.constants.AuthConstants;
import com.openrac.hub.utils.Nonces;
import com.openrac.hub.worker.BackgroundWorker;

import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

/**
 * Logs players in to their password accounts. A name nobody has registers on its first login, as the
 * game's own flow expects; later logins must match its password. A login hands out a session token,
 * which game servers check with the hub. Hashing and the store both block, so the work runs on its
 * own threads and answers down the asking connection.
 */

public final class AccountController {
    private static volatile HubStorage storage = new MemoryHubStorage();

    private AccountController() {}

    /**
     * Logs a client in, registering the name when it is new.
     * @param channel The client's connection, which gets the answer.
     * @param address The client's address, null for a test channel.
     * @param name The account name.
     * @param password The password.
     */

    public static void login(Channel channel, InetAddress address, String name, String password) {
        Directory directory = DirectoryController.getDirectory();

        // Upgraded hubs accept the old password only over TLS.
        if (directory != null && !directory.getKey().secure(channel)) {
            LoginProof.refuse(channel);
            return;
        }

        // Bad names and passwords never reach the store.
        if (!AccountUtils.isValidName(name) || password.length() < AuthConstants.MIN_PASSWORD_LENGTH
                || password.length() > AuthConstants.MAX_PASSWORD_LENGTH) {
            channel.writeAndFlush(new ErrorPacket(Opcodes.Error.INVALID_ACCOUNT));
            return;
        }

        // A guessing address waits out the window.
        if (AttemptController.isExhausted(address)) {
            channel.writeAndFlush(new ErrorPacket(Opcodes.Error.TRY_LATER));
            return;
        }

        BackgroundWorker.run(channel, () -> authenticate(channel, address, name, password));
    }

    /**
     * Registers the name or checks its password, then opens a session.
     * @param channel The client's connection, which gets the answer.
     * @param address The client's address, null for a test channel.
     * @param name The account name.
     * @param password The password.
     */

    private static void authenticate(Channel channel, InetAddress address, String name, String password) {
        AccountRow account = storage.getAccounts().find(name);
        boolean created = false;

        // Nobody has the name, or its key took over.
        if (isRegistrationClosed(account)) {
            channel.writeAndFlush(new ErrorPacket(Opcodes.Error.INVALID_ACCOUNT));
            return;
        }

        // A new name registers with this password.
        if (account == null) {
            account = storage.getAccounts().insert(name, BCrypt.withDefaults().hashToString(AccountConstants.PASSWORD_COST, password.toCharArray()));
            created = account != null;
        }

        // Registered by another login meanwhile, so it is checked like any other.
        if (account == null) account = storage.getAccounts().find(name);

        // The name's owner chose another password.
        if (!created && !isPassword(account, password)) {
            AttemptController.countFailure(address);
            Log.info("Wrong password for account " + account.name() + " connection=" + channel.id().asShortText() + ".");
            channel.writeAndFlush(new ErrorPacket(Opcodes.Error.WRONG_PASSWORD));
            return;
        }

        openSession(channel, account, created);
    }

    /**
     * Hands out a session token, unless the account changed during the password check.
     * @param channel The client's connection.
     * @param account The account whose password matched.
     * @param created Whether this login registered it.
     */

    private static void openSession(Channel channel, AccountRow account, boolean created) {
        String token = createToken();

        synchronized (storage) {
            // A migration may have committed during the bcrypt check.
            AccountRow current = storage.getAccounts().find(account.name());

            // Nor can an earlier password check override a new ban.
            if (current == null || current.passwordHash() == null || account.id() != current.id()
                    || LoginController.isBlocked(channel, account.id(), "")) {
                LoginProof.refuse(channel);
                return;
            }

            LoginController.bind(channel, account, "");
            storage.getAccounts().updateLogin(account.id());
            storage.getSessions().insert(HashUtils.toHex(token), account.id(), Instant.now().plus(Duration.ofDays(AuthConstants.SESSION_DAYS)));
        }

        // The log tells a registration from a login.
        Log.info((created ? "Registered" : "Logged in") + " account " + account.id() + " (" + account.name() + ").");
        channel.writeAndFlush(new AccountPacket(account.id(), account.name(), token, created));
    }

    /**
     * Ends a client's session.
     * @param channel The client's connection.
     * @param token The session token it was given.
     */

    public static void logout(Channel channel, String token) {
        LoginController.release(channel);
        BackgroundWorker.run(channel, () -> storage.getSessions().delete(HashUtils.toHex(token)));
    }

    /**
     * Answers a game server asking whose session a player's token is.
     * @param channel The server's connection, which gets the answer.
     * @param request The server's number for the question.
     * @param token The token the player gave the server.
     */

    public static void verify(Channel channel, int request, String token) {
        BackgroundWorker.run(channel, () -> {
            AccountRow account = storage.getSessions().findAccount(HashUtils.toHex(token), Instant.now());

            // A bearer token outlives a moderation decision.
            if (account != null && isSuspended(account)) account = null;

            OutputBuffer answer = new OutputBuffer();

            answer.writeInt(request);

            // An account id of 0 says the token is no session.
            answer.writeLong(account == null ? 0 : account.id());
            answer.writeString(account == null ? "" : account.name());

            channel.writeAndFlush(new HubPacket(Opcodes.Hub.VERIFIED, answer));
        });
    }

    /**
     * Forgets expired sessions and starts a new window for wrong passwords.
     */

    public static void sweep() {
        AttemptController.clear();

        BackgroundWorker.run("forget expired sessions", () -> storage.getSessions().deleteExpired(Instant.now()));
    }

    /**
     * @return A new session token: random bytes, URL-safe text.
     */

    private static String createToken() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(Nonces.createBytes(AuthConstants.TOKEN_BYTES));
    }

    /**
     * @param account The account a login names, or null.
     * @return Whether this login can neither match it nor register it.
     */

    private static boolean isRegistrationClosed(AccountRow account) {
        // A key hub never creates password accounts without signed work.
        if (DirectoryController.getDirectory() != null) return account == null || account.passwordHash() == null;

        return account == null && !PolicyController.getPolicy().settings().signupsOpen();
    }

    /**
     * @param account An account.
     * @param password The password as typed.
     * @return Whether it is the account's password. A key account has none.
     */

    private static boolean isPassword(AccountRow account, String password) {
        return account.passwordHash() != null && BCrypt.verifyer().verify(password.toCharArray(), account.passwordHash()).verified;
    }

    /**
     * @param account An account with a session.
     * @return Whether the policy keeps it out, wherever it connects from.
     */

    private static boolean isSuspended(AccountRow account) {
        ServerPolicy policy = PolicyController.getPolicy();

        return policy.settings().maintenance() || policy.limits(account.id(), "", null).banned();
    }

    /**
     * @return Where the hub keeps its accounts.
     */

    public static HubStorage getStorage() {
        return storage;
    }

    /**
     * Changes where accounts are kept from now on. The directory loads again from there.
     * @param storage The new storage.
     */

    public static void setStorage(HubStorage storage) {
        AccountController.storage = storage;
        DirectoryController.unload();
    }
}
