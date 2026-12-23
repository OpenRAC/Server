package com.openrac.hub.directory;

import org.h2.mvstore.MVMap;
import org.h2.mvstore.MVStore;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.system.constants.DirectoryConstants;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Public delegation paths let an unlisted server check a device offline. Only the local log can
 * grant names, account ids and current membership.
 */

public final class Certificates {
    private static final String SEPARATOR = "~";

    private final String hub;
    private final MVMap<String, String> paths; // Keyed by device.
    private final MVMap<String, String> claims; // The path behind each current name, keyed by root.

    /**
     * Opens the certificates.
     * @param storage The same transaction as the public profile.
     * @param hub The ordering authority.
     */

    Certificates(MVStore storage, String hub) {
        this.hub = hub;
        paths = storage.openMap("certificates");
        claims = storage.openMap("claimAuthors");
    }

    /**
     * Reads a path without granting any name or stats rights.
     * @param path Signed first certificate and any subsequent approvals.
     * @param hub The ordering authority behind a delayed recovery.
     * @return The last device in the chain.
     */

    static Profile verify(String path, String hub) {
        Refusal.CERTIFICATE.unless(path.length() <= DirectoryConstants.MAX_CERTIFICATE_LENGTH);
        String[] records = path.split(SEPARATOR, -1);
        Change first = Change.read(records[0]);
        Profile start = Profile.start(first, 0);
        String device = first.value();
        long version = first.version();

        for (int i = 1; i < records.length; i++) {
            Change grant = Change.read(records[i]);

            // Only the first grant may come from outside the chain of devices.
            boolean permitted = grant.action() == ChangeAction.LINK && grant.author().equals(device) || i == 1 && isRecovery(grant, start.root(), hub);

            Refusal.CERTIFICATE.unless(permitted && grant.root().equals(start.root()) && grant.version() > version
                    && PlayerKeys.isValid(grant.value()) && !start.root().equals(grant.value()));
            version = grant.version();
            device = grant.value();
        }

        return new Profile(start.root(), version, 0, Set.of(device), "", "", "", 0, 0, false, RecoveryWait.empty);
    }

    /**
     * Refuses a link whose certificate would outgrow a login.
     * @param change A proposed change.
     */

    void requireRoom(Change change) {
        // The complete login must fit the bounded game pipe.
        if (change.action() == ChangeAction.LINK)
            Refusal.DEPTH.unless(getPath(change.author()).length() + change.signed().length() < DirectoryConstants.MAX_CERTIFICATE_LENGTH);
    }

    /**
     * Records what a verified change authorizes.
     * @param before State before the instruction, or null.
     * @param after Verified state to publish.
     * @param change Signed instruction.
     */

    void publish(Profile before, Profile after, Change change) {
        switch (change.action()) {
            case START -> paths.put(change.value(), change.signed());
            case LINK -> paths.put(change.value(), getPath(change.author()) + SEPARATOR + change.signed());
            // A replacement device follows the first certificate directly.
            case RECOVER, REPLACE -> {
                String first = getPath(before.devices().iterator().next()).split(SEPARATOR, 2)[0];

                paths.put(change.value(), first + SEPARATOR + change.signed());
            }
            case CLAIM, MIGRATE -> claims.put(after.root(), getPath(change.author()));
            case DELETE, REMOVE -> claims.remove(after.root());
            // A veto or a revocation authorizes nobody.
            default -> {}
        }

        // Revocation never erases the evidence behind the current name.
        if (before == null) return;

        // Keys that remain active keep their original approvals.
        for (String device : before.devices())
            if (!after.devices().contains(device)) paths.remove(device);
    }

    /**
     * @param profile Latest profile.
     * @return The authorization evidence needed after a checkpoint.
     */

    ProfileCheckpoint save(Profile profile) {
        Map<String, String> devices = new TreeMap<>();

        for (String device : profile.devices()) devices.put(device, getPath(device));

        return new ProfileCheckpoint(profile, devices, claims.getOrDefault(profile.root(), ""));
    }

    /**
     * Verifies a checkpoint's evidence again, inside the replica's transaction.
     * @param saved Signed checkpoint row.
     */

    void restore(ProfileCheckpoint saved) {
        Profile profile = saved.profile();

        Refusal.SNAPSHOT.unless(saved.devices().keySet().equals(profile.devices()));
        saved.devices().forEach((device, path) -> {
            Profile signer = verify(path, hub);

            Refusal.SNAPSHOT.unless(signer.root().equals(profile.root()) && signer.devices().contains(device) && signer.version() <= profile.version());
            paths.put(device, path);
        });

        // The owner of a current claim may since have been revoked.
        if (!profile.claim().isEmpty()) {
            Change claim = Change.read(profile.claim());
            Profile signer = verify(saved.author(), hub);

            Refusal.SNAPSHOT.unless(signer.root().equals(profile.root()) && signer.devices().contains(claim.author()) && signer.version() < claim.version());
            claims.put(profile.root(), saved.author());
        }
    }

    /**
     * Checks historical signatures without granting a directory name or active membership.
     * @param path A device's chain of authorizations.
     * @param authority The hub behind it.
     * @param root The identity's paper key.
     * @param device The device's key.
     * @return Whether the chain leads from one to the other.
     */

    public static boolean isDelegated(String path, String authority, String root, String device) {
        Profile signer = verify(path, authority);

        return signer.root().equals(root) && signer.devices().contains(device);
    }

    /**
     * @param grant The grant right after the registration.
     * @param root The identity's paper key.
     * @param hub The ordering authority.
     * @return Whether the paper key or a delayed recovery replaced the first device.
     */

    private static boolean isRecovery(Change grant, String root, String hub) {
        return grant.action() == ChangeAction.RECOVER && grant.author().equals(root)
                || grant.action() == ChangeAction.REPLACE && grant.author().equals(hub);
    }

    /**
     * @param device An active public key.
     * @return Its chain of authorizations.
     */

    String getPath(String device) {
        return paths.getOrDefault(device, "");
    }
}
