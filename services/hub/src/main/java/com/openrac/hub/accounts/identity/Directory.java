package com.openrac.hub.accounts.identity;

import at.favre.lib.crypto.bcrypt.BCrypt;

import com.openrac.hub.Constants;
import com.openrac.hub.accounts.Account;
import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.accounts.AccountStore;
import com.openrac.hub.accounts.MemoryAccountStore;
import com.openrac.hub.admin.AdminController;
import com.openrac.hub.home.ProfileStore;
import com.openrac.hub.indexer.Ingest;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.Roles;
import com.openrac.system.Environment;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

/**
 * Serializes name reservations, legacy conversion and device changes at one hub.
 * Only the ordering key and public player records reach the name log.
 */

public final class Directory {
    private final AccountStore store;
    private final ServerKey key;
    private final NameLog log;
    private final ProfileStore homes;
    private final Website website;
    private final String networkKey = AdminController.nonce();
    private final Map<String, Integer> legacy = new HashMap<>();
    private final Map<String, Invitation> invitations = new HashMap<>();

    /**
     * @param store Account database, including the signed journal.
     * @param key Hub identity installed by TLS.
     */

    public Directory(AccountStore store, ServerKey key) {
        this(store, key, com.openrac.utils.Clock::now);
    }

    /** Supplies a steady timer for social quotas on both home and web requests. */
    public Directory(AccountStore store, ServerKey key, java.util.function.LongSupplier ticks) {
        this.store = store;
        this.key = key;
        this.log = new NameLog(key.publicKey(), admins(), null);

        for (String entry : store.history()) log.accept(entry);
        for (String name : store.legacyNames()) reserve(name);
        homes = new ProfileStore(key, log, store.homes(), ticks);
        website = new Website(this, store, homes);
        homes.importLegacy(store.friendships(), java.time.Instant.now().getEpochSecond());
    }

    /** @return Whether either signed profile blocks contact with the other. */
    public boolean blocked(String first, String second) {
        return homes.blocked(first, second);
    }

    /**
     * @param folder Complete public archive including older months.
     * @throws IOException If the public archive cannot be read.
     */

    public synchronized void restore(Path folder) throws IOException {
        Change.require(log.size() == 0 && legacy.isEmpty(), "occupied");

        // Finish checking every record before touching the hub's database.
        try (NameLog verified = new NameLog(key.publicKey(), admins(), null)) {
            NameArchive.replay(verified, folder, key.publicKey());
            Change.require(verified.size() > 0, "empty");
            store.restore(verified);
            for (long index = 1; index <= verified.size(); index++) log.accept(verified.entry(index));
        }
    }

    /**
     * @return Moderator public keys configured by the list maintainers.
     */

    public static Set<String> admins() {
        return Set.of(Environment.getString("NAMES_ADMINS", "").split(","));
    }

    /**
     * @param name An unmigrated password account, possibly older than skeleton checks.
     */

    public synchronized void reserve(String name) {
        legacy.merge(Names.skeleton(name), 1, Integer::sum);
    }

    /**
     * @param name Proposed name.
     * @param root Player public key.
     * @param now Epoch second.
     * @return Availability, including unmigrated accounts.
     */

    public synchronized String check(String name, String root, long now) {
        // Password accounts stay reserved until the one-time migration.
        if (legacy.containsKey(Names.skeleton(name))) return store.find(name) == null ? "close" : "taken";

        String held = website.held(name, now);
        return held.equals("free") ? log.check(name, root, now) : held;
    }

    /** @param now Hub time. Sweep one page under the same lock as migration. */

    public synchronized void expireReservations(Instant now) {
        for (String name : store.expireReservations(now, log::bound)) unreserve(name);
    }

    /** Release one legacy spelling without losing a separate confusable reservation. */

    void unreserve(String display) {
        legacy.computeIfPresent(Names.skeleton(display), (name, count) -> count == 1 ? null : count - 1);
    }

    /** @param request Authenticated website operation. @param now Hub second. @return Safe reply. */

    public synchronized Admin.WebReply web(Admin.WebRequest request, long now) {
        try {
            return website.handle(request, now);
        } catch (IllegalArgumentException refused) {
            return new Admin.WebReply(refused.getMessage(), 0);
        }
    }

    /**
     * Processes one bounded TLS launcher request.
     * @param request Operation and public argument.
     * @param password Supplied only for an unbound website or legacy account.
     * @param now Epoch second.
     * @return Public reply for the launcher.
     */

    public String request(String request, String password, long now) {
        return request(request, password, now, null);
    }

    /** @return The ephemeral network key for an authenticated API only. */

    public String networkKey() {
        return networkKey;
    }

    /**
     * @param request Launcher operation.
     * @param password Migration password if supplied.
     * @param now Hub second.
     * @param address Actual launcher peer, never a client field.
     * @return Public reply.
     */

    public synchronized String request(String request, String password, long now, InetAddress address) {
        if (request.startsWith("home:")) {
            Change.require(password.isEmpty(), "invalid");
            try {
                return homes.request(request.substring(5), now, (action, candidate) -> {
                    String root = request.split("\\|", 3)[1];
                    // Only verified recovery requests reach this callback.
                    String method = action.equals("pending") ? request.split("\\|", 8)[6] : "";
                    journal(root, action, candidate, method, now);
                });
            } catch (IllegalArgumentException e) {
                com.openrac.utils.logger.Log.debug("home drop");
                throw e;
            }
        }
        Change.require(request.length() <= 1100 && password.getBytes(StandardCharsets.UTF_8).length <= 72, "invalid");
        String[] parts = request.split(":", 2);

        Change.require(parts.length == 2, "invalid");
        String value = parts[1];

        return switch (parts[0]) {
            case "check" -> {
                String[] fields = value.split(":", -1);

                Change.require(fields.length == 1 || fields.length == 2 && PlayerKeys.valid(fields[1]), "invalid");

                // The device key is optional for a plain availability check.
                yield check(new String(HexFormat.of().parseHex(fields[0]), StandardCharsets.US_ASCII), fields.length == 2 ? fields[1] : "", now);
            }
            case "web" -> website.answer(value, now, address);
            case "status" -> status(log.profile(value));
            case "apply" -> {
                Change change = Change.read(value);
                Change.require(!Set.of("pending", "replace").contains(change.action()), "owner");
                yield status(apply(change, password, now));
            }
            case "pair" -> invite(value, now);
            case "find" -> lookup(value, now);
            case "owner" -> log.owner(value);
            case "certificate" -> log.certificate(value);
            default -> throw new IllegalArgumentException("invalid");
        };
    }

    /**
     * @param value New device key, request time and proof of possession.
     * @param now Epoch second.
     * @return A short commitment to the new device key.
     */

    private String invite(String value, long now) {
        String[] fields = value.split(":");

        invitations.values().removeIf(invite -> invite.expires() <= now);
        Change.require(fields.length == 3 && fields[1].matches("[0-9]{1,12}") && Math.abs(now - Long.parseLong(fields[1])) <= 60, "invalid");
        String body = "openrac-pair-v1:" + fields[0];

        Change.require(PlayerKeys.verify(fields[0], body + ":" + fields[1], fields[2]) && log.owner(fields[0]).isEmpty(), "invalid");
        Change.require(invitations.size() < 4096, "busy");
        String code = PlayerKeys.hash(body).substring(0, 12);

        homes.limits.write(fields[0], now);
        invitations.put(code, new Invitation(fields[0], now + 300));

        return code;
    }

    /**
     * @param code Code shown on the new device.
     * @param now Epoch second.
     * @return The device key an existing device may approve.
     */

    private String lookup(String code, long now) {
        Invitation invite = invitations.get(code);

        Change.require(invite != null && invite.expires() > now, "expired");

        return invite.device();
    }

    /**
     * @param change Verified public instruction.
     * @param password Migration password or empty.
     * @param now Epoch second.
     * @return The committed account state.
     */

    private Profile apply(Change change, String password, long now) {
        return apply(change, password, now, "");
    }

    /**
     * @param request Operation on a public clan or recovery revision.
     * @param now Authoritative epoch second.
     * @return A bounded projection without private home data.
     */

    public synchronized Admin.SocialReply administer(Admin.SocialRequest request, long now) {
        try {
            // Serialize cancellation with completion and paper recovery.
            if (request.operation() == Admin.SocialOp.CANCEL_RECOVERY) {
                Profile account = log.lookup("#" + request.id());
                Change.require(account.version() == request.revision() && !account.waitState().candidate().isEmpty(), "stale");
                journal(account.root(), "cancel", "", "", now);
                return new Admin.SocialReply("OK");
            }

            return homes.administer(request, now);
        } catch (IllegalArgumentException refused) {
            return new Admin.SocialReply(switch (refused.getMessage()) {
                case "missing" -> "NOT_FOUND";
                case "stale" -> "STALE_REVISION";
                default -> "INVALID_INPUT";
            });
        }
    }

    /**
     * @param root Affected home.
     * @param action Ordered recovery decision.
     * @param candidate Verified replacement or empty for a veto.
     * @param method Private authorization method.
     * @param now Authoritative epoch second.
     */

    private void journal(String root, String action, String candidate, String method, long now) {
        String body = "openrac-id-v1:" + root + ":" + (log.profile(root).version() + 1)
                + ":" + action + ":" + key.publicKey() + ":" + candidate + ":0";
        apply(Change.read(body + ":" + key.sign(body.getBytes(StandardCharsets.UTF_8))), "", now, method);
    }

    /**
     * @param change Verified public instruction.
     * @param password Legacy or website migration credential.
     * @param now Authoritative epoch second.
     * @param method Verified method kept only in the sealed home.
     * @return Committed profile.
     */

    private Profile apply(Change change, String password, long now, String method) {
        Profile before = log.profile(change.root());
        /* Complete an interrupted home transaction before the next identity
         * event can supersede the corresponding policy change or veto. */
        if (before != null) homes.reconcile(change.root());

        // A first claim has no account id yet.
        long id = before == null ? 0 : before.id();
        String action = change.action();
        // Existing accounts retain recovery and device management while signups pause.
        if (action.equals("start") || action.equals("claim") && id == 0)
            Change.require(AdminController.policy().settings().signupsOpen(), "busy");
        String code = PlayerKeys.hash("openrac-pair-v1:" + change.value()).substring(0, 12);

        // An approval must match a recent request from that exact device.
        if (action.equals("link")) Change.require(lookup(code, now).equals(change.value()), "expired");

        // The memory API publishes active staff appointments to the primary.
        if (action.equals("delete") && store instanceof MemoryAccountStore) {
            Admin.Policy policy = AdminController.policy();
            Change.require(policy.role(id) == Roles.PLAYER && policy.protection(id) == Roles.PLAYER, "owner");
        }

        String binding = null;
        // A password grants only the existing account with the same name.
        if (action.equals("migrate")) {
            Change.require(before != null && before.devices().contains(change.author()) && before.id() == 0, "owner");
            website.attempt(change.text(), now);
            Account old = store.find(change.text());

            // Website passwords can bind only a previously unbound account.
            String hash = old == null ? null : old.passwordHash();
            if (old != null && hash == null) {
                binding = store.binding(old.id());
                hash = binding;
            }

            // Website passwords have their own minimum independent of legacy settings.
            Change.require((binding != null || password.length() >= Constants.MIN_PASSWORD_LENGTH) && hash != null
                    && change.text().equals(old.name()) && BCrypt.verifyer().verify(password.toCharArray(), hash).verified, "password");
            id = old.id();
        }

        // A claim must pass the same name checks as the launcher's lookup.
        if (action.equals("claim")) {
            String result = check(change.text(), change.root(), now);

            Change.require(result.equals("free"), result);
            // Renames keep the original ladder and career.
            if (id == 0) id = store.allocate();
        }

        Profile after;

        // A legacy login cannot issue another token during conversion.
        synchronized (store) {
            String verifier = binding;
            after = log.append(change, id, now, key, (profile, entry) -> {
                if (!change.author().equals(key.publicKey())) homes.limits.write(change.root(), now);
                if (verifier == null) store.commit(profile, log.size() + 1, entry);
                else store.bind(profile, log.size() + 1, entry, verifier);
            });
            // Any previous stats grants were for an older revision.
            if (id != 0 && !action.equals("link") && !action.equals("claim")) AccountController.invalidate(id);
        }

        // Only committed changes consume the invitation or legacy reservation.
        if (action.equals("link")) invitations.remove(code);
        if (action.equals("migrate")) unreserve(change.text());

        // Never hold the name log's monitor while rebuilding the index.
        Ingest index = Ingest.current();
        if (after.deleted() && index != null) index.delete(after.id());
        NameFeed.changed();
        homes.identity(after, change, method);
        if (action.equals("migrate")) homes.importLegacy(store.friendships(), now);
        return after;
    }

    /**
     * @param profile Latest public account.
     * @return Bounded fields for the account and device screens.
     */

    private String status(Profile profile) {
        // Missing accounts may still have a local first device certificate.
        if (profile == null) return "missing";

        // Deletion is final even when an old device still has its key.
        if (profile.deleted()) return "deleted";

        String name = HexFormat.of().formatHex(profile.name().getBytes(StandardCharsets.US_ASCII));

        return "ok:" + profile.version() + ":" + name + ":" + String.join(",", profile.devices()) + ":" + profile.recovered()
                + ":" + profile.waitState().ready() + ":" + profile.waitState().blocked();
    }

    /**
     * @return The hub identity that signs this journal and its checkpoints.
     */

    public ServerKey getKey() {
        return key;
    }

    /**
     * @return The public log for lookup and replication.
     */

    public NameLog getLog() {
        return log;
    }

    /** Sign a public removal only if the reviewed name still belongs to this account. */
    public synchronized String removeName(Admin.RemoveName request, long now) {
        if (request.account() <= 0 || request.name() == null || request.reason() == null
                || !request.reason().matches("[ -~]{1,128}") || request.reason().isBlank()) return "INVALID_INPUT";
        try {
            Profile current = log.lookup("#" + request.account());
            if (current.name().isEmpty() || !current.name().equals(request.name())) return "STALE_REVISION";
            String reason = HexFormat.of().formatHex(request.reason().getBytes(StandardCharsets.US_ASCII));
            journal(current.root(), "remove", reason, "", now);
            return "OK";
        } catch (IllegalArgumentException invalid) {
            return "missing".equals(invalid.getMessage()) ? "NOT_FOUND" : "INVALID_INPUT";
        }
    }

    /** Retry signed mirror writes outside the directory lock. */
    public void replicate() {
        homes.replicate();
    }

    /**
     * A pending device's proof expires five minutes after registration.
     */

    private record Invitation(String device, long expires) {}
}
