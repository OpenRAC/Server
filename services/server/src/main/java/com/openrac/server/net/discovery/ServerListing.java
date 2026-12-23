package com.openrac.server.net.discovery;

import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.common.net.packets.model.servers.ServerDetails;
import com.openrac.common.system.constants.StatusConstants;
import com.openrac.server.controllers.RoleController;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.game.match.ResultOutbox;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.Mode;
import com.openrac.server.system.constants.AdmissionConstants;
import com.openrac.server.system.constants.Constants;
import com.openrac.server.system.constants.DiscoveryConstants;

import java.nio.charset.StandardCharsets;

/**
 * How this server presents itself in the server browser. Wrong settings stop the server when it
 * starts, not the first player who asks.
 */

public final class ServerListing {
    private static final OperatorPolicy policy = new OperatorPolicy(Constants.MODE == Mode.PRIVATE, AdmissionConstants.SERVER_LOCKED,
            DiscoveryConstants.SERVER_RULES, DiscoveryConstants.SERVER_PRIVACY, OperatorPolicy.parseRecommendations(DiscoveryConstants.SERVER_RECOMMENDS));

    private static final String description = checkDescription(DiscoveryConstants.SERVER_DESCRIPTION);

    private ServerListing() {}

    /**
     * Checks the settings, whose texts must fit their packets.
     */

    public static void check() {
        // Loading the class has done it.
    }

    /**
     * Describes the server as it is now.
     * @return The description, the modes and how many of its staff are online.
     */

    public static ServerDetails createDetails() {
        int flags = StatusConstants.FLAG_VOICE;

        // Browsers mark servers that ask for a password.
        if (policy.locked()) flags |= StatusConstants.FLAG_LOCKED;
        // Results are signed and ranked from the first match on.
        if (ResultOutbox.getCurrent() != null) flags |= StatusConstants.FLAG_RANKED;

        int staff = (int) SessionController.getSessions().stream().filter(ServerListing::isStaff).count();

        return new ServerDetails(description, DiscoveryConstants.LISTED_CAPACITY, DiscoveryConstants.SERVER_MODES, flags, staff);
    }

    /**
     * @param session A player.
     * @return Whether it moderates the server and is there right now.
     */

    private static boolean isStaff(Session session) {
        return !session.isAway() && session.getChannel().isActive() && RoleController.getRole(session).rank() >= Roles.MODERATOR.rank();
    }

    /**
     * @param text The description from the settings.
     * @return The same text.
     */

    private static String checkDescription(String text) {
        // The hub refuses a longer one.
        if (text.getBytes(StandardCharsets.UTF_8).length > DiscoveryConstants.MAX_DESCRIPTION_BYTES || text.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("SERVER_DESCRIPTION must fit 192 printable UTF-8 bytes");

        return text;
    }

    /**
     * @return What the operator asks of players, the same for discovery and login.
     */

    public static OperatorPolicy getPolicy() {
        return policy;
    }
}
