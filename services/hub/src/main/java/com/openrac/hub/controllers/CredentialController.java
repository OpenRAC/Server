package com.openrac.hub.controllers;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.system.constants.AdminLinkConstants;
import com.openrac.hub.system.constants.ServerConstants;
import com.openrac.hub.utils.Nonces;
import com.openrac.hub.utils.Secrets;

import java.util.Arrays;

/**
 * Decides which keys may administer the network and which game servers are official.
 */

public final class CredentialController {
    // Set when the API and a region run inside this process.
    private static volatile String localAdministrator = "";
    private static volatile String localRegion = "";

    private CredentialController() {}

    /**
     * Trusts the API and the region of this very process.
     * @param administratorKey The co-located API's identity.
     * @return A credential for the co-located region, which never leaves the process.
     */

    public static String trustLocal(String administratorKey) {
        localAdministrator = administratorKey;
        localRegion = Nonces.create();

        return localRegion;
    }

    /**
     * @param key A raw Ed25519 public key.
     * @return Whether it may prove an administrative identity.
     */

    public static boolean isAdministrator(String key) {
        return PlayerKeys.isValid(key) && (key.equals(localAdministrator)
                || Arrays.stream(AdminLinkConstants.getAdministratorKeys()).map(String::strip).anyMatch(key::equals));
    }

    /**
     * @param supplied The private region credential received over TLS.
     * @return Whether it marks an official deployment.
     */

    public static boolean isOfficial(String supplied) {
        return Secrets.matches(localRegion, supplied) || Secrets.matches(ServerConstants.getOfficialKey(), supplied);
    }
}
