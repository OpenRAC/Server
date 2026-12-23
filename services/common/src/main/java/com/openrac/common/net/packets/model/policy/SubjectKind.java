package com.openrac.common.net.packets.model.policy;

import com.openrac.common.utils.HashUtils;

/**
 * What a restriction can be about. Regions only ever see the digest, never the subject itself.
 */

public enum SubjectKind {
    ACCOUNT, // An account's number.
    PLAYER_KEY, // A player's public key.
    DEVICE, // An installation's identifier.
    IP, // One numeric address.
    IP_PREFIX; // A canonical network.

    /**
     * @param subject The subject in the form its kind names.
     * @return The digest a rule carries for it.
     */

    public String digest(Object subject) {
        return HashUtils.toHex(name() + ":" + subject);
    }
}
