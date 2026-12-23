package com.openrac.server.game.session;

import io.netty.channel.Channel;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.ServerKeys;

/**
 * Who a session is: the name others see, and the key, account and device that name the player to
 * bans, mutes and invitation lists. The login writes it and any thread reads it, so every field is
 * volatile.
 */

final class PlayerIdentity {
    private static final String GUEST_CONTACT = "openrac-guest-block-v1:"; // Keeps a guest's contact key apart from other hashes.

    private volatile String name;
    private volatile String playerKey = "";
    private volatile String contactKey = ""; // What others block, which a guest has too.
    private volatile String installId = "";
    private volatile long accountId; // The hub's account behind the player, 0 for none.

    /**
     * Starts with the name of the greeting alone.
     * @param name The player's display name.
     */

    PlayerIdentity(String name) {
        this.name = name;
    }

    /**
     * Binds the server-selected name and verified identity.
     * @param channel The connection that proved it, whose server key scopes a guest's contact key.
     * @param name Public label.
     * @param playerKey Stable account key or empty for guests.
     * @param installId Scoped installation id.
     * @param accountId Existing stats account or zero.
     */

    void bind(Channel channel, String name, String playerKey, String installId, long accountId) {
        this.name = name;
        this.playerKey = playerKey;
        contactKey = playerKey;

        // A guest has only its device to be blocked by.
        if (playerKey.isEmpty() && accountId == 0 && PlayerKeys.isValid(installId)) {
            ServerKey service = ServerKeys.forChannel(channel);

            // Without a server key there is nothing to scope it to.
            if (service != null) contactKey = PlayerKeys.hash(GUEST_CONTACT + service.publicKey() + ":" + installId);
        }

        this.installId = installId;
        this.accountId = accountId;
    }

    /**
     * Names the player for the rules of a party and its admission. The strongest proof wins.
     * @param sessionId The session's id, for a player with no other identity.
     * @return A key, account, device or session, each with a prefix of its own.
     */

    String getSubject(int sessionId) {
        // A verified key survives a new account name or device.
        if (!playerKey.isEmpty()) return "k:" + playerKey;

        // Accounts from before keys have only their number.
        if (accountId > 0) return "a:" + accountId;

        // A guest keeps its device through a reconnect.
        if (!installId.isEmpty()) return "d:" + installId;

        return "s:" + sessionId;
    }

    /**
     * @return The player's display name.
     */

    String getName() {
        return name;
    }

    /**
     * @return Stable identity for account bans and sessions, empty for guests.
     */

    String getPlayerKey() {
        return playerKey;
    }

    /**
     * @return The public block identifier.
     */

    String getContactKey() {
        return contactKey;
    }

    /**
     * @return Per-server device ban identifier.
     */

    String getInstallId() {
        return installId;
    }

    /**
     * @return The hub's account the player proved it holds, 0 for none.
     */

    long getAccountId() {
        return accountId;
    }

    /**
     * @param accountId The account the hub vouched for.
     */

    void setAccountId(long accountId) {
        this.accountId = accountId;
    }
}
