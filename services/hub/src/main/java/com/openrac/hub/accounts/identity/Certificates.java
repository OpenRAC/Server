package com.openrac.hub.accounts.identity;

import org.h2.mvstore.MVMap;
import org.h2.mvstore.MVStore;

import com.openrac.identity.PlayerKeys;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Public delegation paths let an unlisted server check a device offline.
 * Only the local log can grant names, account ids and current membership.
 */

final class Certificates {
    private static final int LIMIT = 7168;
    private final String hub;
    private final MVMap<String, String> paths;
    private final MVMap<String, String> claims;

    /**
     * @param storage The same transaction as the public profile.
     */

    Certificates(MVStore storage, String hub) {
        this.hub = hub;
        paths = storage.openMap("certificates");
        claims = storage.openMap("claimAuthors");
    }

    /**
     * @param device An active public key.
     * @return Its chain of authorizations.
     */

    String path(String device) {
        return paths.getOrDefault(device, "");
    }

    /**
     * @param change A proposed link.
     */

    void checkLength(Change change) {
        // The complete login must fit the bounded game pipe.
        if (change.action().equals("link")) Change.require(path(change.author()).length() + change.signed().length() < LIMIT, "depth");
    }

    /**
     * @param before State before the instruction.
     * @param after Verified state to publish.
     * @param change Signed instruction.
     */

    void publish(Profile before, Profile after, Change change) {
        switch (change.action()) {
            case "start" -> paths.put(change.value(), change.signed());
            case "link" -> paths.put(change.value(), path(change.author()) + "~" + change.signed());
            case "recover", "replace" -> {
                String first = path(before.devices().iterator().next()).split("~", 2)[0];

                paths.put(change.value(), first + "~" + change.signed());
            }
            case "claim", "migrate" -> claims.put(after.root(), path(change.author()));
            case "delete", "remove" -> claims.remove(after.root());
        }

        // Revocation never erases the evidence behind the current name.
        if (before == null) return;

        // Keys that remain active keep their original approvals.
        for (String key : before.devices())
            if (!after.devices().contains(key)) paths.remove(key);
    }

    /**
     * @param path Signed first certificate and any subsequent approvals.
     * @return The last device in the chain with no name or stats rights.
     */

    static Profile offline(String path, String hub) {
        Change.require(path.length() <= LIMIT, "certificate");
        String[] records = path.split("~", -1);
        Change first = Change.read(records[0]);
        Profile start = Profile.start(first);
        String device = first.value();
        long version = first.version();

        for (int index = 1; index < records.length; index++) {
            Change grant = Change.read(records[index]);
            boolean paper = grant.action().equals("recover") && index == 1 && grant.author().equals(start.root());
            boolean delayed = grant.action().equals("replace") && index == 1 && grant.author().equals(hub);
            boolean linked = grant.action().equals("link") && grant.author().equals(device);

            Change.require((paper || delayed || linked) && grant.root().equals(start.root()) && grant.version() > version
                    && PlayerKeys.valid(grant.value()) && !start.root().equals(grant.value()), "certificate");
            version = grant.version();
            device = grant.value();
        }

        return new Profile(start.root(), version, 0, Set.of(device), "", "", "", 0, 0, false, RecoveryWait.empty);
    }

    /**
     * @param profile Latest profile.
     * @return The authorization evidence needed after a checkpoint.
     */

    Saved save(Profile profile) {
        Map<String, String> devices = new TreeMap<>();

        for (String key : profile.devices()) devices.put(key, path(key));
        return new Saved(profile, devices, claims.getOrDefault(profile.root(), ""));
    }

    /**
     * @param saved Signed checkpoint row, inside the replica transaction.
     */

    void restore(Saved saved) {
        Profile profile = saved.profile();

        Change.require(saved.devices().keySet().equals(profile.devices()), "snapshot");
        saved.devices().forEach((device, path) -> {
            Profile signer = offline(path, hub);

            Change.require(signer.root().equals(profile.root()) && signer.devices().contains(device) && signer.version() <= profile.version(), "snapshot");
            paths.put(device, path);
        });
        // The owner of a current claim may since have been revoked.
        if (!profile.claim().isEmpty()) {
            Change claim = Change.read(profile.claim());
            Profile signer = offline(saved.author(), hub);

            Change.require(signer.root().equals(profile.root()) && signer.devices().contains(claim.author()) && signer.version() < claim.version(), "snapshot");
            claims.put(profile.root(), saved.author());
        }
    }

    /**
     * Public checkpoint data, including the last claim's authorization.
     */

    record Saved(Profile profile, Map<String, String> devices, String author) {}
}
