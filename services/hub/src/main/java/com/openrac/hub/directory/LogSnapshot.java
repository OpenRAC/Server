package com.openrac.hub.directory;

import com.google.gson.Gson;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.system.constants.DirectoryConstants;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns the index into a signed checkpoint and back: live claims, revision floors and holds, enough
 * to go on from its last entry without the ones before it.
 */

final class LogSnapshot {
    private static final Gson json = new Gson();
    private static final String PROFILE = "profile ";
    private static final String HOLD = "hold ";

    private final String hub;
    private final NameIndex index;
    private final Certificates certificates;

    /**
     * @param hub The hub that signs the log.
     * @param index The index to save or fill.
     * @param certificates The authorizations to save or fill.
     */

    LogSnapshot(String hub, NameIndex index, Certificates certificates) {
        this.hub = hub;
        this.index = index;
        this.certificates = certificates;
    }

    /**
     * @param key The ordering key.
     * @param head Where the log stands.
     * @param now Snapshot epoch second.
     * @return Lines ending with a signed manifest.
     */

    List<String> write(ServerKey key, LogHead head, long now) {
        List<String> lines = new ArrayList<>();

        index.forEachProfile(profile -> lines.add(PROFILE + json.toJson(certificates.save(profile))));
        index.forEachHold(hold -> {
            // Active names already travel with their last owner signatures.
            if (hold.isReleased(now)) lines.add(HOLD + json.toJson(hold));
        });
        lines.add(new SnapshotManifest(head.getNumber(), head.getHash(), now, getDigest(lines)).sign(key));

        return List.copyOf(lines);
    }

    /**
     * Checks a snapshot's signature, before any of it is read.
     * @param lines Snapshot lines including the manifest.
     * @return The verified manifest.
     */

    SnapshotManifest verify(List<String> lines) {
        Refusal.SNAPSHOT.unless(!lines.isEmpty());
        SnapshotManifest manifest = SnapshotManifest.read(lines.getLast(), hub);

        Refusal.SNAPSHOT.unless(manifest.rows().equals(getDigest(lines.subList(0, lines.size() - 1))));

        return manifest;
    }

    /**
     * Fills an empty index. The caller rolls everything back when a row is refused.
     * @param lines Snapshot lines including the manifest.
     * @param manifest Their verified manifest.
     */

    void restore(List<String> lines, SnapshotManifest manifest) {
        List<String> rows = lines.subList(0, lines.size() - 1);

        for (String row : rows) {
            // Holds preserve the rename grace period across a checkpoint.
            if (row.startsWith(HOLD)) restoreHold(json.fromJson(row.substring(HOLD.length()), NameHold.class), manifest.time());
            else restoreProfile(row, manifest.time());
        }

        Refusal.SNAPSHOT.unless(manifest.isPlausible(index.getProfileCount(), rows.isEmpty()));
    }

    /**
     * @param hold A released name.
     * @param time When the snapshot was made.
     */

    private void restoreHold(NameHold hold, long time) {
        Refusal.SNAPSHOT.unless(Names.isAllowed(hold.name()) && PlayerKeys.isValid(hold.root()) && hold.isReleased(time) && index.getHold(hold.name()) == null);
        index.putHold(hold);
    }

    /**
     * Checks each owner signature even under the hub's manifest.
     * @param row A profile row.
     * @param time When the snapshot was made.
     */

    private void restoreProfile(String row, long time) {
        Refusal.SNAPSHOT.unless(row.startsWith(PROFILE));
        ProfileCheckpoint saved = json.fromJson(row.substring(PROFILE.length()), ProfileCheckpoint.class);
        Profile profile = saved.profile();

        Refusal.SNAPSHOT.unless(PlayerKeys.isValid(profile.root()) && index.getProfile(profile.root()) == null && profile.version() > 0
                && profile.created() >= 0 && profile.created() <= time
                && profile.id() >= 0 && profile.id() <= Integer.MAX_VALUE && index.getRoot(profile.id()) == null
                && profile.devices().size() <= DirectoryConstants.MAX_DEVICES && profile.deleted() == profile.devices().isEmpty());

        for (String device : profile.devices()) Refusal.SNAPSHOT.unless(PlayerKeys.isValid(device) && index.getOwner(device).isEmpty());

        // An unnamed identity has no claim to check.
        if (!profile.name().isEmpty()) requireClaim(profile);

        certificates.restore(saved);
        index.put(profile);
    }

    /**
     * @param profile A named profile, whose own signature must have taken the name.
     */

    private void requireClaim(Profile profile) {
        Change claim = Change.read(profile.claim());

        Refusal.SNAPSHOT.unless(profile.id() > 0 && !profile.deleted() && claim.version() <= profile.version()
                && Names.isAllowed(profile.name()) && index.getHold(profile.name()) == null
                && claim.root().equals(profile.root()) && claim.getText().equals(profile.name()) && claim.action().isNaming());
    }

    /**
     * @param rows Every row, without the manifest.
     * @return The hash the manifest signs.
     */

    private static String getDigest(List<String> rows) {
        return PlayerKeys.hash(String.join("\n", rows));
    }
}
