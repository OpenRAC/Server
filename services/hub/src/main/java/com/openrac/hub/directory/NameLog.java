package com.openrac.hub.directory;

import org.h2.mvstore.MVMap;
import org.h2.mvstore.MVStore;

import com.openrac.common.utils.auth.LoginProof;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.system.constants.DirectoryConstants;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * The signed log of every identity change at one hub, and the index it leads to. The same state
 * machine checks local instructions, replicas and the public archive.
 */

public final class NameLog implements AutoCloseable {
    private final String hub;
    private final Set<String> administrators;

    private final MVStore storage;
    private final Certificates certificates;
    private final NameIndex index;
    private final MVMap<Long, String> entries;
    private final LogHead head;

    private LongConsumer deletionListener = account -> {};

    /**
     * Opens a log.
     * @param hub Trusted hub public key.
     * @param administrators Public keys allowed to force renames.
     * @param path Local replica file or null for an in-memory index.
     */

    public NameLog(String hub, Set<String> administrators, Path path) {
        this.hub = hub;
        this.administrators = Set.copyOf(administrators);
        MVStore.Builder builder = new MVStore.Builder().autoCommitDisabled();

        // A region keeps its last verified copy across outages.
        if (path != null) builder.fileName(path.toString()).cacheSize(DirectoryConstants.REPLICA_CACHE_MB);

        storage = builder.open();
        certificates = new Certificates(storage, hub);
        index = new NameIndex(storage);
        entries = storage.openMap("entries");
        head = new LogHead(storage);

        // Never reinterpret a previous directory under another key.
        if (!head.isFrom(hub)) {
            storage.close();
            throw new IllegalArgumentException("wrong hub");
        }

        // Undoing a refused snapshot must not undo creating the maps.
        storage.commit();
    }

    /**
     * Releases the replica file.
     */

    @Override
    public synchronized void close() {
        storage.close();
    }

    /**
     * Orders an instruction, committing its account changes before publishing it.
     * @param change Verified player instruction.
     * @param account Stable stats account.
     * @param now Epoch second assigned by the hub.
     * @param signer Hub ordering key.
     * @param commit Transaction storing the account and log together.
     * @return The published profile.
     */

    public synchronized Profile append(Change change, long account, long now, ServerKey signer, BiConsumer<Profile, String> commit) {
        Refusal.HUB.unless(signer.publicKey().equals(hub));
        Profile after = preview(change, account, now);
        LogEntry entry = LogEntry.sign(signer, getSize() + 1, getHash(), now, account, change);

        commit.accept(after, entry.signed());
        publish(after, entry);

        return after;
    }

    /**
     * Replays one entry. Validation finishes before any index changes.
     * @param line Signed and sequenced public text.
     */

    public synchronized void accept(String line) {
        LogEntry entry = LogEntry.read(line, hub, getSize() + 1, getHash());

        publish(preview(entry.change(), entry.account(), entry.time()), entry);
    }

    /**
     * @param change The signed instruction.
     * @param account Stable stats account, zero until a name is claimed.
     * @param now Ordering time in seconds.
     * @return The authorized state without changing the index.
     */

    private Profile preview(Change change, long account, long now) {
        Profile before = getProfile(change.root());

        // A root first appears through its recovery signature.
        Profile after = before == null ? Profile.start(change, now) : new ProfileRevision(before, change, now).apply(account, hub, administrators);

        // A new root has no previous account id.
        long previous = before == null ? 0 : before.id();

        certificates.requireRoom(change);
        Refusal.TIME.unless(now >= head.getTime());

        // Only a claim may bind an account id.
        if (change.action().isNaming()) requireClaim(after, previous, now);
        else Refusal.ACCOUNT.unless(account == previous);

        for (String device : after.devices()) {
            String owner = getOwner(device);

            Refusal.LINKED.unless(owner.isEmpty() || owner.equals(after.root()));
        }

        return after;
    }

    /**
     * A claim binds an id once. Renames cannot redirect stats.
     * @param after The profile with its new name and account.
     * @param previous The account it had, or 0.
     * @param now Ordering time in seconds.
     */

    private void requireClaim(Profile after, long previous, long now) {
        long account = after.id();
        String owner = index.getRoot(account);

        Refusal.ACCOUNT.unless(account > 0 && account <= Integer.MAX_VALUE && (previous == 0 || previous == account)
                && (owner == null || owner.equals(after.root())));
        getStatus(after.name(), after.root(), now).requireFree();
    }

    /**
     * @param after Checked next revision.
     * @param entry The line that leads to it.
     */

    private void publish(Profile after, LogEntry entry) {
        Profile before = getProfile(after.root());

        certificates.publish(before, after, entry.change());
        index.replace(before, after, entry.change().action() == ChangeAction.REMOVE, entry.time());
        entries.put(entry.number(), entry.signed());
        moveHead(entry.number(), entry.getHash(), entry.time());

        // Rankings forget a deleted account too.
        if (after.deleted() && after.id() > 0) deletionListener.accept(after.id());
    }

    /**
     * @param number Last verified sequence.
     * @param digest Its hash.
     * @param time Its ordering time.
     */

    private void moveHead(long number, String digest, long time) {
        head.move(hub, number, digest, time);
        storage.commit();
    }

    /**
     * Regions replay deletions missed while offline, then queue each newly verified one.
     * @param listener Receives each deleted account's number.
     */

    public synchronized void listenDeletions(LongConsumer listener) {
        deletionListener = listener;
        forEachProfile(profile -> {
            // Unnamed identities never had results.
            if (profile.deleted() && profile.id() != 0) deletionListener.accept(profile.id());
        });
    }

    /**
     * @param consumer Receives the final state of every identity.
     */

    synchronized void forEachProfile(Consumer<Profile> consumer) {
        index.forEachProfile(consumer);
    }

    /**
     * Creates the monthly checkpoint including live claims, revision floors and holds.
     * @param key The ordering key.
     * @param now Snapshot epoch second.
     * @return Lines ending with a signed manifest.
     */

    public synchronized List<String> createSnapshot(ServerKey key, long now) {
        return new LogSnapshot(hub, index, certificates).write(key, head, now);
    }

    /**
     * Bootstraps an empty replica from a trusted, signed checkpoint.
     * @param lines Snapshot lines including the manifest.
     */

    public synchronized void restore(List<String> lines) {
        Refusal.SNAPSHOT.unless(getSize() == 0);

        LogSnapshot snapshot = new LogSnapshot(hub, index, certificates);
        SnapshotManifest manifest = snapshot.verify(lines);

        try {
            snapshot.restore(lines, manifest);
            moveHead(manifest.number(), manifest.hash(), manifest.time());
        } catch (RuntimeException exception) {
            storage.rollback();
            throw exception;
        }
    }

    /**
     * Resolves only current claims. A retained name must never route an invite.
     * @param query A key, a number behind a #, or a name.
     * @return The one account it means.
     */

    public synchronized Profile find(String query) {
        String root = findRoot(query);
        Profile found = root == null ? null : getProfile(root);

        Refusal.MISSING.unless(found != null && !found.deleted() && (root.equals(query)
                || query.equals("#" + found.id()) || found.name().equalsIgnoreCase(query)));

        return found;
    }

    /**
     * @param account A numeric account.
     * @return The identity that holds it now.
     */

    public Profile find(long account) {
        return find("#" + account);
    }

    /**
     * @param query A key, a number behind a #, or a name.
     * @return The key it may lead to, or null.
     */

    private String findRoot(String query) {
        // Players without a unique name are known by number.
        if (query.matches("#[1-9][0-9]{0,9}")) return index.getRoot(Long.parseLong(query.substring(1)));

        // A key is its own answer.
        if (PlayerKeys.isValid(query)) return query;

        Refusal.INVALID.unless(Names.isAllowed(query));
        NameHold hold = index.getHold(query);

        return hold == null ? null : hold.root();
    }

    /**
     * @param proof A verified challenge answer.
     * @return The authorized player or null for a revoked or unknown device.
     */

    public synchronized Profile authorize(LoginProof.Proof proof) {
        Profile profile = getProfile(proof.root());

        // An unknown account can prove only its key tag.
        if (profile == null && !proof.certificate().isEmpty()) profile = Certificates.verify(proof.certificate(), hub);

        // A revoked device key must not log in.
        return profile != null && profile.isAuthorized(proof) ? profile : null;
    }

    /**
     * @param requested Guest name from the disc.
     * @param install Scoped public identifier.
     * @return A label with a guest mark, outside the claimable namespace.
     */

    public synchronized String createGuestName(String requested, String install) {
        String label = Names.createGuestName(requested);
        long now = Instant.now().getEpochSecond();

        // Check the original spelling and the shorter displayed form.
        if (getStatus(requested, "", now) != NameStatus.FREE || getStatus(label.substring("Guest ".length()), "", now) != NameStatus.FREE)
            return "Guest #" + install.substring(0, 4).toUpperCase(Locale.ROOT);

        return label;
    }

    /**
     * @param account Numeric identity.
     * @return Whether any key has ever owned this account.
     */

    public synchronized boolean isBound(long account) {
        return index.getRoot(account) != null;
    }

    /**
     * @param root Account public key.
     * @return Its last verified state or null.
     */

    public synchronized Profile getProfile(String root) {
        return index.getProfile(root);
    }

    /**
     * @param device A device key.
     * @return Its account or an empty string for an unpaired device.
     */

    public synchronized String getOwner(String device) {
        return index.getOwner(device);
    }

    /**
     * @param device Public signing key.
     * @return Its portable public certificate.
     */

    public synchronized String getCertificate(String device) {
        return certificates.getPath(device);
    }

    /**
     * @param name Proposed spelling.
     * @param root Claimant, empty for an old client.
     * @param now Ordering time in seconds.
     * @return Live availability including retained names.
     */

    public synchronized NameStatus getStatus(String name, String root, long now) {
        return index.getStatus(name, root, now);
    }

    /**
     * @return Highest allocated stats id, including deleted accounts.
     */

    synchronized long getLastAccount() {
        return index.getLastAccount();
    }

    /**
     * @return Latest verified sequence.
     */

    public synchronized long getSize() {
        return head.getNumber();
    }

    /**
     * @return Hash expected by the next entry.
     */

    public synchronized String getHash() {
        return head.getHash();
    }

    /**
     * @param number One-based sequence.
     * @return The matching signed record or null.
     */

    public synchronized String getEntry(long number) {
        return entries.get(number);
    }
}
