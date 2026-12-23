package com.openrac.server.tools;

import com.openrac.common.utils.auth.Ed25519Utils;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.server.system.constants.PublisherConstants;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyPair;

/** The key an operator signs with, kept in a private folder that only its owner can read. */

final class IssuerKey {
    private IssuerKey() {}

    /**
     * Makes a new key in a new folder. It never replaces one.
     * @param folder The folder, which must not exist yet.
     * @return The key.
     * @throws IOException If the folder exists or cannot be written.
     * @throws GeneralSecurityException If the runtime has no Ed25519.
     */

    static ServerKey create(Path folder) throws IOException, GeneralSecurityException {
        Files.createDirectory(folder, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(PublisherConstants.FOLDER_PERMISSIONS)));

        KeyPair pair = Ed25519Utils.generate();

        Files.write(folder.resolve(PublisherConstants.PRIVATE_KEY_FILE), pair.getPrivate().getEncoded(), StandardOpenOption.CREATE_NEW);
        Files.write(folder.resolve(PublisherConstants.PUBLIC_KEY_FILE), pair.getPublic().getEncoded(), StandardOpenOption.CREATE_NEW);

        return new ServerKey.Jdk(pair);
    }

    /**
     * Reads the key again.
     * @param folder The folder it was made in.
     * @return The key.
     * @throws IOException If a file cannot be read.
     * @throws GeneralSecurityException If a file holds no key.
     */

    static ServerKey load(Path folder) throws IOException, GeneralSecurityException {
        KeyPair pair = Ed25519Utils.read(folder.resolve(PublisherConstants.PUBLIC_KEY_FILE), folder.resolve(PublisherConstants.PRIVATE_KEY_FILE));

        // Nobody could verify what a mixed pair signs.
        if (pair == null) throw new IllegalArgumentException("The issuer's two key files do not belong together");

        return new ServerKey.Jdk(pair);
    }
}
