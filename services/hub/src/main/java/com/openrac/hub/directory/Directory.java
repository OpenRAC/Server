package com.openrac.hub.directory;

import com.openrac.common.database.identity.IdentityRow;
import com.openrac.common.net.packets.model.players.NameRemoval;
import com.openrac.common.net.packets.model.social.SocialOperation;
import com.openrac.common.net.packets.model.social.SocialReply;
import com.openrac.common.net.packets.model.social.SocialRequest;
import com.openrac.common.net.packets.model.web.WebReply;
import com.openrac.common.net.packets.model.web.WebRequest;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.controllers.PolicyController;
import com.openrac.hub.controllers.StatsController;
import com.openrac.hub.database.HubStorage;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.MirrorSettings;
import com.openrac.hub.social.SocialHomes;
import com.openrac.hub.social.model.RecoveryMethod;
import com.openrac.hub.system.constants.DirectoryConstants;
import com.openrac.hub.utils.Nonces;
import com.openrac.hub.website.WebsiteAccounts;
import com.openrac.hub.website.WebsiteApprovals;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * One hub's names, identities and social homes. It serializes name reservations, legacy conversion
 * and device changes: its own lock is the writer lock of everything below it. Only the ordering key
 * and public player records reach the name log.
 */

public final class Directory {
    private static final String HOME_PREFIX = "home:"; // Ahead of a request to a player's home.

    private final HubStorage storage;
    private final ServerKey key;
    private final String networkKey = Nonces.create();

    private final NameLog log;
    private final NameReservations reservations;
    private final SocialHomes homes;
    private final DevicePairings pairings;
    private final IdentityChanges changes;
    private final WebsiteAccounts websiteAccounts;
    private final WebsiteApprovals websiteApprovals;

    /**
     * Opens the directory.
     * @param storage The hub's accounts, including the signed journal.
     * @param key Hub identity installed by TLS.
     */

    public Directory(HubStorage storage, ServerKey key) {
        this(storage, key, Clock::now);
    }

    /**
     * Opens the directory with its own timer for social quotas on both home and web requests.
     * @param storage The hub's accounts, including the signed journal.
     * @param key Hub identity installed by TLS.
     * @param ticks A steady timer in milliseconds.
     */

    public Directory(HubStorage storage, ServerKey key, LongSupplier ticks) {
        this.storage = storage;
        this.key = key;
        log = new NameLog(key.publicKey(), DirectoryConstants.getAdministrators(), null);

        for (String entry : storage.getIdentities().findEntries()) log.accept(entry);

        reservations = new NameReservations(storage, log);
        homes = new SocialHomes(key, log, storage.getHomes(), MirrorSettings.load(), ticks);
        pairings = new DevicePairings(log, homes.getLimits());
        changes = new IdentityChanges(storage, key, log, reservations, pairings, homes);
        websiteAccounts = new WebsiteAccounts(storage, reservations);
        websiteApprovals = new WebsiteApprovals(key, networkKey, log);
        homes.importFriendships(storage.getFriendships().findBound(), Instant.now().getEpochSecond());
    }

    /**
     * Fills an empty hub from its public archive.
     * @param folder Complete public archive including older months.
     * @throws IOException If the public archive cannot be read.
     */

    public synchronized void restore(Path folder) throws IOException {
        Refusal.OCCUPIED.unless(log.getSize() == 0 && reservations.isEmpty());

        // Finish checking every record before touching the hub's database.
        try (NameLog verified = new NameLog(key.publicKey(), DirectoryConstants.getAdministrators(), null)) {
            PublicArchive.replay(verified, folder, key.publicKey());
            Refusal.EMPTY.unless(verified.getSize() > 0);

            List<IdentityRow> identities = new ArrayList<>();
            List<String> entries = new ArrayList<>();

            verified.forEachProfile(profile -> identities.add(IdentityChanges.createRow(profile)));

            for (long number = 1; number <= verified.getSize(); number++) entries.add(verified.getEntry(number));

            storage.getIdentities().restore(identities, entries, verified.getLastAccount());
            entries.forEach(log::accept);
        }
    }

    /**
     * Processes one launcher request that has no network address.
     * @param request Operation and public argument.
     * @param password Supplied only for an unbound website or legacy account.
     * @param now Epoch second.
     * @return Public reply for the launcher.
     */

    public String request(String request, String password, long now) {
        return request(request, password, now, null);
    }

    /**
     * Processes one bounded launcher request over TLS.
     * @param request Operation and public argument.
     * @param password Migration password if supplied.
     * @param now Hub second.
     * @param address Actual launcher peer, never a client field.
     * @return Public reply.
     */

    public synchronized String request(String request, String password, long now, InetAddress address) {
        // Homes have their own, longer requests.
        if (request.startsWith(HOME_PREFIX)) return requestHome(request.substring(HOME_PREFIX.length()), password, now);

        Refusal.INVALID.unless(request.length() <= DirectoryConstants.MAX_REQUEST_LENGTH
                && password.getBytes(StandardCharsets.UTF_8).length <= DirectoryConstants.MAX_PASSWORD_BYTES);
        String[] parts = request.split(":", 2);

        Refusal.INVALID.unless(parts.length == 2);
        String value = parts[1];

        return switch (DirectoryOperation.read(parts[0])) {
            case CHECK -> checkName(value, now);
            case WEB -> websiteApprovals.answer(value, now, address);
            case STATUS -> describe(log.getProfile(value));
            case APPLY -> submit(Change.read(value), password, now);
            case PAIR -> pairings.open(value, now);
            case FIND -> pairings.find(value, now);
            case OWNER -> log.getOwner(value);
            case CERTIFICATE -> log.getCertificate(value);
        };
    }

    /**
     * @param request A request to a player's home.
     * @param password Always empty.
     * @param now Epoch second.
     * @return Public reply.
     */

    private String requestHome(String request, String password, long now) {
        Refusal.INVALID.unless(password.isEmpty());

        try {
            return homes.request(request, now, changes::order);
        } catch (IllegalArgumentException exception) {
            Log.debug("home drop");
            throw exception;
        }
    }

    /**
     * @param value A name in hex, and the asking identity if it wants to know about its own hold.
     * @param now Epoch second.
     * @return The name's availability.
     */

    private String checkName(String value, long now) {
        String[] fields = value.split(":", -1);

        Refusal.INVALID.unless(fields.length == 1 || fields.length == 2 && PlayerKeys.isValid(fields[1]));
        String name = new String(HexFormat.of().parseHex(fields[0]), StandardCharsets.US_ASCII);

        // The device key is optional for a plain availability check.
        return getNameStatus(name, fields.length == 2 ? fields[1] : "", now).getCode();
    }

    /**
     * @param change A player's signed change.
     * @param password Migration password if supplied.
     * @param now Epoch second.
     * @return The committed account state.
     */

    private String submit(Change change, String password, long now) {
        // Only the hub itself orders a delayed recovery.
        Refusal.OWNER.unless(change.action() != ChangeAction.PENDING && change.action() != ChangeAction.REPLACE);

        return describe(changes.apply(change, password, now));
    }

    /**
     * @param profile Latest public account.
     * @return Bounded fields for the account and device screens.
     */

    private static String describe(Profile profile) {
        // Missing accounts may still have a local first device certificate.
        if (profile == null) return "missing";

        // Deletion is final even when an old device still has its key.
        if (profile.deleted()) return "deleted";

        String name = HexFormat.of().formatHex(profile.name().getBytes(StandardCharsets.US_ASCII));

        return "ok:" + profile.version() + ":" + name + ":" + String.join(",", profile.devices()) + ":" + profile.recovered()
                + ":" + profile.waitState().ready() + ":" + profile.waitState().blocked();
    }

    /**
     * Runs an operator's request on a public clan or recovery.
     * @param request The operation and the revision the operator reviewed.
     * @param now Authoritative epoch second.
     * @return A bounded projection without private home data.
     */

    public synchronized SocialReply administer(SocialRequest request, long now) {
        try {
            // Serialize cancellation with completion and paper recovery.
            if (request.operation() == SocialOperation.CANCEL_RECOVERY) return cancelRecovery(request, now);

            return homes.administer(request, now);
        } catch (IllegalArgumentException refused) {
            // Operators get their own codes.
            if (Refusal.MISSING.isCause(refused)) return new SocialReply("NOT_FOUND");
            if (Refusal.STALE.isCause(refused)) return new SocialReply("STALE_REVISION");

            return new SocialReply("INVALID_INPUT");
        }
    }

    /**
     * @param request The account and its reviewed revision.
     * @param now Authoritative epoch second.
     * @return Success once the veto is in the log.
     */

    private SocialReply cancelRecovery(SocialRequest request, long now) {
        Profile account = log.find(request.id());

        Refusal.STALE.unless(account.version() == request.revision() && account.waitState().isPending());
        changes.order(account.root(), ChangeAction.CANCEL, "", RecoveryMethod.UNKNOWN, now);

        return new SocialReply("OK");
    }

    /**
     * Signs a public removal only if the reviewed name still belongs to this account.
     * @param request The account, its name and the public reason.
     * @param now Authoritative epoch second.
     * @return The outcome for the operator.
     */

    public synchronized String removeName(NameRemoval request, long now) {
        // The reason is published with the removal.
        if (request.account() <= 0 || request.name() == null || request.reason() == null
                || !request.reason().matches("[ -~]{1,128}") || request.reason().isBlank()) return "INVALID_INPUT";

        try {
            Profile current = log.find(request.account());

            // The player renamed since the operator looked.
            if (current.name().isEmpty() || !current.name().equals(request.name())) return "STALE_REVISION";

            String reason = HexFormat.of().formatHex(request.reason().getBytes(StandardCharsets.US_ASCII));

            changes.order(current.root(), ChangeAction.REMOVE, reason, RecoveryMethod.UNKNOWN, now);

            return "OK";
        } catch (IllegalArgumentException refused) {
            // Any other refusal means the request was wrong.
            return Refusal.MISSING.isCause(refused) ? "NOT_FOUND" : "INVALID_INPUT";
        }
    }

    /**
     * Runs an authenticated website request.
     * @param request The operation and the account the website checked.
     * @param now Hub second.
     * @return Safe reply.
     */

    public synchronized WebReply web(WebRequest request, long now) {
        try {
            return switch (request.operation()) {
                case CHECK, REGISTER, RENAME, DELETE, RETAIN, SIGNED_IN, PASSWORD -> websiteAccounts.handle(request, now);
                case START, POLL -> websiteApprovals.handle(request, now);
                case HOME, CLANS, INVITE, ACCEPT, REMOVE, UNBLOCK, LEAVE -> homes.web(request, now);
            };
        } catch (IllegalArgumentException refused) {
            return new WebReply(refused.getMessage(), 0);
        }
    }

    /**
     * Releases one page of idle website names, under the same lock as migration.
     * @param now Hub time.
     */

    public synchronized void expireReservations(Instant now) {
        for (String name : storage.getReservations().deleteIdle(now, this::isKept)) reservations.release(name);
    }

    /**
     * @param account An idle account.
     * @return Whether a key, the policy or its results still hold on to it.
     */

    private boolean isKept(long account) {
        // A key keeps its name until its owner lets go.
        if (log.isBound(account)) return true;

        // A shared database checks its own staff and results tables.
        return storage.isVolatile() && (PolicyController.getPolicy().retains(account) || StatsController.hasStats(account));
    }

    /**
     * Retries signed mirror writes outside the directory lock.
     */

    public void replicate() {
        homes.replicate();
    }

    /**
     * @param first An identity.
     * @param second Another identity.
     * @return Whether either blocks contact with the other.
     */

    public boolean isBlocked(String first, String second) {
        return homes.isBlocked(first, second);
    }

    /**
     * @return The hub identity that signs this journal and its checkpoints.
     */

    public ServerKey getKey() {
        return key;
    }

    /**
     * @param name Proposed name.
     * @param root Player public key, or empty.
     * @param now Epoch second.
     * @return Whether that player could claim it.
     */

    public synchronized NameStatus getNameStatus(String name, String root, long now) {
        return reservations.getStatus(name, root, now);
    }

    /**
     * @return The public log for lookup and replication.
     */

    public NameLog getLog() {
        return log;
    }

    /**
     * @return The ephemeral network key for an authenticated API only.
     */

    public String getNetworkKey() {
        return networkKey;
    }
}
