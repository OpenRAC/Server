package com.openrac.server.game.session;

import com.openrac.common.net.packets.model.hello.HelloDetails;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.AccountUtils;
import com.openrac.common.utils.Utils;
import com.openrac.server.system.constants.SessionConstants;

/**
 * What a client says of itself in HELLO, before it has a session.
 * @param version The version it prints.
 * @param name The display name it asks for.
 * @param details The optional fields: its features, protocol, build, disc and widest room.
 * @param extensions The further features this connection may use.
 * @param declaresMods Whether it said anything about mods, which are off for everybody let in.
 */

public record Greeting(String version, String name, HelloDetails details, int extensions, boolean declaresMods) {
    /**
     * Keeps the extensions a connection may use, as some only work with others.
     * @param extensions The extensions the client asked for.
     * @param features Its feature bits.
     * @param secure Whether the connection is encrypted.
     * @return The extensions that are left.
     */

    public static int limitExtensions(int extensions, int features, boolean secure) {
        boolean chats = (features & CapabilityConstants.CLIENT_CHAT) != 0;
        int allowed = extensions;

        // Moderation from inside the game never travels in the open.
        if (!secure) allowed &= ~CapabilityConstants.EXT_ADMIN;

        // Notices are offered in the byte that only chat clients read.
        if (!chats) allowed &= ~CapabilityConstants.EXT_NOTICES;

        // Everything in the newer menus starts from versioned admission.
        if (!chats || (extensions & CapabilityConstants.EXT_FILTERS) == 0)
            allowed &= ~(CapabilityConstants.EXT_FILTERS | CapabilityConstants.EXT_ADMIN | CapabilityConstants.EXT_ROOMS | CapabilityConstants.EXT_INVITES);

        // The directory of invitations opens from a named room.
        if ((allowed & CapabilityConstants.EXT_ROOMS) == 0) allowed &= ~CapabilityConstants.EXT_INVITES;

        return allowed;
    }

    /**
     * @return Whether every text is one a real client sends: neither blank, too long nor full of
     * control characters.
     */

    public boolean isValid() {
        return Utils.isValid(version, SessionConstants.MAX_VERSION_LENGTH) && Utils.isValid(name, SessionConstants.MAX_NAME_LENGTH)
                && AccountUtils.isValidName(name) && details.build().length() <= SessionConstants.MAX_BUILD_LENGTH
                && details.build().chars().noneMatch(Character::isISOControl);
    }

    /**
     * @param feature One of the client's feature bits.
     * @return Whether it set it.
     */

    public boolean hasFeature(int feature) {
        return (details.features() & feature) != 0;
    }

    /**
     * @param extension One of the extension bits.
     * @return Whether this connection may use it.
     */

    public boolean hasExtension(int extension) {
        return (extensions & extension) != 0;
    }

    /**
     * @param loginRequired Whether the server asks for a key login.
     * @return The extensions a session on that server can use.
     */

    public int getExtensions(boolean loginRequired) {
        return loginRequired ? extensions : extensions & SessionConstants.KEYLESS_EXTENSIONS;
    }
}
