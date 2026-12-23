package com.openrac.hub.social;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.directory.RecoveryWait;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.MirrorDelivery;
import com.openrac.hub.social.model.MirrorImage;
import com.openrac.hub.system.constants.MirrorConstants;

import java.nio.charset.StandardCharsets;

/**
 * Writes and reads the signed images a mirror keeps. One ordering key per namespace: a mirror never
 * votes, promotes itself or processes a recovery.
 */

final class MirrorImages {
    // Mirrors compare whole records, so the escaping stays as it always was.
    private static final Gson json = new Gson();

    /**
     * Signs a home for one mirror. A removed home gets the same revision as its replacement, but as a
     * tombstone addressed to the old mirror.
     * @param key The hub's key.
     * @param account The identity.
     * @param state Its home.
     * @param target The mirror's address.
     * @return The delivery.
     */

    static MirrorDelivery create(ServerKey key, Profile account, HomeState state, String target) {
        boolean removed = account.deleted() || !state.getHomes().contains(target);
        MirrorImage image = removed ? createTombstone(account, state, target) : createImage(account, state, target);
        String body = MirrorConstants.IMAGE_DOMAIN + "|" + key.publicKey() + "|" + json.toJson(image);

        return new MirrorDelivery(account.root(), state.getRevision(), target, body + "|" + key.sign(body.getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * @param account The identity.
     * @param state Its home.
     * @param target The mirror's address.
     * @return Everything a mirror may show.
     */

    private static MirrorImage createImage(Profile account, HomeState state, String target) {
        RecoveryWait wait = account.waitState();

        return new MirrorImage(target, account.root(), state.getRevision(), account.version(), state.getProfile(), state.getAddressBook().signed(),
                state.getRecovery().getBackup(), wait.candidate(), wait.ready(), wait.blocked(), account.recovered(), state.getDecision(), false);
    }

    /**
     * @param account The identity.
     * @param state Its home.
     * @param target The mirror's address.
     * @return Only the revisions and the last decision.
     */

    private static MirrorImage createTombstone(Profile account, HomeState state, String target) {
        return new MirrorImage(target, account.root(), state.getRevision(), account.version(), "", "", "", "", 0, 0, 0, state.getDecision(), true);
    }

    /**
     * Reads an image whose signature is already checked.
     * @param record The signed record.
     * @return The image.
     */

    static MirrorImage read(String record) {
        try {
            int begin = record.indexOf('|', MirrorConstants.IMAGE_DOMAIN.length() + 1);
            MirrorImage image = json.fromJson(record.substring(begin + 1, record.lastIndexOf('|')), MirrorImage.class);

            Refusal.INVALID.unless(image != null && image.root() != null && PlayerKeys.isValid(image.root()) && image.revision() > 0);

            return image;
        } catch (JsonParseException | IndexOutOfBoundsException exception) {
            throw Refusal.INVALID.create();
        }
    }

    /**
     * @param record A signed record.
     * @return Whether it is an image at all.
     */

    static boolean isImage(String record) {
        return record.startsWith(MirrorConstants.IMAGE_DOMAIN + "|");
    }
}
