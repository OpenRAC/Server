package com.openrac.hub.home;

import java.util.Base64;

/** The signed clear record retains the previous writer's version floor. */
public record EncryptedBlobStore(long version, String signed) {
    static EncryptedBlobStore write(ProfileStore.Command command, long previous) {
        ProfileStore.require(command.version() > previous, "stale");
        if (command.action().equals("clear")) ProfileStore.require(command.value().isEmpty(), "invalid");
        else {
            byte[] bytes = Base64.getDecoder().decode(command.value());
            // XChaCha20 nonce, nonempty ciphertext and authentication tag.
            ProfileStore.require(bytes.length > 40 && bytes.length <= 12288, "quota");
        }
        return new EncryptedBlobStore(command.version(), command.signed());
    }
}
