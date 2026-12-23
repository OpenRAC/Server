package com.openrac.hub.accounts;

import at.favre.lib.crypto.bcrypt.BCrypt;
import io.netty.channel.Channel;
import io.netty.util.AttributeKey;

import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.model.Admin;
import com.openrac.hub.admin.AdminController;
import com.openrac.hub.Background;
import com.openrac.hub.Constants;
import com.openrac.hub.accounts.identity.Directory;
import com.openrac.hub.accounts.identity.Profile;
import com.openrac.hub.home.SocialLimits;
import com.openrac.identity.Login;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.net.packets.out.AccountPacket;
import com.openrac.net.packets.out.ErrorPacket;
import com.openrac.net.packets.out.HubPacket;
import com.openrac.system.Environment;
import com.openrac.utils.logger.Log;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Logs players in to their accounts. A name nobody has registers on its first login, as the game's
 * own flow expects; later logins must match its password. A login hands out a session token, which
 * game servers check with the hub. Hashing and the store both block, so the work runs on its own
 * threads and answers down the asking connection.
 */

public class AccountController {
    private static final SecureRandom random = new SecureRandom();

    // The account a connection logged in to, for its stats writes.
    private static final AttributeKey<Account> accountKey = AttributeKey.valueOf("account");

    // Wrong passwords per address in the current window.
    private static final Map<InetAddress, Integer> failures = new ConcurrentHashMap<>();

    private static volatile AccountStore store = new MemoryAccountStore();
    private static volatile Directory directory;
    private static final Map<Channel, Admin.Member> live = new ConcurrentHashMap<>();
    private static final Map<Channel, Long> online = new ConcurrentHashMap<>();

    /**
     * Loads the signed log after the account store and TLS key.
     * @param key The same signing identity that answers the hub's challenges.
     */

    public static void loadKeys(ServerKey key) {
        Directory loaded = new Directory(store, key);
        String archive = Environment.getString("NAMES_IMPORT", "");

        // Only an explicitly configured empty hub imports public records.
        if (loaded.getLog().size() == 0 && !archive.isBlank()) {
            try {
                loaded.restore(Path.of(archive));
            } catch (IOException exception) {
                throw new IllegalStateException("Cannot import the name archive.", exception);
            }
        }

        directory = loaded;
    }

    /**
     * @param channel Client requesting a name or device change.
     * @param address The address charged for password failures.
     * @param request Public operation.
     * @param password Separate old password, never included in a signed record.
     */

    public static void identity(Channel channel, InetAddress address, String request, String password) {
        // A migration password must never cross a legacy connection.
        if (directory == null || !directory.getKey().secure(channel)) {
            Login.refuse(channel);
            return;
        }

        Background.run(channel, () -> {
            String reply;

            try {
                // Recheck inside the worker to cover queued attempts.
                if (address != null && !password.isEmpty() && failures.getOrDefault(address, 0) >= Constants.LOGIN_FAILURES)
                    throw new IllegalArgumentException("busy");

                reply = ScopedValue.where(SocialLimits.SOURCE, address == null ? "" : address.getHostAddress())
                        .call(() -> directory.request(request, password, Instant.now().getEpochSecond(), address));
            } catch (IllegalArgumentException exception) {
                String code = exception.getMessage();

                // Parse errors can contain client input. Only send known codes.
                if (address != null && "password".equals(code)) failures.merge(address, 1, Integer::sum);

                reply = switch (String.valueOf(code)) {
                    // Only these codes are defined in the protocol.
                    case "quota", "home", "quorum", "wait", "password", "busy", "taken", "close", "owner", "stale", "linked", "expired", "cooldown", "missing", "depth" -> code;
                    default -> "invalid";
                };
            }

            channel.writeAndFlush(new AccountPacket(Opcodes.Account.REPLY, reply));
        });
    }

    /**
     * @param channel Connection answering its own challenge.
     * @param answer Device proof.
     */

    public static void proof(Channel channel, String answer) {
        Login.Proof proof = Login.consume(channel, answer);

        // Bad answers consume their nonce before any account lookup.
        if (proof == null || directory == null) {
            Login.refuse(channel);
            return;
        }

        try {
            synchronized (directory.getLog()) {
                Profile profile = directory.getLog().authorize(proof);

                // A revoked device might still hold a valid signing key.
                if (profile == null || getAccount(channel) != null || blocked(channel, profile.id(), proof.root())
                        || AdminController.policy().limits(profile.id(), proof.root(), proof.install(), channel.remoteAddress()).banned()) {
                    Login.refuse(channel);
                    return;
                }

                // An unnamed player has no ladder row to write yet.
                if (profile.id() != 0) bind(channel, new Account(profile.id(), profile.display(), null), proof.root());

                channel.writeAndFlush(new AccountPacket(profile.id(), profile.display(), "", false));
            }
        } catch (IllegalArgumentException invalid) {
            Login.refuse(channel);
        }
    }

    /**
     * @param channel Guest connection without an account or ladder access.
     * @param name The requested guest label.
     * @param install The server-scoped device id.
     */

    public static void guest(Channel channel, String name, String install) {
        // A guest cannot retain a previous account's stats rights.
        channel.attr(accountKey).set(null);

        // Guests need a valid guest login and a well-formed install id.
        if (!Login.guest(channel) || directory == null || !PlayerKeys.valid(install)
                || AdminController.policy().limits(0, "", install, channel.remoteAddress()).banned()) {
            Login.refuse(channel);
            return;
        }

        channel.writeAndFlush(new AccountPacket(0, directory.getLog().guest(name, install), "", false));
    }

    /**
     * @param channel The authenticated connection.
     * @param account The account entitled to submit stats.
     * @param root Verified public player key or empty.
     */

    private static void bind(Channel channel, Account account, String root) {
        channel.attr(accountKey).set(account);
        online.put(channel, account.id());
        live.put(channel, new Admin.Member(0, account.id(), account.name(), Admin.address(channel.remoteAddress()), root, "", "", DiscRegion.UNKNOWN,
                "", "", System.currentTimeMillis(), 0, -1, -1, false, 0, 0, 0, 0, Map.of(), "UNKNOWN", 0, 0, 0, false));
        channel.closeFuture().addListener(ignored -> {
            online.remove(channel);
            live.remove(channel);
        });
    }

    /** @return Current authenticated logins, excluding revoked grants. */

    public static List<Admin.Member> logins() {
        return live.entrySet().stream().filter(entry -> getAccount(entry.getKey()) != null).map(Map.Entry::getValue).toList();
    }

    /** A newly issued ban must reach existing hub connections too. */

    public static void enforce() {
        live.forEach((channel, member) -> {
            if (blocked(channel, member.account(), member.playerKey())) channel.close();
        });
    }

    /** Uses the actual channel peer for address bans. */

    private static boolean blocked(Channel channel, long id, String root) {
        return AdminController.policy().settings().maintenance() || AdminController.policy().limits(id, root, channel.remoteAddress()).banned();
    }

    /** @return The local account store for co-located memory administration. */

    public static AccountStore getStore() {
        return store;
    }

    /**
     * @param id Account whose old connections must lose stats access.
     */

    public static void invalidate(long id) {
        online.forEach((channel, bound) -> {
            // Revocation applies to every device already logged in.
            if (bound == id && online.remove(channel, bound)) channel.attr(accountKey).set(null);
        });
    }

    /**
     * @return The public directory or null on a legacy hub.
     */

    public static Directory directory() {
        return directory;
    }

    /**
     * Logs a client in, registering the name when it is new.
     * @param channel The client's connection, which gets the answer.
     * @param address The client's address, null for a test channel.
     * @param name The account name.
     * @param password The password.
     */

    public static void login(Channel channel, InetAddress address, String name, String password) {
        // Upgraded hubs accept the old password only over TLS.
        if (directory != null && !directory.getKey().secure(channel)) {
            Login.refuse(channel);
            return;
        }

        // Bad names and passwords never reach the store.
        if (!isValidName(name) || password.length() < Constants.MIN_PASSWORD_LENGTH || password.length() > Constants.MAX_PASSWORD_LENGTH) {
            channel.writeAndFlush(new ErrorPacket(Opcodes.Error.INVALID_ACCOUNT));
            return;
        }

        // A guessing address waits out the window.
        if (address != null && failures.getOrDefault(address, 0) >= Constants.LOGIN_FAILURES) {
            channel.writeAndFlush(new ErrorPacket(Opcodes.Error.TRY_LATER));
            return;
        }

        Background.run(channel, () -> {
            Account account = store.find(name);
            boolean created = false;

            // A key hub never creates password accounts without signed work.
            if ((directory != null && (account == null || account.passwordHash() == null)) || account == null && !AdminController.policy().settings().signupsOpen()) {
                channel.writeAndFlush(new ErrorPacket(Opcodes.Error.INVALID_ACCOUNT));
                return;
            }

            // A new name registers with this password.
            if (account == null) {
                account = store.create(name, BCrypt.withDefaults().hashToString(Constants.PASSWORD_COST, password.toCharArray()));
                created = account != null;
            }

            // Registered by another login meanwhile, so it is checked like any other.
            if (account == null) account = store.find(name);

            // The name's owner chose another password.
            if (!created && (account.passwordHash() == null || !BCrypt.verifyer().verify(password.toCharArray(), account.passwordHash()).verified)) {
                // Test channels have no address to count against.
                if (address != null) failures.merge(address, 1, Integer::sum);

                Log.info("Wrong password for account " + account.name() + " connection=" + channel.id().asShortText() + ".");
                channel.writeAndFlush(new ErrorPacket(Opcodes.Error.WRONG_PASSWORD));
                return;
            }

            String token = createToken();

            synchronized (store) {
                // A migration may have committed during the bcrypt check.
                Account current = store.find(name);

                // The account must still exist unchanged with its password.
                if (current == null || current.passwordHash() == null || account.id() != current.id()) {
                    Login.refuse(channel);
                    return;
                }

                // An earlier password check cannot override a new ban.
                if (blocked(channel, account.id(), "")) {
                    Login.refuse(channel);
                    return;
                }

                bind(channel, account, "");
                store.touch(account.id());
                store.addSession(hash(token), account.id(), Instant.now().plus(Duration.ofDays(Constants.SESSION_DAYS)));
            }

            // The log tells a registration from a login.
            Log.info((created ? "Registered" : "Logged in") + " account " + account.id() + " (" + account.name() + ").");
            channel.writeAndFlush(new AccountPacket(account.id(), account.name(), token, created));
        });
    }

    /**
     * Ends a client's session.
     * @param channel The client's connection.
     * @param token The session token it was given.
     */

    public static void logout(Channel channel, String token) {
        channel.attr(accountKey).set(null);

        Background.run(channel, () -> store.removeSession(hash(token)));
    }

    /**
     * Answers a game server asking whose session a player's token is.
     * @param channel The server's connection, which gets the answer.
     * @param request The server's number for the question.
     * @param token The token the player gave the server.
     */

    public static void verify(Channel channel, int request, String token) {
        Background.run(channel, () -> {
            Account account = store.findSession(hash(token), Instant.now());
            // A bearer token outlives a moderation decision.
            if (account != null && (AdminController.policy().settings().maintenance()
                    || AdminController.policy().limits(account.id(), "", null).banned())) account = null;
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
        failures.clear();

        Background.run("forget expired sessions", () -> store.removeExpired(Instant.now()));
    }

    /**
     * @return A new session token: random bytes, URL-safe text.
     */

    private static String createToken() {
        byte[] bytes = new byte[Constants.TOKEN_BYTES];

        random.nextBytes(bytes);

        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * @param token A session token.
     * @return Its SHA-256 as hex, which is all the store keeps.
     */

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            // Every Java runtime ships SHA-256.
            throw new IllegalStateException(exception);
        }
    }

    /**
     * @param name An account name as typed.
     * @return Whether it is short printable ASCII with no edge spaces.
     */

    public static boolean isValidName(String name) {
        return !name.isBlank() && name.length() <= Constants.MAX_ACCOUNT_NAME_LENGTH && name.equals(name.strip())
                && name.chars().allMatch(c -> c >= 0x20 && c <= 0x7E);
    }

    /**
     * @param channel A client's connection to the hub.
     * @return The account it logged in to, or null.
     */

    public static Account getAccount(Channel channel) {
        return channel.attr(accountKey).get();
    }

    /**
     * @param store Where accounts are kept from now on.
     */

    public static void setStore(AccountStore store) {
        AccountController.store = store;
        directory = null;
    }
}
