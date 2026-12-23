package com.openrac.hub.accounts.identity;

import com.google.gson.Gson;
import org.h2.mvstore.MVMap;
import org.h2.mvstore.MVStore;

import com.openrac.identity.Login;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * The same state machine checks local instructions, replicas and the public archive.
 * Regions use sorted, persistent maps with a bounded page cache.
 */

public final class NameLog implements AutoCloseable {
    static final long HOLD = Duration.ofDays(30).toSeconds();
    private static final String ZERO = "0".repeat(64);
    private static final Gson json = new Gson();

    private Consumer<Long> deletion = ignored -> {};

    /** Regions replay deletions missed while offline, then queue each newly verified one. */
    public synchronized void onDeletion(Consumer<Long> listener) {
        deletion = listener;
        rebuild(profile -> {
            if (profile.deleted() && profile.id() != 0) deletion.accept(profile.id());
        });
    }

    private final String hub;
    private final Set<String> admins;
    private final MVStore storage;
    private final Certificates certificates;
    private final MVMap<String, String> profiles;
    private final MVMap<Long, String> accounts;
    private final MVMap<String, String> names;
    private final MVMap<String, String> devices;
    private final MVMap<Long, String> entries;
    private final MVMap<String, String> head;

    /**
     * @param hub Trusted hub public key.
     * @param admins Public keys allowed to force renames.
     * @param path Local replica file or null for an in-memory index.
     */

    public NameLog(String hub, Set<String> admins, Path path) {
        this.hub = hub;
        this.admins = Set.copyOf(admins);
        MVStore.Builder builder = new MVStore.Builder().autoCommitDisabled();

        // A region keeps its last verified copy across outages.
        if (path != null) builder.fileName(path.toString()).cacheSize(4);

        storage = builder.open();
        certificates = new Certificates(storage, hub);
        profiles = storage.openMap("profiles");
        accounts = storage.openMap("accounts");
        names = storage.openMap("names");
        devices = storage.openMap("devices");
        entries = storage.openMap("entries");
        head = storage.openMap("head");
        // Never reinterpret a previous directory under another key.
        if (!hub.equals(head.getOrDefault("hub", hub))) {
            storage.close();
            throw new IllegalArgumentException("wrong hub");
        }
    }

    /**
     * Releases the replica file.
     */

    @Override
    public synchronized void close() {
        storage.close();
    }

    /**
     * @param root Account public key.
     * @return Its last verified state or null.
     */

    public synchronized Profile profile(String root) {
        return json.fromJson(profiles.get(root), Profile.class);
    }

    /** @param id Numeric identity. @return Whether any key has ever owned this account. */

    public synchronized boolean bound(long id) {
        return accounts.containsKey(id);
    }

    /** Resolve only current claims. A retained name must never route an invite. */
    public synchronized Profile lookup(String query) {
        String root;
        if (query.matches("#[1-9][0-9]{0,9}")) root = accounts.get(Long.parseLong(query.substring(1)));
        else if (PlayerKeys.valid(query)) root = query;
        else {
            Change.require(Names.allowed(query), "invalid");
            Hold hold = json.fromJson(names.get(Names.skeleton(query)), Hold.class);
            root = hold == null ? null : hold.root;
        }
        Profile found = root == null ? null : profile(root);

        Change.require(found != null && !found.deleted() && (root.equals(query)
                || query.equals("#" + found.id()) || found.name().equalsIgnoreCase(query)), "missing");
        return found;
    }

    /**
     * @param key A device key.
     * @return Its account or an empty string for an unpaired device.
     */

    public synchronized String owner(String key) {
        return devices.getOrDefault(key, "");
    }

    /**
     * @param device Public signing key.
     * @return Its portable public certificate.
     */

    public synchronized String certificate(String device) {
        return certificates.path(device);
    }

    /** Check historical signatures without granting a directory name or active membership. */
    public static boolean delegated(String path, String authority, String root, String device) {
        Profile signer = Certificates.offline(path, authority);
        return signer.root().equals(root) && signer.devices().contains(device);
    }

    /**
     * @param proof A verified challenge answer.
     * @return The authorized player or null for a revoked or unknown device.
     */

    public synchronized Profile authorize(Login.Proof proof) {
        Profile profile = profile(proof.root());

        // An unknown account can prove only its key tag.
        if (profile == null && !proof.certificate().isEmpty()) profile = Certificates.offline(proof.certificate(), hub);

        // A revoked device key must not log in.
        return profile != null && profile.accepts(proof) ? profile : null;
    }

    /**
     * @param requested Guest name from the disc.
     * @param install Scoped public identifier.
     * @return A label with a guest mark, outside the claimable namespace.
     */

    public synchronized String guest(String requested, String install) {
        String label = Names.guest(requested);
        long now = java.time.Instant.now().getEpochSecond();

        // Check the original spelling and the shorter displayed form.
        if (!"free".equals(check(requested, "", now)) || !"free".equals(check(label.substring(6), "", now)))
            return "Guest #" + install.substring(0, 4).toUpperCase(java.util.Locale.ROOT);

        return label;
    }

    /**
     * @param name Proposed spelling.
     * @param root Claimant, empty for an old client.
     * @param now Ordering time in seconds.
     * @return Live availability including retained names.
     */

    public synchronized String check(String name, String root, long now) {
        // A service name cannot be allocated even before the first claim.
        if (!Names.allowed(name)) return "invalid";

        Hold hold = json.fromJson(names.get(Names.skeleton(name)), Hold.class);

        // During the grace period only the former owner can reclaim it.
        if (hold == null || hold.until <= now || hold.root.equals(root)) return "free";

        // An exact held name is taken, a lookalike is only close.
        return name.equalsIgnoreCase(hold.name) ? "taken" : "close";
    }

    /**
     * @param change The signed instruction.
     * @param id Stable stats account, zero until a name is claimed.
     * @param now Ordering time in seconds.
     * @return The authorized state without changing the index.
     */

    private Profile preview(Change change, long id, long now) {
        Profile before = profile(change.root());
        // A root first appears through its recovery signature.
        Profile after = before == null ? Profile.start(change, now) : before.next(change, now, id, admins, hub);

        // A new root has no previous account id.
        long previous = before == null ? 0 : before.id();

        certificates.checkLength(change);

        Change.require(now >= Long.parseLong(head.getOrDefault("time", "0")), "time");
        // A claim binds an id once. Renames cannot redirect stats.
        if (change.action().equals("claim") || change.action().equals("migrate")) {
            Change.require(id > 0 && id <= Integer.MAX_VALUE && (previous == 0 || previous == id)
                    && accounts.getOrDefault(id, after.root()).equals(after.root()), "account");
            String result = check(after.name(), change.root(), now);

            Change.require(result.equals("free"), result);
        } else Change.require(id == previous, "account");

        for (String device : after.devices()) {
            String owner = owner(device);

            Change.require(owner.isEmpty() || owner.equals(after.root()), "linked");
        }

        return after;
    }

    /**
     * Orders an instruction, committing its account changes before publishing it.
     * @param change Verified player instruction.
     * @param id Stable stats account.
     * @param now Epoch second assigned by the hub.
     * @param signer Hub ordering key.
     * @param commit Transaction storing the account and log together.
     * @return The published profile.
     */

    public synchronized Profile append(Change change, long id, long now, ServerKey signer, BiConsumer<Profile, String> commit) {
        Change.require(signer.publicKey().equals(hub), "hub");
        Profile after = preview(change, id, now);
        String body = "openrac-log-v1:" + (size() + 1) + ":" + hash() + ":" + now + ":" + id + ":" + change.signed();
        String entry = body + ":" + signer.sign(body.getBytes(StandardCharsets.UTF_8));

        commit.accept(after, entry);
        publish(after, now, entry, change);

        return after;
    }

    /**
     * Replays one entry. Validation finishes before any index changes.
     * @param entry Signed and sequenced public text.
     */

    public synchronized void accept(String entry) {
        Change.require(entry.length() <= 1536 && entry.lastIndexOf(':') > 0, "invalid");
        String body = entry.substring(0, entry.lastIndexOf(':'));
        String[] fields = body.split(":", 6);

        Change.require(fields.length == 6 && fields[0].equals("openrac-log-v1") && fields[1].equals(Long.toString(size() + 1))
                && hash().equals(fields[2]) && PlayerKeys.verify(hub, body, entry.substring(body.length() + 1)), "chain");
        long now = Long.parseLong(fields[3]);
        Change change = Change.read(fields[5]);
        Profile after = preview(change, Long.parseLong(fields[4]), now);

        publish(after, now, entry, change);
    }

    /**
     * @param after Checked next revision.
     * @param now Entry time.
     * @param entry Immutable log line.
     * @param change Verified device instruction.
     */

    private void publish(Profile after, long now, String entry, Change change) {
        Profile before = profile(after.root());

        certificates.publish(before, after, change);

        // A rename or deletion leaves a temporary reservation behind.
        if (before != null) {
            for (String key : before.devices()) devices.remove(key);

            // Only a name that actually changed or went away is held.
            if (!before.name().isEmpty() && !before.name().equals(after.name())) {
                if (change.action().equals("remove"))
                    names.put(Names.skeleton(before.name()), json.toJson(new Hold(before.name(), ZERO, now + HOLD)));
                else reserve(before, now + HOLD);
            }
        }

        index(after);
        long number = size() + 1;

        entries.put(number, entry);
        checkpoint(number, PlayerKeys.hash(entry), now);
        if (after.deleted() && after.id() > 0) deletion.accept(after.id());
    }

    /**
     * @param profile The account holding the name.
     * @param until The first second anyone else may claim it.
     */

    private void reserve(Profile profile, long until) {
        names.put(Names.skeleton(profile.name()), json.toJson(new Hold(profile.name(), profile.root(), until)));
    }

    /**
     * @param profile A verified public revision.
     */

    private void index(Profile profile) {
        // Numeric ids are never reused, even after account deletion.
        if (profile.id() > 0) accounts.put(profile.id(), profile.root());

        // Only an active claim owns its skeleton indefinitely.
        if (!profile.name().isEmpty()) reserve(profile, Long.MAX_VALUE);

        for (String key : profile.devices()) devices.put(key, profile.root());

        profiles.put(profile.root(), json.toJson(profile));
    }

    /**
     * @param number Last verified sequence.
     * @param digest Its hash.
     * @param time Its ordering time.
     */

    private void checkpoint(long number, String digest, long time) {
        head.put("hub", hub);
        head.put("number", Long.toString(number));
        head.put("hash", digest);
        head.put("time", Long.toString(time));
        storage.commit();
    }

    /**
     * @param save Receives each final profile when rebuilding an empty database.
     * @return Highest allocated stats id, including deleted accounts.
     */

    public synchronized long rebuild(Consumer<Profile> save) {
        for (String root : profiles.keySet()) save.accept(profile(root));
        // An empty log has allocated no ids.
        return accounts.isEmpty() ? 0 : accounts.lastKey();
    }

    /**
     * @return Latest verified sequence.
     */

    public synchronized long size() {
        return Long.parseLong(head.getOrDefault("number", "0"));
    }

    /**
     * @return Hash expected by the next entry.
     */

    public synchronized String hash() {
        return head.getOrDefault("hash", ZERO);
    }

    /**
     * @param number One-based sequence.
     * @return The matching signed record or null.
     */

    public synchronized String entry(long number) {
        return entries.get(number);
    }

    /**
     * Creates the monthly checkpoint including live claims, revision floors and holds.
     * @param key The ordering key.
     * @param now Snapshot epoch second.
     * @return Lines ending with a signed manifest.
     */

    public synchronized List<String> snapshot(ServerKey key, long now) {
        List<String> lines = new java.util.ArrayList<>();

        for (String root : profiles.keySet()) lines.add("profile " + json.toJson(certificates.save(profile(root))));
        for (String value : names.values()) {
            Hold hold = json.fromJson(value, Hold.class);

            // Active names already travel with their last owner signatures.
            if (hold.until > now && hold.until < Long.MAX_VALUE) lines.add("hold " + value);
        }

        String body = "openrac-snapshot-v1:" + size() + ":" + hash() + ":" + now + ":" + PlayerKeys.hash(String.join("\n", lines));

        lines.add(body + ":" + key.sign(body.getBytes(StandardCharsets.UTF_8)));
        return List.copyOf(lines);
    }

    /**
     * Bootstraps an empty replica from a trusted, signed checkpoint.
     * @param lines Snapshot lines including the manifest.
     */

    public synchronized void restore(List<String> lines) {
        Change.require(size() == 0 && !lines.isEmpty(), "snapshot");
        List<String> rows = lines.subList(0, lines.size() - 1);
        String[] manifest = lines.getLast().split(":");

        Change.require(manifest.length == 6 && manifest[0].equals("openrac-snapshot-v1") && PlayerKeys.valid(manifest[2])
                && manifest[4].equals(PlayerKeys.hash(String.join("\n", rows)))
                && PlayerKeys.verify(hub, String.join(":", java.util.Arrays.copyOf(manifest, 5)), manifest[5]), "snapshot");
        try {
            for (String row : rows) {
                // Holds preserve the rename grace period across a checkpoint.
                if (row.startsWith("hold ")) {
                    Hold hold = json.fromJson(row.substring(5), Hold.class);

                    Change.require(Names.allowed(hold.name) && PlayerKeys.valid(hold.root) && hold.until > Long.parseLong(manifest[3])
                            && hold.until < Long.MAX_VALUE && !names.containsKey(Names.skeleton(hold.name)), "snapshot");
                    names.put(Names.skeleton(hold.name), json.toJson(hold));
                    continue;
                }

                Change.require(row.startsWith("profile "), "snapshot");
                Certificates.Saved saved = json.fromJson(row.substring(8), Certificates.Saved.class);
                Profile profile = saved.profile();

                Change.require(PlayerKeys.valid(profile.root()) && !profiles.containsKey(profile.root()) && profile.version() > 0
                        && profile.created() >= 0 && profile.created() <= Long.parseLong(manifest[3])
                        && profile.id() >= 0 && profile.id() <= Integer.MAX_VALUE && !accounts.containsKey(profile.id())
                        && profile.devices().size() <= 16 && profile.deleted() == profile.devices().isEmpty(), "snapshot");
                for (String device : profile.devices()) Change.require(PlayerKeys.valid(device) && owner(device).isEmpty(), "snapshot");

                // Check each owner signature even under the hub's manifest.
                if (!profile.name().isEmpty()) {
                    Change claim = Change.read(profile.claim());

                    Change.require(profile.id() > 0 && !profile.deleted() && claim.version() <= profile.version()
                            && Names.allowed(profile.name()) && !names.containsKey(Names.skeleton(profile.name()))
                            && claim.root().equals(profile.root()) && claim.text().equals(profile.name())
                            && (claim.action().equals("claim") || claim.action().equals("migrate")), "snapshot");
                }

                certificates.restore(saved);
                index(profile);
            }

            long number = Long.parseLong(manifest[1]);

            Change.require(number >= profiles.size() && number < Long.MAX_VALUE && Long.parseLong(manifest[3]) >= 0
                    && (number == 0 ? rows.isEmpty() && manifest[2].equals(ZERO) : !profiles.isEmpty() && !manifest[2].equals(ZERO)), "snapshot");
            checkpoint(number, manifest[2], Long.parseLong(manifest[3]));
        } catch (RuntimeException exception) {
            storage.rollback();
            throw exception;
        }
    }

    /**
     * A claimed name or a recent release.
     */

    private record Hold(String name, String root, long until) {}
}
